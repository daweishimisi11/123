package com.av123.video.ui.screens.followed

import com.av123.video.ui.components.advanceDragReorder
import com.av123.video.ui.components.clampDragOffset
import com.av123.video.ui.components.computeEdgeAutoScrollVelocityPxPerSec
import com.av123.video.ui.components.computeReorderFlipOffsets
import com.av123.video.ui.components.moveItemInList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowGroupSortSheetTest {

    @Test
    fun `moveItemInList swaps positions and ignores invalid moves`() {
        val original = listOf("A", "B", "C", "D")

        assertEquals(listOf("B", "A", "C", "D"), moveItemInList(original, 0, 1))
        assertEquals(listOf("A", "D", "B", "C"), moveItemInList(original, 3, 1))
        assertEquals(listOf("A", "C", "D", "B"), moveItemInList(original, 1, 3))

        assertSame(original, moveItemInList(original, 1, 1))
        assertSame(original, moveItemInList(original, -1, 1))
        assertSame(original, moveItemInList(original, 0, 4))
        assertEquals(listOf("A", "B", "C", "D"), original)
    }

    @Test
    fun `computeReorderFlipOffsets maps moved items to previous slot deltas`() {
        val previous = listOf(1L, 2L, 3L, 4L)
        val current = listOf(2L, 3L, 1L, 4L)

        // 拖拽 1L 从 0 -> 2：邻居 2L(1->0) 与 3L(2->1) 各需 +64px 补偿，4L 未动
        val dragOffsets = computeReorderFlipOffsets(
            previousOrderIds = previous,
            currentOrderIds = current,
            rowPitchPx = 64f,
            excludedId = 1L
        )
        assertEquals(mapOf(2L to 64f, 3L to 64f), dragOffsets)

        // 无障碍上移/下移：不排除任何条目，双方都应获得反向位移补偿
        val a11yOffsets = computeReorderFlipOffsets(
            previousOrderIds = listOf(10L, 20L, 30L),
            currentOrderIds = listOf(20L, 10L, 30L),
            rowPitchPx = 64f,
            excludedId = null
        )
        assertEquals(mapOf(20L to 64f, 10L to -64f), a11yOffsets)

        assertTrue(computeReorderFlipOffsets(previous, previous, 64f).isEmpty())
        assertTrue(computeReorderFlipOffsets(previous, current, 0f).isEmpty())
    }

    @Test
    fun `clampDragOffset keeps offset strictly within first and last slot bounds`() {
        assertEquals(0f, clampDragOffset(-120f, index = 0, itemCount = 4, rowPitchPx = 64f), 0.001f)
        assertEquals(192f, clampDragOffset(400f, index = 0, itemCount = 4, rowPitchPx = 64f), 0.001f)
        assertEquals(-192f, clampDragOffset(-400f, index = 3, itemCount = 4, rowPitchPx = 64f), 0.001f)
        assertEquals(0f, clampDragOffset(80f, index = 3, itemCount = 4, rowPitchPx = 64f), 0.001f)
        assertEquals(-64f, clampDragOffset(-120f, index = 1, itemCount = 4, rowPitchPx = 64f), 0.001f)
        assertEquals(0f, clampDragOffset(50f, index = 0, itemCount = 1, rowPitchPx = 64f), 0.001f)
        assertEquals(0f, clampDragOffset(50f, index = -1, itemCount = 4, rowPitchPx = 64f), 0.001f)
        assertEquals(0f, clampDragOffset(50f, index = 0, itemCount = 4, rowPitchPx = 0f), 0.001f)
    }

    @Test
    fun `advanceDragReorder clamps repeated out of bounds drags without accumulating debt`() {
        val start = listOf("A", "B", "C")
        val pitch = 64f

        // 连续向下越界猛拖：最终停在末尾且剩余偏移为 0，不累积“欠债”
        val down1 = advanceDragReorder(start, currentIndex = 0, currentOffsetPx = 0f, deltaPx = 200f, rowPitchPx = pitch)
        assertEquals(listOf("B", "C", "A"), down1.items)
        assertEquals(2, down1.index)
        assertEquals(0f, down1.dragOffsetPx, 0.001f)
        assertEquals(2, down1.swapCount)

        val down2 = advanceDragReorder(down1.items, down1.index, down1.dragOffsetPx, deltaPx = 150f, rowPitchPx = pitch)
        assertEquals(listOf("B", "C", "A"), down2.items)
        assertEquals(2, down2.index)
        assertEquals(0f, down2.dragOffsetPx, 0.001f)
        assertEquals(0, down2.swapCount)

        // 立刻反向拖一个步长应马上换回上一格
        val reverse = advanceDragReorder(down2.items, down2.index, down2.dragOffsetPx, deltaPx = -64f, rowPitchPx = pitch)
        assertEquals(listOf("B", "A", "C"), reverse.items)
        assertEquals(1, reverse.index)
        assertEquals(0f, reverse.dragOffsetPx, 0.001f)
        assertEquals(1, reverse.swapCount)

        // 再向上越界拖到顶后同样不累积偏移
        val topOut = advanceDragReorder(reverse.items, reverse.index, reverse.dragOffsetPx, deltaPx = -300f, rowPitchPx = pitch)
        assertEquals(listOf("A", "B", "C"), topOut.items)
        assertEquals(0, topOut.index)
        assertEquals(0f, topOut.dragOffsetPx, 0.001f)
        assertEquals(1, topOut.swapCount)
    }

    @Test
    fun `computeEdgeAutoScrollVelocityPxPerSec scrolls continuously in edge zones and stops at bounds`() {
        val viewport = 400f
        val rowHeight = 60f
        val edgeZone = 50f
        val maxSpeed = 480f

        // 位于可视区中间：不滚动
        assertEquals(
            0f,
            computeEdgeAutoScrollVelocityPxPerSec(
                rowTopInViewportPx = 150f,
                rowHeightPx = rowHeight,
                viewportHeightPx = viewport,
                edgeZonePx = edgeZone,
                maxSpeedPxPerSec = maxSpeed,
                canScrollUp = true,
                canScrollDown = true
            ),
            0.001f
        )

        // 贴近顶部边缘且可上滚：返回负速度，越靠上越快
        val mildUp = computeEdgeAutoScrollVelocityPxPerSec(
            rowTopInViewportPx = 25f,
            rowHeightPx = rowHeight,
            viewportHeightPx = viewport,
            edgeZonePx = edgeZone,
            maxSpeedPxPerSec = maxSpeed,
            canScrollUp = true,
            canScrollDown = true
        )
        val fastUp = computeEdgeAutoScrollVelocityPxPerSec(
            rowTopInViewportPx = -10f,
            rowHeightPx = rowHeight,
            viewportHeightPx = viewport,
            edgeZonePx = edgeZone,
            maxSpeedPxPerSec = maxSpeed,
            canScrollUp = true,
            canScrollDown = true
        )
        assertTrue(mildUp < 0f)
        assertTrue(fastUp < mildUp)
        assertEquals(-maxSpeed, fastUp, 0.001f)

        // 已到顶：停止上滚
        assertEquals(
            0f,
            computeEdgeAutoScrollVelocityPxPerSec(
                rowTopInViewportPx = -10f,
                rowHeightPx = rowHeight,
                viewportHeightPx = viewport,
                edgeZonePx = edgeZone,
                maxSpeedPxPerSec = maxSpeed,
                canScrollUp = false,
                canScrollDown = true
            ),
            0.001f
        )

        // 贴近底部边缘且可下滚：返回正速度，越靠下越快
        val mildDown = computeEdgeAutoScrollVelocityPxPerSec(
            rowTopInViewportPx = 315f,
            rowHeightPx = rowHeight,
            viewportHeightPx = viewport,
            edgeZonePx = edgeZone,
            maxSpeedPxPerSec = maxSpeed,
            canScrollUp = true,
            canScrollDown = true
        )
        val fastDown = computeEdgeAutoScrollVelocityPxPerSec(
            rowTopInViewportPx = 360f,
            rowHeightPx = rowHeight,
            viewportHeightPx = viewport,
            edgeZonePx = edgeZone,
            maxSpeedPxPerSec = maxSpeed,
            canScrollUp = true,
            canScrollDown = true
        )
        assertTrue(mildDown > 0f)
        assertTrue(fastDown > mildDown)
        assertEquals(maxSpeed, fastDown, 0.001f)

        // 已到底：停止下滚
        assertEquals(
            0f,
            computeEdgeAutoScrollVelocityPxPerSec(
                rowTopInViewportPx = 360f,
                rowHeightPx = rowHeight,
                viewportHeightPx = viewport,
                edgeZonePx = edgeZone,
                maxSpeedPxPerSec = maxSpeed,
                canScrollUp = true,
                canScrollDown = false
            ),
            0.001f
        )

        // 非法参数保护
        assertEquals(
            0f,
            computeEdgeAutoScrollVelocityPxPerSec(
                rowTopInViewportPx = Float.NaN,
                rowHeightPx = rowHeight,
                viewportHeightPx = viewport,
                edgeZonePx = edgeZone,
                maxSpeedPxPerSec = maxSpeed,
                canScrollUp = true,
                canScrollDown = true
            ),
            0.001f
        )
    }
}
