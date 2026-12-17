package com.example.ui.screens.game

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.model.GameSession
import com.example.domain.model.GameStatus
import com.example.domain.model.MissionItem
import com.example.domain.model.PlayerRole
import com.example.domain.model.RewardItem
import com.example.domain.model.RewardStatus
import com.example.domain.model.RewardType
import com.example.ui.components.formatClockTime
import com.example.ui.components.formatCountdown
import com.example.ui.theme.StatusOnlineGreen
import com.example.ui.theme.TacticalAmber
import com.example.ui.theme.TransitTeal

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MissionsAndRewardsSheet(
    session: GameSession,
    nowMillis: Long,
    isBusy: Boolean,
    isOffline: Boolean,
    initialTab: Int = 0, // 0 = ミッション, 1 = 報酬
    onDismiss: () -> Unit,
    onIssueNextMission: () -> Unit,
    onRequestMissionReport: (MissionItem) -> Unit,
    onRequestUseReward: (RewardItem) -> Unit,
) {
    val me = session.currentUser
    val isOni = me?.role == PlayerRole.ONI
    val myTeamId = me?.teamId
    val isActiveSurvivingRunner = !isOni && me?.isCaptured != true && session.status == GameStatus.ACTIVE

    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 1)) }
    // null = すべて（自チーム優先ソート）
    var selectedTeamFilter by remember(session.id) { mutableStateOf<String?>(null) }

    val ownActiveMissions = remember(session.activeMissions, myTeamId) {
        if (myTeamId != null) session.activeMissionsForTeam(myTeamId) else session.activeMissions
    }
    val myAvailableRewardsCount = remember(session.earnedRewards, myTeamId) {
        if (myTeamId != null) {
            session.rewardsForTeam(myTeamId).count { it.remainingUses > 0 }
        } else {
            session.earnedRewards.count { it.remainingUses > 0 }
        }
    }

    val sortByOwnTeamFirst: (String?) -> Int = { teamId ->
        if (myTeamId != null && teamId == myTeamId) 0 else 1
    }

    val filteredActiveMissions = remember(session.activeMissions, selectedTeamFilter, myTeamId) {
        session.activeMissions
            .filter { selectedTeamFilter == null || it.teamId == selectedTeamFilter }
            .sortedWith(compareBy<MissionItem> { sortByOwnTeamFirst(it.teamId) }.thenBy { it.teamName ?: "" }.thenByDescending { it.issuedAtMillis })
    }
    val filteredCompletedMissions = remember(session.completedMissions, selectedTeamFilter, myTeamId) {
        session.completedMissions
            .filter { selectedTeamFilter == null || it.teamId == selectedTeamFilter }
            .sortedWith(compareBy<MissionItem> { sortByOwnTeamFirst(it.teamId) }.thenByDescending { it.completedAtMillis ?: 0L })
    }
    val filteredRewards = remember(session.earnedRewards, selectedTeamFilter, myTeamId, nowMillis) {
        session.earnedRewards
            .filter { selectedTeamFilter == null || it.teamId == selectedTeamFilter }
            .sortedWith(
                compareBy<RewardItem> { sortByOwnTeamFirst(it.teamId) }
                    .thenBy {
                        when (it.effectiveStatus(nowMillis)) {
                            RewardStatus.AVAILABLE -> 0
                            RewardStatus.ACTIVE_EFFECT -> 1
                            RewardStatus.EXHAUSTED -> 2
                        }
                    }
                    .thenByDescending { it.grantedAtMillis }
            )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        contentWindowInsets = { WindowInsets(0) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            Text(
                text = "ミッション・報酬（全チーム状況）",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )

            TabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("ミッション (${filteredActiveMissions.size}/${filteredCompletedMissions.size})") },
                    modifier = Modifier.testTag("mission_sheet_tab_missions"),
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = {
                        val label = if (!isOni) "報酬 (使用可 $myAvailableRewardsCount)" else "報酬 (${filteredRewards.size})"
                        Text(label)
                    },
                    modifier = Modifier.testTag("mission_sheet_tab_rewards"),
                )
            }

            if (session.runnerTeams.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = selectedTeamFilter == null,
                        onClick = { selectedTeamFilter = null },
                        label = { Text("すべて") },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("mission_filter_all_teams"),
                    )
                    session.runnerTeams.forEach { team ->
                        val isOwn = team.teamId == myTeamId
                        FilterChip(
                            selected = selectedTeamFilter == team.teamId,
                            onClick = { selectedTeamFilter = team.teamId },
                            label = {
                                Text(
                                    buildString {
                                        append(team.teamName)
                                        if (isOwn) append("（自チーム）")
                                        if (team.isCaptured) append("・捕獲済")
                                    }
                                )
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("mission_filter_team_${team.teamId}"),
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (selectedTab == 0) {
                    if (isActiveSurvivingRunner && session.rules.missionRule.missionsEnabled) {
                        item {
                            val maxConcurrent = session.rules.missionRule.maxConcurrentMissions
                            val atConcurrentLimit = ownActiveMissions.size >= maxConcurrent
                            val poolExhausted = session.availableMissionPool.isEmpty() && session.missionTemplates.isEmpty()
                            val canIssue = !atConcurrentLimit && !poolExhausted && !isBusy && !isOffline

                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                OutlinedButton(
                                    onClick = onIssueNextMission,
                                    enabled = canIssue,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("issue_next_mission_button"),
                                    shape = RoundedCornerShape(12.dp),
                                ) {
                                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("新しいミッションを引く（自チーム用）")
                                }
                                if (atConcurrentLimit) {
                                    Text(
                                        text = "同時進行上限（最大${maxConcurrent}件）に達しています。達成報告後に次を引けます。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    } else if (!session.rules.missionRule.missionsEnabled) {
                        item {
                            Text(
                                text = "このゲームではミッション機能は無効に設定されています。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    item {
                        Text(
                            text = "進行中のミッション (${filteredActiveMissions.size}件)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    if (filteredActiveMissions.isEmpty()) {
                        item {
                            Text(
                                text = "進行中のミッションはありません。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        items(filteredActiveMissions, key = { it.id }) { mission ->
                            val belongsToMyTeam = mission.teamId == null || mission.teamId == myTeamId
                            val canReport = isActiveSurvivingRunner && belongsToMyTeam && !mission.isCompleted && !isBusy && !isOffline
                            MissionStatusCard(
                                mission = mission,
                                isOwnTeam = myTeamId != null && mission.teamId == myTeamId,
                                rewardsEnabled = session.rules.missionRule.rewardsEnabled,
                                canReport = canReport,
                                onReport = { onRequestMissionReport(mission) },
                            )
                        }
                    }

                    item {
                        HorizontalDivider()
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "達成済みミッション (${filteredCompletedMissions.size}件)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    if (filteredCompletedMissions.isEmpty()) {
                        item {
                            Text(
                                text = "まだ達成されたミッションはありません。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        items(filteredCompletedMissions, key = { it.id }) { mission ->
                            MissionStatusCard(
                                mission = mission,
                                isOwnTeam = myTeamId != null && mission.teamId == myTeamId,
                                rewardsEnabled = session.rules.missionRule.rewardsEnabled,
                                canReport = false,
                                onReport = {},
                            )
                        }
                    }
                } else {
                    if (myTeamId != null && !isOni) {
                        val activeEffects = buildList {
                            session.activeEffectUntilMillisForTeam(myTeamId, RewardType.SKIP_NEXT_LOCATION_PUBLISH, nowMillis)?.let {
                                add("位置公開スキップ有効（次回公開免除）")
                            }
                            session.activeEffectUntilMillisForTeam(myTeamId, RewardType.DELAY_NEXT_PUBLISH_10M, nowMillis)?.let {
                                add("位置公開10分延期（予定 ${formatClockTime(it)} 頃）")
                            }
                            session.activeEffectUntilMillisForTeam(myTeamId, RewardType.GRACE_PERIOD_15M, nowMillis)?.let {
                                add("ステルス猶予中（残り ${formatCountdown(it - nowMillis)}）")
                            }
                            session.effectiveOniRevealedUntilMillis(myTeamId)?.takeIf { it > nowMillis }?.let {
                                add("鬼レーダー探知中（残り ${formatCountdown(it - nowMillis)}）")
                            }
                            if (session.hasUsedTransitLimitOverrideForTeam(myTeamId)) {
                                add("連続乗車制限解除を使用済み（合意ルール）")
                            }
                        }
                        if (activeEffects.isNotEmpty()) {
                            item {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = TransitTeal.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, TransitTeal.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = "自チームで発動中・適用済みの効果",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = TransitTeal,
                                        )
                                        activeEffects.forEach { line ->
                                            Text("• $line", style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (filteredRewards.isEmpty()) {
                        item {
                            Text(
                                text = "獲得済みの報酬はまだありません。ミッションを達成すると対象チームへ報酬が付与されます。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        items(filteredRewards, key = { it.id }) { reward ->
                            val belongsToMyTeam = reward.teamId == null || reward.teamId == myTeamId
                            val canUse = isActiveSurvivingRunner &&
                                belongsToMyTeam &&
                                reward.remainingUses > 0 &&
                                !isBusy &&
                                !isOffline
                            TeamRewardCard(
                                reward = reward,
                                isOwnTeam = myTeamId != null && reward.teamId == myTeamId,
                                nowMillis = nowMillis,
                                canUse = canUse,
                                onUseClick = { onRequestUseReward(reward) },
                            )
                        }
                    }
                }

                item { Spacer(Modifier.height(20.dp)) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MissionStatusCard(
    mission: MissionItem,
    isOwnTeam: Boolean,
    rewardsEnabled: Boolean,
    canReport: Boolean,
    onReport: () -> Unit,
) {
    val isDone = mission.isCompleted
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isDone) {
                StatusOnlineGreen.copy(alpha = 0.08f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            },
        ),
        border = if (isOwnTeam && !isDone) BorderStroke(1.dp, TacticalAmber.copy(alpha = 0.6f)) else null,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isOwnTeam) TacticalAmber.copy(alpha = 0.18f) else MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        text = buildString {
                            append(mission.teamName ?: "逃走者")
                            if (isOwnTeam) append("（自チーム）")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (isOwnTeam) TacticalAmber else MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isDone) StatusOnlineGreen.copy(alpha = 0.18f) else TransitTeal.copy(alpha = 0.16f),
                ) {
                    Text(
                        text = if (isDone) "達成済み" else "進行中",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (isDone) StatusOnlineGreen else TransitTeal,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        text = "${mission.type.labelJa} • ${mission.targetStationName}駅",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }

            Text(mission.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(mission.description, style = MaterialTheme.typography.bodySmall)

            if (isDone) {
                val completer = mission.completedByPlayerName ?: "チームメンバー"
                val completedAt = mission.completedAtMillis?.let(::formatClockTime) ?: "--:--"
                Text(
                    text = "達成報告: $completer（$completedAt）" +
                        if (rewardsEnabled) " • 報酬付与: ${mission.rewardType.titleJa}" else "",
                    style = MaterialTheme.typography.labelMedium,
                    color = StatusOnlineGreen,
                    fontWeight = FontWeight.SemiBold,
                )
            } else {
                Text(
                    text = "期限 ${formatClockTime(mission.deadlineMillis)}" +
                        if (rewardsEnabled) " • 報酬: ${mission.rewardType.titleJa}" else "",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }

            if (canReport) {
                Button(
                    onClick = onReport,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("mission_report_button_${mission.id}"),
                    colors = ButtonDefaults.buttonColors(containerColor = TransitTeal, contentColor = Color.White),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("達成報告をする")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TeamRewardCard(
    reward: RewardItem,
    isOwnTeam: Boolean,
    nowMillis: Long,
    canUse: Boolean,
    onUseClick: () -> Unit,
) {
    val effectiveStatus = reward.effectiveStatus(nowMillis)
    val statusColor = when (effectiveStatus) {
        RewardStatus.AVAILABLE -> TacticalAmber
        RewardStatus.ACTIVE_EFFECT -> TransitTeal
        RewardStatus.EXHAUSTED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusLabel = when {
        effectiveStatus == RewardStatus.ACTIVE_EFFECT && reward.effectUntilMillis != null ->
            "効果発動中（残り ${formatCountdown(reward.effectUntilMillis - nowMillis)}）"
        else -> effectiveStatus.labelJa
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isOwnTeam) TacticalAmber.copy(alpha = 0.18f) else MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        text = buildString {
                            append(reward.teamName ?: "逃走者チーム")
                            if (isOwnTeam) append("（自チーム）")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (isOwnTeam) TacticalAmber else MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = statusColor.copy(alpha = 0.16f),
                ) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Filled.CardGiftcard, contentDescription = null, tint = TacticalAmber, modifier = Modifier.size(18.dp))
                        Text(reward.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    }
                    Text(reward.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = "獲得元: ${reward.sourceMissionTitle} • 残り ${reward.remainingUses}/${reward.maxUses}回",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    if (reward.lastUsedAtMillis != null) {
                        Text(
                            text = "使用記録: ${reward.lastUsedByPlayerName ?: "メンバー"}（${formatClockTime(reward.lastUsedAtMillis)}）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (reward.type == RewardType.LIFT_TRANSIT_LIMIT_ONCE) {
                        Text(
                            text = "※ 駅数制限解除は合意ルールとして運用します（GPS等での自動乗降判定は行いません）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Button(
                    onClick = onUseClick,
                    enabled = canUse,
                    colors = ButtonDefaults.buttonColors(containerColor = TacticalAmber, contentColor = Color.White),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("use_reward_button_${reward.id}"),
                ) {
                    Text(
                        when {
                            reward.remainingUses > 0 -> "使用する"
                            else -> "使用済み"
                        }
                    )
                }
            }
        }
    }
}
