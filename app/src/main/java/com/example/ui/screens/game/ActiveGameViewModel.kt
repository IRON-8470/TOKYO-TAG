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
import com.example.domain.model.PlayerRole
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
import java.util.concurrent.atomic.AtomicLong

data class FeedbackPopup(
    val id: Long,
    val message: String,
    val isError: Boolean,
)

data class ActiveGameUiState(
    val isLoading: Boolean = true,
    val session: GameSession? = null,
    val gpsStatus: GpsStatus = GpsStatus(),
    val syncState: SyncState = SyncState.LOCAL_DEMO,
    val unsyncedLogCount: Int = 0,
    val simulatedOffline: Boolean = false,
    val isNetworkOnline: Boolean = true,
    val nowMillis: Long = System.currentTimeMillis(),
    val isBusy: Boolean = false,
    val feedbackPopup: FeedbackPopup? = null,
    val gpsDisplayState: UiGpsDisplayState = UiGpsDisplayState.NormalActive,
) {
    val isOffline: Boolean
        get() = simulatedOffline || !isNetworkOnline || syncState == SyncState.OFFLINE
}

class ActiveGameViewModel(
    private val gameId: String,
    private val gameRepository: GameRepository,
    private val locationRepository: LocationRepository,
    private val preferencesDataStore: UserPreferencesDataStore,
) : ViewModel() {

    private val _nowMillis = MutableStateFlow(System.currentTimeMillis())
    private val _isBusy = MutableStateFlow(false)
    private val _networkOnline = MutableStateFlow(true)
    private val _feedbackPopup = MutableStateFlow<FeedbackPopup?>(null)
    private val feedbackSeq = AtomicLong(0L)
    private val debounceEvaluator = StatusDebounceEvaluator()
    private var lastAutoTimeoutAttemptAtMillis = 0L
    private var isAutoTimeoutInFlight = false
    private var rejectionBaselineInitialized = false
    private val knownRejectedAtByTeamId = mutableMapOf<String, Long>()
    private var wasOffline: Boolean? = null

    private val sessionLoadFlow = gameRepository.observeGameById(gameId)
        .map<GameSession?, Pair<Boolean, GameSession?>> { session -> false to session }
        .onStart { emit(true to null) }

    val uiState: StateFlow<ActiveGameUiState> = combine(
        sessionLoadFlow,
        locationRepository.gpsStatus,
        gameRepository.syncState,
        locationRepository.unsyncedCount,
        gameRepository.simulatedOffline,
        _networkOnline,
        _nowMillis,
        _isBusy,
        _feedbackPopup,
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val loadPair = values[0] as Pair<Boolean, GameSession?>
        val gps = values[1] as GpsStatus
        val sync = values[2] as SyncState
        val unsynced = values[3] as Int
        val offline = values[4] as Boolean
        val netOnline = values[5] as Boolean
        val now = values[6] as Long
        val busy = values[7] as Boolean
        val popup = values[8] as FeedbackPopup?

        val gpsDisplay = debounceEvaluator.evaluateGps(gps, gps.isTrackingActive)

        ActiveGameUiState(
            isLoading = loadPair.first,
            session = loadPair.second,
            gpsStatus = gps,
            syncState = sync,
            unsyncedLogCount = unsynced,
            simulatedOffline = offline,
            isNetworkOnline = netOnline,
            nowMillis = now,
            isBusy = busy,
            feedbackPopup = popup,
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
        viewModelScope.launch {
            gameRepository.observeGameById(gameId).collect { session ->
                if (session == null) return@collect
                val currentRejected = session.runnerTeams
                    .filter { it.isCaptureRequestRejected }
                    .associate { it.teamId to (it.captureRejectedAtMillis ?: -1L) }
                if (!rejectionBaselineInitialized) {
                    knownRejectedAtByTeamId.clear()
                    knownRejectedAtByTeamId.putAll(currentRejected)
                    rejectionBaselineInitialized = true
                } else {
                    if (session.currentUser?.role == PlayerRole.ONI && session.status == GameStatus.ACTIVE) {
                        val newlyRejectedTeam = session.runnerTeams.firstOrNull { team ->
                            team.isCaptureRequestRejected &&
                                knownRejectedAtByTeamId[team.teamId] != (team.captureRejectedAtMillis ?: -1L)
                        }
                        if (newlyRejectedTeam != null) {
                            val byName = newlyRejectedTeam.captureRejectedByPlayerName?.takeIf { it.isNotBlank() }
                            val msg = if (byName != null) {
                                "${newlyRejectedTeam.teamName}（${byName}）が確保を拒否しました"
                            } else {
                                "${newlyRejectedTeam.teamName} が確保を拒否しました"
                            }
                            showFeedback(msg, isError = true)
                        }
                    }
                    knownRejectedAtByTeamId.clear()
                    knownRejectedAtByTeamId.putAll(currentRejected)
                }
            }
        }
        viewModelScope.launch {
            combine(
                _networkOnline,
                gameRepository.simulatedOffline,
                gameRepository.syncState,
            ) { online, simulated, sync ->
                simulated || !online || sync == SyncState.OFFLINE
            }.collect { offline ->
                val prev = wasOffline
                wasOffline = offline
                if ((prev == null && offline) || (prev == false && offline)) {
                    showFeedback("オフライン状態です", isError = true)
                }
            }
        }
    }

    private fun showFeedback(message: String, isError: Boolean = false) {
        _feedbackPopup.value = FeedbackPopup(
            id = feedbackSeq.incrementAndGet(),
            message = message,
            isError = isError,
        )
    }

    fun updateNetworkOnline(isOnline: Boolean) {
        _networkOnline.value = isOnline
    }

    fun refreshOnResume() {
        viewModelScope.launch {
            gameRepository.refreshActiveGameOnResume()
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

    fun clearFeedback(popupId: Long? = null) {
        val current = _feedbackPopup.value ?: return
        if (popupId == null || current.id == popupId) {
            _feedbackPopup.value = null
        }
    }

    fun requestCaptureTeam(teamId: String) {
        if (_isBusy.value) return
        val session = uiState.value.session
        if (session?.status != GameStatus.ACTIVE) {
            showFeedback("終了後のゲームでは確保確認を送信できません", isError = true)
            return
        }
        val target = session.runnerTeams.firstOrNull { it.teamId == teamId }
        if (target == null || target.isCaptured) {
            showFeedback("すでに確保済みのチームには送信できません", isError = true)
            return
        }
        if (target.hasPendingCaptureRequest) {
            showFeedback("${target.teamName} には既に確保確認を送信済みです", isError = true)
            return
        }
        if (uiState.value.isOffline) {
            showFeedback("オフライン状態です", isError = true)
            return
        }

        _isBusy.value = true
        viewModelScope.launch {
            try {
                gameRepository.requestCaptureTeam(gameId, teamId)
                    .onSuccess {
                        showFeedback("対象チームへの確保確認を送信しました", isError = false)
                    }
                    .onFailure { err ->
                        showFeedback(err.message ?: "確保確認の送信に失敗しました", isError = true)
                    }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun confirmCaptureTeam(teamId: String? = null, onGameEnded: (String) -> Unit) {
        if (_isBusy.value) return
        if (uiState.value.isOffline) {
            showFeedback("オフライン状態です", isError = true)
            return
        }
        _isBusy.value = true
        viewModelScope.launch {
            try {
                gameRepository.confirmCaptureTeam(gameId, teamId)
                    .onSuccess { updated ->
                        if (updated.status != GameStatus.ACTIVE) {
                            onGameEnded(updated.id)
                        } else {
                            showFeedback("確保が承認され、チーム捕獲が確定しました！", isError = false)
                        }
                    }
                    .onFailure { err ->
                        showFeedback(err.message ?: "確保の確定に失敗しました", isError = true)
                    }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun rejectCaptureTeam(teamId: String? = null) {
        if (_isBusy.value) return
        if (uiState.value.isOffline) {
            showFeedback("オフライン状態です", isError = true)
            return
        }
        _isBusy.value = true
        viewModelScope.launch {
            try {
                gameRepository.rejectCaptureTeam(gameId, teamId)
                    .onSuccess {
                        showFeedback("確保依頼を拒否しました", isError = false)
                    }
                    .onFailure { err ->
                        showFeedback(err.message ?: "確保依頼の拒否に失敗しました", isError = true)
                    }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun reportMissionComplete(missionId: String, photoUri: String?) {
        if (_isBusy.value) return
        val session = uiState.value.session
        if (session?.status != GameStatus.ACTIVE) {
            showFeedback("終了後のゲームではミッション報告できません", isError = true)
            return
        }
        if (uiState.value.isOffline) {
            showFeedback("オフライン状態です", isError = true)
            return
        }
        val me = session.currentUser
        if (me == null || me.role != PlayerRole.RUNNER || me.isCaptured) {
            showFeedback("生存中の逃走者チームのみ達成報告できます", isError = true)
            return
        }
        val target = session.activeMissions.firstOrNull { it.id == missionId }
        if (target == null || target.isCompleted) {
            showFeedback("このミッションはすでに達成済みです", isError = true)
            return
        }
        if (target.teamId != null && target.teamId != me.teamId) {
            showFeedback("自チームのミッションのみ達成報告できます", isError = true)
            return
        }
        _isBusy.value = true
        viewModelScope.launch {
            try {
                gameRepository.reportMissionComplete(gameId, missionId, photoUri)
                    .onSuccess {
                        showFeedback("ミッション達成を記録し、報酬を確認しました。", isError = false)
                    }
                    .onFailure { err ->
                        showFeedback(err.message ?: "送信に失敗しました", isError = true)
                    }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun issueNextMission() {
        if (_isBusy.value) return
        val session = uiState.value.session
        if (session?.status != GameStatus.ACTIVE) {
            showFeedback("終了後のゲームではミッションを引けません", isError = true)
            return
        }
        if (uiState.value.isOffline) {
            showFeedback("オフライン状態です", isError = true)
            return
        }
        val me = session.currentUser
        if (me == null || me.role != PlayerRole.RUNNER || me.isCaptured) {
            showFeedback("生存中の逃走者チームのみミッションを引けます", isError = true)
            return
        }
        _isBusy.value = true
        viewModelScope.launch {
            try {
                gameRepository.issueNextMission(gameId)
                    .onSuccess { showFeedback("新しいミッションが発行されました。", isError = false) }
                    .onFailure { err -> showFeedback(err.message ?: "発行できませんでした", isError = true) }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun useReward(rewardId: String, onComplete: () -> Unit = {}) {
        if (_isBusy.value) return
        val session = uiState.value.session
        if (session?.status != GameStatus.ACTIVE) {
            showFeedback("終了後のゲームでは報酬を使用できません", isError = true)
            onComplete()
            return
        }
        if (uiState.value.isOffline) {
            showFeedback("オフライン状態です", isError = true)
            onComplete()
            return
        }
        val me = session.currentUser
        if (me == null || me.role != PlayerRole.RUNNER || me.isCaptured) {
            showFeedback("生存中の逃走者チームのみ報酬を使用できます", isError = true)
            onComplete()
            return
        }
        val target = session.earnedRewards.firstOrNull { it.id == rewardId }
        if (target == null || target.remainingUses <= 0) {
            showFeedback("この報酬はすでに使用済みです", isError = true)
            onComplete()
            return
        }
        if (target.teamId != null && target.teamId != me.teamId) {
            showFeedback("自チームの報酬のみ使用できます", isError = true)
            onComplete()
            return
        }
        _isBusy.value = true
        viewModelScope.launch {
            try {
                gameRepository.useReward(gameId, rewardId)
                    .onSuccess {
                        showFeedback("権利の使用が確定し、効果を適用しました。", isError = false)
                    }
                    .onFailure { err ->
                        showFeedback(err.message ?: "使用できませんでした", isError = true)
                    }
            } finally {
                _isBusy.value = false
                onComplete()
            }
        }
    }

    fun publishSnapshotNow() {
        viewModelScope.launch {
            gameRepository.publishLocationSnapshotNow(gameId)
                .onSuccess { showFeedback("位置情報スナップショットを更新しました。", isError = false) }
                .onFailure { err -> showFeedback(err.message ?: "更新エラー", isError = true) }
        }
    }

    fun switchDemoPerspective() {
        viewModelScope.launch {
            gameRepository.switchDemoPerspectiveRole(gameId)
                .onSuccess { session ->
                    val role = session.currentUser?.role?.labelJa ?: ""
                    showFeedback("デモ視点を「$role」に切り替えました。", isError = false)
                }
        }
    }

    fun toggleSimulatedOffline() {
        val next = !uiState.value.simulatedOffline
        gameRepository.setSimulatedOffline(next)
        viewModelScope.launch {
            if (!next) {
                val flushed = locationRepository.flushUnsyncedLogsToBackend(isOnline = true)
                showFeedback(
                    if (flushed > 0) {
                        "オンライン復帰：未送信GPSログ ${flushed}件を同期しました。"
                    } else {
                        "オンライン状態に戻りました。"
                    },
                    isError = false,
                )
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
                    showFeedback(err.message ?: "終了処理に失敗しました", isError = true)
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
