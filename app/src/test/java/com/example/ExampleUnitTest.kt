package com.example

import com.example.data.firebase.GameDto
import com.example.data.firebase.GameTeamDto
import com.example.data.firebase.GpsLogDto
import com.example.data.firebase.MissionTemplateDto
import com.example.data.firebase.PublishedLocationDto
import com.example.data.firebase.TeamMissionDto
import com.example.data.firebase.TeamRewardDto
import com.example.data.firebase.toFirestoreMap
import com.example.data.firebase.toFirestoreTemplateMap
import com.example.data.local.GpsLogEntity
import com.example.data.local.TokyoTransitCatalog
import com.example.domain.model.AppPlayMode
import com.example.domain.model.AppSettingsState
import com.example.domain.model.AppThemeMode
import com.example.domain.model.CaptureRequestStatus
import com.example.domain.model.CaptureRuleConfig
import com.example.domain.model.CreateGameDraft
import com.example.domain.model.DEFAULT_ONI_TEAM_ID
import com.example.domain.model.DEFAULT_ONI_TEAM_NAME
import com.example.domain.model.GameEvent
import com.example.domain.model.GameEventType
import com.example.domain.model.GameRuleConfig
import com.example.domain.model.GameSession
import com.example.domain.model.GameStatus
import com.example.domain.model.GameTeam
import com.example.domain.model.GpsLogPoint
import com.example.domain.model.GpsSignalState
import com.example.domain.model.GpsStatus
import com.example.domain.model.GpsSyncStatus
import com.example.domain.model.LocationPublishMethod
import com.example.domain.model.LocationRuleConfig
import com.example.domain.model.MAX_PLAYERS
import com.example.domain.model.MIN_PLAYERS
import com.example.domain.model.MissionItem
import com.example.domain.model.MissionRuleConfig
import com.example.domain.model.MissionSelectionMethod
import com.example.domain.model.MissionStatus
import com.example.domain.model.MissionType
import com.example.domain.model.PlayerParticipant
import com.example.domain.model.PlayerRole
import com.example.domain.model.PublishedLocationSnapshot
import com.example.domain.model.RUNNER_TEAM_PRESETS
import com.example.domain.model.RemoteGameStatus
import com.example.domain.model.RewardDrawMode
import com.example.domain.model.RewardItem
import com.example.domain.model.RewardStatus
import com.example.domain.model.RewardType
import com.example.domain.model.RoleAssignmentMode
import com.example.domain.model.TeamFormationMode
import com.example.domain.model.TransitRuleConfig
import com.example.domain.model.WinnerSide
import com.example.domain.model.assignPlayerToRoleOrTeam
import com.example.domain.model.buildJstDateTimeMillis
import com.example.domain.model.buildRandomTeamsBalanced
import com.example.domain.model.deleteManualTeam
import com.example.domain.model.computeNextPublishAtMillis
import com.example.domain.model.evaluatePublishEligibility
import com.example.domain.model.extractJstDateTimeParts
import com.example.domain.model.filterVisiblePublishedSnapshotsForOni
import com.example.domain.model.formatDurationBetweenJa
import com.example.domain.model.formatDurationJa
import com.example.domain.model.formatScheduleJst
import com.example.domain.model.isPublishedSnapshotStale
import com.example.domain.model.jstDateToUtcMidnightMillis
import com.example.domain.model.movePlayerBetweenTeams
import com.example.domain.model.reconcileTeamsPreservingAssignments
import com.example.domain.model.upsertManualTeam
import com.example.domain.model.utcMidnightMillisToJstDate
import com.example.domain.model.validateGameSchedule
import com.example.domain.model.validateTeamFormation
import com.example.domain.model.victoryMessage
import com.example.ui.components.formatCountdown
import com.example.ui.map.MapCoordinate
import com.example.ui.map.MapLibreInitializer
import com.example.ui.map.MapMarkerCategory
import com.example.ui.map.MapMarkerSpec
import com.example.ui.map.MapPolylineSpec
import com.example.ui.map.OsmTileConfig
import com.example.ui.map.TeamMapColorPalette
import com.example.ui.map.TileHealthState
import com.example.ui.map.buildMarkerFeatureCollection
import com.example.ui.map.buildPolylineFeatureCollection
import com.example.ui.map.buildTacticalMapOverlay
import com.example.ui.screens.game.StatusDebounceEvaluator
import com.example.ui.screens.game.UiGpsDisplayState
import com.google.firebase.Timestamp
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class ExampleUnitTest {
    @Test
    fun `default theme mode is LIGHT and default play mode is ONLINE_FIREBASE`() {
        val settings = AppSettingsState()
        assertEquals(AppThemeMode.LIGHT, settings.themeMode)
        assertEquals(AppPlayMode.ONLINE_FIREBASE, settings.playMode)
    }

    @Test
    fun `create game draft initializes valid schedule and headcount defaults`() {
        val draft = CreateGameDraft()
        assertEquals("都内リアル鬼ごっこ", draft.title)
        assertEquals(1, draft.oniCount)
        assertEquals(3, draft.runnerCount)
        assertEquals(4, draft.maxPlayers)
        assertEquals(TeamFormationMode.MANUAL, draft.teamFormationMode)
        assertEquals(RoleAssignmentMode.MANUAL, draft.roleAssignmentMode)
        assertTrue(draft.rules.captureRule.teamBatchCapture)
        assertEquals(15, draft.rules.locationRule.publishIntervalMinutes)
        assertEquals(45, draft.rules.missionRule.issueIntervalMinutes)
        assertTrue(validateGameSchedule(draft.startTimeMillis, draft.endTimeMillis).isValid)
    }

    @Test
    fun `winner side and game status values match domain expectations`() {
        assertEquals(PlayerRole.ONI, PlayerRole.valueOf("ONI"))
        assertEquals(PlayerRole.RUNNER, PlayerRole.valueOf("RUNNER"))
        assertEquals(GameStatus.ACTIVE, GameStatus.valueOf("ACTIVE"))
        assertEquals(WinnerSide.ONI, WinnerSide.valueOf("ONI"))
        assertEquals(2, MIN_PLAYERS)
        assertEquals(100, MAX_PLAYERS)
    }

    @Test
    fun `remote game status maps cleanly to domain game status with safe fallback`() {
        assertEquals(GameStatus.WAITING, RemoteGameStatus.fromRaw("LOBBY").domainStatus)
        assertEquals(GameStatus.WAITING, RemoteGameStatus.fromRaw("READY").domainStatus)
        assertEquals(GameStatus.ACTIVE, RemoteGameStatus.fromRaw("RUNNING").domainStatus)
        assertEquals(GameStatus.FINISHED, RemoteGameStatus.fromRaw("CAPTURED").domainStatus)
        assertEquals(GameStatus.FINISHED, RemoteGameStatus.fromRaw("TIME_OVER").domainStatus)
        assertEquals(GameStatus.ABORTED, RemoteGameStatus.fromRaw("CANCELLED").domainStatus)
        assertEquals(RemoteGameStatus.LOBBY, RemoteGameStatus.fromRaw("UNKNOWN_STATE"))
    }

    @Test
    fun `schedule validation enforces start before end and flags incomplete or invalid inputs`() {
        val start = buildJstDateTimeMillis(2026, 12, 20, 10, 0)
        val sameTime = buildJstDateTimeMillis(2026, 12, 20, 10, 0)
        val earlier = buildJstDateTimeMillis(2026, 12, 20, 9, 59)
        val validEnd = buildJstDateTimeMillis(2026, 12, 20, 13, 30)
        val over365End = start + 366L * 24L * 60L * 60_000L

        assertFalse(validateGameSchedule(null, null).isValid)
        assertFalse(validateGameSchedule(null, validEnd).isValid)
        assertFalse(validateGameSchedule(start, null).isValid)
        assertFalse(validateGameSchedule(start, sameTime).isValid)
        assertFalse(validateGameSchedule(start, earlier).isValid)
        assertFalse(validateGameSchedule(start, over365End).isValid)

        val ok = validateGameSchedule(start, validEnd)
        assertTrue(ok.isValid)
        assertNull(ok.startError)
        assertNull(ok.endError)
        assertEquals("3時間30分", formatDurationBetweenJa(start, validEnd))
        assertEquals("2026/12/20 10:00", formatScheduleJst(start))
    }

    @Test
    fun `JST calendar and DatePicker UTC midnight conversion never shift dates`() {
        val ts = buildJstDateTimeMillis(2026, 5, 1, 0, 15)
        val parts = extractJstDateTimeParts(ts)
        assertEquals(2026, parts.year)
        assertEquals(5, parts.month)
        assertEquals(1, parts.dayOfMonth)
        assertEquals(0, parts.hour)
        assertEquals(15, parts.minute)

        val utcMidnight = jstDateToUtcMidnightMillis(2026, 5, 1)
        val (y, m, d) = utcMidnightMillisToJstDate(utcMidnight)
        assertEquals(Triple(2026, 5, 1), Triple(y, m, d))
    }

    @Test
    fun `game rule config round-trips cleanly through Firestore map and supports legacy fallback`() {
        val original = GameRuleConfig(
            locationRule = LocationRuleConfig(
                publishIntervalMinutes = 10,
                publishMethod = LocationPublishMethod.SNAPSHOT_INTERVAL,
                gpsLoggingEnabled = false,
                gpsUpdateIntervalSeconds = 20,
            ),
            transitRule = TransitRuleConfig(
                stationLimitEnabled = false,
                maxConsecutiveStations = 5,
                tempOverrideAllowed = false,
                maxOverrideUses = 2,
                extraTransitRuleNote = "山手線内のみ乗車可",
                extraTransitRuleEnabled = false,
            ),
            captureRule = CaptureRuleConfig(
                visualConfirmationRequired = true,
                preventGpsAutoCapture = true,
                teamBatchCapture = false,
            ),
            missionRule = MissionRuleConfig(
                missionsEnabled = false,
                issueIntervalMinutes = 30,
                maxConcurrentMissions = 3,
                selectionMethod = MissionSelectionMethod.ORDERED_LIST,
                rewardsEnabled = false,
                rewardDrawMode = RewardDrawMode.SHARED_LIST,
            ),
        )
        val map = original.toFirestoreMap()
        assertEquals(19, map.size)
        assertEquals(original, GameDto(rules = map).toDomainRules())

        // 旧フォーマット（teamCaptureEnabled / STATION_PASS_ONLY 等）の読み込み互換
        val legacyRestored = GameDto(
            rules = mapOf(
                "teamCaptureEnabled" to false,
                "publishMethod" to "STATION_PASS_ONLY",
            ),
        ).toDomainRules()
        assertFalse(legacyRestored.captureRule.teamBatchCapture)
        assertEquals(LocationPublishMethod.SNAPSHOT_INTERVAL, legacyRestored.locationRule.publishMethod)
    }

    @Test
    fun `GameDto deserializes startAt and endAt timestamps and falls back to legacy schedule fields`() {
        val sMillis = buildJstDateTimeMillis(2026, 8, 10, 14, 0)
        val eMillis = buildJstDateTimeMillis(2026, 8, 10, 18, 0)
        val newDto = GameDto(
            id = "g_new",
            gameName = "新形式ゲーム",
            startAt = Timestamp(Date(sMillis)),
            endAt = Timestamp(Date(eMillis)),
            teamFormationMode = "MANUAL",
            autoOniTeamCount = 2,
            autoRunnerTeamCount = 3,
        )
        val newSession = newDto.toDomainSession("u1", emptyList(), emptyList())
        assertEquals(sMillis, newSession.startTimeMillis)
        assertEquals(eMillis, newSession.endTimeMillis)
        assertEquals(TeamFormationMode.MANUAL, newSession.teamFormationMode)
        assertEquals(2, newSession.autoOniTeamCount)
        assertEquals(3, newSession.autoRunnerTeamCount)

        val legacyStart = 1_780_000_000_000L
        val legacyDto = GameDto(
            id = "g_old",
            gameName = "旧形式ゲーム",
            plannedStartMillis = legacyStart,
            durationMinutes = 90,
        )
        val legacySession = legacyDto.toDomainSession("u1", emptyList(), emptyList())
        assertEquals(legacyStart, legacySession.startTimeMillis)
        assertEquals(legacyStart + 90 * 60_000L, legacySession.endTimeMillis)
    }

    @Test
    fun `GameTeamDto preserves ONI and RUNNER roles when converting to domain`() {
        val oniDto = GameTeamDto(
            teamId = "team_oni_1",
            gameId = "g1",
            teamName = "鬼チーム1",
            role = "ONI",
            memberUids = listOf("u1", "u2"),
        )
        val oniDomain = oniDto.toDomainTeam("g1")
        assertEquals(PlayerRole.ONI, oniDomain.role)
        assertEquals("鬼チーム1", oniDomain.teamName)
        assertEquals(listOf("u1", "u2"), oniDomain.memberIds)
    }

    @Test
    fun `duration formatter and countdown handle multi-day and short durations`() {
        assertEquals("2日3時間45分", formatDurationJa(3105))
        assertEquals("5分", formatDurationJa(5))
        assertEquals("1日", formatDurationJa(1440))
        assertEquals("0分", formatDurationJa(0))
        assertEquals("02:05:09", formatCountdown((2 * 3600L + 5 * 60L + 9L) * 1000L))
        assertEquals("2日 03:04:05", formatCountdown((2 * 86_400L + 3 * 3600L + 4 * 60L + 5L) * 1000L))
        assertEquals("00:00:00", formatCountdown(-1000L))
    }

    @Test
    fun `validateTeamFormation catches unassigned members, missing roles, duplicates, and approves 1v1`() {
        val u1 = PlayerParticipant(id = "u1", name = "A", role = PlayerRole.ONI, teamId = "t_oni")
        val u2 = PlayerParticipant(id = "u2", name = "B", role = PlayerRole.RUNNER, teamId = "t_run")
        val oniTeam = GameTeam(teamId = "t_oni", teamName = "鬼A", role = PlayerRole.ONI, memberIds = listOf("u1"))
        val runTeam = GameTeam(teamId = "t_run", teamName = "逃走者B", role = PlayerRole.RUNNER, memberIds = listOf("u2"))

        // 1v1 最小編成は有効
        assertTrue(validateTeamFormation(listOf(u1, u2), listOf(oniTeam, runTeam)).isValid)

        // 未所属あり
        val u3 = PlayerParticipant(id = "u3", name = "C", role = PlayerRole.RUNNER, teamId = null)
        val withUnassigned = validateTeamFormation(listOf(u1, u2, u3), listOf(oniTeam, runTeam))
        assertFalse(withUnassigned.isValid)
        assertTrue(withUnassigned.issues.any { it.contains("未所属の参加者が1人います") })

        // 鬼チームなし
        val noOni = validateTeamFormation(listOf(u1, u2), listOf(GameTeam("t_run2", teamName = "逃走組", role = PlayerRole.RUNNER, memberIds = listOf("u1", "u2"))))
        assertFalse(noOni.isValid)
        assertTrue(noOni.issues.any { it.contains("鬼チームがまだ作成されていません") })

        // 重複所属
        val dup = validateTeamFormation(
            listOf(u1, u2),
            listOf(oniTeam, runTeam.copy(memberIds = listOf("u1", "u2"))),
        )
        assertFalse(dup.isValid)
        assertEquals(setOf("u1"), dup.duplicateMemberIds)
    }

    @Test
    fun `buildRandomTeamsBalanced distributes arbitrarily across oni and runner teams and resets ready state`() {
        val participants = (1..6).map { idx ->
            PlayerParticipant(
                id = "u$idx",
                name = "Player$idx",
                role = PlayerRole.RUNNER,
                isReady = true,
            )
        }
        val (updated, teams) = buildRandomTeamsBalanced(
            participants = participants,
            oniTeamCount = 2,
            runnerTeamCount = 3,
            gameId = "g1",
            resetReadyOnChange = true,
        ).getOrThrow()

        assertEquals(5, teams.size)
        assertEquals(2, teams.count { it.role == PlayerRole.ONI })
        assertEquals(3, teams.count { it.role == PlayerRole.RUNNER })
        assertTrue(teams.all { it.memberIds.isNotEmpty() })
        assertEquals(6, teams.flatMap { it.memberIds }.distinct().size)
        assertTrue(validateTeamFormation(updated, teams).isValid)
        // チーム割り当てが変わったメンバーは準備完了がリセットされる
        assertTrue(updated.all { !it.isReady })

        // チーム数が人数を超える場合はエラー
        val tooMany = buildRandomTeamsBalanced(participants, oniTeamCount = 4, runnerTeamCount = 3)
        assertTrue(tooMany.isFailure)
    }

    @Test
    fun `manual team upsert, move, and delete maintain consistency and return orphans to unassigned`() {
        val p1 = PlayerParticipant(id = "u1", name = "ホスト", role = PlayerRole.RUNNER, isHost = true, isReady = true)
        val p2 = PlayerParticipant(id = "u2", name = "ケンジ", role = PlayerRole.RUNNER, isReady = true)
        val p3 = PlayerParticipant(id = "u3", name = "ハルカ", role = PlayerRole.RUNNER, isReady = true)

        // 1. 鬼チーム作成（チーム名省略 -> 自動命名 "鬼チーム1"）
        val (s1Parts, s1Teams) = upsertManualTeam(
            participants = listOf(p1, p2, p3),
            existingTeams = emptyList(),
            teamId = null,
            teamName = "",
            role = PlayerRole.ONI,
            memberIds = listOf("u1"),
            resetReadyOnChange = true,
        ).getOrThrow()
        assertEquals(1, s1Teams.size)
        assertEquals("鬼チーム1", s1Teams[0].teamName)
        assertEquals(PlayerRole.ONI, s1Parts.first { it.id == "u1" }.role)
        assertFalse(s1Parts.first { it.id == "u1" }.isReady)

        // 2. 逃走者チーム作成（同じ役割内での重複名はエラー）
        val (s2Parts, s2Teams) = upsertManualTeam(
            participants = s1Parts,
            existingTeams = s1Teams,
            teamId = null,
            teamName = "渋谷組",
            role = PlayerRole.RUNNER,
            memberIds = listOf("u2", "u3"),
        ).getOrThrow()
        val dupName = upsertManualTeam(
            participants = s2Parts,
            existingTeams = s2Teams,
            teamId = null,
            teamName = "渋谷組",
            role = PlayerRole.RUNNER,
            memberIds = listOf("u3"),
        )
        assertTrue(dupName.isFailure)

        // 3. u2 を鬼チーム1へ移動 -> 渋谷組には u3 のみ残る
        val (s3Parts, s3Teams) = movePlayerBetweenTeams(
            participants = s2Parts,
            existingTeams = s2Teams,
            playerId = "u2",
            targetTeamId = s1Teams[0].teamId,
        )
        assertEquals(PlayerRole.ONI, s3Parts.first { it.id == "u2" }.role)
        assertEquals(listOf("u3"), s3Teams.first { it.teamName == "渋谷組" }.memberIds)

        // 4. 渋谷組を削除 -> u3 は未所属に戻る
        val (s4Parts, s4Teams) = deleteManualTeam(
            participants = s3Parts,
            existingTeams = s3Teams,
            teamId = s3Teams.first { it.teamName == "渋谷組" }.teamId,
        )
        assertNull(s4Parts.first { it.id == "u3" }.teamId)
        assertEquals(1, s4Teams.size)

        // 5. u3 がルーム離脱した場合は既存チームを壊さず整合
        val (s5Parts, s5Teams) = reconcileTeamsPreservingAssignments(
            participants = s4Parts.filterNot { it.id == "u3" },
            existingTeams = s4Teams,
        )
        assertEquals(2, s5Parts.size)
        assertEquals(1, s5Teams.size)
    }

    @Test
    fun `assignPlayerToRoleOrTeam assigns oni and runner teams A to D and cleans up empty teams`() {
        assertEquals(listOf("逃走者チームA", "逃走者チームB", "逃走者チームC", "逃走者チームD"), RUNNER_TEAM_PRESETS.map { it.teamName })

        val u1 = PlayerParticipant(id = "u1", name = "ホスト", role = PlayerRole.ONI, isHost = true, isReady = true)
        val u2 = PlayerParticipant(id = "u2", name = "ユウト", role = PlayerRole.RUNNER, isReady = true)

        // 1. u1 を鬼に割り当て
        val (p1, t1) = assignPlayerToRoleOrTeam(
            participants = listOf(u1, u2),
            existingTeams = emptyList(),
            playerId = "u1",
            role = PlayerRole.ONI,
            targetTeamId = DEFAULT_ONI_TEAM_ID,
            targetTeamName = DEFAULT_ONI_TEAM_NAME,
            gameId = "g1",
            resetReadyOnChange = true,
        )
        assertEquals(1, t1.size)
        assertEquals(DEFAULT_ONI_TEAM_ID, p1.first { it.id == "u1" }.teamId)
        assertEquals(PlayerRole.ONI, p1.first { it.id == "u1" }.role)

        // 2. u2 を逃走者チームBへ割り当て
        val presetB = RUNNER_TEAM_PRESETS[1]
        val (p2, t2) = assignPlayerToRoleOrTeam(
            participants = p1,
            existingTeams = t1,
            playerId = "u2",
            role = PlayerRole.RUNNER,
            targetTeamId = presetB.teamId,
            targetTeamName = presetB.teamName,
            gameId = "g1",
            resetReadyOnChange = true,
        )
        assertEquals(2, t2.size)
        assertEquals(presetB.teamId, p2.first { it.id == "u2" }.teamId)
        assertEquals(PlayerRole.RUNNER, p2.first { it.id == "u2" }.role)
        assertFalse(p2.first { it.id == "u2" }.isReady)
        assertTrue(validateTeamFormation(p2, t2).isValid)

        // 3. u2 を逃走者チームDへ移動 -> 空になった逃走者チームBは自動削除される
        val presetD = RUNNER_TEAM_PRESETS[3]
        val (p3, t3) = assignPlayerToRoleOrTeam(
            participants = p2,
            existingTeams = t2,
            playerId = "u2",
            role = PlayerRole.RUNNER,
            targetTeamId = presetD.teamId,
            targetTeamName = presetD.teamName,
            gameId = "g1",
            resetReadyOnChange = true,
        )
        assertEquals(2, t3.size)
        assertNull(t3.firstOrNull { it.teamId == presetB.teamId })
        assertEquals(presetD.teamId, p3.first { it.id == "u2" }.teamId)
        assertTrue(validateTeamFormation(p3, t3).isValid)
    }

    @Test
    fun `GameSession tracks active and captured runner teams until all runner teams are captured`() {
        val session = GameSession(
            id = "g_cap",
            inviteCode = "123456",
            title = "捕獲テスト",
            areaLabel = "都内",
            startTimeMillis = 1000L,
            endTimeMillis = 9000L,
            maxPlayers = 4,
            oniCount = 1,
            runnerCount = 3,
            roleAssignmentMode = RoleAssignmentMode.MANUAL,
            status = GameStatus.ACTIVE,
            rules = GameRuleConfig(),
            participants = listOf(
                PlayerParticipant("o1", "鬼1", PlayerRole.ONI, teamId = "t_oni"),
                PlayerParticipant("r1", "逃1", PlayerRole.RUNNER, teamId = "t_r1", isCaptured = true, capturedAtMillis = 5000L),
                PlayerParticipant("r2", "逃2", PlayerRole.RUNNER, teamId = "t_r1", isCaptured = true, capturedAtMillis = 5000L),
                PlayerParticipant("r3", "逃3", PlayerRole.RUNNER, teamId = "t_r2", isCaptured = false),
            ),
            teams = listOf(
                GameTeam("t_oni", "g_cap", "鬼チーム1", PlayerRole.ONI, listOf("o1")),
                GameTeam("t_r1", "g_cap", "逃走者チーム1", PlayerRole.RUNNER, listOf("r1", "r2"), isCaptured = true, capturedAtMillis = 5000L),
                GameTeam("t_r2", "g_cap", "逃走者チーム2", PlayerRole.RUNNER, listOf("r3"), isCaptured = false),
            ),
            activeMissions = emptyList(),
            completedMissions = emptyList(),
            availableMissionPool = emptyList(),
            earnedRewards = emptyList(),
            events = listOf(
                GameEvent(
                    id = "ev1",
                    gameId = "g_cap",
                    type = GameEventType.PLAYER_CAPTURED,
                    title = "捕獲",
                    description = "逃走者チーム1を捕獲",
                    timestampMillis = 5000L,
                    targetTeamId = "t_r1",
                    capturedMemberIds = listOf("r1", "r2"),
                )
            ),
            publishedSnapshots = emptyList(),
            currentUserId = "o1",
        )

        assertEquals(1, session.activeRunnerTeams.size)
        assertEquals("t_r2", session.activeRunnerTeams.single().teamId)
        assertEquals(1, session.capturedRunnerTeams.size)
        assertEquals(1, session.activeRunners.size)
        assertEquals(2, session.capturedRunners.size)
        assertTrue(session.unassignedParticipants.isEmpty())
    }

    @Test
    fun `OpenStreetMap configuration targets Tokyo Station with public OSM tiles and attribution`() {
        assertEquals(35.6812, OsmTileConfig.TOKYO_STATION_COORDINATE.latitude, 0.0001)
        assertEquals(139.7671, OsmTileConfig.TOKYO_STATION_COORDINATE.longitude, 0.0001)
        assertEquals("https://tile.openstreetmap.org/{z}/{x}/{y}.png", OsmTileConfig.TILE_URL_TEMPLATE)
        assertEquals("© OpenStreetMap contributors", OsmTileConfig.ATTRIBUTION_TEXT)
        assertEquals("asset://osm_raster_style.json", OsmTileConfig.STYLE_ASSET_URI)
    }

    @Test
    fun `tactical map overlay supports markers, polylines, and per-team color coding`() {
        val teamColors = mapOf("team_alpha" to 0xFFAB47BCL, "team_oni" to 0xFFE53935L)
        val self = PlayerParticipant(
            id = "u1",
            name = "テスト",
            role = PlayerRole.RUNNER,
            teamId = "team_alpha",
            latitude = 35.6812,
            longitude = 139.7671,
        )
        val extraMarker = MapMarkerSpec(
            id = "custom_1",
            position = MapCoordinate(35.6896, 139.7006),
            title = "新宿チェックポイント",
            category = MapMarkerCategory.CUSTOM,
            colorHex = TeamMapColorPalette.colorHexForTeam("team_alpha", PlayerRole.RUNNER, teamColors),
            teamId = "team_alpha",
        )
        val extraLine = MapPolylineSpec(
            id = "line_1",
            points = listOf(
                MapCoordinate(35.6812, 139.7671),
                MapCoordinate(35.6896, 139.7006),
            ),
            colorHex = TeamMapColorPalette.colorHexForTeam("team_alpha", PlayerRole.RUNNER, teamColors),
            teamId = "team_alpha",
        )

        val overlay = buildTacticalMapOverlay(
            viewerRole = PlayerRole.RUNNER,
            selfPlayer = self,
            teamColors = teamColors,
            extraMarkers = listOf(extraMarker),
            extraPolylines = listOf(extraLine),
        )
        assertEquals(2, overlay.markers.size)
        assertEquals(0xFFAB47BCL, overlay.markers.first().colorHex)
        assertEquals(1, overlay.polylines.size)

        val markerFc = buildMarkerFeatureCollection(overlay.markers)
        val lineFc = buildPolylineFeatureCollection(overlay.polylines)
        assertEquals(2, markerFc.features()?.size)
        assertEquals("#AB47BC", markerFc.features()?.first()?.getStringProperty("color"))
        assertEquals(1, lineFc.features()?.size)
        assertEquals("#AB47BC", lineFc.features()?.first()?.getStringProperty("color"))
        assertEquals("custom_1", markerFc.features()?.last()?.getStringProperty("markerId"))
    }

    @Test
    fun `GpsLogEntity and Firestore DTOs preserve telemetry metadata and consent flags`() {
        val recordedMs = 1_785_000_123_000L
        val point = GpsLogPoint(
            id = 42L,
            gameId = "game_gps_1",
            playerId = "u_runner_1",
            playerName = "ランナー1",
            latitude = 35.681236,
            longitude = 139.767125,
            mapX = 0.72f,
            mapY = 0.52f,
            accuracyMeters = 65.5f,
            speedMps = 4.2f,
            recordedAtMillis = recordedMs,
            isSynced = false,
            logId = "log-uuid-001",
            teamId = "team_runner_a",
            role = PlayerRole.RUNNER,
            gpsConsentGranted = false,
            altitudeMeters = 18.4,
            bearingDegrees = 135.0f,
            syncedAtMillis = null,
            syncStatus = GpsSyncStatus.FAILED,
            isWeakSignal = true,
        )

        val entity = GpsLogEntity.fromDomain(point)
        val restoredLocal = entity.toDomain()
        assertEquals(point, restoredLocal)
        assertEquals(GpsSyncStatus.FAILED, restoredLocal.syncStatus)
        assertFalse(restoredLocal.isSynced)
        assertFalse(restoredLocal.gpsConsentGranted)
        assertTrue(restoredLocal.isWeakSignal)

        val fsMap = point.toFirestoreMap(authenticatedUid = "u_runner_1")
        assertEquals("log-uuid-001", fsMap["logId"])
        assertEquals("u_runner_1", fsMap["uid"])
        assertEquals("RUNNER", fsMap["role"])
        assertEquals(false, fsMap["gpsConsentGranted"])
        assertEquals(true, fsMap["isWeakSignal"])
        assertEquals(18.4, fsMap["altitudeMeters"])

        val remoteDto = GpsLogDto(
            id = "log-uuid-001",
            logId = "log-uuid-001",
            gameId = "game_gps_1",
            uid = "u_runner_1",
            playerName = "ランナー1",
            teamId = "team_runner_a",
            role = "RUNNER",
            gpsConsentGranted = true,
            latitude = 35.681236,
            longitude = 139.767125,
            accuracyMeters = 12.0,
            altitudeMeters = 18.4,
            speedMps = 4.2,
            bearingDegrees = 135.0,
            recordedAtMillis = recordedMs,
            isWeakSignal = false,
        )
        val restoredRemote = remoteDto.toDomainPoint()
        assertEquals(GpsSyncStatus.SYNCED, restoredRemote.syncStatus)
        assertTrue(restoredRemote.isSynced)
        assertEquals("team_runner_a", restoredRemote.teamId)
        assertEquals(PlayerRole.RUNNER, restoredRemote.role)
        assertEquals(18.4, restoredRemote.altitudeMeters!!, 0.001)
        assertEquals(135.0f, restoredRemote.bearingDegrees!!, 0.001f)

        val snapDto = PublishedLocationDto(
            id = "snap_team_runner_a_1",
            snapshotId = "snap_team_runner_a_1",
            gameId = "game_gps_1",
            teamId = "team_runner_a",
            teamName = "逃走者チームA",
            playerId = "u_runner_1",
            targetPlayerName = "逃走者チームA",
            nearStationName = "東京駅周辺",
            latitude = 35.6812,
            longitude = 139.7671,
            accuracyMeters = 14.0,
            recordedAtMillis = recordedMs,
            publishedAtMillis = recordedMs + 5000L,
            isDelayedFallback = true,
        )
        val domainSnap = snapDto.toDomainSnapshot()
        assertEquals("team_runner_a", domainSnap.teamId)
        assertEquals("逃走者チームA", domainSnap.teamName)
        assertEquals(recordedMs, domainSnap.capturedAtMillis)
        assertEquals(recordedMs + 5000L, domainSnap.publishedAtMillis)
        assertTrue(domainSnap.isDelayedFallback)
    }

    @Test
    fun `buildTacticalMapOverlay enforces strict Oni vs Runner isolation and excludes captured teams`() {
        val oni = PlayerParticipant("o1", "鬼ホスト", PlayerRole.ONI, teamId = "team_oni", latitude = 35.6812, longitude = 139.7671)
        val mateA = PlayerParticipant("r1", "仲間A", PlayerRole.RUNNER, teamId = "team_a", latitude = 35.6896, longitude = 139.7006)
        val mateACaptured = PlayerParticipant("r2", "捕獲A", PlayerRole.RUNNER, teamId = "team_a", isCaptured = true, latitude = 35.6984, longitude = 139.7731)
        val otherTeamB = PlayerParticipant("r3", "別チームB", PlayerRole.RUNNER, teamId = "team_b", latitude = 35.6580, longitude = 139.7016)
        val selfRunner = PlayerParticipant("r0", "自分A", PlayerRole.RUNNER, teamId = "team_a", latitude = 35.7141, longitude = 139.7774)

        val snaps = listOf(
            PublishedLocationSnapshot("s1", "g1", "r1", "チームA", 35.6890, 139.7010, 0.25f, 0.46f, "新宿駅周辺", 1000L, 12f, teamId = "team_a", teamName = "逃走者チームA", publishedAtMillis = 1000L),
            PublishedLocationSnapshot("s2", "g1", "r1", "チームA", 35.7295, 139.7109, 0.34f, 0.16f, "池袋駅周辺", 2000L, 10f, teamId = "team_a", teamName = "逃走者チームA", publishedAtMillis = 2000L),
            PublishedLocationSnapshot("s3", "g1", "r3", "チームB", 35.6580, 139.7016, 0.29f, 0.72f, "渋谷駅周辺", 2500L, 10f, teamId = "team_b", teamName = "逃走者チームB", publishedAtMillis = 2500L),
        )

        // 鬼視点: team_b が捕獲済みなら、未捕獲 team_a の最新スナップショット (s2) と自分 (o1) のみ表示
        val oniOverlay = buildTacticalMapOverlay(
            viewerRole = PlayerRole.ONI,
            selfPlayer = oni,
            teamMates = listOf(mateA, otherTeamB), // 渡されても鬼視点では無視される
            publishedSnapshots = snaps,
            capturedTeamIds = setOf("team_b"),
        )
        assertEquals(2, oniOverlay.markers.size)
        val oniSnap = oniOverlay.markers.first { it.category == MapMarkerCategory.RUNNER_SNAPSHOT }
        assertEquals("snap_s2", oniSnap.id)
        assertEquals("池袋駅周辺", oniSnap.subtitle)
        assertTrue(oniOverlay.markers.none { it.category == MapMarkerCategory.TEAM_MEMBER })

        // 逃走者視点: 同じチームの未捕獲仲間 (mateA) と自分のみ表示。別チーム (otherTeamB) や捕獲済み仲間、未公開の鬼は表示されない
        val runnerOverlay = buildTacticalMapOverlay(
            viewerRole = PlayerRole.RUNNER,
            selfPlayer = selfRunner,
            teamMates = listOf(selfRunner, mateA, mateACaptured, otherTeamB),
            oniPlayers = listOf(oni),
            showOniLocations = false,
            publishedSnapshots = snaps,
        )
        assertEquals(2, runnerOverlay.markers.size)
        assertTrue(runnerOverlay.markers.any { it.id == "self_r0" })
        assertTrue(runnerOverlay.markers.any { it.id == "mate_r1" })
        assertTrue(runnerOverlay.markers.none { it.category == MapMarkerCategory.ONI })
        assertTrue(runnerOverlay.markers.none { it.category == MapMarkerCategory.RUNNER_SNAPSHOT })
    }

    @Test
    fun `TokyoTransitCatalog resolves nearby stations and preserves prior lastUpdatedMillis on signal loss`() {
        assertEquals("東京駅周辺", TokyoTransitCatalog.nearestAreaLabel(35.6812, 139.7671))
        assertEquals("計測エリア内", TokyoTransitCatalog.nearestAreaLabel(35.0000, 139.0000))
        assertEquals("東京周辺", TokyoTransitCatalog.nearestAreaLabel(0.0, 0.0))

        val previousStatus = GpsStatus(
            hasLocationPermission = true,
            isTrackingActive = true,
            signalState = GpsSignalState.ACTIVE,
            lastAccuracyMeters = 10f,
            lastUpdatedMillis = 123_456_789L,
            lastLatitude = 35.6812,
            lastLongitude = 139.7671,
        )
        val lostStatus = previousStatus.copy(
            signalState = GpsSignalState.SIGNAL_LOST,
            lastFailureAtMillis = 123_500_000L,
            errorMessage = "GPS信号を取得できません",
        )
        assertEquals(123_456_789L, lostStatus.lastUpdatedMillis)
        assertEquals(35.6812, lostStatus.lastLatitude!!, 0.0001)
    }

    @Test
    fun `MapLibreInitializer filters canceled requests and separates online partial tile errors from offline state`() {
        MapLibreInitializer.resetTileHealth()
        assertTrue(MapLibreInitializer.osmUserAgent.startsWith("TOKYO-TAG-Android/"))

        assertTrue(MapLibreInitializer.isCancellationException(callCanceled = true, error = IOException("any")))
        assertTrue(MapLibreInitializer.isCancellationException(callCanceled = false, error = IOException("Canceled")))
        assertTrue(MapLibreInitializer.isCancellationException(callCanceled = false, error = IOException("Socket closed")))
        assertFalse(MapLibreInitializer.isCancellationException(callCanceled = false, error = IOException("timeout")))

        // 1〜3回のオンライン失敗では即座にエラー表示にしない
        repeat(TileHealthState.TILE_FAILURE_THRESHOLD - 1) {
            MapLibreInitializer.recordOnlineTileFailure(503)
            assertFalse(MapLibreInitializer.tileHealth.value.hasTileLoadError)
        }

        // 連続失敗が閾値に達した場合は「通信できない」ではなく一部取得不可メッセージを出す
        MapLibreInitializer.recordOnlineTileFailure(503)
        val degraded = MapLibreInitializer.tileHealth.value
        assertTrue(degraded.hasTileLoadError)
        assertEquals("一部の地図データを取得できません", degraded.lastErrorMessage)
        assertFalse(degraded.lastErrorMessage!!.contains("通信できないため地図を読み込めません"))

        // タイル取得に1回成功すると即座に正常状態に戻る
        MapLibreInitializer.recordTileSuccess()
        assertFalse(MapLibreInitializer.tileHealth.value.hasTileLoadError)
        assertNull(MapLibreInitializer.tileHealth.value.lastErrorMessage)

        // HTTP 429 連続時はレート制限メッセージになる
        repeat(TileHealthState.TILE_FAILURE_THRESHOLD) {
            MapLibreInitializer.recordOnlineTileFailure(429)
        }
        assertTrue(MapLibreInitializer.tileHealth.value.hasTileLoadError)
        assertTrue(MapLibreInitializer.tileHealth.value.lastErrorMessage!!.contains("混雑"))
        MapLibreInitializer.resetTileHealth()
    }

    @Test
    fun `LocationPublishPolicy becomes due at interval without skipping ahead and respects consent and capture`() {
        val start = 1_000_000_000L
        val intervalMs = 15 * 60_000L
        val runnerA = PlayerParticipant(
            id = "r_solo",
            name = "ソロ逃走者",
            role = PlayerRole.RUNNER,
            teamId = "team_a",
            gpsConsentGranted = true,
            lastLocationPublishedAtMillis = null,
        )
        val runnerB = PlayerParticipant(
            id = "r_no_consent",
            name = "同意オフ逃走者",
            role = PlayerRole.RUNNER,
            teamId = "team_b",
            gpsConsentGranted = false,
        )
        val recentPoint = GpsLogPoint(
            gameId = "g_pub",
            playerId = "r_solo",
            playerName = "ソロ逃走者",
            latitude = 35.6812,
            longitude = 139.7671,
            mapX = 0.5f,
            mapY = 0.5f,
            accuracyMeters = 12f,
            speedMps = 1.5f,
            recordedAtMillis = start + intervalMs + 1_000L,
        )
        val baseSession = GameSession(
            id = "g_pub",
            inviteCode = "123456",
            title = "公開テスト",
            areaLabel = "東京都23区内全域",
            status = GameStatus.ACTIVE,
            startTimeMillis = start,
            endTimeMillis = start + 3_600_000L,
            maxPlayers = 4,
            oniCount = 1,
            runnerCount = 2,
            roleAssignmentMode = RoleAssignmentMode.MANUAL,
            rules = GameRuleConfig(locationRule = LocationRuleConfig(publishIntervalMinutes = 15)),
            participants = listOf(
                PlayerParticipant("o1", "鬼", PlayerRole.ONI, teamId = DEFAULT_ONI_TEAM_ID),
                runnerA,
                runnerB,
            ),
            teams = listOf(
                GameTeam(DEFAULT_ONI_TEAM_ID, "g_pub", DEFAULT_ONI_TEAM_NAME, PlayerRole.ONI, listOf("o1")),
                GameTeam("team_a", "g_pub", "逃走者チームA", PlayerRole.RUNNER, listOf("r_solo")),
                GameTeam("team_b", "g_pub", "逃走者チームB", PlayerRole.RUNNER, listOf("r_no_consent")),
            ),
            activeMissions = emptyList(),
            completedMissions = emptyList(),
            availableMissionPool = emptyList(),
            earnedRewards = emptyList(),
            events = emptyList(),
            publishedSnapshots = emptyList(),
            currentUserId = "r_solo",
        )

        // 1) 初回公開予定時刻は start + 15分。超過しても先の時刻へ自動ジャンプしない
        val nextAtDue = computeNextPublishAtMillis(baseSession, "r_solo")
        assertEquals(start + intervalMs, nextAtDue)
        assertTrue(
            evaluatePublishEligibility(
                session = baseSession,
                uid = "r_solo",
                latestPoint = recentPoint,
                isOnline = true,
                simulatedOffline = false,
                nowMillis = start + intervalMs + 3_000L,
            ).shouldPublish
        )

        // 2) 公開完了後は lastLocationPublishedAtMillis + 15分 へカウントダウンが更新される
        val publishedAt = start + intervalMs + 3_000L
        val afterPublish = baseSession.copy(
            participants = baseSession.participants.map {
                if (it.id == "r_solo") it.copy(lastLocationPublishedAtMillis = publishedAt) else it
            },
        )
        assertEquals(publishedAt + intervalMs, computeNextPublishAtMillis(afterPublish, "r_solo"))
        assertFalse(
            evaluatePublishEligibility(
                session = afterPublish,
                uid = "r_solo",
                latestPoint = recentPoint,
                isOnline = true,
                simulatedOffline = false,
                nowMillis = publishedAt + 5_000L,
            ).shouldPublish
        )

        // 3) 同意オフ / 捕獲済み / ゲーム終了 / 鬼 は公開停止
        assertFalse(
            evaluatePublishEligibility(
                session = baseSession,
                uid = "r_no_consent",
                latestPoint = recentPoint,
                isOnline = true,
                simulatedOffline = false,
                nowMillis = publishedAt,
            ).shouldPublish
        )
        assertFalse(
            evaluatePublishEligibility(
                session = baseSession,
                uid = "o1",
                latestPoint = recentPoint,
                isOnline = true,
                simulatedOffline = false,
                nowMillis = publishedAt,
            ).shouldPublish
        )
        val capturedTeamSession = baseSession.copy(
            teams = baseSession.teams.map { if (it.teamId == "team_a") it.copy(isCaptured = true) else it },
        )
        assertFalse(
            evaluatePublishEligibility(
                session = capturedTeamSession,
                uid = "r_solo",
                latestPoint = recentPoint,
                isOnline = true,
                simulatedOffline = false,
                nowMillis = publishedAt,
            ).shouldPublish
        )
        assertFalse(
            evaluatePublishEligibility(
                session = baseSession.copy(status = GameStatus.FINISHED),
                uid = "r_solo",
                latestPoint = recentPoint,
                isOnline = true,
                simulatedOffline = false,
                nowMillis = publishedAt,
            ).shouldPublish
        )
    }

    @Test
    fun `filterVisiblePublishedSnapshotsForOni blocks revoked consent and pre-reconsent snapshots`() {
        val t0 = 1_000_000L
        val snapOld = PublishedLocationSnapshot(
            id = "r1",
            gameId = "g1",
            targetPlayerId = "r1",
            targetPlayerName = "逃走者A",
            latitude = 35.6812,
            longitude = 139.7671,
            mapX = 0.5f,
            mapY = 0.5f,
            nearStationName = "東京駅周辺",
            capturedAtMillis = t0,
            accuracyMeters = 10f,
            teamId = "team_a",
            publishedAtMillis = t0,
        )
        val snapNew = snapOld.copy(publishedAtMillis = t0 + 20_000L, nearStationName = "新宿駅周辺")

        // 同意オフ中は非表示
        val revokedSession = GameSession(
            id = "g1",
            inviteCode = "111111",
            title = "同意テスト",
            areaLabel = "東京都23区内全域",
            startTimeMillis = t0 - 60_000L,
            endTimeMillis = t0 + 3_600_000L,
            maxPlayers = 4,
            oniCount = 1,
            runnerCount = 1,
            roleAssignmentMode = RoleAssignmentMode.MANUAL,
            status = GameStatus.ACTIVE,
            rules = GameRuleConfig(),
            participants = listOf(
                PlayerParticipant("o1", "鬼", PlayerRole.ONI, teamId = DEFAULT_ONI_TEAM_ID),
                PlayerParticipant("r1", "逃走者A", PlayerRole.RUNNER, teamId = "team_a", gpsConsentGranted = false, gpsConsentUpdatedAtMillis = t0 + 5_000L),
            ),
            teams = listOf(GameTeam("team_a", "g1", "チームA", PlayerRole.RUNNER, listOf("r1"))),
            activeMissions = emptyList(),
            completedMissions = emptyList(),
            availableMissionPool = emptyList(),
            earnedRewards = emptyList(),
            events = emptyList(),
            publishedSnapshots = listOf(snapOld),
            currentUserId = "o1",
        )
        assertTrue(filterVisiblePublishedSnapshotsForOni(revokedSession).isEmpty())

        // 再同意直後は、再同意前に公開されたスナップショット(t0 < t0 + 10_000)を鬼に表示しない
        val reconsentedBeforePublish = revokedSession.copy(
            participants = listOf(
                PlayerParticipant("o1", "鬼", PlayerRole.ONI, teamId = DEFAULT_ONI_TEAM_ID),
                PlayerParticipant("r1", "逃走者A", PlayerRole.RUNNER, teamId = "team_a", gpsConsentGranted = true, gpsConsentUpdatedAtMillis = t0 + 10_000L),
            ),
        )
        assertTrue(filterVisiblePublishedSnapshotsForOni(reconsentedBeforePublish).isEmpty())

        // 再同意後に新規公開(t0 + 20_000 >= t0 + 10_000)されると表示される
        val reconsentedAfterPublish = reconsentedBeforePublish.copy(publishedSnapshots = listOf(snapNew))
        assertEquals(1, filterVisiblePublishedSnapshotsForOni(reconsentedAfterPublish).size)
        assertEquals("新宿駅周辺", filterVisiblePublishedSnapshotsForOni(reconsentedAfterPublish).first().nearStationName)
    }

    @Test
    fun `GameDto maps winnerSide and actualEndTimeMillis on ended games`() {
        val now = 1_700_000_000_000L
        val endTs = Timestamp(Date(now - 5_000L))
        val oniMember = com.example.data.firebase.GameMemberDto(
            id = "o1",
            uid = "o1",
            displayName = "鬼",
            role = PlayerRole.ONI.name,
            teamId = DEFAULT_ONI_TEAM_ID,
            isHost = true,
        )
        val runnerCapturedMember = com.example.data.firebase.GameMemberDto(
            id = "r1",
            uid = "r1",
            displayName = "逃走者",
            role = PlayerRole.RUNNER.name,
            teamId = "team_a",
        )
        val dtoCaptured = GameDto(
            id = "g_end",
            joinCode = "654321",
            gameName = "終了テスト",
            status = RemoteGameStatus.CAPTURED.name,
            createdByUid = "o1",
            actualStartedAt = Timestamp(Date(now - 3_600_000L)),
            startAt = Timestamp(Date(now - 3_600_000L)),
            endAt = endTs,
            updatedAt = endTs,
        )
        val capturedSession = dtoCaptured.toDomainSession(
            currentUserUid = "o1",
            members = listOf(oniMember, runnerCapturedMember),
            teams = listOf(
                GameTeamDto(
                    teamId = "team_a",
                    gameId = "g_end",
                    teamName = "チームA",
                    role = PlayerRole.RUNNER.name,
                    memberUids = listOf("r1"),
                    status = "CAPTURED",
                )
            ),
        )
        assertEquals(GameStatus.FINISHED, capturedSession.status)
        assertEquals(WinnerSide.ONI, capturedSession.winnerSide)
        assertEquals(now - 5_000L, capturedSession.actualEndTimeMillis)

        val timeOverSession = dtoCaptured.copy(status = RemoteGameStatus.TIME_OVER.name).toDomainSession(
            currentUserUid = "r1",
            members = listOf(oniMember, runnerCapturedMember),
            teams = listOf(
                GameTeamDto(
                    teamId = "team_a",
                    gameId = "g_end",
                    teamName = "チームA",
                    role = PlayerRole.RUNNER.name,
                    memberUids = listOf("r1"),
                    status = "ACTIVE",
                )
            ),
        )
        assertEquals(WinnerSide.RUNNER, timeOverSession.winnerSide)
        assertEquals("チームA", timeOverSession.winningTeamNames.first())

        val persistedTimeoutSession = dtoCaptured.copy(
            status = RemoteGameStatus.TIME_OVER.name,
            winnerSide = WinnerSide.RUNNER.name,
            winningTeamIds = listOf("team_a", "team_b"),
            winningTeamNames = listOf("逃走者チームA", "逃走者チームB"),
        ).toDomainSession(
            currentUserUid = "r1",
            members = emptyList(),
            teams = emptyList(),
        )
        assertEquals(WinnerSide.RUNNER, persistedTimeoutSession.winnerSide)
        assertEquals("逃走者チームA・逃走者チームBの勝利", persistedTimeoutSession.victoryMessage())

        val legacyEmptyTimeout = dtoCaptured.copy(
            status = RemoteGameStatus.TIME_OVER.name,
        ).toDomainSession(
            currentUserUid = "o1",
            members = emptyList(),
            teams = emptyList(),
        )
        assertEquals(WinnerSide.ABORTED, legacyEmptyTimeout.winnerSide)

        val cancelledSession = dtoCaptured.copy(status = RemoteGameStatus.CANCELLED.name).toDomainSession(
            currentUserUid = "o1",
            members = emptyList(),
            teams = emptyList(),
        )
        assertEquals(GameStatus.ABORTED, cancelledSession.status)
        assertEquals(WinnerSide.ABORTED, cancelledSession.winnerSide)
    }

    @Test
    fun `StatusDebounceEvaluator suppresses acquiring and brief weak signal flicker`() {
        var fakeElapsed = 1_000L
        val evaluator = StatusDebounceEvaluator { fakeElapsed }

        val acquiring = GpsStatus(hasLocationPermission = true, isDeviceLocationEnabled = true, isTrackingActive = true, signalState = GpsSignalState.ACQUIRING)
        assertEquals(UiGpsDisplayState.NormalActive, evaluator.evaluateGps(acquiring, true))
        fakeElapsed += 20_000L
        assertEquals(UiGpsDisplayState.NormalActive, evaluator.evaluateGps(acquiring, true))

        val weak = GpsStatus(hasLocationPermission = true, isDeviceLocationEnabled = true, isTrackingActive = true, signalState = GpsSignalState.WEAK_SIGNAL, lastAccuracyMeters = 85f)
        // 15秒未満の一時的な弱信号では切り替えない
        assertEquals(UiGpsDisplayState.NormalActive, evaluator.evaluateGps(weak, true))
        fakeElapsed += 14_000L
        assertEquals(UiGpsDisplayState.NormalActive, evaluator.evaluateGps(weak, true))
        // 15秒以上継続した場合のみ注意表示に切り替える
        fakeElapsed += 2_000L
        val unstable = evaluator.evaluateGps(weak, true)
        assertTrue(unstable is UiGpsDisplayState.Unstable)

        // 正常復帰するとタイマーはリセットされる
        val active = GpsStatus(hasLocationPermission = true, isDeviceLocationEnabled = true, isTrackingActive = true, signalState = GpsSignalState.ACTIVE, lastAccuracyMeters = 10f)
        assertEquals(UiGpsDisplayState.NormalActive, evaluator.evaluateGps(active, true))
        fakeElapsed += 1_000L
        assertEquals(UiGpsDisplayState.NormalActive, evaluator.evaluateGps(weak, true))
    }

    @Test
    fun `evaluatePublishEligibility permits retained older fix as delayed fallback and refreshes immediately on recovery`() {
        val startMillis = 1_700_000_000_000L
        val intervalMin = 15
        val firstDueNow = startMillis + 15 * 60_000L + 5_000L
        // 地下進入前に取得した8分前のゲーム中最終位置を保持している場合
        val retainedSubwayFix = GpsLogPoint(
            id = 1L,
            gameId = "g1",
            playerId = "r1",
            playerName = "Runner1",
            role = PlayerRole.RUNNER,
            latitude = 35.6812,
            longitude = 139.7671,
            mapX = 0.5f,
            mapY = 0.5f,
            accuracyMeters = 12f,
            speedMps = 0f,
            recordedAtMillis = firstDueNow - 8 * 60_000L,
            isSynced = true,
            syncStatus = GpsSyncStatus.SYNCED,
        )
        val runner = PlayerParticipant(
            id = "r1",
            name = "Runner1",
            role = PlayerRole.RUNNER,
            teamId = "team_a",
            gpsConsentGranted = true,
        )
        val session = GameSession(
            id = "g1",
            inviteCode = "123456",
            title = "SubwayTest",
            areaLabel = "東京都区部（JR・メトロ全域）",
            status = GameStatus.ACTIVE,
            startTimeMillis = startMillis,
            endTimeMillis = startMillis + 3_600_000L,
            actualStartTimeMillis = startMillis,
            maxPlayers = 4,
            oniCount = 1,
            runnerCount = 1,
            roleAssignmentMode = RoleAssignmentMode.MANUAL,
            currentUserId = "r1",
            rules = GameRuleConfig(
                locationRule = LocationRuleConfig(publishIntervalMinutes = intervalMin),
            ),
            teams = listOf(
                GameTeam(
                    teamId = "team_a",
                    gameId = "g1",
                    teamName = "逃走者チームA",
                    role = PlayerRole.RUNNER,
                    memberIds = listOf("r1"),
                    isCaptured = false,
                )
            ),
            participants = listOf(runner),
            activeMissions = emptyList(),
            completedMissions = emptyList(),
            availableMissionPool = emptyList(),
            earnedRewards = emptyList(),
            events = emptyList(),
            publishedSnapshots = emptyList(),
        )

        val fallbackRes = evaluatePublishEligibility(
            session = session,
            uid = "r1",
            latestPoint = retainedSubwayFix,
            isOnline = true,
            simulatedOffline = false,
            nowMillis = firstDueNow,
        )
        assertTrue(fallbackRes.shouldPublish)
        assertTrue(fallbackRes.isDelayedFallback)
        assertFalse(fallbackRes.isEarlyFreshRefresh)

        // 直前に遅延フォールバックを公開した直後、地上に出て新しい測位を取得した場合は次回15分を待たずに即更新する
        val recoveryNow = firstDueNow + 45_000L
        val freshSurfaceFix = retainedSubwayFix.copy(
            id = 2L,
            latitude = 35.6895,
            recordedAtMillis = recoveryNow - 2_000L,
        )
        val previousFallbackSnapshot = PublishedLocationSnapshot(
            id = "r1",
            gameId = "g1",
            targetPlayerId = "r1",
            targetPlayerName = "Runner1",
            teamId = "team_a",
            teamName = "逃走者チームA",
            latitude = retainedSubwayFix.latitude,
            longitude = retainedSubwayFix.longitude,
            mapX = 0.5f,
            mapY = 0.5f,
            accuracyMeters = 12f,
            capturedAtMillis = retainedSubwayFix.recordedAtMillis,
            publishedAtMillis = firstDueNow,
            nearStationName = "東京駅周辺",
            isDelayedFallback = true,
        )
        val earlyRefreshRes = evaluatePublishEligibility(
            session = session.copy(
                participants = listOf(runner.copy(lastLocationPublishedAtMillis = firstDueNow)),
                publishedSnapshots = listOf(previousFallbackSnapshot),
            ),
            uid = "r1",
            latestPoint = freshSurfaceFix,
            isOnline = true,
            simulatedOffline = false,
            nowMillis = recoveryNow,
        )
        assertTrue(earlyRefreshRes.shouldPublish)
        assertFalse(earlyRefreshRes.isDelayedFallback)
        assertTrue(earlyRefreshRes.isEarlyFreshRefresh)

        // 取得時刻基準で古いスナップショットは公開直後でも古い情報として検知する
        assertTrue(
            isPublishedSnapshotStale(
                publishedAtMillis = firstDueNow,
                capturedAtMillis = firstDueNow - 20 * 60_000L,
                isDelayedFallback = false,
                publishIntervalMinutes = 15,
                nowMillis = firstDueNow + 10_000L,
            )
        )
    }

    @Test
    fun `victoryMessage returns exact formatted labels and pending capture keeps team active`() {
        val baseTeamA = GameTeam(
            teamId = "team_a",
            gameId = "g_win",
            teamName = "逃走者チームA",
            role = PlayerRole.RUNNER,
            memberIds = listOf("r1"),
            isCaptured = false,
            captureRequestStatus = CaptureRequestStatus.PENDING,
        )
        val baseTeamB = GameTeam(
            teamId = "team_b",
            gameId = "g_win",
            teamName = "逃走者チームB",
            role = PlayerRole.RUNNER,
            memberIds = listOf("r2"),
            isCaptured = false,
        )
        val sessionBothActive = GameSession(
            id = "g_win",
            inviteCode = "999999",
            title = "勝敗表記テスト",
            areaLabel = "東京都区部（JR・メトロ全域）",
            status = GameStatus.FINISHED,
            startTimeMillis = 1_000L,
            endTimeMillis = 2_000L,
            maxPlayers = 4,
            oniCount = 1,
            runnerCount = 2,
            roleAssignmentMode = RoleAssignmentMode.MANUAL,
            rules = GameRuleConfig(),
            currentUserId = "r1",
            winnerSide = WinnerSide.RUNNER,
            teams = listOf(baseTeamA, baseTeamB),
            participants = listOf(
                PlayerParticipant("o1", "鬼1", PlayerRole.ONI, DEFAULT_ONI_TEAM_ID),
                PlayerParticipant("r1", "逃1", PlayerRole.RUNNER, "team_a"),
                PlayerParticipant("r2", "逃2", PlayerRole.RUNNER, "team_b"),
            ),
            activeMissions = emptyList(),
            completedMissions = emptyList(),
            availableMissionPool = emptyList(),
            earnedRewards = emptyList(),
            events = emptyList(),
            publishedSnapshots = emptyList(),
        )
        // PENDING状態でもチームは未確保（生存）扱いになり、チーム名の「チーム」重複を出さない
        assertEquals(2, sessionBothActive.activeRunnerTeams.size)
        assertEquals("逃走者チームA", sessionBothActive.pendingCaptureRequestForCurrentUserTeam?.teamName)
        assertEquals("逃走者チームA・逃走者チームBの勝利", sessionBothActive.victoryMessage())

        val customNamedTeams = sessionBothActive.copy(
            teams = listOf(
                baseTeamA.copy(teamName = "紅"),
                baseTeamB.copy(teamName = "白"),
            ),
        )
        assertEquals("紅チーム・白チームの勝利", customNamedTeams.victoryMessage())

        val preHydratedSummary = sessionBothActive.copy(
            teams = emptyList(),
            winningTeamIds = listOf("team_a", "team_b"),
            winningTeamNames = listOf("逃走者チームA", "逃走者チームB"),
        )
        assertEquals("逃走者チームA・逃走者チームBの勝利", preHydratedSummary.victoryMessage())

        val singleSurvivor = sessionBothActive.copy(
            teams = listOf(baseTeamA.copy(isCaptured = true), baseTeamB),
        )
        assertEquals("逃走者チームBの勝利", singleSurvivor.victoryMessage())

        val oniWin = sessionBothActive.copy(
            winnerSide = WinnerSide.ONI,
            teams = listOf(
                baseTeamA.copy(isCaptured = true),
                baseTeamB.copy(isCaptured = true),
            ),
        )
        assertEquals("鬼の勝利", oniWin.victoryMessage())

        val draw = sessionBothActive.copy(winnerSide = WinnerSide.ABORTED)
        assertEquals("引き分け", draw.victoryMessage())

        // REJECTED状態でも未確保（生存）扱いになり、他の生存チームとともに勝者へ含まれる
        val rejectedAndPendingSurvivors = sessionBothActive.copy(
            teams = listOf(
                baseTeamA.copy(
                    captureRequestStatus = CaptureRequestStatus.REJECTED,
                    captureRejectedByPlayerId = "r1",
                    captureRejectedByPlayerName = "逃1",
                    captureRejectedAtMillis = 1_500L,
                ),
                baseTeamB.copy(captureRequestStatus = CaptureRequestStatus.PENDING),
            ),
        )
        assertEquals(2, rejectedAndPendingSurvivors.activeRunnerTeams.size)
        assertTrue(rejectedAndPendingSurvivors.teams.first().isCaptureRequestRejected)
        assertEquals(null, rejectedAndPendingSurvivors.pendingCaptureRequestForCurrentUserTeam)
        assertEquals("逃走者チームA・逃走者チームBの勝利", rejectedAndPendingSurvivors.victoryMessage())
    }

    @Test
    fun `GameTeamDto maps REJECTED captureRequestStatus and rejection metadata accurately`() {
        val rejectedAt = com.google.firebase.Timestamp(java.util.Date(1_700_000_500_000L))
        val requestedAt = com.google.firebase.Timestamp(java.util.Date(1_700_000_400_000L))
        val dto = GameTeamDto(
            id = "team_solo",
            teamId = "team_solo",
            gameId = "g_stage4",
            teamName = "ソロ逃走",
            role = PlayerRole.RUNNER.name,
            memberUids = listOf("u_solo"),
            status = "ACTIVE",
            captureRequestStatus = "REJECTED",
            captureRequestedByUid = "u_oni",
            captureRequestedByName = "鬼A",
            captureRequestedAt = requestedAt,
            captureRejectedByUid = "u_solo",
            captureRejectedByName = "ソロ太郎",
            captureRejectedAt = rejectedAt,
        )

        val domain = dto.toDomainTeam()
        assertFalse(domain.isCaptured)
        assertEquals(CaptureRequestStatus.REJECTED, domain.captureRequestStatus)
        assertTrue(domain.isCaptureRequestRejected)
        assertFalse(domain.hasPendingCaptureRequest)
        assertEquals("u_solo", domain.captureRejectedByPlayerId)
        assertEquals("ソロ太郎", domain.captureRejectedByPlayerName)
        assertEquals(1_700_000_500_000L, domain.captureRejectedAtMillis)
    }

    @Test
    fun `stage5 DTOs round-trip mission templates, team missions, rewards, and oni reveal timestamps`() {
        val customTemplate = MissionItem(
            id = "m_custom_abc123",
            title = "浅草雷門チェック",
            description = "雷門前で合流して報告せよ",
            type = MissionType.CUSTOM_CONDITION,
            targetStationName = "浅草",
            targetMapX = 0.88f,
            targetMapY = 0.22f,
            rewardType = RewardType.REVEAL_ONI_LOCATION_ONCE,
            isCustom = true,
        )
        val templateMap = customTemplate.toFirestoreTemplateMap()
        assertEquals("m_custom_abc123", templateMap["templateId"])
        assertEquals(MissionType.CUSTOM_CONDITION.name, templateMap["type"])
        assertEquals(RewardType.REVEAL_ONI_LOCATION_ONCE.name, templateMap["rewardType"])
        assertEquals(true, templateMap["isCustom"])

        val restoredTemplate = MissionTemplateDto(
            templateId = templateMap["templateId"] as String,
            title = templateMap["title"] as String,
            description = templateMap["description"] as String,
            type = templateMap["type"] as String,
            targetStationName = templateMap["targetStationName"] as String,
            targetMapX = templateMap["targetMapX"] as Double,
            targetMapY = templateMap["targetMapY"] as Double,
            rewardType = templateMap["rewardType"] as String,
            isCustom = templateMap["isCustom"] as Boolean,
        ).toDomainTemplate()
        assertEquals(customTemplate.id, restoredTemplate.id)
        assertEquals(MissionType.CUSTOM_CONDITION, restoredTemplate.type)
        assertEquals(RewardType.REVEAL_ONI_LOCATION_ONCE, restoredTemplate.rewardType)
        assertTrue(restoredTemplate.isCustom)

        val now = 1_750_000_000_000L
        val teamMissionDto = TeamMissionDto(
            id = "tm_team_a_0",
            missionDocId = "tm_team_a_0",
            templateId = "m_custom_abc123",
            teamId = "team_a",
            teamName = "逃走者チームA",
            title = "浅草雷門チェック",
            description = "雷門前で合流して報告せよ",
            type = MissionType.CUSTOM_CONDITION.name,
            targetStationName = "浅草",
            targetMapX = 0.88,
            targetMapY = 0.22,
            issuedAt = Timestamp(Date(now - 60_000L)),
            deadlineAt = Timestamp(Date(now + 2_640_000L)),
            status = "COMPLETED",
            rewardType = RewardType.REVEAL_ONI_LOCATION_ONCE.name,
            isCustom = true,
            completedByUid = "u_solo",
            completedByName = "ソロ太郎",
            completedAt = Timestamp(Date(now)),
            rewardId = "rew_tm_team_a_0",
        )
        val domainMission = teamMissionDto.toDomainMission()
        assertTrue(domainMission.isCompleted)
        assertEquals("team_a", domainMission.teamId)
        assertEquals("ソロ太郎", domainMission.completedByPlayerName)
        assertEquals("rew_tm_team_a_0", domainMission.rewardId)

        val rewardDto = TeamRewardDto(
            id = "rew_tm_team_a_0",
            rewardId = "rew_tm_team_a_0",
            teamId = "team_a",
            teamName = "逃走者チームA",
            sourceMissionDocId = "tm_team_a_0",
            sourceMissionTitle = "浅草雷門チェック",
            type = RewardType.REVEAL_ONI_LOCATION_ONCE.name,
            title = RewardType.REVEAL_ONI_LOCATION_ONCE.titleJa,
            description = RewardType.REVEAL_ONI_LOCATION_ONCE.descriptionJa,
            maxUses = 1,
            remainingUses = 0,
            status = RewardStatus.ACTIVE_EFFECT.name,
            grantedAt = Timestamp(Date(now)),
            effectUntil = Timestamp(Date(now + 180_000L)),
            effectConsumed = false,
            lastUsedByUid = "u_solo",
            lastUsedByName = "ソロ太郎",
            lastUsedAt = Timestamp(Date(now + 1_000L)),
        )
        val domainReward = rewardDto.toDomainReward()
        assertEquals(RewardStatus.ACTIVE_EFFECT, domainReward.effectiveStatus(now + 10_000L))
        assertEquals(RewardStatus.EXHAUSTED, domainReward.effectiveStatus(now + 185_000L))
        assertTrue(domainReward.isEffectCurrentlyActive(now + 60_000L))
        assertFalse(domainReward.isEffectCurrentlyActive(now + 200_000L))
    }

    @Test
    fun `stage5 GameSession isolates team missions, team rewards, and active effects across teams`() {
        val now = 1_750_000_000_000L
        val teamA = GameTeam("team_a", "g5", "ソロチームA", PlayerRole.RUNNER, listOf("r1"), issuedMissionCount = 2, oniRevealedUntilMillis = now + 180_000L)
        val teamB = GameTeam("team_b", "g5", "チームB", PlayerRole.RUNNER, listOf("r2", "r3"), issuedMissionCount = 1)
        val mA = MissionItem("tm_team_a_0", "ミッションA", "説明A", MissionType.STATION_ARRIVAL, "秋葉原", teamId = "team_a", teamName = "ソロチームA", status = MissionStatus.ACTIVE)
        val mB = MissionItem("tm_team_b_0", "ミッションB", "説明B", MissionType.AREA_VISIT, "新宿", teamId = "team_b", teamName = "チームB", status = MissionStatus.COMPLETED, completedByPlayerId = "r2", completedByPlayerName = "逃2", completedAtMillis = now - 5_000L)

        val rGraceA = RewardItem(
            id = "rew_a",
            type = RewardType.GRACE_PERIOD_15M,
            remainingUses = 0,
            maxUses = 1,
            grantedAtMillis = now - 30_000L,
            sourceMissionTitle = "ミッションA",
            teamId = "team_a",
            teamName = "ソロチームA",
            status = RewardStatus.ACTIVE_EFFECT,
            effectUntilMillis = now + 15 * 60_000L,
        )
        val rLiftB = RewardItem(
            id = "rew_b",
            type = RewardType.LIFT_TRANSIT_LIMIT_ONCE,
            remainingUses = 0,
            maxUses = 1,
            grantedAtMillis = now - 20_000L,
            sourceMissionTitle = "ミッションB",
            teamId = "team_b",
            teamName = "チームB",
            status = RewardStatus.EXHAUSTED,
            effectConsumed = true,
        )

        val session = GameSession(
            id = "g5",
            inviteCode = "555555",
            title = "第5段階チーム分離テスト",
            areaLabel = "都内",
            startTimeMillis = now - 60_000L,
            endTimeMillis = now + 3_600_000L,
            maxPlayers = 4,
            oniCount = 1,
            runnerCount = 3,
            roleAssignmentMode = RoleAssignmentMode.MANUAL,
            status = GameStatus.ACTIVE,
            rules = GameRuleConfig(),
            participants = listOf(
                PlayerParticipant("o1", "鬼", PlayerRole.ONI, DEFAULT_ONI_TEAM_ID),
                PlayerParticipant("r1", "ソロ逃1", PlayerRole.RUNNER, "team_a"),
                PlayerParticipant("r2", "逃2", PlayerRole.RUNNER, "team_b"),
                PlayerParticipant("r3", "逃3", PlayerRole.RUNNER, "team_b"),
            ),
            teams = listOf(
                GameTeam(DEFAULT_ONI_TEAM_ID, "g5", DEFAULT_ONI_TEAM_NAME, PlayerRole.ONI, listOf("o1")),
                teamA,
                teamB,
            ),
            activeMissions = listOf(mA),
            completedMissions = listOf(mB),
            availableMissionPool = TokyoTransitCatalog.defaultMissionPool(),
            earnedRewards = listOf(rGraceA, rLiftB),
            events = emptyList(),
            publishedSnapshots = emptyList(),
            currentUserId = "r1",
        )

        assertEquals(listOf(mA), session.activeMissionsForCurrentUserTeam)
        assertTrue(session.completedMissionsForCurrentUserTeam.isEmpty())
        assertEquals(listOf(rGraceA), session.rewardsForCurrentUserTeam)

        assertTrue(session.isGracePeriodActiveForTeam("team_a", now + 10_000L))
        assertFalse(session.isGracePeriodActiveForTeam("team_b", now + 10_000L))
        assertFalse(session.isGracePeriodActiveForTeam("team_a", now + 16 * 60_000L))

        assertTrue((session.effectiveOniRevealedUntilMillis("team_a") ?: 0L) > now)
        assertNull(session.effectiveOniRevealedUntilMillis("team_b"))

        assertFalse(session.hasUsedTransitLimitOverrideForTeam("team_a"))
        assertTrue(session.hasUsedTransitLimitOverrideForTeam("team_b"))
    }

    @Test
    fun `stage5 LocationPublishPolicy applies SKIP_NEXT_LOCATION_PUBLISH and DELAY_NEXT_PUBLISH_10M per team`() {
        val start = 1_750_000_000_000L
        val intervalMs = 15 * 60_000L
        val firstDue = start + intervalMs + 2_000L

        val skipRewardTeamA = RewardItem(
            id = "rew_skip_a",
            type = RewardType.SKIP_NEXT_LOCATION_PUBLISH,
            remainingUses = 0,
            maxUses = 1,
            grantedAtMillis = start + 60_000L,
            sourceMissionTitle = "秋葉原",
            teamId = "team_a",
            teamName = "チームA",
            status = RewardStatus.ACTIVE_EFFECT,
            effectUntilMillis = start + 2 * intervalMs,
        )
        val delayRewardTeamB = RewardItem(
            id = "rew_delay_b",
            type = RewardType.DELAY_NEXT_PUBLISH_10M,
            remainingUses = 0,
            maxUses = 1,
            grantedAtMillis = start + 60_000L,
            sourceMissionTitle = "新宿",
            teamId = "team_b",
            teamName = "チームB",
            status = RewardStatus.ACTIVE_EFFECT,
            effectUntilMillis = start + intervalMs + 10 * 60_000L,
        )

        val session = GameSession(
            id = "g5_pub",
            inviteCode = "654321",
            title = "公開制御テスト",
            areaLabel = "都内",
            status = GameStatus.ACTIVE,
            startTimeMillis = start,
            endTimeMillis = start + 4 * intervalMs,
            actualStartTimeMillis = start,
            maxPlayers = 3,
            oniCount = 1,
            runnerCount = 2,
            roleAssignmentMode = RoleAssignmentMode.MANUAL,
            rules = GameRuleConfig(locationRule = LocationRuleConfig(publishIntervalMinutes = 15)),
            teams = listOf(
                GameTeam(DEFAULT_ONI_TEAM_ID, "g5_pub", DEFAULT_ONI_TEAM_NAME, PlayerRole.ONI, listOf("o1")),
                GameTeam("team_a", "g5_pub", "チームA", PlayerRole.RUNNER, listOf("rA")),
                GameTeam("team_b", "g5_pub", "チームB", PlayerRole.RUNNER, listOf("rB")),
            ),
            participants = listOf(
                PlayerParticipant("o1", "鬼", PlayerRole.ONI, DEFAULT_ONI_TEAM_ID),
                PlayerParticipant("rA", "逃A", PlayerRole.RUNNER, "team_a", gpsConsentGranted = true),
                PlayerParticipant("rB", "逃B", PlayerRole.RUNNER, "team_b", gpsConsentGranted = true),
            ),
            activeMissions = emptyList(),
            completedMissions = emptyList(),
            availableMissionPool = emptyList(),
            earnedRewards = listOf(skipRewardTeamA, delayRewardTeamB),
            events = emptyList(),
            publishedSnapshots = emptyList(),
            currentUserId = "rA",
        )

        val pointA = GpsLogPoint(
            gameId = "g5_pub",
            playerId = "rA",
            playerName = "逃A",
            latitude = 35.6812,
            longitude = 139.7671,
            mapX = 0.7f,
            mapY = 0.5f,
            accuracyMeters = 10f,
            speedMps = 1f,
            recordedAtMillis = firstDue - 1_000L,
        )
        val pointB = pointA.copy(playerId = "rB", playerName = "逃B")

        // Team A: 1回目公開時刻(start + 15m)はSKIP報酬により免除され、次の公開は start + 30m
        assertEquals(start + 2 * intervalMs, computeNextPublishAtMillis(session, "rA"))
        val eligibilitySkipA = evaluatePublishEligibility(session, "rA", pointA, isOnline = true, simulatedOffline = false, nowMillis = firstDue)
        assertFalse(eligibilitySkipA.shouldPublish)

        // Team B: 10分延期報酬により start + 15m ではまだ公開されず、start + 25m 経過後に公開可能になる
        assertEquals(start + intervalMs + 10 * 60_000L, computeNextPublishAtMillis(session, "rB"))
        assertFalse(evaluatePublishEligibility(session, "rB", pointB, isOnline = true, simulatedOffline = false, nowMillis = firstDue).shouldPublish)
        val pointBAfterDelay = pointB.copy(recordedAtMillis = start + intervalMs + 10 * 60_000L + 1_000L)
        assertTrue(
            evaluatePublishEligibility(
                session = session,
                uid = "rB",
                latestPoint = pointBAfterDelay,
                isOnline = true,
                simulatedOffline = false,
                nowMillis = start + intervalMs + 10 * 60_000L + 2_000L,
            ).shouldPublish
        )
    }

    @Test
    fun `stage5 buildTacticalMapOverlay renders ONI radar only while reveal active`() {
        val oni = PlayerParticipant("o1", "鬼", PlayerRole.ONI, DEFAULT_ONI_TEAM_ID, latitude = 35.6812, longitude = 139.7671)
        val runner = PlayerParticipant("r1", "逃1", PlayerRole.RUNNER, "team_a", latitude = 35.6896, longitude = 139.7006)
        val missionA = MissionItem("tm_team_a_0", "秋葉原突破", "説明", MissionType.STATION_ARRIVAL, "秋葉原", teamId = "team_a")

        val revealedOverlay = buildTacticalMapOverlay(
            viewerRole = PlayerRole.RUNNER,
            selfPlayer = runner,
            oniPlayers = listOf(oni),
            showOniLocations = true,
            activeMissions = listOf(missionA),
        )
        assertTrue(revealedOverlay.markers.any { it.category == MapMarkerCategory.ONI })
        assertTrue(revealedOverlay.markers.any { it.category == MapMarkerCategory.MISSION })

        val hiddenOverlay = buildTacticalMapOverlay(
            viewerRole = PlayerRole.RUNNER,
            selfPlayer = runner,
            oniPlayers = listOf(oni),
            showOniLocations = false,
            activeMissions = listOf(missionA),
        )
        assertTrue(hiddenOverlay.markers.none { it.category == MapMarkerCategory.ONI })
        assertTrue(hiddenOverlay.markers.any { it.category == MapMarkerCategory.MISSION })
    }
}
