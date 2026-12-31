package com.av123.video.ui.screens.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.prefs.BottomBarConfig
import com.av123.video.data.prefs.BottomBarMiddleItem
import com.av123.video.ui.components.AppModalBottomSheet
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.rememberAppHaptics

@Composable
internal fun bottomBarMiddleLabel(item: BottomBarMiddleItem): String = when (item) {
    BottomBarMiddleItem.FOLLOWED -> stringResource(R.string.tab_followed)
    BottomBarMiddleItem.HISTORY -> stringResource(R.string.tab_history)
    BottomBarMiddleItem.FAVORITES -> stringResource(R.string.tab_favorites)
}

internal fun bottomBarMiddleIcon(item: BottomBarMiddleItem): ImageVector = when (item) {
    BottomBarMiddleItem.FOLLOWED -> AppIcons.Stars
    BottomBarMiddleItem.HISTORY -> AppIcons.History
    BottomBarMiddleItem.FAVORITES -> AppIcons.Favorite
}

/** 底栏槽位与数量配置弹层（受 AppLockGate 保护的 AppModalBottomSheet） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BottomBarConfigSheet(
    config: BottomBarConfig,
    floatingNavBar: Boolean,
    onConfigChange: (BottomBarConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val normalized = config.normalize()
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberAppHaptics()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.settings_bottom_bar_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = scheme.onSurface
                )
                Text(
                    text = stringResource(R.string.settings_bottom_bar_sheet_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
                )
            }

            // 实时微缩预览：反映 3/4 个宽度差异与悬浮/贴底形态
            BottomBarPreviewBox(
                config = normalized,
                floatingNavBar = floatingNavBar
            )

            // 数量选择（3 个 / 4 个）
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.settings_bottom_bar_count_label),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = scheme.primary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    listOf(3, 4).forEach { count ->
                        val selected = normalized.tabCount == count
                        val bg by animateColorAsState(
                            targetValue = if (selected) scheme.primaryContainer else scheme.surfaceContainerHigh,
                            animationSpec = Motion.MorphColorSpring,
                            label = "tabCountBg"
                        )
                        val fg by animateColorAsState(
                            targetValue = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
                            animationSpec = Motion.MorphColorSpring,
                            label = "tabCountFg"
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(AppShapes.Medium)
                                .background(bg)
                                .then(
                                    if (selected) {
                                        Modifier.border(1.dp, scheme.primary, AppShapes.Medium)
                                    } else {
                                        Modifier
                                    }
                                )
                                .clickable {
                                    if (!selected) {
                                        haptics.tick()
                                        onConfigChange(normalized.withTabCount(count))
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(
                                    if (count == 3) R.string.settings_bottom_bar_3_tabs
                                    else R.string.settings_bottom_bar_4_tabs
                                ),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = fg
                            )
                        }
                    }
                }
            }

            // 中间栏固定高度区域：3 栏单选 1 项、4 栏复选 2 项；4 栏时在标题右侧淡入「互换顺序」
            MiddleItemsSection(
                config = normalized,
                onToggleItem = { item ->
                    val currentItems = normalized.middleItems
                    if (item !in currentItems) {
                        haptics.tick()
                        val next = if (normalized.tabCount == 3) {
                            normalized.withPrimaryMiddle(item)
                        } else {
                            normalized.withSecondaryMiddle(item)
                        }
                        onConfigChange(next)
                    }
                },
                onSwap = {
                    haptics.tick()
                    onConfigChange(normalized.swapMiddleItems())
                }
            )
        }
    }
}

@Composable
private fun MiddleItemsSection(
    config: BottomBarConfig,
    onToggleItem: (BottomBarMiddleItem) -> Unit,
    onSwap: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val isFourTabs = config.tabCount == 4
    val activeItems = config.middleItems

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 固定 32.dp 标题行高度，切换 3/4 栏时互换按钮淡入淡出不引发高度跳变
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.settings_bottom_bar_middle_single),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = scheme.primary
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(
                    if (isFourTabs) R.string.settings_bottom_bar_middle_pick_two
                    else R.string.settings_bottom_bar_middle_pick_one
                ),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant
            )
            Spacer(Modifier.weight(1f))
            AnimatedVisibility(
                visible = isFourTabs,
                enter = fadeIn(animationSpec = Motion.overlay()),
                exit = fadeOut(animationSpec = Motion.overlay())
            ) {
                Row(
                    modifier = Modifier
                        .height(28.dp)
                        .clip(CircleShape)
                        .background(scheme.primaryContainer.copy(alpha = 0.6f))
                        .clickable(enabled = isFourTabs, onClick = onSwap)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = AppIcons.SwapHoriz,
                        contentDescription = null,
                        tint = scheme.primary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.settings_bottom_bar_swap),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = scheme.primary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BottomBarMiddleItem.entries.forEach { item ->
                val isSelected = item in activeItems
                val bg by animateColorAsState(
                    targetValue = if (isSelected) scheme.primaryContainer else scheme.surfaceContainerHigh,
                    animationSpec = Motion.MorphColorSpring,
                    label = "middleItemBg"
                )
                val fg by animateColorAsState(
                    targetValue = if (isSelected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                    animationSpec = Motion.MorphColorSpring,
                    label = "middleItemFg"
                )
                val checkBg by animateColorAsState(
                    targetValue = if (isSelected) scheme.primary else Color.Transparent,
                    animationSpec = Motion.MorphColorSpring,
                    label = "middleItemCheckBg"
                )
                val checkBorder by animateColorAsState(
                    targetValue = if (isSelected) scheme.primary else scheme.outline.copy(alpha = 0.65f),
                    animationSpec = Motion.MorphColorSpring,
                    label = "middleItemCheckBorder"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(64.dp)
                        .clip(AppShapes.Medium)
                        .background(bg)
                        .then(
                            if (isSelected) {
                                Modifier.border(1.dp, scheme.primary, AppShapes.Medium)
                            } else {
                                Modifier
                            }
                        )
                        .semantics {
                            selected = isSelected
                            role = if (isFourTabs) Role.Checkbox else Role.RadioButton
                        }
                        .clickable { onToggleItem(item) }
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(16.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(checkBg)
                            .border(1.2.dp, checkBorder, RoundedCornerShape(4.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isSelected) {
                            Icon(
                                imageVector = AppIcons.Check,
                                contentDescription = null,
                                tint = scheme.onPrimary,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = bottomBarMiddleIcon(item),
                            contentDescription = null,
                            tint = fg,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = bottomBarMiddleLabel(item),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = fg,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomBarPreviewBox(
    config: BottomBarConfig,
    floatingNavBar: Boolean
) {
    val scheme = MaterialTheme.colorScheme
    val previewWidth by animateDpAsState(
        targetValue = when {
            !floatingNavBar -> 312.dp
            config.tabCount == 4 -> 286.dp
            else -> 222.dp
        },
        animationSpec = Motion.layoutSpring<Dp>(),
        label = "previewBarWidth"
    )
    val cornerRadius = if (floatingNavBar) 28.dp else 10.dp

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.Large)
            .background(scheme.surfaceContainerLow)
            .border(
                width = 0.6.dp,
                color = scheme.outlineVariant.copy(alpha = 0.35f),
                shape = AppShapes.Large
            )
            .padding(vertical = 18.dp, horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .width(previewWidth)
                .height(52.dp)
                .clip(RoundedCornerShape(cornerRadius))
                .background(scheme.surfaceContainerHigh.copy(alpha = if (floatingNavBar) 0.85f else 1f))
                .border(
                    width = 0.8.dp,
                    color = scheme.outlineVariant.copy(alpha = if (floatingNavBar) 0.55f else 0.3f),
                    shape = RoundedCornerShape(cornerRadius)
                )
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PreviewTabPill(
                icon = AppIcons.Home,
                label = stringResource(R.string.tab_home),
                selected = true,
                modifier = Modifier.weight(1f)
            )
            config.middleItems.forEach { item ->
                PreviewTabPill(
                    icon = bottomBarMiddleIcon(item),
                    label = bottomBarMiddleLabel(item),
                    selected = false,
                    modifier = Modifier.weight(1f)
                )
            }
            PreviewTabPill(
                icon = AppIcons.PersonOutline,
                label = stringResource(R.string.tab_profile),
                selected = false,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun PreviewTabPill(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .height(40.dp)
            .clip(CircleShape)
            .background(if (selected) scheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}
