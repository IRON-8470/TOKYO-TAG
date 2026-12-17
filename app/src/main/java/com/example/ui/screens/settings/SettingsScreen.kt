package com.example.ui.screens.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.domain.model.AppPlayMode
import com.example.domain.model.AppThemeMode
import com.example.domain.model.SyncState
import com.example.ui.theme.OniRed

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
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

    var nameDraft by remember(state.settings.user.playerName) {
        mutableStateOf(state.settings.user.playerName)
    }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val avatarPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri -> if (uri != null) viewModel.updateAvatarUri(uri.toString()) },
    )

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val loc = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            result[Manifest.permission.POST_NOTIFICATIONS] == true
        } else true
        viewModel.refreshPermissions(loc, notif)
    }

    LaunchedEffect(Unit) {
        val loc = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
        viewModel.refreshPermissions(loc, notif)
    }

    LaunchedEffect(state.statusMessage) {
        state.statusMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearMessage()
        }
    }

    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = { TopAppBar(title = { Text("設定") }) },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. 外観（ライト / ダーク / システム設定に従う）
            item {
                SettingsGroupCard(title = "外観", icon = Icons.Filled.Palette) {
                    AppThemeMode.entries.forEach { mode ->
                        val selected = state.settings.themeMode == mode
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    dismissTextTools()
                                    viewModel.updateThemeMode(mode)
                                }
                                .padding(vertical = 6.dp, horizontal = 4.dp)
                                .testTag("theme_option_${mode.name}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = {
                                    dismissTextTools()
                                    viewModel.updateThemeMode(mode)
                                },
                            )
                            Spacer(Modifier.width(8.dp))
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
            }

            // 2. ユーザー設定
            item {
                SettingsGroupCard(title = "ユーザー", icon = Icons.Filled.Person) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (state.settings.user.avatarUri != null) {
                            AsyncImage(
                                model = state.settings.user.avatarUri,
                                contentDescription = "プロフィール画像",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(CircleShape),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Filled.Person,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            OutlinedButton(
                                onClick = {
                                    avatarPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                }
                            ) { Text("画像を変更") }
                            Text(
                                text = state.settings.user.accountStatusLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = nameDraft,
                            onValueChange = { nameDraft = it },
                            label = { Text("プレイヤー名") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_player_name_input"),
                        )
                        Button(
                            onClick = {
                                dismissTextTools()
                                viewModel.updatePlayerName(nameDraft)
                            }
                        ) { Text("保存") }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (state.authState.isSignedIn) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "連携アカウント: ${state.authState.email ?: state.authState.uid?.take(12) ?: ""}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    dismissTextTools()
                                    viewModel.signOut()
                                },
                                modifier = Modifier.testTag("settings_signout_button"),
                            ) { Text("サインアウト") }
                        } else {
                            Button(
                                onClick = {
                                    dismissTextTools()
                                    viewModel.signInWithGoogle(context)
                                },
                                enabled = !state.authState.isBusy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_google_signin_button"),
                            ) {
                                Text(if (state.authState.isBusy) "サインイン中..." else "Googleアカウントでサインイン")
                            }
                        }
                    }
                }
            }

            // 3. 通知・振動
            item {
                val n = state.settings.notifications
                SettingsGroupCard(title = "通知・振動", icon = Icons.Filled.Notifications) {
                    SettingSwitch("通知を有効にする", "重要イベントの通知を受け取る", n.notificationsEnabled) { checked ->
                        viewModel.updateNotifications { it.copy(notificationsEnabled = checked) }
                    }
                    SettingSwitch("振動を有効にする", "捕獲や開始・終了時のバイブレーション", n.vibrationEnabled) { checked ->
                        viewModel.updateNotifications { it.copy(vibrationEnabled = checked) }
                    }
                    if (n.notificationsEnabled) {
                        SettingSwitch("ゲーム開始・終了", "開始・タイムアップ・中止", n.notifyGameStartEnd) { c ->
                            viewModel.updateNotifications { it.copy(notifyGameStartEnd = c) }
                        }
                        SettingSwitch("捕獲通知", "チーム捕獲の速報", n.notifyCapture) { c ->
                            viewModel.updateNotifications { it.copy(notifyCapture = c) }
                        }
                        SettingSwitch("ミッション・報酬", "新規発行・達成・報酬付与", n.notifyMissionIssued && n.notifyRewardGranted) { c ->
                            viewModel.updateNotifications {
                                it.copy(notifyMissionIssued = c, notifyMissionCompleted = c, notifyRewardGranted = c)
                            }
                        }
                    }
                }
            }

            // 4. 位置情報
            item {
                val loc = state.settings.location
                SettingsGroupCard(title = "位置情報・GPS", icon = Icons.Filled.LocationOn) {
                    SettingSwitch(
                        "GPS移動ログ記録",
                        "ゲーム中の経路再生とスナップショット用",
                        loc.gpsLoggingEnabled,
                    ) { c -> viewModel.updateLocation { it.copy(gpsLoggingEnabled = c) } }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(5, 10, 20, 30).forEach { sec ->
                            FilterChip(
                                selected = loc.gpsIntervalSeconds == sec,
                                onClick = { viewModel.updateLocation { it.copy(gpsIntervalSeconds = sec) } },
                                label = { Text("${sec}秒間隔") },
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "権限: 位置情報(${if (state.gpsStatus.hasLocationPermission) "許可済" else "未許可"}) / 通知(${if (state.gpsStatus.hasNotificationPermission) "許可済" else "未許可"})",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    val perms = buildList {
                                        add(Manifest.permission.ACCESS_FINE_LOCATION)
                                        add(Manifest.permission.ACCESS_COARSE_LOCATION)
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            add(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                    }.toTypedArray()
                                    permissionLauncher.launch(perms)
                                }) { Text("権限を要求") }
                                TextButton(onClick = {
                                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                        data = Uri.fromParts("package", context.packageName, null)
                                    }
                                    context.startActivity(intent)
                                }) { Text("OS設定") }
                            }
                        }
                    }
                }
            }

            // 5. プライバシー・データ管理
            item {
                val priv = state.settings.privacy
                SettingsGroupCard(title = "プライバシーとデータ", icon = Icons.Filled.PrivacyTip) {
                    SettingSwitch(
                        "スナップショット公開に同意",
                        "定期公開に最新地点を含めます",
                        priv.consentInGameLocationSnapshot,
                    ) { c -> viewModel.updatePrivacy { it.copy(consentInGameLocationSnapshot = c) } }

                    SettingSwitch(
                        "終了後の移動履歴保存",
                        "自分の移動経路を端末内に記録します",
                        priv.consentPostGameRouteHistory,
                    ) { c -> viewModel.updatePrivacy { it.copy(consentPostGameRouteHistory = c) } }

                    SettingSwitch(
                        "参加者への経路公開",
                        "振り返り画面で他プレイヤーへ表示します",
                        priv.shareRouteWithParticipants,
                    ) { c -> viewModel.updatePrivacy { it.copy(shareRouteWithParticipants = c) } }

                    Button(
                        onClick = {
                            dismissTextTools()
                            showDeleteConfirm = true
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = OniRed, contentColor = Color.White),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_delete_data_button"),
                    ) {
                        Icon(Icons.Filled.DeleteForever, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("保存済みGPS・履歴を削除 (${state.settings.cachedGpsLogCount}件)")
                    }
                }
            }

            // 6. 動作モード・バックエンド接続状態
            item {
                SettingsGroupCard(title = "動作モード・接続状態", icon = Icons.Filled.CloudQueue) {
                    AppPlayMode.entries.forEach { mode ->
                        val selected = state.settings.playMode == mode
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    dismissTextTools()
                                    viewModel.updatePlayMode(mode)
                                }
                                .padding(vertical = 4.dp, horizontal = 4.dp)
                                .testTag("play_mode_${mode.name}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = {
                                    dismissTextTools()
                                    viewModel.updatePlayMode(mode)
                                },
                            )
                            Spacer(Modifier.width(8.dp))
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

                    Text(
                        text = "Firebase Auth: ${if (state.authState.isSignedIn) "認証済み" else "未サインイン"}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "Cloud Firestore: ${
                            when {
                                state.settings.playMode == AppPlayMode.LOCAL_DEMO -> "待機中（ローカル仮データモード選択中）"
                                state.syncState == SyncState.ONLINE || state.syncState == SyncState.SYNCING -> "接続済み（第3段階：GPS同期・位置情報公開・共有対応）"
                                else -> "未接続 / 同期エラー（${state.syncState.labelJa}）"
                            }
                        }",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "Cloud Functions: 未導入（位置公開はクライアント側で分離制御・サーバー権威捕獲等は今後対応）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "地図エンジン: ${state.settings.mapEngineLabel}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("保存データを削除しますか？") },
            text = { Text("端末内に保存されているGPSログおよび過去のローカルゲーム履歴を削除します。") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        viewModel.deleteAllSavedData()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = OniRed),
                ) { Text("削除する") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("キャンセル") }
            },
        )
    }
}

@Composable
private fun SettingsGroupCard(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(20.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            content()
        }
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
