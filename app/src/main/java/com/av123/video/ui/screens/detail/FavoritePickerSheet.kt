package com.av123.video.ui.screens.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.repository.FavoriteGroup
import com.av123.video.data.repository.GroupEditResult
import com.av123.video.data.repository.MAX_FAVORITE_GROUPS
import com.av123.video.data.repository.MAX_FAVORITE_GROUP_NAME_LENGTH
import com.av123.video.ui.components.AppModalBottomSheet
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.util.rememberAppHaptics
import kotlinx.coroutines.launch

/**
 * 详情页「收藏到」弹层（即时保存 + 多对多）：
 * - 点击任意收藏夹或「未分组」立即落库，无需点「完成」才生效，下滑/点空白收起同样保留结果；
 * - 收藏夹支持多选（勾选框语义），点击「未分组」则保留收藏并清空所属收藏夹；
 * - 新建收藏夹创建成功后自动勾选并立即落库；
 * - 未收藏状态下直接点「完成」会按当前状态（未分组）加入收藏。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FavoritePickerSheet(
    groups: List<FavoriteGroup>,
    initialGroupIds: Set<Long>,
    isFavorite: Boolean,
    createGroup: suspend (String) -> GroupEditResult,
    onApplyGroups: (Set<Long>) -> Unit,
    onRemoveFavorite: () -> Unit,
    onDismiss: (changed: Boolean, finalGroupIds: Set<Long>) -> Unit
) {
    val haptics = rememberAppHaptics()
    val scope = rememberCoroutineScope()
    val openingFavorite = remember { isFavorite }
    val openingGroupIds = remember { initialGroupIds }
    var selectedGroupIds by remember { mutableStateOf(initialGroupIds) }
    var hasAppliedChange by remember { mutableStateOf(false) }
    var currentIsFavorite by remember { mutableStateOf(isFavorite) }
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    val duplicateText = stringResource(R.string.favorites_group_duplicate)
    val limitText = stringResource(
        R.string.favorites_group_limit_reached,
        MAX_FAVORITE_GROUPS
    )

    fun applyImmediate(nextGroupIds: Set<Long>) {
        selectedGroupIds = nextGroupIds
        currentIsFavorite = true
        hasAppliedChange = true
        onApplyGroups(nextGroupIds)
    }

    fun closeWithResult() {
        val effectiveChanged = hasAppliedChange &&
            (!openingFavorite || selectedGroupIds != openingGroupIds)
        onDismiss(effectiveChanged, selectedGroupIds)
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    AppModalBottomSheet(
        onDismissRequest = { closeWithResult() },
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp)
        ) {
            Text(
                text = stringResource(R.string.detail_favorite_picker_title),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = stringResource(R.string.detail_favorite_instant_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, bottom = 6.dp)
            )

            UngroupedOptionRow(
                icon = AppIcons.Inbox,
                label = stringResource(R.string.detail_favorite_only),
                subtitle = stringResource(R.string.detail_favorite_only_hint),
                selected = currentIsFavorite && selectedGroupIds.isEmpty(),
                onClick = {
                    haptics.tick()
                    applyImmediate(emptySet())
                }
            )

            // 分组多时在面板内部滚动，避免 ModalBottomSheet 被长列表撑出屏幕
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // 标题行：左侧多选说明，右侧「新建收藏夹」
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(
                            if (groups.isEmpty()) R.string.detail_favorite_no_groups_short
                            else R.string.detail_favorite_pick_group
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    if (!creating && groups.size < MAX_FAVORITE_GROUPS) {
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
                                text = stringResource(R.string.favorites_new_group),
                                modifier = Modifier.padding(start = 4.dp)
                            )
                        }
                    }
                }

                // 新建项固定在分组列表顶部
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
                                            applyImmediate(selectedGroupIds + result.group.id)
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
                    GroupCheckboxRow(
                        label = group.name,
                        checked = inGroup,
                        onClick = {
                            haptics.tick()
                            val next = if (inGroup) {
                                selectedGroupIds - group.id
                            } else {
                                selectedGroupIds + group.id
                            }
                            applyImmediate(next)
                        }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (currentIsFavorite) {
                    OutlinedButton(
                        onClick = {
                            haptics.confirm()
                            onRemoveFavorite()
                        },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.detail_favorite_remove_action))
                    }
                }
                Button(
                    onClick = {
                        haptics.confirm()
                        if (!currentIsFavorite) {
                            applyImmediate(selectedGroupIds)
                        }
                        closeWithResult()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.detail_favorite_done))
                }
            }
        }
    }
}

/** 「未分组」快捷行：明确其作为临时暂存/待看与清空所属收藏夹的语义 */
@Composable
private fun UngroupedOptionRow(
    icon: ImageVector,
    label: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.Medium)
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                else MaterialTheme.colorScheme.surfaceContainerLow
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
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
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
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

/** 多选收藏夹行：左侧圆角方形勾选框，表达可同时加入多个收藏夹 */
@Composable
private fun GroupCheckboxRow(
    label: String,
    checked: Boolean,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.Medium)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(6.dp))
                .then(
                    if (checked) {
                        Modifier.background(scheme.primary)
                    } else {
                        Modifier.border(1.5.dp, scheme.outline, RoundedCornerShape(6.dp))
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            if (checked) {
                Icon(
                    imageVector = AppIcons.Check,
                    contentDescription = null,
                    tint = scheme.onPrimary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp)
        )
    }
}
