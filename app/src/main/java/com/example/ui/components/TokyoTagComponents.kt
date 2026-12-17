package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.GpsNotFixed
import androidx.compose.material.icons.filled.GpsOff
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.GameEvent
import com.example.domain.model.GameTeam
import com.example.domain.model.GpsLogPoint
import com.example.domain.model.GpsSignalState
import com.example.domain.model.GpsStatus
import com.example.domain.model.MissionItem
import com.example.domain.model.PlayerParticipant
import com.example.domain.model.PlayerRole
import com.example.domain.model.PublishedLocationSnapshot
import com.example.domain.model.RewardItem
import com.example.domain.model.SyncState
import com.example.domain.model.buildJstDateTimeMillis
import com.example.domain.model.defaultSchedulePair
import com.example.domain.model.extractJstDateTimeParts
import com.example.domain.model.formatDurationBetweenJa
import com.example.domain.model.formatDurationJa
import com.example.domain.model.formatJstDateLabel
import com.example.domain.model.formatJstTimeLabel
import com.example.domain.model.jstDateToUtcMidnightMillis
import com.example.domain.model.utcMidnightMillisToJstDate
import com.example.domain.model.validateGameSchedule
import com.example.ui.map.MapCoordinate
import com.example.ui.map.MapMarkerSpec
import com.example.ui.map.MapPolylineSpec
import com.example.ui.map.OsmTileConfig
import com.example.ui.map.TokyoOsmMapView
import com.example.ui.map.buildTacticalMapOverlay
import com.example.ui.screens.game.UiGpsDisplayState
import com.example.ui.theme.OniRedContainer
import com.example.ui.theme.OniRedTextOnContainer
import com.example.ui.theme.RunnerTealContainer
import com.example.ui.theme.RunnerTealTextOnContainer
import com.example.ui.theme.StatusErrorRed
import com.example.ui.theme.StatusOfflineGray
import com.example.ui.theme.StatusOnlineGreen
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.TacticalAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RoleBadge(
    role: PlayerRole,
    isCaptured: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val bgColor = when {
        isCaptured -> MaterialTheme.colorScheme.surfaceVariant
        role == PlayerRole.ONI -> OniRedContainer
        else -> RunnerTealContainer
    }
    val fgColor = when {
        isCaptured -> MaterialTheme.colorScheme.onSurfaceVariant
        role == PlayerRole.ONI -> OniRedTextOnContainer
        else -> RunnerTealTextOnContainer
    }
    val icon = if (role == PlayerRole.ONI) Icons.Filled.Visibility else Icons.Filled.DirectionsRun
    val text = when {
        isCaptured -> "捕獲済み"
        role == PlayerRole.ONI -> "鬼"
        else -> "逃走者"
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = bgColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = text,
                tint = fgColor,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = fgColor,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
fun SyncStatusPill(
    syncState: SyncState,
    unsyncedCount: Int = 0,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val (bg, fg, icon) = when (syncState) {
        SyncState.LOCAL_DEMO -> Triple(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            Icons.Filled.Science,
        )
        SyncState.ONLINE -> Triple(
            StatusOnlineGreen.copy(alpha = 0.14f),
            StatusOnlineGreen,
            Icons.Filled.CloudDone,
        )
        SyncState.SYNCING -> Triple(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            Icons.Filled.CloudSync,
        )
        SyncState.OFFLINE -> Triple(
            StatusOfflineGray.copy(alpha = 0.18f),
            MaterialTheme.colorScheme.onSurface,
            Icons.Filled.CloudOff,
        )
        SyncState.SYNC_ERROR -> Triple(
            StatusErrorRed.copy(alpha = 0.16f),
            StatusErrorRed,
            Icons.Filled.ErrorOutline,
        )
        SyncState.UNSENT_DATA -> Triple(
            StatusWarningAmber.copy(alpha = 0.18f),
            StatusWarningAmber,
            Icons.Filled.CloudSync,
        )
    }

    val label = if (unsyncedCount > 0 && syncState == SyncState.OFFLINE) {
        "通信切断中・端末保存(${unsyncedCount}件)"
    } else {
        syncState.labelJa
    }

    Surface(
        modifier = modifier.then(
            if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
        ),
        shape = RoundedCornerShape(50),
        color = bg,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = fg,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
fun GpsStatusPill(
    gpsStatus: GpsStatus,
    displayState: UiGpsDisplayState? = null,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val accText = gpsStatus.lastAccuracyMeters?.let { " ±${it.toInt()}m" } ?: ""
    val (bg, fg, icon, label) = if (displayState != null) {
        when (displayState) {
            UiGpsDisplayState.PermissionDenied -> listOf(
                StatusErrorRed.copy(alpha = 0.16f),
                StatusErrorRed,
                Icons.Filled.GpsOff,
                "位置情報の権限なし",
            )
            UiGpsDisplayState.LocationDisabled -> listOf(
                StatusErrorRed.copy(alpha = 0.16f),
                StatusErrorRed,
                Icons.Filled.GpsOff,
                "端末GPSオフ",
            )
            UiGpsDisplayState.NormalActive -> listOf(
                StatusOnlineGreen.copy(alpha = 0.14f),
                StatusOnlineGreen,
                Icons.Filled.GpsFixed,
                "GPS有効$accText",
            )
            is UiGpsDisplayState.Unstable -> listOf(
                StatusWarningAmber.copy(alpha = 0.18f),
                StatusWarningAmber,
                Icons.Filled.GpsNotFixed,
                displayState.message,
            )
            is UiGpsDisplayState.SignalLost -> listOf(
                StatusWarningAmber.copy(alpha = 0.18f),
                StatusWarningAmber,
                Icons.Filled.GpsNotFixed,
                displayState.message,
            )
            UiGpsDisplayState.Hidden -> listOf(
                StatusOfflineGray.copy(alpha = 0.16f),
                MaterialTheme.colorScheme.onSurfaceVariant,
                Icons.Filled.GpsOff,
                "GPS待機中",
            )
        }
    } else {
        when (gpsStatus.signalState) {
            GpsSignalState.PERMISSION_DENIED -> listOf(
                StatusErrorRed.copy(alpha = 0.16f),
                StatusErrorRed,
                Icons.Filled.GpsOff,
                "位置情報の権限なし",
            )
            GpsSignalState.SIGNAL_LOST -> listOf(
                StatusWarningAmber.copy(alpha = 0.18f),
                StatusWarningAmber,
                Icons.Filled.GpsNotFixed,
                "GPS信号を取得できません",
            )
            GpsSignalState.WEAK_SIGNAL -> listOf(
                StatusWarningAmber.copy(alpha = 0.18f),
                StatusWarningAmber,
                Icons.Filled.GpsNotFixed,
                "GPS信号が弱い$accText",
            )
            GpsSignalState.ACTIVE -> listOf(
                StatusOnlineGreen.copy(alpha = 0.14f),
                StatusOnlineGreen,
                Icons.Filled.GpsFixed,
                "GPS取得中$accText",
            )
            GpsSignalState.ACQUIRING -> listOf(
                MaterialTheme.colorScheme.secondaryContainer,
                MaterialTheme.colorScheme.onSecondaryContainer,
                Icons.Filled.GpsNotFixed,
                "GPS測位中...",
            )
            GpsSignalState.STOPPED, GpsSignalState.IDLE -> listOf(
                StatusOfflineGray.copy(alpha = 0.16f),
                MaterialTheme.colorScheme.onSurfaceVariant,
                Icons.Filled.GpsOff,
                gpsStatus.signalState.labelJa,
            )
        }
    }

    Surface(
        modifier = modifier
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .testTag("gps_status_pill"),
        shape = RoundedCornerShape(50),
        color = bg as Color,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = icon as androidx.compose.ui.graphics.vector.ImageVector,
                contentDescription = label as String,
                tint = fg as Color,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/**
 * すべての報酬・特殊権利の使用前に必ず表示する共通確認ダイアログ
 */
@Composable
fun RewardUsageConfirmationDialog(
    reward: RewardItem,
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val nextRemaining = (reward.remainingUses - 1).coerceAtLeast(0)
    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        icon = {
            Icon(
                imageVector = Icons.Filled.CardGiftcard,
                contentDescription = null,
                tint = TacticalAmber,
            )
        },
        title = {
            Text(
                text = "権利を使用しますか？",
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = reward.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = reward.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "消費回数: 1回（使用後の残り: ${nextRemaining}回）",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(
                            text = "※ 使用確定後は取り消すことができません。通信エラー時は回数は消費されません。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isSubmitting && reward.remainingUses > 0,
                colors = ButtonDefaults.buttonColors(containerColor = TacticalAmber, contentColor = Color.White),
                modifier = Modifier.testTag("confirm_use_reward_button"),
            ) {
                Text(if (isSubmitting) "送信中..." else "使用する")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSubmitting,
                modifier = Modifier.testTag("cancel_use_reward_button"),
            ) {
                Text("キャンセル")
            }
        },
    )
}

@Composable
fun TokyoTacticalMapCanvas(
    modifier: Modifier = Modifier,
    viewerRole: PlayerRole? = null,
    selfPlayer: PlayerParticipant? = null,
    teamMates: List<PlayerParticipant> = emptyList(),
    oniPlayers: List<PlayerParticipant> = emptyList(),
    showOniLocations: Boolean = false,
    publishedSnapshots: List<PublishedLocationSnapshot> = emptyList(),
    capturedTeamIds: Set<String> = emptySet(),
    capturedPlayerIds: Set<String> = emptySet(),
    teams: List<GameTeam> = emptyList(),
    activeMissions: List<MissionItem> = emptyList(),
    playbackLogsByPlayer: Map<String, List<GpsLogPoint>> = emptyMap(),
    playbackProgress: Float = 1f,
    playbackEvents: List<GameEvent> = emptyList(),
    playerColors: Map<String, Color> = emptyMap(),
    teamColors: Map<String, Long> = emptyMap(),
    extraMarkers: List<MapMarkerSpec> = emptyList(),
    extraPolylines: List<MapPolylineSpec> = emptyList(),
    userLocation: MapCoordinate? = null,
    initialCenter: MapCoordinate = OsmTileConfig.TOKYO_STATION_COORDINATE,
    initialZoom: Double = OsmTileConfig.DEFAULT_ZOOM,
    nowMillis: Long = System.currentTimeMillis(),
    publishIntervalMinutes: Int = 15,
) {
    val overlayData = remember(
        viewerRole,
        selfPlayer,
        teamMates,
        oniPlayers,
        showOniLocations,
        publishedSnapshots,
        capturedTeamIds,
        capturedPlayerIds,
        teams,
        activeMissions,
        playbackLogsByPlayer,
        playbackProgress,
        playbackEvents,
        playerColors,
        teamColors,
        extraMarkers,
        extraPolylines,
        nowMillis,
        publishIntervalMinutes,
    ) {
        buildTacticalMapOverlay(
            viewerRole = viewerRole,
            selfPlayer = selfPlayer,
            teamMates = teamMates,
            oniPlayers = oniPlayers,
            showOniLocations = showOniLocations,
            publishedSnapshots = publishedSnapshots,
            capturedTeamIds = capturedTeamIds,
            capturedPlayerIds = capturedPlayerIds,
            teams = teams,
            activeMissions = activeMissions,
            playbackLogsByPlayer = playbackLogsByPlayer,
            playbackProgress = playbackProgress,
            playbackEvents = playbackEvents,
            playerColors = playerColors,
            teamColors = teamColors,
            extraMarkers = extraMarkers,
            extraPolylines = extraPolylines,
            nowMillis = nowMillis,
            publishIntervalMinutes = publishIntervalMinutes,
        )
    }

    TokyoOsmMapView(
        overlayData = overlayData,
        modifier = modifier,
        initialCenter = initialCenter,
        initialZoom = initialZoom,
        userLocation = userLocation,
    )
}

private enum class SchedulePickerTarget {
    START_DATE,
    START_TIME,
    END_DATE,
    END_TIME,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateTimeRangePickerSection(
    startMillis: Long?,
    endMillis: Long?,
    onStartMillisChange: (Long?) -> Unit,
    onEndMillisChange: (Long?) -> Unit,
    modifier: Modifier = Modifier,
    testTagPrefix: String = "schedule",
) {
    val validation = validateGameSchedule(startMillis, endMillis)
    var activePicker by remember { mutableStateOf<SchedulePickerTarget?>(null) }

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

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 開始日時
        ScheduleEndpointBlock(
            title = "開始日時（日本時間）",
            millis = startMillis,
            errorText = validation.startError,
            dateButtonTag = "${testTagPrefix}_start_date_button",
            timeButtonTag = "${testTagPrefix}_start_time_button",
            errorTag = "${testTagPrefix}_start_error_text",
            onPickDate = {
                dismissTextTools()
                activePicker = SchedulePickerTarget.START_DATE
            },
            onPickTime = {
                dismissTextTools()
                activePicker = SchedulePickerTarget.START_TIME
            },
        )

        // 終了日時
        ScheduleEndpointBlock(
            title = "終了日時（日本時間）",
            millis = endMillis,
            errorText = validation.endError,
            dateButtonTag = "${testTagPrefix}_end_date_button",
            timeButtonTag = "${testTagPrefix}_end_time_button",
            errorTag = "${testTagPrefix}_end_error_text",
            onPickDate = {
                dismissTextTools()
                activePicker = SchedulePickerTarget.END_DATE
            },
            onPickTime = {
                dismissTextTools()
                activePicker = SchedulePickerTarget.END_TIME
            },
        )

        // 自動計算されたゲーム時間（表示専用）
        if (startMillis != null && endMillis != null && validation.isValid) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "ゲーム時間（自動計算）",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    Text(
                        text = formatDurationBetweenJa(startMillis, endMillis),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.testTag("${testTagPrefix}_computed_duration_text"),
                    )
                }
            }
        }
    }

    when (activePicker) {
        SchedulePickerTarget.START_DATE, SchedulePickerTarget.END_DATE -> {
            val isStart = activePicker == SchedulePickerTarget.START_DATE
            val baseMillis = (if (isStart) startMillis else endMillis)
                ?: defaultSchedulePair().let { if (isStart) it.first else it.second }
            val parts = extractJstDateTimeParts(baseMillis)
            val datePickerState = rememberDatePickerState(
                initialSelectedDateMillis = jstDateToUtcMidnightMillis(
                    parts.year,
                    parts.month,
                    parts.dayOfMonth,
                ),
            )
            DatePickerDialog(
                onDismissRequest = { activePicker = null },
                confirmButton = {
                    Button(
                        onClick = {
                            val pickedUtc = datePickerState.selectedDateMillis
                            if (pickedUtc != null) {
                                val (y, m, d) = utcMidnightMillisToJstDate(pickedUtc)
                                val nextMillis = buildJstDateTimeMillis(y, m, d, parts.hour, parts.minute)
                                if (isStart) onStartMillisChange(nextMillis) else onEndMillisChange(nextMillis)
                            }
                            activePicker = null
                        },
                        enabled = datePickerState.selectedDateMillis != null,
                    ) {
                        Text("決定")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { activePicker = null }) {
                        Text("キャンセル")
                    }
                },
            ) {
                DatePicker(state = datePickerState)
            }
        }

        SchedulePickerTarget.START_TIME, SchedulePickerTarget.END_TIME -> {
            val isStart = activePicker == SchedulePickerTarget.START_TIME
            val baseMillis = (if (isStart) startMillis else endMillis)
                ?: defaultSchedulePair().let { if (isStart) it.first else it.second }
            val parts = extractJstDateTimeParts(baseMillis)
            val timePickerState = rememberTimePickerState(
                initialHour = parts.hour,
                initialMinute = parts.minute,
                is24Hour = true,
            )
            AlertDialog(
                onDismissRequest = { activePicker = null },
                title = { Text(if (isStart) "開始時刻を選択" else "終了時刻を選択") },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        TimePicker(state = timePickerState)
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val nextMillis = buildJstDateTimeMillis(
                                year = parts.year,
                                month = parts.month,
                                dayOfMonth = parts.dayOfMonth,
                                hour = timePickerState.hour,
                                minute = timePickerState.minute,
                            )
                            if (isStart) onStartMillisChange(nextMillis) else onEndMillisChange(nextMillis)
                            activePicker = null
                        },
                    ) {
                        Text("決定")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { activePicker = null }) {
                        Text("キャンセル")
                    }
                },
            )
        }

        null -> Unit
    }
}

@Composable
private fun ScheduleEndpointBlock(
    title: String,
    millis: Long?,
    errorText: String?,
    dateButtonTag: String,
    timeButtonTag: String,
    errorTag: String,
    onPickDate: () -> Unit,
    onPickTime: () -> Unit,
) {
    val hasError = !errorText.isNullOrBlank()
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (hasError) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        },
        border = if (hasError) BorderStroke(1.dp, MaterialTheme.colorScheme.error) else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = if (hasError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onPickDate,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1.35f)
                        .heightIn(min = 52.dp)
                        .testTag(dateButtonTag),
                ) {
                    Icon(Icons.Filled.CalendarToday, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = millis?.let(::formatJstDateLabel) ?: "年月日を選択",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = onPickTime,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(0.95f)
                        .heightIn(min = 52.dp)
                        .testTag(timeButtonTag),
                ) {
                    Icon(Icons.Filled.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = millis?.let(::formatJstTimeLabel) ?: "時刻を選択",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (hasError) {
                Text(
                    text = errorText ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag(errorTag),
                )
            }
        }
    }
}

@Composable
fun FlexibleNumberInputRow(
    label: String,
    unitLabel: String,
    value: Int,
    minValue: Int,
    maxValue: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    step: Int = 1,
    testTag: String = "",
) {
    val safeMin = minValue.coerceAtMost(maxValue)
    val safeMax = maxValue.coerceAtLeast(safeMin)
    var text by remember { mutableStateOf(value.toString()) }
    var isFocused by remember { mutableStateOf(false) }

    LaunchedEffect(value, safeMin, safeMax, isFocused) {
        if (!isFocused && text.toIntOrNull() != value) {
            text = value.toString()
        }
    }

    val parsed = text.toIntOrNull()
    val isOutOfRange = isFocused && (parsed == null || parsed < safeMin || parsed > safeMax)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${safeMin}〜${safeMax}${unitLabel}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedIconButton(
                onClick = {
                    val next = (value - step).coerceIn(safeMin, safeMax)
                    text = next.toString()
                    onValueChange(next)
                },
                enabled = value > safeMin,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(Icons.Filled.Remove, contentDescription = "${label}を減らす")
            }
            OutlinedTextField(
                value = text,
                onValueChange = { raw ->
                    val maxDigits = (safeMax.toString().length + 1).coerceAtLeast(2)
                    val digits = raw.filter { it.isDigit() }.take(maxDigits)
                    text = digits
                    digits.toIntOrNull()?.let { num ->
                        if (num in safeMin..safeMax) {
                            onValueChange(num)
                        }
                    }
                },
                singleLine = true,
                isError = isOutOfRange,
                suffix = { Text(unitLabel) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { focusState ->
                        isFocused = focusState.isFocused
                        if (!focusState.isFocused) {
                            val committed = (text.toIntOrNull() ?: value).coerceIn(safeMin, safeMax)
                            text = committed.toString()
                            if (committed != value) {
                                onValueChange(committed)
                            }
                        }
                    }
                    .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier),
            )
            OutlinedIconButton(
                onClick = {
                    val next = (value + step).coerceIn(safeMin, safeMax)
                    text = next.toString()
                    onValueChange(next)
                },
                enabled = value < safeMax,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(Icons.Filled.Add, contentDescription = "${label}を増やす")
            }
        }
        if (isOutOfRange) {
            Text(
                text = "${safeMin}〜${safeMax}${unitLabel}の範囲で入力してください",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        } else if (!supportingText.isNullOrBlank()) {
            Text(
                text = supportingText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

fun formatClockTime(millis: Long): String {
    val sdf = SimpleDateFormat("HH:mm", Locale.JAPAN)
    return sdf.format(Date(millis))
}

fun formatDateTime(millis: Long): String {
    val sdf = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.JAPAN)
    return sdf.format(Date(millis))
}

fun formatCountdown(remainingMillis: Long): String {
    val safe = remainingMillis.coerceAtLeast(0L) / 1000L
    val d = safe / 86_400L
    val h = (safe % 86_400L) / 3600L
    val m = (safe % 3600L) / 60L
    val s = safe % 60L
    return if (d > 0L) {
        String.format(Locale.US, "%d日 %02d:%02d:%02d", d, h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }
}

fun formatDurationMinutes(startMillis: Long, endMillis: Long): String {
    val mins = ((endMillis - startMillis).coerceAtLeast(0L) / 60_000L).toInt()
    return formatDurationJa(mins)
}

