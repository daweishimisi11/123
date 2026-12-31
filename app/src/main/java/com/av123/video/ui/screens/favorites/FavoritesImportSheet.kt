package com.av123.video.ui.screens.favorites

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.importing.FavoriteImportCodeParser
import com.av123.video.data.importing.ImportPreset
import com.av123.video.data.importing.ImportSourceOption
import com.av123.video.data.repository.FavoriteGroup
import com.av123.video.data.repository.GroupEditResult
import com.av123.video.data.repository.MAX_FAVORITE_GROUPS
import com.av123.video.data.repository.MAX_FAVORITE_GROUP_NAME_LENGTH
import com.av123.video.ui.components.AppDropdownMenu
import com.av123.video.ui.components.AppModalBottomSheet
import com.av123.video.ui.components.appOverlayTextShadow
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.rememberAppHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ImportTargetMode { NEW_GROUP, EXISTING_GROUP }

private data class StrategySlot(
    val option: ImportSourceOption,
    val enabled: Boolean
)

/**
 * 收藏列表批量导入抽屉：
 * - 目标收藏夹：新建收藏夹 / 已有收藏夹（从夹内入口进入时自动预选当前夹）；
 * - 输入方式：粘贴多行文本 / 一键从剪贴板粘贴 / 选择 `.txt` 文件；
 * - 实时编号解析预览（去重、剥离后缀、展示忽略行）；
 * - 版本优先级：快捷预设 + 3 项可勾选/可调序列表（按顺位命中 1 个即停）。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun FavoritesImportSheet(
    groups: List<FavoriteGroup>,
    initialGroupId: Long? = null,
    createGroup: suspend (String) -> GroupEditResult,
    onStartImport: suspend (
        groupId: Long,
        groupName: String,
        codes: List<String>,
        sources: List<ImportSourceOption>
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val haptics = rememberAppHaptics()
    val scope = rememberCoroutineScope()

    val preselectedGroup = remember(groups, initialGroupId) {
        initialGroupId?.let { id -> groups.firstOrNull { it.id == id } }
    }
    var targetMode by remember(preselectedGroup) {
        mutableStateOf(
            if (preselectedGroup != null || groups.isNotEmpty() && initialGroupId != null) {
                ImportTargetMode.EXISTING_GROUP
            } else {
                ImportTargetMode.NEW_GROUP
            }
        )
    }
    var newGroupName by remember { mutableStateOf("") }
    var selectedGroupId by remember(preselectedGroup, groups) {
        mutableStateOf(preselectedGroup?.id ?: groups.firstOrNull()?.id)
    }
    var groupMenuExpanded by remember { mutableStateOf(false) }

    var rawInput by remember { mutableStateOf("") }
    var inputFeedback by remember { mutableStateOf<String?>(null) }
    var groupError by remember { mutableStateOf<String?>(null) }
    var showIgnored by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }

    var slots by remember {
        mutableStateOf(
            ImportSourceOption.DEFAULT_ORDER.map { StrategySlot(it, enabled = true) }
        )
    }

    val parseResult = remember(rawInput) { FavoriteImportCodeParser.parse(rawInput) }
    val enabledSources = remember(slots) { slots.filter { it.enabled }.map { it.option } }

    fun applyPreset(preset: ImportPreset) {
        haptics.tick()
        val disabled = ImportSourceOption.DEFAULT_ORDER.filter { it !in preset.sources }
        slots = preset.sources.map { StrategySlot(it, enabled = true) } +
            disabled.map { StrategySlot(it, enabled = false) }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        stream.bufferedReader(Charsets.UTF_8).readText()
                    }
                }.getOrNull()
            }
            if (loaded == null) {
                inputFeedback = resources.getString(R.string.favorite_import_file_read_failed)
            } else {
                rawInput = if (rawInput.isBlank()) loaded else "$rawInput\n$loaded"
                inputFeedback = null
            }
        }
    }

    val canSubmit = !submitting &&
        parseResult.codes.isNotEmpty() &&
        enabledSources.isNotEmpty() &&
        when (targetMode) {
            ImportTargetMode.NEW_GROUP -> newGroupName.trim().isNotEmpty()
            ImportTargetMode.EXISTING_GROUP -> selectedGroupId != null && groups.any { it.id == selectedGroupId }
        }

    AppModalBottomSheet(onDismissRequest = { if (!submitting) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = stringResource(R.string.favorite_import_sheet_title),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    shadow = appOverlayTextShadow()
                )
            )

            // 1. 目标收藏夹
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.favorite_import_target_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = targetMode == ImportTargetMode.NEW_GROUP,
                        onClick = {
                            haptics.tick()
                            targetMode = ImportTargetMode.NEW_GROUP
                            groupError = null
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                    ) {
                        Text(stringResource(R.string.favorite_import_target_new))
                    }
                    SegmentedButton(
                        selected = targetMode == ImportTargetMode.EXISTING_GROUP,
                        onClick = {
                            haptics.tick()
                            targetMode = ImportTargetMode.EXISTING_GROUP
                            groupError = null
                        },
                        enabled = groups.isNotEmpty(),
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                    ) {
                        Text(stringResource(R.string.favorite_import_target_existing))
                    }
                }

                when (targetMode) {
                    ImportTargetMode.NEW_GROUP -> {
                        OutlinedTextField(
                            value = newGroupName,
                            onValueChange = {
                                newGroupName = it.take(MAX_FAVORITE_GROUP_NAME_LENGTH)
                                groupError = null
                            },
                            placeholder = {
                                Text(stringResource(R.string.favorite_import_new_group_hint))
                            },
                            singleLine = true,
                            isError = groupError != null,
                            supportingText = groupError?.let { msg -> { Text(msg) } },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    ImportTargetMode.EXISTING_GROUP -> {
                        if (groups.isEmpty()) {
                            Text(
                                text = stringResource(R.string.favorite_import_no_groups),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            val scheme = MaterialTheme.colorScheme
                            val density = LocalDensity.current
                            val selectedGroup = groups.firstOrNull { it.id == selectedGroupId }
                            var anchorWidthPx by remember { mutableIntStateOf(0) }
                            var anchorHeightPx by remember { mutableIntStateOf(0) }
                            val triggerBorderColor by animateColorAsState(
                                targetValue = if (groupMenuExpanded) {
                                    scheme.primary
                                } else {
                                    scheme.outline.copy(alpha = 0.6f)
                                },
                                animationSpec = Motion.MorphColorSpring,
                                label = "groupTriggerBorder"
                            )
                            val arrowRotation = animateFloatAsState(
                                targetValue = if (groupMenuExpanded) 180f else 0f,
                                animationSpec = Motion.Overlay,
                                label = "groupTriggerArrow"
                            )
                            val triggerWidthDp = with(density) { anchorWidthPx.toDp() }
                            val triggerHeightDp = with(density) { anchorHeightPx.toDp() }
                            val menuOffset = if (anchorHeightPx > 0) {
                                DpOffset(0.dp, triggerHeightDp + 4.dp)
                            } else {
                                DpOffset(0.dp, 0.dp)
                            }

                            Box(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onSizeChanged { size ->
                                            anchorWidthPx = size.width
                                            anchorHeightPx = size.height
                                        }
                                        .clip(AppShapes.Medium)
                                        .border(
                                            width = if (groupMenuExpanded) 1.5.dp else 1.dp,
                                            color = triggerBorderColor,
                                            shape = AppShapes.Medium
                                        )
                                        .clickable {
                                            haptics.tick()
                                            groupMenuExpanded = !groupMenuExpanded
                                        }
                                        .padding(horizontal = 14.dp, vertical = 12.dp)
                                ) {
                                    Icon(
                                        AppIcons.Folder,
                                        contentDescription = null,
                                        tint = scheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = selectedGroup?.name
                                            ?: stringResource(R.string.favorite_import_select_group_hint),
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        AppIcons.KeyboardArrowDown,
                                        contentDescription = null,
                                        tint = if (groupMenuExpanded) {
                                            scheme.primary
                                        } else {
                                            scheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.graphicsLayer {
                                            rotationZ = arrowRotation.value
                                        }
                                    )
                                }
                                AppDropdownMenu(
                                    expanded = groupMenuExpanded,
                                    onDismissRequest = { groupMenuExpanded = false },
                                    offset = menuOffset,
                                    shape = AppShapes.Large,
                                    border = BorderStroke(
                                        width = 0.5.dp,
                                        color = scheme.outlineVariant.copy(alpha = 0.32f)
                                    ),
                                    modifier = if (anchorWidthPx > 0) {
                                        Modifier.width(triggerWidthDp)
                                    } else {
                                        Modifier
                                    }
                                ) {
                                    groups.forEach { group ->
                                        val isSelected = group.id == selectedGroupId
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .then(
                                                    if (anchorWidthPx > 0) {
                                                        Modifier.width(triggerWidthDp)
                                                    } else {
                                                        Modifier.fillMaxWidth()
                                                    }
                                                )
                                                .padding(horizontal = 6.dp, vertical = 1.dp)
                                                .clip(AppShapes.Small)
                                                .background(
                                                    if (isSelected) {
                                                        scheme.primary.copy(alpha = 0.10f)
                                                    } else {
                                                        Color.Transparent
                                                    }
                                                )
                                                .clickable {
                                                    haptics.tick()
                                                    selectedGroupId = group.id
                                                    groupError = null
                                                    groupMenuExpanded = false
                                                }
                                                .padding(horizontal = 8.dp, vertical = 11.dp)
                                        ) {
                                            Icon(
                                                imageVector = AppIcons.Folder,
                                                contentDescription = null,
                                                tint = if (isSelected) {
                                                    scheme.primary
                                                } else {
                                                    scheme.onSurfaceVariant
                                                },
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(Modifier.width(10.dp))
                                            Text(
                                                text = group.name,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    fontWeight = if (isSelected) {
                                                        FontWeight.SemiBold
                                                    } else {
                                                        FontWeight.Normal
                                                    },
                                                    shadow = appOverlayTextShadow()
                                                ),
                                                color = if (isSelected) {
                                                    scheme.primary
                                                } else {
                                                    scheme.onSurface
                                                },
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (isSelected) {
                                                Spacer(Modifier.width(8.dp))
                                                Icon(
                                                    imageVector = AppIcons.Check,
                                                    contentDescription = null,
                                                    tint = scheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. 输入区与快捷读取
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.favorite_import_input_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = {
                            haptics.tick()
                            val pasted = readClipboardPlainText(context)
                            if (pasted.isNullOrBlank()) {
                                inputFeedback = resources.getString(R.string.favorite_import_clipboard_empty)
                            } else {
                                rawInput = if (rawInput.isBlank()) pasted else "$rawInput\n$pasted"
                                inputFeedback = null
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            AppIcons.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.favorite_import_paste_clipboard),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            haptics.tick()
                            filePicker.launch(arrayOf("text/plain", "text/*"))
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            AppIcons.DescriptionOutline,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.favorite_import_pick_txt),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                OutlinedTextField(
                    value = rawInput,
                    onValueChange = {
                        rawInput = it
                        inputFeedback = null
                    },
                    placeholder = {
                        Text(stringResource(R.string.favorite_import_input_hint))
                    },
                    minLines = 4,
                    maxLines = 7,
                    modifier = Modifier.fillMaxWidth()
                )
                inputFeedback?.let { feedback ->
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                // 实时解析预览
                if (rawInput.isNotBlank()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AppShapes.Medium)
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.favorite_import_preview_summary,
                                    parseResult.codes.size
                                ),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                            if (parseResult.duplicateCount > 0) {
                                Text(
                                    text = stringResource(
                                        R.string.favorite_import_preview_dup,
                                        parseResult.duplicateCount
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (parseResult.ignoredLines.isNotEmpty()) {
                                Text(
                                    text = stringResource(
                                        R.string.favorite_import_preview_ignored,
                                        parseResult.ignoredLines.size
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.85f)
                                )
                            }
                        }
                        if (parseResult.ignoredLines.isNotEmpty()) {
                            TextButton(
                                onClick = { showIgnored = !showIgnored },
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.heightIn(min = 28.dp)
                            ) {
                                Text(
                                    text = stringResource(
                                        if (showIgnored) R.string.favorite_import_preview_hide_ignored
                                        else R.string.favorite_import_preview_show_ignored
                                    ),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            if (showIgnored) {
                                Text(
                                    text = parseResult.ignoredLines.take(20).joinToString("\n"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 6,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // 3. 版本优先级（快捷预设 + 3 项可勾选/可排序）
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.favorite_import_strategy_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    val presetItems = listOf(
                        ImportPreset.LTX_FIRST to R.string.favorite_import_preset_ltx_first,
                        ImportPreset.AV123_UNCENSORED_FIRST to R.string.favorite_import_preset_123u_first,
                        ImportPreset.AV123_CENSORED_FIRST to R.string.favorite_import_preset_123c_first,
                        ImportPreset.LTX_ONLY to R.string.favorite_import_preset_ltx_only
                    )
                    presetItems.forEach { (preset, labelRes) ->
                        FilterChip(
                            selected = enabledSources == preset.sources,
                            onClick = { applyPreset(preset) },
                            label = { Text(stringResource(labelRes)) }
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AppShapes.Medium)
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                            shape = AppShapes.Medium
                        )
                        .padding(vertical = 4.dp)
                ) {
                    slots.forEachIndexed { index, slot ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    haptics.tick()
                                    val next = slots.toMutableList()
                                    next[index] = slot.copy(enabled = !slot.enabled)
                                    slots = next
                                }
                                .padding(start = 6.dp, end = 6.dp, top = 2.dp, bottom = 2.dp)
                        ) {
                            Checkbox(
                                checked = slot.enabled,
                                onCheckedChange = { checked ->
                                    haptics.tick()
                                    val next = slots.toMutableList()
                                    next[index] = slot.copy(enabled = checked)
                                    slots = next
                                }
                            )
                            Text(
                                text = "${index + 1}. ${stringResource(sourceLabelRes(slot.option))}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (slot.enabled) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    haptics.tick()
                                    val next = slots.toMutableList()
                                    val prev = next[index - 1]
                                    next[index - 1] = next[index]
                                    next[index] = prev
                                    slots = next
                                },
                                enabled = index > 0,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    AppIcons.KeyboardArrowDown,
                                    contentDescription = stringResource(R.string.favorite_import_move_up),
                                    modifier = Modifier
                                        .size(20.dp)
                                        .rotate(180f)
                                )
                            }
                            IconButton(
                                onClick = {
                                    haptics.tick()
                                    val next = slots.toMutableList()
                                    val following = next[index + 1]
                                    next[index + 1] = next[index]
                                    next[index] = following
                                    slots = next
                                },
                                enabled = index < slots.lastIndex,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    AppIcons.KeyboardArrowDown,
                                    contentDescription = stringResource(R.string.favorite_import_move_down),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                if (enabledSources.isEmpty()) {
                    Text(
                        text = stringResource(R.string.favorite_import_strategy_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    Text(
                        text = stringResource(R.string.favorite_import_replace_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 4. 提交按钮
            Button(
                onClick = {
                    if (!canSubmit) return@Button
                    haptics.confirm()
                    submitting = true
                    groupError = null
                    scope.launch {
                        val targetGroup: FavoriteGroup? = when (targetMode) {
                            ImportTargetMode.NEW_GROUP -> {
                                when (val result = createGroup(newGroupName.trim())) {
                                    is GroupEditResult.Success -> result.group
                                    GroupEditResult.DuplicateName -> {
                                        groupError = resources.getString(R.string.favorites_group_duplicate)
                                        null
                                    }
                                    GroupEditResult.LimitReached -> {
                                        groupError = resources.getString(
                                            R.string.favorites_group_limit_reached,
                                            MAX_FAVORITE_GROUPS
                                        )
                                        null
                                    }
                                }
                            }
                            ImportTargetMode.EXISTING_GROUP -> {
                                groups.firstOrNull { it.id == selectedGroupId }.also {
                                    if (it == null) {
                                        groupError = resources.getString(R.string.favorite_import_group_required)
                                    }
                                }
                            }
                        }
                        if (targetGroup == null) {
                            submitting = false
                            return@launch
                        }
                        onStartImport(
                            targetGroup.id,
                            targetGroup.name,
                            parseResult.codes,
                            enabledSources
                        )
                        submitting = false
                        onDismiss()
                    }
                },
                enabled = canSubmit,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(
                    text = stringResource(
                        R.string.favorite_import_start_action,
                        parseResult.codes.size
                    )
                )
            }
        }
    }
}

private fun readClipboardPlainText(context: Context): String? {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val clip = cm.primaryClip ?: return null
    if (clip.itemCount <= 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()
}

internal fun sourceLabelRes(option: ImportSourceOption): Int = when (option) {
    ImportSourceOption.LTX -> R.string.favorite_import_source_ltx
    ImportSourceOption.AV123_UNCENSORED -> R.string.favorite_import_source_123u
    ImportSourceOption.AV123_CENSORED -> R.string.favorite_import_source_123c
}
