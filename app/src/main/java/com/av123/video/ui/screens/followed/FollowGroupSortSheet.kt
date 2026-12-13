package com.av123.video.ui.screens.followed

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.av123.video.R
import com.av123.video.data.repository.FollowedActressGroup
import com.av123.video.ui.components.AppModalBottomSheet
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.rememberAppHaptics
import kotlin.math.roundToInt

/** 拖拽排序列表的单行高度，同时作为「跨过一行即换位」的判定步长 */
private val GROUP_SORT_ROW_HEIGHT = 58.dp

/** 把条目从 [from] 移到 [to]，越界或无变化时原样返回，便于独立验证换位逻辑 */
internal fun <T> moveItemInList(list: List<T>, from: Int, to: Int): List<T> {
    if (from == to || from !in list.indices || to !in list.indices) return list
    return list.toMutableList().apply { add(to, removeAt(from)) }
}

/**
 * 分组顺序编辑面板：按住条目上下拖动换位，完成后一次性写回完整顺序。
 * 拖动的条目浮起并跟随手指，其余条目按交换后的顺序即时让位。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FollowGroupSortSheet(
    groups: List<FollowedActressGroup>,
    onConfirm: (List<Long>) -> Unit,
    onDismiss: () -> Unit
) {
    var ordered by remember(groups) { mutableStateOf(groups) }
    var draggingId by remember { mutableStateOf<Long?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val haptics = rememberAppHaptics()
    val rowHeightPx = with(LocalDensity.current) { GROUP_SORT_ROW_HEIGHT.toPx() }

    AppModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(bottom = 16.dp)
        ) {
            Text(
                text = stringResource(R.string.followed_group_sort_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 16.dp, top = 4.dp)
            )
            Text(
                text = stringResource(R.string.followed_group_sort_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, top = 2.dp, bottom = 10.dp)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState(), enabled = draggingId == null)
            ) {
                ordered.forEach { group ->
                    val isDragging = draggingId == group.id
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(GROUP_SORT_ROW_HEIGHT)
                            .zIndex(if (isDragging) 1f else 0f)
                            .offset { IntOffset(0, if (isDragging) dragOffset.roundToInt() else 0) }
                            .then(if (isDragging) Modifier.shadow(8.dp) else Modifier)
                            .clip(AppShapes.Medium)
                            .background(appCardContainerColor())
                            .pointerInput(group.id) {
                                detectVerticalDragGestures(
                                    onDragStart = {
                                        draggingId = group.id
                                        dragOffset = 0f
                                        haptics.tick()
                                    },
                                    onVerticalDrag = { _, delta ->
                                        if (draggingId != group.id) return@detectVerticalDragGestures
                                        dragOffset += delta
                                        var currentIndex = ordered.indexOfFirst { it.id == group.id }
                                        while (dragOffset >= rowHeightPx && currentIndex < ordered.lastIndex) {
                                            ordered = moveItemInList(ordered, currentIndex, currentIndex + 1)
                                            dragOffset -= rowHeightPx
                                            currentIndex++
                                            haptics.tick()
                                        }
                                        while (dragOffset <= -rowHeightPx && currentIndex > 0) {
                                            ordered = moveItemInList(ordered, currentIndex, currentIndex - 1)
                                            dragOffset += rowHeightPx
                                            currentIndex--
                                            haptics.tick()
                                        }
                                    },
                                    onDragEnd = {
                                        if (draggingId == group.id) {
                                            draggingId = null
                                            dragOffset = 0f
                                        }
                                    },
                                    onDragCancel = {
                                        if (draggingId == group.id) {
                                            draggingId = null
                                            dragOffset = 0f
                                        }
                                    }
                                )
                            }
                            .padding(horizontal = 14.dp)
                    ) {
                        SortHandle(tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(14.dp))
                        Text(
                            text = group.name,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    onConfirm(ordered.map { it.id })
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.followed_group_sort_done))
            }
        }
    }
}

/** 六点拖拽把手，用绘制代替额外图标资源 */
@Composable
private fun SortHandle(tint: Color) {
    androidx.compose.foundation.Canvas(
        modifier = Modifier.size(width = 14.dp, height = 22.dp)
    ) {
        val radius = 1.6.dp.toPx()
        val halfGapX = 3.5.dp.toPx()
        val gapY = 7.dp.toPx()
        listOf(center.x - halfGapX, center.x + halfGapX).forEach { x ->
            listOf(center.y - gapY, center.y, center.y + gapY).forEach { y ->
                drawCircle(color = tint, radius = radius, center = androidx.compose.ui.geometry.Offset(x, y))
            }
        }
    }
}
