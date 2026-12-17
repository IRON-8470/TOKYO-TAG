package com.example.data.firebase

import androidx.annotation.Keep
import com.example.domain.model.CaptureRequestStatus
import com.example.domain.model.CaptureRuleConfig
import com.example.domain.model.GameRuleConfig
import com.example.domain.model.GameSession
import com.example.domain.model.GameStatus
import com.example.domain.model.GameTeam
import com.example.domain.model.GpsLogPoint
import com.example.domain.model.GpsSyncStatus
import com.example.domain.model.LocationPublishMethod
import com.example.domain.model.LocationRuleConfig
import com.example.domain.model.MAX_TEAM_COUNT
import com.example.domain.model.MIN_TEAM_COUNT
import com.example.domain.model.MissionItem
import com.example.domain.model.MissionRuleConfig
import com.example.domain.model.MissionSelectionMethod
import com.example.domain.model.MissionStatus
import com.example.domain.model.MissionType
import com.example.domain.model.PlayerParticipant
import com.example.domain.model.PlayerRole
import com.example.domain.model.PublishedLocationSnapshot
import com.example.domain.model.RemoteGameStatus
import com.example.domain.model.RewardDrawMode
import com.example.domain.model.RewardItem
import com.example.domain.model.RewardStatus
import com.example.domain.model.RewardType
import com.example.domain.model.RoleAssignmentMode
import com.example.domain.model.TeamFormationMode
import com.example.domain.model.TransitRuleConfig
import com.example.domain.model.WinnerSide
import com.example.domain.model.computeNextPublishAtMillis
import com.example.domain.model.reconcileTeamsPreservingAssignments
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.PropertyName
import com.google.firebase.firestore.ServerTimestamp
import java.util.Date
import kotlin.math.abs

@Keep
@IgnoreExtraProperties
data class UserProfileDto(
    @DocumentId val id: String = "",
    val uid: String = "",
    val displayName: String = "",
    val profileImage: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun toCreateMap(): Map<String, Any> = buildMap {
        put("uid", uid)
        put("displayName", displayName)
        profileImage?.let { put("profileImage", it) }
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }
}

@Keep
@IgnoreExtraProperties
data class JoinCodeDto(
    @DocumentId val joinCode: String = "",
    val gameId: String = "",
    val hostUid: String = "",
    val status: String = RemoteGameStatus.LOBBY.name,
    val maxPlayers: Int = 4,
    val memberCount: Int = 1,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class GameMemberDto(
    @DocumentId val id: String = "",
    val uid: String = "",
    val displayName: String = "",
    val profileImage: String? = null,
    val role: String = PlayerRole.RUNNER.name,
    val teamId: String? = null,
    @get:PropertyName("isReady")
    @PropertyName("isReady")
    val isReady: Boolean = false,
    @get:PropertyName("isHost")
    @PropertyName("isHost")
    val isHost: Boolean = false,
    val gpsConsentGranted: Boolean = true,
    val currentStationName: String = "東京",
    val mapX: Double = 0.72,
    val mapY: Double = 0.52,
    val latitude: Double = 35.6812,
    val longitude: Double = 139.7671,
    val routeColorHex: Long = 0xFF00BFA5,
    @ServerTimestamp val gpsConsentUpdatedAt: Timestamp? = null,
    @ServerTimestamp val lastLocationPublishedAt: Timestamp? = null,
    @ServerTimestamp val joinedAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun toCreateMap(): Map<String, Any> = buildMap {
        put("uid", uid)
        put("displayName", displayName)
        profileImage?.let { put("profileImage", it) }
        put("role", role)
        teamId?.let { put("teamId", it) }
        put("isReady", isReady)
        put("isHost", isHost)
        put("gpsConsentGranted", gpsConsentGranted)
        put("currentStationName", currentStationName)
        put("mapX", mapX)
        put("mapY", mapY)
        put("latitude", latitude)
        put("longitude", longitude)
        put("routeColorHex", routeColorHex)
        put("gpsConsentUpdatedAt", FieldValue.serverTimestamp())
        put("joinedAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }

    fun toDomainParticipant(): PlayerParticipant {
        val parsedRole = parseRoleRaw(role)
        return PlayerParticipant(
            id = uid.ifBlank { id },
            name = displayName.ifBlank { "プレイヤー" },
            role = parsedRole,
            teamId = teamId,
            isReady = isReady,
            isHost = isHost,
            isCaptured = false,
            gpsConsentGranted = gpsConsentGranted,
            gpsConsentUpdatedAtMillis = gpsConsentUpdatedAt?.toDate()?.time,
            lastLocationPublishedAtMillis = lastLocationPublishedAt?.toDate()?.time,
            currentStationName = currentStationName.ifBlank { "東京" },
            mapX = mapX.toFloat().coerceIn(0f, 1f),
            mapY = mapY.toFloat().coerceIn(0f, 1f),
            latitude = latitude,
            longitude = longitude,
            routeColorHex = routeColorHex,
        )
    }
}

@Keep
@IgnoreExtraProperties
data class GameTeamDto(
    @DocumentId val id: String = "",
    val teamId: String = "",
    val gameId: String = "",
    val teamName: String = "",
    val role: String = PlayerRole.RUNNER.name,
    val memberUids: List<String> = emptyList(),
    val status: String = "ACTIVE",
    val captureRequestStatus: String = CaptureRequestStatus.NONE.name,
    val captureRequestedByUid: String? = null,
    val captureRequestedByName: String? = null,
    val captureRequestedAt: Timestamp? = null,
    val capturedConfirmedByUid: String? = null,
    val capturedAt: Timestamp? = null,
    val captureRejectedByUid: String? = null,
    val captureRejectedByName: String? = null,
    val captureRejectedAt: Timestamp? = null,
    val issuedMissionCount: Int = 0,
    val oniRevealUntil: Timestamp? = null,
    val lastEffectRewardId: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "teamId" to teamId,
        "gameId" to gameId,
        "teamName" to teamName,
        "role" to role,
        "memberUids" to memberUids,
        "status" to status,
        "captureRequestStatus" to captureRequestStatus,
        "issuedMissionCount" to issuedMissionCount,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp(),
    )

    fun toDomainTeam(fallbackGameId: String = ""): GameTeam {
        val parsedRole = parseRoleRaw(role)
        val fallbackName = if (parsedRole == PlayerRole.ONI) "鬼チーム" else "逃走者チーム"
        val isCaptured = status == "CAPTURED"
        val parsedReqStatus = CaptureRequestStatus.fromRaw(captureRequestStatus)
        return GameTeam(
            teamId = teamId.ifBlank { id },
            gameId = gameId.ifBlank { fallbackGameId },
            teamName = teamName.ifBlank { fallbackName },
            role = parsedRole,
            memberIds = memberUids,
            isCaptured = isCaptured,
            capturedAtMillis = capturedAt?.toDate()?.time ?: if (isCaptured) updatedAt?.toDate()?.time else null,
            capturedByPlayerId = captureRequestedByUid,
            captureRequestStatus = if (isCaptured) CaptureRequestStatus.CONFIRMED else parsedReqStatus,
            captureRequestedByPlayerId = captureRequestedByUid,
            captureRequestedByPlayerName = captureRequestedByName,
            captureRequestedAtMillis = captureRequestedAt?.toDate()?.time,
            captureConfirmedByPlayerId = capturedConfirmedByUid,
            captureRejectedByPlayerId = captureRejectedByUid,
            captureRejectedByPlayerName = captureRejectedByName,
            captureRejectedAtMillis = captureRejectedAt?.toDate()?.time,
            issuedMissionCount = issuedMissionCount.coerceAtLeast(0),
            oniRevealedUntilMillis = oniRevealUntil?.toDate()?.time,
        )
    }
}

@Keep
@IgnoreExtraProperties
data class MissionTemplateDto(
    val templateId: String = "",
    val title: String = "",
    val description: String = "",
    val type: String = MissionType.STATION_ARRIVAL.name,
    val targetStationName: String = "東京",
    val targetMapX: Double = 0.72,
    val targetMapY: Double = 0.52,
    val rewardType: String = RewardType.SKIP_NEXT_LOCATION_PUBLISH.name,
    val customRewardLabel: String? = null,
    @get:PropertyName("isCustom")
    @PropertyName("isCustom")
    val isCustom: Boolean = false,
) {
    fun toDomainTemplate(index: Int = 0): MissionItem {
        val safeId = templateId.ifBlank { "tpl_$index" }
        return MissionItem(
            id = safeId,
            templateId = safeId,
            title = title.ifBlank { "ミッション" },
            description = description,
            type = parseMissionTypeRaw(type),
            targetStationName = targetStationName.ifBlank { "東京" },
            targetMapX = targetMapX.toFloat().coerceIn(0f, 1f),
            targetMapY = targetMapY.toFloat().coerceIn(0f, 1f),
            rewardType = parseRewardTypeRaw(rewardType),
            customRewardLabel = customRewardLabel,
            status = MissionStatus.ACTIVE,
            isCustom = isCustom,
        )
    }
}

@Keep
@IgnoreExtraProperties
data class TeamMissionDto(
    @DocumentId val id: String = "",
    val missionDocId: String = "",
    val templateId: String = "",
    val gameId: String = "",
    val teamId: String = "",
    val teamName: String = "",
    val title: String = "",
    val description: String = "",
    val type: String = MissionType.STATION_ARRIVAL.name,
    val targetStationName: String = "東京",
    val targetMapX: Double = 0.72,
    val targetMapY: Double = 0.52,
    val rewardType: String = RewardType.SKIP_NEXT_LOCATION_PUBLISH.name,
    val customRewardLabel: String? = null,
    @get:PropertyName("isCustom")
    @PropertyName("isCustom")
    val isCustom: Boolean = false,
    val status: String = MissionStatus.ACTIVE.name,
    val issuedAt: Timestamp? = null,
    val deadlineAt: Timestamp? = null,
    val completedByUid: String? = null,
    val completedByName: String? = null,
    val completedAt: Timestamp? = null,
    val proofPhotoUri: String? = null,
    val rewardId: String? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun toDomainMission(): MissionItem {
        val docId = missionDocId.ifBlank { id }
        val resolvedTemplateId = templateId.ifBlank { docId }
        val issuedMs = issuedAt?.toDate()?.time ?: System.currentTimeMillis()
        val deadlineMs = deadlineAt?.toDate()?.time ?: (issuedMs + 45 * 60_000L)
        return MissionItem(
            id = docId,
            templateId = resolvedTemplateId,
            teamId = teamId.ifBlank { null },
            teamName = teamName.ifBlank { null },
            title = title.ifBlank { "ミッション" },
            description = description,
            type = parseMissionTypeRaw(type),
            targetStationName = targetStationName.ifBlank { "東京" },
            targetMapX = targetMapX.toFloat().coerceIn(0f, 1f),
            targetMapY = targetMapY.toFloat().coerceIn(0f, 1f),
            rewardType = parseRewardTypeRaw(rewardType),
            customRewardLabel = customRewardLabel,
            issuedAtMillis = issuedMs,
            deadlineMillis = deadlineMs,
            status = parseMissionStatusRaw(status),
            completedByPlayerId = completedByUid,
            completedByPlayerName = completedByName,
            completedAtMillis = completedAt?.toDate()?.time,
            proofPhotoUri = proofPhotoUri,
            rewardId = rewardId,
            isCustom = isCustom,
        )
    }
}

@Keep
@IgnoreExtraProperties
data class TeamRewardDto(
    @DocumentId val id: String = "",
    val rewardId: String = "",
    val gameId: String = "",
    val teamId: String = "",
    val teamName: String = "",
    val sourceMissionDocId: String = "",
    val sourceMissionTitle: String = "",
    val type: String = RewardType.SKIP_NEXT_LOCATION_PUBLISH.name,
    val title: String = "",
    val description: String = "",
    val remainingUses: Int = 1,
    val maxUses: Int = 1,
    val status: String = RewardStatus.AVAILABLE.name,
    val grantedAt: Timestamp? = null,
    val grantedByUid: String = "",
    val lastUsedByUid: String? = null,
    val lastUsedByName: String? = null,
    val lastUsedAt: Timestamp? = null,
    val effectUntil: Timestamp? = null,
    val effectConsumed: Boolean = false,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun toDomainReward(): RewardItem {
        val docId = rewardId.ifBlank { id }
        val parsedType = parseRewardTypeRaw(type)
        val parsedStatus = enumValues<RewardStatus>().firstOrNull { it.name == status }
            ?: if (remainingUses <= 0) RewardStatus.EXHAUSTED else RewardStatus.AVAILABLE
        return RewardItem(
            id = docId,
            teamId = teamId.ifBlank { null },
            teamName = teamName.ifBlank { null },
            sourceMissionDocId = sourceMissionDocId.ifBlank { null },
            type = parsedType,
            title = title.ifBlank { parsedType.titleJa },
            description = description.ifBlank { parsedType.descriptionJa },
            remainingUses = remainingUses.coerceAtLeast(0),
            maxUses = maxUses.coerceAtLeast(1),
            grantedAtMillis = grantedAt?.toDate()?.time ?: System.currentTimeMillis(),
            sourceMissionTitle = sourceMissionTitle.ifBlank { "ミッション達成報酬" },
            status = parsedStatus,
            effectUntilMillis = effectUntil?.toDate()?.time,
            effectConsumed = effectConsumed,
            lastUsedByPlayerId = lastUsedByUid,
            lastUsedByPlayerName = lastUsedByName,
            lastUsedAtMillis = lastUsedAt?.toDate()?.time,
        )
    }
}

@Keep
@IgnoreExtraProperties
data class GameDto(
    @DocumentId val id: String = "",
    val gameName: String = "",
    val joinCode: String = "",
    val status: String = RemoteGameStatus.LOBBY.name,
    val areaLabel: String = "",
    val createdByUid: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
    val startAt: Timestamp? = null,
    val endAt: Timestamp? = null,
    val actualStartedAt: Timestamp? = null,
    // 旧バージョン（plannedStartMillis / plannedEndMillis / durationMinutes）との後方互換フィールド
    val plannedStartMillis: Long = 0L,
    val plannedEndMillis: Long = 0L,
    val durationMinutes: Int = 180,
    val maxPlayers: Int = 4,
    val oniCount: Int = 1,
    val runnerCount: Int = 1,
    val roleAssignmentMode: String = RoleAssignmentMode.RANDOM.name,
    val teamFormationMode: String = TeamFormationMode.AUTO.name,
    val autoOniTeamCount: Int = 1,
    val autoRunnerTeamCount: Int = 1,
    val memberCount: Int = 1,
    val memberUids: List<String> = emptyList(),
    val winnerSide: String? = null,
    val winningTeamIds: List<String> = emptyList(),
    val winningTeamNames: List<String> = emptyList(),
    val missionTemplates: List<MissionTemplateDto> = emptyList(),
    val rules: Map<String, Any?> = emptyMap(),
) {
    fun toDomainRules(): GameRuleConfig {
        val publishInterval = (rules["publishIntervalMinutes"] as? Number)?.toInt() ?: 15
        val publishMethod = (rules["publishMethod"] as? String)?.let { raw ->
            enumValues<LocationPublishMethod>().firstOrNull { it.name == raw }
        } ?: LocationPublishMethod.SNAPSHOT_INTERVAL
        val gpsLoggingEnabled = rules["gpsLoggingEnabled"] as? Boolean ?: true
        val gpsInterval = (rules["gpsUpdateIntervalSeconds"] as? Number)?.toInt() ?: 10

        val stationLimitEnabled = rules["stationLimitEnabled"] as? Boolean ?: true
        val maxConsecutiveStations = (rules["maxConsecutiveStations"] as? Number)?.toInt() ?: 3
        val tempOverrideAllowed = rules["tempOverrideAllowed"] as? Boolean ?: true
        val maxOverrideUses = (rules["maxOverrideUses"] as? Number)?.toInt() ?: 1
        val extraTransitNote = (rules["extraTransitRuleNote"] as? String)
            ?: "JR・東京メトロ・都営地下鉄のみ利用可（新幹線・特急・タクシー禁止）"
        val extraTransitEnabled = rules["extraTransitRuleEnabled"] as? Boolean ?: true

        val visualConfirmation = rules["visualConfirmationRequired"] as? Boolean ?: true
        val preventAutoCapture = rules["preventGpsAutoCapture"] as? Boolean ?: true
        val teamBatchCapture = (rules["teamBatchCapture"] as? Boolean)
            ?: (rules["teamCaptureEnabled"] as? Boolean)
            ?: true

        val missionsEnabled = rules["missionsEnabled"] as? Boolean ?: true
        val issueInterval = (rules["issueIntervalMinutes"] as? Number)?.toInt() ?: 45
        val maxConcurrent = (rules["maxConcurrentMissions"] as? Number)?.toInt() ?: 2
        val selectionMethod = (rules["selectionMethod"] as? String)?.let { raw ->
            enumValues<MissionSelectionMethod>().firstOrNull { it.name == raw }
        } ?: MissionSelectionMethod.NON_REPEATING_CYCLE
        val rewardsEnabled = rules["rewardsEnabled"] as? Boolean ?: true
        val rewardDrawMode = (rules["rewardDrawMode"] as? String)?.let { raw ->
            enumValues<RewardDrawMode>().firstOrNull { it.name == raw }
        } ?: RewardDrawMode.FIXED_PER_MISSION

        return GameRuleConfig(
            locationRule = LocationRuleConfig(
                publishIntervalMinutes = publishInterval,
                publishMethod = publishMethod,
                gpsLoggingEnabled = gpsLoggingEnabled,
                gpsUpdateIntervalSeconds = gpsInterval,
            ),
            transitRule = TransitRuleConfig(
                stationLimitEnabled = stationLimitEnabled,
                maxConsecutiveStations = maxConsecutiveStations,
                tempOverrideAllowed = tempOverrideAllowed,
                maxOverrideUses = maxOverrideUses,
                extraTransitRuleNote = extraTransitNote,
                extraTransitRuleEnabled = extraTransitEnabled,
            ),
            captureRule = CaptureRuleConfig(
                visualConfirmationRequired = visualConfirmation,
                preventGpsAutoCapture = preventAutoCapture,
                teamBatchCapture = teamBatchCapture,
            ),
            missionRule = MissionRuleConfig(
                missionsEnabled = missionsEnabled,
                issueIntervalMinutes = issueInterval,
                maxConcurrentMissions = maxConcurrent,
                selectionMethod = selectionMethod,
                rewardsEnabled = rewardsEnabled,
                rewardDrawMode = rewardDrawMode,
            ),
        )
    }

    fun toDomainSession(
        currentUserUid: String,
        members: List<GameMemberDto>,
        teams: List<GameTeamDto>,
        teamMissions: List<TeamMissionDto> = emptyList(),
        rewards: List<TeamRewardDto> = emptyList(),
    ): GameSession {
        val remoteStatus = RemoteGameStatus.fromRaw(status)
        val parsedRoleMode = enumValues<RoleAssignmentMode>().firstOrNull { it.name == roleAssignmentMode }
            ?: RoleAssignmentMode.RANDOM
        val parsedFormationMode = enumValues<TeamFormationMode>().firstOrNull { it.name == teamFormationMode }
            ?: if (parsedRoleMode == RoleAssignmentMode.MANUAL) TeamFormationMode.MANUAL else TeamFormationMode.AUTO

        val rawParticipants = members
            .sortedWith(compareByDescending<GameMemberDto> { it.isHost }.thenBy { it.joinedAt?.toDate()?.time ?: 0L }.thenBy { it.uid })
            .map { it.toDomainParticipant() }

        val rawTeams = teams
            .filter { it.memberUids.isNotEmpty() }
            .sortedWith(compareBy<GameTeamDto> { it.role }.thenBy { it.teamId })
            .map { it.toDomainTeam(fallbackGameId = id) }

        val (domainParticipants, domainTeams) = if (rawParticipants.isNotEmpty()) {
            reconcileTeamsPreservingAssignments(rawParticipants, rawTeams)
        } else {
            rawParticipants to rawTeams
        }

        val nowFallback = System.currentTimeMillis()
        val effectiveStart = startAt?.toDate()?.time
            ?: plannedStartMillis.takeIf { it > 0L }
            ?: nowFallback
        val effectiveEnd = endAt?.toDate()?.time
            ?: plannedEndMillis.takeIf { it > effectiveStart }
            ?: (effectiveStart + durationMinutes.coerceAtLeast(1) * 60_000L)

        val parsedRules = toDomainRules()
        val publishIntervalMs = parsedRules.locationRule.publishIntervalMinutes.coerceAtLeast(1) * 60_000L
        val actualStartMs = actualStartedAt?.toDate()?.time
        val anchorStart = actualStartMs ?: effectiveStart
        val computedNextPublish = anchorStart + publishIntervalMs

        val parsedPersistedWinner = winnerSide?.let { raw ->
            enumValues<WinnerSide>().firstOrNull { it.name == raw }
        }
        val runnerTeamsWithMembers = domainTeams.filter {
            it.role == PlayerRole.RUNNER && it.memberIds.isNotEmpty()
        }
        val survivingRunnerTeams = runnerTeamsWithMembers.filter { !it.isCaptured }
        val computedWinnerSide = when (remoteStatus) {
            RemoteGameStatus.CAPTURED -> WinnerSide.ONI
            RemoteGameStatus.CANCELLED -> WinnerSide.ABORTED
            RemoteGameStatus.TIME_OVER -> parsedPersistedWinner ?: when {
                survivingRunnerTeams.isNotEmpty() -> WinnerSide.RUNNER
                runnerTeamsWithMembers.isNotEmpty() -> WinnerSide.ONI
                else -> WinnerSide.ABORTED
            }
            else -> null
        }
        val computedWinningTeamIds = when {
            computedWinnerSide != WinnerSide.RUNNER -> emptyList()
            winningTeamIds.isNotEmpty() -> winningTeamIds
            else -> survivingRunnerTeams.map { it.teamId }
        }
        val computedWinningTeamNames = when {
            computedWinnerSide != WinnerSide.RUNNER -> emptyList()
            winningTeamNames.isNotEmpty() -> winningTeamNames
            else -> survivingRunnerTeams.map { it.teamName }
        }
        val computedActualEnd = if (remoteStatus.domainStatus == GameStatus.FINISHED ||
            remoteStatus.domainStatus == GameStatus.ABORTED
        ) {
            updatedAt?.toDate()?.time ?: effectiveEnd
        } else {
            null
        }

        val parsedTemplates = missionTemplates.mapIndexed { idx, tpl -> tpl.toDomainTemplate(idx) }
        val domainMissions = teamMissions.map { it.toDomainMission() }
        val domainActiveMissions = domainMissions
            .filter { it.status == MissionStatus.ACTIVE }
            .sortedBy { it.issuedAtMillis }
        val domainCompletedMissions = domainMissions
            .filter { it.status == MissionStatus.COMPLETED }
            .sortedByDescending { it.completedAtMillis ?: 0L }
        val domainRewards = rewards
            .map { it.toDomainReward() }
            .sortedByDescending { it.grantedAtMillis }

        val currentUserTeamId = domainParticipants.firstOrNull { it.id == currentUserUid }?.teamId
        val myTeamRevealUntil = currentUserTeamId?.let { tid ->
            val teamDirect = domainTeams.firstOrNull { it.teamId == tid }?.oniRevealedUntilMillis
            val rewardDirect = domainRewards
                .filter { it.teamId == tid && it.type == RewardType.REVEAL_ONI_LOCATION_ONCE && !it.effectConsumed }
                .maxOfOrNull { it.effectUntilMillis ?: 0L }
            listOfNotNull(teamDirect, rewardDirect).maxOrNull()?.takeIf { it > 0L }
        }

        val base = GameSession(
            id = id,
            inviteCode = joinCode,
            title = gameName,
            areaLabel = areaLabel,
            startTimeMillis = effectiveStart,
            endTimeMillis = effectiveEnd,
            actualStartTimeMillis = actualStartMs,
            actualEndTimeMillis = computedActualEnd,
            maxPlayers = maxPlayers,
            oniCount = if (remoteStatus.domainStatus == GameStatus.WAITING) oniCount.coerceAtLeast(1) else if (domainParticipants.isNotEmpty()) domainParticipants.count { it.role == PlayerRole.ONI } else oniCount,
            runnerCount = if (remoteStatus.domainStatus == GameStatus.WAITING) runnerCount.coerceAtLeast(1) else if (domainParticipants.isNotEmpty()) domainParticipants.count { it.role == PlayerRole.RUNNER } else runnerCount,
            roleAssignmentMode = parsedRoleMode,
            teamFormationMode = parsedFormationMode,
            autoOniTeamCount = autoOniTeamCount.coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT),
            autoRunnerTeamCount = autoRunnerTeamCount.coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT),
            status = remoteStatus.domainStatus,
            winnerSide = computedWinnerSide,
            winningTeamIds = computedWinningTeamIds,
            winningTeamNames = computedWinningTeamNames,
            rules = parsedRules,
            participants = domainParticipants,
            teams = domainTeams,
            activeMissions = domainActiveMissions,
            completedMissions = domainCompletedMissions,
            availableMissionPool = parsedTemplates,
            earnedRewards = domainRewards,
            events = emptyList(),
            publishedSnapshots = emptyList(),
            currentUserId = currentUserUid,
            isDemoSession = false,
            nextPublishAtMillis = computedNextPublish,
            oniRevealedUntilMillis = myTeamRevealUntil,
            missionTemplates = parsedTemplates,
        )
        return base.copy(nextPublishAtMillis = computeNextPublishAtMillis(base, currentUserUid))
    }
}

@Keep
@IgnoreExtraProperties
data class GpsLogDto(
    @DocumentId val id: String = "",
    val logId: String = "",
    val gameId: String = "",
    val uid: String = "",
    val playerName: String = "",
    val teamId: String? = null,
    val role: String = PlayerRole.RUNNER.name,
    val gpsConsentGranted: Boolean = true,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val accuracyMeters: Double = 0.0,
    val altitudeMeters: Double? = null,
    val speedMps: Double? = null,
    val bearingDegrees: Double? = null,
    val recordedAtMillis: Long = 0L,
    val recordedAt: Timestamp? = null,
    @ServerTimestamp val syncedAt: Timestamp? = null,
    @get:PropertyName("isWeakSignal")
    @PropertyName("isWeakSignal")
    val isWeakSignal: Boolean = false,
) {
    fun toDomainPoint(): GpsLogPoint {
        val (mx, my) = normalizeTokyoCoord(latitude, longitude)
        return GpsLogPoint(
            gameId = gameId,
            playerId = uid,
            playerName = playerName.ifBlank { "プレイヤー" },
            latitude = latitude,
            longitude = longitude,
            mapX = mx,
            mapY = my,
            accuracyMeters = accuracyMeters.toFloat(),
            speedMps = speedMps?.toFloat(),
            recordedAtMillis = recordedAtMillis.takeIf { it > 0L } ?: (recordedAt?.toDate()?.time ?: 0L),
            isSynced = true,
            logId = logId.ifBlank { id },
            teamId = teamId,
            role = parseRoleRaw(role),
            gpsConsentGranted = gpsConsentGranted,
            altitudeMeters = altitudeMeters,
            bearingDegrees = bearingDegrees?.toFloat(),
            syncedAtMillis = syncedAt?.toDate()?.time,
            syncStatus = GpsSyncStatus.SYNCED,
            isWeakSignal = isWeakSignal || accuracyMeters > 50.0,
        )
    }
}

fun GpsLogPoint.toFirestoreMap(authenticatedUid: String): Map<String, Any> = buildMap {
    put("logId", logId)
    put("gameId", gameId)
    put("uid", authenticatedUid)
    put("playerName", playerName.ifBlank { "プレイヤー" }.take(40))
    teamId?.takeIf { it.isNotBlank() }?.let { put("teamId", it) }
    put("role", (role ?: PlayerRole.RUNNER).name)
    put("gpsConsentGranted", gpsConsentGranted)
    put("latitude", latitude)
    put("longitude", longitude)
    put("accuracyMeters", accuracyMeters.toDouble())
    altitudeMeters?.let { put("altitudeMeters", it) }
    speedMps?.let { put("speedMps", it.toDouble()) }
    bearingDegrees?.let { put("bearingDegrees", it.toDouble()) }
    put("recordedAtMillis", recordedAtMillis)
    put("recordedAt", Timestamp(Date(recordedAtMillis)))
    put("syncedAt", FieldValue.serverTimestamp())
    put("isWeakSignal", isWeakSignal)
}

@Keep
@IgnoreExtraProperties
data class PublishedLocationDto(
    @DocumentId val id: String = "",
    val snapshotId: String = "",
    val gameId: String = "",
    val teamId: String = "",
    val teamName: String = "",
    val uid: String = "",
    val displayName: String = "",
    val playerId: String = "",
    val targetPlayerName: String = "",
    val nearStationName: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val accuracyMeters: Double = 0.0,
    val recordedAtMillis: Long = 0L,
    val publishedAtMillis: Long = 0L,
    val fixRecordedAt: Timestamp? = null,
    val recordedAt: Timestamp? = null,
    @ServerTimestamp val publishedAt: Timestamp? = null,
    @get:PropertyName("isDelayedFallback")
    @PropertyName("isDelayedFallback")
    val isDelayedFallback: Boolean = false,
) {
    fun toDomainSnapshot(): PublishedLocationSnapshot {
        val (mx, my) = normalizeTokyoCoord(latitude, longitude)
        val recMs = fixRecordedAt?.toDate()?.time
            ?: recordedAt?.toDate()?.time
            ?: recordedAtMillis
        val pubMs = publishedAt?.toDate()?.time
            ?: publishedAtMillis.takeIf { it > 0L }
            ?: recMs
        val resolvedUid = uid.ifBlank { playerId }.ifBlank { id }
        val resolvedName = displayName.ifBlank { targetPlayerName }.ifBlank { "逃走者" }
        return PublishedLocationSnapshot(
            id = snapshotId.ifBlank { id }.ifBlank { resolvedUid },
            gameId = gameId,
            targetPlayerId = resolvedUid,
            targetPlayerName = resolvedName,
            latitude = latitude,
            longitude = longitude,
            mapX = mx,
            mapY = my,
            nearStationName = nearStationName.ifBlank { "東京都内" },
            capturedAtMillis = recMs,
            accuracyMeters = accuracyMeters.toFloat(),
            isDelayedFallback = isDelayedFallback,
            teamId = teamId.ifBlank { null },
            teamName = teamName.ifBlank { null },
            publishedAtMillis = pubMs,
        )
    }
}

@Keep
@IgnoreExtraProperties
data class TeamLiveLocationDto(
    @DocumentId val id: String = "",
    val uid: String = "",
    val gameId: String = "",
    val displayName: String = "",
    val teamId: String = "",
    val role: String = PlayerRole.RUNNER.name,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val accuracyMeters: Double = 0.0,
    val recordedAtMillis: Long = 0L,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

private fun normalizeTokyoCoord(lat: Double, lng: Double): Pair<Float, Float> {
    val minLat = 35.615
    val maxLat = 35.745
    val minLng = 139.675
    val maxLng = 139.815
    val x = ((lng - minLng) / (maxLng - minLng)).toFloat().coerceIn(0.08f, 0.92f)
    val y = (1.0 - (lat - minLat) / (maxLat - minLat)).toFloat().coerceIn(0.08f, 0.92f)
    val isTokyoArea = abs(lat - 35.68) < 1.0 && abs(lng - 139.75) < 1.0
    return if (isTokyoArea) x to y else 0.29f to 0.72f
}

fun parseRoleRaw(raw: String?): PlayerRole = when (raw?.uppercase()) {
    "ONI", "HUNTER" -> PlayerRole.ONI
    "RUNNER", "ESCAPER" -> PlayerRole.RUNNER
    else -> PlayerRole.RUNNER
}

fun parseMissionTypeRaw(raw: String?): MissionType =
    enumValues<MissionType>().firstOrNull { it.name == raw } ?: MissionType.STATION_ARRIVAL

fun parseMissionStatusRaw(raw: String?): MissionStatus =
    enumValues<MissionStatus>().firstOrNull { it.name == raw } ?: MissionStatus.ACTIVE

fun parseRewardTypeRaw(raw: String?): RewardType =
    enumValues<RewardType>().firstOrNull { it.name == raw } ?: RewardType.SKIP_NEXT_LOCATION_PUBLISH

fun MissionItem.toFirestoreTemplateMap(): Map<String, Any> = buildMap {
    val safeId = templateId.ifBlank { id }.ifBlank { "tpl_${System.currentTimeMillis()}" }
        .replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(120)
    put("templateId", safeId)
    put("title", title.trim().ifBlank { "ミッション" }.take(80))
    put("description", description.trim().take(300))
    put("type", type.name)
    put("targetStationName", targetStationName.trim().ifBlank { "東京" }.take(60))
    put("targetMapX", targetMapX.toDouble().coerceIn(0.0, 1.0))
    put("targetMapY", targetMapY.toDouble().coerceIn(0.0, 1.0))
    put("rewardType", rewardType.name)
    customRewardLabel?.trim()?.takeIf { it.isNotEmpty() }?.let { put("customRewardLabel", it.take(80)) }
    put("isCustom", isCustom)
}

fun GameRuleConfig.toFirestoreMap(): Map<String, Any> = mapOf(
    "publishIntervalMinutes" to locationRule.publishIntervalMinutes,
    "publishMethod" to locationRule.publishMethod.name,
    "gpsLoggingEnabled" to locationRule.gpsLoggingEnabled,
    "gpsUpdateIntervalSeconds" to locationRule.gpsUpdateIntervalSeconds,
    "stationLimitEnabled" to transitRule.stationLimitEnabled,
    "maxConsecutiveStations" to transitRule.maxConsecutiveStations,
    "tempOverrideAllowed" to transitRule.tempOverrideAllowed,
    "maxOverrideUses" to transitRule.maxOverrideUses,
    "extraTransitRuleNote" to transitRule.extraTransitRuleNote.take(200),
    "extraTransitRuleEnabled" to transitRule.extraTransitRuleEnabled,
    "visualConfirmationRequired" to captureRule.visualConfirmationRequired,
    "preventGpsAutoCapture" to captureRule.preventGpsAutoCapture,
    "teamBatchCapture" to captureRule.teamBatchCapture,
    "missionsEnabled" to missionRule.missionsEnabled,
    "issueIntervalMinutes" to missionRule.issueIntervalMinutes,
    "maxConcurrentMissions" to missionRule.maxConcurrentMissions,
    "selectionMethod" to missionRule.selectionMethod.name,
    "rewardsEnabled" to missionRule.rewardsEnabled,
    "rewardDrawMode" to missionRule.rewardDrawMode.name,
)
