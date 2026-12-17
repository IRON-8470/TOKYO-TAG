package com.example.ui.screens.game

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.FrontHand
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.GpsOff
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Rule
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.domain.model.GameStatus
import com.example.domain.model.MissionItem
import com.example.domain.model.PlayerRole
import com.example.domain.model.RewardItem
import com.example.domain.model.computeNextPublishAtMillis
import com.example.domain.model.filterVisiblePublishedSnapshotsForOni
import com.example.domain.model.formatDurationBetweenJa
import com.example.domain.model.formatScheduleJst
import com.example.domain.model.formatScheduleShortJst
import com.example.ui.components.GpsStatusPill
import com.example.ui.components.RewardUsageConfirmationDialog
import com.example.ui.components.RoleBadge
import com.example.ui.components.TokyoTacticalMapCanvas
import com.example.ui.components.formatClockTime
import com.example.ui.components.formatCountdown
import com.example.ui.map.MapCoordinate
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.OniRed
import com.example.ui.theme.TacticalAmber
import com.example.ui.theme.TransitTeal

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ActiveGameScreen(
    viewModel: ActiveGameViewModel,
    onExitToHome: () -> Unit,
    onNavigateToResult: (String) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var showMissionsSheet by remember { mutableStateOf(false) }
    var showRulesSheet by remember { mutableStateOf(false) }
    var showTeamSelectorSheet by remember { mutableStateOf(false) }
    var rewardToConfirm by remember { mutableStateOf<RewardItem?>(null) }
    var missionReportTarget by remember { mutableStateOf<MissionItem?>(null) }
    var selectedProofPhotoUri by remember { mutableStateOf<String?>(null) }
    var showExitConfirm by remember { mutableStateOf(false) }
    var showAbortConfirm by remember { mutableStateOf(false) }
    var navigatedToResult by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val fine = result[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarse = result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            result[Manifest.permission.POST_NOTIFICATIONS] == true
        } else true
        viewModel.updatePermissionFlags(hasLocation = fine || coarse, hasNotification = notif)
        if (fine || coarse) {
            viewModel.startForegroundTrackingIfPermitted(context)
        }
    }

    val requestTrackingPermissions: () -> Unit = {
        val perms = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
        permissionLauncher.launch(perms)
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri -> selectedProofPhotoUri = uri?.toString() },
    )

    val session = state.session

    LaunchedEffect(Unit) {
        val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
        viewModel.updatePermissionFlags(hasFine || hasCoarse, hasNotif)
    }

    LaunchedEffect(session?.id, session?.status, state.gpsStatus.hasLocationPermission) {
        when {
            session == null -> Unit
            session.status == GameStatus.ACTIVE && state.gpsStatus.hasLocationPermission -> {
                viewModel.startForegroundTrackingIfPermitted(context)
            }
            session.status == GameStatus.FINISHED || session.status == GameStatus.ABORTED -> {
                viewModel.stopForegroundTracking(context)
                if (!navigatedToResult) {
                    navigatedToResult = true
                    onNavigateToResult(session.id)
                }
            }
        }
    }

    BackHandler { showExitConfirm = true }

    if (state.isLoading) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator()
                Text("ゲームデータを読み込み中...")
            }
        }
        return
    }

    if (session == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("進行中のゲームが見つかりません")
                Button(onClick = onExitToHome) { Text("ホームへ戻る") }
            }
        }
        return
    }

    if (session.status != GameStatus.ACTIVE) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator()
                Text(
                    if (session.status == GameStatus.WAITING) "待機ルームへ戻っています..." else "結果画面へ移動中..."
                )
                Button(onClick = onExitToHome) { Text("ホームへ戻る") }
            }
        }
        return
    }

    val me = session.currentUser
    val isOni = me?.role == PlayerRole.ONI
    val remainingMillis = (session.endTimeMillis - state.nowMillis).coerceAtLeast(0L)
    val timeoutBucket = if (remainingMillis == 0L) (state.nowMillis / 4000L) else 0L
    LaunchedEffect(session.id, session.status, timeoutBucket) {
        if (session.status == GameStatus.ACTIVE && remainingMillis == 0L) {
            viewModel.triggerAutoTimeoutIfNeeded(context) { endedId ->
                if (!navigatedToResult) {
                    navigatedToResult = true
                    onNavigateToResult(endedId)
                }
            }
        }
    }
    val oniRevealed = (session.oniRevealedUntilMillis ?: 0L) > state.nowMillis
    val visiblePublishedSnapshots = if (isOni) filterVisiblePublishedSnapshotsForOni(session) else emptyList()
    val pendingCaptureTeamForMe = if (!isOni) session.pendingCaptureRequestForCurrentUserTeam else null
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(pendingCaptureTeamForMe?.teamId, pendingCaptureTeamForMe?.captureRequestedAtMillis) {
        if (pendingCaptureTeamForMe != null) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }
    val liveCoord = state.gpsStatus.lastLatitude?.let { lat ->
        state.gpsStatus.lastLongitude?.let { lng ->
            MapCoordinate(lat, lng).takeIf { it.isValid }
        }
    }
    val liveSelfPlayer = if (me != null && liveCoord != null) {
        me.copy(latitude = liveCoord.latitude, longitude = liveCoord.longitude)
    } else {
        me
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            // 屋外で瞬時に残り時間・役割・捕獲状況を判読できるクリーンなテーマ連動HUD
            Surface(
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 2.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        // 上段：役割バッジ・タイトル・GPS／退出アクション
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (me != null) RoleBadge(role = me.role, isCaptured = me.isCaptured)
                                Text(
                                    text = session.title,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = {
                                        if (!state.gpsStatus.hasLocationPermission) {
                                            requestTrackingPermissions()
                                        }
                                    },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        imageVector = if (state.gpsStatus.hasLocationPermission) Icons.Filled.GpsFixed else Icons.Filled.GpsOff,
                                        contentDescription = if (state.gpsStatus.hasLocationPermission) "GPS有効" else "GPS未許可（タップして許可）",
                                        tint = if (state.gpsStatus.hasLocationPermission) TransitTeal else OniRed,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                IconButton(
                                    onClick = { showExitConfirm = true },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ExitToApp,
                                        contentDescription = "ホームへ一時退出",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }

                        // 下段：残り時間（主役）＆ 捕獲状況ピル（副次情報）
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "残り時間（終了 ${formatScheduleShortJst(session.endTimeMillis)}）",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = formatCountdown(remainingMillis),
                                    fontFamily = MonoFontFamily,
                                    fontSize = 34.sp,
                                    lineHeight = 36.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (remainingMillis in 1..299_999L) OniRed else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.testTag("active_game_countdown"),
                                )
                            }

                            Column(
                                horizontalAlignment = Alignment.End,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "逃走 ${session.activeRunners.size}名",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = TransitTeal,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(
                                            text = "|",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.outline,
                                        )
                                        Text(
                                            text = "捕獲 ${session.capturedRunners.size}名",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (session.capturedRunners.isNotEmpty()) OniRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f))
                }
            }
        },
        bottomBar = {
            // 下部バー：主要アクションとパネル起動ボタンのみに厳選
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp,
                shadowElevation = 8.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isOni) {
                        val activeRunnerTeams = session.activeRunnerTeams
                        val requestableTeams = activeRunnerTeams.filterNot { it.hasPendingCaptureRequest }
                        val pendingTeams = activeRunnerTeams.filter { it.hasPendingCaptureRequest }
                        Button(
                            onClick = {
                                if (activeRunnerTeams.size == 1) {
                                    val single = activeRunnerTeams.first()
                                    if (!single.hasPendingCaptureRequest) {
                                        viewModel.requestCaptureTeam(single.teamId)
                                    }
                                } else if (activeRunnerTeams.size >= 2) {
                                    showTeamSelectorSheet = true
                                }
                            },
                            enabled = requestableTeams.isNotEmpty() && !state.isBusy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("oni_capture_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = OniRed, contentColor = Color.White),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Icon(Icons.Filled.FrontHand, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = when {
                                    activeRunnerTeams.isEmpty() -> "確保対象なし"
                                    requestableTeams.isEmpty() -> "確保待ち（${pendingTeams.size}組）"
                                    pendingTeams.isNotEmpty() -> "確保（未送信 ${requestableTeams.size}組 / 確保待ち ${pendingTeams.size}組）"
                                    activeRunnerTeams.size == 1 -> "確保"
                                    else -> "確保（${activeRunnerTeams.size}組）"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = { showMissionsSheet = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = TacticalAmber,
                                contentColor = Color.White,
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("open_missions_sheet_button"),
                        ) {
                            Icon(Icons.Filled.Flag, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("ミッション (${session.activeMissions.size})")
                        }
                        OutlinedButton(
                            onClick = { showRulesSheet = true },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("open_rules_sheet_button"),
                        ) {
                            Icon(Icons.Filled.Rule, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("ルール・操作")
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            state.feedbackBanner?.let { msg ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (state.isErrorFeedback) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.clearFeedback() },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.isErrorFeedback) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                        Text("閉じる", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            if (!state.gpsStatus.hasLocationPermission) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("active_missing_location_permission_banner"),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "位置情報の権限が未許可です。ゲーム中の移動経路記録とチーム内共有のため許可してください。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = requestTrackingPermissions,
                                colors = ButtonDefaults.buttonColors(containerColor = OniRed, contentColor = Color.White),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("grant_location_permission_button"),
                            ) {
                                Text("権限を許可")
                            }
                            OutlinedButton(
                                onClick = {
                                    val intent = Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", context.packageName, null),
                                    )
                                    runCatching { context.startActivity(intent) }
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text("OS設定")
                            }
                        }
                    }
                }
            }

            // GPS状態表示（同期状態UIは非表示）
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                GpsStatusPill(
                    gpsStatus = state.gpsStatus,
                    displayState = state.gpsDisplayState,
                    onClick = {
                        if (!state.gpsStatus.hasLocationPermission) {
                            requestTrackingPermissions()
                        }
                    },
                )
                state.gpsStatus.lastUpdatedMillis?.let { updatedAt ->
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Text(
                            text = "最終測位 ${formatClockTime(updatedAt)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            if (!state.gpsStatus.isDeviceLocationEnabled) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("active_missing_device_location_banner"),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "端末の位置情報（GPS）が無効です。OS設定から位置情報を有効にしてください。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Button(
                            onClick = {
                                val intent = Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                                runCatching { context.startActivity(intent) }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = OniRed, contentColor = Color.White),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("位置情報設定を開く")
                        }
                    }
                }
            }

            pendingCaptureTeamForMe?.let { pendingTeam ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.5.dp, OniRed),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("runner_pending_capture_banner"),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.Warning, contentDescription = null, tint = OniRed)
                            Text(
                                text = "確保確認が届いています（${pendingTeam.teamName}）",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                        Text(
                            text = "${pendingTeam.captureRequestedByPlayerName ?: "鬼"} から確保の確認が送信されました。確保された場合は下のボタンを押して確定してください。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Button(
                            onClick = { viewModel.confirmCaptureTeam(pendingTeam.teamId, onNavigateToResult) },
                            enabled = !state.isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = OniRed, contentColor = Color.White),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 50.dp)
                                .testTag("runner_confirm_capture_button"),
                        ) {
                            Icon(Icons.Filled.CheckCircle, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "確保を確認する",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }

            if (isOni) {
                val pendingTeams = session.activeRunnerTeams.filter { it.hasPendingCaptureRequest }
                if (pendingTeams.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("oni_pending_capture_banner"),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "確保待ち: ${pendingTeams.joinToString("・") { "${it.teamName}（確保待ち）" }}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Text(
                                text = "対象チームが「確保を確認する」を押すと確定します。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }
            }

            // 地図を中心に大きく配置
            TokyoTacticalMapCanvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                viewerRole = me?.role,
                selfPlayer = liveSelfPlayer,
                teamMates = if (me?.role == PlayerRole.RUNNER) session.participants else emptyList(),
                oniPlayers = session.oniPlayers,
                showOniLocations = isOni || oniRevealed,
                publishedSnapshots = visiblePublishedSnapshots,
                capturedTeamIds = session.teams.filter { it.isCaptured }.map { it.teamId }.toSet(),
                capturedPlayerIds = session.capturedRunners.map { it.id }.toSet(),
                teams = session.teams,
                activeMissions = if (!isOni) session.activeMissions else emptyList(),
                userLocation = liveCoord,
                nowMillis = state.nowMillis,
                publishIntervalMinutes = session.rules.locationRule.publishIntervalMinutes,
            )

            // 地図下の簡潔なステータス1カード（鬼：最新公開スナップショット / 逃走者：進行中ミッション＆次回公開）
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { if (!isOni) showMissionsSheet = true },
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                if (isOni) {
                    val latestSnap = visiblePublishedSnapshots.firstOrNull()
                    val isStale = latestSnap != null && com.example.domain.model.isPublishedSnapshotStale(
                        publishedAtMillis = latestSnap.publishedAtMillis,
                        capturedAtMillis = latestSnap.capturedAtMillis,
                        isDelayedFallback = latestSnap.isDelayedFallback,
                        publishIntervalMinutes = session.rules.locationRule.publishIntervalMinutes,
                        nowMillis = state.nowMillis,
                    )
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "最新の公開位置スナップショット",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                            if (isStale) {
                                Text(
                                    text = "⚠ 古い位置情報",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        if (latestSnap != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "${latestSnap.targetPlayerName} • ${latestSnap.nearStationName}",
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = "取得時刻 ${formatClockTime(latestSnap.capturedAtMillis)} (±${latestSnap.accuracyMeters.toInt()}m)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isStale) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (isStale) {
                                Text(
                                    text = "⚠ これは取得時刻 ${formatClockTime(latestSnap.capturedAtMillis)} の古い位置情報です（現在位置ではありません）",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        } else {
                            Text(
                                text = "公開時刻になった位置情報はまだありません",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    val currentMission = session.activeMissions.firstOrNull()
                    val targetPublishAt = maxOf(
                        computeNextPublishAtMillis(session, me?.id ?: session.currentUserId),
                        if (session.isDemoSession) session.nextPublishAtMillis else 0L,
                    )
                    val remainPublishMillis = targetPublishAt - state.nowMillis
                    val publishStatusText = when {
                        me?.isCaptured == true -> "位置公開: 捕獲済みのため停止"
                        me?.gpsConsentGranted == false -> "位置公開: 同意オフ（非公開）"
                        session.skipNextPublishForUser -> "次回位置公開: スキップ有効"
                        remainPublishMillis <= 0L -> "次回位置公開: まもなく公開"
                        else -> "次回位置公開まで ${formatCountdown(remainPublishMillis)}"
                    }
                    val availableRewardsCount = session.earnedRewards.count { it.remainingUses > 0 }
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = publishStatusText,
                                style = MaterialTheme.typography.labelLarge,
                                color = TransitTeal,
                            )
                            Text(
                                text = "保有報酬 ${availableRewardsCount}個",
                                style = MaterialTheme.typography.labelLarge,
                                color = TacticalAmber,
                            )
                        }
                        Text(
                            text = currentMission?.let { "ミッション: ${it.title}（タップして詳細）" }
                                ?: "現在ミッションはありません（タップして報酬を確認）",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }

    // ミッション＆報酬パネル（タップで開く整理されたパネル）
    if (showMissionsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showMissionsSheet = false },
            contentWindowInsets = { WindowInsets(0) },
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("ミッション", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        if (session.isDemoSession) {
                            TextButton(onClick = viewModel::issueNextMission) { Text("+ 次を発行(デモ)") }
                        }
                    }
                }

                if (session.activeMissions.isEmpty()) {
                    item {
                        Text(
                            text = "現在受けているミッションはありません。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    items(session.activeMissions, key = { it.id }) { mission ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(mission.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(mission.description, style = MaterialTheme.typography.bodySmall)
                                Text(
                                    text = "期限 ${formatClockTime(mission.deadlineMillis)} • 報酬: ${mission.rewardType.titleJa}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                                if (!isOni) {
                                    Button(
                                        onClick = {
                                            selectedProofPhotoUri = null
                                            missionReportTarget = mission
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("mission_report_button_${mission.id}"),
                                        colors = ButtonDefaults.buttonColors(containerColor = TransitTeal),
                                    ) {
                                        Icon(Icons.Filled.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("達成報告をする")
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    HorizontalDivider()
                    Spacer(Modifier.height(4.dp))
                    Text("獲得済み報酬・特殊権利", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }

                if (session.earnedRewards.isEmpty()) {
                    item {
                        Text(
                            text = "保有している報酬はありません。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    items(session.earnedRewards, key = { it.id }) { reward ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 10.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(Icons.Filled.CardGiftcard, contentDescription = null, tint = TacticalAmber, modifier = Modifier.size(18.dp))
                                    Text(reward.title, style = MaterialTheme.typography.titleSmall)
                                }
                                Text(reward.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("残り ${reward.remainingUses}/${reward.maxUses}回", style = MaterialTheme.typography.labelSmall)
                            }
                            Button(
                                onClick = { rewardToConfirm = reward },
                                enabled = reward.remainingUses > 0 && !isOni && !state.isBusy,
                                modifier = Modifier.testTag("use_reward_button_${reward.id}"),
                            ) {
                                Text(if (reward.remainingUses > 0) "使う" else "使用済")
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                    }
                }
                item { Spacer(Modifier.height(20.dp)) }
            }
        }
    }

    // ルール確認＆デモ操作パネル（連続乗車制限は合意ルール表示のみ・記録UIなし）
    if (showRulesSheet) {
        ModalBottomSheet(
            onDismissRequest = { showRulesSheet = false },
            contentWindowInsets = { WindowInsets(0) },
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item {
                    Text("ゲームルール確認", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "連続乗車制限（プレイヤー合意ルール）",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = if (session.rules.transitRule.stationLimitEnabled) {
                                    "1回の乗車につき最大 ${session.rules.transitRule.maxConsecutiveStations}駅まで。駅数や乗降はアプリで計測せず、各自の自己申告と良識で運用します。"
                                } else {
                                    "連続乗車駅数の制限はありません。"
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (session.rules.transitRule.extraTransitRuleEnabled) {
                                Text(
                                    text = "移動ルール: ${session.rules.transitRule.extraTransitRuleNote}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = "位置公開間隔: ${session.rules.locationRule.publishIntervalMinutes}分 • 捕獲条件: ${
                                    buildString {
                                        append("目視確認")
                                        if (session.rules.captureRule.teamBatchCapture) append(" / チーム一括捕獲")
                                        append(" / 逃走者確認で確定")
                                    }
                                }",
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Text(
                                text = "開催日時: ${formatScheduleJst(session.startTimeMillis)} 〜 ${formatScheduleJst(session.endTimeMillis)}（${formatDurationBetweenJa(session.startTimeMillis, session.endTimeMillis)}）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "※ 残り時間は終了日時と端末時刻の差分で表示しています（時刻同期・サーバー権威判定は今後拡張予定）。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                item {
                    HorizontalDivider()
                    Spacer(Modifier.height(4.dp))
                    Text("進行・検証操作", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                item {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (session.isDemoSession) {
                            OutlinedButton(
                                onClick = viewModel::switchDemoPerspective,
                                modifier = Modifier.testTag("demo_switch_role_button"),
                            ) {
                                Icon(Icons.Filled.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("鬼/逃走者 視点を切替")
                            }
                        }
                        if (!isOni || session.isDemoSession) {
                            OutlinedButton(onClick = viewModel::publishSnapshotNow) {
                                Icon(Icons.Filled.AddLocationAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("位置スナップショット公開")
                            }
                        }
                        OutlinedButton(onClick = viewModel::toggleSimulatedOffline) {
                            Icon(Icons.Filled.CloudOff, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (state.simulatedOffline) "オフライン解除" else "通信エラーテスト")
                        }
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                showRulesSheet = false
                                viewModel.finishByTimeout(context, onNavigateToResult)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = TransitTeal),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("demo_finish_game_button"),
                        ) { Text("タイムアップ終了") }
                        OutlinedButton(
                            onClick = {
                                showRulesSheet = false
                                showAbortConfirm = true
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("ゲーム中止") }
                    }
                }

                item {
                    Text("イベント履歴 (${session.events.size}件)", style = MaterialTheme.typography.titleMedium)
                }
                items(session.events.take(5), key = { it.id }) { ev ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(ev.title, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Text(formatClockTime(ev.timestampMillis), style = MaterialTheme.typography.labelSmall)
                    }
                }
                item { Spacer(Modifier.height(20.dp)) }
            }
        }
    }

    // 未確保の逃走者チームが2つ以上ある場合のチーム選択シート
    if (showTeamSelectorSheet) {
        ModalBottomSheet(
            onDismissRequest = { showTeamSelectorSheet = false },
            contentWindowInsets = { WindowInsets(0) },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("確保確認を送る逃走者チームを選択", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    text = "チームを選択すると対象チームへ確保確認を送信します。対象の逃走者が「確保を確認する」を押すと確定します。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                session.activeRunnerTeams.forEach { team ->
                    val members = session.participants.filter { it.id in team.memberIds }.joinToString("・") { it.name }
                    val isPending = team.hasPendingCaptureRequest
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isPending && !state.isBusy) {
                                showTeamSelectorSheet = false
                                viewModel.requestCaptureTeam(team.teamId)
                            }
                            .testTag("capture_select_team_${team.teamId}"),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isPending) {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                            } else {
                                MaterialTheme.colorScheme.surface
                            }
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text("${team.teamName}（${team.memberIds.size}人）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text("メンバー: $members", style = MaterialTheme.typography.bodySmall)
                            }
                            if (isPending) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = TacticalAmber.copy(alpha = 0.2f),
                                ) {
                                    Text(
                                        text = "確保待ち",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = TacticalAmber,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // 共通の報酬・権利使用確認ダイアログ
    rewardToConfirm?.let { reward ->
        RewardUsageConfirmationDialog(
            reward = reward,
            isSubmitting = state.isBusy,
            onDismiss = { rewardToConfirm = null },
            onConfirm = {
                viewModel.useReward(reward.id) {
                    rewardToConfirm = null
                }
            },
        )
    }

    // ミッション達成報告ダイアログ
    missionReportTarget?.let { mission ->
        AlertDialog(
            onDismissRequest = { missionReportTarget = null },
            title = { Text("達成報告: ${mission.title}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("自己申告により達成時刻を記録します。必要に応じて写真を添付できます（任意）。")
                    OutlinedButton(
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.PhotoCamera, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (selectedProofPhotoUri == null) "証拠写真を添付（任意）" else "写真を変更する")
                    }
                    selectedProofPhotoUri?.let { uri ->
                        AsyncImage(
                            model = uri,
                            contentDescription = "添付写真",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(110.dp)
                                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)),
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val mId = mission.id
                        missionReportTarget = null
                        viewModel.reportMissionComplete(mId, selectedProofPhotoUri)
                    },
                    modifier = Modifier.testTag("confirm_mission_report_button"),
                ) { Text("報告する") }
            },
            dismissButton = {
                TextButton(onClick = { missionReportTarget = null }) { Text("キャンセル") }
            },
        )
    }

    if (showExitConfirm) {
        AlertDialog(
            onDismissRequest = { showExitConfirm = false },
            title = { Text("ホーム画面へ戻りますか？") },
            text = { Text("ゲームは終了せず継続します。ホーム画面からいつでも復帰できます。") },
            confirmButton = {
                Button(onClick = {
                    showExitConfirm = false
                    onExitToHome()
                }) { Text("ホームへ戻る") }
            },
            dismissButton = {
                TextButton(onClick = { showExitConfirm = false }) { Text("続ける") }
            },
        )
    }

    if (showAbortConfirm) {
        AlertDialog(
            onDismissRequest = { showAbortConfirm = false },
            title = { Text("ゲームを正式に中止しますか？") },
            text = { Text("すべての参加者に終了通知が送信され、履歴へ保存されます。") },
            confirmButton = {
                Button(
                    onClick = {
                        showAbortConfirm = false
                        viewModel.abortGame(context, onNavigateToResult)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = OniRed),
                ) { Text("中止して終了") }
            },
            dismissButton = {
                TextButton(onClick = { showAbortConfirm = false }) { Text("キャンセル") }
            },
        )
    }
}
