package com.av123.video.ui.components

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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.util.rememberAppHaptics
import kotlin.math.roundToInt

/** 拖拽排序列表的单行高度 */
private val GROUP_SORT_ROW_HEIGHT = 58.dp

/** 行间距：换位判定步长必须用「行高 + 间距」，否则每次换位视觉上会跳一截 */
private val GROUP_SORT_ROW_GAP = 6.dp

/** 排序面板条目：仅需稳定 id 与展示名称，供关注分组与视频收藏夹共用 */
@Immutable
internal data class GroupSortItem(
    val id: Long,
    val name: String
)

/** 把条目从 [from] 移到 [to]，越界或无变化时原样返回，便于独立验证换位逻辑 */
internal fun <T> moveItemInList(list: List<T>, from: Int, to: Int): List<T> {
    if (from == to || from !in list.indices || to !in list.indices) return list
    return list.toMutableList().apply { add(to, removeAt(from)) }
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
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val haptics = rememberAppHaptics()
    val density = LocalDensity.current
    val rowHeightPx = with(density) { GROUP_SORT_ROW_HEIGHT.toPx() }
    val rowPitchPx = with(density) { (GROUP_SORT_ROW_HEIGHT + GROUP_SORT_ROW_GAP).toPx() }
    val scrollState = rememberScrollState()
    var viewportHeightPx by remember { mutableFloatStateOf(0f) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val saveAndDismiss = {
        onConfirm(ordered.map { it.id })
        onDismiss()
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
            ) {
                ordered.forEach { item ->
                    key(item.id) {
                        GroupSortRow(
                            item = item,
                            isDragging = draggingId == item.id,
                            dragOffset = if (draggingId == item.id) dragOffset else 0f,
                            canMoveUp = ordered.indexOfFirst { it.id == item.id } > 0,
                            canMoveDown = ordered.indexOfFirst { it.id == item.id } < ordered.lastIndex,
                            onMoveUp = {
                                val from = ordered.indexOfFirst { it.id == item.id }
                                if (from > 0) {
                                    ordered = moveItemInList(ordered, from, from - 1)
                                    haptics.tick()
                                }
                            },
                            onMoveDown = {
                                val from = ordered.indexOfFirst { it.id == item.id }
                                if (from in 0 until ordered.lastIndex) {
                                    ordered = moveItemInList(ordered, from, from + 1)
                                    haptics.tick()
                                }
                            },
                            onDragStart = {
                                draggingId = item.id
                                dragOffset = 0f
                                haptics.tick()
                            },
                            onDrag = { delta ->
                                var index = ordered.indexOfFirst { it.id == item.id }
                                if (draggingId == item.id && index >= 0) {
                                    // 位次夹紧：拖到首尾后偏移不再累积，反向拖立即跟手
                                    val minOffset = -index * rowPitchPx
                                    val maxOffset = (ordered.lastIndex - index) * rowPitchPx
                                    dragOffset = (dragOffset + delta).coerceIn(minOffset, maxOffset)
                                    while (dragOffset >= rowPitchPx && index < ordered.lastIndex) {
                                        ordered = moveItemInList(ordered, index, index + 1)
                                        dragOffset -= rowPitchPx
                                        index++
                                        haptics.tick()
                                    }
                                    while (dragOffset <= -rowPitchPx && index > 0) {
                                        ordered = moveItemInList(ordered, index, index - 1)
                                        dragOffset += rowPitchPx
                                        index--
                                        haptics.tick()
                                    }
                                    // 边缘自动滚动：把拖出可视区的部分换成滚动量，每次最多四分之一行
                                    if (viewportHeightPx > 0f) {
                                        val topInViewport = index * rowPitchPx - scrollState.value + dragOffset
                                        val bottomInViewport = topInViewport + rowHeightPx
                                        val overflow = when {
                                            topInViewport < 0f -> topInViewport
                                            bottomInViewport > viewportHeightPx ->
                                                bottomInViewport - viewportHeightPx
                                            else -> 0f
                                        }
                                        if (overflow != 0f) {
                                            scrollState.dispatchRawDelta(
                                                overflow.coerceIn(-rowPitchPx / 4f, rowPitchPx / 4f)
                                            )
                                        }
                                    }
                                }
                            },
                            onDragEnd = {
                                if (draggingId == item.id) {
                                    draggingId = null
                                    dragOffset = 0f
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
    isDragging: Boolean,
    dragOffset: Float,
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
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(GROUP_SORT_ROW_HEIGHT)
            .zIndex(if (isDragging) 1f else 0f)
            .offset { IntOffset(0, if (isDragging) dragOffset.roundToInt() else 0) }
            .then(if (isDragging) Modifier.shadow(8.dp) else Modifier)
            .clip(AppShapes.Medium)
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
