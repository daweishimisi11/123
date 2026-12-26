package com.av123.video.ui.screens.channels

import com.av123.video.ui.icons.AppIcons

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.av123.video.R
import com.av123.video.data.model.FilterGroup
import com.av123.video.data.model.FilterOption
import com.av123.video.ui.components.AppDropdownMenu
import com.av123.video.ui.components.appOverlayTextShadow

/**
 * 视频流页 / 女演员索引页顶部筛选栏：
 * 一行等宽双行胶囊（上行维度名、下行当前值），有非默认筛选时尾部出现重置按钮；
 * 选择任意选项立即回到第 1 页重新加载，与网页 requestSubmit 行为一致。
 */
@Composable
internal fun VideoFilterBar(
    groups: List<FilterGroup>,
    selections: Map<String, String>,
    enabled: Boolean,
    onSelect: (key: String, value: String) -> Unit,
    onReset: () -> Unit
) {
    if (groups.isEmpty()) return
    val hasActive = groups.any { g ->
        selections[g.key] != (g.options.firstOrNull()?.value ?: "")
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        groups.forEach { group ->
            FilterDropdown(
                group = group,
                selectedValue = selections[group.key] ?: group.selectedValue,
                enabled = enabled,
                onSelect = onSelect,
                dense = groups.size > 4,
                modifier = Modifier.weight(1f)
            )
        }
        if (hasActive) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .clickable(enabled = enabled, onClick = onReset),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = AppIcons.FilterAltOff,
                    contentDescription = stringResource(R.string.channel_filters_reset),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/**
 * 单个筛选维度的双行胶囊按钮 + 下拉菜单：
 * 默认态中性底色；选了非默认项时 primaryContainer 高亮 + 当前值 primary。
 * [FilterGroup.columns] > 1 时菜单按网页样式多列排布（年份），选中项带勾。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilterDropdown(
    group: FilterGroup,
    selectedValue: String,
    enabled: Boolean,
    onSelect: (key: String, value: String) -> Unit,
    modifier: Modifier = Modifier,
    dense: Boolean = false
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = group.options.firstOrNull { it.value == selectedValue }?.label
        ?: group.selectedLabel
    val active = selectedValue != (group.options.firstOrNull()?.value ?: "")
    val scheme = MaterialTheme.colorScheme
    val capsuleShape = RoundedCornerShape(16.dp)

    Box(modifier = modifier) {
        Surface(
            onClick = { if (enabled) expanded = true },
            enabled = enabled,
            shape = capsuleShape,
            color = if (active) {
                scheme.primaryContainer
            } else {
                scheme.surfaceContainerHigh
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (dense) 5.dp else 8.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = group.label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = if (dense) 9.5.sp else 10.sp,
                            lineHeight = 12.sp
                        ),
                        color = if (active) {
                            scheme.onPrimaryContainer.copy(alpha = 0.85f)
                        } else {
                            scheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (!dense) {
                        Icon(
                            imageVector = AppIcons.KeyboardArrowDown,
                            contentDescription = null,
                            tint = if (active) {
                                scheme.onPrimaryContainer.copy(alpha = 0.85f)
                            } else {
                                scheme.onSurfaceVariant
                            },
                            modifier = Modifier
                                .padding(start = 1.dp)
                                .size(12.dp)
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = selectedLabel,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 12.sp,
                        lineHeight = 15.sp
                    ),
                    fontWeight = FontWeight.SemiBold,
                    color = if (active) scheme.primary else scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        AppDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = if (group.columns > 1) {
                // 多列按内容列宽收紧（约 2 × 104dp），不再固定 264dp 留出大片空白
                Modifier.width((group.columns * 104).dp)
            } else {
                // 单列按内容收缩，限制最小/最大宽度
                Modifier.widthIn(min = 128.dp, max = 240.dp)
            }
        ) {
            if (group.columns > 1) {
                // 多列菜单：按 --sel-cols 切行，末行不足补空位，保持列宽一致
                group.options.chunked(group.columns).forEach { rowOptions ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        for (i in 0 until group.columns) {
                            val option = rowOptions.getOrNull(i)
                            if (option == null) {
                                Spacer(modifier = Modifier.width(104.dp))
                            } else {
                                FilterOptionItem(
                                    option = option,
                                    selected = option.value == selectedValue,
                                    compact = true,
                                    modifier = Modifier.width(104.dp),
                                    onClick = {
                                        expanded = false
                                        onSelect(group.key, option.value)
                                    }
                                )
                            }
                        }
                    }
                }
            } else {
                group.options.forEach { option ->
                    FilterOptionItem(
                        option = option,
                        selected = option.value == selectedValue,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            expanded = false
                            onSelect(group.key, option.value)
                        }
                    )
                }
            }
        }
    }
}

/** 下拉菜单里的一个选项：文案 + 选中勾，多列布局下也可等高复用 */
@Composable
internal fun FilterOptionItem(
    option: FilterOption,
    selected: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .height(44.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 8.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = option.label,
            style = MaterialTheme.typography.labelLarge.copy(
                shadow = appOverlayTextShadow()
            ),
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (selected) {
            Icon(
                imageVector = AppIcons.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(18.dp)
            )
        }
    }
}

