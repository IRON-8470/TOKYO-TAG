package com.example.ui.screens.game

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.UserPreferencesDataStore
import com.example.data.repository.GameRepository
import com.example.data.repository.LocationRepository
import com.example.domain.model.GameSession
import com.example.domain.model.GameStatus
import com.example.domain.model.GpsStatus
import com.example.domain.model.SyncState
import com.example.service.LocationTrackingService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class ActiveGameUiState(
    val isLoading: Boolean = true,
    val session: GameSession? = null,
    val gpsStatus: GpsStatus = GpsStatus(),
    val syncState: SyncState = SyncState.LOCAL_DEMO,
    val unsyncedLogCount: Int = 0,
    val simulatedOffline: Boolean = false,
    val nowMillis: Long = System.currentTimeMillis(),
    val isBusy: Boolean = false,
    val feedbackBanner: String? = null,
    val isErrorFeedback: Boolean = false,
    val gpsDisplayState: UiGpsDisplayState = UiGpsDisplayState.NormalActive,
)

class ActiveGameViewModel(
    private val gameId: String,
    private val gameRepository: GameRepository,
    private val locationRepository: LocationRepository,
    private val preferencesDataStore: UserPreferencesDataStore,
) : ViewModel() {

    private val _nowMillis = MutableStateFlow(System.currentTimeMillis())
    private val _isBusy = MutableStateFlow(false)
    private val _feedback = MutableStateFlow<Pair<String, Boolean>?>(null)
    private val debounceEvaluator = StatusDebounceEvaluator()
    private var lastAutoTimeoutAttemptAtMillis = 0L
    private var isAutoTimeoutInFlight = false

    private val sessionLoadFlow = gameRepository.observeGameById(gameId)
        .map<GameSession?, Pair<Boolean, GameSession?>> { session -> false to session }
        .onStart { emit(true to null) }

    val uiState: StateFlow<ActiveGameUiState> = combine(
        sessionLoadFlow,
        locationRepository.gpsStatus,
        gameRepository.syncState,
        locationRepository.unsyncedCount,
        gameRepository.simulatedOffline,
        _nowMillis,
        _isBusy,
        _feedback,
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val loadPair = values[0] as Pair<Boolean, GameSession?>
        val gps = values[1] as GpsStatus
        val sync = values[2] as SyncState
        val unsynced = values[3] as Int
        val offline = values[4] as Boolean
        val now = values[5] as Long
        val busy = values[6] as Boolean
        @Suppress("UNCHECKED_CAST")
        val fb = values[7] as Pair<String, Boolean>?

        val gpsDisplay = debounceEvaluator.evaluateGps(gps, gps.isTrackingActive)

        ActiveGameUiState(
            isLoading = loadPair.first,
            session = loadPair.second,
            gpsStatus = gps,
            syncState = sync,
            unsyncedLogCount = unsynced,
            simulatedOffline = offline,
            nowMillis = now,
            isBusy = busy,
            feedbackBanner = fb?.first,
            isErrorFeedback = fb?.second ?: false,
            gpsDisplayState = gpsDisplay,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ActiveGameUiState(),
    )

    init {
        viewModelScope.launch {
            while (isActive) {
                _nowMillis.value = System.currentTimeMillis()
                delay(1000L)
            }
        }
    }

    fun updatePermissionFlags(hasLocation: Boolean, hasNotification: Boolean) {
        locationRepository.updatePermissionState(hasLocation, hasNotification)
    }

    fun startForegroundTrackingIfPermitted(context: Context) {
        val session = uiState.value.session ?: return
        val gps = uiState.value.gpsStatus
        if (session.status != GameStatus.ACTIVE) return
        if (gps.hasLocationPermission && session.rules.locationRule.gpsLoggingEnabled) {
            val me = session.currentUser
            LocationTrackingService.start(
                context = context,
                gameId = session.id,
                gameTitle = session.title,
                playerId = me?.id ?: session.currentUserId,
                playerName = me?.name ?: "あなた",
                teamId = me?.teamId,
                role = me?.role,
                intervalSeconds = session.rules.locationRule.gpsUpdateIntervalSeconds,
            )
        }
    }

    fun stopForegroundTracking(context: Context) {
        LocationTrackingService.stop(context)
    }

    fun clearFeedback() {
        _feedback.value = null
    }

    fun requestCaptureTeam(teamId: String) {
        viewModelScope.launch {
            _isBusy.value = true
            gameRepository.requestCaptureTeam(gameId, teamId)
                .onSuccess {
                    _isBusy.value = false
                    _feedback.value = "対象チームへ確保確認を送信しました（逃走者側の確認待ち）" to false
                }
                .onFailure { err ->
                    _isBusy.value = false
                    _feedback.value = (err.message ?: "確保確認の送信に失敗しました") to true
                }
        }
    }

    fun confirmCaptureTeam(teamId: String? = null, onGameEnded: (String) -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            gameRepository.confirmCaptureTeam(gameId, teamId)
                .onSuccess { updated ->
                    _isBusy.value = false
                    if (updated.status != GameStatus.ACTIVE) {
                        onGameEnded(updated.id)
                    } else {
                        _feedback.value = "確保が確認され、チーム捕獲が確定しました！" to false
                    }
                }
                .onFailure { err ->
                    _isBusy.value = false
                    _feedback.value = (err.message ?: "確保の確定に失敗しました") to true
                }
        }
    }

    fun reportMissionComplete(missionId: String, photoUri: String?) {
        viewModelScope.launch {
            _isBusy.value = true
            gameRepository.reportMissionComplete(gameId, missionId, photoUri)
                .onSuccess {
                    _isBusy.value = false
                    _feedback.value = "ミッション達成を記録し、報酬を確認しました。" to false
                }
                .onFailure { err ->
                    _isBusy.value = false
                    _feedback.value = (err.message ?: "送信に失敗しました") to true
                }
        }
    }

    fun issueNextMission() {
        viewModelScope.launch {
            gameRepository.issueNextMission(gameId)
                .onSuccess { _feedback.value = "新しいミッションが発行されました。" to false }
                .onFailure { err -> _feedback.value = (err.message ?: "発行できませんでした") to true }
        }
    }

    fun useReward(rewardId: String, onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            gameRepository.useReward(gameId, rewardId)
                .onSuccess {
                    _isBusy.value = false
                    _feedback.value = "権利の使用が確定し、効果を適用しました。" to false
                    onComplete()
                }
                .onFailure { err ->
                    _isBusy.value = false
                    _feedback.value = (err.message ?: "使用できませんでした") to true
                    onComplete()
                }
        }
    }

    fun publishSnapshotNow() {
        viewModelScope.launch {
            gameRepository.publishLocationSnapshotNow(gameId)
                .onSuccess { _feedback.value = "位置情報スナップショットを更新しました。" to false }
                .onFailure { err -> _feedback.value = (err.message ?: "更新エラー") to true }
        }
    }

    fun switchDemoPerspective() {
        viewModelScope.launch {
            gameRepository.switchDemoPerspectiveRole(gameId)
                .onSuccess { session ->
                    val role = session.currentUser?.role?.labelJa ?: ""
                    _feedback.value = "デモ視点を「$role」に切り替えました。" to false
                }
        }
    }

    fun toggleSimulatedOffline() {
        val next = !uiState.value.simulatedOffline
        gameRepository.setSimulatedOffline(next)
        viewModelScope.launch {
            if (!next) {
                val flushed = locationRepository.flushUnsyncedLogsToBackend(isOnline = true)
                _feedback.value = if (flushed > 0) {
                    "オンライン復帰：未送信GPSログ ${flushed}件を同期しました。" to false
                } else {
                    "オンライン状態に戻りました。" to false
                }
            } else {
                _feedback.value = "オフライン状態：重要な操作はサーバー応答まで確定しません。" to true
            }
        }
    }

    fun triggerAutoTimeoutIfNeeded(context: Context, onEnded: (String) -> Unit) {
        val session = uiState.value.session ?: return
        if (session.status != GameStatus.ACTIVE) return
        val now = System.currentTimeMillis()
        if (now < session.endTimeMillis) return
        if (isAutoTimeoutInFlight || now - lastAutoTimeoutAttemptAtMillis < 4_000L) return

        isAutoTimeoutInFlight = true
        lastAutoTimeoutAttemptAtMillis = now
        viewModelScope.launch {
            try {
                gameRepository.finishGameByTimeout(gameId).onSuccess { ended ->
                    if (ended.status != GameStatus.ACTIVE) {
                        stopForegroundTracking(context)
                        onEnded(ended.id)
                    }
                }
            } finally {
                isAutoTimeoutInFlight = false
            }
        }
    }

    fun finishByTimeout(context: Context, onEnded: (String) -> Unit) {
        viewModelScope.launch {
            gameRepository.finishGameByTimeout(gameId)
                .onSuccess { ended ->
                    if (ended.status != GameStatus.ACTIVE) {
                        stopForegroundTracking(context)
                        onEnded(ended.id)
                    }
                }
                .onFailure { err ->
                    _feedback.value = (err.message ?: "終了処理に失敗しました") to true
                }
        }
    }

    fun abortGame(context: Context, onEnded: (String) -> Unit) {
        viewModelScope.launch {
            stopForegroundTracking(context)
            gameRepository.abortGame(gameId).onSuccess {
                onEnded(it.id)
            }
        }
    }

    companion object {
        fun factory(
            gameId: String,
            gameRepository: GameRepository,
            locationRepository: LocationRepository,
            preferencesDataStore: UserPreferencesDataStore,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ActiveGameViewModel(
                    gameId = gameId,
                    gameRepository = gameRepository,
                    locationRepository = locationRepository,
                    preferencesDataStore = preferencesDataStore,
                ) as T
            }
        }
    }
}
