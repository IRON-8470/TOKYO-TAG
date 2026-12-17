package com.example.ui.screens.create

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.TokyoTransitCatalog
import com.example.data.local.UserPreferencesDataStore
import com.example.data.repository.FirebaseAuthGateway
import com.example.data.repository.GameRepository
import com.example.domain.model.AppPlayMode
import com.example.domain.model.CreateGameDraft
import com.example.domain.model.MAX_CONCURRENT_MISSIONS
import com.example.domain.model.MAX_CONSECUTIVE_STATIONS
import com.example.domain.model.MAX_MISSION_INTERVAL_MINUTES
import com.example.domain.model.MAX_OVERRIDE_USES
import com.example.domain.model.MAX_PLAYERS
import com.example.domain.model.MAX_PUBLISH_INTERVAL_MINUTES
import com.example.domain.model.MAX_TEAM_COUNT
import com.example.domain.model.MIN_CONCURRENT_MISSIONS
import com.example.domain.model.MIN_CONSECUTIVE_STATIONS
import com.example.domain.model.MIN_MISSION_INTERVAL_MINUTES
import com.example.domain.model.MIN_OVERRIDE_USES
import com.example.domain.model.MIN_PLAYERS
import com.example.domain.model.MIN_PUBLISH_INTERVAL_MINUTES
import com.example.domain.model.MIN_TEAM_COUNT
import com.example.domain.model.MissionItem
import com.example.domain.model.MissionSelectionMethod
import com.example.domain.model.MissionType
import com.example.domain.model.RewardDrawMode
import com.example.domain.model.RewardType
import com.example.domain.model.RoleAssignmentMode
import com.example.domain.model.TeamFormationMode
import com.example.domain.model.validateGameSchedule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class CreateGameUiState(
    val draft: CreateGameDraft = CreateGameDraft(),
    val isSubmitting: Boolean = false,
    val errorMessage: String? = null,
    val requiresSignIn: Boolean = false,
    val isSigningIn: Boolean = false,
)

class CreateGameViewModel(
    private val gameRepository: GameRepository,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val authGateway: FirebaseAuthGateway,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CreateGameUiState())
    val uiState: StateFlow<CreateGameUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            combine(preferencesDataStore.settingsFlow, authGateway.authState) { settings, auth ->
                val needsSignIn = settings.playMode == AppPlayMode.ONLINE_FIREBASE && !auth.isSignedIn
                needsSignIn to auth.isBusy
            }.collect { (needsSignIn, authBusy) ->
                _uiState.update { it.copy(requiresSignIn = needsSignIn, isSigningIn = authBusy) }
            }
        }
    }

    fun signInWithGoogle(context: Context) {
        viewModelScope.launch {
            authGateway.signInWithGoogle(context)
                .onSuccess { _uiState.update { it.copy(errorMessage = null) } }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun updateTitle(title: String) {
        _uiState.update { it.copy(draft = it.draft.copy(title = title), errorMessage = null) }
    }

    fun updateArea(area: String) {
        _uiState.update { it.copy(draft = it.draft.copy(areaLabel = area)) }
    }

    fun updateStartTimeMillis(startMillis: Long?) {
        _uiState.update {
            it.copy(
                draft = it.draft.copy(startTimeMillis = startMillis),
                errorMessage = null,
            )
        }
    }

    fun updateEndTimeMillis(endMillis: Long?) {
        _uiState.update {
            it.copy(
                draft = it.draft.copy(endTimeMillis = endMillis),
                errorMessage = null,
            )
        }
    }

    fun updateOniCount(oniCount: Int) {
        val safeOni = oniCount.coerceIn(1, 50)
        _uiState.update { state ->
            val currentRunner = state.draft.runnerCount.coerceIn(1, 50)
            state.copy(
                draft = state.draft.copy(
                    oniCount = safeOni,
                    maxPlayers = (safeOni + currentRunner).coerceIn(MIN_PLAYERS, MAX_PLAYERS),
                ),
                errorMessage = null,
            )
        }
    }

    fun updateRunnerCount(runnerCount: Int) {
        val safeRunner = runnerCount.coerceIn(1, 50)
        _uiState.update { state ->
            val currentOni = state.draft.oniCount.coerceIn(1, 50)
            state.copy(
                draft = state.draft.copy(
                    runnerCount = safeRunner,
                    maxPlayers = (currentOni + safeRunner).coerceIn(MIN_PLAYERS, MAX_PLAYERS),
                ),
                errorMessage = null,
            )
        }
    }

    fun updateMaxPlayers(maxPlayers: Int) {
        val safeMax = maxPlayers.coerceIn(MIN_PLAYERS, MAX_PLAYERS)
        _uiState.update {
            it.copy(draft = it.draft.copy(maxPlayers = safeMax))
        }
    }

    fun updateTeamFormation(
        mode: TeamFormationMode? = null,
        oniTeamCount: Int? = null,
        runnerTeamCount: Int? = null,
    ) {
        _uiState.update { state ->
            val current = state.draft
            val nextMode = mode ?: current.teamFormationMode
            val nextRoleMode = if (nextMode == TeamFormationMode.AUTO) {
                RoleAssignmentMode.RANDOM
            } else {
                RoleAssignmentMode.MANUAL
            }
            state.copy(
                draft = current.copy(
                    teamFormationMode = nextMode,
                    roleAssignmentMode = nextRoleMode,
                    autoOniTeamCount = (oniTeamCount ?: current.autoOniTeamCount)
                        .coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT),
                    autoRunnerTeamCount = (runnerTeamCount ?: current.autoRunnerTeamCount)
                        .coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT),
                ),
                errorMessage = null,
            )
        }
    }

    fun updatePublishInterval(minutes: Int) {
        _uiState.update {
            val rules = it.draft.rules
            it.copy(
                draft = it.draft.copy(
                    rules = rules.copy(
                        locationRule = rules.locationRule.copy(
                            publishIntervalMinutes = minutes.coerceIn(
                                MIN_PUBLISH_INTERVAL_MINUTES,
                                MAX_PUBLISH_INTERVAL_MINUTES,
                            )
                        )
                    )
                )
            )
        }
    }

    fun updateGpsLogging(enabled: Boolean, intervalSeconds: Int) {
        _uiState.update {
            val rules = it.draft.rules
            it.copy(
                draft = it.draft.copy(
                    rules = rules.copy(
                        locationRule = rules.locationRule.copy(
                            gpsLoggingEnabled = enabled,
                            gpsUpdateIntervalSeconds = intervalSeconds,
                        )
                    )
                )
            )
        }
    }

    fun updateTransitRule(
        limitEnabled: Boolean? = null,
        maxStations: Int? = null,
        overrideAllowed: Boolean? = null,
        maxOverrideUses: Int? = null,
        extraEnabled: Boolean? = null,
        extraNote: String? = null,
    ) {
        _uiState.update {
            val tr = it.draft.rules.transitRule
            val updated = tr.copy(
                stationLimitEnabled = limitEnabled ?: tr.stationLimitEnabled,
                maxConsecutiveStations = (maxStations ?: tr.maxConsecutiveStations)
                    .coerceIn(MIN_CONSECUTIVE_STATIONS, MAX_CONSECUTIVE_STATIONS),
                tempOverrideAllowed = overrideAllowed ?: tr.tempOverrideAllowed,
                maxOverrideUses = (maxOverrideUses ?: tr.maxOverrideUses)
                    .coerceIn(MIN_OVERRIDE_USES, MAX_OVERRIDE_USES),
                extraTransitRuleEnabled = extraEnabled ?: tr.extraTransitRuleEnabled,
                extraTransitRuleNote = extraNote ?: tr.extraTransitRuleNote,
            )
            it.copy(draft = it.draft.copy(rules = it.draft.rules.copy(transitRule = updated)))
        }
    }

    fun updateCaptureRule(
        teamBatchCapture: Boolean? = null,
    ) {
        _uiState.update {
            val cr = it.draft.rules.captureRule
            val updated = cr.copy(
                visualConfirmationRequired = true,
                preventGpsAutoCapture = true,
                teamBatchCapture = teamBatchCapture ?: cr.teamBatchCapture,
            )
            it.copy(draft = it.draft.copy(rules = it.draft.rules.copy(captureRule = updated)))
        }
    }

    fun updateMissionRule(
        enabled: Boolean? = null,
        intervalMinutes: Int? = null,
        maxConcurrent: Int? = null,
        selectionMethod: MissionSelectionMethod? = null,
        rewardsEnabled: Boolean? = null,
        rewardDrawMode: RewardDrawMode? = null,
    ) {
        _uiState.update {
            val mr = it.draft.rules.missionRule
            val updated = mr.copy(
                missionsEnabled = enabled ?: mr.missionsEnabled,
                issueIntervalMinutes = (intervalMinutes ?: mr.issueIntervalMinutes)
                    .coerceIn(MIN_MISSION_INTERVAL_MINUTES, MAX_MISSION_INTERVAL_MINUTES),
                maxConcurrentMissions = (maxConcurrent ?: mr.maxConcurrentMissions)
                    .coerceIn(MIN_CONCURRENT_MISSIONS, MAX_CONCURRENT_MISSIONS),
                selectionMethod = selectionMethod ?: mr.selectionMethod,
                rewardsEnabled = rewardsEnabled ?: mr.rewardsEnabled,
                rewardDrawMode = rewardDrawMode ?: mr.rewardDrawMode,
            )
            it.copy(draft = it.draft.copy(rules = it.draft.rules.copy(missionRule = updated)))
        }
    }

    fun toggleStandardMission(missionId: String) {
        _uiState.update { state ->
            val current = state.draft.selectedStandardMissionIds
            val next = if (missionId in current) {
                current - missionId
            } else {
                if (current.size + state.draft.customMissions.size >= 30) {
                    return@update state.copy(errorMessage = "ミッション候補は合計30件まで設定できます")
                }
                current + missionId
            }
            state.copy(
                draft = state.draft.copy(selectedStandardMissionIds = next),
                errorMessage = null,
            )
        }
    }

    fun selectAllStandardMissions() {
        _uiState.update { state ->
            val remainingSlots = (30 - state.draft.customMissions.size).coerceAtLeast(0)
            val allIds = TokyoTransitCatalog.defaultMissionPool().map { it.id }.take(remainingSlots)
            state.copy(
                draft = state.draft.copy(selectedStandardMissionIds = allIds),
                errorMessage = null,
            )
        }
    }

    fun clearStandardMissions() {
        _uiState.update { state ->
            state.copy(
                draft = state.draft.copy(selectedStandardMissionIds = emptyList()),
                errorMessage = null,
            )
        }
    }

    fun addCustomMission(
        title: String,
        description: String,
        type: MissionType,
        stationName: String,
        rewardType: RewardType,
    ) {
        if (title.isBlank()) return
        val currentDraft = _uiState.value.draft
        if (currentDraft.selectedStandardMissionIds.size + currentDraft.customMissions.size >= 30) {
            _uiState.update { it.copy(errorMessage = "ミッション候補は合計30件まで設定できます") }
            return
        }
        val station = TokyoTransitCatalog.stationByName(stationName)
        val mission = MissionItem(
            id = "m_custom_${UUID.randomUUID().toString().take(6)}",
            title = title.trim(),
            description = description.trim().ifBlank { "${station.nameJa}駅周辺でのミッション条件を達成せよ。" },
            type = type,
            targetStationName = station.nameJa,
            targetMapX = station.mapX,
            targetMapY = station.mapY,
            rewardType = rewardType,
            isCustom = true,
        )
        _uiState.update {
            it.copy(
                draft = it.draft.copy(customMissions = it.draft.customMissions + mission),
                errorMessage = null,
            )
        }
    }

    fun removeCustomMission(missionId: String) {
        _uiState.update {
            it.copy(
                draft = it.draft.copy(
                    customMissions = it.draft.customMissions.filterNot { m -> m.id == missionId }
                ),
                errorMessage = null,
            )
        }
    }

    fun createGame(onCreated: (String) -> Unit) {
        val currentDraft = _uiState.value.draft
        if (currentDraft.title.isBlank()) {
            _uiState.update { it.copy(errorMessage = "ゲーム名を入力してください") }
            return
        }
        val scheduleValidation = validateGameSchedule(currentDraft.startTimeMillis, currentDraft.endTimeMillis)
        if (!scheduleValidation.isValid) {
            _uiState.update { it.copy(errorMessage = scheduleValidation.summaryError ?: "開始・終了日時を確認してください") }
            return
        }
        if (currentDraft.rules.missionRule.missionsEnabled &&
            currentDraft.selectedStandardMissionIds.isEmpty() &&
            currentDraft.customMissions.isEmpty()
        ) {
            _uiState.update { it.copy(errorMessage = "ミッションが有効です。標準またはカスタムミッションを1件以上選択してください") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, errorMessage = null) }
            val hostName = preferencesDataStore.settingsFlow.first().user.playerName
            val result = gameRepository.createGame(currentDraft, hostName)
            result.onSuccess { session ->
                _uiState.update { it.copy(isSubmitting = false) }
                onCreated(session.id)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isSubmitting = false, errorMessage = err.localizedMessage ?: "ゲームの作成に失敗しました")
                }
            }
        }
    }

    companion object {
        fun factory(
            gameRepository: GameRepository,
            preferencesDataStore: UserPreferencesDataStore,
            authGateway: FirebaseAuthGateway,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return CreateGameViewModel(gameRepository, preferencesDataStore, authGateway) as T
            }
        }
    }
}
