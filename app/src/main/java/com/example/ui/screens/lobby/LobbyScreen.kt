package com.example.ui.screens.lobby

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.core.content.ContextCompat
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.TokyoTransitCatalog
import com.example.domain.model.DEFAULT_ONI_TEAM_ID
import com.example.domain.model.DEFAULT_ONI_TEAM_NAME
import com.example.domain.model.GameRuleConfig
import com.example.domain.model.GameSession
import com.example.domain.model.GameStatus
import com.example.domain.model.MAX_CONCURRENT_MISSIONS
import com.example.domain.model.MAX_CONSECUTIVE_STATIONS
import com.example.domain.model.MAX_MISSION_INTERVAL_MINUTES
import com.example.domain.model.MAX_OVERRIDE_USES
import com.example.domain.model.MAX_PLAYERS
import com.example.domain.model.MAX_PUBLISH_INTERVAL_MINUTES
import com.example.domain.model.MIN_CONCURRENT_MISSIONS
import com.example.domain.model.MIN_CONSECUTIVE_STATIONS
import com.example.domain.model.MIN_MISSION_INTERVAL_MINUTES
import com.example.domain.model.MIN_OVERRIDE_USES
import com.example.domain.model.MIN_PLAYERS
import com.example.domain.model.MIN_PUBLISH_INTERVAL_MINUTES
import com.example.domain.model.MissionItem
import com.example.domain.model.PlayerParticipant
import com.example.domain.model.PlayerRole
import com.example.domain.model.RUNNER_TEAM_PRESETS
import com.example.domain.model.TeamFormationMode
import com.example.domain.model.formatDurationBetweenJa
import com.example.domain.model.formatScheduleJst
import com.example.domain.model.validateGameSchedule
import com.example.domain.model.validateTeamFormation
import com.example.ui.components.CustomMissionBuilderDialog
import com.example.ui.components.DateTimeRangePickerSection
import com.example.ui.components.FlexibleNumberInputRow
import com.example.ui.components.MissionTemplateSelectionBlock
import com.example.ui.components.RoleBadge
import com.example.ui.components.formatCountdown
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.OniRed
import com.example.ui.theme.StatusOnlineGreen
import com.example.ui.theme.TacticalAmber
import com.example.ui.theme.TransitTeal
import kotlinx.coroutines.delay
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LobbyScreen(
    viewModel: LobbyViewModel,
    onBack: () -> Unit,
    onLobbyClosed: () -> Unit = onBack,
    onGameStarted: (String) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val session = state.session
    val snackbarHostState = remember { SnackbarHostState() }
    val context = androidx.compose.ui.platform.LocalContext.current

    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var rolePickerTarget by remember { mutableStateOf<PlayerParticipant?>(null) }
    var showDissolveConfirm by remember { mutableStateOf(false) }
    var showLeaveConfirm by remember { mutableStateOf(false) }
    var navigatedToActive by remember { mutableStateOf(false) }

    var hasLocationPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasNotificationPerm by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            } else true
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val fine = result[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarse = result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            result[Manifest.permission.POST_NOTIFICATIONS] == true
        } else true
        hasLocationPerm = fine || coarse
        hasNotificationPerm = notif
    }

    LaunchedEffect(Unit) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(1000L)
        }
    }

    LaunchedEffect(session?.status, session?.id) {
        if (session != null && session.status == GameStatus.ACTIVE && !navigatedToActive) {
            navigatedToActive = true
            onGameStarted(session.id)
        }
    }

    LaunchedEffect(state.statusMessage) {
        state.statusMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearMessages()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("待機ルーム") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("lobby_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る")
                    }
                },
            )
        },
        bottomBar = {
            if (session != null && session.status == GameStatus.WAITING) {
                val me = session.currentUser
                val teamValidation = validateTeamFormation(session)
                val scheduleValidation = validateGameSchedule(session.startTimeMillis, session.endTimeMillis)
                val unreadyCount = if (session.isDemoSession) 0 else session.participants.count { !it.isReady }
                val startRequirements = buildList {
                    if (!scheduleValidation.isValid) {
                        add(scheduleValidation.summaryError ?: "開始・終了日時を確認してください")
                    }
                    addAll(teamValidation.issues)
                    if (unreadyCount > 0) {
                        add("全員の準備完了が必要です（未準備 ${unreadyCount}人）")
                    }
                }
                val canStart = !state.isStarting && !state.isBusy && startRequirements.isEmpty()

                Surface(
                    tonalElevation = 4.dp,
                    shadowElevation = 6.dp,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.errorMessage?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = viewModel::toggleReady,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .testTag("lobby_ready_toggle_button"),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Text(if (me?.isReady == true) "準備を解除" else "準備完了")
                            }
                            if (me?.isHost == true) {
                                Button(
                                    onClick = { viewModel.startGame(onGameStarted) },
                                    enabled = canStart,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(50.dp)
                                        .testTag("lobby_start_game_button"),
                                    colors = ButtonDefaults.buttonColors(containerColor = TacticalAmber, contentColor = Color.White),
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (state.isStarting) "開始中..." else "ゲーム開始")
                                }
                            }
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        if (state.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator()
                    Text("待機ルームを読み込み中...")
                }
            }
            return@Scaffold
        }

        if (session == null || session.status == GameStatus.ABORTED) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = if (session?.status == GameStatus.ABORTED) {
                        "この待機ルームはホストにより解散されました"
                    } else {
                        state.errorMessage ?: "待機中のゲームが見つかりません"
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = onLobbyClosed) {
                    Text("ホームへ戻る")
                }
            }
            return@Scaffold
        }

        val readyCount = session.participants.count { it.isReady }
        val isHost = session.currentUser?.isHost == true
        val actualOniCount = session.participants.count { it.teamId != null && it.role == PlayerRole.ONI }
        val actualRunnerCount = session.participants.count { it.teamId != null && it.role == PlayerRole.RUNNER }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 1. 招待コード＆開催スケジュールサマリー
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = DeepNavy),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(session.title, style = MaterialTheme.typography.titleMedium, color = Color.White)
                                Text(
                                    text = session.inviteCode,
                                    fontFamily = MonoFontFamily,
                                    fontSize = 28.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 4.sp,
                                    color = Color(0xFFFFAB00),
                                )
                                Text(
                                    text = "${session.areaLabel} • 公開 ${session.rules.locationRule.publishIntervalMinutes}分",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFCBD5E1),
                                )
                            }
                            Surface(shape = RoundedCornerShape(10.dp), color = Color.White) {
                                DeterministicQrVisual(
                                    code = session.inviteCode,
                                    modifier = Modifier
                                        .size(76.dp)
                                        .padding(6.dp),
                                )
                            }
                        }

                        HorizontalDivider(color = Color.White.copy(alpha = 0.14f))

                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = "開始日時：${formatScheduleJst(session.startTimeMillis)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White,
                                modifier = Modifier.testTag("lobby_start_datetime_text"),
                            )
                            Text(
                                text = "終了日時：${formatScheduleJst(session.endTimeMillis)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White,
                                modifier = Modifier.testTag("lobby_end_datetime_text"),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "ゲーム時間：${formatDurationBetweenJa(session.startTimeMillis, session.endTimeMillis)}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color(0xFFFFAB00),
                                )
                                if (session.startTimeMillis > nowMillis) {
                                    Text(
                                        text = "開始まで ${formatCountdown(session.startTimeMillis - nowMillis)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color(0xFF67E8F9),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. ルーム管理操作（主催：設定変更・解散 / 参加者：離脱）
            item {
                if (isHost) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = { showSettingsSheet = true },
                            enabled = !state.isBusy,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("lobby_edit_settings_button"),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("設定を変更")
                        }
                        OutlinedButton(
                            onClick = { showDissolveConfirm = true },
                            enabled = !state.isBusy,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = OniRed),
                            border = BorderStroke(1.dp, OniRed.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("lobby_dissolve_button"),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("ルームを解散")
                        }
                    }
                } else {
                    OutlinedButton(
                        onClick = { showLeaveConfirm = true },
                        enabled = !state.isBusy,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = OniRed),
                        border = BorderStroke(1.dp, OniRed.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("lobby_leave_button"),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("待機ルームから離脱する")
                    }
                }
            }

            // 2.5. 開始前の位置情報・通知権限チェック案内
            if (!hasLocationPerm || !hasNotificationPerm) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("lobby_permission_notice_card"),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.GpsFixed,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "ゲーム開始前の権限確認",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Text(
                                text = buildString {
                                    if (!hasLocationPerm) append("位置情報権限が未許可です（ゲーム中のGPS記録と位置公開に必要）。")
                                    if (!hasNotificationPerm) {
                                        if (!hasLocationPerm) append(" ")
                                        append("通知権限を許可すると移動中も記録状態を確認できます。")
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Button(
                                onClick = {
                                    val perms = buildList {
                                        add(Manifest.permission.ACCESS_FINE_LOCATION)
                                        add(Manifest.permission.ACCESS_COARSE_LOCATION)
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            add(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                    }.toTypedArray()
                                    permissionLauncher.launch(perms)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("lobby_request_permissions_button"),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("位置・通知権限を確認・許可")
                            }
                        }
                    }
                }
            }

            // 2.8. ミッション・報酬ルール概要
            item {
                val templates = session.missionTemplates.ifEmpty { session.availableMissionPool }
                val mr = session.rules.missionRule
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("lobby_mission_summary_card"),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = if (mr.missionsEnabled) {
                                "ミッション: ON（候補 ${templates.size}件・最大同時 ${mr.maxConcurrentMissions}件・報酬${if (mr.rewardsEnabled) "あり" else "なし"}）"
                            } else {
                                "ミッション: OFF"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        if (mr.missionsEnabled && templates.isNotEmpty()) {
                            Text(
                                text = templates.joinToString(" / ") {
                                    "${it.title}(${it.targetStationName})"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // 3. 参加者一覧（名前の右のボタンから直接 鬼 / 逃走者チームA〜D を選択）
            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "参加者 ${session.participants.size}/${session.maxPlayers}名（準備完了 $readyCount 名）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "目標人数：鬼 ${actualOniCount}/${session.oniCount}名 • 逃走者 ${actualRunnerCount}/${session.runnerCount}名",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            items(session.participants, key = { it.id }) { player ->
                val assignedTeam = player.teamId?.let { tid ->
                    session.teams.firstOrNull { it.teamId == tid }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (player.isHost) "${player.name}（ホスト）" else player.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = if (player.isReady) Icons.Filled.CheckCircle else Icons.Filled.HourglassTop,
                                    contentDescription = null,
                                    tint = if (player.isReady) StatusOnlineGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = buildString {
                                        append(if (player.isReady) "準備完了" else "待機中")
                                        append(" • ")
                                        append(assignedTeam?.teamName ?: "役割未選択")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (player.isReady) StatusOnlineGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (assignedTeam != null) {
                                RoleBadge(role = assignedTeam.role)
                            } else {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                ) {
                                    Text(
                                        text = "未選択",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            if (isHost) {
                                IconButton(
                                    onClick = { rolePickerTarget = player },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("player_change_team_button_${player.id}"),
                                ) {
                                    Icon(Icons.Filled.SwapHoriz, contentDescription = "役割・チームを選択")
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            }
        }
    }

    // 主催者用：ゲーム設定変更シート
    if (showSettingsSheet && session != null) {
        LobbySettingsSheet(
            session = session,
            isSaving = state.isBusy,
            onDismiss = { showSettingsSheet = false },
            onSave = { title, area, startMillis, endMillis, oniCount, runnerCount, maxPlayers, rules, missionTemplates ->
                viewModel.saveLobbySettings(
                    title = title,
                    areaLabel = area,
                    startTimeMillis = startMillis,
                    endTimeMillis = endMillis,
                    oniCount = oniCount,
                    runnerCount = runnerCount,
                    maxPlayers = maxPlayers,
                    teamFormationMode = TeamFormationMode.MANUAL,
                    autoOniTeamCount = 1,
                    autoRunnerTeamCount = 1,
                    rules = rules,
                    missionTemplates = missionTemplates,
                    onSaved = { showSettingsSheet = false },
                )
            },
        )
    }

    // 主催者用：個別プレイヤーの役割（鬼 / 逃走者）＆逃走者チームA〜D選択ダイアログ
    val targetPlayer = rolePickerTarget
    if (targetPlayer != null && session != null) {
        RoleAndTeamPickerDialog(
            player = targetPlayer,
            session = session,
            onDismiss = { rolePickerTarget = null },
            onAssign = { role, targetTeamId, targetTeamName ->
                rolePickerTarget = null
                viewModel.assignPlayerRoleAndTeam(
                    playerId = targetPlayer.id,
                    role = role,
                    targetTeamId = targetTeamId,
                    targetTeamName = targetTeamName,
                )
            },
        )
    }

    // 主催者用：解散確認ダイアログ
    if (showDissolveConfirm) {
        AlertDialog(
            onDismissRequest = { showDissolveConfirm = false },
            title = { Text("待機ルームを解散しますか？") },
            text = { Text("ゲームを開始せずにこの待機ルームを解散します。招待コードは無効になり、参加中のメンバーは待機終了となります。") },
            confirmButton = {
                Button(
                    onClick = {
                        showDissolveConfirm = false
                        viewModel.dissolveLobby(onLobbyClosed)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = OniRed, contentColor = Color.White),
                    modifier = Modifier.testTag("confirm_dissolve_lobby_button"),
                ) { Text("解散する") }
            },
            dismissButton = {
                TextButton(onClick = { showDissolveConfirm = false }) { Text("キャンセル") }
            },
        )
    }

    // 参加者用：離脱確認ダイアログ
    if (showLeaveConfirm) {
        AlertDialog(
            onDismissRequest = { showLeaveConfirm = false },
            title = { Text("待機ルームから離脱しますか？") },
            text = { Text("参加を取り消してホーム画面へ戻ります。再度参加する場合は招待コードを入力してください。") },
            confirmButton = {
                Button(
                    onClick = {
                        showLeaveConfirm = false
                        viewModel.leaveLobby(onLobbyClosed)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = OniRed, contentColor = Color.White),
                    modifier = Modifier.testTag("confirm_leave_lobby_button"),
                ) { Text("離脱する") }
            },
            dismissButton = {
                TextButton(onClick = { showLeaveConfirm = false }) { Text("キャンセル") }
            },
        )
    }
}

@Composable
private fun RoleAndTeamPickerDialog(
    player: PlayerParticipant,
    session: GameSession,
    onDismiss: () -> Unit,
    onAssign: (role: PlayerRole, targetTeamId: String, targetTeamName: String) -> Unit,
) {
    var step by remember(player.id) { mutableIntStateOf(0) }
    val actualOniCount = session.participants.count { it.teamId != null && it.role == PlayerRole.ONI }
    val actualRunnerCount = session.participants.count { it.teamId != null && it.role == PlayerRole.RUNNER }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (step == 0) "${player.name} の役割を選択" else "${player.name} の逃走者チームを選択"
            )
        },
        text = {
            if (step == 0) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            onAssign(PlayerRole.ONI, DEFAULT_ONI_TEAM_ID, DEFAULT_ONI_TEAM_NAME)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = OniRed, contentColor = Color.White),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp)
                            .testTag("role_picker_oni_button"),
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("鬼にする", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                text = "現在 ${actualOniCount}/${session.oniCount}名 • $DEFAULT_ONI_TEAM_NAME",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.9f),
                            )
                        }
                    }

                    Button(
                        onClick = { step = 1 },
                        colors = ButtonDefaults.buttonColors(containerColor = TransitTeal, contentColor = Color.White),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp)
                            .testTag("role_picker_runner_button"),
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("逃走者にする", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                text = "現在 ${actualRunnerCount}/${session.runnerCount}名 • チームA〜Dから選択",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.9f),
                            )
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RUNNER_TEAM_PRESETS.forEach { preset ->
                        val teamMembers = session.participants
                            .filter { it.teamId == preset.teamId }
                        val isCurrent = player.teamId == preset.teamId
                        val memberSummary = if (teamMembers.isEmpty()) {
                            "メンバーなし"
                        } else {
                            teamMembers.joinToString("・") { it.name }
                        }
                        OutlinedButton(
                            onClick = {
                                onAssign(PlayerRole.RUNNER, preset.teamId, preset.teamName)
                            },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                width = if (isCurrent) 2.dp else 1.dp,
                                color = if (isCurrent) TransitTeal else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("role_picker_team_${preset.teamId}"),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = if (isCurrent) "${preset.teamName}（現在所属）" else preset.teamName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isCurrent) TransitTeal else MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "${teamMembers.size}名：$memberSummary",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (step == 1) {
                    TextButton(onClick = { step = 0 }) {
                        Text("戻る")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("閉じる")
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun LobbySettingsSheet(
    session: GameSession,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (
        title: String,
        areaLabel: String,
        startTimeMillis: Long,
        endTimeMillis: Long,
        oniCount: Int,
        runnerCount: Int,
        maxPlayers: Int,
        rules: GameRuleConfig,
        missionTemplates: List<MissionItem>,
    ) -> Unit,
) {
    val standardPool = remember { TokyoTransitCatalog.defaultMissionPool() }
    val initialTemplates = remember(session.id) {
        session.missionTemplates.ifEmpty {
            session.availableMissionPool.ifEmpty { standardPool }
        }
    }
    var title by remember(session.id) { mutableStateOf(session.title) }
    var areaLabel by remember(session.id) { mutableStateOf(session.areaLabel) }
    var startTimeMillis by remember(session.id) { mutableStateOf<Long?>(session.startTimeMillis) }
    var endTimeMillis by remember(session.id) { mutableStateOf<Long?>(session.endTimeMillis) }
    var oniCount by remember(session.id) { mutableIntStateOf(session.oniCount.coerceIn(1, 50)) }
    var runnerCount by remember(session.id) { mutableIntStateOf(session.runnerCount.coerceIn(1, 50)) }
    var publishInterval by remember(session.id) { mutableIntStateOf(session.rules.locationRule.publishIntervalMinutes) }
    var stationLimitEnabled by remember(session.id) { mutableStateOf(session.rules.transitRule.stationLimitEnabled) }
    var maxStations by remember(session.id) { mutableIntStateOf(session.rules.transitRule.maxConsecutiveStations) }
    var tempOverrideAllowed by remember(session.id) { mutableStateOf(session.rules.transitRule.tempOverrideAllowed) }
    var maxOverrideUses by remember(session.id) { mutableIntStateOf(session.rules.transitRule.maxOverrideUses) }
    var extraNote by remember(session.id) { mutableStateOf(session.rules.transitRule.extraTransitRuleNote) }
    var teamBatchCapture by remember(session.id) { mutableStateOf(session.rules.captureRule.teamBatchCapture) }
    var missionsEnabled by remember(session.id) { mutableStateOf(session.rules.missionRule.missionsEnabled) }
    var missionInterval by remember(session.id) { mutableIntStateOf(session.rules.missionRule.issueIntervalMinutes) }
    var maxConcurrentMissions by remember(session.id) { mutableIntStateOf(session.rules.missionRule.maxConcurrentMissions) }
    var rewardsEnabled by remember(session.id) { mutableStateOf(session.rules.missionRule.rewardsEnabled) }
    var selectedStandardIds by remember(session.id) {
        mutableStateOf(
            initialTemplates.filter { !it.isCustom }.map { it.templateId.ifBlank { it.id } }.toSet()
        )
    }
    var customMissions by remember(session.id) {
        mutableStateOf(initialTemplates.filter { it.isCustom })
    }
    var showCustomMissionDialog by remember { mutableStateOf(false) }

    val resolvedTemplates = remember(selectedStandardIds, customMissions, standardPool) {
        standardPool.filter { it.id in selectedStandardIds } + customMissions
    }
    val missionsValid = !missionsEnabled || resolvedTemplates.isNotEmpty()
    val scheduleValidation = validateGameSchedule(startTimeMillis, endTimeMillis)
    val totalCapacity = (oniCount + runnerCount).coerceIn(MIN_PLAYERS, MAX_PLAYERS)
    val requiredMinCapacity = maxOf(MIN_PLAYERS, session.participants.size)
    val capacityValid = totalCapacity >= requiredMinCapacity

    val focusManager = LocalFocusManager.current
    val textToolbar = LocalTextToolbar.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val dismissTextTools: () -> Unit = {
        if (textToolbar.status == TextToolbarStatus.Shown) {
            textToolbar.hide()
        }
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    ModalBottomSheet(
        onDismissRequest = {
            dismissTextTools()
            onDismiss()
        },
        contentWindowInsets = { WindowInsets(0) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("待機ルームの設定変更（主催者）", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

            // 1. 基本情報
            Text("1. 基本情報", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("ゲーム名") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("lobby_settings_title_input"),
            )
            OutlinedTextField(
                value = areaLabel,
                onValueChange = { areaLabel = it },
                label = { Text("対象エリア") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            FlexibleNumberInputRow(
                label = "鬼の人数",
                unitLabel = "名",
                value = oniCount,
                minValue = 1,
                maxValue = 50,
                onValueChange = { oniCount = it },
                testTag = "lobby_settings_oni_count_input",
            )
            FlexibleNumberInputRow(
                label = "逃走者の人数",
                unitLabel = "名",
                value = runnerCount,
                minValue = 1,
                maxValue = 50,
                onValueChange = { runnerCount = it },
                supportingText = if (capacityValid) {
                    "合計定員: ${totalCapacity}名（鬼${oniCount}名・逃走者${runnerCount}名）"
                } else {
                    "現在の参加者数（${session.participants.size}名）以上の合計人数を設定してください"
                },
                testTag = "lobby_settings_runner_count_input",
            )

            HorizontalDivider()

            // 2. ゲーム日時
            Text("2. ゲーム日時", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            DateTimeRangePickerSection(
                startMillis = startTimeMillis,
                endMillis = endTimeMillis,
                onStartMillisChange = { startTimeMillis = it },
                onEndMillisChange = { endTimeMillis = it },
                testTagPrefix = "lobby_settings_schedule",
            )

            HorizontalDivider()

            // 3. 捕獲条件
            Text("3. 捕獲条件", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("逃走者チーム一括捕獲", style = MaterialTheme.typography.titleSmall)
                    Text("捕獲したチームのメンバー全員を同時に捕獲済みにします", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = teamBatchCapture, onCheckedChange = { teamBatchCapture = it })
            }

            HorizontalDivider()

            // 4. 位置情報・移動・ミッション
            Text("4. 位置情報・移動・ミッション", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            FlexibleNumberInputRow(
                label = "逃走者の位置公開間隔",
                unitLabel = "分",
                value = publishInterval,
                minValue = MIN_PUBLISH_INTERVAL_MINUTES,
                maxValue = MAX_PUBLISH_INTERVAL_MINUTES,
                onValueChange = { publishInterval = it },
                testTag = "lobby_settings_publish_interval_input",
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("連続乗車制限（合意ルール）", style = MaterialTheme.typography.titleSmall)
                    Text("アプリ監視なし・自己申告ルール", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = stationLimitEnabled, onCheckedChange = { stationLimitEnabled = it })
            }
            if (stationLimitEnabled) {
                FlexibleNumberInputRow(
                    label = "連続乗車できる上限駅数",
                    unitLabel = "駅",
                    value = maxStations,
                    minValue = MIN_CONSECUTIVE_STATIONS,
                    maxValue = MAX_CONSECUTIVE_STATIONS,
                    onValueChange = { maxStations = it },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("報酬による制限解除を許可", style = MaterialTheme.typography.titleSmall)
                    Switch(checked = tempOverrideAllowed, onCheckedChange = { tempOverrideAllowed = it })
                }
                if (tempOverrideAllowed) {
                    FlexibleNumberInputRow(
                        label = "制限解除の使用上限回数",
                        unitLabel = "回",
                        value = maxOverrideUses,
                        minValue = MIN_OVERRIDE_USES,
                        maxValue = MAX_OVERRIDE_USES,
                        onValueChange = { maxOverrideUses = it },
                    )
                }
            }

            OutlinedTextField(
                value = extraNote,
                onValueChange = { extraNote = it },
                label = { Text("移動制限メモ") },
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("ミッション機能", style = MaterialTheme.typography.titleSmall)
                Switch(checked = missionsEnabled, onCheckedChange = { missionsEnabled = it })
            }
            if (missionsEnabled) {
                FlexibleNumberInputRow(
                    label = "ミッション発行間隔",
                    unitLabel = "分",
                    value = missionInterval,
                    minValue = MIN_MISSION_INTERVAL_MINUTES,
                    maxValue = MAX_MISSION_INTERVAL_MINUTES,
                    onValueChange = { missionInterval = it },
                )
                FlexibleNumberInputRow(
                    label = "同時進行できる最大ミッション数",
                    unitLabel = "件",
                    value = maxConcurrentMissions,
                    minValue = MIN_CONCURRENT_MISSIONS,
                    maxValue = MAX_CONCURRENT_MISSIONS,
                    onValueChange = { maxConcurrentMissions = it },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("達成時の報酬", style = MaterialTheme.typography.titleSmall)
                    Switch(checked = rewardsEnabled, onCheckedChange = { rewardsEnabled = it })
                }
                MissionTemplateSelectionBlock(
                    selectedStandardIds = selectedStandardIds,
                    customMissions = customMissions,
                    onToggleStandard = { id ->
                        selectedStandardIds = if (id in selectedStandardIds) {
                            selectedStandardIds - id
                        } else if (selectedStandardIds.size + customMissions.size < 30) {
                            selectedStandardIds + id
                        } else {
                            selectedStandardIds
                        }
                    },
                    onSelectAllStandard = {
                        val slots = (30 - customMissions.size).coerceAtLeast(0)
                        selectedStandardIds = standardPool.map { it.id }.take(slots).toSet()
                    },
                    onClearStandard = { selectedStandardIds = emptySet() },
                    onAddCustomClick = {
                        dismissTextTools()
                        showCustomMissionDialog = true
                    },
                    onRemoveCustom = { id ->
                        customMissions = customMissions.filterNot { it.id == id }
                    },
                    testTagPrefix = "lobby_mission",
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        dismissTextTools()
                        onDismiss()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                ) { Text("キャンセル") }
                Button(
                    onClick = {
                        dismissTextTools()
                        val validStart = startTimeMillis ?: return@Button
                        val validEnd = endTimeMillis ?: return@Button
                        val updatedRules = session.rules.copy(
                            locationRule = session.rules.locationRule.copy(
                                publishIntervalMinutes = publishInterval.coerceIn(
                                    MIN_PUBLISH_INTERVAL_MINUTES,
                                    MAX_PUBLISH_INTERVAL_MINUTES,
                                ),
                            ),
                            transitRule = session.rules.transitRule.copy(
                                stationLimitEnabled = stationLimitEnabled,
                                maxConsecutiveStations = maxStations.coerceIn(
                                    MIN_CONSECUTIVE_STATIONS,
                                    MAX_CONSECUTIVE_STATIONS,
                                ),
                                tempOverrideAllowed = tempOverrideAllowed,
                                maxOverrideUses = maxOverrideUses.coerceIn(
                                    MIN_OVERRIDE_USES,
                                    MAX_OVERRIDE_USES,
                                ),
                                extraTransitRuleNote = extraNote,
                            ),
                            captureRule = session.rules.captureRule.copy(
                                visualConfirmationRequired = true,
                                preventGpsAutoCapture = true,
                                teamBatchCapture = teamBatchCapture,
                            ),
                            missionRule = session.rules.missionRule.copy(
                                missionsEnabled = missionsEnabled,
                                issueIntervalMinutes = missionInterval.coerceIn(
                                    MIN_MISSION_INTERVAL_MINUTES,
                                    MAX_MISSION_INTERVAL_MINUTES,
                                ),
                                maxConcurrentMissions = maxConcurrentMissions.coerceIn(
                                    MIN_CONCURRENT_MISSIONS,
                                    MAX_CONCURRENT_MISSIONS,
                                ),
                                rewardsEnabled = rewardsEnabled,
                            ),
                        )
                        onSave(
                            title,
                            areaLabel,
                            validStart,
                            validEnd,
                            oniCount.coerceIn(1, 50),
                            runnerCount.coerceIn(1, 50),
                            totalCapacity,
                            updatedRules,
                            resolvedTemplates,
                        )
                    },
                    enabled = !isSaving && title.isNotBlank() && scheduleValidation.isValid && capacityValid && missionsValid,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("lobby_save_settings_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = TacticalAmber, contentColor = Color.White),
                ) { Text("設定を保存") }
            }
        }
    }

    if (showCustomMissionDialog) {
        CustomMissionBuilderDialog(
            onDismiss = { showCustomMissionDialog = false },
            onSave = { mTitle, mDesc, mType, mStation, mReward ->
                if (selectedStandardIds.size + customMissions.size < 30 && mTitle.isNotBlank()) {
                    val station = TokyoTransitCatalog.stationByName(mStation)
                    val newCustom = MissionItem(
                        id = "m_custom_${UUID.randomUUID().toString().take(6)}",
                        title = mTitle.trim(),
                        description = mDesc.trim().ifBlank { "${station.nameJa}駅周辺でのミッション条件を達成せよ。" },
                        type = mType,
                        targetStationName = station.nameJa,
                        targetMapX = station.mapX,
                        targetMapY = station.mapY,
                        rewardType = mReward,
                        isCustom = true,
                    )
                    customMissions = customMissions + newCustom
                }
                showCustomMissionDialog = false
            },
        )
    }
}

@Composable
private fun DeterministicQrVisual(
    code: String,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val grid = 9
        val cell = size.width / grid
        val seed = code.toIntOrNull() ?: 123456
        for (r in 0 until grid) {
            for (c in 0 until grid) {
                val isCorner = (r < 3 && c < 3) || (r < 3 && c >= grid - 3) || (r >= grid - 3 && c < 3)
                val filled = if (isCorner) {
                    (r == 0 || r == 2 || r == grid - 1 || r == grid - 3 || c == 0 || c == 2 || c == grid - 1 || c == grid - 3 || (r == 1 && c == 1) || (r == 1 && c == grid - 2) || (r == grid - 2 && c == 1))
                } else {
                    ((seed + r * 31 + c * 17) % 2 == 0)
                }
                if (filled) {
                    drawRect(
                        color = DeepNavy,
                        topLeft = Offset(c * cell, r * cell),
                        size = Size(cell * 0.92f, cell * 0.92f),
                    )
                }
            }
        }
    }
}
