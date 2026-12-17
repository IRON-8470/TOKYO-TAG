package com.example.data.repository

import com.example.domain.model.CreateGameDraft
import com.example.domain.model.GameRuleConfig
import com.example.domain.model.GameSession
import com.example.domain.model.GpsLogPoint
import com.example.domain.model.MissionItem
import com.example.domain.model.PlayerRole
import com.example.domain.model.RoleAssignmentMode
import com.example.domain.model.SyncState
import com.example.domain.model.TeamFormationMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface GameRepository {
    val activeGame: StateFlow<GameSession?>
    val lobbyGame: StateFlow<GameSession?>
    val pastGames: StateFlow<List<GameSession>>
    val syncState: StateFlow<SyncState>
    val simulatedOffline: StateFlow<Boolean>
    val backendStatus: BackendIntegrationStatus

    fun observeGameById(gameId: String): Flow<GameSession?>
    fun observeRouteLogsForGame(gameId: String): Flow<List<GpsLogPoint>>

    suspend fun createGame(draft: CreateGameDraft, hostName: String): Result<GameSession>
    suspend fun joinGameByCode(code: String, playerName: String): Result<GameSession>
    suspend fun toggleReadyInLobby(gameId: String): Result<Unit>

    // 自由チーム編成操作（鬼・逃走者 双方対応）
    suspend fun saveManualTeam(
        gameId: String,
        teamId: String?,
        teamName: String,
        role: PlayerRole,
        memberIds: List<String>,
    ): Result<Unit>

    suspend fun deleteTeam(gameId: String, teamId: String): Result<Unit>

    suspend fun movePlayerToTeam(
        gameId: String,
        playerId: String,
        targetTeamId: String?,
    ): Result<Unit>

    suspend fun assignPlayerRoleAndTeam(
        gameId: String,
        playerId: String,
        role: PlayerRole,
        targetTeamId: String,
        targetTeamName: String,
    ): Result<Unit>

    suspend fun randomizeTeams(
        gameId: String,
        oniTeamCount: Int,
        runnerTeamCount: Int,
    ): Result<Unit>

    suspend fun updateTeamFormationMode(
        gameId: String,
        mode: TeamFormationMode,
        autoOniTeamCount: Int,
        autoRunnerTeamCount: Int,
    ): Result<Unit>

    suspend fun updateLobbyRules(gameId: String, rules: GameRuleConfig): Result<Unit>
    suspend fun updateLobbySettings(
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
        missionTemplates: List<MissionItem>? = null,
    ): Result<GameSession>

    suspend fun dissolveLobby(gameId: String): Result<Unit>
    suspend fun leaveLobby(gameId: String): Result<Unit>
    suspend fun startGameFromLobby(gameId: String): Result<GameSession>

    suspend fun requestCaptureTeam(gameId: String, teamId: String): Result<GameSession>
    suspend fun confirmCaptureTeam(gameId: String, teamId: String? = null): Result<GameSession>
    suspend fun rejectCaptureTeam(gameId: String, teamId: String? = null): Result<GameSession>
    suspend fun refreshActiveGameOnResume() {}
    suspend fun reportMissionComplete(gameId: String, missionId: String, proofPhotoUri: String?): Result<GameSession>
    suspend fun issueNextMission(gameId: String): Result<GameSession>
    suspend fun useReward(gameId: String, rewardId: String): Result<GameSession>
    suspend fun publishLocationSnapshotNow(gameId: String): Result<GameSession>
    suspend fun updateLocationConsent(consentGranted: Boolean): Result<Unit>
    suspend fun abortGame(gameId: String): Result<GameSession>
    suspend fun finishGameByTimeout(gameId: String): Result<GameSession>

    // 第1段階のローカル仮データ検証用ヘルパー
    suspend fun switchDemoPerspectiveRole(gameId: String): Result<GameSession>
    fun setSimulatedOffline(offline: Boolean)
    suspend fun deleteAllLocalHistory(): Result<Unit>
    fun getSampleLobbyCodes(): List<Pair<String, String>>
    fun resumeDemoActiveGame(): GameSession?
}
