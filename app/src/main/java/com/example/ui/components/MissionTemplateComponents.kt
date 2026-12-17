package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.TokyoTransitCatalog
import com.example.domain.model.MissionItem
import com.example.domain.model.MissionType
import com.example.domain.model.RewardType

@Composable
fun MissionTemplateSelectionBlock(
    selectedStandardIds: Set<String>,
    customMissions: List<MissionItem>,
    onToggleStandard: (String) -> Unit,
    onSelectAllStandard: () -> Unit,
    onClearStandard: () -> Unit,
    onAddCustomClick: () -> Unit,
    onRemoveCustom: (String) -> Unit,
    modifier: Modifier = Modifier,
    maxTemplates: Int = 30,
    testTagPrefix: String = "create_mission",
) {
    val standardPool = remember { TokyoTransitCatalog.defaultMissionPool() }
    val selectedStandardCount = standardPool.count { it.id in selectedStandardIds }
    val totalSelected = selectedStandardCount + customMissions.size

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "標準ミッション候補（$selectedStandardCount/${standardPool.size}件）",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = onSelectAllStandard,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("全選択") }
                TextButton(
                    onClick = onClearStandard,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("全解除") }
            }
        }

        standardPool.forEach { mission ->
            val checked = mission.id in selectedStandardIds
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (checked) {
                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                },
                border = if (checked) {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f))
                } else {
                    null
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { onToggleStandard(mission.id) }
                    .testTag("${testTagPrefix}_std_${mission.id}"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { onToggleStandard(mission.id) },
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = mission.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "${mission.type.labelJa} • ${mission.targetStationName}駅 • 報酬: ${mission.rewardType.titleJa}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "カスタムミッション（${customMissions.size}件 / 合計 ${totalSelected}/${maxTemplates}）",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                onClick = onAddCustomClick,
                enabled = totalSelected < maxTemplates,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("${testTagPrefix}_add_custom_button"),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("追加")
            }
        }

        customMissions.forEach { cm ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(cm.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "${cm.type.labelJa} • ${cm.targetStationName}駅 • 報酬: ${cm.rewardType.titleJa}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = { onRemoveCustom(cm.id) },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("${testTagPrefix}_remove_custom_${cm.id}"),
                    ) {
                        Icon(Icons.Filled.Delete, contentDescription = "カスタムミッションを削除")
                    }
                }
            }
        }

        if (totalSelected == 0) {
            Text(
                text = "※ ミッション機能が有効なため、標準またはカスタムミッションを1件以上選択してください。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomMissionBuilderDialog(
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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("ミッション名") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_mission_title_input"),
                )
                OutlinedTextField(
                    value = desc,
                    onValueChange = { desc = it },
                    label = { Text("達成条件・説明（任意）") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_mission_desc_input"),
                )
                Text("ミッション種別", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    MissionType.entries.forEach { mType ->
                        FilterChip(
                            selected = selectedType == mType,
                            onClick = { selectedType = mType },
                            label = { Text(mType.labelJa) },
                        )
                    }
                }
                Text("対象駅", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TokyoTransitCatalog.yamanoteAndCoreStations.forEach { st ->
                        FilterChip(
                            selected = selectedStation == st.nameJa,
                            onClick = { selectedStation = st.nameJa },
                            label = { Text(st.nameJa) },
                        )
                    }
                }
                Text("達成報酬", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    RewardType.entries.forEach { rw ->
                        FilterChip(
                            selected = selectedReward == rw,
                            onClick = { selectedReward = rw },
                            label = { Text(rw.titleJa) },
                        )
                    }
                }
                Text(
                    text = "報酬効果: ${selectedReward.descriptionJa}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    clearDialogTextTools()
                    onSave(title, desc, selectedType, selectedStation, selectedReward)
                },
                enabled = title.isNotBlank(),
                modifier = Modifier.testTag("custom_mission_save_button"),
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
