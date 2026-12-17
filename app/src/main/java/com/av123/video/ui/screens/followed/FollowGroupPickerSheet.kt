package com.av123.video.ui.screens.followed

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.AppModalBottomSheet
import com.av123.video.data.repository.FollowGroupEditResult
import com.av123.video.data.repository.FollowedActressGroup
import com.av123.video.data.repository.MAX_FOLLOW_GROUPS
import com.av123.video.data.repository.MAX_FOLLOW_GROUP_NAME_LENGTH
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.util.rememberAppHaptics
import kotlinx.coroutines.launch

/** 分组名字数计数器仅在接近上限时显示，避免输入时干扰 */
private const val GROUP_NAME_COUNTER_THRESHOLD = 20

/** 分组名输入框的辅助文案：优先展示错误，其次在接近上限时展示字数计数 */
private fun groupNameSupportingText(name: String, errorText: String?): (@Composable () -> Unit)? = when {
    errorText != null -> ({ Text(errorText) })
    name.length > GROUP_NAME_COUNTER_THRESHOLD -> ({
        Text(
            stringResource(
                R.string.followed_group_name_counter,
                name.length,
                MAX_FOLLOW_GROUP_NAME_LENGTH
            )
        )
    })
    else -> null
}

/**
 * 关注创作者分组选择器：
 * - 支持未关注时直接选择 0..n 个分组后关注；
 * - 支持已关注时调整所属分组或取消关注；
 * - 支持面板内就地新建分组。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FollowGroupPickerSheet(
    groups: List<FollowedActressGroup>,
    initialGroupIds: Set<Long>,
    isFollowed: Boolean,
    createGroup: suspend (String) -> FollowGroupEditResult,
    onConfirm: (Set<Long>) -> Unit,
    onUnfollow: (() -> Unit)? = null,
    onManageAliases: (() -> Unit)? = null,
    onMergeToOther: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val haptics = rememberAppHaptics()
    val scope = rememberCoroutineScope()
    var selectedGroupIds by remember(initialGroupIds) { mutableStateOf(initialGroupIds) }
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    val duplicateText = stringResource(R.string.followed_group_duplicate)
    val limitText = stringResource(R.string.followed_group_limit_reached, MAX_FOLLOW_GROUPS)

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp)
        ) {
            Text(
                text = stringResource(R.string.followed_picker_title),
                style = MaterialTheme.typography.titleMedium
            )

            FollowGroupOptionRow(
                icon = AppIcons.Inbox,
                label = stringResource(R.string.followed_picker_only),
                selected = selectedGroupIds.isEmpty(),
                onClick = {
                    haptics.tick()
                    selectedGroupIds = emptySet()
                }
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(
                            if (groups.isEmpty()) R.string.followed_picker_no_groups_short
                            else R.string.followed_picker_pick_group
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    if (!creating && groups.size < MAX_FOLLOW_GROUPS) {
                        TextButton(
                            onClick = {
                                haptics.tick()
                                creating = true
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Add,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.followed_new_group),
                                modifier = Modifier.padding(start = 4.dp)
                            )
                        }
                    }
                }

                if (creating) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = newName,
                            onValueChange = {
                                newName = it.take(MAX_FOLLOW_GROUP_NAME_LENGTH)
                                errorText = null
                            },
                            singleLine = true,
                            isError = errorText != null,
                            supportingText = groupNameSupportingText(newName, errorText),
                            label = { Text(stringResource(R.string.followed_group_name_hint)) },
                            modifier = Modifier.weight(1f)
                        )
                        val canSubmit = newName.isNotBlank() && !submitting
                        IconButton(
                            enabled = canSubmit,
                            onClick = {
                                submitting = true
                                scope.launch {
                                    when (val result = createGroup(newName.trim())) {
                                        is FollowGroupEditResult.Success -> {
                                            selectedGroupIds = selectedGroupIds + result.group.id
                                            creating = false
                                            newName = ""
                                            errorText = null
                                        }
                                        FollowGroupEditResult.DuplicateName -> errorText = duplicateText
                                        FollowGroupEditResult.LimitReached -> errorText = limitText
                                    }
                                    submitting = false
                                }
                            }
                        ) {
                            Icon(
                                imageVector = AppIcons.Check,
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
                }

                groups.forEach { group ->
                    val inGroup = group.id in selectedGroupIds
                    FollowGroupOptionRow(
                        icon = AppIcons.Bookmarks,
                        label = group.name,
                        selected = inGroup,
                        onClick = {
                            haptics.tick()
                            selectedGroupIds = if (inGroup) {
                                selectedGroupIds - group.id
                            } else {
                                selectedGroupIds + group.id
                            }
                        }
                    )
                }
            }

            if (onManageAliases != null || onMergeToOther != null) {
                Spacer(Modifier.height(6.dp))
                onManageAliases?.let { open ->
                    FollowSheetActionRow(
                        icon = AppIcons.DeviceHub,
                        label = stringResource(R.string.followed_manage_aliases_action),
                        onClick = {
                            haptics.tick()
                            onDismiss()
                            open()
                        }
                    )
                }
                onMergeToOther?.let { open ->
                    FollowSheetActionRow(
                        icon = AppIcons.SwapHoriz,
                        label = stringResource(R.string.followed_manage_merge_action),
                        onClick = {
                            haptics.tick()
                            onDismiss()
                            open()
                        }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isFollowed && onUnfollow != null) {
                    OutlinedButton(
                        onClick = {
                            haptics.confirm()
                            onUnfollow()
                            onDismiss()
                        },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.followed_unfollow))
                    }
                }
                Button(
                    onClick = {
                        haptics.confirm()
                        onConfirm(selectedGroupIds)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.followed_picker_done))
                }
            }
        }
    }
}

@Composable
private fun FollowGroupOptionRow(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.Medium)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp)
        )
        if (selected) {
            Icon(
                imageVector = AppIcons.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/** 分组长按操作表：重命名 / 删除分组 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FollowGroupActionsSheet(
    group: FollowedActressGroup,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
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
            FollowSheetActionRow(
                icon = AppIcons.DriveFileRenameOutline,
                label = stringResource(R.string.followed_rename_group),
                onClick = onRename
            )
            FollowSheetActionRow(
                icon = AppIcons.Delete,
                label = stringResource(R.string.followed_delete_group),
                tint = MaterialTheme.colorScheme.error,
                onClick = onDelete
            )
        }
    }
}

@Composable
private fun FollowSheetActionRow(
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
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = tint,
            modifier = Modifier.padding(start = 16.dp)
        )
    }
}

/** 新建/重命名关注分组弹窗 */
@Composable
internal fun FollowGroupNameDialog(
    title: String,
    initialName: String,
    onDismiss: () -> Unit,
    onSubmit: suspend (String) -> FollowGroupEditResult
) {
    var name by remember { mutableStateOf(initialName) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val duplicateText = stringResource(R.string.followed_group_duplicate)
    val limitText = stringResource(R.string.followed_group_limit_reached, MAX_FOLLOW_GROUPS)
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it.take(MAX_FOLLOW_GROUP_NAME_LENGTH)
                    errorText = null
                },
                singleLine = true,
                isError = errorText != null,
                supportingText = groupNameSupportingText(name, errorText),
                label = { Text(stringResource(R.string.followed_group_name_hint)) }
            )
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank() && !submitting,
                onClick = {
                    submitting = true
                    scope.launch {
                        when (onSubmit(name.trim())) {
                            is FollowGroupEditResult.Success -> onDismiss()
                            FollowGroupEditResult.DuplicateName -> {
                                errorText = duplicateText
                                submitting = false
                            }
                            FollowGroupEditResult.LimitReached -> {
                                errorText = limitText
                                submitting = false
                            }
                        }
                    }
                }
            ) {
                Text(stringResource(R.string.favorites_dialog_done))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.favorites_clear_confirm_no))
            }
        }
    )
}

@Composable
internal fun DeleteFollowGroupDialog(
    group: FollowedActressGroup,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.followed_delete_group)) },
        text = { Text(stringResource(R.string.followed_delete_group_confirm, group.name)) },
        confirmButton = {
            Button(onClick = {
                onConfirm()
                onDismiss()
            }) {
                Text(stringResource(R.string.favorites_delete_group_confirm_yes))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.favorites_clear_confirm_no))
            }
        }
    )
}
