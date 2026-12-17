package com.example.ui.screens.create

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsTransit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.TokyoTransitCatalog
import com.example.domain.model.MAX_CONCURRENT_MISSIONS
import com.example.domain.model.MAX_CONSECUTIVE_STATIONS
import com.example.domain.model.MAX_MISSION_INTERVAL_MINUTES
import com.example.domain.model.MAX_OVERRIDE_USES
import com.example.domain.model.MAX_PUBLISH_INTERVAL_MINUTES
import com.example.domain.model.MIN_CONCURRENT_MISSIONS
import com.example.domain.model.MIN_CONSECUTIVE_STATIONS
import com.example.domain.model.MIN_MISSION_INTERVAL_MINUTES
import com.example.domain.model.MIN_OVERRIDE_USES
import com.example.domain.model.MIN_PUBLISH_INTERVAL_MINUTES
import com.example.domain.model.MissionSelectionMethod
import com.example.domain.model.MissionType
import com.example.domain.model.RewardDrawMode
import com.example.domain.model.RewardType
import com.example.domain.model.formatDurationBetweenJa
import com.example.domain.model.formatScheduleShortJst
import com.example.domain.model.validateGameSchedule
import com.example.ui.components.DateTimeRangePickerSection
import com.example.ui.components.FlexibleNumberInputRow
import com.example.ui.theme.TacticalAmber

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CreateGameScreen(
    viewModel: CreateGameViewModel,
    onBack: () -> Unit,
    onGameCreated: (String) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val draft = state.draft
    val context = LocalContext.current
    val scheduleValidation = validateGameSchedule(draft.startTimeMillis, draft.endTimeMillis)

    var basicExpanded by remember { mutableStateOf(true) }
    var scheduleExpanded by remember { mutableStateOf(true) }
    var captureExpanded by remember { mutableStateOf(false) }
    var locationExpanded by remember { mutableStateOf(false) }
    var transitExpanded by remember { mutableStateOf(false) }
    var missionExpanded by remember { mutableStateOf(false) }
    var showCustomMissionDialog by remember { mutableStateOf(false) }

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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("ゲームを作成") },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            dismissTextTools()
                            onBack()
                        },
                        modifier = Modifier.testTag("create_back_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る")
                    }
                },
            )
        },
        bottomBar = {
            Surface(
                tonalElevation = 4.dp,
                shadowElevation = 6.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val bottomError = state.errorMessage ?: scheduleValidation.summaryError
                    bottomError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    if (state.requiresSignIn) {
                        OutlinedButton(
                            onClick = {
                                dismissTextTools()
                                viewModel.signInWithGoogle(context)
                            },
                            enabled = !state.isSigningIn,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("create_google_signin_button"),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(if (state.isSigningIn) "サインイン中..." else "Googleでサインインして続行")
                        }
                    }
                    Button(
                        onClick = {
                            dismissTextTools()
                            viewModel.createGame(onGameCreated)
                        },
                        enabled = !state.isSubmitting &&
                            !state.requiresSignIn &&
                            draft.title.isNotBlank() &&
                            scheduleValidation.isValid,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("submit_create_game_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = TacticalAmber, contentColor = Color.White),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(Icons.Filled.Check, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (state.isSubmitting) "作成中..." else "待機ルームを作成する",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. 基本情報
            item {
                CollapsibleCategoryCard(
                    title = "1. 基本情報",
                    summary = "${draft.title.ifBlank { "未設定" }} • 鬼${draft.oniCount}名 / 逃走者${draft.runnerCount}名（計${draft.maxPlayers}名）",
                    icon = Icons.Filled.SportsEsports,
                    expanded = basicExpanded,
                    onToggle = {
                        dismissTextTools()
                        basicExpanded = !basicExpanded
                    },
                ) {
                    OutlinedTextField(
                        value = draft.title,
                        onValueChange = viewModel::updateTitle,
                        label = { Text("ゲーム名") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("game_title_input"),
                    )
                    OutlinedTextField(
                        value = draft.areaLabel,
                        onValueChange = viewModel::updateArea,
                        label = { Text("対象エリア") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlexibleNumberInputRow(
                        label = "鬼の人数",
                        unitLabel = "名",
                        value = draft.oniCount,
                        minValue = 1,
                        maxValue = 50,
                        onValueChange = viewModel::updateOniCount,
                        testTag = "create_oni_count_input",
                    )
                    FlexibleNumberInputRow(
                        label = "逃走者の人数",
                        unitLabel = "名",
                        value = draft.runnerCount,
                        minValue = 1,
                        maxValue = 50,
                        onValueChange = viewModel::updateRunnerCount,
                        supportingText = "合計定員: ${draft.maxPlayers}名（鬼${draft.oniCount}名・逃走者${draft.runnerCount}名）。実際の役割・チーム割り当ては待機ルームで行います",
                        testTag = "create_runner_count_input",
                    )
                }
            }

            // 2. ゲーム日時
            item {
                val scheduleSummary = if (draft.startTimeMillis != null && draft.endTimeMillis != null && scheduleValidation.isValid) {
                    "${formatScheduleShortJst(draft.startTimeMillis)} 〜 ${formatScheduleShortJst(draft.endTimeMillis)}（${formatDurationBetweenJa(draft.startTimeMillis, draft.endTimeMillis)}）"
                } else {
                    scheduleValidation.summaryError ?: "日時未設定"
                }
                CollapsibleCategoryCard(
                    title = "2. ゲーム日時",
                    summary = scheduleSummary,
                    icon = Icons.Filled.CalendarToday,
                    expanded = scheduleExpanded,
                    onToggle = {
                        dismissTextTools()
                        scheduleExpanded = !scheduleExpanded
                    },
                ) {
                    DateTimeRangePickerSection(
                        startMillis = draft.startTimeMillis,
                        endMillis = draft.endTimeMillis,
                        onStartMillisChange = viewModel::updateStartTimeMillis,
                        onEndMillisChange = viewModel::updateEndTimeMillis,
                        testTagPrefix = "create_schedule",
                    )
                }
            }

            // 3. 捕獲条件
            item {
                val cr = draft.rules.captureRule
                CollapsibleCategoryCard(
                    title = "3. 捕獲条件",
                    summary = buildString {
                        append("目視確認")
                        if (cr.teamBatchCapture) append(" • チーム一括捕獲")
                        append(" • 逃走者確認で確定")
                    },
                    icon = Icons.Filled.Security,
                    expanded = captureExpanded,
                    onToggle = {
                        dismissTextTools()
                        captureExpanded = !captureExpanded
                    },
                ) {
                    Text(
                        text = "捕獲方法と勝利判定のルールを設定します（各プレイヤーの役割・逃走者チームA〜Dへの割り当ては待機ルームで行います）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SwitchRow(
                        title = "逃走者チーム一括捕獲",
                        subtitle = "ONの場合、捕獲された逃走者チームのメンバー全員を同時に捕獲済みにします",
                        checked = cr.teamBatchCapture,
                        onCheckedChange = { viewModel.updateCaptureRule(teamBatchCapture = it) },
                    )
                    Text(
                        text = "※ 目視による確認後、鬼側が「確保」を押すと対象チームへ確認メッセージが送信され、対象チームの逃走者が「確保を確認する」を押すと確定します。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 4. 位置情報設定
            item {
                val loc = draft.rules.locationRule
                CollapsibleCategoryCard(
                    title = "4. 位置情報・公開ルール",
                    summary = "${loc.publishIntervalMinutes}分間隔スナップショット • GPS ${if (loc.gpsLoggingEnabled) "${loc.gpsUpdateIntervalSeconds}秒" else "OFF"}",
                    icon = Icons.Filled.GpsFixed,
                    expanded = locationExpanded,
                    onToggle = {
                        dismissTextTools()
                        locationExpanded = !locationExpanded
                    },
                ) {
                    FlexibleNumberInputRow(
                        label = "逃走者の位置公開間隔",
                        unitLabel = "分",
                        value = loc.publishIntervalMinutes,
                        minValue = MIN_PUBLISH_INTERVAL_MINUTES,
                        maxValue = MAX_PUBLISH_INTERVAL_MINUTES,
                        onValueChange = viewModel::updatePublishInterval,
                        testTag = "create_publish_interval_input",
                    )
                    Text(
                        text = "時間間隔（${loc.publishIntervalMinutes}分ごと）で逃走者の位置を鬼側へ公開します。地下鉄など測位できない区間では最後に取得した位置（取得時刻付き）を保持します。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SwitchRow(
                        title = "GPS移動経路の記録",
                        subtitle = "終了後の振り返り再生用に端末へ記録します",
                        checked = loc.gpsLoggingEnabled,
                        onCheckedChange = { viewModel.updateGpsLogging(it, loc.gpsUpdateIntervalSeconds) },
                    )
                    if (loc.gpsLoggingEnabled) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(5, 10, 20, 30).forEach { sec ->
                                FilterChip(
                                    selected = loc.gpsUpdateIntervalSeconds == sec,
                                    onClick = { viewModel.updateGpsLogging(true, sec) },
                                    label = { Text("${sec}秒間隔") },
                                )
                            }
                        }
                    }
                }
            }

            // 5. 移動ルール（プレイヤーの自己申告と良識に委ねる合意ルール）
            item {
                val tr = draft.rules.transitRule
                CollapsibleCategoryCard(
                    title = "5. 移動ルール（合意ベース）",
                    summary = if (tr.stationLimitEnabled) "連続乗車 最大${tr.maxConsecutiveStations}駅まで" else "駅数制限なし",
                    icon = Icons.Filled.DirectionsTransit,
                    expanded = transitExpanded,
                    onToggle = {
                        dismissTextTools()
                        transitExpanded = !transitExpanded
                    },
                ) {
                    Text(
                        text = "連続乗車制限はプレイヤー同士の合意ルールとして表示されます。アプリによる駅数計測やGPS監視は行いません。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SwitchRow(
                        title = "連続乗車駅数の上限ルールを設定",
                        subtitle = if (tr.stationLimitEnabled) "1回の乗車で最大 ${tr.maxConsecutiveStations}駅まで" else "制限なし",
                        checked = tr.stationLimitEnabled,
                        onCheckedChange = { viewModel.updateTransitRule(limitEnabled = it) },
                    )
                    if (tr.stationLimitEnabled) {
                        FlexibleNumberInputRow(
                            label = "連続乗車できる上限駅数",
                            unitLabel = "駅",
                            value = tr.maxConsecutiveStations,
                            minValue = MIN_CONSECUTIVE_STATIONS,
                            maxValue = MAX_CONSECUTIVE_STATIONS,
                            onValueChange = { stations -> viewModel.updateTransitRule(maxStations = stations) },
                            testTag = "create_max_stations_input",
                        )
                        SwitchRow(
                            title = "報酬による制限解除を許可",
                            subtitle = "「連続乗車制限を解除」報酬を使用可能にします",
                            checked = tr.tempOverrideAllowed,
                            onCheckedChange = { viewModel.updateTransitRule(overrideAllowed = it) },
                        )
                        if (tr.tempOverrideAllowed) {
                            FlexibleNumberInputRow(
                                label = "制限解除の使用上限回数",
                                unitLabel = "回",
                                value = tr.maxOverrideUses,
                                minValue = MIN_OVERRIDE_USES,
                                maxValue = MAX_OVERRIDE_USES,
                                onValueChange = { uses -> viewModel.updateTransitRule(maxOverrideUses = uses) },
                                testTag = "create_max_override_uses_input",
                            )
                        }
                    }
                    SwitchRow(
                        title = "その他の移動制限メモ",
                        subtitle = "利用可能路線などのルール文言",
                        checked = tr.extraTransitRuleEnabled,
                        onCheckedChange = { viewModel.updateTransitRule(extraEnabled = it) },
                    )
                    if (tr.extraTransitRuleEnabled) {
                        OutlinedTextField(
                            value = tr.extraTransitRuleNote,
                            onValueChange = { viewModel.updateTransitRule(extraNote = it) },
                            label = { Text("移動制限の詳細") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            // 6. ミッション・報酬
            item {
                val mr = draft.rules.missionRule
                CollapsibleCategoryCard(
                    title = "6. ミッション・報酬設定",
                    summary = if (mr.missionsEnabled) "${mr.issueIntervalMinutes}分間隔（最大${mr.maxConcurrentMissions}件） • 報酬${if (mr.rewardsEnabled) "あり" else "なし"}" else "ミッションOFF",
                    icon = Icons.Filled.Flag,
                    expanded = missionExpanded,
                    onToggle = {
                        dismissTextTools()
                        missionExpanded = !missionExpanded
                    },
                ) {
                    SwitchRow(
                        title = "ミッション機能を有効にする",
                        subtitle = "逃走者へ定期的に課題を発行（初期値45分間隔）",
                        checked = mr.missionsEnabled,
                        onCheckedChange = { viewModel.updateMissionRule(enabled = it) },
                    )
                    if (mr.missionsEnabled) {
                        FlexibleNumberInputRow(
                            label = "ミッション発行間隔",
                            unitLabel = "分",
                            value = mr.issueIntervalMinutes,
                            minValue = MIN_MISSION_INTERVAL_MINUTES,
                            maxValue = MAX_MISSION_INTERVAL_MINUTES,
                            onValueChange = { mins -> viewModel.updateMissionRule(intervalMinutes = mins) },
                            testTag = "create_mission_interval_input",
                        )
                        FlexibleNumberInputRow(
                            label = "同時進行できる最大ミッション数",
                            unitLabel = "件",
                            value = mr.maxConcurrentMissions,
                            minValue = MIN_CONCURRENT_MISSIONS,
                            maxValue = MAX_CONCURRENT_MISSIONS,
                            onValueChange = { maxM -> viewModel.updateMissionRule(maxConcurrent = maxM) },
                            testTag = "create_max_concurrent_missions_input",
                        )
                        Text("ミッション選択方式", style = MaterialTheme.typography.labelLarge)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            MissionSelectionMethod.entries.forEach { method ->
                                FilterChip(
                                    selected = mr.selectionMethod == method,
                                    onClick = { viewModel.updateMissionRule(selectionMethod = method) },
                                    label = { Text(method.labelJa) },
                                )
                            }
                        }
                        SwitchRow(
                            title = "達成時の報酬機能を有効にする",
                            subtitle = "位置公開スキップや制限解除などを付与",
                            checked = mr.rewardsEnabled,
                            onCheckedChange = { viewModel.updateMissionRule(rewardsEnabled = it) },
                        )
                        if (mr.rewardsEnabled) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                RewardDrawMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = mr.rewardDrawMode == mode,
                                        onClick = { viewModel.updateMissionRule(rewardDrawMode = mode) },
                                        label = { Text(mode.labelJa) },
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("カスタムミッション (${draft.customMissions.size}件)", style = MaterialTheme.typography.labelLarge)
                            OutlinedButton(
                                onClick = {
                                    dismissTextTools()
                                    showCustomMissionDialog = true
                                }
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text("追加")
                            }
                        }
                        draft.customMissions.forEach { cm ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("${cm.title}（${cm.targetStationName}）", style = MaterialTheme.typography.bodyMedium)
                                IconButton(onClick = { viewModel.removeCustomMission(cm.id) }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "削除")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCustomMissionDialog) {
        CustomMissionBuilderDialog(
            onDismiss = {
                dismissTextTools()
                showCustomMissionDialog = false
            },
            onSave = { title, desc, type, station, reward ->
                dismissTextTools()
                viewModel.addCustomMission(title, desc, type, station, reward)
                showCustomMissionDialog = false
            },
        )
    }
}

@Composable
private fun CollapsibleCategoryCard(
    title: String,
    summary: String,
    icon: ImageVector,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                    Column {
                        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (expanded) "閉じる" else "開く",
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                    content()
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(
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
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomMissionBuilderDialog(
    onDismiss: () -> Unit,
    onSave: (String, String, MissionType, String, RewardType) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf(MissionType.STATION_ARRIVAL) }
    var selectedStation by remember { mutableStateOf("渋谷") }
    var selectedReward by remember { mutableStateOf(RewardType.SKIP_NEXT_LOCATION_PUBLISH) }

    val dialogFocus = LocalFocusManager.current
    val dialogToolbar = LocalTextToolbar.current
    val dialogKeyboard = LocalSoftwareKeyboardController.current
    val clearDialogTextTools: () -> Unit = {
        if (dialogToolbar.status == TextToolbarStatus.Shown) {
            dialogToolbar.hide()
        }
        dialogFocus.clearFocus(force = true)
        dialogKeyboard?.hide()
    }

    AlertDialog(
        onDismissRequest = {
            clearDialogTextTools()
            onDismiss()
        },
        title = { Text("カスタムミッション作成") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("ミッション名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = desc,
                    onValueChange = { desc = it },
                    label = { Text("達成条件・説明") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("対象駅", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TokyoTransitCatalog.yamanoteAndCoreStations.take(6).forEach { st ->
                        FilterChip(
                            selected = selectedStation == st.nameJa,
                            onClick = { selectedStation = st.nameJa },
                            label = { Text(st.nameJa) },
                        )
                    }
                }
                Text("達成報酬", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RewardType.entries.take(3).forEach { rw ->
                        FilterChip(
                            selected = selectedReward == rw,
                            onClick = { selectedReward = rw },
                            label = { Text(rw.titleJa) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    clearDialogTextTools()
                    onSave(title, desc, selectedType, selectedStation, selectedReward)
                },
                enabled = title.isNotBlank(),
            ) { Text("追加する") }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    clearDialogTextTools()
                    onDismiss()
                }
            ) { Text("キャンセル") }
        },
    )
}
