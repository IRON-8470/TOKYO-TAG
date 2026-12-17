package com.example.ui.screens.history

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.GameEventType
import com.example.domain.model.victoryMessage
import com.example.ui.components.RoleBadge
import com.example.ui.components.TokyoTacticalMapCanvas
import com.example.ui.components.formatClockTime
import com.example.ui.components.formatDateTime
import com.example.ui.components.formatDurationMinutes
import com.example.ui.theme.MonoFontFamily
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GameDetailScreen(
    gameId: String,
    viewModel: HistoryViewModel,
    onBack: () -> Unit,
) {
    val detailState by viewModel.observeDetail(gameId).collectAsStateWithLifecycle(initialValue = GameDetailUiState())
    val game = detailState.session

    var selectedTab by remember { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(false) }
    var playbackProgress by remember { mutableFloatStateOf(0.45f) }
    var speedMultiplier by remember { mutableIntStateOf(2) }

    LaunchedEffect(isPlaying, speedMultiplier) {
        while (isPlaying) {
            delay(120L)
            val next = playbackProgress + 0.012f * speedMultiplier
            if (next >= 1f) {
                playbackProgress = 1f
                isPlaying = false
            } else {
                playbackProgress = next
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(game?.title ?: "ゲーム詳細", maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("detail_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る")
                    }
                },
            )
        }
    ) { innerPadding ->
        if (detailState.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator()
                    Text("ゲーム詳細を読み込み中...")
                }
            }
            return@Scaffold
        }

        if (game == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("ゲーム詳細が見つかりません")
            }
            return@Scaffold
        }

        val endMillis = game.actualEndTimeMillis ?: game.endTimeMillis
        val playerColorMap = remember(game.participants) {
            game.participants.associate { it.id to Color(it.routeColorHex) }
        }
        val consentedPlayerIds = remember(game.participants, detailState.shareOwnRouteEnabled) {
            game.participants.filter { p ->
                if (p.id == game.currentUserId) detailState.shareOwnRouteEnabled else p.gpsConsentGranted
            }.map { it.id }.toSet()
        }
        val logsByPlayer = remember(detailState.routeLogs, consentedPlayerIds) {
            detailState.routeLogs
                .filter { it.gpsConsentGranted && it.playerId in consentedPlayerIds }
                .groupBy { it.playerId }
        }
        val totalVisiblePoints = logsByPlayer.values.sumOf { it.size }

        val currentPlaybackTs = game.startTimeMillis + ((endMillis - game.startTimeMillis) * playbackProgress).toLong()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            TabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("移動経路再生") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("結果・参加者") })
                Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("イベント") })
            }

            when (selectedTab) {
                0 -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item {
                            TokyoTacticalMapCanvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(300.dp),
                                playbackLogsByPlayer = logsByPlayer,
                                playbackProgress = playbackProgress,
                                playbackEvents = game.events.filter {
                                    it.type == GameEventType.PLAYER_CAPTURED || it.type == GameEventType.MISSION_COMPLETED
                                },
                                playerColors = playerColorMap,
                            )
                        }

                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(18.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "再生時刻 ${formatClockTime(currentPlaybackTs)}",
                                            fontFamily = MonoFontFamily,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            IconButton(onClick = {
                                                isPlaying = false
                                                playbackProgress = 0f
                                            }) {
                                                Icon(Icons.Filled.Replay, contentDescription = "最初から")
                                            }
                                            FilledIconButton(
                                                onClick = {
                                                    if (playbackProgress >= 1f) playbackProgress = 0f
                                                    isPlaying = !isPlaying
                                                },
                                                modifier = Modifier.testTag("playback_play_pause_button"),
                                            ) {
                                                Icon(
                                                    if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                                    contentDescription = if (isPlaying) "一時停止" else "再生",
                                                )
                                            }
                                        }
                                    }

                                    Slider(
                                        value = playbackProgress,
                                        onValueChange = {
                                            isPlaying = false
                                            playbackProgress = it
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text("再生速度", style = MaterialTheme.typography.labelLarge)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            listOf(1, 2, 5, 10).forEach { spd ->
                                                FilterChip(
                                                    selected = speedMultiplier == spd,
                                                    onClick = { speedMultiplier = spd },
                                                    label = { Text("${spd}x") },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        item {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = if (totalVisiblePoints > 0) {
                                        "記録GPSポイント ${totalVisiblePoints}件 • 表示対象 ${logsByPlayer.size}名 • イベント ${game.events.size}件"
                                    } else {
                                        "同意済みの記録GPSポイントがまだありません（${game.events.size}件のイベント表示中）"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        }

                        item {
                            Text("プレイヤー経路・同意状況", style = MaterialTheme.typography.titleMedium)
                        }
                        items(game.participants, key = { it.id }) { p ->
                            val isVisible = p.id in consentedPlayerIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(if (isVisible) Color(p.routeColorHex) else Color.Gray)
                                    )
                                    Text(p.name, style = MaterialTheme.typography.bodyMedium)
                                }
                                Text(
                                    text = if (isVisible) "表示中" else "未同意のため非表示",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                1 -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(game.victoryMessage(), style = MaterialTheme.typography.titleLarge)
                                    Text(
                                        text = "${formatDateTime(game.startTimeMillis)} 〜 ${formatClockTime(endMillis)}（${formatDurationMinutes(game.startTimeMillis, endMillis)}）",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                        }
                        items(game.participants, key = { it.id }) { p ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp),
                                ) {
                                    Text(p.name, style = MaterialTheme.typography.titleSmall)
                                    p.capturedAtMillis?.let {
                                        Text("チーム捕獲: ${formatClockTime(it)}", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                RoleBadge(role = p.role, isCaptured = p.isCaptured)
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                        }

                        if (game.completedMissions.isNotEmpty()) {
                            item {
                                Text(
                                    text = "達成ミッション (${game.completedMissions.size}件)",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                            items(game.completedMissions, key = { it.id }) { m ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(m.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                        Text(m.completedAtMillis?.let(::formatClockTime) ?: "", style = MaterialTheme.typography.labelSmall)
                                    }
                                    Text(
                                        text = listOfNotNull(
                                            m.teamName,
                                            m.completedByPlayerName?.let { "達成: $it" },
                                            "報酬: ${m.rewardType.titleJa}",
                                        ).joinToString(" • "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                            }
                        }

                        if (game.earnedRewards.isNotEmpty()) {
                            item {
                                Text(
                                    text = "獲得・使用報酬 (${game.earnedRewards.size}件)",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                            items(game.earnedRewards, key = { it.id }) { r ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(r.title, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            text = listOfNotNull(
                                                r.teamName,
                                                "獲得: ${r.sourceMissionTitle}",
                                                r.lastUsedByPlayerName?.let { "使用: $it" },
                                            ).joinToString(" • "),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Text(
                                        text = if (r.remainingUses > 0) "未使用" else "使用済み",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                            }
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(game.events, key = { it.id }) { ev ->
                            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(ev.title, style = MaterialTheme.typography.titleSmall)
                                    Text(formatClockTime(ev.timestampMillis), style = MaterialTheme.typography.labelSmall)
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(ev.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                        }
                    }
                }
            }
        }
    }
}
