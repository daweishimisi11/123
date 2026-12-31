package com.av123.video.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CopyActionButtonLogicTest {

    @Test
    fun defaultResetDelayStaysWithinPlannedRange() {
        assertTrue(COPY_FEEDBACK_RESET_MS in 1_800L..2_000L)
    }

    @Test
    fun triggerAndMatchingTimeoutToggleCopiedState() {
        val controller = CopyFeedbackController()
        assertFalse(controller.copied)
        assertEquals(0, controller.generation)

        val gen = controller.trigger()
        assertTrue(controller.copied)
        assertEquals(1, gen)

        assertTrue(controller.resetIfCurrent(gen))
        assertFalse(controller.copied)
    }

    @Test
    fun rapidClicksResetTimerWithoutStaleResetFlicker() {
        val controller = CopyFeedbackController()

        val firstGen = controller.trigger()
        val secondGen = controller.trigger()

        assertTrue(secondGen > firstGen)
        assertTrue(controller.copied)
        // 旧定时回调不得把最新一次点击提前重置
        assertFalse(controller.resetIfCurrent(firstGen))
        assertTrue(controller.copied)
        // 仅最新定时回调生效
        assertTrue(controller.resetIfCurrent(secondGen))
        assertFalse(controller.copied)
    }

    @Test
    fun clearInvalidatesPendingTimeout() {
        val controller = CopyFeedbackController()

        val gen = controller.trigger()
        controller.clear()

        assertFalse(controller.copied)
        assertFalse(controller.resetIfCurrent(gen))
    }
}
