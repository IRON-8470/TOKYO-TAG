package com.example.service

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.MainActivity
import com.example.R
import com.example.TokyoTagApp
import com.example.data.sync.GpsSyncScheduler
import com.example.domain.model.AppPlayMode
import com.example.domain.model.AppSettingsState
import com.example.domain.model.GameSession
import com.example.domain.model.GameStatus
import com.example.domain.model.GpsSignalState
import com.example.domain.model.PlayerRole
import com.example.ui.map.OsmNetworkMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class LocationTrackingService : Service() {

    companion object {
        const val ACTION_START = "com.example.action.START_LOCATION_TRACKING"
        const val ACTION_STOP = "com.example.action.STOP_LOCATION_TRACKING"
        const val EXTRA_GAME_ID = "extra_game_id"
        const val EXTRA_GAME_TITLE = "extra_game_title"
        const val EXTRA_PLAYER_ID = "extra_player_id"
        const val EXTRA_PLAYER_NAME = "extra_player_name"
        const val EXTRA_TEAM_ID = "extra_team_id"
        const val EXTRA_PLAYER_ROLE = "extra_player_role"
        const val EXTRA_INTERVAL_SEC = "extra_interval_sec"

        fun start(
            context: Context,
            gameId: String,
            gameTitle: String,
            playerId: String = "local_player_self",
            playerName: String = "あなた",
            teamId: String? = null,
            role: PlayerRole? = null,
            intervalSeconds: Int,
        ) {
            val intent = Intent(context, LocationTrackingService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_GAME_ID, gameId)
                putExtra(EXTRA_GAME_TITLE, gameTitle)
                putExtra(EXTRA_PLAYER_ID, playerId)
                putExtra(EXTRA_PLAYER_NAME, playerName)
                putExtra(EXTRA_TEAM_ID, teamId)
                putExtra(EXTRA_PLAYER_ROLE, role?.name)
                putExtra(EXTRA_INTERVAL_SEC, intervalSeconds)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, LocationTrackingService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var settingsMonitorJob: Job? = null
    private var sessionMonitorJob: Job? = null
    private var statusMonitorJob: Job? = null
    private var publishLoopJob: Job? = null
    private var activeGameId: String? = null
    private var activeGameTitle: String = "TOKYO TAG"

    @Volatile
    private var latestSettings: AppSettingsState = AppSettingsState()

    @Volatile
    private var latestDetailedSession: GameSession? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopTracking(reasonText = null)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val gameId = intent.getStringExtra(EXTRA_GAME_ID) ?: return START_NOT_STICKY
                val gameTitle = intent.getStringExtra(EXTRA_GAME_TITLE) ?: "TOKYO TAG"
                val playerId = intent.getStringExtra(EXTRA_PLAYER_ID)?.takeIf { it.isNotBlank() } ?: "local_player_self"
                val playerName = intent.getStringExtra(EXTRA_PLAYER_NAME)?.takeIf { it.isNotBlank() } ?: "あなた"
                val teamId = intent.getStringExtra(EXTRA_TEAM_ID)?.takeIf { it.isNotBlank() }
                val role = intent.getStringExtra(EXTRA_PLAYER_ROLE)?.let { raw ->
                    enumValues<PlayerRole>().firstOrNull { it.name == raw }
                }
                val intervalSec = intent.getIntExtra(EXTRA_INTERVAL_SEC, 10).coerceIn(5, 120)

                val container = (application as? TokyoTagApp)?.container
                if (container == null || !container.locationRepository.hasLocationPermissionNow()) {
                    container?.locationRepository?.updatePermissionState(
                        hasLocation = false,
                        hasNotification = container.locationRepository.gpsStatus.value.hasNotificationPermission,
                    )
                    stopSelf()
                    return START_NOT_STICKY
                }

                activeGameId = gameId
                activeGameTitle = gameTitle
                startForegroundNotification(gameTitle, "GPS位置情報を記録中（${intervalSec}秒間隔）")
                startTrackingPipeline(
                    gameId = gameId,
                    gameTitle = gameTitle,
                    playerId = playerId,
                    playerName = playerName,
                    teamId = teamId,
                    role = role,
                    intervalSec = intervalSec,
                )
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundNotification(gameTitle: String, contentText: String) {
        val app = application as? TokyoTagApp
        app?.container?.notificationHelper?.ensureChannels()

        val notification = buildTrackingNotification(
            title = "TOKYO TAG GPS記録中",
            text = "$gameTitle — $contentText",
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NotificationHelper.TRACKING_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
        } else {
            startForeground(NotificationHelper.TRACKING_NOTIFICATION_ID, notification)
        }
        app?.container?.locationRepository?.updateServiceRunning(true)
    }

    private fun buildTrackingNotification(title: String, text: String) = run {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        NotificationCompat.Builder(this, NotificationHelper.CHANNEL_TRACKING)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun updateOngoingNotificationText(title: String, text: String) {
        val app = application as? TokyoTagApp ?: return
        if (!app.container.locationRepository.gpsStatus.value.hasNotificationPermission) return
        runCatching {
            NotificationManagerCompat.from(this)
                .notify(NotificationHelper.TRACKING_NOTIFICATION_ID, buildTrackingNotification(title, text))
        }
    }

    private fun startTrackingPipeline(
        gameId: String,
        gameTitle: String,
        playerId: String,
        playerName: String,
        teamId: String?,
        role: PlayerRole?,
        intervalSec: Int,
    ) {
        val container = (application as? TokyoTagApp)?.container ?: return
        val locationRepo = container.locationRepository

        settingsMonitorJob?.cancel()
        settingsMonitorJob = serviceScope.launch {
            container.preferencesDataStore.settingsFlow.collect { prefs ->
                latestSettings = prefs
            }
        }

        locationRepo.startActiveTracking(
            gameId = gameId,
            playerId = playerId,
            playerName = playerName,
            teamId = teamId,
            role = role,
            intervalSeconds = intervalSec,
            gpsConsentGrantedProvider = {
                val prefs = latestSettings
                prefs.privacy.consentPostGameRouteHistory && prefs.privacy.shareRouteWithParticipants
            },
            isOnlineProvider = {
                OsmNetworkMonitor.isOnlineNow(applicationContext) &&
                    !container.gameRepository.simulatedOffline.value
            },
            onLocationSaved = { point ->
                val settings = latestSettings
                val onlineNow = OsmNetworkMonitor.isOnlineNow(applicationContext) &&
                    !container.gameRepository.simulatedOffline.value
                if (settings.playMode == AppPlayMode.ONLINE_FIREBASE && onlineNow) {
                    container.firestoreGameRepository.syncTeamLiveLocation(point)
                    container.firestoreGameRepository.syncOniLiveLocation(point)
                }
                val session = latestDetailedSession?.takeIf { it.id == gameId && it.status == GameStatus.ACTIVE }
                if (session != null && onlineNow) {
                    val uid = session.currentUserId.ifBlank { playerId }
                    val eligibility = com.example.domain.model.evaluatePublishEligibility(
                        session = session,
                        uid = uid,
                        latestPoint = point,
                        isOnline = true,
                        simulatedOffline = false,
                        nowMillis = System.currentTimeMillis(),
                        lastOnlineRecoveredAtMillis = 0L,
                    )
                    if (eligibility.shouldPublish) {
                        serviceScope.launch {
                            if (settings.playMode == AppPlayMode.LOCAL_DEMO) {
                                container.demoGameRepository.publishLocationSnapshotIfDue(gameId)
                            } else {
                                container.firestoreGameRepository.publishLocationSnapshotIfDue(gameId, 0L)
                            }
                        }
                    }
                }
            },
        )

        // ゲームステータス監視（詳細なメンバー・チーム・公開状態を含むセッション保持）：RUNNING以外になったら即時停止
        sessionMonitorJob?.cancel()
        sessionMonitorJob = serviceScope.launch {
            container.gameRepository.observeGameById(gameId).collect { session ->
                latestDetailedSession = session
                if (session != null && session.status != GameStatus.ACTIVE) {
                    stopTracking(reasonText = "ゲーム終了のためGPS記録を停止しました")
                    stopSelf()
                }
            }
        }

        // ステータス監視と通知更新
        statusMonitorJob?.cancel()
        statusMonitorJob = serviceScope.launch {
            locationRepo.gpsStatus.collect { status ->
                if (!status.isTrackingActive) return@collect
                val subtitle = when (status.signalState) {
                    GpsSignalState.PERMISSION_DENIED -> "位置情報の権限がありません"
                    GpsSignalState.SIGNAL_LOST -> "GPS信号待機中（端末内へ一時保存）"
                    GpsSignalState.WEAK_SIGNAL -> "GPS記録中（精度低下 ±${status.lastAccuracyMeters?.toInt() ?: 0}m）"
                    GpsSignalState.ACTIVE -> {
                        val pendingText = if (status.unsyncedLogCount > 0) " • 未同期${status.unsyncedLogCount}件" else ""
                        "GPS記録中（±${status.lastAccuracyMeters?.toInt() ?: 0}m$pendingText）"
                    }
                    else -> "GPS位置情報を記録中"
                }
                updateOngoingNotificationText("TOKYO TAG | $gameTitle", subtitle)
            }
        }

        // 逃走者の位置情報公開タイマー（GPSログとは完全に分離された公開処理）
        publishLoopJob?.cancel()
        publishLoopJob = serviceScope.launch {
            var lastOnlineState = OsmNetworkMonitor.isOnlineNow(applicationContext) && !container.gameRepository.simulatedOffline.value
            var lastOnlineRecoveredAt = 0L

            while (isActive) {
                val currentOnline = OsmNetworkMonitor.isOnlineNow(applicationContext) && !container.gameRepository.simulatedOffline.value
                if (!lastOnlineState && currentOnline) {
                    lastOnlineRecoveredAt = System.currentTimeMillis()
                }
                lastOnlineState = currentOnline

                val session = latestDetailedSession?.takeIf { it.id == gameId }
                    ?: container.gameRepository.activeGame.value?.takeIf { it.id == gameId && it.participants.isNotEmpty() }
                if (session != null && session.status == GameStatus.ACTIVE) {
                    val uid = session.currentUserId.ifBlank { playerId }
                    val latestPoint = container.locationRepository.getLatestRecordedPoint(gameId, uid)
                        ?: container.locationRepository.getLatestRecordedPoint(gameId, playerId)
                        ?: container.locationRepository.getLatestRecordedPoint(gameId, "local_player_self")
                    val now = System.currentTimeMillis()
                    if (latestSettings.playMode == AppPlayMode.LOCAL_DEMO) {
                        val demoEligible = com.example.domain.model.evaluatePublishEligibility(
                            session = session,
                            uid = uid,
                            latestPoint = latestPoint ?: com.example.domain.model.GpsLogPoint(
                                gameId = gameId,
                                playerId = uid,
                                playerName = playerName,
                                latitude = session.currentUser?.latitude ?: 35.6812,
                                longitude = session.currentUser?.longitude ?: 139.7671,
                                mapX = session.currentUser?.mapX ?: 0.72f,
                                mapY = session.currentUser?.mapY ?: 0.52f,
                                accuracyMeters = 10f,
                                speedMps = null,
                                recordedAtMillis = now,
                            ),
                            isOnline = currentOnline,
                            simulatedOffline = container.gameRepository.simulatedOffline.value,
                            nowMillis = now,
                            lastOnlineRecoveredAtMillis = 0L,
                        )
                        if (demoEligible.shouldPublish) {
                            container.demoGameRepository.publishLocationSnapshotIfDue(gameId)
                        }
                    } else {
                        val eligibility = com.example.domain.model.evaluatePublishEligibility(
                            session = session,
                            uid = uid,
                            latestPoint = latestPoint,
                            isOnline = currentOnline,
                            simulatedOffline = container.gameRepository.simulatedOffline.value,
                            nowMillis = now,
                            lastOnlineRecoveredAtMillis = lastOnlineRecoveredAt,
                        )
                        if (eligibility.shouldPublish) {
                            val pubResult = container.firestoreGameRepository.publishLocationSnapshotIfDue(gameId, lastOnlineRecoveredAt)
                            if (pubResult.isSuccess) {
                                lastOnlineRecoveredAt = 0L
                            }
                        }
                    }
                }
                delay(5_000L)
            }
        }
    }

    private fun stopTracking(reasonText: String?) {
        settingsMonitorJob?.cancel()
        sessionMonitorJob?.cancel()
        statusMonitorJob?.cancel()
        publishLoopJob?.cancel()
        latestDetailedSession = null
        val container = (application as? TokyoTagApp)?.container
        container?.locationRepository?.stopActiveTracking(keepStoppedState = true)
        GpsSyncScheduler.enqueueOneTimeSync(applicationContext)
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (!reasonText.isNullOrBlank()) {
            // 通知権限がある場合のみ停止通知を一時表示せず既存Foreground通知を除去済み
        }
    }

    override fun onDestroy() {
        stopTracking(reasonText = null)
        serviceScope.cancel()
        super.onDestroy()
    }
}
