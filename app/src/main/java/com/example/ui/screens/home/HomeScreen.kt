package com.example.ui.screens.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.domain.model.AppPlayMode
import com.example.domain.model.PlayerRole
import com.example.ui.components.RoleBadge
import com.example.ui.components.SyncStatusPill
import com.example.ui.components.formatCountdown
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.TacticalAmber
import com.example.ui.theme.TacticalAmberBright
import com.example.ui.theme.TransitTeal
import com.example.ui.theme.TransitTealLight
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onCreateGame: () -> Unit,
    onJoinGame: () -> Unit,
    onResumeActiveGame: (String) -> Unit,
    onOpenLobby: (String) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenGameDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showModeDialog by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshOnResume()
    }

    LaunchedEffect(state.activeGame?.id) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(1000L)
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // 1. クリーンで洗練されたブランドヘッダー（ライト／ダーク両対応）
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        // トランジット・ループをモチーフにしたミニマルエンブレム
                        Surface(
                            modifier = Modifier.size(44.dp),
                            shape = RoundedCornerShape(13.dp),
                            color = DeepNavy,
                            shadowElevation = 2.dp,
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val c = Offset(size.width / 2f, size.height / 2f)
                                drawCircle(
                                    color = TransitTealLight,
                                    radius = size.minDimension * 0.27f,
                                    center = c,
                                    style = Stroke(width = 2.6.dp.toPx()),
                                )
                                drawCircle(
                                    color = TacticalAmberBright,
                                    radius = 3.2.dp.toPx(),
                                    center = Offset(
                                        x = c.x + size.minDimension * 0.19f,
                                        y = c.y - size.minDimension * 0.19f,
                                    ),
                                )
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "TOKYO TAG",
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "都内の交通網で楽しむリアル鬼ごっこ",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    SyncStatusPill(
                        syncState = state.syncState,
                        unsyncedCount = state.unsyncedLogCount,
                        onClick = { showModeDialog = true },
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f))
            }
        }

        // 1.5 オンラインモード未サインイン／同期エラー導線（エラー時もローカルへ自動切替しない）
        if (state.playMode == AppPlayMode.ONLINE_FIREBASE && (!state.isSignedIn || state.onlineErrorMessage != null || state.authErrorMessage != null)) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (!state.isSignedIn) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.errorContainer
                        }
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!state.isSignedIn) {
                            Text(
                                text = "オンラインマルチプレイの準備",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = state.authErrorMessage
                                    ?: "複数端末で待機室を共有するにはGoogleアカウントでサインインしてください。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Button(
                                    onClick = { viewModel.signInWithGoogle(context) },
                                    enabled = !state.authBusy,
                                    modifier = Modifier.testTag("home_google_signin_button"),
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (state.authBusy) "サインイン中..." else "Googleでサインイン")
                                }
                                TextButton(onClick = { showModeDialog = true }) {
                                    Text("モード切替")
                                }
                            }
                        } else {
                            val errText = state.authErrorMessage ?: state.onlineErrorMessage ?: "オンライン同期エラー"
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    Icons.Filled.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = errText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            TextButton(
                                onClick = {
                                    viewModel.clearAuthError()
                                    viewModel.retryOnlineSync()
                                },
                                modifier = Modifier.testTag("home_retry_sync_button"),
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("再試行")
                            }
                        }
                    }
                }
            }
        }

        // 2. 最重要メイン操作（ゲームを作成 / ゲームに参加）
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "プレイを始める",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HomePrimaryActionButton(
                        title = "ゲームを作成",
                        subtitle = "ルール設定・招待",
                        icon = Icons.Filled.AddCircle,
                        containerColor = DeepNavy,
                        accentColor = TacticalAmberBright,
                        onClick = onCreateGame,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("create_game_button"),
                    )
                    HomePrimaryActionButton(
                        title = "ゲームに参加",
                        subtitle = "コード / QR読取",
                        icon = Icons.Filled.QrCodeScanner,
                        containerColor = TransitTeal,
                        accentColor = Color.White,
                        onClick = onJoinGame,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("join_game_button"),
                    )
                }
            }
        }

        // 3. 参加中のゲームへの復帰導線
        state.activeGame?.let { active ->
            item {
                val remaining = (active.endTimeMillis - nowMillis).coerceAtLeast(0L)
                val me = active.currentUser
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("active_game_card"),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "参加中のゲーム",
                                style = MaterialTheme.typography.labelLarge,
                                color = TacticalAmber,
                            )
                            if (me != null) RoleBadge(role = me.role, isCaptured = me.isCaptured)
                        }

                        Text(
                            text = active.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )

                        val pendingCaptureTeam = if (me?.role == PlayerRole.RUNNER) {
                            active.pendingCaptureRequestForCurrentUserTeam
                        } else null
                        if (pendingCaptureTeam != null) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.errorContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "⚠ 確保確認が届いています（タップして回答してください）",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "残り ${formatCountdown(remaining)}",
                                fontFamily = MonoFontFamily,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                            )
                            Text(
                                text = "逃走者チーム残 ${active.activeRunnerTeams.size}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        Button(
                            onClick = { onResumeActiveGame(active.id) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("resume_active_game_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = TacticalAmber,
                                contentColor = Color.White,
                            ),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (pendingCaptureTeam != null) "確保確認に回答する" else "ゲーム画面へ戻る",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    }
                }
            }
        }

        state.lobbyGame?.let { lobby ->
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onOpenLobby(lobby.id) },
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "待機ルーム（コード: ${lobby.inviteCode}）",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Text(
                                text = lobby.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = "待機ルームへ",
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }
        }

        // 4. ゲーム履歴へのシンプルな導線
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        val recent = state.recentPastGame
                        if (recent != null) onOpenGameDetail(recent.id) else onOpenHistory()
                    }
                    .testTag("recent_past_game_card"),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.History,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(26.dp),
                        )
                        Column {
                            Text(
                                text = "ゲーム履歴（${state.pastGameCount}件）",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = state.recentPastGame?.title ?: "過去の記録と移動経路を確認",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = onOpenHistory,
                        modifier = Modifier.testTag("home_view_all_history_button"),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("一覧")
                    }
                }
            }
        }

        // 5. フッター（バージョン・接続モード）
        item {
            val modeText = if (state.playMode == AppPlayMode.ONLINE_FIREBASE) {
                if (state.isSignedIn) "オンラインモード（Firebase接続済み）" else "オンラインモード（未サインイン）"
            } else {
                "ローカル仮データモード（オフライン検証用）"
            }
            Text(
                text = "TOKYO TAG v${BuildConfig.VERSION_NAME} • $modeText",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }

    if (showModeDialog) {
        AlertDialog(
            onDismissRequest = { showModeDialog = false },
            title = { Text("動作モードの切り替え") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "オンラインモードとローカル仮データモードを切り替えます（データは混在しません）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    AppPlayMode.entries.forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    viewModel.switchPlayMode(mode)
                                    showModeDialog = false
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = state.playMode == mode,
                                onClick = {
                                    viewModel.switchPlayMode(mode)
                                    showModeDialog = false
                                },
                            )
                            Spacer(Modifier.width(6.dp))
                            Column {
                                Text(mode.labelJa, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = mode.descriptionJa,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showModeDialog = false }) { Text("閉じる") }
            },
        )
    }
}

@Composable
private fun HomePrimaryActionButton(
    title: String,
    subtitle: String,
    icon: ImageVector,
    containerColor: Color,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .height(124.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick),
        color = containerColor,
        shadowElevation = 3.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = accentColor,
                modifier = Modifier.size(30.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.82f),
                )
            }
        }
    }
}
