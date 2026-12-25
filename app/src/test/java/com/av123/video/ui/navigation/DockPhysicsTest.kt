package com.av123.video.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DockPhysicsTest {

    @Test
    fun `DockLayout handles 3 and 4 slot centers and hit testing`() {
        val threeSlot = DockLayout(slotCount = 3, widthPx = 300f, heightPx = 64f)
        assertEquals(100f, threeSlot.slotWidthPx, 0.001f)
        assertEquals(50f, threeSlot.slotCenterX(0), 0.001f)
        assertEquals(150f, threeSlot.slotCenterX(1), 0.001f)
        assertEquals(250f, threeSlot.slotCenterX(2), 0.001f)
        assertEquals(0, threeSlot.indexAtX(-20f))
        assertEquals(0, threeSlot.indexAtX(99.9f))
        assertEquals(1, threeSlot.indexAtX(100f))
        assertEquals(2, threeSlot.indexAtX(299f))
        assertEquals(2, threeSlot.indexAtX(420f))

        val fourSlot = DockLayout(slotCount = 4, widthPx = 360f, heightPx = 64f)
        assertEquals(90f, fourSlot.slotWidthPx, 0.001f)
        assertEquals(45f, fourSlot.slotCenterX(0), 0.001f)
        assertEquals(315f, fourSlot.slotCenterX(3), 0.001f)
        assertEquals(1, fourSlot.indexAtX(120f))
        assertEquals(2, fourSlot.indexAtX(200f))
        assertEquals(3, fourSlot.indexAtX(310f))
    }

    @Test
    fun `lensBounds expands equally on all four sides with lift`() {
        val layout = DockLayout(slotCount = 4, widthPx = 360f, heightPx = 64f)
        val rest = layout.lensBounds(
            centerX = 135f,
            baseWidthPx = 70f,
            baseVerticalPadPx = 6f,
            lift = 0f,
            maxOutsetPx = 8f
        )
        val lifted = layout.lensBounds(
            centerX = 135f,
            baseWidthPx = 70f,
            baseVerticalPadPx = 6f,
            lift = 1f,
            maxOutsetPx = 8f
        )
        assertEquals(70f, rest.width, 0.001f)
        assertEquals(52f, rest.height, 0.001f)
        assertEquals(86f, lifted.width, 0.001f)
        assertEquals(68f, lifted.height, 0.001f)
        assertEquals(-2f, lifted.top, 0.001f)
        assertEquals(66f, lifted.bottom, 0.001f)
        assertEquals(rest.centerX, lifted.centerX, 0.001f)
        assertEquals(rest.centerY, lifted.centerY, 0.001f)
    }

    @Test
    fun `rubberBand is odd, monotonic, and bounded by limit`() {
        assertEquals(0f, rubberBand(0f, 28f), 0.0001f)
        assertEquals(0f, rubberBand(50f, 0f), 0.0001f)

        val smallPos = rubberBand(10f, 28f)
        val largePos = rubberBand(200f, 28f)
        val smallNeg = rubberBand(-10f, 28f)

        assertTrue(smallPos > 0f && smallPos < largePos)
        assertTrue(largePos < 28f)
        assertEquals(-smallPos, smallNeg, 0.0001f)
    }

    @Test
    fun `projectFlingIndex uses 100ms velocity prediction and clamps bounds`() {
        val layout = DockLayout(slotCount = 4, widthPx = 400f, heightPx = 64f)
        // Starting in slot 0 (x=60), moving right at 1000 px/s -> 60 + 100 = 160 -> slot 1
        assertEquals(1, projectFlingIndex(currentX = 60f, velocityX = 1000f, layout = layout))
        // Fast right fling clamps at last slot
        assertEquals(3, projectFlingIndex(currentX = 150f, velocityX = 5000f, layout = layout))
        // Fast left fling clamps at first slot
        assertEquals(0, projectFlingIndex(currentX = 250f, velocityX = -5000f, layout = layout))
        // Stationary stays on current slot
        assertEquals(2, projectFlingIndex(currentX = 250f, velocityX = 0f, layout = layout))
    }

    @Test
    fun `computeJellyScale stretches horizontally up to 20 percent and squashes vertically`() {
        val idle = computeJellyScale(velocityX = 0f, accelerationX = 0f)
        assertEquals(1f, idle.scaleX, 0.0001f)
        assertEquals(1f, idle.scaleY, 0.0001f)

        val fast = computeJellyScale(velocityX = 4000f, accelerationX = -10000f)
        assertEquals(1.20f, fast.scaleX, 0.001f)
        assertEquals(1f / 1.20f, fast.scaleY, 0.001f)

        val mid = computeJellyScale(velocityX = 900f)
        assertTrue(mid.scaleX > 1f && mid.scaleX < 1.20f)
        assertTrue(mid.scaleY < 1f)
    }

    @Test
    fun `computePillStretch handles zero and extreme overshoot smoothly`() {
        val none = computePillStretch(0f, pillWidthPx = 300f, maxOvershootPx = 28f)
        assertEquals(0f, none.translationX, 0.0001f)
        assertEquals(1f, none.scaleX, 0.0001f)

        val left = computePillStretch(-120f, pillWidthPx = 300f, maxOvershootPx = 28f)
        val right = computePillStretch(120f, pillWidthPx = 300f, maxOvershootPx = 28f)
        assertTrue(left.translationX < 0f)
        assertTrue(right.translationX > 0f)
        assertEquals(left.scaleX, right.scaleX, 0.0001f)
        assertTrue(right.scaleX in 1.0f..1.06f)
        assertTrue(right.scaleY <= 1f)
    }
}
