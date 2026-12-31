package com.av123.video.ui.screens.favorites

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.repository.FavoriteGroup
import com.av123.video.data.repository.GroupEditResult
import com.av123.video.data.repository.MAX_FAVORITE_GROUPS
import com.av123.video.data.repository.MAX_FAVORITE_GROUP_NAME_LENGTH
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.AppModalBottomSheet
import com.av123.video.ui.components.appOverlayTextShadow
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.util.rememberAppHaptics
import kotlinx.coroutines.launch

/** 批量管理收藏夹时每个收藏夹的三态：全不在 / 部分在 / 全在 */
internal enum class GroupMembershipTriState {
    NONE,
    PARTIAL,
    ALL
}

internal data class GroupMembershipDiff(
    val toAddGroupIds: Set<Long>,
    val toRemoveGroupIds: Set<Long>
)

/** 计算一组选中视频在每个收藏夹下的初始三态（纯函数，便于单测） */
internal fun resolveGroupTriStates(
    groupIds: Collection<Long>,
    selectedKeys: Set<String>,
    memberships: Map<String, Set<Long>>
): Map<Long, GroupMembershipTriState> {
    if (selectedKeys.isEmpty()) return groupIds.associateWith { GroupMembershipTriState.NONE }
    return groupIds.associateWith { groupId ->
        val hitCount = selectedKeys.count { key -> memberships[key]?.contains(groupId) == true }
        when {
            hitCount == 0 -> GroupMembershipTriState.NONE
            hitCount == selectedKeys.size -> GroupMembershipTriState.ALL
            else -> GroupMembershipTriState.PARTIAL
        }
    }
}

/** 对比初始三态与目标三态，输出需要加入和需要移出的收藏夹集合（PARTIAL 保持原样） */
internal fun computeGroupMembershipDiff(
    initialStates: Map<Long, GroupMembershipTriState>,
    targetStates: Map<Long, GroupMembershipTriState>
): GroupMembershipDiff {
    val toAdd = mutableSetOf<Long>()
    val toRemove = mutableSetOf<Long>()
    targetStates.forEach { (groupId, target) ->
        val initial = initialStates[groupId] ?: GroupMembershipTriState.NONE
        if (target == initial) return@forEach
        when (target) {
            GroupMembershipTriState.ALL -> toAdd += groupId
            GroupMembershipTriState.NONE -> toRemove += groupId
            GroupMembershipTriState.PARTIAL -> Unit
        }
    }
    return GroupMembershipDiff(toAddGroupIds = toAdd, toRemoveGroupIds = toRemove)
}

/** 点击三态复选框的下一个状态：NONE/PARTIAL → ALL，ALL → NONE */
internal fun toggleGroupTriState(current: GroupMembershipTriState): GroupMembershipTriState =
    when (current) {
        GroupMembershipTriState.ALL -> GroupMembershipTriState.NONE
        GroupMembershipTriState.NONE,
        GroupMembershipTriState.PARTIAL -> GroupMembershipTriState.ALL
    }

/**
 * 批量「管理收藏夹」多选三态选择器：
 * - 支持同时加入多个收藏夹、取消勾选移出指定收藏夹，部分视频已在其中时显示横线（保持原样）；
 * - 顶部提供「移出所有收藏夹（放回未分组）」快捷行；
 * - 支持就地新建收藏夹并自动勾上；点「完成」一次事务落库并支持撤销。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FolderPickerSheet(
    groups: List<FavoriteGroup>,
    memberships: Map<String, Set<Long>>,
    selectedVideoIds: Set<String>,
    createGroup: suspend (String) -> GroupEditResult,
    onDismiss: () -> Unit,
    onConfirm: (diff: GroupMembershipDiff) -> Unit
) {
    val haptics = rememberAppHaptics()
    val initialStates = remember(groups, selectedVideoIds, memberships) {
        resolveGroupTriStates(groups.map { it.id }, selectedVideoIds, memberships)
    }
    var targetStates by remember(initialStates) { mutableStateOf(initialStates) }
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val duplicateText = stringResource(R.string.favorites_group_duplicate)
    val limitText = stringResource(
        R.string.favorites_group_limit_reached,
        MAX_FAVORITE_GROUPS
    )

    val allCleared = targetStates.values.all { it == GroupMembershipTriState.NONE }
    val diff = remember(initialStates, targetStates) {
        computeGroupMembershipDiff(initialStates, targetStates)
    }
    val hasChanges = diff.toAddGroupIds.isNotEmpty() || diff.toRemoveGroupIds.isNotEmpty()

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 12.dp)
        ) {
            Text(
                text = stringResource(R.string.favorites_picker_title, selectedVideoIds.size),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = stringResource(R.string.favorites_picker_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
            )

            // 快捷行：全部设为未分组（移出所有收藏夹，但保留收藏）
            if (groups.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AppShapes.Medium)
                        .background(
                            if (allCleared) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                            else MaterialTheme.colorScheme.surfaceContainerLow
                        )
                        .clickable {
                            haptics.tick()
                            targetStates = targetStates.mapValues { GroupMembershipTriState.NONE }
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(
                        AppIcons.Inbox,
                        contentDescription = null,
                        tint = if (allCleared) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.favorites_ungrouped_clear_all),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 10.dp)
                    )
                    if (allCleared) {
                        Icon(
                            AppIcons.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .padding(top = 6.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                if (creating) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = newName,
                            onValueChange = {
                                newName = it.take(MAX_FAVORITE_GROUP_NAME_LENGTH)
                                errorText = null
                            },
                            singleLine = true,
                            isError = errorText != null,
                            supportingText = errorText?.let { message ->
                                { Text(message) }
                            },
                            label = { Text(stringResource(R.string.favorites_group_name_hint)) },
                            modifier = Modifier.weight(1f)
                        )
                        val canSubmit = newName.isNotBlank() && !submitting
                        IconButton(
                            enabled = canSubmit,
                            onClick = {
                                submitting = true
                                scope.launch {
                                    when (val result = createGroup(newName.trim())) {
                                        is GroupEditResult.Success -> {
                                            targetStates = targetStates +
                                                (result.group.id to GroupMembershipTriState.ALL)
                                            creating = false
                                            newName = ""
                                            errorText = null
                                        }
                                        GroupEditResult.DuplicateName -> errorText = duplicateText
                                        GroupEditResult.LimitReached -> errorText = limitText
                                    }
                                    submitting = false
                                }
                            }
                        ) {
                            Icon(
                                AppIcons.Check,
                                contentDescription = stringResource(R.string.favorites_dialog_done),
                                tint = if (canSubmit) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                                }
                            )
                        }
                        IconButton(onClick = {
                            creating = false
                            newName = ""
                            errorText = null
                        }) {
                            Icon(AppIcons.Close, contentDescription = null)
                        }
                    }
                } else if (groups.size < MAX_FAVORITE_GROUPS) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AppShapes.Medium)
                            .clickable {
                                haptics.tick()
                                creating = true
                            }
                            .padding(horizontal = 4.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            AppIcons.CreateNewFolder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stringResource(R.string.favorites_new_group),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 12.dp)
                        )
                    }
                }
                if (groups.isEmpty()) {
                    Text(
                        text = stringResource(R.string.favorites_no_groups_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 6.dp)
                    )
                }
                groups.forEach { group ->
                    val state = targetStates[group.id] ?: GroupMembershipTriState.NONE
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AppShapes.Medium)
                            .clickable {
                                haptics.tick()
                                targetStates = targetStates +
                                    (group.id to toggleGroupTriState(state))
                            }
                            .padding(horizontal = 4.dp, vertical = 10.dp)
                    ) {
                        TriStateCheckboxBox(state = state)
                        Text(
                            text = group.name,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 12.dp)
                        )
                    }
                }
            }
            Button(
                onClick = {
                    haptics.confirm()
                    onConfirm(diff)
                },
                enabled = hasChanges,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
            ) {
                Text(stringResource(R.string.favorites_picker_done))
            }
        }
    }
}

@Composable
private fun TriStateCheckboxBox(state: GroupMembershipTriState) {
    val scheme = MaterialTheme.colorScheme
    val filled = state != GroupMembershipTriState.NONE
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(RoundedCornerShape(6.dp))
            .then(
                if (filled) {
                    Modifier.background(
                        if (state == GroupMembershipTriState.ALL) scheme.primary
                        else scheme.primary.copy(alpha = 0.72f)
                    )
                } else {
                    Modifier.border(1.5.dp, scheme.outline, RoundedCornerShape(6.dp))
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        when (state) {
            GroupMembershipTriState.ALL -> Icon(
                AppIcons.Check,
                contentDescription = null,
                tint = scheme.onPrimary,
                modifier = Modifier.size(14.dp)
            )
            GroupMembershipTriState.PARTIAL -> Box(
                modifier = Modifier
                    .width(10.dp)
                    .height(2.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(scheme.onPrimary)
            )
            GroupMembershipTriState.NONE -> Unit
        }
    }
}

/** 文件夹操作表：导入到此收藏夹（可选）/ 重命名 / 删除收藏夹 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FolderActionsSheet(
    group: FavoriteGroup,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onImportIntoGroup: (() -> Unit)? = null
) {
    AppModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(bottom = 16.dp)
        ) {
            Text(
                text = group.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 8.dp)
            )
            if (onImportIntoGroup != null) {
                SheetActionRow(
                    icon = AppIcons.FileUpload,
                    label = stringResource(R.string.favorites_import_into_group),
                    onClick = onImportIntoGroup
                )
            }
            SheetActionRow(
                icon = AppIcons.DriveFileRenameOutline,
                label = stringResource(R.string.favorites_rename_group),
                onClick = onRename
            )
            SheetActionRow(
                icon = AppIcons.Delete,
                label = stringResource(R.string.favorites_delete_group),
                tint = MaterialTheme.colorScheme.error,
                onClick = onDelete
            )
        }
    }
}

/** 操作表内的可点行 */
@Composable
internal fun SheetActionRow(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.Medium)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Icon(icon, contentDescription = null, tint = tint)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge.copy(shadow = appOverlayTextShadow()),
            color = tint,
            modifier = Modifier.padding(start = 16.dp)
        )
    }
}

/** 新建/重命名收藏夹命名弹窗；重名时就地提示且不关闭 */
@Composable
internal fun GroupNameDialog(
    title: String,
    initialName: String,
    onDismiss: () -> Unit,
    onSubmit: suspend (String) -> GroupEditResult
) {
    var name by remember { mutableStateOf(initialName.take(MAX_FAVORITE_GROUP_NAME_LENGTH)) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val duplicateText = stringResource(R.string.favorites_group_duplicate)
    val limitText = stringResource(
        R.string.favorites_group_limit_reached,
        MAX_FAVORITE_GROUPS
    )
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it.take(MAX_FAVORITE_GROUP_NAME_LENGTH)
                    errorText = null
                },
                singleLine = true,
                isError = errorText != null,
                supportingText = errorText?.let { message ->
                    { Text(message) }
                },
                label = { Text(stringResource(R.string.favorites_group_name_hint)) }
            )
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && !submitting,
                onClick = {
                    submitting = true
                    scope.launch {
                        val result = onSubmit(name.trim())
                        errorText = when (result) {
                            is GroupEditResult.Success -> null
                            GroupEditResult.DuplicateName -> duplicateText
                            GroupEditResult.LimitReached -> limitText
                        }
                        submitting = false
                    }
                }
            ) { Text(stringResource(R.string.favorites_dialog_done)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}
