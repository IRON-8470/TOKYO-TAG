package com.example.domain.model

data class TeamFormationValidation(
    val isValid: Boolean,
    val issues: List<String>,
    val totalParticipants: Int,
    val unassignedCount: Int,
    val oniTeamCount: Int,
    val runnerTeamCount: Int,
    val duplicateMemberIds: Set<String> = emptySet(),
    val emptyTeamNames: List<String> = emptyList(),
)

/**
 * 同一役割内で重複しない自動チーム名を生成する。
 */
fun defaultRoleTeamName(
    role: PlayerRole,
    existingNames: Collection<String>,
    preferredStartIndex: Int = 1,
): String {
    val prefix = if (role == PlayerRole.ONI) "鬼チーム" else "逃走者チーム"
    val used = existingNames.map { it.trim() }.toSet()
    var index = preferredStartIndex.coerceAtLeast(1)
    while ("$prefix$index" in used) {
        index++
    }
    return "$prefix$index".take(40)
}

/**
 * ゲーム開始前のチーム編成・開始条件をすべて検証し、不足条件を一覧で返す。
 */
fun validateTeamFormation(session: GameSession): TeamFormationValidation =
    validateTeamFormation(
        participants = session.participants,
        teams = session.teams,
    )

fun validateTeamFormation(
    participants: List<PlayerParticipant>,
    teams: List<GameTeam>,
): TeamFormationValidation {
    val issues = mutableListOf<String>()
    val participantIds = participants.map { it.id }.toSet()

    if (participants.size < MIN_PLAYERS) {
        issues += "参加者が2人未満です（鬼1人・逃走者1人以上の計2人以上が必要）"
    }

    val seenMemberIds = mutableSetOf<String>()
    val duplicateIds = mutableSetOf<String>()
    val emptyTeams = mutableListOf<String>()

    teams.forEach { team ->
        val validMembers = team.memberIds.filter { it in participantIds }
        if (validMembers.isEmpty()) {
            emptyTeams += team.teamName
        }
        validMembers.forEach { uid ->
            if (!seenMemberIds.add(uid)) {
                duplicateIds += uid
            }
        }
    }

    if (duplicateIds.isNotEmpty()) {
        issues += "同じ参加者が複数チームに重複して所属しています"
    }

    if (emptyTeams.isNotEmpty()) {
        issues += "メンバーが0人のチームがあります（${emptyTeams.joinToString("・")}）"
    }

    val unassignedCount = participants.count { it.id !in seenMemberIds }
    if (unassignedCount > 0) {
        issues += "未所属の参加者が${unassignedCount}人います"
    }

    val oniTeamsWithMembers = teams.filter { team ->
        team.role == PlayerRole.ONI && team.memberIds.any { it in participantIds }
    }
    val runnerTeamsWithMembers = teams.filter { team ->
        team.role == PlayerRole.RUNNER && team.memberIds.any { it in participantIds }
    }

    if (oniTeamsWithMembers.isEmpty()) {
        issues += "鬼チームがまだ作成されていません"
    }
    if (runnerTeamsWithMembers.isEmpty()) {
        issues += "逃走者チームがまだ作成されていません"
    }

    return TeamFormationValidation(
        isValid = issues.isEmpty(),
        issues = issues,
        totalParticipants = participants.size,
        unassignedCount = unassignedCount,
        oniTeamCount = oniTeamsWithMembers.size,
        runnerTeamCount = runnerTeamsWithMembers.size,
        duplicateMemberIds = duplicateIds,
        emptyTeamNames = emptyTeams,
    )
}

/**
 * 参加者を指定された鬼チーム数・逃走者チーム数へランダムかつ均等に編成する。
 * 各チーム最低1名が確保されるよう、チーム合計数は参加人数以下に収める必要がある。
 */
fun buildRandomTeamsBalanced(
    participants: List<PlayerParticipant>,
    oniTeamCount: Int,
    runnerTeamCount: Int,
    gameId: String = "",
    resetReadyOnChange: Boolean = true,
): Result<Pair<List<PlayerParticipant>, List<GameTeam>>> {
    if (participants.size < MIN_PLAYERS) {
        return Result.failure(IllegalStateException("ランダム編成を行うには参加者が最低2人必要です（現在${participants.size}人）。"))
    }
    if (oniTeamCount < 1 || runnerTeamCount < 1) {
        return Result.failure(IllegalStateException("鬼チーム数・逃走者チーム数はそれぞれ1以上を指定してください。"))
    }
    val totalTeams = oniTeamCount + runnerTeamCount
    if (totalTeams > participants.size) {
        return Result.failure(
            IllegalStateException(
                "参加人数（${participants.size}人）に対して指定チーム合計数（${totalTeams}チーム）が多すぎます。各チーム最低1人になるよう調整してください。"
            )
        )
    }

    val shuffled = participants.shuffled()
    val buckets = Array(totalTeams) { mutableListOf<PlayerParticipant>() }

    // まず全チームに必ず1人ずつ配分
    for (i in 0 until totalTeams) {
        buckets[i].add(shuffled[i])
    }
    // 残りの参加者を均等にラウンドロビン配分（鬼・逃走者どちらにも偏りすぎないよう人数が少ないチーム優先）
    val remaining = shuffled.drop(totalTeams)
    remaining.forEach { p ->
        val smallestIdx = buckets.indices.minByOrNull { buckets[it].size } ?: 0
        buckets[smallestIdx].add(p)
    }

    val teams = mutableListOf<GameTeam>()
    val roleAndTeamByUid = mutableMapOf<String, Pair<PlayerRole, String>>()
    val usedOniNames = mutableListOf<String>()
    val usedRunnerNames = mutableListOf<String>()

    for (i in 0 until totalTeams) {
        val role = if (i < oniTeamCount) PlayerRole.ONI else PlayerRole.RUNNER
        val roleIdx = if (role == PlayerRole.ONI) i + 1 else (i - oniTeamCount) + 1
        val teamId = if (role == PlayerRole.ONI) "team_oni_$roleIdx" else "team_runner_$roleIdx"
        val usedNames = if (role == PlayerRole.ONI) usedOniNames else usedRunnerNames
        val teamName = defaultRoleTeamName(role, usedNames, preferredStartIndex = roleIdx)
        usedNames += teamName
        val members = buckets[i].map { it.id }
        teams += GameTeam(
            teamId = teamId,
            gameId = gameId,
            teamName = teamName,
            role = role,
            memberIds = members,
            isCaptured = false,
        )
        members.forEach { uid -> roleAndTeamByUid[uid] = role to teamId }
    }

    val updatedParticipants = participants.map { p ->
        val assigned = roleAndTeamByUid[p.id]
        if (assigned != null) {
            val changed = p.role != assigned.first || p.teamId != assigned.second
            p.copy(
                role = assigned.first,
                teamId = assigned.second,
                isReady = if (resetReadyOnChange && changed) false else p.isReady,
            )
        } else {
            val changed = p.teamId != null
            p.copy(
                teamId = null,
                isReady = if (resetReadyOnChange && changed) false else p.isReady,
            )
        }
    }

    return Result.success(updatedParticipants to teams)
}

/**
 * 手動チーム編成でチームを追加・更新する。
 * - 指定されたメンバーは他チームから自動的に外れる。
 * - メンバーが0人になった既存チームは自動的に削除（そのメンバーは未所属へ戻る）。
 * - 全員の role は所属チームの role と一致し、役割やチームが変わったメンバーは isReady=false にリセット可能。
 */
fun upsertManualTeam(
    participants: List<PlayerParticipant>,
    existingTeams: List<GameTeam>,
    teamId: String?,
    teamName: String,
    role: PlayerRole,
    memberIds: List<String>,
    gameId: String = "",
    resetReadyOnChange: Boolean = true,
): Result<Pair<List<PlayerParticipant>, List<GameTeam>>> {
    val participantIds = participants.map { it.id }.toSet()
    val cleanMembers = memberIds.distinct().filter { it in participantIds }
    if (cleanMembers.isEmpty()) {
        return Result.failure(IllegalStateException("チームには最低1人のメンバーを選択してください。"))
    }

    val otherSameRoleNames = existingTeams
        .filter { it.teamId != teamId && it.role == role }
        .map { it.teamName }

    val resolvedTeamId = teamId?.takeIf { it.isNotBlank() } ?: run {
        val usedIds = existingTeams.map { it.teamId }.toSet()
        val prefix = if (role == PlayerRole.ONI) "team_oni_" else "team_runner_"
        var n = 1
        while ("$prefix$n" in usedIds) n++
        "$prefix$n"
    }

    val resolvedName = teamName.trim().ifBlank {
        defaultRoleTeamName(role, otherSameRoleNames)
    }.take(40)

    if (resolvedName in otherSameRoleNames) {
        return Result.failure(IllegalStateException("同じ役割内でチーム名「$resolvedName」は既に使用されています。別の名前を指定してください。"))
    }

    val selectedSet = cleanMembers.toSet()
    val updatedExisting = existingTeams.mapNotNull { existing ->
        if (existing.teamId == resolvedTeamId) {
            null // 新しい定義で置き換え
        } else {
            val remaining = existing.memberIds.filterNot { it in selectedSet }
            if (remaining.isEmpty()) null else existing.copy(memberIds = remaining)
        }
    }

    val targetTeam = GameTeam(
        teamId = resolvedTeamId,
        gameId = gameId,
        teamName = resolvedName,
        role = role,
        memberIds = cleanMembers,
        isCaptured = false,
    )

    val resultTeams = if (teamId != null && existingTeams.any { it.teamId == teamId }) {
        val insertIdx = existingTeams.indexOfFirst { it.teamId == teamId }.coerceIn(0, updatedExisting.size)
        updatedExisting.toMutableList().apply { add(insertIdx, targetTeam) }
    } else {
        updatedExisting + targetTeam
    }

    return syncParticipantsWithTeams(participants, resultTeams, resetReadyOnChange)
}

/**
 * 指定チームを削除し、所属していたメンバーを「未所属」に戻す。
 */
fun deleteManualTeam(
    participants: List<PlayerParticipant>,
    existingTeams: List<GameTeam>,
    teamId: String,
    resetReadyOnChange: Boolean = true,
): Pair<List<PlayerParticipant>, List<GameTeam>> {
    val remainingTeams = existingTeams.filterNot { it.teamId == teamId }
    return syncParticipantsWithTeams(participants, remainingTeams, resetReadyOnChange).getOrThrow()
}

/**
 * 1名のプレイヤーを別チームへ移動、または未所属（targetTeamId == null）へ戻す。
 * 移動元のチームが空になった場合はそのチームを自動削除する。
 */
fun movePlayerBetweenTeams(
    participants: List<PlayerParticipant>,
    existingTeams: List<GameTeam>,
    playerId: String,
    targetTeamId: String?,
    resetReadyOnChange: Boolean = true,
): Pair<List<PlayerParticipant>, List<GameTeam>> {
    val cleaned = existingTeams.map { t ->
        t.copy(memberIds = t.memberIds.filterNot { it == playerId })
    }.let { list ->
        if (targetTeamId != null) {
            list.map { t ->
                if (t.teamId == targetTeamId) t.copy(memberIds = (t.memberIds + playerId).distinct()) else t
            }
        } else {
            list
        }
    }.filter { it.memberIds.isNotEmpty() }

    return syncParticipantsWithTeams(participants, cleaned, resetReadyOnChange).getOrThrow()
}

data class RunnerTeamPreset(
    val teamId: String,
    val teamName: String,
    val shortLabel: String,
)

const val DEFAULT_ONI_TEAM_ID = "team_oni_1"
const val DEFAULT_ONI_TEAM_NAME = "鬼チーム"

val RUNNER_TEAM_PRESETS: List<RunnerTeamPreset> = listOf(
    RunnerTeamPreset("team_runner_a", "逃走者チームA", "A"),
    RunnerTeamPreset("team_runner_b", "逃走者チームB", "B"),
    RunnerTeamPreset("team_runner_c", "逃走者チームC", "C"),
    RunnerTeamPreset("team_runner_d", "逃走者チームD", "D"),
)

/**
 * 1名のプレイヤーを指定した役割（鬼 / 逃走者）および固定/指定チームへ割り当てる。
 * 移動元のチームが空になった場合はそのチームを自動削除する。
 */
fun assignPlayerToRoleOrTeam(
    participants: List<PlayerParticipant>,
    existingTeams: List<GameTeam>,
    playerId: String,
    role: PlayerRole,
    targetTeamId: String,
    targetTeamName: String,
    gameId: String = "",
    resetReadyOnChange: Boolean = true,
): Pair<List<PlayerParticipant>, List<GameTeam>> {
    val withoutPlayer = existingTeams.mapNotNull { team ->
        val remaining = team.memberIds.filterNot { it == playerId }
        if (remaining.isEmpty()) null else team.copy(memberIds = remaining)
    }

    val existingTarget = withoutPlayer.firstOrNull { it.teamId == targetTeamId }
    val updatedTeams = if (existingTarget != null) {
        withoutPlayer.map { team ->
            if (team.teamId == targetTeamId) {
                team.copy(
                    role = role,
                    teamName = targetTeamName,
                    memberIds = (team.memberIds + playerId).distinct(),
                )
            } else {
                team
            }
        }
    } else {
        withoutPlayer + GameTeam(
            teamId = targetTeamId,
            gameId = gameId,
            teamName = targetTeamName,
            role = role,
            memberIds = listOf(playerId),
            isCaptured = false,
        )
    }

    return syncParticipantsWithTeams(participants, updatedTeams, resetReadyOnChange).getOrThrow()
}

/**
 * 参加者離脱やデータ読み込み時に、既存チームを壊さずに存在しないメンバーだけ除外して整合性を取る。
 */
fun reconcileTeamsPreservingAssignments(
    participants: List<PlayerParticipant>,
    existingTeams: List<GameTeam>,
): Pair<List<PlayerParticipant>, List<GameTeam>> {
    val participantIds = participants.map { it.id }.toSet()
    val seen = mutableSetOf<String>()
    val cleanTeams = existingTeams.mapNotNull { team ->
        val valid = team.memberIds.filter { it in participantIds && seen.add(it) }
        if (valid.isEmpty()) null else team.copy(memberIds = valid)
    }
    return syncParticipantsWithTeams(participants, cleanTeams, resetReadyOnChange = false).getOrThrow()
}

private fun syncParticipantsWithTeams(
    participants: List<PlayerParticipant>,
    teams: List<GameTeam>,
    resetReadyOnChange: Boolean,
): Result<Pair<List<PlayerParticipant>, List<GameTeam>>> {
    val assignmentByUid = mutableMapOf<String, GameTeam>()
    teams.forEach { t ->
        t.memberIds.forEach { uid ->
            assignmentByUid[uid] = t
        }
    }
    val updatedParticipants = participants.map { p ->
        val assignedTeam = assignmentByUid[p.id]
        if (assignedTeam != null) {
            val changed = p.role != assignedTeam.role || p.teamId != assignedTeam.teamId
            p.copy(
                role = assignedTeam.role,
                teamId = assignedTeam.teamId,
                isCaptured = p.isCaptured || assignedTeam.isCaptured,
                capturedAtMillis = p.capturedAtMillis ?: assignedTeam.capturedAtMillis,
                capturedByPlayerId = p.capturedByPlayerId ?: assignedTeam.capturedByPlayerId,
                isReady = if (resetReadyOnChange && changed) false else p.isReady,
            )
        } else {
            val changed = p.teamId != null
            p.copy(
                teamId = null,
                isReady = if (resetReadyOnChange && changed) false else p.isReady,
            )
        }
    }
    return Result.success(updatedParticipants to teams)
}
