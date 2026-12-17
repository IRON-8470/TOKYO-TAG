package com.example.data.repository

import com.example.data.firebase.FirestoreGameRepository
import com.example.data.local.UserPreferencesDataStore
import com.example.domain.model.AppPlayMode
import com.example.domain.model.CreateGameDraft
import com.example.domain.model.GameRuleConfig
import com.example.domain.model.GameSession
import com.example.domain.model.GpsLogPoint
import com.example.domain.model.MissionItem
import com.example.domain.model.PlayerRole
import com.example.domain.model.RoleAssignmentMode
import com.example.domain.model.SyncState
import com.example.domain.model.TeamFormationMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * オンラインモード（Firebase）とローカル仮データモード（DemoGameRepository）を
 * 厳格に分離して切り替えるファサードリポジトリ。
 * オンラインモード中のエラー時にサイレントにローカルモードへ切り替えることは行わない。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DualModeGameRepository(
    private val preferencesDataStore: UserPreferencesDataStore,
    private val demoRepository: DemoGameRepository,
    private val firestoreRepository: FirestoreGameRepository,
) : GameRepository {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _playMode = MutableStateFlow(AppPlayMode.ONLINE_FIREBASE)
    val playMode: StateFlow<AppPlayMode> = _playMode

    init {
        scope.launch {
            preferencesDataStore.settingsFlow
                .map { it.playMode }
                .distinctUntilChanged()
                .collect { mode ->
                    _playMode.value = mode
                    firestoreRepository.setRepositoryActive(mode == AppPlayMode.ONLINE_FIREBASE)
                }
        }
    }

    private fun currentRepo(): GameRepository =
        if (_playMode.value == AppPlayMode.ONLINE_FIREBASE) firestoreRepository else demoRepository

    override val activeGame: StateFlow<GameSession?> = _playMode
        .flatMapLatest { mode ->
            if (mode == AppPlayMode.ONLINE_FIREBASE) firestoreRepository.activeGame else demoRepository.activeGame
        }
        .stateIn(scope, SharingStarted.Eagerly, null)

    override val lobbyGame: StateFlow<GameSession?> = _playMode
        .flatMapLatest { mode ->
            if (mode == AppPlayMode.ONLINE_FIREBASE) firestoreRepository.lobbyGame else demoRepository.lobbyGame
        }
        .stateIn(scope, SharingStarted.Eagerly, null)

    override val pastGames: StateFlow<List<GameSession>> = _playMode
        .flatMapLatest { mode ->
            if (mode == AppPlayMode.ONLINE_FIREBASE) firestoreRepository.pastGames else demoRepository.pastGames
        }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val syncState: StateFlow<SyncState> = _playMode
        .flatMapLatest { mode ->
            if (mode == AppPlayMode.ONLINE_FIREBASE) firestoreRepository.syncState else demoRepository.syncState
        }
        .stateIn(scope, SharingStarted.Eagerly, SyncState.ONLINE)

    override val simulatedOffline: StateFlow<Boolean> = _playMode
        .flatMapLatest { mode ->
            if (mode == AppPlayMode.ONLINE_FIREBASE) firestoreRepository.simulatedOffline else demoRepository.simulatedOffline
        }
        .stateIn(scope, SharingStarted.Eagerly, false)

    val onlineErrorMessage: StateFlow<String?> = _playMode
        .flatMapLatest { mode ->
            if (mode == AppPlayMode.ONLINE_FIREBASE) firestoreRepository.lastSyncError else MutableStateFlow(null)
        }
        .stateIn(scope, SharingStarted.Eagerly, null)

    override val backendStatus: BackendIntegrationStatus
        get() = currentRepo().backendStatus

    fun retryOnlineSync() {
        if (_playMode.value == AppPlayMode.ONLINE_FIREBASE) {
            firestoreRepository.retrySync()
        }
    }

    override fun observeGameById(gameId: String): Flow<GameSession?> =
        _playMode.flatMapLatest { mode ->
            if (mode == AppPlayMode.ONLINE_FIREBASE) {
                firestoreRepository.observeGameById(gameId)
            } else {
                demoRepository.observeGameById(gameId)
            }
        }

    override fun observeRouteLogsForGame(gameId: String): Flow<List<GpsLogPoint>> =
        _playMode.flatMapLatest { mode ->
            if (mode == AppPlayMode.ONLINE_FIREBASE) {
                firestoreRepository.observeRouteLogsForGame(gameId)
            } else {
                demoRepository.observeRouteLogsForGame(gameId)
            }
        }

    override suspend fun createGame(draft: CreateGameDraft, hostName: String): Result<GameSession> =
        currentRepo().createGame(draft, hostName)

    override suspend fun joinGameByCode(code: String, playerName: String): Result<GameSession> =
        currentRepo().joinGameByCode(code, playerName)

    override suspend fun toggleReadyInLobby(gameId: String): Result<Unit> =
        currentRepo().toggleReadyInLobby(gameId)

    override suspend fun saveManualTeam(
        gameId: String,
        teamId: String?,
        teamName: String,
        role: PlayerRole,
        memberIds: List<String>,
    ): Result<Unit> = currentRepo().saveManualTeam(gameId, teamId, teamName, role, memberIds)

    override suspend fun deleteTeam(gameId: String, teamId: String): Result<Unit> =
        currentRepo().deleteTeam(gameId, teamId)

    override suspend fun movePlayerToTeam(
        gameId: String,
        playerId: String,
        targetTeamId: String?,
    ): Result<Unit> = currentRepo().movePlayerToTeam(gameId, playerId, targetTeamId)

    override suspend fun assignPlayerRoleAndTeam(
        gameId: String,
        playerId: String,
        role: PlayerRole,
        targetTeamId: String,
        targetTeamName: String,
    ): Result<Unit> = currentRepo().assignPlayerRoleAndTeam(gameId, playerId, role, targetTeamId, targetTeamName)

    override suspend fun randomizeTeams(
        gameId: String,
        oniTeamCount: Int,
        runnerTeamCount: Int,
    ): Result<Unit> = currentRepo().randomizeTeams(gameId, oniTeamCount, runnerTeamCount)

    override suspend fun updateTeamFormationMode(
        gameId: String,
        mode: TeamFormationMode,
        autoOniTeamCount: Int,
        autoRunnerTeamCount: Int,
    ): Result<Unit> = currentRepo().updateTeamFormationMode(gameId, mode, autoOniTeamCount, autoRunnerTeamCount)

    override suspend fun updateLobbyRules(gameId: String, rules: GameRuleConfig): Result<Unit> =
        currentRepo().updateLobbyRules(gameId, rules)

    override suspend fun updateLobbySettings(
        gameId: String,
        title: String,
        areaLabel: String,
        startTimeMillis: Long,
        endTimeMillis: Long,
        oniCount: Int,
        runnerCount: Int,
        maxPlayers: Int,
        teamFormationMode: TeamFormationMode,
        autoOniTeamCount: Int,
        autoRunnerTeamCount: Int,
        roleAssignmentMode: RoleAssignmentMode,
        rules: GameRuleConfig,
        missionTemplates: List<MissionItem>?,
    ): Result<GameSession> = currentRepo().updateLobbySettings(
        gameId = gameId,
        title = title,
        areaLabel = areaLabel,
        startTimeMillis = startTimeMillis,
        endTimeMillis = endTimeMillis,
        oniCount = oniCount,
        runnerCount = runnerCount,
        maxPlayers = maxPlayers,
        teamFormationMode = teamFormationMode,
        autoOniTeamCount = autoOniTeamCount,
        autoRunnerTeamCount = autoRunnerTeamCount,
        roleAssignmentMode = roleAssignmentMode,
        rules = rules,
        missionTemplates = missionTemplates,
    )

    override suspend fun dissolveLobby(gameId: String): Result<Unit> =
        currentRepo().dissolveLobby(gameId)

    override suspend fun leaveLobby(gameId: String): Result<Unit> =
        currentRepo().leaveLobby(gameId)

    override suspend fun startGameFromLobby(gameId: String): Result<GameSession> =
        currentRepo().startGameFromLobby(gameId)

    override suspend fun requestCaptureTeam(gameId: String, teamId: String): Result<GameSession> =
        currentRepo().requestCaptureTeam(gameId, teamId)

    override suspend fun confirmCaptureTeam(gameId: String, teamId: String?): Result<GameSession> =
        currentRepo().confirmCaptureTeam(gameId, teamId)

    override suspend fun rejectCaptureTeam(gameId: String, teamId: String?): Result<GameSession> =
        currentRepo().rejectCaptureTeam(gameId, teamId)

    override suspend fun refreshActiveGameOnResume() {
        currentRepo().refreshActiveGameOnResume()
    }

    override suspend fun reportMissionComplete(gameId: String, missionId: String, proofPhotoUri: String?): Result<GameSession> =
        currentRepo().reportMissionComplete(gameId, missionId, proofPhotoUri)

    override suspend fun issueNextMission(gameId: String): Result<GameSession> =
        currentRepo().issueNextMission(gameId)

    override suspend fun useReward(gameId: String, rewardId: String): Result<GameSession> =
        currentRepo().useReward(gameId, rewardId)

    override suspend fun publishLocationSnapshotNow(gameId: String): Result<GameSession> =
        currentRepo().publishLocationSnapshotNow(gameId)

    override suspend fun updateLocationConsent(consentGranted: Boolean): Result<Unit> =
        currentRepo().updateLocationConsent(consentGranted)

    override suspend fun abortGame(gameId: String): Result<GameSession> =
        currentRepo().abortGame(gameId)

    override suspend fun finishGameByTimeout(gameId: String): Result<GameSession> =
        currentRepo().finishGameByTimeout(gameId)

    override suspend fun switchDemoPerspectiveRole(gameId: String): Result<GameSession> =
        currentRepo().switchDemoPerspectiveRole(gameId)

    override fun setSimulatedOffline(offline: Boolean) {
        currentRepo().setSimulatedOffline(offline)
    }

    override suspend fun deleteAllLocalHistory(): Result<Unit> {
        firestoreRepository.deleteAllLocalHistory()
        return demoRepository.deleteAllLocalHistory()
    }

    override fun getSampleLobbyCodes(): List<Pair<String, String>> =
        if (_playMode.value == AppPlayMode.LOCAL_DEMO) demoRepository.getSampleLobbyCodes() else emptyList()

    override fun resumeDemoActiveGame(): GameSession? =
        currentRepo().resumeDemoActiveGame()
}
