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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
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
import kotlin.math.sign

/**
 * 标记落在子级横向滚动区域（轮播/筛选胶囊/继续观看/分页条）内的触控指针，
 * 避免父级水平切站手势在边界或短列表时抢占事件。
 *
 * Android 单指手势的 [PointerId] 恒为 0，所以标记必须随手势结束释放：
 * 只要残留一次，之后所有切站手势都会被误判成「落在子级横滚区」而永久失效。
 */
internal class SiteSwipeGestureGuard {
    var blockedPointerId: PointerId? = null

    /** 手势结束或组件被移出组合时释放标记；只在 ID 仍属于该次手势时才清除 */
    fun release(pointerId: PointerId) {
        if (blockedPointerId == pointerId) blockedPointerId = null
    }
}

/** 记录 [down] 命中的子级横滚区，直到该指针抬起；取消/移出组合时也必须释放标记 */
private suspend fun AwaitPointerEventScope.trackBlockedPointer(
    guard: SiteSwipeGestureGuard,
    down: PointerInputChange
) {
    guard.blockedPointerId = down.id
    try {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change == null || !change.pressed) break
        }
    } finally {
        // 指针抬起、手势被系统取消、或组件在滑动途中被移出组合都要走到这里，
        // 否则残留的 PointerId(0) 会让后续切站手势永久失效
        guard.release(down.id)
    }
}

/**
 * 标记子级横向滚动组件：在 Initial 阶段记录命中的指针 ID，
 * 让父级 [siteHorizontalSwipe] 或 [SiteHorizontalPager] 在 Main 阶段放行整次手势。
 *
 * [canScroll] 在「按下那一刻」求值，而不是组合期。横向列表是否可滚动要等布局完成
 * 才准确：组合期取值时，数据刚到达的首帧 `canScrollForward` 仍是 false，横滑会被
 * 误判成「内容没铺满」而直接切站；按下时求值也避免状态变化重建 pointerInput
 * 而中断进行中的手势。
 */
@Composable
internal fun Modifier.excludeFromSiteSwipe(
    guard: SiteSwipeGestureGuard,
    canScroll: () -> Boolean
): Modifier {
    val currentCanScroll by rememberUpdatedState(canScroll)
    return pointerInput(guard) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            // 已滑到尽头 / 内容没铺满时不再抢手势，交给外层切站，避免形成死区
            if (!currentCanScroll()) return@awaitEachGesture
            trackBlockedPointer(guard, down)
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

/** 越过该比例即判定会落到相邻站点，与 Pager 的 snapPositionalThreshold 保持一致 */
private const val SITE_SWITCH_COMMIT_FRACTION = 0.35f

/**
 * PagerState.scrollToPage 的 pageOffsetFraction 只接受 [-0.5, 0.5]，
 * 越界会抛 IllegalArgumentException（Compose Foundation 内部 require）。
 * 跟手位移按整页宽度换算，长滑必然超过半页，必须钳位后再交给 Pager。
 */
internal fun clampSiteDragFraction(fraction: Float): Float =
    fraction.coerceIn(-0.5f, 0.5f)

/**
 * 一次拖拽的裁决结果：
 * - [abort]：手势不属于切站，立刻停止跟踪，事件原封不动留给子级滚动组件
 * - [fraction]：已判定为横向切站，返回驱动 Pager 的连续页偏移
 * - `fraction == null`：还没过 touchSlop，继续观察
 *
 * 注意这里不再有「先 consume 再判断」：在子级滚动组件的上游提前 consume，
 * 会让纵向列表和内层轮播永远拿不到完整手势，这是上一版滑动全乱的根因。
 */
internal data class SiteDragResolution(
    val abort: Boolean,
    val fraction: Float? = null
)

/**
 * 纯函数形式的切站方向裁决，便于单元测试覆盖所有方向组合。
 *
 * 纵向意图优先（滞留系数 1.1f），只有明确横向、且起点不在子级横滚区/系统手势边缘时
 * 才把这一整次手势交给站点 Pager；方向一旦锁定就不再改判。
 */
internal fun resolveSiteDragFraction(
    dx: Float,
    dy: Float,
    touchSlop: Float,
    startPage: Int,
    stridePx: Float,
    childBlocked: Boolean,
    edgeBlocked: Boolean,
    pageCount: Int,
    locked: Boolean,
    consumed: Boolean = false
): SiteDragResolution {
    if (pageCount <= 1 || stridePx <= 0f) return SiteDragResolution(abort = true)
    if (!locked) {
        // 已被子级滚动容器（轮播/继续观看/纵向列表）消费时立刻让出，防止双重滚动或误切站
        if (consumed) return SiteDragResolution(abort = true)
        // 纵向（含斜向纵向）直接退出：LazyVerticalGrid / 下拉刷新自己处理
        if (abs(dy) > touchSlop && abs(dy) > abs(dx) * 1.1f) {
            return SiteDragResolution(abort = true)
        }
        // 还没过门槛，继续观察，绝不能提前 consume
        if (abs(dx) <= touchSlop || abs(dx) <= abs(dy) * 1.1f) {
            return SiteDragResolution(abort = false)
        }
        // 起点属于子级横滚区或系统返回手势区：整次手势都不参与切站
        if (childBlocked || edgeBlocked) return SiteDragResolution(abort = true)
    }
    val raw = (-dx / stridePx).coerceIn(-1f, 1f)
    val fraction = when {
        startPage <= 0 && raw < 0f -> 0f
        startPage >= pageCount - 1 && raw > 0f -> 0f
        else -> raw
    }
    return SiteDragResolution(abort = false, fraction = fraction)
}

/**
 * 站点 Pager 唯一的横向手势入口：外层 [HorizontalPager] 关闭自身 userScroll，
 * 全部切站由这里裁决。只有已经判定为横向的手势才会 consume，
 * 纵向滚动、轮播、继续观看与系统边缘手势完全不受干扰。
 */
@Composable
internal fun Modifier.siteHorizontalDragSwitch(
    pagerState: PagerState,
    sites: List<JsoupSiteConfig>,
    guard: SiteSwipeGestureGuard,
    dragging: MutableState<Boolean>,
    onCrossHalfPage: () -> Unit,
    edgeGuardDp: Dp = 36.dp
): Modifier {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val systemGestures = WindowInsets.systemGestures
    val currentSites by rememberUpdatedState(sites)
    val currentOnCrossHalfPage by rememberUpdatedState(onCrossHalfPage)
    val currentLeftGuardPx by rememberUpdatedState(
        maxOf(
            with(density) { edgeGuardDp.toPx() },
            systemGestures.getLeft(density, layoutDirection).toFloat()
        )
    )
    val currentRightGuardPx by rememberUpdatedState(
        maxOf(
            with(density) { edgeGuardDp.toPx() },
            systemGestures.getRight(density, layoutDirection).toFloat()
        )
    )
    val pageSpacingPx = with(density) { 12.dp.toPx() }
    val scope = rememberCoroutineScope()

    return pointerInput(pagerState, guard) {
        awaitEachGesture {
            if (currentSites.size <= 1) return@awaitEachGesture
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.isConsumed) return@awaitEachGesture
            val width = size.width.toFloat()
            val edgeBlocked = width > currentLeftGuardPx + currentRightGuardPx &&
                (down.position.x < currentLeftGuardPx || down.position.x > width - currentRightGuardPx)
            // 起点归属整次手势不再动态改判，避免横滑途中越过区块边界导致两边都不响应
            val childBlocked = guard.blockedPointerId == down.id
            val touchSlop = viewConfiguration.touchSlop
            val stridePx = width + pageSpacingPx
            val startPage = pagerState.currentPage.coerceIn(0, currentSites.lastIndex)
            var locked = false
            var ticked = false
            var settleLaunched = false
            var lastFraction = 0f
            // 跟手滚动只保留一个在途任务：每帧新建协程会与落定动画抢 MutatorMutex，
            // 出现旧偏移覆盖新偏移的回弹抖动。
            var dragJob: Job? = null
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    if (event.changes.count { it.pressed } > 1) return@awaitEachGesture
                    val change = event.changes.firstOrNull { it.id == down.id }
                        ?: return@awaitEachGesture
                    if (!change.pressed) break

                    val dx = change.position.x - down.position.x
                    val dy = change.position.y - down.position.y
                    // 起手轻微横向抖动后明确转为纵向：把 Pager 弹回，手势让给列表
                    if (locked && abs(dy) > abs(dx) * 1.6f && abs(dy) > touchSlop * 2f) {
                        settleLaunched = true
                        scope.launch {
                            pagerState.animateScrollToPage(
                                page = startPage,
                                animationSpec = Motion.SitePageSnap
                            )
                            dragging.value = false
                        }
                        return@awaitEachGesture
                    }

                    val resolution = resolveSiteDragFraction(
                        dx = dx,
                        dy = dy,
                        touchSlop = touchSlop,
                        startPage = startPage,
                        stridePx = stridePx,
                        childBlocked = childBlocked || guard.blockedPointerId == change.id,
                        edgeBlocked = edgeBlocked,
                        pageCount = currentSites.size,
                        locked = locked,
                        consumed = change.isConsumed
                    )
                    if (resolution.abort) return@awaitEachGesture
                    val fraction = resolution.fraction ?: continue
                    if (!locked) {
                        locked = true
                        dragging.value = true
                    }
                    lastFraction = fraction
                    // 只在确认切站后消费，其它手势的事件留给真正的处理者
                    change.consume()
                    // PagerState.scrollToPage 要求 pageOffsetFraction ∈ [-0.5, 0.5]，
                    // 越界会直接抛 IllegalArgumentException；滑过半屏必须钳位，否则崩溃。
                    val clampedFraction = clampSiteDragFraction(fraction)
                    dragJob?.cancel()
                    dragJob = scope.launch { pagerState.scrollToPage(startPage, clampedFraction) }
                    if (!ticked && abs(fraction) >= SITE_SWITCH_COMMIT_FRACTION) {
                        ticked = true
                        currentOnCrossHalfPage()
                    }
                }

                if (locked) {
                    val step = if (abs(lastFraction) >= SITE_SWITCH_COMMIT_FRACTION) {
                        lastFraction.sign.toInt()
                    } else {
                        0
                    }
                    val target = (startPage + step).coerceIn(0, currentSites.lastIndex)
                    settleLaunched = true
                    scope.launch {
                        pagerState.animateScrollToPage(
                            page = target,
                            animationSpec = Motion.SitePageSnap
                        )
                        dragging.value = false
                    }
                }
            } finally {
                // 兜底释放子级横滚区标记：子级节点若在手势途中被移出组合，
                // 残留的 PointerId 会让之后每一次切站手势都被误判为「落在子级横滚区」
                guard.release(down.id)
                // 多指/指针丢失等非正常退出也要放开落定监听，避免 onSwitchSite 永远不触发。
                // 已消费过半页偏移的手势必须回弹，否则 Pager 会停在两页之间，
                // settledPage 就近判定还可能触发一次非用户意图的切站。
                if (!settleLaunched) {
                    if (locked) {
                        dragJob?.cancel()
                        scope.launch {
                            pagerState.animateScrollToPage(
                                page = startPage,
                                animationSpec = Motion.SitePageSnap
                            )
                            dragging.value = false
                        }
                    } else {
                        dragging.value = false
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
 * - 横滑切站由 [siteHorizontalDragSwitch] 统一裁决，避开系统手势边缘与
 *   [excludeFromSiteSwipe] 标记的横向子组件；Pager 自身不参与手势竞争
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
    // 手势进行中禁止落定回调抢跑；触感改由 dragSwitch 在越过判定点时直接给出
    val dragging = remember { mutableStateOf(false) }

    // 外部（胶囊点击）变更 activeSiteId 时，将 Pager 同步至目标页
    LaunchedEffect(targetIndex, pagerState) {
        val shouldSnapWithoutAnimation = !hasSyncedInitial ||
            !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        hasSyncedInitial = true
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
    }

    // 手势落定到新站点后通知上层；拖动期间的中间态一律忽略，避免误切站
    LaunchedEffect(pagerState) {
        snapshotFlow {
            Triple(!dragging.value, pagerState.isScrollInProgress, pagerState.settledPage)
        }.collect { (idle, scrolling, settled) ->
            if (!idle || scrolling) return@collect
            val settledSiteId = currentSites.getOrNull(settled)?.id ?: return@collect
            if (settledSiteId != currentActiveSiteId) {
                currentOnSwitchSite(settledSiteId)
            }
        }
    }

    HorizontalPager(
        state = pagerState,
        modifier = modifier
            .fillMaxSize()
            .siteHorizontalDragSwitch(
                pagerState = pagerState,
                sites = sites,
                guard = swipeGuard,
                dragging = dragging,
                onCrossHalfPage = { currentHaptics.tick() },
                edgeGuardDp = edgeGuardDp
            ),
        userScrollEnabled = false,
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
