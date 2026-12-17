package com.example.ui.screens.result

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.repository.GameRepository
import com.example.domain.model.GameSession
import com.example.domain.model.PlayerRole
import com.example.domain.model.WinnerSide
import com.example.domain.model.victoryMessage
import com.example.ui.components.RoleBadge
import com.example.ui.components.formatClockTime
import com.example.ui.components.formatDateTime
import com.example.ui.components.formatDurationMinutes
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.OniRed
import com.example.ui.theme.TacticalAmberBright
import com.example.ui.theme.TransitTeal
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GameResultScreen(
    gameId: String,
    gameRepository: GameRepository,
    onOpenRoutePlayback: (String) -> Unit,
    onReturnHome: () -> Unit,
) {
    val loadPair by remember(gameId, gameRepository) {
        gameRepository.observeGameById(gameId)
            .map<GameSession?, Pair<Boolean, GameSession?>> { false to it }
            .onStart { emit(true to null) }
    }.collectAsStateWithLifecycle(initialValue = true to null)

    val isLoading = loadPair.first
    val session = loadPair.second

    Scaffold(
        topBar = { TopAppBar(title = { Text("ゲーム結果") }) }
    ) { innerPadding ->
        if (isLoading) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text("ゲーム結果を読み込み中...")
            }
            return@Scaffold
        }

        val game = session
        if (game == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("結果データが見つかりません")
                Spacer(Modifier.height(12.dp))
                Button(onClick = onReturnHome) { Text("ホームへ戻る") }
            }
            return@Scaffold
        }

        val endMillis = game.actualEndTimeMillis ?: game.endTimeMillis

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = DeepNavy),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.EmojiEvents, contentDescription = null, tint = TacticalAmberBright)
                            Text(
                                text = game.victoryMessage(),
                                style = MaterialTheme.typography.headlineMedium,
                                color = TacticalAmberBright,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.testTag("result_victory_message"),
                            )
                        }
                        Text(game.title, style = MaterialTheme.typography.titleLarge, color = Color.White)
                        Text(
                            text = "${formatDateTime(game.startTimeMillis)} 〜 ${formatClockTime(endMillis)}（${formatDurationMinutes(game.startTimeMillis, endMillis)}）",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFCBD5E1),
                        )
                        Text(
                            text = "最終残存逃走者: ${game.activeRunners.size}名（${game.activeRunnerTeams.size}チーム）",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (game.winnerSide == WinnerSide.ONI) OniRed else Color(0xFF5EEAD4),
                        )
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = { onOpenRoutePlayback(game.id) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .testTag("result_open_playback_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = TransitTeal, contentColor = Color.White),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(Icons.Filled.Route, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("移動経路を再生")
                    }
                    OutlinedButton(
                        onClick = onReturnHome,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .testTag("result_return_home_button"),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(Icons.Filled.Home, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("ホームへ")
                    }
                }
            }

            item {
                Text("参加者・チーム捕獲結果", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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
                        Text(
                            text = if (p.isCaptured && p.capturedAtMillis != null) {
                                "チーム捕獲: ${formatClockTime(p.capturedAtMillis)}"
                            } else if (p.role == PlayerRole.RUNNER) {
                                "最後まで逃げ切り"
                            } else {
                                "鬼として参加"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    RoleBadge(role = p.role, isCaptured = p.isCaptured)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            }

            if (game.completedMissions.isNotEmpty()) {
                item {
                    Text("達成ミッション (${game.completedMissions.size}件)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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
                            Text(
                                text = m.title,
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = m.completedAtMillis?.let(::formatClockTime) ?: "",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        Text(
                            text = listOfNotNull(
                                m.teamName,
                                m.completedByPlayerName?.let { "達成: $it" },
                                if (game.rules.missionRule.rewardsEnabled) "報酬: ${m.rewardType.titleJa}" else null,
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
                    Text("獲得・使用報酬 (${game.earnedRewards.size}件)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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
}
