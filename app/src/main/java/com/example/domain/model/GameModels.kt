package com.example.domain.model

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class PlayerRole(val labelJa: String, val shortTag: String) {
    ONI("鬼（チェイサー）", "鬼"),
    RUNNER("逃走者（ランナー）", "逃走者"),
}

enum class RoleAssignmentMode(val labelJa: String) {
    RANDOM("ランダム編成"),
    MANUAL("手動編成"),
}

enum class TeamFormationMode(val labelJa: String, val descriptionJa: String) {
    AUTO("ランダムに編成", "鬼・逃走者のチーム数を指定して均等に振り分けます"),
    MANUAL("手動で編成", "作成者が誰をどのチームに入れるか自由に編集します"),
}

enum class GameStatus(val labelJa: String) {
    WAITING("待機中"),
    ACTIVE("ゲーム進行中"),
    FINISHED("終了"),
    ABORTED("中止"),
}

enum class RemoteGameStatus(val domainStatus: GameStatus) {
    LOBBY(GameStatus.WAITING),
    READY(GameStatus.WAITING),
    RUNNING(GameStatus.ACTIVE),
    CAPTURED(GameStatus.FINISHED),
    TIME_OVER(GameStatus.FINISHED),
    CANCELLED(GameStatus.ABORTED);

    companion object {
        fun fromRaw(raw: String?): RemoteGameStatus =
            entries.firstOrNull { it.name == raw } ?: LOBBY
    }
}

enum class WinnerSide(val labelJa: String) {
    RUNNER("逃走者チームの勝利"),
    ONI("鬼の勝利"),
    ABORTED("引き分け"),
}

enum class SyncState(val labelJa: String, val detailJa: String) {
    LOCAL_DEMO("ローカル仮データ", "Firebase未接続のため端末内シミュレーションで動作中"),
    ONLINE("オンライン", "サーバーと正常に同期しています"),
    SYNCING("同期中", "最新データを送受信しています"),
    OFFLINE("オフライン", "通信切断中。GPSログは端末内に一時保存されます"),
    SYNC_ERROR("同期エラー", "サーバー確認に失敗しました。再試行してください"),
    UNSENT_DATA("未送信データあり", "未同期のGPSログが端末内に保存されています"),
}

enum class LocationPublishMethod(val labelJa: String) {
    SNAPSHOT_INTERVAL("一定間隔でスナップショット公開"),
}

enum class MissionSelectionMethod(val labelJa: String) {
    NON_REPEATING_CYCLE("全問一巡するまで重複なし（推奨）"),
    RANDOM_POOL("ランダム選出"),
    ORDERED_LIST("登録順に発行"),
}

enum class RewardDrawMode(val labelJa: String) {
    FIXED_PER_MISSION("ミッションごとに固定報酬"),
    RANDOM_POOL("報酬候補からランダム抽選"),
    SHARED_LIST("ゲーム共通の報酬プールから付与"),
}

data class LocationRuleConfig(
    val publishIntervalMinutes: Int = 15,
    val publishMethod: LocationPublishMethod = LocationPublishMethod.SNAPSHOT_INTERVAL,
    val gpsLoggingEnabled: Boolean = true,
    val gpsUpdateIntervalSeconds: Int = 10,
)

data class TransitRuleConfig(
    val stationLimitEnabled: Boolean = true,
    val maxConsecutiveStations: Int = 3,
    val tempOverrideAllowed: Boolean = true,
    val maxOverrideUses: Int = 1,
    val extraTransitRuleNote: String = "JR・東京メトロ・都営地下鉄のみ利用可（新幹線・特急・タクシー禁止）",
    val extraTransitRuleEnabled: Boolean = true,
)

/**
 * 捕獲条件のみを管理する設定モデル（チーム編成とは完全に分離）。
 */
data class CaptureRuleConfig(
    val visualConfirmationRequired: Boolean = true,
    val preventGpsAutoCapture: Boolean = true,
    val teamBatchCapture: Boolean = true,
)

enum class CaptureRequestStatus {
    NONE,
    PENDING,
    CONFIRMED,
    REJECTED;

    companion object {
        fun fromRaw(raw: String?): CaptureRequestStatus =
            entries.firstOrNull { it.name == raw } ?: NONE
    }
}

data class MissionRuleConfig(
    val missionsEnabled: Boolean = true,
    val issueIntervalMinutes: Int = 45,
    val maxConcurrentMissions: Int = 2,
    val selectionMethod: MissionSelectionMethod = MissionSelectionMethod.NON_REPEATING_CYCLE,
    val rewardsEnabled: Boolean = true,
    val rewardDrawMode: RewardDrawMode = RewardDrawMode.FIXED_PER_MISSION,
)

data class GameRuleConfig(
    val locationRule: LocationRuleConfig = LocationRuleConfig(),
    val transitRule: TransitRuleConfig = TransitRuleConfig(),
    val captureRule: CaptureRuleConfig = CaptureRuleConfig(),
    val missionRule: MissionRuleConfig = MissionRuleConfig(),
)

/**
 * 鬼（ONI）・逃走者（RUNNER）双方に共通利用されるチームモデル。
 * 1名（ソロチーム）〜任意人数、各役割1チーム以上を自由に構成可能。
 */
data class GameTeam(
    val teamId: String,
    val gameId: String = "",
    val teamName: String,
    val role: PlayerRole = PlayerRole.RUNNER,
    val memberIds: List<String>,
    val isCaptured: Boolean = false,
    val capturedAtMillis: Long? = null,
    val capturedByPlayerId: String? = null,
    val captureRequestStatus: CaptureRequestStatus = if (isCaptured) CaptureRequestStatus.CONFIRMED else CaptureRequestStatus.NONE,
    val captureRequestedByPlayerId: String? = null,
    val captureRequestedByPlayerName: String? = null,
    val captureRequestedAtMillis: Long? = null,
    val captureConfirmedByPlayerId: String? = null,
    val captureRejectedByPlayerId: String? = null,
    val captureRejectedByPlayerName: String? = null,
    val captureRejectedAtMillis: Long? = null,
    val issuedMissionCount: Int = 0,
    val oniRevealedUntilMillis: Long? = null,
) {
    val hasPendingCaptureRequest: Boolean
        get() = !isCaptured && captureRequestStatus == CaptureRequestStatus.PENDING

    val isCaptureRequestRejected: Boolean
        get() = !isCaptured && captureRequestStatus == CaptureRequestStatus.REJECTED
}

typealias RunnerTeam = GameTeam

data class PlayerParticipant(
    val id: String,
    val name: String,
    val role: PlayerRole,
    val teamId: String? = null,
    val isReady: Boolean = false,
    val isHost: Boolean = false,
    val isCaptured: Boolean = false,
    val capturedAtMillis: Long? = null,
    val capturedByPlayerId: String? = null,
    val gpsConsentGranted: Boolean = true,
    val gpsConsentUpdatedAtMillis: Long? = null,
    val lastLocationPublishedAtMillis: Long? = null,
    val currentStationName: String = "東京",
    val mapX: Float = 0.72f,
    val mapY: Float = 0.52f,
    val latitude: Double = 35.6812,
    val longitude: Double = 139.7671,
    val routeColorHex: Long = 0xFF00BFA5,
)

data class GameSession(
    val id: String,
    val inviteCode: String,
    val title: String,
    val areaLabel: String,
    val startTimeMillis: Long,
    val endTimeMillis: Long,
    val actualStartTimeMillis: Long? = null,
    val actualEndTimeMillis: Long? = null,
    val maxPlayers: Int,
    val oniCount: Int,
    val runnerCount: Int,
    val roleAssignmentMode: RoleAssignmentMode,
    val teamFormationMode: TeamFormationMode = TeamFormationMode.AUTO,
    val autoOniTeamCount: Int = 1,
    val autoRunnerTeamCount: Int = 1,
    val status: GameStatus,
    val winnerSide: WinnerSide? = null,
    val winningTeamIds: List<String> = emptyList(),
    val winningTeamNames: List<String> = emptyList(),
    val rules: GameRuleConfig,
    val participants: List<PlayerParticipant>,
    val teams: List<GameTeam> = emptyList(),
    val activeMissions: List<MissionItem>,
    val completedMissions: List<MissionItem>,
    val availableMissionPool: List<MissionItem>,
    val earnedRewards: List<RewardItem>,
    val events: List<GameEvent>,
    val publishedSnapshots: List<PublishedLocationSnapshot>,
    val currentUserId: String,
    val isDemoSession: Boolean = true,
    val nextPublishAtMillis: Long = 0L,
    val oniRevealedUntilMillis: Long? = null,
    val skipNextPublishForUser: Boolean = false,
    val missionTemplates: List<MissionItem> = emptyList(),
) {
    val oniTeams: List<GameTeam>
        get() = teams.filter { it.role == PlayerRole.ONI }

    val runnerTeams: List<GameTeam>
        get() = teams.filter { it.role == PlayerRole.RUNNER }

    val activeRunners: List<PlayerParticipant>
        get() = participants.filter { it.role == PlayerRole.RUNNER && !it.isCaptured }

    val capturedRunners: List<PlayerParticipant>
        get() = participants.filter { it.role == PlayerRole.RUNNER && it.isCaptured }

    val activeRunnerTeams: List<GameTeam>
        get() = runnerTeams.filter { !it.isCaptured && it.memberIds.isNotEmpty() }

    val capturedRunnerTeams: List<GameTeam>
        get() = runnerTeams.filter { it.isCaptured }

    val oniPlayers: List<PlayerParticipant>
        get() = participants.filter { it.role == PlayerRole.ONI }

    val unassignedParticipants: List<PlayerParticipant>
        get() {
            val assignedIds = teams.flatMap { it.memberIds }.toSet()
            return participants.filter { it.id !in assignedIds }
        }

    val currentUser: PlayerParticipant?
        get() = participants.find { it.id == currentUserId }

    val currentUserTeam: GameTeam?
        get() = currentUser?.teamId?.let { tid -> teams.firstOrNull { it.teamId == tid } }

    val pendingCaptureRequestForCurrentUserTeam: GameTeam?
        get() = currentUserTeam?.takeIf { team ->
            val me = currentUser
            me != null &&
                me.role == PlayerRole.RUNNER &&
                !me.isCaptured &&
                team.role == PlayerRole.RUNNER &&
                team.hasPendingCaptureRequest
        }

    fun activeMissionsForTeam(teamId: String): List<MissionItem> =
        activeMissions.filter { it.teamId == teamId || it.teamId == null }

    fun completedMissionsForTeam(teamId: String): List<MissionItem> =
        completedMissions.filter { it.teamId == teamId || it.teamId == null }

    fun missionsForTeam(teamId: String): List<MissionItem> =
        activeMissionsForTeam(teamId) + completedMissionsForTeam(teamId)

    fun rewardsForTeam(teamId: String): List<RewardItem> =
        earnedRewards.filter { it.teamId == teamId || it.teamId == null }

    val activeMissionsForCurrentUserTeam: List<MissionItem>
        get() = currentUserTeam?.let { activeMissionsForTeam(it.teamId) } ?: activeMissions

    val completedMissionsForCurrentUserTeam: List<MissionItem>
        get() = currentUserTeam?.let { completedMissionsForTeam(it.teamId) } ?: completedMissions

    val rewardsForCurrentUserTeam: List<RewardItem>
        get() = currentUserTeam?.let { rewardsForTeam(it.teamId) } ?: earnedRewards

    fun activeEffectUntilMillisForTeam(
        teamId: String,
        rewardType: RewardType,
        nowMillis: Long,
    ): Long? = rewardsForTeam(teamId)
        .filter { it.type == rewardType && it.isEffectCurrentlyActive(nowMillis) }
        .maxOfOrNull { it.effectUntilMillis ?: 0L }
        ?.takeIf { it > nowMillis }

    fun isSkipPublishActiveForTeam(teamId: String, nowMillis: Long): Boolean =
        activeEffectUntilMillisForTeam(teamId, RewardType.SKIP_NEXT_LOCATION_PUBLISH, nowMillis) != null

    fun isPublishDelayedForTeam(teamId: String, nowMillis: Long): Boolean =
        activeEffectUntilMillisForTeam(teamId, RewardType.DELAY_NEXT_PUBLISH_10M, nowMillis) != null

    fun isGracePeriodActiveForTeam(teamId: String, nowMillis: Long): Boolean =
        activeEffectUntilMillisForTeam(teamId, RewardType.GRACE_PERIOD_15M, nowMillis) != null

    fun effectiveOniRevealedUntilMillis(teamId: String? = currentUserTeam?.teamId): Long? {
        val teamReveal = teamId?.let { tid ->
            val direct = teams.firstOrNull { it.teamId == tid }?.oniRevealedUntilMillis
            val fromReward = rewardsForTeam(tid)
                .filter { it.type == RewardType.REVEAL_ONI_LOCATION_ONCE && it.effectUntilMillis != null && !it.effectConsumed }
                .maxOfOrNull { it.effectUntilMillis ?: 0L }
            listOfNotNull(direct, fromReward).maxOrNull()
        }
        return listOfNotNull(oniRevealedUntilMillis, teamReveal).maxOrNull()
    }

    fun hasUsedTransitLimitOverrideForTeam(teamId: String): Boolean =
        rewardsForTeam(teamId).any { it.type == RewardType.LIFT_TRANSIT_LIMIT_ONCE && it.remainingUses == 0 }
}

fun formatVictoryTeamLabel(rawName: String): String {
    val trimmed = rawName.trim()
    if (trimmed.isEmpty()) return ""
    return if (trimmed.contains("チーム")) trimmed else "${trimmed}チーム"
}

fun GameSession.victoryMessage(): String = when (winnerSide) {
    WinnerSide.ONI -> "鬼の勝利"
    WinnerSide.RUNNER -> {
        val rawNames = if (winningTeamNames.isNotEmpty()) {
            winningTeamNames
        } else {
            activeRunnerTeams.map { it.teamName }
        }
        val survivingNames = rawNames
            .map(::formatVictoryTeamLabel)
            .filter { it.isNotEmpty() }
            .distinct()
        if (survivingNames.isEmpty()) {
            "引き分け"
        } else {
            "${survivingNames.joinToString("・")}の勝利"
        }
    }
    WinnerSide.ABORTED, null -> "引き分け"
}

val DEFAULT_STANDARD_MISSION_IDS: List<String> = listOf(
    "m_std_akihabara",
    "m_std_roppongi",
    "m_std_ueno",
    "m_std_shinjuku",
    "m_std_shinagawa",
)

data class CreateGameDraft(
    val title: String = "都内リアル鬼ごっこ",
    val areaLabel: String = "東京都区部（JR・メトロ全域）",
    val startTimeMillis: Long? = defaultSchedulePair().first,
    val endTimeMillis: Long? = defaultSchedulePair().second,
    val oniCount: Int = 1,
    val runnerCount: Int = 3,
    val maxPlayers: Int = 4,
    val teamFormationMode: TeamFormationMode = TeamFormationMode.MANUAL,
    val autoOniTeamCount: Int = 1,
    val autoRunnerTeamCount: Int = 1,
    val roleAssignmentMode: RoleAssignmentMode = RoleAssignmentMode.MANUAL,
    val rules: GameRuleConfig = GameRuleConfig(),
    val selectedStandardMissionIds: List<String> = DEFAULT_STANDARD_MISSION_IDS,
    val customMissions: List<MissionItem> = emptyList(),
)

const val MIN_GAME_DURATION_MINUTES = 1
const val MAX_GAME_DURATION_MINUTES = 365 * 24 * 60 // 525,600分（365日）

const val MIN_PLAYERS = 2 // 鬼1名 + 逃走者1名
const val MAX_PLAYERS = 100
const val MIN_TEAM_COUNT = 1
const val MAX_TEAM_COUNT = 50
const val MIN_PUBLISH_INTERVAL_MINUTES = 1
const val MAX_PUBLISH_INTERVAL_MINUTES = 10_080 // 7日間
const val MIN_CONSECUTIVE_STATIONS = 1
const val MAX_CONSECUTIVE_STATIONS = 999
const val MIN_OVERRIDE_USES = 0
const val MAX_OVERRIDE_USES = 99
const val MIN_MISSION_INTERVAL_MINUTES = 1
const val MAX_MISSION_INTERVAL_MINUTES = 10_080
const val MIN_CONCURRENT_MISSIONS = 1
const val MAX_CONCURRENT_MISSIONS = 99

val JST_TIME_ZONE: TimeZone = TimeZone.getTimeZone("Asia/Tokyo")

data class JstDateTimeParts(
    val year: Int,
    val month: Int, // 1..12
    val dayOfMonth: Int,
    val hour: Int, // 0..23
    val minute: Int, // 0..59
)

data class ScheduleValidationResult(
    val isValid: Boolean,
    val startError: String? = null,
    val endError: String? = null,
    val summaryError: String? = null,
)

fun extractJstDateTimeParts(millis: Long): JstDateTimeParts {
    val cal = Calendar.getInstance(JST_TIME_ZONE, Locale.JAPAN).apply {
        timeInMillis = millis
    }
    return JstDateTimeParts(
        year = cal.get(Calendar.YEAR),
        month = cal.get(Calendar.MONTH) + 1,
        dayOfMonth = cal.get(Calendar.DAY_OF_MONTH),
        hour = cal.get(Calendar.HOUR_OF_DAY),
        minute = cal.get(Calendar.MINUTE),
    )
}

fun buildJstDateTimeMillis(
    year: Int,
    month: Int,
    dayOfMonth: Int,
    hour: Int,
    minute: Int,
): Long {
    val cal = Calendar.getInstance(JST_TIME_ZONE, Locale.JAPAN).apply {
        clear()
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, (month - 1).coerceIn(0, 11))
        set(Calendar.DAY_OF_MONTH, dayOfMonth.coerceIn(1, 31))
        set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
        set(Calendar.MINUTE, minute.coerceIn(0, 59))
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    return cal.timeInMillis
}

/**
 * Material 3 DatePicker の selectedDateMillis は UTC 00:00:00 基準のため、JST 年月日を UTC 00:00 に変換する。
 */
fun jstDateToUtcMidnightMillis(year: Int, month: Int, dayOfMonth: Int): Long {
    val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US).apply {
        clear()
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, (month - 1).coerceIn(0, 11))
        set(Calendar.DAY_OF_MONTH, dayOfMonth.coerceIn(1, 31))
    }
    return cal.timeInMillis
}

fun utcMidnightMillisToJstDate(utcMidnightMillis: Long): Triple<Int, Int, Int> {
    val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US).apply {
        timeInMillis = utcMidnightMillis
    }
    return Triple(
        cal.get(Calendar.YEAR),
        cal.get(Calendar.MONTH) + 1,
        cal.get(Calendar.DAY_OF_MONTH),
    )
}

fun defaultSchedulePair(nowMillis: Long = System.currentTimeMillis()): Pair<Long, Long> {
    // 現在時刻の10分後以降で最も近い5分単位をデフォルト開始時刻、その3時間後を終了時刻にする
    val base = nowMillis + 10 * 60_000L
    val step = 5 * 60_000L
    val roundedStart = ((base + step - 1) / step) * step
    val defaultEnd = roundedStart + 3 * 3_600_000L
    return roundedStart to defaultEnd
}

fun validateGameSchedule(
    startMillis: Long?,
    endMillis: Long?,
): ScheduleValidationResult {
    if (startMillis == null && endMillis == null) {
        return ScheduleValidationResult(
            isValid = false,
            startError = "開始日時を指定してください",
            endError = "終了日時を指定してください",
            summaryError = "開始日時と終了日時を指定してください",
        )
    }
    if (startMillis == null || startMillis <= 0L) {
        return ScheduleValidationResult(
            isValid = false,
            startError = "開始日時を指定してください",
            summaryError = "開始日時が未設定です",
        )
    }
    if (endMillis == null || endMillis <= 0L) {
        return ScheduleValidationResult(
            isValid = false,
            endError = "終了日時を指定してください",
            summaryError = "終了日時が未設定です",
        )
    }
    if (endMillis <= startMillis) {
        val msg = "終了日時は開始日時より後の日時を指定してください"
        return ScheduleValidationResult(
            isValid = false,
            endError = msg,
            summaryError = msg,
        )
    }
    val diffMinutes = (endMillis - startMillis) / 60_000L
    if (diffMinutes < MIN_GAME_DURATION_MINUTES) {
        val msg = "ゲーム時間は1分以上になるよう終了日時を指定してください"
        return ScheduleValidationResult(
            isValid = false,
            endError = msg,
            summaryError = msg,
        )
    }
    if (diffMinutes > MAX_GAME_DURATION_MINUTES) {
        val msg = "ゲーム期間は365日以内で指定してください"
        return ScheduleValidationResult(
            isValid = false,
            endError = msg,
            summaryError = msg,
        )
    }
    return ScheduleValidationResult(isValid = true)
}

fun formatDurationJa(totalMinutes: Int): String {
    val safe = totalMinutes.coerceAtLeast(0)
    if (safe == 0) return "0分"
    val d = safe / 1440
    val h = (safe % 1440) / 60
    val m = safe % 60
    return buildString {
        if (d > 0) append("${d}日")
        if (h > 0) append("${h}時間")
        if (m > 0) append("${m}分")
    }
}

fun formatDurationBetweenJa(startMillis: Long, endMillis: Long): String {
    if (endMillis <= startMillis) return "0分"
    val totalMinutes = ((endMillis - startMillis) / 60_000L).toInt().coerceAtLeast(0)
    return formatDurationJa(totalMinutes)
}

fun formatScheduleJst(millis: Long): String {
    val sdf = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.JAPAN).apply {
        timeZone = JST_TIME_ZONE
    }
    return sdf.format(Date(millis))
}

fun formatScheduleShortJst(millis: Long): String {
    val sdf = SimpleDateFormat("MM/dd HH:mm", Locale.JAPAN).apply {
        timeZone = JST_TIME_ZONE
    }
    return sdf.format(Date(millis))
}

fun formatJstDateLabel(millis: Long): String {
    val sdf = SimpleDateFormat("yyyy/MM/dd(E)", Locale.JAPAN).apply {
        timeZone = JST_TIME_ZONE
    }
    return sdf.format(Date(millis))
}

fun formatJstTimeLabel(millis: Long): String {
    val sdf = SimpleDateFormat("HH:mm", Locale.JAPAN).apply {
        timeZone = JST_TIME_ZONE
    }
    return sdf.format(Date(millis))
}
