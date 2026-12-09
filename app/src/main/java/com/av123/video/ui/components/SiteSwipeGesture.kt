package com.av123.video.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.ui.util.rememberAppHaptics
import kotlin.math.abs

/**
 * 标记落在子级横向滚动区域（轮播/筛选胶囊/继续观看/分页条）内的触控指针，
 * 避免父级水平切站手势在边界或短列表时抢占事件。
 */
internal class SiteSwipeGestureGuard {
    var blockedPointerId: PointerId? = null
}

/**
 * 标记子级横向滚动组件：在 Initial 阶段记录命中的指针 ID，
 * 让父级 [siteHorizontalSwipe] 在 Main 阶段直接放行整次手势。
 */
internal fun Modifier.excludeFromSiteSwipe(guard: SiteSwipeGestureGuard): Modifier =
    pointerInput(guard) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            guard.blockedPointerId = down.id
        }
    }

/**
 * 根据顶栏胶囊左右顺序计算定向切站目标（不循环）：
 * - 手指左划（[deltaX] < 0）切向右侧站点（如 `123` -> `LTX`）
 * - 手指右划（[deltaX] > 0）切向左侧站点（如 `LTX` -> `123`）
 * - 已在首/尾站点继续向边界外划动，或未达到 [thresholdPx] 时返回 null
 */
internal fun resolveDirectionalSwipeSiteId(
    sites: List<JsoupSiteConfig>,
    activeSiteId: String,
    deltaX: Float,
    thresholdPx: Float
): String? {
    if (sites.size <= 1 || abs(deltaX) < thresholdPx) return null
    val currentIndex = sites.indexOfFirst { it.id == activeSiteId }
    if (currentIndex < 0) return null
    val targetIndex = if (deltaX < 0f) currentIndex + 1 else currentIndex - 1
    return sites.getOrNull(targetIndex)?.id?.takeIf { it != activeSiteId }
}

/**
 * 在非横向滚动主体区域支持水平阈值滑动切换站点：
 * - 避开屏幕左右系统手势边缘区（至少 [edgeGuardDp] 且不小于系统手势区宽度）
 * - 自动忽略已被 [excludeFromSiteSwipe] 标记的子级横向滚动组件内的手势
 * - 仅在水平位移明显大于垂直位移且目标方向存在站点时锁定消费，绝不干扰上下滚动与轮播
 */
@Composable
internal fun Modifier.siteHorizontalSwipe(
    sites: List<JsoupSiteConfig>,
    activeSiteId: String,
    onSwitchSite: (String) -> Unit,
    guard: SiteSwipeGestureGuard? = null,
    edgeGuardDp: Dp = 36.dp,
    switchThresholdDp: Dp = 72.dp
): Modifier {
    val haptics = rememberAppHaptics()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val systemGestures = WindowInsets.systemGestures
    val leftSystemGuardPx = systemGestures.getLeft(density, layoutDirection).toFloat()
    val rightSystemGuardPx = systemGestures.getRight(density, layoutDirection).toFloat()
    val currentSites by rememberUpdatedState(sites)
    val currentActiveSiteId by rememberUpdatedState(activeSiteId)
    val currentOnSwitchSite by rememberUpdatedState(onSwitchSite)
    val currentLeftGuardPx by rememberUpdatedState(
        maxOf(with(density) { edgeGuardDp.toPx() }, leftSystemGuardPx)
    )
    val currentRightGuardPx by rememberUpdatedState(
        maxOf(with(density) { edgeGuardDp.toPx() }, rightSystemGuardPx)
    )
    val currentThresholdPx by rememberUpdatedState(with(density) { switchThresholdDp.toPx() })

    return pointerInput(guard) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
            if (currentSites.size <= 1) return@awaitEachGesture
            if (down.isConsumed || guard?.blockedPointerId == down.id) return@awaitEachGesture
            val width = size.width.toFloat()
            if (width <= currentLeftGuardPx + currentRightGuardPx) return@awaitEachGesture
            if (down.position.x < currentLeftGuardPx || down.position.x > width - currentRightGuardPx) {
                return@awaitEachGesture
            }

            val touchSlop = viewConfiguration.touchSlop
            var horizontalLocked = false
            var lastDx = 0f

            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                if (event.changes.count { it.pressed } > 1) return@awaitEachGesture
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (!change.pressed) {
                    if (horizontalLocked) {
                        val targetId = resolveDirectionalSwipeSiteId(
                            sites = currentSites,
                            activeSiteId = currentActiveSiteId,
                            deltaX = lastDx,
                            thresholdPx = currentThresholdPx
                        )
                        if (targetId != null) {
                            haptics.tick()
                            currentOnSwitchSite(targetId)
                        }
                    }
                    return@awaitEachGesture
                }

                val dx = change.position.x - down.position.x
                val dy = change.position.y - down.position.y
                lastDx = dx

                if (!horizontalLocked) {
                    if (change.isConsumed) return@awaitEachGesture
                    val absDx = abs(dx)
                    val absDy = abs(dy)
                    if (absDy > touchSlop && absDy > absDx) {
                        return@awaitEachGesture
                    }
                    if (absDx > touchSlop && absDx > absDy * 1.25f) {
                        val hasTargetInDirection = resolveDirectionalSwipeSiteId(
                            sites = currentSites,
                            activeSiteId = currentActiveSiteId,
                            deltaX = dx,
                            thresholdPx = 0f
                        ) != null
                        if (!hasTargetInDirection) {
                            return@awaitEachGesture
                        }
                        horizontalLocked = true
                        change.consume()
                    }
                } else {
                    change.consume()
                }
            }
        }
    }
}
