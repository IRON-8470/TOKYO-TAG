package com.example.data.repository

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.example.data.local.GpsLogDao
import com.example.data.local.GpsLogEntity
import com.example.data.local.TokyoTransitCatalog
import com.example.data.sync.GpsSyncScheduler
import com.example.domain.model.GpsLogPoint
import com.example.domain.model.GpsSignalState
import com.example.domain.model.GpsStatus
import com.example.domain.model.GpsSyncStatus
import com.example.domain.model.PlayerRole
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

data class GpsBatchSyncResult(
    val uploadedCount: Int = 0,
    val hasRemaining: Boolean = false,
    val hadError: Boolean = false,
)

class LocationRepository(
    context: Context,
    private val gpsLogDao: GpsLogDao,
) {
    private val appContext = context.applicationContext
    private val fusedClient: FusedLocationProviderClient =
        LocationServices.getFusedLocationProviderClient(appContext)
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var gpsSyncGateway: FirestoreGpsSyncGateway? = null

    @Volatile
    private var isOnlineModeProvider: () -> Boolean = { false }

    private val _gpsStatus = MutableStateFlow(GpsStatus())
    val gpsStatus: StateFlow<GpsStatus> = combine(
        _gpsStatus,
        gpsLogDao.observeUnsyncedCount(),
        gpsLogDao.observeFailedCount(),
    ) { status, unsynced, failed ->
        status.copy(
            unsyncedLogCount = unsynced,
            failedLogCount = failed,
        )
    }.let { combined ->
        val state = MutableStateFlow(GpsStatus())
        repoScope.launch {
            combined.collect { state.value = it }
        }
        state.asStateFlow()
    }

    val unsyncedCount: Flow<Int> = gpsLogDao.observeUnsyncedCount()
    val totalLocalLogCount: Flow<Int> = gpsLogDao.observeTotalLogCount()

    private var activeCallback: LocationCallback? = null
    private var activeBalancedCallback: LocationCallback? = null
    private var activeNetworkListener: LocationListener? = null
    private var activeGpsListener: LocationListener? = null
    private var watchdogJob: Job? = null
    private val locationIngestLock = Any()
    @Volatile
    private var activeTrackingGameId: String? = null
    @Volatile
    private var lastFixMillis: Long = 0L
    @Volatile
    private var lastHighAccuracyFixMillis: Long = 0L
    @Volatile
    private var lastAcceptedFixEpochMillis: Long = 0L

    fun attachBackendSyncGateway(
        gateway: FirestoreGpsSyncGateway,
        onlineModeProvider: () -> Boolean,
    ) {
        gpsSyncGateway = gateway
        isOnlineModeProvider = onlineModeProvider
    }

    fun observeLogsForGame(gameId: String): Flow<List<GpsLogPoint>> =
        gpsLogDao.observeLogsForGame(gameId).map { list -> list.map { it.toDomain() } }

    suspend fun getLatestRecordedPoint(gameId: String, playerId: String? = null): GpsLogPoint? {
        val entity = if (!playerId.isNullOrBlank()) {
            gpsLogDao.getLatestLogForPlayer(gameId, playerId) ?: gpsLogDao.getLatestLogForGame(gameId)
        } else {
            gpsLogDao.getLatestLogForGame(gameId)
        }
        return entity?.toDomain()
    }

    fun hasLocationPermissionNow(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun isDeviceLocationEnabledNow(): Boolean {
        return runCatching {
            androidx.core.location.LocationManagerCompat.isLocationEnabled(
                appContext.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
            )
        }.getOrDefault(true)
    }

    fun updatePermissionState(hasLocation: Boolean, hasNotification: Boolean) {
        val deviceLocEnabled = isDeviceLocationEnabledNow()
        _gpsStatus.update { current ->
            val nextSignal = when {
                !hasLocation -> GpsSignalState.PERMISSION_DENIED
                !deviceLocEnabled -> GpsSignalState.SIGNAL_LOST
                current.isTrackingActive && current.isLowAccuracy -> GpsSignalState.WEAK_SIGNAL
                current.isTrackingActive -> GpsSignalState.ACTIVE
                else -> GpsSignalState.STOPPED
            }
            current.copy(
                hasLocationPermission = hasLocation,
                hasNotificationPermission = hasNotification,
                isDeviceLocationEnabled = deviceLocEnabled,
                signalState = nextSignal,
                errorMessage = if (!hasLocation) {
                    "位置情報権限が未許可です（設定または権限ダイアログから許可してください）"
                } else if (!deviceLocEnabled) {
                    "端末の位置情報（GPS）が無効です（OS設定から有効にしてください）"
                } else if (current.signalState == GpsSignalState.PERMISSION_DENIED || current.signalState == GpsSignalState.SIGNAL_LOST) {
                    null
                } else {
                    current.errorMessage
                },
            )
        }
    }

    fun updateServiceRunning(running: Boolean) {
        _gpsStatus.update { current ->
            val nextSignal = when {
                !current.hasLocationPermission -> GpsSignalState.PERMISSION_DENIED
                running && current.signalState == GpsSignalState.STOPPED -> GpsSignalState.ACQUIRING
                !running && current.isTrackingActive -> current.signalState
                !running -> GpsSignalState.STOPPED
                else -> current.signalState
            }
            current.copy(
                isBackgroundServiceRunning = running,
                isTrackingActive = running,
                signalState = nextSignal,
            )
        }
    }

    @Suppress("MissingPermission")
    fun startActiveTracking(
        gameId: String,
        playerId: String,
        playerName: String,
        teamId: String?,
        role: PlayerRole?,
        intervalSeconds: Int,
        gpsConsentGrantedProvider: () -> Boolean,
        isOnlineProvider: () -> Boolean,
        onLocationSaved: suspend (GpsLogPoint) -> Unit = {},
    ) {
        val hasPerm = hasLocationPermissionNow()
        if (!hasPerm) {
            updatePermissionState(hasLocation = false, hasNotification = _gpsStatus.value.hasNotificationPermission)
            return
        }
        stopActiveTracking(keepStoppedState = false)
        activeTrackingGameId = gameId
        synchronized(locationIngestLock) {
            lastFixMillis = 0L
            lastHighAccuracyFixMillis = 0L
            lastAcceptedFixEpochMillis = 0L
        }

        // 直近の有効位置がRoomに保存されていればステータスへ復元（地下鉄突入後や再起動時にも保持）
        repoScope.launch {
            if (_gpsStatus.value.lastLatitude == null) {
                val prior = getLatestRecordedPoint(gameId, playerId)
                if (prior != null && isValidCoordinate(prior.latitude, prior.longitude)) {
                    synchronized(locationIngestLock) {
                        if (lastAcceptedFixEpochMillis == 0L) {
                            lastAcceptedFixEpochMillis = prior.recordedAtMillis
                        }
                    }
                    _gpsStatus.update { current ->
                        if (current.lastLatitude != null) current
                        else current.copy(
                            lastAccuracyMeters = prior.accuracyMeters,
                            lastUpdatedMillis = prior.recordedAtMillis,
                            lastLatitude = prior.latitude,
                            lastLongitude = prior.longitude,
                            lastAltitudeMeters = prior.altitudeMeters,
                            lastSpeedMps = prior.speedMps,
                            lastBearingDegrees = prior.bearingDegrees,
                        )
                    }
                }
            }
        }

        val safeIntervalMillis = intervalSeconds.coerceIn(5, 120) * 1000L
        val highAccuracyRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, safeIntervalMillis)
            .setMinUpdateIntervalMillis((safeIntervalMillis / 2L).coerceAtLeast(3_000L))
            .setMaxUpdateDelayMillis(safeIntervalMillis)
            .build()
        val balancedNetworkRequest = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, safeIntervalMillis)
            .setMinUpdateIntervalMillis((safeIntervalMillis / 2L).coerceAtLeast(5_000L))
            .setMaxUpdateDelayMillis(safeIntervalMillis)
            .build()

        _gpsStatus.update {
            it.copy(
                hasLocationPermission = true,
                isTrackingActive = true,
                signalState = GpsSignalState.ACQUIRING,
                errorMessage = null,
            )
        }

        val highCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val location = result.lastLocation ?: return
                processIncomingLocation(
                    location = location,
                    isFallbackProvider = false,
                    gameId = gameId,
                    playerId = playerId,
                    playerName = playerName,
                    teamId = teamId,
                    role = role,
                    gpsConsentGrantedProvider = gpsConsentGrantedProvider,
                    isOnlineProvider = isOnlineProvider,
                    onLocationSaved = onLocationSaved,
                )
            }

            override fun onLocationAvailability(availability: LocationAvailability) {
                if (!availability.isLocationAvailable && System.currentTimeMillis() - lastFixMillis > 15_000L) {
                    markSignalUnavailable("GPS・ネットワーク測位を一時取得できません（直近の取得位置を保持）")
                }
            }
        }
        activeCallback = highCallback

        val balancedCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val location = result.lastLocation ?: return
                processIncomingLocation(
                    location = location,
                    isFallbackProvider = true,
                    gameId = gameId,
                    playerId = playerId,
                    playerName = playerName,
                    teamId = teamId,
                    role = role,
                    gpsConsentGrantedProvider = gpsConsentGrantedProvider,
                    isOnlineProvider = isOnlineProvider,
                    onLocationSaved = onLocationSaved,
                )
            }
        }
        activeBalancedCallback = balancedCallback

        try {
            fusedClient.requestLocationUpdates(highAccuracyRequest, highCallback, Looper.getMainLooper())
            fusedClient.requestLocationUpdates(balancedNetworkRequest, balancedCallback, Looper.getMainLooper())
            // 開始直後に現在位置を1回リクエスト（取得できなくても既存座標は偽造しない）
            fusedClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener { initialLoc ->
                    if (initialLoc != null) {
                        processIncomingLocation(
                            location = initialLoc,
                            isFallbackProvider = false,
                            gameId = gameId,
                            playerId = playerId,
                            playerName = playerName,
                            teamId = teamId,
                            role = role,
                            gpsConsentGrantedProvider = gpsConsentGrantedProvider,
                            isOnlineProvider = isOnlineProvider,
                            onLocationSaved = onLocationSaved,
                        )
                    }
                }
                .addOnFailureListener {
                    // BALANCED側での測位を試みる
                    fusedClient.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
                        .addOnSuccessListener { fallbackLoc ->
                            if (fallbackLoc != null) {
                                processIncomingLocation(
                                    location = fallbackLoc,
                                    isFallbackProvider = true,
                                    gameId = gameId,
                                    playerId = playerId,
                                    playerName = playerName,
                                    teamId = teamId,
                                    role = role,
                                    gpsConsentGrantedProvider = gpsConsentGrantedProvider,
                                    isOnlineProvider = isOnlineProvider,
                                    onLocationSaved = onLocationSaved,
                                )
                            } else {
                                markSignalUnavailable("GPS・ネットワーク測位に失敗しました")
                            }
                        }
                        .addOnFailureListener { err ->
                            markSignalUnavailable(err.localizedMessage ?: "GPS初期測位に失敗しました")
                        }
                }
        } catch (se: SecurityException) {
            _gpsStatus.update {
                it.copy(
                    hasLocationPermission = false,
                    isTrackingActive = false,
                    signalState = GpsSignalState.PERMISSION_DENIED,
                    errorMessage = "位置情報へのアクセス権限がありません",
                )
            }
            return
        }

        // 地下鉄・地下街などGPS衛星が届かない環境向けに LocationManager のネットワーク位置情報も併用
        runCatching {
            val locationManager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            if (locationManager != null) {
                val networkListener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        processIncomingLocation(
                            location = location,
                            isFallbackProvider = true,
                            gameId = gameId,
                            playerId = playerId,
                            playerName = playerName,
                            teamId = teamId,
                            role = role,
                            gpsConsentGrantedProvider = gpsConsentGrantedProvider,
                            isOnlineProvider = isOnlineProvider,
                            onLocationSaved = onLocationSaved,
                        )
                    }

                    @Deprecated("Deprecated in Android API")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                    override fun onProviderEnabled(provider: String) = Unit
                    override fun onProviderDisabled(provider: String) = Unit
                }
                if (locationManager.allProviders.contains(LocationManager.NETWORK_PROVIDER)) {
                    locationManager.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER,
                        safeIntervalMillis,
                        0f,
                        networkListener,
                        Looper.getMainLooper(),
                    )
                    activeNetworkListener = networkListener
                }

                val gpsListener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        processIncomingLocation(
                            location = location,
                            isFallbackProvider = false,
                            gameId = gameId,
                            playerId = playerId,
                            playerName = playerName,
                            teamId = teamId,
                            role = role,
                            gpsConsentGrantedProvider = gpsConsentGrantedProvider,
                            isOnlineProvider = isOnlineProvider,
                            onLocationSaved = onLocationSaved,
                        )
                    }

                    @Deprecated("Deprecated in Android API")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                    override fun onProviderEnabled(provider: String) = Unit
                    override fun onProviderDisabled(provider: String) = Unit
                }
                if (locationManager.allProviders.contains(LocationManager.GPS_PROVIDER)) {
                    locationManager.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER,
                        safeIntervalMillis,
                        0f,
                        gpsListener,
                        Looper.getMainLooper(),
                    )
                    activeGpsListener = gpsListener
                }
            }
        }

        val timeoutThresholdMs = maxOf(25_000L, safeIntervalMillis * 2L + 5_000L)
        val startedAtMs = System.currentTimeMillis()
        watchdogJob?.cancel()
        watchdogJob = repoScope.launch {
            while (isActive && activeTrackingGameId == gameId) {
                delay(safeIntervalMillis)
                if (!hasLocationPermissionNow()) {
                    _gpsStatus.update {
                        it.copy(
                            hasLocationPermission = false,
                            isTrackingActive = false,
                            signalState = GpsSignalState.PERMISSION_DENIED,
                            errorMessage = "位置情報の権限が取り消されました",
                        )
                    }
                    break
                }
                val refMillis = if (lastFixMillis > 0L) lastFixMillis else startedAtMs
                if (System.currentTimeMillis() - refMillis > timeoutThresholdMs) {
                    markSignalUnavailable("新しい位置情報を取得できません（最後に取得した位置を保持中）")
                }
            }
        }
    }

    fun stopActiveTracking(keepStoppedState: Boolean = true) {
        activeTrackingGameId = null
        watchdogJob?.cancel()
        watchdogJob = null
        activeCallback?.let { cb ->
            runCatching { fusedClient.removeLocationUpdates(cb) }
        }
        activeCallback = null
        activeBalancedCallback?.let { cb ->
            runCatching { fusedClient.removeLocationUpdates(cb) }
        }
        activeBalancedCallback = null
        val locationManager = runCatching {
            appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        }.getOrNull()
        activeNetworkListener?.let { listener ->
            runCatching { locationManager?.removeUpdates(listener) }
        }
        activeNetworkListener = null
        activeGpsListener?.let { listener ->
            runCatching { locationManager?.removeUpdates(listener) }
        }
        activeGpsListener = null
        if (keepStoppedState) {
            _gpsStatus.update { current ->
                current.copy(
                    isTrackingActive = false,
                    isBackgroundServiceRunning = false,
                    signalState = if (current.hasLocationPermission) GpsSignalState.STOPPED else GpsSignalState.PERMISSION_DENIED,
                )
            }
        }
    }

    private fun resolveFixEpochMillis(location: Location, nowMillis: Long): Long {
        if (location.elapsedRealtimeNanos > 0L) {
            val ageMillis = ((SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000L)
                .coerceAtLeast(0L)
            if (ageMillis <= 7L * 24L * 3600L * 1000L) {
                return (nowMillis - ageMillis).coerceAtMost(nowMillis)
            }
        }
        val locTime = location.time
        return if (locTime in 1_500_000_000_000L..(nowMillis + 60_000L)) {
            locTime.coerceAtMost(nowMillis)
        } else {
            nowMillis
        }
    }

    private fun processIncomingLocation(
        location: Location,
        isFallbackProvider: Boolean,
        gameId: String,
        playerId: String,
        playerName: String,
        teamId: String?,
        role: PlayerRole?,
        gpsConsentGrantedProvider: () -> Boolean,
        isOnlineProvider: () -> Boolean,
        onLocationSaved: suspend (GpsLogPoint) -> Unit,
    ) {
        if (activeTrackingGameId != gameId) return
        if (!isValidCoordinate(location.latitude, location.longitude)) {
            if (System.currentTimeMillis() - lastFixMillis > 15_000L) {
                markSignalUnavailable("有効な位置座標を取得できませんでした（直近の有効位置を保持）")
            }
            return
        }

        val now = System.currentTimeMillis()
        val fixEpochMillis = resolveFixEpochMillis(location, now)
        val fixAgeMs = (now - fixEpochMillis).coerceAtLeast(0L)
        if (fixAgeMs > 60_000L) {
            // OSキャッシュの古い測位結果は新しい測位として記録しない
            return
        }

        val isNetworkBased = isFallbackProvider || location.provider == LocationManager.NETWORK_PROVIDER
        val accepted = synchronized(locationIngestLock) {
            // 直近15秒以内に高精度GPSが取れている場合は粗いネットワーク測位で上書きしない
            if (isNetworkBased &&
                (now - lastHighAccuracyFixMillis) < 15_000L &&
                location.accuracy > 80f
            ) {
                false
            } else if (lastAcceptedFixEpochMillis > 0L && fixEpochMillis <= lastAcceptedFixEpochMillis) {
                false
            } else {
                lastAcceptedFixEpochMillis = fixEpochMillis
                lastFixMillis = now
                if (!isNetworkBased) {
                    lastHighAccuracyFixMillis = now
                }
                true
            }
        }
        if (!accepted) return

        handleFreshLocation(
            location = location,
            recordedAtMillis = fixEpochMillis,
            gameId = gameId,
            playerId = playerId,
            playerName = playerName,
            teamId = teamId,
            role = role,
            gpsConsentGranted = gpsConsentGrantedProvider(),
            isOnline = isOnlineProvider(),
            onLocationSaved = onLocationSaved,
        )
    }

    private fun handleFreshLocation(
        location: Location,
        recordedAtMillis: Long,
        gameId: String,
        playerId: String,
        playerName: String,
        teamId: String?,
        role: PlayerRole?,
        gpsConsentGranted: Boolean,
        isOnline: Boolean,
        onLocationSaved: suspend (GpsLogPoint) -> Unit,
    ) {
        val (mx, my) = latLngToNormalizedMap(location.latitude, location.longitude)
        val isWeak = location.accuracy > 50f
        val point = GpsLogPoint(
            gameId = gameId,
            playerId = playerId,
            playerName = playerName,
            latitude = location.latitude,
            longitude = location.longitude,
            mapX = mx,
            mapY = my,
            accuracyMeters = location.accuracy,
            speedMps = if (location.hasSpeed()) location.speed else null,
            recordedAtMillis = recordedAtMillis,
            isSynced = false,
            teamId = teamId,
            role = role,
            gpsConsentGranted = gpsConsentGranted,
            altitudeMeters = if (location.hasAltitude()) location.altitude else null,
            bearingDegrees = if (location.hasBearing()) location.bearing else null,
            syncStatus = GpsSyncStatus.PENDING,
            isWeakSignal = isWeak,
        )

        repoScope.launch {
            val insertedId = recordPointToRoom(point)
            val savedPoint = point.copy(id = insertedId)
            onLocationSaved(savedPoint)
            if (isOnline) {
                val result = syncPendingLogsBatch(isOnline = true)
                if (result.hadError || result.hasRemaining) {
                    GpsSyncScheduler.enqueueOneTimeSync(appContext)
                }
            } else {
                GpsSyncScheduler.enqueueOneTimeSync(appContext)
            }
        }
    }

    private fun markSignalUnavailable(message: String) {
        val now = System.currentTimeMillis()
        _gpsStatus.update { current ->
            if (!current.hasLocationPermission) return@update current
            current.copy(
                signalState = GpsSignalState.SIGNAL_LOST,
                lastFailureAtMillis = now,
                errorMessage = message,
            )
        }
    }

    private fun isValidCoordinate(lat: Double, lng: Double): Boolean =
        lat in -85.0..85.0 && lng in -180.0..180.0 && !(lat == 0.0 && lng == 0.0)

    @Suppress("MissingPermission")
    fun pollLastKnownLocation(
        gameId: String,
        playerId: String,
        playerName: String,
        shouldLogToRoom: Boolean,
        isOnline: Boolean,
        onLogged: (GpsLogPoint) -> Unit = {},
    ) {
        if (!_gpsStatus.value.hasLocationPermission) return
        try {
            fusedClient.lastLocation
                .addOnSuccessListener { location: Location? ->
                    if (location != null && isValidCoordinate(location.latitude, location.longitude)) {
                        val (mx, my) = latLngToNormalizedMap(location.latitude, location.longitude)
                        val isWeak = location.accuracy > 50f
                        val point = GpsLogPoint(
                            gameId = gameId,
                            playerId = playerId,
                            playerName = playerName,
                            latitude = location.latitude,
                            longitude = location.longitude,
                            mapX = mx,
                            mapY = my,
                            accuracyMeters = location.accuracy,
                            speedMps = if (location.hasSpeed()) location.speed else null,
                            recordedAtMillis = System.currentTimeMillis(),
                            isSynced = false,
                            altitudeMeters = if (location.hasAltitude()) location.altitude else null,
                            bearingDegrees = if (location.hasBearing()) location.bearing else null,
                            syncStatus = GpsSyncStatus.PENDING,
                            isWeakSignal = isWeak,
                        )
                        _gpsStatus.update {
                            it.copy(
                                isTrackingActive = true,
                                signalState = if (isWeak) GpsSignalState.WEAK_SIGNAL else GpsSignalState.ACTIVE,
                                lastAccuracyMeters = location.accuracy,
                                lastUpdatedMillis = point.recordedAtMillis,
                                lastLatitude = location.latitude,
                                lastLongitude = location.longitude,
                                lastAltitudeMeters = point.altitudeMeters,
                                lastSpeedMps = point.speedMps,
                                lastBearingDegrees = point.bearingDegrees,
                                errorMessage = if (isWeak) "GPS精度が低下しています（±${location.accuracy.toInt()}m）" else null,
                            )
                        }
                        if (shouldLogToRoom) {
                            onLogged(point)
                        }
                    } else {
                        markSignalUnavailable("現在地を取得できませんでした")
                    }
                }
                .addOnFailureListener { err ->
                    markSignalUnavailable(err.localizedMessage ?: "GPS取得に失敗しました")
                }
        } catch (se: SecurityException) {
            _gpsStatus.update {
                it.copy(
                    hasLocationPermission = false,
                    signalState = GpsSignalState.PERMISSION_DENIED,
                    errorMessage = "位置情報へのアクセス権限がありません",
                )
            }
        }
    }

    suspend fun recordPointToRoom(point: GpsLogPoint): Long {
        val insertedId = gpsLogDao.insertLog(GpsLogEntity.fromDomain(point))
        _gpsStatus.update {
            it.copy(
                isTrackingActive = true,
                signalState = if (point.isWeakSignal) GpsSignalState.WEAK_SIGNAL else GpsSignalState.ACTIVE,
                lastAccuracyMeters = point.accuracyMeters,
                lastUpdatedMillis = point.recordedAtMillis,
                lastLatitude = point.latitude,
                lastLongitude = point.longitude,
                lastAltitudeMeters = point.altitudeMeters,
                lastSpeedMps = point.speedMps,
                lastBearingDegrees = point.bearingDegrees,
                errorMessage = if (point.isWeakSignal) {
                    "GPS信号が弱い状態です（±${point.accuracyMeters.toInt()}m）"
                } else {
                    null
                },
            )
        }
        return insertedId
    }

    suspend fun syncPendingLogsBatch(isOnline: Boolean): GpsBatchSyncResult {
        if (!isOnline) {
            val remaining = gpsLogDao.getPendingOrFailedLogs(1).isNotEmpty()
            return GpsBatchSyncResult(uploadedCount = 0, hasRemaining = remaining, hadError = false)
        }
        val batch = gpsLogDao.getPendingOrFailedLogs(limit = 50)
        if (batch.isEmpty()) {
            return GpsBatchSyncResult(uploadedCount = 0, hasRemaining = false, hadError = false)
        }

        val gateway = gpsSyncGateway
        if (!isOnlineModeProvider() || gateway == null || !gateway.isConfigured) {
            gpsLogDao.markLogsSynced(batch.map { it.id }, System.currentTimeMillis())
            val remaining = gpsLogDao.getPendingOrFailedLogs(1).isNotEmpty()
            return GpsBatchSyncResult(uploadedCount = batch.size, hasRemaining = remaining, hadError = false)
        }

        val domainBatch = batch.map { it.toDomain() }
        return try {
            val res = gateway.uploadUnsyncedLogs(domainBatch)
            if (res.isSuccess) {
                val uploadedIds = res.getOrDefault(emptyList())
                if (uploadedIds.isNotEmpty()) {
                    gpsLogDao.markLogsSynced(uploadedIds, System.currentTimeMillis())
                }
                val skippedIds = batch.map { it.id }.filterNot { it in uploadedIds }
                if (skippedIds.isNotEmpty()) {
                    gpsLogDao.markLogsFailed(skippedIds)
                }
                val remaining = gpsLogDao.getPendingOrFailedLogs(1).isNotEmpty()
                GpsBatchSyncResult(
                    uploadedCount = uploadedIds.size,
                    hasRemaining = remaining,
                    hadError = skippedIds.isNotEmpty(),
                )
            } else {
                gpsLogDao.markLogsFailed(batch.map { it.id })
                GpsBatchSyncResult(uploadedCount = 0, hasRemaining = true, hadError = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            gpsLogDao.markLogsFailed(batch.map { it.id })
            GpsBatchSyncResult(uploadedCount = 0, hasRemaining = true, hadError = true)
        }
    }

    suspend fun flushUnsyncedLogsToBackend(isOnline: Boolean): Int {
        if (!isOnline) return 0
        var totalUploaded = 0
        var iterations = 0
        while (iterations < 20) {
            iterations++
            val result = syncPendingLogsBatch(isOnline = true)
            totalUploaded += result.uploadedCount
            if (result.hadError || !result.hasRemaining || result.uploadedCount == 0) {
                break
            }
        }
        return totalUploaded
    }

    suspend fun clearAllLocalLogs() {
        gpsLogDao.clearAllLogs()
    }

    fun latLngToNormalizedMap(lat: Double, lng: Double): Pair<Float, Float> {
        val minLat = 35.615
        val maxLat = 35.745
        val minLng = 139.675
        val maxLng = 139.815
        val x = ((lng - minLng) / (maxLng - minLng)).toFloat().coerceIn(0.08f, 0.92f)
        val y = (1.0 - (lat - minLat) / (maxLat - minLat)).toFloat().coerceIn(0.08f, 0.92f)
        val isTokyoArea = abs(lat - 35.68) < 1.0 && abs(lng - 139.75) < 1.0
        return if (isTokyoArea) x to y else 0.29f to 0.72f
    }

    fun simulateDemoStep(
        gameId: String,
        playerId: String,
        playerName: String,
        stationIndex: Int,
        isOnline: Boolean,
    ): GpsLogPoint {
        val stations = TokyoTransitCatalog.yamanoteAndCoreStations
        val station = stations[stationIndex % stations.size]
        val accuracy = if (stationIndex % 5 == 0) 42f else 8.5f
        return GpsLogPoint(
            gameId = gameId,
            playerId = playerId,
            playerName = playerName,
            latitude = station.latitude,
            longitude = station.longitude,
            mapX = station.mapX,
            mapY = station.mapY,
            accuracyMeters = accuracy,
            speedMps = 11.2f,
            recordedAtMillis = System.currentTimeMillis(),
            isSynced = isOnline,
            syncStatus = if (isOnline) GpsSyncStatus.SYNCED else GpsSyncStatus.PENDING,
            isWeakSignal = accuracy > 50f,
        )
    }
}
