package com.av123.video.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.ui.theme.AppTypeScale
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.rememberAppHaptics
import kotlin.math.abs
import kotlin.math.roundToInt

/** 站点切换胶囊文案：将主站旧短标 `123av` 统一展示为 `123` */
internal fun siteSwitcherLabel(site: JsoupSiteConfig): String {
    val raw = site.shortBadge.ifBlank { site.displayName.ifBlank { site.id } }
    return if (site.id == DEFAULT_SITE_ID && raw.equals("123av", ignoreCase = true)) {
        "123"
    } else {
        raw
    }
}

/**
 * 紧凑双站切换胶囊 `[123 | LTX]`，用于首页顶栏、分栏页与搜索页就地切站。
 * 选项等宽排布，选中背景使用滑块平滑位移动画；传入 [selectionFraction] 时与页面滑动进度实时联动。
 */
@Composable
fun SiteSwitcherPill(
    sites: List<JsoupSiteConfig>,
    activeSiteId: String,
    onSelectSite: (String) -> Unit,
    modifier: Modifier = Modifier,
    selectionFraction: Float? = null
) {
    if (sites.size <= 1) return
    val haptics = rememberAppHaptics()
    val selectedIndex = sites.indexOfFirst { it.id == activeSiteId }.coerceAtLeast(0)
    val clampedFraction = selectionFraction?.coerceIn(0f, (sites.size - 1).coerceAtLeast(0).toFloat())
    val animatedIndex by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = Motion.morphSpring(),
        label = "siteSwitcherIndicatorIndex"
    )
    val indicatorIndex = clampedFraction ?: animatedIndex

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Layout(
            modifier = Modifier.padding(3.dp),
            content = {
                // 第 0 个子节点：选中项滑动背景胶囊
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.primary)
                )
                sites.forEachIndexed { index, site ->
                    val isSelected = site.id == activeSiteId
                    val fg = if (clampedFraction != null) {
                        val activeWeight = (1f - abs(clampedFraction - index)).coerceIn(0f, 1f)
                        lerp(
                            MaterialTheme.colorScheme.onSurfaceVariant,
                            MaterialTheme.colorScheme.onPrimary,
                            activeWeight
                        )
                    } else {
                        val animatedFg by animateColorAsState(
                            targetValue = if (isSelected) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            animationSpec = Motion.MorphColorSpring,
                            label = "siteSwitcherTextColor"
                        )
                        animatedFg
                    }
                    val visuallySelected = if (clampedFraction != null) {
                        (1f - abs(clampedFraction - index)) >= 0.5f
                    } else {
                        isSelected
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .semantics { selected = isSelected }
                            .clickable(enabled = !isSelected) {
                                haptics.tick()
                                onSelectSite(site.id)
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = siteSwitcherLabel(site),
                            color = fg,
                            fontSize = AppTypeScale.Caption,
                            fontWeight = if (visuallySelected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        ) { measurables, constraints ->
            val gapPx = 2.dp.roundToPx()
            val minSlotWidthPx = 44.dp.roundToPx()
            val indicatorMeasurable = measurables.first()
            val optionMeasurables = measurables.drop(1)
            val count = optionMeasurables.size
            val totalGapPx = gapPx * (count - 1).coerceAtLeast(0)

            val maxOptionIntrinsicWidth = maxOf(
                optionMeasurables.maxOf { it.maxIntrinsicWidth(constraints.maxHeight) },
                minSlotWidthPx
            )
            val slotWidth = if (constraints.hasBoundedWidth) {
                val maxAllowed = ((constraints.maxWidth - totalGapPx) / count).coerceAtLeast(0)
                maxOptionIntrinsicWidth.coerceAtMost(maxAllowed)
            } else {
                maxOptionIntrinsicWidth
            }

            val optionHeightHint = optionMeasurables.maxOf {
                it.maxIntrinsicHeight(slotWidth)
            }
            val optionConstraints = Constraints(
                minWidth = slotWidth,
                maxWidth = slotWidth,
                minHeight = optionHeightHint.coerceIn(constraints.minHeight, constraints.maxHeight),
                maxHeight = constraints.maxHeight
            )
            val optionPlaceables = optionMeasurables.map { it.measure(optionConstraints) }
            val slotHeight = optionPlaceables.maxOf { it.height }
            val indicatorPlaceable = indicatorMeasurable.measure(
                Constraints.fixed(slotWidth, slotHeight)
            )
            val totalWidth = (slotWidth * count + totalGapPx).coerceAtLeast(constraints.minWidth)

            layout(totalWidth, slotHeight) {
                val stepPx = slotWidth + gapPx
                val indicatorX = (indicatorIndex * stepPx).roundToInt()
                indicatorPlaceable.placeRelative(x = indicatorX, y = 0, zIndex = 0f)
                optionPlaceables.forEachIndexed { index, placeable ->
                    placeable.placeRelative(
                        x = index * stepPx,
                        y = (slotHeight - placeable.height) / 2,
                        zIndex = 1f
                    )
                }
            }
        }
    }
}
