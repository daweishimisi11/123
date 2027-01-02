package com.av123.video.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.rememberAppHaptics
import kotlin.math.abs
import kotlin.math.min

/** 拖拽排序列表的单行高度 */
private val GROUP_SORT_ROW_HEIGHT = 58.dp

/** 行间距：换位判定步长必须用「行高 + 间距」，否则每次换位视觉上会跳一截 */
private val GROUP_SORT_ROW_GAP = 6.dp

/** 与 [AppShapes.Medium] 一致的圆角，用于绘制原槽位底槽提示 */
private val GROUP_SORT_ROW_CORNER = 12.dp

/** 拖拽浮起时的额外缩放量（最终缩放 1.025f）与阴影高度 */
private const val GROUP_SORT_DRAG_SCALE_DELTA = 0.025f
private val GROUP_SORT_DRAG_ELEVATION = 10.dp
private const val GROUP_SORT_SETTLE_EPSILON_PX = 0.5f

/** 边缘自动滚动触发区相对行高的比例与最大速度倍率（行步长/秒） */
private const val GROUP_SORT_AUTO_SCROLL_ZONE_FACTOR = 0.85f
private const val GROUP_SORT_AUTO_SCROLL_MAX_ZONE_FRACTION = 0.25f
private const val GROUP_SORT_AUTO_SCROLL_SPEED_ROWS_PER_SEC = 7.5f
private const val GROUP_SORT_AUTO_SCROLL_BASE_SPEED_RATIO = 0.2f

/**
 * 纯函数：根据当前拖拽行在可视区内的位置计算边缘自动滚动速度（px/s，向上为负、向下为正）。
 *
 * - 进入顶部/底部 [edgeZonePx] 触发区后立即启动平滑滚动，越靠近或超出边缘越快；
 * - 已到达滚动边界（`!canScrollUp` / `!canScrollDown`）或参数非法时返回 `0f`。
 */
internal fun computeEdgeAutoScrollVelocityPxPerSec(
    rowTopInViewportPx: Float,
    rowHeightPx: Float,
    viewportHeightPx: Float,
    edgeZonePx: Float,
    maxSpeedPxPerSec: Float,
    canScrollUp: Boolean,
    canScrollDown: Boolean
): Float {
    if (!rowTopInViewportPx.isFinite() ||
        !rowHeightPx.isFinite() ||
        !viewportHeightPx.isFinite() ||
        !edgeZonePx.isFinite() ||
        !maxSpeedPxPerSec.isFinite() ||
        viewportHeightPx <= 0f ||
        rowHeightPx <= 0f ||
        edgeZonePx <= 0f ||
        maxSpeedPxPerSec <= 0f
    ) {
        return 0f
    }
    if (rowTopInViewportPx < edgeZonePx && canScrollUp) {
        val ratio = ((edgeZonePx - rowTopInViewportPx) / edgeZonePx).coerceIn(0f, 1f)
        val factor = GROUP_SORT_AUTO_SCROLL_BASE_SPEED_RATIO +
            (1f - GROUP_SORT_AUTO_SCROLL_BASE_SPEED_RATIO) * ratio
        return -maxSpeedPxPerSec * factor
    }
    val rowBottomInViewportPx = rowTopInViewportPx + rowHeightPx
    val bottomThreshold = viewportHeightPx - edgeZonePx
    if (rowBottomInViewportPx > bottomThreshold && canScrollDown) {
        val ratio = ((rowBottomInViewportPx - bottomThreshold) / edgeZonePx).coerceIn(0f, 1f)
        val factor = GROUP_SORT_AUTO_SCROLL_BASE_SPEED_RATIO +
            (1f - GROUP_SORT_AUTO_SCROLL_BASE_SPEED_RATIO) * ratio
        return maxSpeedPxPerSec * factor
    }
    return 0f
}

/** 排序面板条目：仅需稳定 id 与展示名称，供关注分组与视频收藏夹共用 */
@Immutable
internal data class GroupSortItem(
    val id: Long,
    val name: String
)

/** 单步拖拽重排结果：返回新顺序、更新后位次、剩余偏移及实际跨越换位次数 */
internal data class DragReorderResult<T>(
    val items: List<T>,
    val index: Int,
    val dragOffsetPx: Float,
    val swapCount: Int
)

/** 把条目从 [from] 移到 [to]，越界或无变化时原样返回，便于独立验证换位逻辑 */
internal fun <T> moveItemInList(list: List<T>, from: Int, to: Int): List<T> {
    if (from == to || from !in list.indices || to !in list.indices) return list
    return list.toMutableList().apply { add(to, removeAt(from)) }
}

/**
 * 位次夹紧：按当前条目索引限制拖拽偏移在首尾槽位之间，避免越界继续累积导致反向拖“还债”。
 */
internal fun clampDragOffset(
    offsetPx: Float,
    index: Int,
    itemCount: Int,
    rowPitchPx: Float
): Float {
    if (itemCount <= 1 || rowPitchPx <= 0f || index !in 0 until itemCount) return 0f
    val minOffset = -index * rowPitchPx
    val maxOffset = (itemCount - 1 - index) * rowPitchPx
    return offsetPx.coerceIn(minOffset, maxOffset)
}

/**
 * 推进一次拖拽位移：先做位次夹紧，再按 [rowPitchPx] 逐格换位并扣减已跨越步长。
 */
internal fun <T> advanceDragReorder(
    items: List<T>,
    currentIndex: Int,
    currentOffsetPx: Float,
    deltaPx: Float,
    rowPitchPx: Float
): DragReorderResult<T> {
    if (items.isEmpty() || rowPitchPx <= 0f || currentIndex !in items.indices) {
        return DragReorderResult(
            items = items,
            index = currentIndex,
            dragOffsetPx = 0f,
            swapCount = 0
        )
    }
    var list = items
    var index = currentIndex
    var offset = clampDragOffset(
        offsetPx = currentOffsetPx + deltaPx,
        index = index,
        itemCount = list.size,
        rowPitchPx = rowPitchPx
    )
    var swaps = 0
    while (offset >= rowPitchPx && index < list.lastIndex) {
        list = moveItemInList(list, index, index + 1)
        offset -= rowPitchPx
        index++
        swaps++
    }
    while (offset <= -rowPitchPx && index > 0) {
        list = moveItemInList(list, index, index - 1)
        offset += rowPitchPx
        index--
        swaps++
    }
    return DragReorderResult(
        items = list,
        index = index,
        dragOffsetPx = offset,
        swapCount = swaps
    )
}

/**
 * 计算重排后各条目的 FLIP 初始位移补偿（px）。
 *
 * 条目从 [oldIndex] 移到 [newIndex] 后，新布局位置在 `newIndex * rowPitchPx`；
 * 赋予 `(oldIndex - newIndex) * rowPitchPx` 的初始 `translationY`，可让视觉位置无缝停留在旧槽位，
 * 再平滑弹簧收敛至 `0f`。[excludedId] 用于跳过正在被手指拖拽的条目（它由自身拖拽偏移接管）。
 */
internal fun computeReorderFlipOffsets(
    previousOrderIds: List<Long>,
    currentOrderIds: List<Long>,
    rowPitchPx: Float,
    excludedId: Long? = null
): Map<Long, Float> {
    if (rowPitchPx <= 0f || previousOrderIds.isEmpty() || previousOrderIds == currentOrderIds) {
        return emptyMap()
    }
    val oldIndexById = HashMap<Long, Int>(previousOrderIds.size)
    previousOrderIds.forEachIndexed { index, id ->
        if (id !in oldIndexById) oldIndexById[id] = index
    }
    val offsets = mutableMapOf<Long, Float>()
    currentOrderIds.forEachIndexed { newIndex, id ->
        if (id == excludedId) return@forEachIndexed
        val oldIndex = oldIndexById[id] ?: return@forEachIndexed
        if (oldIndex != newIndex) {
            offsets[id] = (oldIndex - newIndex) * rowPitchPx
        }
    }
    return offsets
}

/**
 * 单行位移与落位动画状态。
 *
 * `syncOffsetPx` / `useSyncOffset` 用于在重排或松手的同一帧同步给出视觉补偿偏移，
 * 消除 `LaunchedEffect` 异步启动前的单帧闪跳；动画数值仅在 `graphicsLayer` 读取。
 */
private class GroupSortRowMotion {
    val offsetAnim = Animatable(0f)
    var syncOffsetPx by mutableFloatStateOf(0f)
    var useSyncOffset by mutableStateOf(false)
    var isSettling by mutableStateOf(false)
    var pendingSnapPx: Float? = null
    var pendingSnapSpec: SpringSpec<Float> = Motion.LayoutSpring
    var settleTrigger by mutableIntStateOf(0)

    fun currentOffsetPx(): Float = if (useSyncOffset) syncOffsetPx else offsetAnim.value

    fun scheduleOffsetAnimation(
        startPx: Float,
        spec: SpringSpec<Float>,
        markSettling: Boolean
    ) {
        syncOffsetPx = startPx
        useSyncOffset = true
        pendingSnapPx = startPx
        pendingSnapSpec = spec
        isSettling = markSettling
        settleTrigger++
    }

    fun cancelForDrag() {
        pendingSnapPx = null
        useSyncOffset = false
        isSettling = false
        settleTrigger++
    }
}

/**
 * 列表区独占竖直手势：列表自身滚动后剩下的位移就地吃掉，不再上抛给面板。
 *
 * 面板（`ModalBottomSheet`）默认把子级滚动后剩余的位移交给自身收放，于是列表滚到顶
 * 继续下拉、或内容不足一屏时，在列表区域上下滑会把面板一起拉动。列表区只允许滚列表，
 * 面板收放只由顶部小横条/标题等非列表区域触发。
 */
private object ListAreaVerticalScrollBlocker : NestedScrollConnection {
    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource
    ): Offset = available
}

/**
 * 分组/收藏夹顺序编辑面板：按住右侧把手上下拖动换位，完成后一次性写回完整顺序。
 *
 * 关键约束（均为线上问题回归）：
 * - 列表用 `key(item.id)`：否则换位后槽位内容互换会重置 pointerInput，拖一格就中断；
 * - 拖拽手势只挂在把手上：整行接管竖直手势会让面板彻底无法滚动，条目多于可视行时
 *   后面的条目永远够不到；
 * - 拖动到可视区外时按边缘自动滚动；
 * - 偏移按当前位次夹紧，避免拖到首尾后继续累积、反向拖要先"还债"；
 * - 面板固定全展开（`skipPartiallyExpanded`）：否则内容高于半屏时停在半展开态，
 *   上滑的语义会变成"把面板拉全"，与列表滚动抢同一个竖直手势；
 * - 列表区只滚列表：列表滚动后的剩余位移在列表子树内截断，列表能滚时上下滑不会拉动面板，
 *   面板收放只由顶部小横条/标题等非列表区域触发；
 * - 收起面板（小横条下拉、遮罩、返回键）默认保存当前顺序，与点「完成」等价。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GroupSortSheet(
    items: List<GroupSortItem>,
    title: String,
    hint: String,
    doneText: String,
    onConfirm: (List<Long>) -> Unit,
    onDismiss: () -> Unit
) {
    var ordered by remember(items) { mutableStateOf(items) }
    var draggingId by remember { mutableStateOf<Long?>(null) }
    var activeSlotIndex by remember { mutableIntStateOf(-1) }
    val dragOffsetState = remember { mutableFloatStateOf(0f) }
    val rowMotions = remember { mutableMapOf<Long, GroupSortRowMotion>() }
    val rowMotionFor: (Long) -> GroupSortRowMotion = remember {
        { id -> rowMotions.getOrPut(id) { GroupSortRowMotion() } }
    }
    LaunchedEffect(items) {
        val validIds = items.mapTo(HashSet()) { it.id }
        rowMotions.keys.retainAll(validIds)
    }

    val haptics = rememberAppHaptics()
    val density = LocalDensity.current
    val rowHeightPx = with(density) { GROUP_SORT_ROW_HEIGHT.toPx() }
    val rowPitchPx = with(density) { (GROUP_SORT_ROW_HEIGHT + GROUP_SORT_ROW_GAP).toPx() }
    val rowCornerPx = with(density) { GROUP_SORT_ROW_CORNER.toPx() }
    val slotBorderWidthPx = with(density) { 1.dp.toPx() }
    val scrollState = rememberScrollState()
    var viewportHeightPx by remember { mutableFloatStateOf(0f) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val saveAndDismiss = {
        onConfirm(ordered.map { it.id })
        onDismiss()
    }

    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val slotFillColor = scheme.primary.copy(alpha = if (isDark) 0.14f else 0.08f)
    val slotBorderColor = scheme.primary.copy(alpha = if (isDark) 0.28f else 0.2f)
    val slotAlpha = animateFloatAsState(
        targetValue = if (draggingId != null) 1f else 0f,
        animationSpec = if (draggingId != null) Motion.Overlay else Motion.FadeThrough,
        label = "groupSortSlotAlpha"
    )

    val applyOrderWithFlip: (List<GroupSortItem>, Long?) -> Unit = { newOrder, excludedId ->
        if (newOrder !== ordered) {
            val flipOffsets = computeReorderFlipOffsets(
                previousOrderIds = ordered.map { it.id },
                currentOrderIds = newOrder.map { it.id },
                rowPitchPx = rowPitchPx,
                excludedId = excludedId
            )
            flipOffsets.forEach { (id, deltaPx) ->
                val motion = rowMotionFor(id)
                motion.scheduleOffsetAnimation(
                    startPx = motion.currentOffsetPx() + deltaPx,
                    spec = Motion.LayoutSpring,
                    markSettling = false
                )
            }
            ordered = newOrder
        }
    }

    val applyDragDelta: (Long, Float) -> Unit = { activeId, delta ->
        val index = ordered.indexOfFirst { it.id == activeId }
        if (draggingId == activeId && index >= 0) {
            val result = advanceDragReorder(
                items = ordered,
                currentIndex = index,
                currentOffsetPx = dragOffsetState.floatValue,
                deltaPx = delta,
                rowPitchPx = rowPitchPx
            )
            dragOffsetState.floatValue = result.dragOffsetPx
            activeSlotIndex = result.index
            if (result.swapCount > 0) {
                applyOrderWithFlip(result.items, activeId)
                repeat(result.swapCount) { haptics.tick() }
            }
        }
    }

    // 边缘自动滚动：拖住停在顶部/底部边缘时按帧持续滚动，并将实际滚动量回补给拖拽偏移，
    // 确保条目始终紧跟手指并连续换位至最顶/最底
    LaunchedEffect(draggingId, viewportHeightPx, rowHeightPx, rowPitchPx) {
        val activeId = draggingId ?: return@LaunchedEffect
        var lastFrameNanos = 0L
        while (draggingId == activeId) {
            withFrameNanos { frameNanos ->
                val dtSec = if (lastFrameNanos == 0L) {
                    0f
                } else {
                    ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                }
                lastFrameNanos = frameNanos
                if (dtSec <= 0f || viewportHeightPx <= 0f) return@withFrameNanos
                val index = ordered.indexOfFirst { it.id == activeId }
                if (index < 0) return@withFrameNanos
                val edgeZonePx = min(
                    rowHeightPx * GROUP_SORT_AUTO_SCROLL_ZONE_FACTOR,
                    viewportHeightPx * GROUP_SORT_AUTO_SCROLL_MAX_ZONE_FRACTION
                )
                val rowTopInViewport =
                    index * rowPitchPx - scrollState.value + dragOffsetState.floatValue
                val velocity = computeEdgeAutoScrollVelocityPxPerSec(
                    rowTopInViewportPx = rowTopInViewport,
                    rowHeightPx = rowHeightPx,
                    viewportHeightPx = viewportHeightPx,
                    edgeZonePx = edgeZonePx,
                    maxSpeedPxPerSec = rowPitchPx * GROUP_SORT_AUTO_SCROLL_SPEED_ROWS_PER_SEC,
                    canScrollUp = scrollState.value > 0,
                    canScrollDown = scrollState.value < scrollState.maxValue
                )
                if (velocity != 0f) {
                    val consumed = scrollState.dispatchRawDelta(velocity * dtSec)
                    if (abs(consumed) > 0.01f) {
                        applyDragDelta(activeId, consumed)
                    }
                }
            }
        }
    }

    AppModalBottomSheet(
        // 收起面板默认保存更改，避免误触小横条/遮罩/返回键后丢失排序结果
        onDismissRequest = saveAndDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(bottom = 16.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 16.dp, top = 4.dp)
            )
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, top = 2.dp, bottom = 10.dp)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    // fill = false：内容少时面板自然变矮；屏幕矮时让列表先收缩，
                    // 而不是把底部「完成」按钮顶出可视区
                    .weight(1f, fill = false)
                    .heightIn(max = 420.dp)
                    // 必须在 verticalScroll 之外：列表消费不完的位移在这里截断，面板才不会跟着走
                    .nestedScroll(ListAreaVerticalScrollBlocker)
                    .onSizeChanged { viewportHeightPx = it.height.toFloat() }
                    .verticalScroll(scrollState, enabled = draggingId == null)
                    .drawBehind {
                        val alpha = slotAlpha.value.coerceIn(0f, 1f)
                        val slotIndex = activeSlotIndex
                        if (alpha > 0.001f && slotIndex in ordered.indices) {
                            val top = slotIndex * rowPitchPx
                            val corner = CornerRadius(rowCornerPx, rowCornerPx)
                            drawRoundRect(
                                color = slotFillColor.copy(alpha = slotFillColor.alpha * alpha),
                                topLeft = Offset(0f, top),
                                size = Size(size.width, rowHeightPx),
                                cornerRadius = corner
                            )
                            drawRoundRect(
                                color = slotBorderColor.copy(alpha = slotBorderColor.alpha * alpha),
                                topLeft = Offset(0f, top),
                                size = Size(size.width, rowHeightPx),
                                cornerRadius = corner,
                                style = Stroke(width = slotBorderWidthPx)
                            )
                        }
                    }
            ) {
                ordered.forEachIndexed { currentIndex, item ->
                    key(item.id) {
                        val motion = rowMotionFor(item.id)
                        GroupSortRow(
                            item = item,
                            motion = motion,
                            isDragging = draggingId == item.id,
                            dragOffsetState = dragOffsetState,
                            canMoveUp = currentIndex > 0,
                            canMoveDown = currentIndex < ordered.lastIndex,
                            onMoveUp = {
                                val from = ordered.indexOfFirst { it.id == item.id }
                                if (from > 0) {
                                    applyOrderWithFlip(moveItemInList(ordered, from, from - 1), null)
                                    haptics.tick()
                                }
                            },
                            onMoveDown = {
                                val from = ordered.indexOfFirst { it.id == item.id }
                                if (from in 0 until ordered.lastIndex) {
                                    applyOrderWithFlip(moveItemInList(ordered, from, from + 1), null)
                                    haptics.tick()
                                }
                            },
                            onDragStart = {
                                val index = ordered.indexOfFirst { it.id == item.id }
                                if (index >= 0) {
                                    val resumeOffset = clampDragOffset(
                                        offsetPx = motion.currentOffsetPx(),
                                        index = index,
                                        itemCount = ordered.size,
                                        rowPitchPx = rowPitchPx
                                    )
                                    motion.cancelForDrag()
                                    dragOffsetState.floatValue = resumeOffset
                                    draggingId = item.id
                                    activeSlotIndex = index
                                    haptics.tick()
                                }
                            },
                            onDrag = { delta ->
                                applyDragDelta(item.id, delta)
                            },
                            onDragEnd = {
                                if (draggingId == item.id) {
                                    val releaseOffset = dragOffsetState.floatValue
                                    draggingId = null
                                    dragOffsetState.floatValue = 0f
                                    if (abs(releaseOffset) > GROUP_SORT_SETTLE_EPSILON_PX) {
                                        motion.scheduleOffsetAnimation(
                                            startPx = releaseOffset,
                                            spec = Motion.SettleSpring,
                                            markSettling = true
                                        )
                                    } else {
                                        motion.cancelForDrag()
                                    }
                                }
                            }
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = saveAndDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(doneText)
            }
        }
    }
}

/** 单行：把手独占拖拽手势，整行保留点击/无障碍自定义动作 */
@Composable
private fun GroupSortRow(
    item: GroupSortItem,
    motion: GroupSortRowMotion,
    isDragging: Boolean,
    dragOffsetState: FloatState,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    // 行容器半透明底色 + 细边：透出面板玻璃模糊层，避免深色下接近纯黑块
    val rowContainer = scheme.surfaceContainerHigh.copy(alpha = if (isDark) 0.55f else 0.78f)
    val liftProgress = animateFloatAsState(
        targetValue = if (isDragging) 1f else 0f,
        animationSpec = if (isDragging) Motion.LayoutSpring else Motion.SettleSpring,
        label = "groupSortRowLift"
    )
    val token = motion.settleTrigger
    LaunchedEffect(token, isDragging) {
        if (isDragging) {
            motion.pendingSnapPx = null
            motion.useSyncOffset = false
            motion.isSettling = false
            motion.offsetAnim.stop()
            return@LaunchedEffect
        }
        val startPx = motion.pendingSnapPx ?: return@LaunchedEffect
        val spec = motion.pendingSnapSpec
        motion.pendingSnapPx = null
        try {
            motion.offsetAnim.snapTo(startPx)
            if (motion.settleTrigger == token) {
                motion.useSyncOffset = false
            }
            motion.offsetAnim.animateTo(0f, spec)
        } finally {
            if (motion.settleTrigger == token) {
                motion.useSyncOffset = false
                motion.isSettling = false
            }
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(GROUP_SORT_ROW_HEIGHT)
            .zIndex(
                when {
                    isDragging -> 2f
                    motion.isSettling -> 1f
                    else -> 0f
                }
            )
            .graphicsLayer {
                val lift = liftProgress.value
                val clampedLift = lift.coerceIn(0f, 1f)
                translationY = if (isDragging) {
                    dragOffsetState.floatValue
                } else {
                    motion.currentOffsetPx()
                }
                val scale = 1f + GROUP_SORT_DRAG_SCALE_DELTA * lift
                scaleX = scale
                scaleY = scale
                shadowElevation = GROUP_SORT_DRAG_ELEVATION.toPx() * clampedLift
                shape = AppShapes.Medium
                clip = true
                ambientShadowColor = Color.Black.copy(alpha = 0.25f * clampedLift)
                spotShadowColor = Color.Black.copy(alpha = 0.35f * clampedLift)
            }
            .background(rowContainer)
            .border(
                width = 0.5.dp,
                color = scheme.outlineVariant.copy(alpha = 0.18f),
                shape = AppShapes.Medium
            )
            .semantics {
                // 拖拽之外必须留一条无障碍可达的排序路径（TalkBack 无法执行拖动手势）
                customActions = listOfNotNull(
                    if (canMoveUp) CustomAccessibilityAction("上移") { onMoveUp(); true } else null,
                    if (canMoveDown) CustomAccessibilityAction("下移") { onMoveDown(); true } else null
                )
            }
            .padding(horizontal = 14.dp)
    ) {
        Text(
            text = item.name,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(width = 48.dp, height = GROUP_SORT_ROW_HEIGHT)
                .pointerInput(item.id) {
                    detectVerticalDragGestures(
                        onDragStart = { onDragStart() },
                        onVerticalDrag = { change, delta ->
                            change.consume()
                            onDrag(delta)
                        },
                        onDragEnd = onDragEnd,
                        onDragCancel = onDragEnd
                    )
                }
        ) {
            SortHandle(tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Spacer(Modifier.height(GROUP_SORT_ROW_GAP))
}

/** 六点拖拽把手，用绘制代替额外图标资源 */
@Composable
private fun SortHandle(tint: Color) {
    Canvas(
        modifier = Modifier.size(width = 14.dp, height = 22.dp)
    ) {
        val radius = 1.6.dp.toPx()
        val halfGapX = 3.5.dp.toPx()
        val gapY = 7.dp.toPx()
        listOf(center.x - halfGapX, center.x + halfGapX).forEach { x ->
            listOf(center.y - gapY, center.y, center.y + gapY).forEach { y ->
                drawCircle(color = tint, radius = radius, center = Offset(x, y))
            }
        }
    }
}
