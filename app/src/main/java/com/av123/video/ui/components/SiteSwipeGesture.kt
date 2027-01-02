package com.av123.video.ui.components

import androidx.compose.foundation.MutatePriority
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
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
import kotlin.math.sign

/**
 * 标记落在子级横向滚动区域（轮播/筛选胶囊/继续观看/分页条）内的触控指针，
 * 避免父级水平切站手势在边界或短列表时抢占事件。
 *
 * 使用集合记录多指/重叠区域，并随手势结束或组件移出组合释放对应指针 ID：
 * 只要残留一次，之后所有切站手势都会被误判成「落在子级横滚区」而永久失效。
 */
internal class SiteSwipeGestureGuard {
    private val blockedPointers = linkedSetOf<PointerId>()

    var blockedPointerId: PointerId?
        get() = blockedPointers.lastOrNull()
        set(value) {
            blockedPointers.clear()
            if (value != null) blockedPointers.add(value)
        }

    fun block(pointerId: PointerId) {
        blockedPointers.add(pointerId)
    }

    fun isBlocked(pointerId: PointerId): Boolean = pointerId in blockedPointers

    /** 手势结束或组件被移出组合时释放标记；仅移除当前指针 ID */
    fun release(pointerId: PointerId) {
        blockedPointers.remove(pointerId)
    }
}

/** 记录 [down] 命中的子级横滚区，直到该指针抬起；取消/移出组合时也必须释放标记 */
private suspend fun AwaitPointerEventScope.trackBlockedPointer(
    guard: SiteSwipeGestureGuard,
    down: PointerInputChange
) {
    guard.block(down.id)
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
 * 锁定前的切站方向裁决结果（配合 Initial/Main 双阶段协调）：
 * - [ABORT]：确定不属于切站（子级横滚区 / 系统边缘 / 纵向主导），立刻退出且绝不 consume
 * - [WAIT]：尚未越过 touchSlop 或方向仍在滞回区间，继续观察
 * - [CHECK_MAIN]：明确横向且纵向未过 slop、按下时子级未抢占；等 Main 阶段让未挂守卫的横滚子级先消费
 * - [LOCK_NOW]：明确横向且子级纵向容器可能抢占（纵向已过 slop 或按下时正在惯性滚动），直接在 Initial 锁定
 */
internal enum class SitePreLockDecision {
    ABORT,
    WAIT,
    CHECK_MAIN,
    LOCK_NOW
}

/**
 * 纯函数形式的锁定前方向裁决，供 [siteHorizontalDragSwitch] 与单元测试复用。
 */
internal fun resolveSiteDragPreLock(
    dx: Float,
    dy: Float,
    touchSlop: Float,
    childBlocked: Boolean,
    edgeBlocked: Boolean,
    pageCount: Int,
    downWasConsumed: Boolean = false
): SitePreLockDecision {
    if (pageCount <= 1 || childBlocked || edgeBlocked) return SitePreLockDecision.ABORT
    val absDx = abs(dx)
    val absDy = abs(dy)
    if (absDy > touchSlop && absDy > absDx * 1.1f) return SitePreLockDecision.ABORT
    if (absDx <= touchSlop || absDx <= absDy * 1.1f) return SitePreLockDecision.WAIT
    // 纵向位移已达到垂直滚动门槛，或按下时子级列表正在惯性滚动：
    // 必须在 Initial 阶段抢先锁定，防止 LazyVerticalGrid 按单轴 slop 误吞斜向横滑
    return if (downWasConsumed || absDy >= touchSlop) {
        SitePreLockDecision.LOCK_NOW
    } else {
        SitePreLockDecision.CHECK_MAIN
    }
}

/**
 * 计算松手后的目标站点页码：
 * - 位移越过 [commitFraction] 直接切向目标页；
 * - 否则若松手水平速度超过 [minFlingVelocityPxPerSec] 且与拖拽方向一致，同样允许轻拂切站；
 * - 反向回拉或未达标则回弹至 [startPage]。
 */
internal fun resolveSiteSettleTarget(
    startPage: Int,
    lastFraction: Float,
    velocityXPxPerSec: Float,
    minFlingVelocityPxPerSec: Float,
    pageCount: Int,
    commitFraction: Float = SITE_SWITCH_COMMIT_FRACTION
): Int {
    if (pageCount <= 1) return 0
    val lastIndex = pageCount - 1
    val safeStart = startPage.coerceIn(0, lastIndex)
    val sameDirection = lastFraction == 0f || velocityXPxPerSec * (-lastFraction) > 0f
    val step = when {
        abs(lastFraction) >= commitFraction -> lastFraction.sign.toInt()
        abs(velocityXPxPerSec) >= minFlingVelocityPxPerSec && sameDirection ->
            (-velocityXPxPerSec).sign.toInt()
        else -> 0
    }
    return (safeStart + step).coerceIn(0, lastIndex)
}

/**
 * 站点 Pager 唯一的横向手势入口：外层 [HorizontalPager] 关闭自身 userScroll，
 * 全部切站由这里以 Initial/Main 双阶段协调裁决：
 * - 命中 [excludeFromSiteSwipe] 或系统边缘区的手势在 Frame 0 Main 立刻放行；
 * - 纵向主导的手势绝不 consume，完整留给 `LazyVerticalGrid` / 下拉刷新；
 * - 横向主导的手势通过单一 [Channel] 驱动 `pagerState.scroll(MutatePriority.UserInput)` 连续跟手，
 *   不再受 `scrollToPage` `[-0.5, 0.5]` 限制，也不会因每帧新建协程与落定动画抢锁导致半路卡死。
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
    val minFlingVelocityPx = with(density) { 400.dp.toPx() }
    val scope = rememberCoroutineScope()

    return pointerInput(pagerState, guard) {
        // 跨手势共享单一在途滚动/落定任务与代数标记：
        // 任何新拖拽或落定都会同步取消旧任务并接管 dragging 释放权，杜绝 MutatorMutex 互取消后半路卡死。
        var activeScrollJob: Job? = null
        var activeMotionId = 0

        fun launchSettle(targetPage: Int) {
            activeScrollJob?.cancel()
            val settleMotionId = ++activeMotionId
            dragging.value = true
            activeScrollJob = scope.launch {
                try {
                    pagerState.animateScrollToPage(
                        page = targetPage,
                        animationSpec = Motion.SitePageSnap
                    )
                } finally {
                    if (activeMotionId == settleMotionId) {
                        dragging.value = false
                    }
                }
            }
        }

        awaitEachGesture {
            if (currentSites.size <= 1) return@awaitEachGesture
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            // 等到同一 DOWN 事件的 Main 阶段：此时所有子级 Initial（excludeFromSiteSwipe）已执行完毕，
            // 且子级 Main（如惯性滚动中的 LazyVerticalGrid）是否消费了 DOWN 也已确定。
            val downMainEvent = awaitPointerEvent(PointerEventPass.Main)
            val downMainChange = downMainEvent.changes.firstOrNull { it.id == down.id }
            if (downMainChange == null || !downMainChange.pressed) return@awaitEachGesture

            val width = size.width.toFloat()
            val edgeBlocked = width > currentLeftGuardPx + currentRightGuardPx &&
                (down.position.x < currentLeftGuardPx || down.position.x > width - currentRightGuardPx)
            val childBlocked = guard.isBlocked(down.id)
            if (childBlocked || edgeBlocked) return@awaitEachGesture

            val downWasConsumed = downMainChange.isConsumed
            val touchSlop = viewConfiguration.touchSlop
            val stridePx = width + pageSpacingPx
            val velocityTracker = VelocityTracker().apply {
                addPosition(down.uptimeMillis, down.position)
            }

            var locked = false
            var ticked = false
            var settleLaunched = false
            var cancelled = false
            var startPage = 0
            var dragStartOffset = 0f
            var lockOriginX = down.position.x
            var minPos = 0f
            var maxPos = 0f
            var lastFraction = 0f
            var dragChannel: Channel<Float>? = null
            var myDragMotionId = -1

            fun lockDrag(currentX: Float) {
                if (locked) return
                val pageCount = currentSites.size
                val lastIndex = (pageCount - 1).coerceAtLeast(0)
                dragStartOffset = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                    .coerceIn(0f, lastIndex.toFloat())
                startPage = dragStartOffset.roundToInt().coerceIn(0, lastIndex)
                minPos = (startPage - 1).coerceAtLeast(0).toFloat()
                maxPos = (startPage + 1).coerceAtMost(lastIndex).toFloat()
                lockOriginX = currentX
                lastFraction = dragStartOffset - startPage
                locked = true

                activeScrollJob?.cancel()
                val motionId = ++activeMotionId
                myDragMotionId = motionId
                dragging.value = true
                val channel = Channel<Float>(Channel.UNLIMITED)
                dragChannel = channel
                activeScrollJob = scope.launch {
                    try {
                        pagerState.scroll(MutatePriority.UserInput) {
                            for (desiredPos in channel) {
                                var latestPos = desiredPos
                                while (true) {
                                    val next = channel.tryReceive().getOrNull() ?: break
                                    latestPos = next
                                }
                                val currentPos = pagerState.currentPage + pagerState.currentPageOffsetFraction
                                val deltaPx = (latestPos - currentPos) * stridePx
                                if (abs(deltaPx) > 0.01f) {
                                    scrollBy(deltaPx)
                                }
                            }
                        }
                    } finally {
                        if (activeMotionId == motionId) {
                            dragging.value = false
                        }
                    }
                }
            }

            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.count { it.pressed } > 1) return@awaitEachGesture
                    val change = event.changes.firstOrNull { it.id == down.id }
                        ?: return@awaitEachGesture
                    if (!change.pressed) break

                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                    val dx = change.position.x - down.position.x
                    val dy = change.position.y - down.position.y

                    if (!locked) {
                        when (
                            resolveSiteDragPreLock(
                                dx = dx,
                                dy = dy,
                                touchSlop = touchSlop,
                                childBlocked = guard.isBlocked(down.id),
                                edgeBlocked = edgeBlocked,
                                pageCount = currentSites.size,
                                downWasConsumed = downWasConsumed
                            )
                        ) {
                            SitePreLockDecision.ABORT -> return@awaitEachGesture
                            SitePreLockDecision.WAIT -> continue
                            SitePreLockDecision.CHECK_MAIN -> {
                                val mainEvent = awaitPointerEvent(PointerEventPass.Main)
                                val mainChange = mainEvent.changes.firstOrNull { it.id == down.id }
                                    ?: return@awaitEachGesture
                                if (!mainChange.pressed) break
                                // 未挂守卫的横向子容器（如测试中的裸 LazyRow）在 Main 阶段已消费时让出
                                if (mainChange.isConsumed) return@awaitEachGesture
                                mainChange.consume()
                                lockDrag(mainChange.position.x)
                            }
                            SitePreLockDecision.LOCK_NOW -> {
                                change.consume()
                                lockDrag(change.position.x)
                            }
                        }
                        continue
                    }

                    // 起手轻微横向抖动后明确转为纵向：把 Pager 弹回，手势让给列表
                    if (abs(dy) > abs(dx) * 1.6f && abs(dy) > touchSlop * 2f) {
                        settleLaunched = true
                        launchSettle(startPage)
                        return@awaitEachGesture
                    }

                    // 锁定后在 Initial 阶段消费事件，彻底阻止底层网格滚动或卡片长按/水波纹误触发
                    change.consume()
                    val rawDeltaFraction = -(change.position.x - lockOriginX) / stridePx
                    val desiredPos = (dragStartOffset + rawDeltaFraction).coerceIn(minPos, maxPos)
                    lastFraction = desiredPos - startPage
                    dragChannel?.trySend(desiredPos)
                    if (!ticked && abs(lastFraction) >= SITE_SWITCH_COMMIT_FRACTION) {
                        ticked = true
                        currentOnCrossHalfPage()
                    }
                }

                if (locked) {
                    val velocityX = velocityTracker.calculateVelocity().x
                    val target = resolveSiteSettleTarget(
                        startPage = startPage,
                        lastFraction = lastFraction,
                        velocityXPxPerSec = velocityX,
                        minFlingVelocityPxPerSec = minFlingVelocityPx,
                        pageCount = currentSites.size
                    )
                    dragChannel?.close()
                    dragChannel = null
                    settleLaunched = true
                    launchSettle(target)
                }
            } catch (e: CancellationException) {
                cancelled = true
                throw e
            } finally {
                dragChannel?.close()
                dragChannel = null
                if (cancelled) {
                    activeScrollJob?.cancel()
                    activeScrollJob = null
                    if (myDragMotionId != -1 && activeMotionId == myDragMotionId) {
                        dragging.value = false
                    }
                } else if (!settleLaunched && locked) {
                    launchSettle(startPage)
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
            if (pagerState.currentPage != targetIndex || abs(pagerState.currentPageOffsetFraction) > 0.001f) {
                pagerState.scrollToPage(targetIndex)
            }
            return@LaunchedEffect
        }
        if (pagerState.targetPage != targetIndex ||
            (!pagerState.isScrollInProgress &&
                (pagerState.currentPage != targetIndex || abs(pagerState.currentPageOffsetFraction) > 0.001f))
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
            if (down.isConsumed || guard?.isBlocked(down.id) == true) return@awaitEachGesture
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
