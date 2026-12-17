package com.example.data.repository

import com.example.data.local.TokyoTransitCatalog
import com.example.domain.model.CaptureRequestStatus
import com.example.domain.model.CreateGameDraft
import com.example.domain.model.MAX_PUBLISHABLE_FIX_AGE_MS
import com.example.domain.model.evaluatePublishEligibility
import com.example.domain.model.victoryMessage
import com.example.domain.model.GameEvent
import com.example.domain.model.GameEventType
import com.example.domain.model.GameRuleConfig
import com.example.domain.model.GameSession
import com.example.domain.model.GameStatus
import com.example.domain.model.GameTeam
import com.example.domain.model.GpsLogPoint
import com.example.domain.model.MAX_PLAYERS
import com.example.domain.model.MAX_TEAM_COUNT
import com.example.domain.model.MIN_PLAYERS
import com.example.domain.model.MIN_TEAM_COUNT
import com.example.domain.model.MissionItem
import com.example.domain.model.MissionSelectionMethod
import com.example.domain.model.MissionStatus
import com.example.domain.model.NotificationPreferences
import com.example.domain.model.PlayerParticipant
import com.example.domain.model.PlayerRole
import com.example.domain.model.PrivacyPreferences
import com.example.domain.model.PublishedLocationSnapshot
import com.example.domain.model.RewardDrawMode
import com.example.domain.model.RewardItem
import com.example.domain.model.RewardStatus
import com.example.domain.model.RewardType
import com.example.domain.model.RoleAssignmentMode
import com.example.domain.model.SyncState
import com.example.domain.model.TeamFormationMode
import com.example.domain.model.WinnerSide
import com.example.domain.model.assignPlayerToRoleOrTeam
import com.example.domain.model.buildRandomTeamsBalanced
import com.example.domain.model.computeNextPublishAtMillis
import com.example.domain.model.deleteManualTeam
import com.example.domain.model.filterVisiblePublishedSnapshotsForOni
import com.example.domain.model.movePlayerBetweenTeams
import com.example.domain.model.reconcileTeamsPreservingAssignments
import com.example.domain.model.upsertManualTeam
import com.example.domain.model.validateGameSchedule
import com.example.domain.model.validateTeamFormation
import com.example.service.NotificationHelper
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import kotlin.random.Random

class DemoGameRepository(
    private val locationRepository: LocationRepository,
    private val notificationHelper: NotificationHelper,
    private val notificationPrefsProvider: () -> NotificationPreferences,
    private val privacyPrefsProvider: () -> PrivacyPreferences = { PrivacyPreferences() },
) : GameRepository {

    override val backendStatus = BackendIntegrationStatus()

    private val _activeGame = MutableStateFlow<GameSession?>(null)
    override val activeGame: StateFlow<GameSession?> = _activeGame.asStateFlow()

    private val _lobbyGame = MutableStateFlow<GameSession?>(null)
    override val lobbyGame: StateFlow<GameSession?> = _lobbyGame.asStateFlow()

    private val _pastGames = MutableStateFlow<List<GameSession>>(emptyList())
    override val pastGames: StateFlow<List<GameSession>> = _pastGames.asStateFlow()

    private val _simulatedOffline = MutableStateFlow(false)
    override val simulatedOffline: StateFlow<Boolean> = _simulatedOffline.asStateFlow()

    private val _syncState = MutableStateFlow(SyncState.LOCAL_DEMO)
    override val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    private val demoRouteLogs = mutableMapOf<String, List<GpsLogPoint>>()
    private val sampleLobbies = mutableMapOf<String, GameSession>()
    private val demoCaptureMutex = Mutex()

    init {
        seedInitialDemoData()
    }

    private fun seedInitialDemoData() {
        val now = System.currentTimeMillis()
        val hour = 3_600_000L
        val min = 60_000L

        val yamanoteLobby = buildSampleLobby(
            id = "lobby_482910",
            inviteCode = "482910",
            title = "東京エリア鬼ごっこ（仮データ）",
            areaLabel = "都内JR・メトロエリア",
            now = now,
        )
        val expressLobby = buildSampleLobby(
            id = "lobby_109283",
            inviteCode = "109283",
            title = "中央線・メトロ横断チェイス（仮データ）",
            areaLabel = "新宿〜東京〜浅草",
            now = now,
        )
        sampleLobbies[yamanoteLobby.inviteCode] = yamanoteLobby
        sampleLobbies[expressLobby.inviteCode] = expressLobby

        // 進行中デモゲーム：鬼チーム1組(2名) vs 逃走者チーム2組(計3名) で複数チーム捕獲・勝利条件も確認可能
        val ongoingStart = now - 42 * min
        val ongoingEnd = now + 138 * min
        val demoActiveTeams = listOf(
            GameTeam(
                teamId = "team_oni_1",
                gameId = "demo_active_tokyo_01",
                teamName = "鬼チーム1",
                role = PlayerRole.ONI,
                memberIds = listOf("p_oni_1", "p_oni_2"),
            ),
            GameTeam(
                teamId = "team_runner_1",
                gameId = "demo_active_tokyo_01",
                teamName = "渋谷チーム",
                role = PlayerRole.RUNNER,
                memberIds = listOf("local_player_self", "p_run_2"),
                issuedMissionCount = 1,
            ),
            GameTeam(
                teamId = "team_runner_2",
                gameId = "demo_active_tokyo_01",
                teamName = "新宿ソロ",
                role = PlayerRole.RUNNER,
                memberIds = listOf("p_run_3"),
                issuedMissionCount = 1,
            ),
        )
        val rawActiveParticipants = listOf(
            PlayerParticipant(
                id = "local_player_self",
                name = "タクヤ（あなた）",
                role = PlayerRole.RUNNER,
                teamId = "team_runner_1",
                isReady = true,
                isHost = true,
                currentStationName = "渋谷",
                mapX = 0.29f,
                mapY = 0.72f,
                latitude = 35.6580,
                longitude = 139.7016,
                routeColorHex = 0xFF00BFA5,
            ),
            PlayerParticipant(
                id = "p_run_2",
                name = "ユウト",
                role = PlayerRole.RUNNER,
                teamId = "team_runner_1",
                isReady = true,
                currentStationName = "渋谷",
                mapX = 0.31f,
                mapY = 0.70f,
                latitude = 35.6590,
                longitude = 139.7026,
                routeColorHex = 0xFF29B6F6,
            ),
            PlayerParticipant(
                id = "p_run_3",
                name = "ハルカ",
                role = PlayerRole.RUNNER,
                teamId = "team_runner_2",
                isReady = true,
                currentStationName = "原宿",
                mapX = 0.27f,
                mapY = 0.61f,
                latitude = 35.6702,
                longitude = 139.7027,
                routeColorHex = 0xFFAB47BC,
            ),
            PlayerParticipant(
                id = "p_oni_1",
                name = "ケンジ",
                role = PlayerRole.ONI,
                teamId = "team_oni_1",
                isReady = true,
                currentStationName = "新宿",
                mapX = 0.25f,
                mapY = 0.46f,
                latitude = 35.6896,
                longitude = 139.7006,
                routeColorHex = 0xFFE53935,
            ),
            PlayerParticipant(
                id = "p_oni_2",
                name = "ミサキ",
                role = PlayerRole.ONI,
                teamId = "team_oni_1",
                isReady = true,
                currentStationName = "東京",
                mapX = 0.72f,
                mapY = 0.52f,
                latitude = 35.6812,
                longitude = 139.7671,
                routeColorHex = 0xFFFF6D00,
            ),
        )

        val demoActive = GameSession(
            id = "demo_active_tokyo_01",
            inviteCode = "774205",
            title = "TOKYO TAG 第14回・都心サバイバル",
            areaLabel = "JR山手線・東京メトロ全域",
            startTimeMillis = ongoingStart,
            endTimeMillis = ongoingEnd,
            maxPlayers = 5,
            oniCount = 2,
            runnerCount = 3,
            roleAssignmentMode = RoleAssignmentMode.MANUAL,
            teamFormationMode = TeamFormationMode.MANUAL,
            autoOniTeamCount = 1,
            autoRunnerTeamCount = 2,
            status = GameStatus.ACTIVE,
            rules = GameRuleConfig(),
            participants = rawActiveParticipants,
            teams = demoActiveTeams,
            activeMissions = listOf(
                TokyoTransitCatalog.defaultMissionPool()[0].copy(
                    id = "tm_team_runner_1_0",
                    templateId = TokyoTransitCatalog.defaultMissionPool()[0].id,
                    teamId = "team_runner_1",
                    teamName = "渋谷チーム",
                    issuedAtMillis = now - 15 * min,
                    deadlineMillis = now + 30 * min,
                    status = MissionStatus.ACTIVE,
                ),
                TokyoTransitCatalog.defaultMissionPool()[1].copy(
                    id = "tm_team_runner_2_0",
                    templateId = TokyoTransitCatalog.defaultMissionPool()[1].id,
                    teamId = "team_runner_2",
                    teamName = "新宿ソロ",
                    issuedAtMillis = now - 12 * min,
                    deadlineMillis = now + 33 * min,
                    status = MissionStatus.ACTIVE,
                ),
            ),
            completedMissions = emptyList(),
            availableMissionPool = TokyoTransitCatalog.defaultMissionPool(),
            missionTemplates = TokyoTransitCatalog.defaultMissionPool(),
            earnedRewards = listOf(
                RewardItem(
                    id = "rw_init_1",
                    type = RewardType.LIFT_TRANSIT_LIMIT_ONCE,
                    grantedAtMillis = now - 25 * min,
                    sourceMissionTitle = "初期ボーナス報酬",
                    teamId = "team_runner_1",
                    teamName = "渋谷チーム",
                ),
                RewardItem(
                    id = "rw_init_2",
                    type = RewardType.SKIP_NEXT_LOCATION_PUBLISH,
                    grantedAtMillis = now - 20 * min,
                    sourceMissionTitle = "初期ボーナス報酬",
                    teamId = "team_runner_1",
                    teamName = "渋谷チーム",
                ),
            ),
            events = listOf(
                GameEvent(
                    id = "ev_demo_start",
                    gameId = "demo_active_tokyo_01",
                    type = GameEventType.GAME_STARTED,
                    title = "ゲーム開始",
                    description = "鬼チーム1組・逃走者チーム2組でスタートしました。",
                    timestampMillis = ongoingStart,
                ),
            ),
            publishedSnapshots = listOf(
                PublishedLocationSnapshot(
                    id = "snap_team_1",
                    gameId = "demo_active_tokyo_01",
                    targetPlayerId = "local_player_self",
                    targetPlayerName = "渋谷チーム",
                    latitude = 35.6580,
                    longitude = 139.7016,
                    mapX = 0.29f,
                    mapY = 0.72f,
                    nearStationName = "渋谷駅周辺",
                    capturedAtMillis = now - 6 * min,
                    accuracyMeters = 11f,
                    teamId = "team_runner_1",
                    teamName = "渋谷チーム",
                    publishedAtMillis = now - 6 * min,
                ),
                PublishedLocationSnapshot(
                    id = "snap_team_2",
                    gameId = "demo_active_tokyo_01",
                    targetPlayerId = "p_run_3",
                    targetPlayerName = "新宿ソロ",
                    latitude = 35.6702,
                    longitude = 139.7027,
                    mapX = 0.27f,
                    mapY = 0.61f,
                    nearStationName = "原宿駅周辺",
                    capturedAtMillis = now - 6 * min,
                    accuracyMeters = 14f,
                    teamId = "team_runner_2",
                    teamName = "新宿ソロ",
                    publishedAtMillis = now - 6 * min,
                ),
            ),
            currentUserId = "local_player_self",
            nextPublishAtMillis = now + 9 * min,
        )
        _activeGame.value = demoActive

        // 過去のゲーム履歴（2件）
        val hist1Start = now - 72 * hour
        val hist1End = hist1Start + 3 * hour
        val hist1Id = "past_game_01"
        val h1Teams = listOf(
            GameTeam("h1_oni_1", hist1Id, "鬼チーム1", PlayerRole.ONI, listOf("h1_oni1", "h1_oni2")),
            GameTeam("h1_run_1", hist1Id, "逃走者チーム1", PlayerRole.RUNNER, listOf("local_player_self", "h1_r2")),
        )
        val h1Parts = listOf(
            PlayerParticipant("local_player_self", "タクヤ（あなた）", PlayerRole.RUNNER, teamId = "h1_run_1", isReady = true, isHost = true, gpsConsentGranted = true, routeColorHex = 0xFF00BFA5),
            PlayerParticipant("h1_r2", "ユウト", PlayerRole.RUNNER, teamId = "h1_run_1", isReady = true, gpsConsentGranted = true, routeColorHex = 0xFF29B6F6),
            PlayerParticipant("h1_oni1", "ケンジ", PlayerRole.ONI, teamId = "h1_oni_1", isReady = true, gpsConsentGranted = true, routeColorHex = 0xFFE53935),
            PlayerParticipant("h1_oni2", "ミサキ", PlayerRole.ONI, teamId = "h1_oni_1", isReady = true, gpsConsentGranted = false, routeColorHex = 0xFFFF6D00),
        )
        val hist1 = GameSession(
            id = hist1Id,
            inviteCode = "318492",
            title = "秋の大東京1日乗車券チェイス",
            areaLabel = "都内JR・私鉄エリア",
            startTimeMillis = hist1Start,
            endTimeMillis = hist1End,
            actualEndTimeMillis = hist1End,
            maxPlayers = 4,
            oniCount = 2,
            runnerCount = 2,
            roleAssignmentMode = RoleAssignmentMode.RANDOM,
            status = GameStatus.FINISHED,
            winnerSide = WinnerSide.RUNNER,
            winningTeamIds = listOf("h1_run_1"),
            winningTeamNames = listOf("逃走者チーム1"),
            rules = GameRuleConfig(),
            participants = h1Parts,
            teams = h1Teams,
            activeMissions = emptyList(),
            completedMissions = listOf(
                TokyoTransitCatalog.defaultMissionPool()[0].copy(
                    id = "tm_h1_run_1_0",
                    templateId = TokyoTransitCatalog.defaultMissionPool()[0].id,
                    teamId = "h1_run_1",
                    teamName = "逃走者チーム1",
                    status = MissionStatus.COMPLETED,
                    completedByPlayerId = "local_player_self",
                    completedByPlayerName = "タクヤ（あなた）",
                    completedAtMillis = hist1Start + 55 * min,
                ),
            ),
            availableMissionPool = emptyList(),
            earnedRewards = emptyList(),
            events = listOf(
                GameEvent("h1_e1", hist1Id, GameEventType.GAME_STARTED, "ゲーム開始", "10:00に東京駅からスタート", hist1Start),
                GameEvent("h1_e2", hist1Id, GameEventType.MISSION_COMPLETED, "電気街ゲート突破 達成", "逃走者チームが秋葉原駅ミッションを達成", hist1Start + 55 * min, mapX = 0.74f, mapY = 0.34f),
                GameEvent("h1_e6", hist1Id, GameEventType.GAME_ENDED, "逃走者チーム1の勝利", "制限時間終了まで逃走者チームが逃げ切りました", hist1End),
            ),
            publishedSnapshots = emptyList(),
            currentUserId = "local_player_self",
        )

        val hist2Start = now - 168 * hour
        val hist2End = hist2Start + 140 * min
        val hist2Id = "past_game_02"
        val h2Teams = listOf(
            GameTeam("h2_oni_1", hist2Id, "鬼チーム1", PlayerRole.ONI, listOf("local_player_self", "h2_oni2")),
            GameTeam("h2_run_1", hist2Id, "逃走者チーム1", PlayerRole.RUNNER, listOf("h2_r1", "h2_r2"), isCaptured = true, capturedAtMillis = hist2End, capturedByPlayerId = "local_player_self"),
        )
        val h2Parts = listOf(
            PlayerParticipant("local_player_self", "タクヤ（あなた）", PlayerRole.ONI, teamId = "h2_oni_1", isReady = true, isHost = true, gpsConsentGranted = true, routeColorHex = 0xFFE53935),
            PlayerParticipant("h2_oni2", "ケンジ", PlayerRole.ONI, teamId = "h2_oni_1", isReady = true, gpsConsentGranted = true, routeColorHex = 0xFFFF6D00),
            PlayerParticipant("h2_r1", "ユウト", PlayerRole.RUNNER, teamId = "h2_run_1", isReady = true, isCaptured = true, capturedAtMillis = hist2End, capturedByPlayerId = "local_player_self", gpsConsentGranted = true, routeColorHex = 0xFF00BFA5),
            PlayerParticipant("h2_r2", "ハルカ", PlayerRole.RUNNER, teamId = "h2_run_1", isReady = true, isCaptured = true, capturedAtMillis = hist2End, capturedByPlayerId = "local_player_self", gpsConsentGranted = true, routeColorHex = 0xFF29B6F6),
        )
        val hist2 = GameSession(
            id = hist2Id,
            inviteCode = "950314",
            title = "渋谷〜品川 夕方ショート鬼ごっこ",
            areaLabel = "山手線南部・東急線エリア",
            startTimeMillis = hist2Start,
            endTimeMillis = hist2End,
            actualEndTimeMillis = hist2End,
            maxPlayers = 4,
            oniCount = 2,
            runnerCount = 2,
            roleAssignmentMode = RoleAssignmentMode.MANUAL,
            teamFormationMode = TeamFormationMode.MANUAL,
            status = GameStatus.FINISHED,
            winnerSide = WinnerSide.ONI,
            rules = GameRuleConfig(),
            participants = h2Parts,
            teams = h2Teams,
            activeMissions = emptyList(),
            completedMissions = emptyList(),
            availableMissionPool = emptyList(),
            earnedRewards = emptyList(),
            events = listOf(
                GameEvent("h2_e1", hist2Id, GameEventType.GAME_STARTED, "ゲーム開始", "渋谷ハチ公前からスタート", hist2Start),
                GameEvent("h2_e4", hist2Id, GameEventType.PLAYER_CAPTURED, "逃走者チーム捕獲", "品川駅付近で逃走者チーム（2名）を確保", hist2End, targetTeamId = "h2_run_1", capturedMemberIds = listOf("h2_r1", "h2_r2"), mapX = 0.59f, mapY = 0.87f),
                GameEvent("h2_e5", hist2Id, GameEventType.GAME_ENDED, "鬼の勝利", "逃走者チームを捕獲し終了しました", hist2End),
            ),
            publishedSnapshots = emptyList(),
            currentUserId = "local_player_self",
        )

        _pastGames.value = listOf(hist1, hist2)
        demoRouteLogs[hist1Id] = buildDemoRouteLogs(hist1, hist1Start, hist1End)
        demoRouteLogs[hist2Id] = buildDemoRouteLogs(hist2, hist2Start, hist2End)
    }

    private fun buildSampleLobby(
        id: String,
        inviteCode: String,
        title: String,
        areaLabel: String,
        now: Long,
    ): GameSession {
        val teams = listOf(
            GameTeam("team_oni_1", id, "鬼チーム1", PlayerRole.ONI, listOf("host_kenji", "bot_misaki")),
            GameTeam("team_runner_1", id, "逃走者チーム1", PlayerRole.RUNNER, listOf("bot_yuto")),
        )
        val parts = listOf(
            PlayerParticipant("host_kenji", "ケンジ（主催）", PlayerRole.ONI, teamId = "team_oni_1", isReady = true, isHost = true, routeColorHex = 0xFFE53935),
            PlayerParticipant("bot_misaki", "ミサキ", PlayerRole.ONI, teamId = "team_oni_1", isReady = true, routeColorHex = 0xFFFF6D00),
            PlayerParticipant("bot_yuto", "ユウト", PlayerRole.RUNNER, teamId = "team_runner_1", isReady = true, routeColorHex = 0xFF29B6F6),
        )
        return GameSession(
            id = id,
            inviteCode = inviteCode,
            title = title,
            areaLabel = areaLabel,
            startTimeMillis = now + 10 * 60_000L,
            endTimeMillis = now + 190 * 60_000L,
            maxPlayers = 4,
            oniCount = 2,
            runnerCount = 1,
            roleAssignmentMode = RoleAssignmentMode.RANDOM,
            teamFormationMode = TeamFormationMode.AUTO,
            autoOniTeamCount = 1,
            autoRunnerTeamCount = 1,
            status = GameStatus.WAITING,
            rules = GameRuleConfig(),
            participants = parts,
            teams = teams,
            activeMissions = emptyList(),
            completedMissions = emptyList(),
            availableMissionPool = TokyoTransitCatalog.defaultMissionPool(),
            missionTemplates = TokyoTransitCatalog.defaultMissionPool(),
            earnedRewards = emptyList(),
            events = emptyList(),
            publishedSnapshots = emptyList(),
            currentUserId = "local_player_self",
        )
    }

    private fun buildDemoRouteLogs(
        session: GameSession,
        startMillis: Long,
        endMillis: Long,
    ): List<GpsLogPoint> {
        val routes = mutableListOf<GpsLogPoint>()
        val stationPaths = listOf(
            listOf("東京", "神田", "秋葉原", "上野", "池袋", "新宿", "渋谷"),
            listOf("新宿", "四ツ谷", "御茶ノ水", "神田", "秋葉原", "上野", "浅草"),
            listOf("渋谷", "原宿", "新宿", "高田馬場", "池袋", "上野", "東京"),
            listOf("品川", "新橋", "銀座", "六本木", "渋谷", "恵比寿", "品川"),
        )
        session.participants.forEachIndexed { pIdx, participant ->
            val path = stationPaths[pIdx % stationPaths.size]
            val steps = path.size
            val span = (endMillis - startMillis).coerceAtLeast(60_000L)
            path.forEachIndexed { sIdx, stationName ->
                val node = TokyoTransitCatalog.stationByName(stationName)
                val ts = startMillis + (span * sIdx) / (steps - 1).coerceAtLeast(1)
                routes += GpsLogPoint(
                    id = (pIdx * 100L + sIdx + 1L),
                    gameId = session.id,
                    playerId = participant.id,
                    playerName = participant.name,
                    latitude = node.latitude,
                    longitude = node.longitude,
                    mapX = node.mapX,
                    mapY = node.mapY,
                    accuracyMeters = 8f + (sIdx % 3) * 4f,
                    speedMps = 12.5f,
                    recordedAtMillis = ts,
                    isSynced = true,
                )
            }
        }
        return routes.sortedBy { it.recordedAtMillis }
    }

    override fun observeGameById(gameId: String): Flow<GameSession?> =
        combine(_activeGame, _lobbyGame, _pastGames) { active, lobby, past ->
            when {
                active?.id == gameId -> active
                lobby?.id == gameId -> lobby
                else -> past.firstOrNull { it.id == gameId }
            }
        }

    override fun observeRouteLogsForGame(gameId: String): Flow<List<GpsLogPoint>> {
        val roomFlow = locationRepository.observeLogsForGame(gameId)
        return roomFlow.map { roomLogs ->
            val seeded = demoRouteLogs[gameId].orEmpty()
            (seeded + roomLogs).sortedBy { it.recordedAtMillis }
        }
    }

    override suspend fun createGame(draft: CreateGameDraft, hostName: String): Result<GameSession> {
        val scheduleCheck = validateGameSchedule(draft.startTimeMillis, draft.endTimeMillis)
        if (!scheduleCheck.isValid) {
            return Result.failure(IllegalArgumentException(scheduleCheck.summaryError ?: "開始・終了日時が不正です。"))
        }
        val startMillis = draft.startTimeMillis!!
        val endMillis = draft.endTimeMillis!!
        val inviteCode = Random.nextInt(100000, 999999).toString()
        val gameId = "game_${UUID.randomUUID().toString().take(8)}"

        val safeOniCount = draft.oniCount.coerceIn(1, 50)
        val safeRunnerCount = draft.runnerCount.coerceIn(1, 50)
        val safeMaxPlayers = (safeOniCount + safeRunnerCount).coerceIn(MIN_PLAYERS, MAX_PLAYERS)
        val rawParticipants = buildList {
            add(
                PlayerParticipant(
                    id = "local_player_self",
                    name = hostName.ifBlank { "タクヤ（あなた）" },
                    role = PlayerRole.ONI,
                    teamId = null,
                    isReady = true,
                    isHost = true,
                    gpsConsentGranted = privacyPrefsProvider().consentInGameLocationSnapshot,
                    currentStationName = "東京",
                    mapX = 0.72f,
                    mapY = 0.52f,
                    routeColorHex = 0xFF00BFA5,
                )
            )
            val botNames = listOf("ユウト", "ハルカ", "ミサキ", "ケンジ", "ソウタ", "アオイ")
            val botColors = listOf(0xFFE53935, 0xFF29B6F6, 0xFFAB47BC, 0xFFFF6D00, 0xFFFFCA28, 0xFF66BB6A)
            val totalBots = (safeMaxPlayers - 1).coerceIn(1, 19)
            for (i in 0 until totalBots) {
                val station = TokyoTransitCatalog.yamanoteAndCoreStations[(i * 2 + 3) % TokyoTransitCatalog.yamanoteAndCoreStations.size]
                add(
                    PlayerParticipant(
                        id = "bot_$i",
                        name = botNames.getOrElse(i) { "プレイヤー${i + 2}" },
                        role = PlayerRole.RUNNER,
                        teamId = null,
                        isReady = true,
                        currentStationName = station.nameJa,
                        mapX = station.mapX,
                        mapY = station.mapY,
                        latitude = station.latitude,
                        longitude = station.longitude,
                        routeColorHex = botColors[i % botColors.size],
                    )
                )
            }
        }

        val safeAutoOni = draft.autoOniTeamCount.coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT)
        val safeAutoRunner = draft.autoRunnerTeamCount.coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT)
        val (participants, teams) = rawParticipants to emptyList<GameTeam>()
        val selectedStandard = TokyoTransitCatalog.defaultMissionPool()
            .filter { it.id in draft.selectedStandardMissionIds }
        val combinedPool = (selectedStandard + draft.customMissions)
            .distinctBy { it.templateId.ifBlank { it.id } }
            .take(30)

        val session = GameSession(
            id = gameId,
            inviteCode = inviteCode,
            title = draft.title.ifBlank { "TOKYO TAG カスタムゲーム" },
            areaLabel = draft.areaLabel.ifBlank { "東京都内全域" },
            startTimeMillis = startMillis,
            endTimeMillis = endMillis,
            maxPlayers = safeMaxPlayers,
            oniCount = safeOniCount,
            runnerCount = safeRunnerCount,
            roleAssignmentMode = if (draft.teamFormationMode == TeamFormationMode.MANUAL) RoleAssignmentMode.MANUAL else RoleAssignmentMode.RANDOM,
            teamFormationMode = draft.teamFormationMode,
            autoOniTeamCount = safeAutoOni,
            autoRunnerTeamCount = safeAutoRunner,
            status = GameStatus.WAITING,
            rules = draft.rules,
            participants = participants,
            teams = teams,
            activeMissions = emptyList(),
            completedMissions = emptyList(),
            availableMissionPool = combinedPool,
            missionTemplates = combinedPool,
            earnedRewards = emptyList(),
            events = emptyList(),
            publishedSnapshots = emptyList(),
            currentUserId = "local_player_self",
        )
        _lobbyGame.value = session
        sampleLobbies[inviteCode] = session
        return Result.success(session)
    }

    override suspend fun joinGameByCode(code: String, playerName: String): Result<GameSession> {
        val cleaned = code.trim()
        if (cleaned.length != 6 || !cleaned.all { it.isDigit() }) {
            return Result.failure(IllegalArgumentException("6桁の数字コードを入力してください。"))
        }
        val found = sampleLobbies[cleaned]
            ?: return Result.failure(NoSuchElementException("コード「$cleaned」に一致する待機中ゲームが見つかりません。デモ用コード（482910 / 109283）をお試しください。"))

        val updatedRaw = if (found.participants.any { it.id == "local_player_self" }) {
            found.participants.map {
                if (it.id == "local_player_self") it.copy(name = playerName) else it
            }
        } else {
            found.participants + PlayerParticipant(
                id = "local_player_self",
                name = playerName.ifBlank { "あなた" },
                role = PlayerRole.RUNNER,
                teamId = null,
                isReady = false,
                isHost = false,
                gpsConsentGranted = privacyPrefsProvider().consentInGameLocationSnapshot,
                currentStationName = "渋谷",
                mapX = 0.29f,
                mapY = 0.72f,
                routeColorHex = 0xFF00BFA5,
            )
        }
        val (participants, teams) = reconcileTeamsPreservingAssignments(updatedRaw, found.teams)
        val joined = found.copy(
            participants = participants,
            teams = teams,
        )
        _lobbyGame.value = joined
        sampleLobbies[cleaned] = joined
        return Result.success(joined)
    }

    override suspend fun toggleReadyInLobby(gameId: String): Result<Unit> {
        val lobby = _lobbyGame.value ?: return Result.failure(IllegalStateException("待機画面が見つかりません"))
        if (lobby.id != gameId) return Result.failure(IllegalStateException("対象ゲームが一致しません"))
        val updated = lobby.copy(
            participants = lobby.participants.map { p ->
                if (p.id == lobby.currentUserId) p.copy(isReady = !p.isReady) else p
            }
        )
        _lobbyGame.value = updated
        sampleLobbies[lobby.inviteCode] = updated
        return Result.success(Unit)
    }

    override suspend fun saveManualTeam(
        gameId: String,
        teamId: String?,
        teamName: String,
        role: PlayerRole,
        memberIds: List<String>,
    ): Result<Unit> {
        val lobby = _lobbyGame.value ?: return Result.failure(IllegalStateException("待機画面が見つかりません"))
        if (lobby.id != gameId) return Result.failure(IllegalStateException("対象ルームが一致しません"))
        if (lobby.currentUser?.isHost != true) {
            return Result.failure(IllegalStateException("チーム編成の変更は主催者のみ行えます"))
        }

        val (participants, teams) = upsertManualTeam(
            participants = lobby.participants,
            existingTeams = lobby.teams,
            teamId = teamId,
            teamName = teamName,
            role = role,
            memberIds = memberIds,
            gameId = gameId,
            resetReadyOnChange = true,
        ).getOrElse { return Result.failure(it) }

        val updated = lobby.copy(
            participants = participants,
            teams = teams,
        )
        _lobbyGame.value = updated
        sampleLobbies[lobby.inviteCode] = updated
        return Result.success(Unit)
    }

    override suspend fun deleteTeam(gameId: String, teamId: String): Result<Unit> {
        val lobby = _lobbyGame.value ?: return Result.failure(IllegalStateException("待機画面が見つかりません"))
        if (lobby.id != gameId) return Result.failure(IllegalStateException("対象ルームが一致しません"))
        if (lobby.currentUser?.isHost != true) {
            return Result.failure(IllegalStateException("チームの削除は主催者のみ行えます"))
        }
        val (participants, teams) = deleteManualTeam(
            participants = lobby.participants,
            existingTeams = lobby.teams,
            teamId = teamId,
            resetReadyOnChange = true,
        )
        val updated = lobby.copy(
            participants = participants,
            teams = teams,
        )
        _lobbyGame.value = updated
        sampleLobbies[lobby.inviteCode] = updated
        return Result.success(Unit)
    }

    override suspend fun movePlayerToTeam(
        gameId: String,
        playerId: String,
        targetTeamId: String?,
    ): Result<Unit> {
        val lobby = _lobbyGame.value ?: return Result.failure(IllegalStateException("待機画面が見つかりません"))
        if (lobby.id != gameId) return Result.failure(IllegalStateException("対象ルームが一致しません"))
        if (lobby.currentUser?.isHost != true) {
            return Result.failure(IllegalStateException("チーム変更は主催者のみ行えます"))
        }
        val (participants, teams) = movePlayerBetweenTeams(
            participants = lobby.participants,
            existingTeams = lobby.teams,
            playerId = playerId,
            targetTeamId = targetTeamId,
            resetReadyOnChange = true,
        )
        val updated = lobby.copy(
            participants = participants,
            teams = teams,
        )
        _lobbyGame.value = updated
        sampleLobbies[lobby.inviteCode] = updated
        return Result.success(Unit)
    }

    override suspend fun assignPlayerRoleAndTeam(
        gameId: String,
        playerId: String,
        role: PlayerRole,
        targetTeamId: String,
        targetTeamName: String,
    ): Result<Unit> {
        val lobby = _lobbyGame.value ?: return Result.failure(IllegalStateException("待機画面が見つかりません"))
        if (lobby.id != gameId) return Result.failure(IllegalStateException("対象ルームが一致しません"))
        if (lobby.currentUser?.isHost != true) {
            return Result.failure(IllegalStateException("役割・チームの割り当ては主催者のみ行えます"))
        }
        val (participants, teams) = assignPlayerToRoleOrTeam(
            participants = lobby.participants,
            existingTeams = lobby.teams,
            playerId = playerId,
            role = role,
            targetTeamId = targetTeamId,
            targetTeamName = targetTeamName,
            gameId = gameId,
            resetReadyOnChange = true,
        )
        val updated = lobby.copy(
            participants = participants,
            teams = teams,
        )
        _lobbyGame.value = updated
        sampleLobbies[lobby.inviteCode] = updated
        return Result.success(Unit)
    }

    override suspend fun randomizeTeams(
        gameId: String,
        oniTeamCount: Int,
        runnerTeamCount: Int,
    ): Result<Unit> {
        val lobby = _lobbyGame.value ?: return Result.failure(IllegalStateException("待機画面が見つかりません"))
        if (lobby.id != gameId) return Result.failure(IllegalStateException("対象ルームが一致しません"))
        if (lobby.currentUser?.isHost != true) {
            return Result.failure(IllegalStateException("ランダム編成は主催者のみ行えます"))
        }
        val (participants, teams) = buildRandomTeamsBalanced(
            participants = lobby.participants,
            oniTeamCount = oniTeamCount,
            runnerTeamCount = runnerTeamCount,
            gameId = gameId,
            resetReadyOnChange = true,
        ).getOrElse { return Result.failure(it) }

        val updated = lobby.copy(
            participants = participants,
            teams = teams,
            teamFormationMode = TeamFormationMode.AUTO,
            roleAssignmentMode = RoleAssignmentMode.RANDOM,
            autoOniTeamCount = oniTeamCount.coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT),
            autoRunnerTeamCount = runnerTeamCount.coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT),
            oniCount = participants.count { it.role == PlayerRole.ONI },
            runnerCount = participants.count { it.role == PlayerRole.RUNNER },
        )
        _lobbyGame.value = updated
        sampleLobbies[lobby.inviteCode] = updated
        return Result.success(Unit)
    }

    override suspend fun updateTeamFormationMode(
        gameId: String,
        mode: TeamFormationMode,
        autoOniTeamCount: Int,
        autoRunnerTeamCount: Int,
    ): Result<Unit> {
        val lobby = _lobbyGame.value ?: return Result.failure(IllegalStateException("待機画面が見つかりません"))
        if (lobby.id != gameId) return Result.failure(IllegalStateException("対象ルームが一致しません"))
        if (lobby.currentUser?.isHost != true) {
            return Result.failure(IllegalStateException("編成方式の変更は主催者のみ行えます"))
        }
        val updated = lobby.copy(
            teamFormationMode = mode,
            roleAssignmentMode = if (mode == TeamFormationMode.MANUAL) RoleAssignmentMode.MANUAL else RoleAssignmentMode.RANDOM,
            autoOniTeamCount = autoOniTeamCount.coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT),
            autoRunnerTeamCount = autoRunnerTeamCount.coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT),
        )
        _lobbyGame.value = updated
        sampleLobbies[lobby.inviteCode] = updated
        return Result.success(Unit)
    }

    override suspend fun updateLobbyRules(gameId: String, rules: GameRuleConfig): Result<Unit> {
        val lobby = _lobbyGame.value ?: return Result.failure(IllegalStateException("待機画面が見つかりません"))
        val updated = lobby.copy(rules = rules)
        _lobbyGame.value = updated
        sampleLobbies[lobby.inviteCode] = updated
        return Result.success(Unit)
    }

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
    ): Result<GameSession> {
        val lobby = _lobbyGame.value ?: return Result.failure(IllegalStateException("待機ルームが見つかりません"))
        if (lobby.id != gameId) return Result.failure(IllegalStateException("対象ルームが一致しません"))
        if (lobby.currentUser?.isHost != true) {
            return Result.failure(IllegalStateException("設定変更は主催者のみ操作できます"))
        }
        if (_simulatedOffline.value) {
            _syncState.value = SyncState.SYNC_ERROR
            return Result.failure(IllegalStateException("オフライン状態のため設定を変更できません"))
        }
        val scheduleCheck = validateGameSchedule(startTimeMillis, endTimeMillis)
        if (!scheduleCheck.isValid) {
            return Result.failure(IllegalArgumentException(scheduleCheck.summaryError ?: "開始・終了日時が不正です。"))
        }

        val safeOni = oniCount.coerceIn(1, 50)
        val safeRunner = runnerCount.coerceIn(1, 50)
        val clampedMax = (safeOni + safeRunner).coerceIn(maxOf(MIN_PLAYERS, lobby.participants.size), MAX_PLAYERS)
        val nextTemplates = missionTemplates
            ?.distinctBy { it.templateId.ifBlank { it.id } }
            ?.take(30)
            ?: lobby.missionTemplates
        val updated = lobby.copy(
            title = title.trim().ifBlank { lobby.title },
            areaLabel = areaLabel.trim().ifBlank { lobby.areaLabel },
            startTimeMillis = startTimeMillis,
            endTimeMillis = endTimeMillis,
            oniCount = safeOni,
            runnerCount = safeRunner,
            maxPlayers = clampedMax,
            teamFormationMode = teamFormationMode,
            autoOniTeamCount = autoOniTeamCount.coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT),
            autoRunnerTeamCount = autoRunnerTeamCount.coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT),
            roleAssignmentMode = roleAssignmentMode,
            rules = rules,
            missionTemplates = nextTemplates,
            availableMissionPool = if (missionTemplates != null) nextTemplates else lobby.availableMissionPool,
        )
        _lobbyGame.value = updated
        sampleLobbies[updated.inviteCode] = updated
        return Result.success(updated)
    }

    override suspend fun dissolveLobby(gameId: String): Result<Unit> {
        val lobby = _lobbyGame.value ?: return Result.failure(IllegalStateException("待機ルームが見つかりません"))
        if (lobby.id != gameId) return Result.failure(IllegalStateException("対象ルームが一致しません"))
        if (lobby.currentUser?.isHost != true) {
            return Result.failure(IllegalStateException("ルームの解散は主催者のみ行えます"))
        }

        sampleLobbies.remove(lobby.inviteCode)
        _lobbyGame.value = null

        val event = GameEvent(
            id = "ev_lobby_dissolve_${System.currentTimeMillis()}",
            gameId = lobby.id,
            type = GameEventType.GAME_ABORTED,
            title = "待機ルームが解散されました",
            description = "${lobby.title} は主催者により開始前に解散されました。",
            timestampMillis = System.currentTimeMillis(),
        )
        notificationHelper.notifyGameEvent(event, notificationPrefsProvider())
        return Result.success(Unit)
    }

    override suspend fun leaveLobby(gameId: String): Result<Unit> {
        val lobby = _lobbyGame.value ?: return Result.failure(IllegalStateException("待機ルームが見つかりません"))
        if (lobby.id != gameId) return Result.failure(IllegalStateException("対象ルームが一致しません"))
        if (lobby.currentUser?.isHost == true) {
            return Result.failure(IllegalStateException("主催者は離脱ではなく「ルームを解散」を選択してください"))
        }

        val remainingRaw = lobby.participants.filterNot { it.id == lobby.currentUserId }
        val (remainingParticipants, remainingTeams) = reconcileTeamsPreservingAssignments(remainingRaw, lobby.teams)
        sampleLobbies[lobby.inviteCode] = lobby.copy(
            participants = remainingParticipants,
            teams = remainingTeams,
        )
        _lobbyGame.value = null
        return Result.success(Unit)
    }

    override suspend fun startGameFromLobby(gameId: String): Result<GameSession> {
        if (_simulatedOffline.value) {
            _syncState.value = SyncState.SYNC_ERROR
            return Result.failure(IllegalStateException("オフライン状態のためゲーム開始を確定できません。通信回復後に再試行してください。"))
        }
        val lobby = _lobbyGame.value ?: return Result.failure(IllegalStateException("待機ゲームが見つかりません"))
        val scheduleCheck = validateGameSchedule(lobby.startTimeMillis, lobby.endTimeMillis)
        if (!scheduleCheck.isValid) {
            return Result.failure(IllegalStateException(scheduleCheck.summaryError ?: "開始・終了日時を確認してください。"))
        }

        val (cleanParticipants, cleanTeams) = reconcileTeamsPreservingAssignments(lobby.participants, lobby.teams)
        val teamValidation = validateTeamFormation(cleanParticipants, cleanTeams)
        if (!teamValidation.isValid) {
            return Result.failure(IllegalStateException(teamValidation.issues.first()))
        }

        val now = System.currentTimeMillis()
        // 終了日時は設定値を基準に保持しつつ、すでに終了時刻を過ぎている場合のみ元の日時差をシフト
        val (effectiveStart, effectiveEnd) = if (lobby.endTimeMillis <= now) {
            val span = (lobby.endTimeMillis - lobby.startTimeMillis).coerceAtLeast(60_000L)
            now to (now + span)
        } else {
            lobby.startTimeMillis to lobby.endTimeMillis
        }

        val templatePool = lobby.missionTemplates
            .ifEmpty { lobby.availableMissionPool }
            .ifEmpty { TokyoTransitCatalog.defaultMissionPool() }
        val missionRule = lobby.rules.missionRule
        val deadlineMs = now + missionRule.issueIntervalMinutes.coerceAtLeast(1) * 60_000L
        val initialMissions = if (missionRule.missionsEnabled) {
            cleanTeams
                .filter { it.role == PlayerRole.RUNNER && it.memberIds.isNotEmpty() && !it.isCaptured }
                .map { team ->
                    val tpl = selectDemoMissionTemplate(
                        pool = templatePool,
                        alreadyIssuedForTeam = emptyList(),
                        issuedCount = 0,
                        selectionMethod = missionRule.selectionMethod,
                        rewardDrawMode = missionRule.rewardDrawMode,
                    )
                    tpl.copy(
                        id = "tm_${team.teamId}_0",
                        templateId = tpl.templateId.ifBlank { tpl.id },
                        teamId = team.teamId,
                        teamName = team.teamName,
                        issuedAtMillis = now,
                        deadlineMillis = deadlineMs,
                        status = MissionStatus.ACTIVE,
                    )
                }
        } else emptyList()

        val initializedTeams = if (missionRule.missionsEnabled) {
            cleanTeams.map { team ->
                if (team.role == PlayerRole.RUNNER && team.memberIds.isNotEmpty() && !team.isCaptured) {
                    team.copy(issuedMissionCount = 1)
                } else team
            }
        } else cleanTeams

        val selfConsent = privacyPrefsProvider().consentInGameLocationSnapshot
        val syncedParticipants = cleanParticipants.map { p ->
            if (p.id == lobby.currentUserId) {
                p.copy(isReady = true, gpsConsentGranted = selfConsent)
            } else {
                p.copy(isReady = true)
            }
        }

        val initialSnapshots = initializedTeams
            .filter { it.role == PlayerRole.RUNNER && !it.isCaptured }
            .flatMap { team ->
                syncedParticipants
                    .filter { it.id in team.memberIds && !it.isCaptured && it.gpsConsentGranted }
                    .map { rep ->
                        PublishedLocationSnapshot(
                            id = "snap_start_${rep.id}",
                            gameId = lobby.id,
                            targetPlayerId = rep.id,
                            targetPlayerName = rep.name,
                            latitude = rep.latitude,
                            longitude = rep.longitude,
                            mapX = rep.mapX,
                            mapY = rep.mapY,
                            nearStationName = TokyoTransitCatalog.nearestAreaLabel(rep.latitude, rep.longitude),
                            capturedAtMillis = now,
                            accuracyMeters = 10f,
                            teamId = team.teamId,
                            teamName = team.teamName,
                            publishedAtMillis = now,
                        )
                    }
            }

        val startEvent = GameEvent(
            id = "ev_start_${lobby.id}",
            gameId = lobby.id,
            type = GameEventType.GAME_STARTED,
            title = "ゲーム開始",
            description = "${lobby.title} が開始されました！",
            timestampMillis = now,
        )

        val active = lobby.copy(
            startTimeMillis = effectiveStart,
            endTimeMillis = effectiveEnd,
            actualStartTimeMillis = now,
            status = GameStatus.ACTIVE,
            participants = syncedParticipants,
            teams = initializedTeams,
            oniCount = syncedParticipants.count { it.role == PlayerRole.ONI },
            runnerCount = syncedParticipants.count { it.role == PlayerRole.RUNNER },
            activeMissions = initialMissions,
            missionTemplates = templatePool,
            availableMissionPool = templatePool,
            publishedSnapshots = initialSnapshots,
            events = listOf(startEvent),
            nextPublishAtMillis = now + lobby.rules.locationRule.publishIntervalMinutes.coerceAtLeast(1) * 60_000L,
        )
        _activeGame.value = active
        _lobbyGame.value = null
        notificationHelper.notifyGameEvent(startEvent, notificationPrefsProvider())
        return Result.success(active)
    }

    override suspend fun requestCaptureTeam(gameId: String, teamId: String): Result<GameSession> = demoCaptureMutex.withLock {
        val current = _activeGame.value ?: return Result.failure(IllegalStateException("進行中のゲームがありません"))
        if (current.id != gameId || current.status != GameStatus.ACTIVE) {
            return Result.failure(IllegalStateException("進行中のゲームのみ確保確認を送信できます"))
        }
        if (_simulatedOffline.value) {
            _syncState.value = SyncState.SYNC_ERROR
            return Result.failure(IllegalStateException("通信エラー：確保確認を送信できませんでした。"))
        }

        val requester = current.currentUser
        if (requester?.role != PlayerRole.ONI) {
            return Result.failure(IllegalStateException("確保確認の送信は鬼のみ実行できます"))
        }
        val targetTeam = current.runnerTeams.find { it.teamId == teamId }
            ?: return Result.failure(IllegalStateException("対象の逃走者チームが見つかりません"))
        if (targetTeam.isCaptured) {
            return Result.failure(IllegalStateException("${targetTeam.teamName} は既に確保済みです"))
        }
        if (targetTeam.hasPendingCaptureRequest) {
            return Result.failure(IllegalStateException("${targetTeam.teamName} には既に確保確認を送信済みです（確認待ち）"))
        }

        val now = maxOf(System.currentTimeMillis(), (targetTeam.captureRequestedAtMillis ?: 0L) + 1L)
        val updatedTeams = current.teams.map { team ->
            if (team.teamId == targetTeam.teamId) {
                team.copy(
                    captureRequestStatus = CaptureRequestStatus.PENDING,
                    captureRequestedByPlayerId = requester.id,
                    captureRequestedByPlayerName = requester.name,
                    captureRequestedAtMillis = now,
                )
            } else team
        }
        val reqEvent = GameEvent(
            id = "ev_cap_req_${targetTeam.teamId}_$now",
            gameId = current.id,
            type = GameEventType.CAPTURE_REQUESTED,
            title = "確保確認（${targetTeam.teamName}）",
            description = "${requester.name} から ${targetTeam.teamName} へ確保確認を送信しました。",
            timestampMillis = now,
            actorPlayerId = requester.id,
            targetTeamId = targetTeam.teamId,
        )
        val updatedSession = current.copy(
            teams = updatedTeams,
            events = listOf(reqEvent) + current.events,
        )
        _syncState.value = SyncState.LOCAL_DEMO
        _activeGame.value = updatedSession
        notificationHelper.notifyGameEvent(reqEvent, notificationPrefsProvider(), isUrgentCapture = true)
        return Result.success(updatedSession)
    }

    override suspend fun confirmCaptureTeam(gameId: String, teamId: String?): Result<GameSession> = demoCaptureMutex.withLock {
        val current = _activeGame.value ?: return Result.failure(IllegalStateException("進行中のゲームがありません"))
        if (current.id != gameId || current.status != GameStatus.ACTIVE) {
            return Result.failure(IllegalStateException("進行中のゲームのみ確保確認を承認できます"))
        }
        if (_simulatedOffline.value) {
            _syncState.value = SyncState.SYNC_ERROR
            return Result.failure(IllegalStateException("通信エラー：サーバーで捕獲を確定できませんでした。捕獲済みには更新されません。"))
        }

        _syncState.value = SyncState.SYNCING
        delay(300)

        val now = System.currentTimeMillis()
        val me = current.currentUser
        if (me?.role != PlayerRole.RUNNER) {
            _syncState.value = SyncState.LOCAL_DEMO
            return Result.failure(IllegalStateException("確保の確定は対象の逃走者チームの操作でのみ行えます"))
        }
        val targetTeam = if (teamId != null) {
            current.runnerTeams.find { it.teamId == teamId }
        } else {
            current.activeRunnerTeams.find { me.id in it.memberIds }
        } ?: run {
            _syncState.value = SyncState.LOCAL_DEMO
            return Result.failure(IllegalStateException("捕獲対象の逃走者チームが見つかりません"))
        }

        if (me.id !in targetTeam.memberIds) {
            _syncState.value = SyncState.LOCAL_DEMO
            return Result.failure(IllegalStateException("自チーム宛の確保確認のみ確定できます"))
        }
        if (targetTeam.isCaptured) {
            _syncState.value = SyncState.LOCAL_DEMO
            return Result.failure(IllegalStateException("${targetTeam.teamName} は既に確保済みです"))
        }
        if (!targetTeam.hasPendingCaptureRequest) {
            _syncState.value = SyncState.LOCAL_DEMO
            return Result.failure(IllegalStateException("鬼からの確保確認メッセージがまだ届いていません"))
        }

        val catcherId = targetTeam.captureRequestedByPlayerId
        val catcherName = targetTeam.captureRequestedByPlayerName ?: "鬼"
        val memberIdSet = targetTeam.memberIds.toSet()
        val updatedParticipants = current.participants.map { p ->
            if (p.id in memberIdSet) {
                p.copy(
                    isCaptured = true,
                    capturedAtMillis = now,
                    capturedByPlayerId = catcherId,
                )
            } else p
        }
        val updatedTeams = current.teams.map { t ->
            if (t.teamId == targetTeam.teamId) {
                t.copy(
                    isCaptured = true,
                    capturedAtMillis = now,
                    capturedByPlayerId = catcherId,
                    captureRequestStatus = CaptureRequestStatus.CONFIRMED,
                    captureConfirmedByPlayerId = me.id,
                )
            } else t
        }

        val capturedMembers = updatedParticipants.filter { it.id in memberIdSet }
        val memberNames = capturedMembers.joinToString("・") { it.name }
        val repMember = capturedMembers.firstOrNull()

        val captureEvent = GameEvent(
            id = "ev_cap_team_${targetTeam.teamId}_$now",
            gameId = current.id,
            type = GameEventType.PLAYER_CAPTURED,
            title = "${targetTeam.teamName}の確保が確定しました",
            description = "$catcherName の確保確認を ${me.name} が承認し、${targetTeam.teamName}（$memberNames）の確保が確定しました。",
            timestampMillis = now,
            actorPlayerId = me.id,
            targetPlayerId = targetTeam.teamId,
            targetTeamId = targetTeam.teamId,
            capturedMemberIds = capturedMembers.map { it.id },
            mapX = repMember?.mapX,
            mapY = repMember?.mapY,
        )

        val allRunnerTeamsCaptured = updatedTeams
            .filter { it.role == PlayerRole.RUNNER && it.memberIds.isNotEmpty() }
            .none { !it.isCaptured }

        val preliminarySession = current.copy(
            participants = updatedParticipants,
            teams = updatedTeams,
            status = if (allRunnerTeamsCaptured) GameStatus.FINISHED else GameStatus.ACTIVE,
            winnerSide = if (allRunnerTeamsCaptured) WinnerSide.ONI else null,
            winningTeamIds = emptyList(),
            winningTeamNames = emptyList(),
            actualEndTimeMillis = if (allRunnerTeamsCaptured) now else null,
        )

        val finalEvents = if (allRunnerTeamsCaptured) {
            val endEvent = GameEvent(
                id = "ev_end_allcap_$now",
                gameId = current.id,
                type = GameEventType.GAME_ENDED,
                title = preliminarySession.victoryMessage(),
                description = "すべての逃走者チームが確保されたためゲーム終了です。",
                timestampMillis = now,
            )
            listOf(endEvent, captureEvent) + current.events
        } else {
            listOf(captureEvent) + current.events
        }

        val updatedSession = preliminarySession.copy(events = finalEvents)

        _syncState.value = SyncState.LOCAL_DEMO
        notificationHelper.notifyTeamCapture(
            event = captureEvent,
            capturedTeamMembers = capturedMembers,
            allParticipants = updatedParticipants,
            prefs = notificationPrefsProvider(),
        )

        if (allRunnerTeamsCaptured) {
            archiveFinishedGame(updatedSession)
            notificationHelper.notifyGameEvent(finalEvents.first(), notificationPrefsProvider(), isUrgentCapture = true)
        } else {
            _activeGame.value = updatedSession
        }
        return Result.success(updatedSession)
    }

    override suspend fun rejectCaptureTeam(gameId: String, teamId: String?): Result<GameSession> = demoCaptureMutex.withLock {
        val current = _activeGame.value ?: return Result.failure(IllegalStateException("進行中のゲームがありません"))
        if (current.id != gameId || current.status != GameStatus.ACTIVE) {
            return Result.failure(IllegalStateException("進行中のゲームのみ確保確認を拒否できます"))
        }
        if (_simulatedOffline.value) {
            _syncState.value = SyncState.SYNC_ERROR
            return Result.failure(IllegalStateException("通信エラー：サーバーへ確保拒否を送信できませんでした。"))
        }

        val me = current.currentUser
        if (me?.role != PlayerRole.RUNNER) {
            return Result.failure(IllegalStateException("確保の拒否は対象の逃走者チームの操作でのみ行えます"))
        }
        val targetTeam = if (teamId != null) {
            current.runnerTeams.find { it.teamId == teamId }
        } else {
            current.activeRunnerTeams.find { me.id in it.memberIds }
        } ?: return Result.failure(IllegalStateException("対象の逃走者チームが見つかりません"))

        if (me.id !in targetTeam.memberIds) {
            return Result.failure(IllegalStateException("自チーム宛の確保確認のみ拒否できます"))
        }
        if (targetTeam.isCaptured) {
            return Result.failure(IllegalStateException("${targetTeam.teamName} は既に確保済みです"))
        }
        if (!targetTeam.hasPendingCaptureRequest) {
            return Result.failure(IllegalStateException("現在、未処理の確保依頼はありません"))
        }

        val now = maxOf(System.currentTimeMillis(), (targetTeam.captureRejectedAtMillis ?: 0L) + 1L)
        val catcherName = targetTeam.captureRequestedByPlayerName ?: "鬼"
        val updatedTeams = current.teams.map { t ->
            if (t.teamId == targetTeam.teamId) {
                t.copy(
                    captureRequestStatus = CaptureRequestStatus.REJECTED,
                    captureRejectedByPlayerId = me.id,
                    captureRejectedByPlayerName = me.name,
                    captureRejectedAtMillis = now,
                )
            } else t
        }
        val rejectEvent = GameEvent(
            id = "ev_cap_rej_${targetTeam.teamId}_$now",
            gameId = current.id,
            type = GameEventType.CAPTURE_REJECTED,
            title = "${targetTeam.teamName}が確保を拒否",
            description = "${me.name} が $catcherName からの確保依頼を拒否しました。",
            timestampMillis = now,
            actorPlayerId = me.id,
            targetTeamId = targetTeam.teamId,
        )
        val updatedSession = current.copy(
            teams = updatedTeams,
            events = listOf(rejectEvent) + current.events,
        )
        _syncState.value = SyncState.LOCAL_DEMO
        _activeGame.value = updatedSession
        notificationHelper.notifyGameEvent(rejectEvent, notificationPrefsProvider())
        return Result.success(updatedSession)
    }

    override suspend fun reportMissionComplete(
        gameId: String,
        missionId: String,
        proofPhotoUri: String?,
    ): Result<GameSession> = demoCaptureMutex.withLock {
        val current = _activeGame.value ?: return Result.failure(IllegalStateException("ゲーム終了後または進行中のゲームがありません"))
        if (current.id != gameId || current.status != GameStatus.ACTIVE) {
            return Result.failure(IllegalStateException("ゲーム終了後はミッション達成を報告できません"))
        }
        if (_simulatedOffline.value) {
            _syncState.value = SyncState.SYNC_ERROR
            return Result.failure(IllegalStateException("通信エラー：ミッション達成をサーバーに送信できませんでした。"))
        }
        val missionRule = current.rules.missionRule
        if (!missionRule.missionsEnabled) {
            return Result.failure(IllegalStateException("このゲームではミッション機能が無効です"))
        }

        val user = current.currentUser
            ?: return Result.failure(IllegalStateException("参加者情報が見つかりません"))
        if (user.role != PlayerRole.RUNNER) {
            return Result.failure(IllegalStateException("ミッション達成報告は逃走者チームのみ実行できます"))
        }
        val userTeam = user.teamId?.let { tid -> current.teams.firstOrNull { it.teamId == tid } }
            ?: return Result.failure(IllegalStateException("所属チームが見つかりません"))
        if (userTeam.role != PlayerRole.RUNNER || userTeam.isCaptured) {
            return Result.failure(IllegalStateException("確保済みのチームはミッション達成を報告できません"))
        }

        val existingMission = (current.activeMissions + current.completedMissions).find { it.id == missionId }
            ?: return Result.failure(IllegalArgumentException("対象ミッションが見つかりません"))
        if (existingMission.teamId != null && existingMission.teamId != userTeam.teamId) {
            return Result.failure(IllegalStateException("自チームのミッションのみ達成報告できます"))
        }
        if (existingMission.status == MissionStatus.COMPLETED) {
            if (existingMission.completedByPlayerId == user.id) {
                return Result.success(current)
            }
            return Result.failure(IllegalStateException("このミッションは既に ${existingMission.completedByPlayerName ?: "メンバー"} が達成済みです"))
        }
        if (existingMission.status != MissionStatus.ACTIVE) {
            return Result.failure(IllegalStateException("このミッションは現在進行中ではありません"))
        }

        val now = System.currentTimeMillis()
        val rewardId = "rew_$missionId"
        val shouldGrantReward = missionRule.rewardsEnabled && current.earnedRewards.none { it.id == rewardId }
        val rewardType = when {
            existingMission.rewardType != RewardType.SKIP_NEXT_LOCATION_PUBLISH ||
                missionRule.rewardDrawMode != RewardDrawMode.SHARED_LIST -> existingMission.rewardType
            else -> RewardType.entries[current.completedMissions.size % RewardType.entries.size]
        }

        val grantedReward: RewardItem? = if (shouldGrantReward) {
            val title = existingMission.customRewardLabel?.trim()?.takeIf { it.isNotEmpty() }
                ?: rewardType.titleJa
            RewardItem(
                id = rewardId,
                type = rewardType,
                title = title,
                description = rewardType.descriptionJa,
                remainingUses = rewardType.defaultUses,
                maxUses = rewardType.defaultUses,
                grantedAtMillis = now,
                sourceMissionTitle = existingMission.title,
                teamId = userTeam.teamId,
                teamName = userTeam.teamName,
                sourceMissionDocId = missionId,
                status = RewardStatus.AVAILABLE,
            )
        } else null

        val completedMission = existingMission.copy(
            status = MissionStatus.COMPLETED,
            teamId = existingMission.teamId ?: userTeam.teamId,
            teamName = existingMission.teamName ?: userTeam.teamName,
            completedByPlayerId = user.id,
            completedByPlayerName = user.name,
            completedAtMillis = now,
            proofPhotoUri = proofPhotoUri,
            rewardId = if (missionRule.rewardsEnabled) rewardId else null,
        )

        val completeEvent = GameEvent(
            id = "ev_mcomp_${existingMission.id}_$now",
            gameId = current.id,
            type = GameEventType.MISSION_COMPLETED,
            title = "ミッション達成: ${existingMission.title}",
            description = "${userTeam.teamName}（${user.name}）が達成報告を行いました。",
            timestampMillis = now,
            actorPlayerId = user.id,
            targetTeamId = userTeam.teamId,
            mapX = existingMission.targetMapX,
            mapY = existingMission.targetMapY,
        )

        val newEvents = buildList {
            if (grantedReward != null) {
                add(
                    GameEvent(
                        id = "ev_rw_${grantedReward.id}",
                        gameId = current.id,
                        type = GameEventType.REWARD_GRANTED,
                        title = "報酬獲得: ${grantedReward.title}",
                        description = "${userTeam.teamName}: ${grantedReward.description}",
                        timestampMillis = now,
                        actorPlayerId = user.id,
                        targetTeamId = userTeam.teamId,
                    )
                )
            }
            add(completeEvent)
            addAll(current.events)
        }

        val updated = current.copy(
            activeMissions = current.activeMissions.filterNot { it.id == missionId },
            completedMissions = listOf(completedMission) + current.completedMissions,
            earnedRewards = if (grantedReward != null) listOf(grantedReward) + current.earnedRewards else current.earnedRewards,
            events = newEvents,
        )
        _activeGame.value = updated
        notificationHelper.notifyGameEvent(completeEvent, notificationPrefsProvider())
        return Result.success(updated)
    }

    override suspend fun issueNextMission(gameId: String): Result<GameSession> = demoCaptureMutex.withLock {
        val current = _activeGame.value ?: return Result.failure(IllegalStateException("進行中のゲームがありません"))
        if (current.id != gameId || current.status != GameStatus.ACTIVE) {
            return Result.failure(IllegalStateException("ゲーム終了後は新しいミッションを受領できません"))
        }
        if (_simulatedOffline.value) {
            _syncState.value = SyncState.SYNC_ERROR
            return Result.failure(IllegalStateException("通信エラー：オフライン状態のためミッションを受領できません。"))
        }
        if (!current.rules.missionRule.missionsEnabled) {
            return Result.failure(IllegalStateException("このゲームではミッション機能が無効です"))
        }
        val user = current.currentUser
            ?: return Result.failure(IllegalStateException("参加者情報が見つかりません"))
        if (user.role != PlayerRole.RUNNER) {
            return Result.failure(IllegalStateException("ミッション受領は逃走者チームのみ実行できます"))
        }
        val userTeam = user.teamId?.let { tid -> current.teams.firstOrNull { it.teamId == tid } }
            ?: return Result.failure(IllegalStateException("所属チームが見つかりません"))
        if (userTeam.role != PlayerRole.RUNNER || userTeam.isCaptured) {
            return Result.failure(IllegalStateException("生存中の逃走者チームメンバーのみ次のミッションを受領できます"))
        }

        val teamActiveCount = current.activeMissionsForTeam(userTeam.teamId).size
        val maxConcurrent = current.rules.missionRule.maxConcurrentMissions.coerceAtLeast(1)
        if (teamActiveCount >= maxConcurrent) {
            return Result.failure(IllegalStateException("同時進行できるミッション上限（${maxConcurrent}件）に達しています"))
        }

        val pool = current.missionTemplates
            .ifEmpty { current.availableMissionPool }
            .ifEmpty { TokyoTransitCatalog.defaultMissionPool() }
        val teamHistory = (current.activeMissions + current.completedMissions)
            .filter { it.teamId == userTeam.teamId }
        val seq = maxOf(userTeam.issuedMissionCount, teamHistory.size)
        val missionDocId = "tm_${userTeam.teamId}_$seq"
        if (teamHistory.any { it.id == missionDocId }) {
            return Result.success(current)
        }

        val nextTemplate = selectDemoMissionTemplate(
            pool = pool,
            alreadyIssuedForTeam = teamHistory,
            issuedCount = seq,
            selectionMethod = current.rules.missionRule.selectionMethod,
            rewardDrawMode = current.rules.missionRule.rewardDrawMode,
        )

        val now = System.currentTimeMillis()
        val issued = nextTemplate.copy(
            id = missionDocId,
            templateId = nextTemplate.templateId.ifBlank { nextTemplate.id },
            teamId = userTeam.teamId,
            teamName = userTeam.teamName,
            issuedAtMillis = now,
            deadlineMillis = now + current.rules.missionRule.issueIntervalMinutes.coerceAtLeast(1) * 60_000L,
            status = MissionStatus.ACTIVE,
        )
        val event = GameEvent(
            id = "ev_miss_${issued.id}_$now",
            gameId = current.id,
            type = GameEventType.MISSION_ISSUED,
            title = "新ミッション: ${issued.title}",
            description = "${userTeam.teamName}: ${issued.description}",
            timestampMillis = now,
            targetTeamId = userTeam.teamId,
            mapX = issued.targetMapX,
            mapY = issued.targetMapY,
        )

        val updatedTeams = current.teams.map { t ->
            if (t.teamId == userTeam.teamId) t.copy(issuedMissionCount = seq + 1) else t
        }
        val updated = current.copy(
            teams = updatedTeams,
            activeMissions = current.activeMissions + issued,
            events = listOf(event) + current.events,
        )
        _activeGame.value = updated
        notificationHelper.notifyGameEvent(event, notificationPrefsProvider())
        return Result.success(updated)
    }

    override suspend fun useReward(gameId: String, rewardId: String): Result<GameSession> = demoCaptureMutex.withLock {
        val current = _activeGame.value ?: return Result.failure(IllegalStateException("進行中のゲームがありません"))
        if (current.id != gameId || current.status != GameStatus.ACTIVE) {
            return Result.failure(IllegalStateException("ゲーム終了後は報酬を使用できません"))
        }
        if (_simulatedOffline.value) {
            _syncState.value = SyncState.SYNC_ERROR
            return Result.failure(IllegalStateException("通信エラー：サーバーで報酬使用を確認できなかったため、回数は消費されませんでした。"))
        }
        val user = current.currentUser
            ?: return Result.failure(IllegalStateException("参加者情報が見つかりません"))
        if (user.role != PlayerRole.RUNNER) {
            return Result.failure(IllegalStateException("報酬の使用は逃走者チームのみ実行できます"))
        }
        val userTeam = user.teamId?.let { tid -> current.teams.firstOrNull { it.teamId == tid } }
            ?: return Result.failure(IllegalStateException("所属チームが見つかりません"))
        if (userTeam.role != PlayerRole.RUNNER || userTeam.isCaptured) {
            return Result.failure(IllegalStateException("確保済みのチームは報酬を使用できません"))
        }

        val reward = current.earnedRewards.find { it.id == rewardId }
            ?: return Result.failure(IllegalStateException("指定された報酬が見つかりません"))
        if (reward.teamId != null && reward.teamId != userTeam.teamId) {
            return Result.failure(IllegalStateException("自チームに付与された報酬のみ使用できます"))
        }
        if (reward.remainingUses <= 0) {
            return Result.failure(IllegalStateException("この報酬はすでに使用済みです（二重使用はできません）"))
        }

        _syncState.value = SyncState.SYNCING
        delay(200)

        val now = System.currentTimeMillis()
        val intervalMs = current.rules.locationRule.publishIntervalMinutes.coerceAtLeast(1) * 60_000L
        val normalNext = maxOf(computeNextPublishAtMillis(current, user.id), now)
        val effectUntilMillis: Long? = when (reward.type) {
            RewardType.SKIP_NEXT_LOCATION_PUBLISH -> normalNext + intervalMs
            RewardType.DELAY_NEXT_PUBLISH_10M -> normalNext + 10 * 60_000L
            RewardType.GRACE_PERIOD_15M -> now + 15 * 60_000L
            RewardType.REVEAL_ONI_LOCATION_ONCE -> now + 3 * 60_000L
            RewardType.LIFT_TRANSIT_LIMIT_ONCE -> null
        }

        val newRemaining = (reward.remainingUses - 1).coerceAtLeast(0)
        val newStatus = when {
            newRemaining > 0 -> RewardStatus.AVAILABLE
            effectUntilMillis != null -> RewardStatus.ACTIVE_EFFECT
            else -> RewardStatus.EXHAUSTED
        }

        val updatedRewards = current.earnedRewards.map {
            if (it.id == rewardId) {
                it.copy(
                    remainingUses = newRemaining,
                    status = newStatus,
                    effectUntilMillis = effectUntilMillis,
                    effectConsumed = (effectUntilMillis == null),
                    lastUsedByPlayerId = user.id,
                    lastUsedByPlayerName = user.name,
                    lastUsedAtMillis = now,
                )
            } else it
        }

        val updatedTeams = if (reward.type == RewardType.REVEAL_ONI_LOCATION_ONCE && effectUntilMillis != null) {
            current.teams.map { t ->
                if (t.teamId == userTeam.teamId) t.copy(oniRevealedUntilMillis = effectUntilMillis) else t
            }
        } else current.teams

        val oniRevealedUntil = if (reward.type == RewardType.REVEAL_ONI_LOCATION_ONCE) {
            effectUntilMillis
        } else {
            current.oniRevealedUntilMillis
        }

        val event = GameEvent(
            id = "ev_rw_use_${reward.id}_$now",
            gameId = current.id,
            type = GameEventType.REWARD_USED,
            title = "報酬を使用: ${reward.title}",
            description = "${userTeam.teamName}（${user.name}）が使用しました。",
            timestampMillis = now,
            actorPlayerId = user.id,
            targetTeamId = userTeam.teamId,
        )

        val preliminary = current.copy(
            teams = updatedTeams,
            earnedRewards = updatedRewards,
            oniRevealedUntilMillis = oniRevealedUntil,
            events = listOf(event) + current.events,
        )
        val updated = preliminary.copy(
            nextPublishAtMillis = computeNextPublishAtMillis(preliminary, user.id),
        )
        _syncState.value = SyncState.LOCAL_DEMO
        _activeGame.value = updated
        notificationHelper.notifyGameEvent(event, notificationPrefsProvider())
        return Result.success(updated)
    }

    override suspend fun publishLocationSnapshotNow(gameId: String): Result<GameSession> {
        val current = _activeGame.value ?: return Result.failure(IllegalStateException("進行中のゲームがありません"))
        if (current.id != gameId || current.status != GameStatus.ACTIVE) {
            return Result.failure(IllegalStateException("進行中のゲームのみ位置情報を公開できます"))
        }
        val now = System.currentTimeMillis()
        val stations = TokyoTransitCatalog.yamanoteAndCoreStations
        val latestUserPoint = locationRepository.getLatestRecordedPoint(gameId, current.currentUserId)

        val updatedParticipants = current.participants.mapIndexed { idx, p ->
            if (p.isCaptured) p
            else if (p.id == current.currentUserId) {
                if (latestUserPoint != null) {
                    p.copy(
                        latitude = latestUserPoint.latitude,
                        longitude = latestUserPoint.longitude,
                        mapX = latestUserPoint.mapX,
                        mapY = latestUserPoint.mapY,
                        currentStationName = TokyoTransitCatalog.nearestAreaLabel(
                            latestUserPoint.latitude,
                            latestUserPoint.longitude,
                        ),
                    )
                } else p
            } else {
                val nextStation = stations[(stations.indexOfFirst { it.nameJa == p.currentStationName }.coerceAtLeast(0) + 1 + idx) % stations.size]
                p.copy(
                    currentStationName = nextStation.nameJa,
                    mapX = nextStation.mapX,
                    mapY = nextStation.mapY,
                    latitude = nextStation.latitude,
                    longitude = nextStation.longitude,
                )
            }
        }

        val newSnapshots = current.activeRunnerTeams.flatMap { team ->
            val skipForTeam = current.isSkipPublishActiveForTeam(team.teamId, now)
            val graceForTeam = current.isGracePeriodActiveForTeam(team.teamId, now)
            updatedParticipants
                .filter { p ->
                    p.id in team.memberIds &&
                        !p.isCaptured &&
                        p.gpsConsentGranted &&
                        !skipForTeam &&
                        !(p.id == current.currentUserId && current.skipNextPublishForUser)
                }
                .map { runner ->
                    val useUserPoint = runner.id == current.currentUserId && latestUserPoint != null
                    val lat = if (useUserPoint) latestUserPoint!!.latitude else runner.latitude
                    val lng = if (useUserPoint) latestUserPoint!!.longitude else runner.longitude
                    val mx = if (useUserPoint) latestUserPoint!!.mapX else runner.mapX
                    val my = if (useUserPoint) latestUserPoint!!.mapY else runner.mapY
                    val recordedAt = if (useUserPoint) latestUserPoint!!.recordedAtMillis else now
                    val accuracy = if (useUserPoint) latestUserPoint!!.accuracyMeters else (8 + Random.nextInt(12)).toFloat()
                    val isDelayed = useUserPoint && (now - recordedAt) > MAX_PUBLISHABLE_FIX_AGE_MS
                    PublishedLocationSnapshot(
                        id = "snap_${runner.id}_$now",
                        gameId = current.id,
                        targetPlayerId = runner.id,
                        targetPlayerName = runner.name,
                        latitude = lat,
                        longitude = lng,
                        mapX = mx,
                        mapY = my,
                        nearStationName = if (graceForTeam) {
                            "東京都区部（エリア表示のみ）"
                        } else {
                            TokyoTransitCatalog.nearestAreaLabel(lat, lng)
                        },
                        capturedAtMillis = recordedAt,
                        accuracyMeters = accuracy,
                        isDelayedFallback = isDelayed,
                        teamId = team.teamId,
                        teamName = team.teamName,
                        publishedAtMillis = now,
                    )
                }
        }

        val event = GameEvent(
            id = "ev_locpub_$now",
            gameId = current.id,
            type = GameEventType.LOCATION_PUBLISHED,
            title = "位置情報スナップショット公開",
            description = "${newSnapshots.size}名分の位置情報が更新されました。",
            timestampMillis = now,
        )

        val publishedRunnerIds = newSnapshots.map { it.targetPlayerId }.toSet()
        val finalParticipants = updatedParticipants.map { p ->
            if (p.id in publishedRunnerIds) p.copy(lastLocationPublishedAtMillis = now) else p
        }
        val preliminary = current.copy(
            participants = finalParticipants,
            publishedSnapshots = newSnapshots,
            skipNextPublishForUser = false,
            events = listOf(event) + current.events,
        )
        val updated = preliminary.copy(
            nextPublishAtMillis = computeNextPublishAtMillis(preliminary, current.currentUserId),
        )
        _activeGame.value = updated
        return Result.success(updated)
    }

    private fun selectDemoMissionTemplate(
        pool: List<MissionItem>,
        alreadyIssuedForTeam: List<MissionItem>,
        issuedCount: Int,
        selectionMethod: MissionSelectionMethod,
        rewardDrawMode: RewardDrawMode,
    ): MissionItem {
        val safePool = pool.ifEmpty { TokyoTransitCatalog.defaultMissionPool() }
        val cycleIndex = alreadyIssuedForTeam.size / safePool.size
        val usedInCycle = alreadyIssuedForTeam
            .drop(cycleIndex * safePool.size)
            .map { it.templateId.ifBlank { it.id } }
            .toSet()
        val unusedInCycle = safePool.filter { it.templateId.ifBlank { it.id } !in usedInCycle }
            .ifEmpty { safePool }
        val chosen = when (selectionMethod) {
            MissionSelectionMethod.ORDERED_LIST -> safePool[issuedCount % safePool.size]
            MissionSelectionMethod.NON_REPEATING_CYCLE -> unusedInCycle.first()
            MissionSelectionMethod.RANDOM_POOL -> unusedInCycle.random()
        }
        val resolvedReward = if (rewardDrawMode == RewardDrawMode.RANDOM_POOL) {
            RewardType.entries.random()
        } else {
            chosen.rewardType
        }
        return chosen.copy(rewardType = resolvedReward)
    }

    suspend fun publishLocationSnapshotIfDue(gameId: String): Result<GameSession> {
        val current = _activeGame.value ?: return Result.failure(IllegalStateException("進行中のゲームがありません"))
        if (current.id != gameId || current.status != GameStatus.ACTIVE) {
            return Result.failure(IllegalStateException("進行中のゲームのみ位置公開できます"))
        }
        if (_simulatedOffline.value) {
            return Result.failure(IllegalStateException("オフライン状態のため位置情報を公開できません"))
        }
        val now = System.currentTimeMillis()
        val latestPoint = locationRepository.getLatestRecordedPoint(gameId, current.currentUserId)
            ?: com.example.domain.model.GpsLogPoint(
                gameId = gameId,
                playerId = current.currentUserId,
                playerName = current.currentUser?.name ?: "逃走者",
                latitude = current.currentUser?.latitude ?: 35.6812,
                longitude = current.currentUser?.longitude ?: 139.7671,
                mapX = current.currentUser?.mapX ?: 0.72f,
                mapY = current.currentUser?.mapY ?: 0.52f,
                accuracyMeters = 10f,
                speedMps = null,
                recordedAtMillis = now,
            )
        val eligibility = evaluatePublishEligibility(
            session = current,
            uid = current.currentUserId,
            latestPoint = latestPoint,
            isOnline = true,
            simulatedOffline = false,
            nowMillis = now,
            lastOnlineRecoveredAtMillis = 0L,
        )
        if (!eligibility.shouldPublish) {
            return Result.failure(IllegalStateException(eligibility.reason ?: "公開間隔にまだ達していません"))
        }
        return publishLocationSnapshotNow(gameId)
    }

    override suspend fun updateLocationConsent(consentGranted: Boolean): Result<Unit> {
        val now = System.currentTimeMillis()
        _lobbyGame.value?.let { lobby ->
            val updated = lobby.copy(
                participants = lobby.participants.map { p ->
                    if (p.id == lobby.currentUserId) {
                        p.copy(gpsConsentGranted = consentGranted, gpsConsentUpdatedAtMillis = now)
                    } else p
                }
            )
            _lobbyGame.value = updated
            sampleLobbies[updated.inviteCode] = updated
        }
        sampleLobbies.replaceAll { _, lobby ->
            lobby.copy(
                participants = lobby.participants.map { p ->
                    if (p.id == lobby.currentUserId) {
                        p.copy(gpsConsentGranted = consentGranted, gpsConsentUpdatedAtMillis = now)
                    } else p
                }
            )
        }
        _activeGame.value?.let { active ->
            val withConsent = active.copy(
                participants = active.participants.map { p ->
                    if (p.id == active.currentUserId) {
                        p.copy(gpsConsentGranted = consentGranted, gpsConsentUpdatedAtMillis = now)
                    } else p
                }
            )
            _activeGame.value = withConsent.copy(
                publishedSnapshots = filterVisiblePublishedSnapshotsForOni(withConsent)
            )
        }
        return Result.success(Unit)
    }

    override suspend fun abortGame(gameId: String): Result<GameSession> = demoCaptureMutex.withLock {
        val current = _activeGame.value ?: return Result.failure(IllegalStateException("進行中のゲームがありません"))
        if (current.id != gameId || current.status != GameStatus.ACTIVE) {
            return Result.success(current)
        }
        val now = System.currentTimeMillis()
        val event = GameEvent(
            id = "ev_abort_$now",
            gameId = current.id,
            type = GameEventType.GAME_ABORTED,
            title = "引き分け",
            description = "安全・天候・参加者合意によりゲームを終了しました。",
            timestampMillis = now,
        )
        val finished = current.copy(
            status = GameStatus.ABORTED,
            winnerSide = WinnerSide.ABORTED,
            winningTeamIds = emptyList(),
            winningTeamNames = emptyList(),
            actualEndTimeMillis = now,
            events = listOf(event) + current.events,
        )
        archiveFinishedGame(finished)
        notificationHelper.notifyGameEvent(event, notificationPrefsProvider(), isUrgentCapture = true)
        return Result.success(finished)
    }

    override suspend fun finishGameByTimeout(gameId: String): Result<GameSession> = demoCaptureMutex.withLock {
        val current = _activeGame.value ?: return Result.failure(IllegalStateException("進行中のゲームがありません"))
        if (current.id != gameId || current.status != GameStatus.ACTIVE) {
            return Result.success(current)
        }
        val now = System.currentTimeMillis()
        val runnerTeams = current.runnerTeams.filter { it.memberIds.isNotEmpty() }
        val survivingTeams = runnerTeams.filter { !it.isCaptured }
        val (winner, winIds, winNames) = when {
            survivingTeams.isNotEmpty() -> Triple(
                WinnerSide.RUNNER,
                survivingTeams.map { it.teamId },
                survivingTeams.map { it.teamName },
            )
            runnerTeams.isNotEmpty() -> Triple(WinnerSide.ONI, emptyList(), emptyList())
            else -> Triple(WinnerSide.ABORTED, emptyList(), emptyList())
        }
        val preliminary = current.copy(
            status = GameStatus.FINISHED,
            winnerSide = winner,
            winningTeamIds = winIds,
            winningTeamNames = winNames,
            actualEndTimeMillis = now,
        )
        val event = GameEvent(
            id = "ev_timeout_$now",
            gameId = current.id,
            type = GameEventType.GAME_ENDED,
            title = preliminary.victoryMessage(),
            description = "残存逃走者 ${current.activeRunners.size}名（${survivingTeams.size}チーム）でゲーム終了です。",
            timestampMillis = now,
        )
        val finished = preliminary.copy(events = listOf(event) + current.events)
        archiveFinishedGame(finished)
        notificationHelper.notifyGameEvent(event, notificationPrefsProvider(), isUrgentCapture = true)
        return Result.success(finished)
    }

    private fun archiveFinishedGame(finished: GameSession) {
        demoRouteLogs[finished.id] = buildDemoRouteLogs(
            session = finished,
            startMillis = finished.startTimeMillis,
            endMillis = finished.actualEndTimeMillis ?: System.currentTimeMillis(),
        )
        _pastGames.update { listOf(finished) + it.filterNot { g -> g.id == finished.id } }
        _activeGame.value = null
    }

    override suspend fun switchDemoPerspectiveRole(gameId: String): Result<GameSession> {
        val current = _activeGame.value ?: return Result.failure(IllegalStateException("進行中のゲームがありません"))
        val updated = current.copy(
            participants = current.participants.map { p ->
                if (p.id == current.currentUserId) {
                    p.copy(role = if (p.role == PlayerRole.ONI) PlayerRole.RUNNER else PlayerRole.ONI)
                } else p
            }
        )
        _activeGame.value = updated
        return Result.success(updated)
    }

    override fun setSimulatedOffline(offline: Boolean) {
        _simulatedOffline.value = offline
        _syncState.value = if (offline) SyncState.OFFLINE else SyncState.LOCAL_DEMO
    }

    override suspend fun deleteAllLocalHistory(): Result<Unit> {
        locationRepository.clearAllLocalLogs()
        demoRouteLogs.clear()
        _pastGames.value = emptyList()
        return Result.success(Unit)
    }

    override fun getSampleLobbyCodes(): List<Pair<String, String>> =
        sampleLobbies.values.map { it.inviteCode to it.title }

    override fun resumeDemoActiveGame(): GameSession? = _activeGame.value
}
