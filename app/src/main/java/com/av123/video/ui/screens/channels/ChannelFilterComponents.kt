package com.av123.video.ui.screens.channels

import com.av123.video.ui.icons.AppIcons

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.av123.video.R
import com.av123.video.data.model.FilterGroup
import com.av123.video.data.model.FilterOption
import com.av123.video.data.prefs.LiquidGlassMode
import com.av123.video.ui.components.AppDropdownMenu
import com.av123.video.ui.components.GLASS_GROUP_HORIZONTAL_PADDING
import com.av123.video.ui.components.GLASS_GROUP_ITEM_SIZE
import com.av123.video.ui.components.GLASS_ICON_BUTTON_SIZE
import com.av123.video.ui.components.appOverlayTextShadow
import com.av123.video.ui.theme.GlassStyles
import com.av123.video.ui.theme.LocalLiquidGlassMode
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.glass.SurfaceProfile
import dev.chrisbanes.haze.glass.hazeGlass

/** 筛选胶囊固定宽度：所有页面/维度数量下宽度一致恒定，不再拉伸填满整行或随重置按钮挤压 */
private val FILTER_CAPSULE_WIDTH = 88.dp

/** 筛选胶囊行高度（嵌入玻璃顶栏第二行） */
internal val VIDEO_FILTER_ROW_HEIGHT = 46.dp

/** 第二行右侧独立圆形重置按钮直径（对齐双行筛选胶囊高度并留足投影缓冲） */
private val FILTER_RESET_BUTTON_SIZE = 40.dp

/** 排序下拉菜单圆角（收紧至 18dp，避免窄长菜单底部过于钝圆） */
private val SORT_MENU_CORNER_RADIUS = 18.dp

/** 双列筛选菜单单列宽度（2 × 104dp = 208dp） */
private val FILTER_MENU_COLUMN_WIDTH_2 = 104.dp

/** 三列筛选菜单单列宽度（3 × 108dp = 324dp，适配 361dp 竖屏并留足英文片商/标签空间） */
private val FILTER_MENU_COLUMN_WIDTH_3 = 108.dp

/**
 * 视频流页 / 女演员索引页 / 女优详情页顶部筛选行（置于玻璃顶栏第二行）：
 * 左侧左对齐排布固定宽度筛选维度胶囊（超出 3 个时支持横向滚动），
 * 最右侧常驻独立圆形「重置筛选」玻璃胶囊（无激活筛选时置灰不可点，激活时高亮可用）。
 * 选择任意选项立即回到第 1 页重新加载，与网页 requestSubmit 行为一致。
 */
@Composable
internal fun VideoFilterRow(
    groups: List<FilterGroup>,
    selections: Map<String, String>,
    enabled: Boolean,
    hasActiveFilters: Boolean,
    hazeState: HazeState?,
    onSelect: (key: String, value: String) -> Unit,
    onResetFilters: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (groups.isEmpty()) return
    val scrollModifier = if (groups.size > 3) {
        Modifier.horizontalScroll(rememberScrollState())
    } else {
        Modifier
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .then(scrollModifier),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            groups.forEach { group ->
                FilterDropdown(
                    group = group,
                    selectedValue = selections[group.key] ?: group.selectedValue,
                    enabled = enabled,
                    hazeState = hazeState,
                    onSelect = onSelect,
                    modifier = Modifier.width(FILTER_CAPSULE_WIDTH)
                )
            }
        }
        FilterResetCircleButton(
            active = hasActiveFilters,
            enabled = enabled && hasActiveFilters,
            hazeState = hazeState,
            onClick = onResetFilters
        )
    }
}

/** 第二行右侧独立圆形「重置筛选」玻璃胶囊：常驻保持布局稳定，无筛选激活时置灰不可点 */
@Composable
private fun FilterResetCircleButton(
    active: Boolean,
    enabled: Boolean,
    hazeState: HazeState?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val glassMode = LocalLiquidGlassMode.current
    val buttonStyle = if (active) {
        GlassStyles.tintedGlassStyle(
            containerColor = scheme.primaryContainer,
            accentColor = scheme.primary,
            mode = glassMode,
            surfaceProfile = SurfaceProfile.Circle,
            ultraDarkAlpha = 0.55f,
            ultraLightAlpha = 0.72f,
            standardDarkAlpha = 0.66f,
            standardLightAlpha = 0.80f
        )
    } else {
        GlassStyles.buttonStyle(mode = glassMode)
    }
    val useGlass = glassMode != LiquidGlassMode.NONE && hazeState != null
    val iconTint = if (active) {
        scheme.primary
    } else {
        scheme.onSurfaceVariant.copy(alpha = if (isDark) 0.42f else 0.36f)
    }

    Box(
        modifier = modifier
            .size(FILTER_RESET_BUTTON_SIZE)
            .graphicsLayer { alpha = if (active) 1f else 0.78f }
            .shadow(
                elevation = if (active) (if (isDark) 4.dp else 3.dp) else 1.5.dp,
                shape = CircleShape,
                ambientColor = Color.Black.copy(alpha = if (isDark) 0.24f else 0.08f),
                spotColor = Color.Black.copy(alpha = if (isDark) 0.24f else 0.08f)
            )
            .clip(CircleShape)
            .then(
                if (useGlass) {
                    Modifier.hazeGlass(
                        input = HazeInput.Sources(hazeState),
                        style = buttonStyle
                    )
                } else {
                    Modifier.background(
                        if (active) {
                            scheme.primaryContainer
                        } else {
                            scheme.surfaceContainerHigh.copy(alpha = 0.85f)
                        }
                    )
                }
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = AppIcons.FilterAltOff,
            contentDescription = stringResource(R.string.channel_filters_reset),
            tint = iconTint,
            modifier = Modifier.size(18.dp)
        )
    }
}

/** 多列阈值：>30 项（如 LTX 片商/标签）自动三列；>12 项（如年份/罩杯）两列；其余单列 */
private fun effectiveColumns(group: FilterGroup): Int = when {
    group.columns >= 3 -> group.columns
    group.options.size > 30 -> 3
    group.columns == 2 -> 2
    group.options.size > 12 -> 2
    else -> 1
}

private fun filterColumnWidth(columns: Int): Dp = when {
    columns >= 3 -> FILTER_MENU_COLUMN_WIDTH_3
    else -> FILTER_MENU_COLUMN_WIDTH_2
}

/** 单列筛选菜单默认最小宽度（贴合胶囊宽度，避免短选项右侧大片留白） */
private val FILTER_MENU_MIN_WIDTH = FILTER_CAPSULE_WIDTH

/** 排序菜单最小宽度（贴合 GlassButtonGroup 排序按钮槽位：82dp + 2×4dp） */
private val SORT_MENU_MIN_WIDTH = 90.dp

private fun Modifier.filterMenuWidth(
    group: FilterGroup,
    singleMinWidth: Dp = FILTER_MENU_MIN_WIDTH
): Modifier {
    val columns = effectiveColumns(group)
    return if (columns > 1) {
        width(filterColumnWidth(columns) * columns)
    } else {
        widthIn(min = singleMinWidth, max = 240.dp)
    }
}

/**
 * 顶栏标题旁的排序玻璃按钮（置于 GlassButtonGroup 内共用融合玻璃层，无独立底色）：
 * 固定宽度显示当前排序值，点击弹出与筛选一致的玻璃下拉菜单。
 */
@Composable
internal fun GlassGroupSortButton(
    group: FilterGroup,
    selectedValue: String,
    enabled: Boolean,
    onSelect: (key: String, value: String) -> Unit,
    modifier: Modifier = Modifier,
    menuOffsetY: Dp = 0.dp,
    onExpandedChange: ((Boolean) -> Unit)? = null
) {
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(expanded) { onExpandedChange?.invoke(expanded) }
    DisposableEffect(Unit) { onDispose { onExpandedChange?.invoke(false) } }
    val triggerAlpha by animateFloatAsState(
        targetValue = if (expanded) 0f else 1f,
        animationSpec = tween(durationMillis = if (expanded) 90 else 160),
        label = "sortTriggerAlpha"
    )
    val selectedLabel = group.options.firstOrNull { it.value == selectedValue }?.label
        ?: group.selectedLabel
    val scheme = MaterialTheme.colorScheme
    val sortGroupVerticalInset = (GLASS_ICON_BUTTON_SIZE - GLASS_GROUP_ITEM_SIZE) / 2
    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .size(width = 82.dp, height = GLASS_GROUP_ITEM_SIZE)
                .graphicsLayer { alpha = triggerAlpha }
                .clip(CircleShape)
                .clickable(enabled = enabled, role = Role.Button) {
                    if (enabled) expanded = true
                }
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                text = selectedLabel,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp),
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Icon(
                imageVector = AppIcons.KeyboardArrowDown,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(start = 2.dp)
                    .size(16.dp)
            )
        }
        AppDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            // 补偿外层 GlassButtonGroup 的水平内边距（4dp）与上下居中留白（3dp），使菜单顶/右与胶囊外轮廓齐平
            offset = DpOffset(GLASS_GROUP_HORIZONTAL_PADDING, menuOffsetY - sortGroupVerticalInset),
            shape = RoundedCornerShape(SORT_MENU_CORNER_RADIUS),
            modifier = Modifier.filterMenuWidth(group, singleMinWidth = SORT_MENU_MIN_WIDTH)
        ) {
            FilterMenuContent(
                group = group,
                selectedValue = selectedValue,
                onSelect = { value ->
                    expanded = false
                    onSelect(group.key, value)
                }
            )
        }
    }
}

/**
 * 单个筛选维度的双行胶囊按钮 + 下拉菜单：
 * 默认态中性底色；选了非默认项时 primaryContainer 高亮 + 当前值 primary。
 * 菜单按有效列数排布（年份/罩杯等长列表自动两列），选中项带勾。
 */
@Composable
internal fun FilterDropdown(
    group: FilterGroup,
    selectedValue: String,
    enabled: Boolean,
    onSelect: (key: String, value: String) -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    menuOffsetY: Dp = 0.dp
) {
    var expanded by remember { mutableStateOf(false) }
    val capsuleAlpha by animateFloatAsState(
        targetValue = if (expanded) 0f else 1f,
        animationSpec = tween(durationMillis = if (expanded) 90 else 160),
        label = "filterCapsuleAlpha"
    )
    val selectedLabel = group.options.firstOrNull { it.value == selectedValue }?.label
        ?: group.selectedLabel
    val active = selectedValue != (group.options.firstOrNull()?.value ?: "")
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val glassMode = LocalLiquidGlassMode.current
    val capsuleStyle = if (active) {
        GlassStyles.tintedGlassStyle(
            containerColor = scheme.primaryContainer,
            accentColor = scheme.primary,
            mode = glassMode,
            surfaceProfile = SurfaceProfile.Circle,
            ultraDarkAlpha = 0.55f,
            ultraLightAlpha = 0.72f,
            standardDarkAlpha = 0.66f,
            standardLightAlpha = 0.80f
        )
    } else {
        GlassStyles.buttonStyle(mode = glassMode)
    }
    val capsuleShape = RoundedCornerShape(16.dp)
    val useGlass = glassMode != LiquidGlassMode.NONE && hazeState != null

    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = capsuleAlpha }
                .shadow(
                    elevation = if (isDark) 4.dp else 3.dp,
                    shape = capsuleShape,
                    ambientColor = Color.Black.copy(alpha = if (isDark) 0.24f else 0.10f),
                    spotColor = Color.Black.copy(alpha = if (isDark) 0.24f else 0.10f)
                )
                .clip(capsuleShape)
                .then(
                    if (useGlass) {
                        Modifier.hazeGlass(
                            input = HazeInput.Sources(hazeState),
                            style = capsuleStyle
                        )
                    } else {
                        Modifier.background(
                            if (active) scheme.primaryContainer else scheme.surfaceContainerHigh
                        )
                    }
                )
                .clickable(enabled = enabled, role = Role.Button) {
                    if (enabled) expanded = true
                }
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = group.label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        lineHeight = 12.sp
                    ),
                    color = if (active && !useGlass) {
                        scheme.onPrimaryContainer.copy(alpha = 0.85f)
                    } else {
                        scheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Icon(
                    imageVector = AppIcons.KeyboardArrowDown,
                    contentDescription = null,
                    tint = if (active && !useGlass) {
                        scheme.onPrimaryContainer.copy(alpha = 0.85f)
                    } else {
                        scheme.onSurfaceVariant
                    },
                    modifier = Modifier
                        .padding(start = 1.dp)
                        .size(12.dp)
                )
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
        AppDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            offset = DpOffset(0.dp, menuOffsetY),
            shape = capsuleShape,
            modifier = Modifier.filterMenuWidth(group)
        ) {
            FilterMenuContent(
                group = group,
                selectedValue = selectedValue,
                onSelect = { value ->
                    expanded = false
                    onSelect(group.key, value)
                }
            )
        }
    }
}

/** 筛选下拉菜单内容：按有效列数单列或固定列宽多列排布 */
@Composable
private fun FilterMenuContent(
    group: FilterGroup,
    selectedValue: String,
    onSelect: (String) -> Unit
) {
    val columns = effectiveColumns(group)
    if (columns > 1) {
        val colWidth = filterColumnWidth(columns)
        val dense = columns >= 3
        group.options.chunked(columns).forEach { rowOptions ->
            Row(modifier = Modifier.fillMaxWidth()) {
                for (i in 0 until columns) {
                    val option = rowOptions.getOrNull(i)
                    if (option == null) {
                        Spacer(modifier = Modifier.width(colWidth))
                    } else {
                        FilterOptionItem(
                            option = option,
                            selected = option.value == selectedValue,
                            compact = true,
                            dense = dense,
                            modifier = Modifier.width(colWidth),
                            onClick = { onSelect(option.value) }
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
                onClick = { onSelect(option.value) }
            )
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
    dense: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .height(if (dense) 42.dp else 44.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = when {
                dense -> 6.dp
                compact -> 8.dp
                else -> 12.dp
            }),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = option.label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = if (dense) 12.5.sp else MaterialTheme.typography.labelLarge.fontSize,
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
                    .padding(start = if (dense) 2.dp else 4.dp)
                    .size(if (dense) 15.dp else 18.dp)
            )
        }
    }
}
