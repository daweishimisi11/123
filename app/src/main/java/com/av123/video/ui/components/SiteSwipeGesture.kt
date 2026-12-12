package com.av123.video.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.rememberAppHaptics
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 标记落在子级横向滚动区域（轮播/筛选胶囊/继续观看/分页条）内的触控指针，
 * 避免父级水平切站手势在边界或短列表时抢占事件。
 */
internal class SiteSwipeGestureGuard {
    var blockedPointerId: PointerId? = null
}

/**
 * 标记子级横向滚动组件：在 Initial 阶段记录命中的指针 ID，
 * 让父级 [siteHorizontalSwipe] 或 [SiteHorizontalPager] 在 Main 阶段放行整次手势。
 */
internal fun Modifier.excludeFromSiteSwipe(
    guard: SiteSwipeGestureGuard,
    enabled: Boolean = true
): Modifier = if (!enabled) this else pointerInput(guard, enabled) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        guard.blockedPointerId = down.id
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change == null || !change.pressed) {
                if (guard.blockedPointerId == down.id) {
                    guard.blockedPointerId = null
                }
                break
            }
        }
    }
}

/** 翻页过渡中的缩放与透明度插值参数（供 `HorizontalPager` 页间柔和过渡与单元测试复用） */
@Immutable
internal data class SitePageVisualState(
    val scale: Float,
    val alpha: Float
)

/** 根据相对当前焦点的页偏移 [-1f, 1f] 计算柔和景深缩放与淡出透明度 */
internal fun computeSitePageVisualState(pageOffset: Float): SitePageVisualState {
    val absOffset = abs(pageOffset).coerceIn(0f, 1f)
    return SitePageVisualState(
        scale = 1f - 0.035f * absOffset,
        alpha = 1f - 0.22f * absOffset
    )
}

/** 创建并同步站点总数与初始页的 [PagerState] */
@Composable
internal fun rememberSitePagerState(
    sites: List<JsoupSiteConfig>,
    activeSiteId: String
): PagerState {
    val pageCount = sites.size.coerceAtLeast(1)
    val initialIndex = sites.indexOfFirst { it.id == activeSiteId }
        .coerceIn(0, pageCount - 1)
    return rememberPagerState(
        initialPage = initialIndex,
        pageCount = { pageCount }
    )
}

/** 计算供 [SiteSwitcherPill] 实时插值使用的连续站点进度；单站时返回 null */
internal fun sitePagerSelectionFraction(
    pagerState: PagerState,
    siteCount: Int
): Float? {
    if (siteCount <= 1) return null
    val maxIndex = (siteCount - 1).toFloat()
    return (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, maxIndex)
}

/**
 * 纯函数形式的切站 guard 判定，便于单元测试覆盖所有方向组合。
 *
 * 1.2f 滞回区间要求 |dy| 明显大于 |dx|，避免纯水平滑动被竖直分支误吃；
 * touchSlop * 0.5f 提前消费沿用原有手感。
 */
internal fun shouldConsumeSiteSwipeGuardDrag(
    dx: Float,
    dy: Float,
    touchSlop: Float,
    edgeBlocked: Boolean,
    childBlocked: Boolean
): Boolean {
    val horizontalDominant = abs(dx) > abs(dy)
    val verticalDominant = abs(dy) > abs(dx) * 1.2f
    val slopThreshold = touchSlop * 0.5f
    return when {
        // 边缘区或已锁定子级：横滑交给子级 / 系统手势，提前消费避免外层 Pager 抢走
        (edgeBlocked || childBlocked) && horizontalDominant && abs(dx) > slopThreshold -> true
        // 竖直主导：无论是否标记都消费，避免斜向滑动被外层 Pager 误判为切站
        verticalDominant && abs(dy) > slopThreshold -> true
        else -> false
    }
}

/**
 * 拦截落在屏幕左右系统手势边缘、[excludeFromSiteSwipe] 子区域内，或竖直主导的拖拽，
 * 在 Main 阶段提前消费位移，避免父级 [HorizontalPager] 抢占手势或与系统返回手势冲突。
 */
@Composable
internal fun Modifier.guardParentPagerSwipe(
    guard: SiteSwipeGestureGuard?,
    edgeGuardDp: Dp = 36.dp
): Modifier {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val systemGestures = WindowInsets.systemGestures
    val leftSystemGuardPx = systemGestures.getLeft(density, layoutDirection).toFloat()
    val rightSystemGuardPx = systemGestures.getRight(density, layoutDirection).toFloat()
    val currentLeftGuardPx by rememberUpdatedState(
        maxOf(with(density) { edgeGuardDp.toPx() }, leftSystemGuardPx)
    )
    val currentRightGuardPx by rememberUpdatedState(
        maxOf(with(density) { edgeGuardDp.toPx() }, rightSystemGuardPx)
    )

    return pointerInput(guard) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
            val width = size.width.toFloat()
            val edgeBlocked = width > currentLeftGuardPx + currentRightGuardPx &&
                (down.position.x < currentLeftGuardPx || down.position.x > width - currentRightGuardPx)
            val childBlocked = guard?.blockedPointerId == down.id
            // 不能在这里按「边缘 / 标记」提前退出：竖直主导的手势对任何位置都要兜底拦截，
            // 否则斜向滑动会落到外层 Pager 被误判为切站。

            val touchSlop = viewConfiguration.touchSlop
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (!change.pressed) return@awaitEachGesture
                if (!change.isConsumed) {
                    val dx = change.position.x - down.position.x
                    val dy = change.position.y - down.position.y
                    if (shouldConsumeSiteSwipeGuardDrag(
                            dx = dx,
                            dy = dy,
                            touchSlop = touchSlop,
                            edgeBlocked = edgeBlocked,
                            childBlocked = childBlocked
                        )
                    ) {
                        change.consume()
                    }
                }
            }
        }
    }
}

/**
 * 站点平滑左右切换容器：
 * - 基于 [HorizontalPager] 提供跟手实时位移、页间间距（12dp）与柔和景深缩放/淡入淡出过渡
 * - 点击顶栏胶囊改变 [activeSiteId] 时平滑滚动过去，拖动进度通过 [pagerState] 双向同步
 * - 自动保护左右系统手势边缘与 [excludeFromSiteSwipe] 标记的横向子组件
 */
@Composable
internal fun SiteHorizontalPager(
    sites: List<JsoupSiteConfig>,
    activeSiteId: String,
    onSwitchSite: (String) -> Unit,
    modifier: Modifier = Modifier,
    pagerState: PagerState = rememberSitePagerState(sites, activeSiteId),
    swipeGuard: SiteSwipeGestureGuard = remember { SiteSwipeGestureGuard() },
    edgeGuardDp: Dp = 36.dp,
    pageContent: @Composable (site: JsoupSiteConfig, swipeGuard: SiteSwipeGestureGuard) -> Unit
) {
    if (sites.isEmpty()) return
    if (sites.size == 1) {
        Box(modifier = modifier.fillMaxSize()) {
            pageContent(sites.first(), swipeGuard)
        }
        return
    }

    val haptics = rememberAppHaptics()
    val currentHaptics by rememberUpdatedState(haptics)
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentSites by rememberUpdatedState(sites)
    val currentActiveSiteId by rememberUpdatedState(activeSiteId)
    val currentOnSwitchSite by rememberUpdatedState(onSwitchSite)
    val targetIndex = sites.indexOfFirst { it.id == activeSiteId }.coerceIn(0, sites.lastIndex)
    var hasSyncedInitial by remember { mutableStateOf(false) }
    // 胶囊点击 / 首次同步属于程序化滚动：胶囊自己已经给过 tick，这里不再重复震动
    val programmaticScroll = remember { mutableStateOf(false) }

    // 外部（胶囊点击或跨页切站）变更 activeSiteId 时，将 Pager 同步至目标页
    LaunchedEffect(targetIndex, pagerState) {
        val shouldSnapWithoutAnimation = !hasSyncedInitial ||
            !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        hasSyncedInitial = true
        programmaticScroll.value = true
        try {
            if (shouldSnapWithoutAnimation) {
                if (pagerState.currentPage != targetIndex) {
                    pagerState.scrollToPage(targetIndex)
                }
                return@LaunchedEffect
            }
            if (pagerState.targetPage != targetIndex ||
                (!pagerState.isScrollInProgress && pagerState.currentPage != targetIndex)
            ) {
                pagerState.animateScrollToPage(
                    page = targetIndex,
                    animationSpec = Motion.SitePageSnap
                )
            }
        } finally {
            programmaticScroll.value = false
        }
    }

    // 跟手触感：拖动（或惯性）越过页宽一半、判定会落到相邻站点的那一刻立刻震一次，
    // 不再等吸附动画跑完；程序化滚动跳过，避免与胶囊点击的反馈重复
    LaunchedEffect(pagerState) {
        var lastTickPage = pagerState.settledPage
        snapshotFlow {
            Triple(
                (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                    .coerceIn(0f, (pagerState.pageCount - 1).coerceAtLeast(0).toFloat()),
                pagerState.isScrollInProgress,
                pagerState.settledPage
            )
        }.collect { (position, scrolling, settled) ->
            if (programmaticScroll.value) return@collect
            if (!scrolling) {
                // 静止时把基准对齐到落定页，下一次手势的第一次判定不会误震
                lastTickPage = settled
                return@collect
            }
            val prospectivePage = position.roundToInt()
            if (prospectivePage != lastTickPage) {
                lastTickPage = prospectivePage
                currentHaptics.tick()
            }
        }
    }

    // 手势拖动并落定到新站点后，通知上层切换激活站点（触感已在拖动过程中给出）
    LaunchedEffect(pagerState) {
        snapshotFlow {
            Triple(
                pagerState.isScrollInProgress,
                pagerState.settledPage,
                pagerState.currentPage
            )
        }.collect { (scrolling, settled, current) ->
            if (!scrolling && settled == current) {
                val settledSiteId = currentSites.getOrNull(settled)?.id ?: return@collect
                if (settledSiteId != currentActiveSiteId) {
                    currentOnSwitchSite(settledSiteId)
                }
            }
        }
    }

    HorizontalPager(
        state = pagerState,
        modifier = modifier.fillMaxSize(),
        beyondViewportPageCount = 1,
        pageSpacing = 12.dp,
        flingBehavior = PagerDefaults.flingBehavior(
            state = pagerState,
            snapPositionalThreshold = 0.35f,
            snapAnimationSpec = Motion.SitePageSnap
        ),
        key = { index -> sites.getOrNull(index)?.id ?: index }
    ) { pageIndex ->
        val site = sites.getOrNull(pageIndex) ?: return@HorizontalPager
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val pageOffset = ((pagerState.currentPage - pageIndex) +
                        pagerState.currentPageOffsetFraction).coerceIn(-1f, 1f)
                    val visual = computeSitePageVisualState(pageOffset)
                    scaleX = visual.scale
                    scaleY = visual.scale
                    alpha = visual.alpha
                }
                .guardParentPagerSwipe(
                    guard = swipeGuard,
                    edgeGuardDp = edgeGuardDp
                )
        ) {
            pageContent(site, swipeGuard)
        }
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
    val currentHaptics by rememberUpdatedState(haptics)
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
            var thresholdTicked = false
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
                            // 兜底：位移一步跨过阈值直接抬手时，补一次（正常路径已在拖动中给出）
                            if (!thresholdTicked) currentHaptics.tick()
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

                // 跟手：越过切换阈值的那一刻立刻反馈，不等抬手
                if (horizontalLocked && !thresholdTicked && abs(dx) >= currentThresholdPx) {
                    thresholdTicked = true
                    currentHaptics.tick()
                }
            }
        }
    }
}
