package com.av123.video.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeRevealLogicTest {

    private val revealPx = 240f
    private val threshold = 900f

    @Test
    fun `fast flick left from small offset opens reveal`() {
        assertTrue(
            resolveSwipeRevealTarget(
                offsetPx = -20f,
                revealPx = revealPx,
                velocityPxPerSec = -1500f,
                currentRevealed = false,
                flingVelocityThresholdPxPerSec = threshold
            )
        )
    }

    @Test
    fun `fast flick right from deep offset closes reveal`() {
        assertFalse(
            resolveSwipeRevealTarget(
                offsetPx = -220f,
                revealPx = revealPx,
                velocityPxPerSec = 1500f,
                currentRevealed = true,
                flingVelocityThresholdPxPerSec = threshold
            )
        )
    }

    @Test
    fun `slow drag below half stays closed`() {
        assertFalse(
            resolveSwipeRevealTarget(
                offsetPx = -100f,
                revealPx = revealPx,
                velocityPxPerSec = -200f,
                currentRevealed = false,
                flingVelocityThresholdPxPerSec = threshold
            )
        )
        assertFalse(
            resolveSwipeRevealTarget(
                offsetPx = -revealPx * 0.5f,
                revealPx = revealPx,
                velocityPxPerSec = 0f,
                currentRevealed = true,
                flingVelocityThresholdPxPerSec = threshold
            )
        )
    }

    @Test
    fun `slow drag past half opens reveal`() {
        assertTrue(
            resolveSwipeRevealTarget(
                offsetPx = -revealPx * 0.5f - 0.1f,
                revealPx = revealPx,
                velocityPxPerSec = 100f,
                currentRevealed = false,
                flingVelocityThresholdPxPerSec = threshold
            )
        )
    }

    @Test
    fun `zero or negative reveal width always returns false`() {
        assertFalse(
            resolveSwipeRevealTarget(
                offsetPx = -200f,
                revealPx = 0f,
                velocityPxPerSec = -2000f,
                currentRevealed = true,
                flingVelocityThresholdPxPerSec = threshold
            )
        )
        assertFalse(
            resolveSwipeRevealTarget(
                offsetPx = -200f,
                revealPx = -120f,
                velocityPxPerSec = -2000f,
                currentRevealed = true,
                flingVelocityThresholdPxPerSec = threshold
            )
        )
    }

    @Test
    fun `exact velocity threshold boundaries trigger fling`() {
        assertTrue(
            resolveSwipeRevealTarget(
                offsetPx = -10f,
                revealPx = revealPx,
                velocityPxPerSec = -threshold,
                currentRevealed = false,
                flingVelocityThresholdPxPerSec = threshold
            )
        )
        assertFalse(
            resolveSwipeRevealTarget(
                offsetPx = -230f,
                revealPx = revealPx,
                velocityPxPerSec = threshold,
                currentRevealed = true,
                flingVelocityThresholdPxPerSec = threshold
            )
        )
        // 刚刚低于阈值时回退到位置阈值
        assertFalse(
            resolveSwipeRevealTarget(
                offsetPx = -10f,
                revealPx = revealPx,
                velocityPxPerSec = -(threshold - 1f),
                currentRevealed = false,
                flingVelocityThresholdPxPerSec = threshold
            )
        )
        assertTrue(
            resolveSwipeRevealTarget(
                offsetPx = -230f,
                revealPx = revealPx,
                velocityPxPerSec = threshold - 1f,
                currentRevealed = true,
                flingVelocityThresholdPxPerSec = threshold
            )
        )
    }

    @Test
    fun `non-finite inputs and zero threshold fall back safely`() {
        assertFalse(
            resolveSwipeRevealTarget(
                offsetPx = -100f,
                revealPx = Float.NaN,
                velocityPxPerSec = -2000f,
                currentRevealed = true,
                flingVelocityThresholdPxPerSec = threshold
            )
        )
        assertFalse(
            resolveSwipeRevealTarget(
                offsetPx = -100f,
                revealPx = Float.POSITIVE_INFINITY,
                velocityPxPerSec = -2000f,
                currentRevealed = true,
                flingVelocityThresholdPxPerSec = threshold
            )
        )
        assertTrue(
            resolveSwipeRevealTarget(
                offsetPx = Float.NaN,
                revealPx = revealPx,
                velocityPxPerSec = Float.NaN,
                currentRevealed = true,
                flingVelocityThresholdPxPerSec = threshold
            )
        )
        assertFalse(
            resolveSwipeRevealTarget(
                offsetPx = -10f,
                revealPx = revealPx,
                velocityPxPerSec = 0f,
                currentRevealed = false,
                flingVelocityThresholdPxPerSec = 0f
            )
        )
        assertTrue(
            resolveSwipeRevealTarget(
                offsetPx = -180f,
                revealPx = revealPx,
                velocityPxPerSec = -5000f,
                currentRevealed = false,
                flingVelocityThresholdPxPerSec = 0f
            )
        )
    }
}
