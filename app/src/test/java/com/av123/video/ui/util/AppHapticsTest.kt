package com.av123.video.ui.util

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 触感开关语义：关闭态下业务震动全部静默，但设置页开关自身的「操作确认」仍要给出一次反馈。
 */
class AppHapticsTest {

    private class RecordingHapticFeedback : HapticFeedback {
        val calls = mutableListOf<HapticFeedbackType>()

        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            calls += hapticFeedbackType
        }
    }

    @Test
    fun `disabled haptics makes tick and confirm no-ops`() {
        val feedback = RecordingHapticFeedback()
        val haptics = AppHaptics(feedback) { false }

        haptics.tick()
        haptics.confirm()

        assertEquals(0, feedback.calls.size)
    }

    @Test
    fun `disabled haptics still allows tickForced for the settings switch itself`() {
        val feedback = RecordingHapticFeedback()
        val haptics = AppHaptics(feedback) { false }

        haptics.tickForced()

        assertEquals(1, feedback.calls.size)
        assertEquals(HapticFeedbackType.TextHandleMove, feedback.calls.single())
    }

    @Test
    fun `enabled haptics performs one text handle move tick`() {
        val feedback = RecordingHapticFeedback()
        val haptics = AppHaptics(feedback) { true }

        haptics.tick()

        assertEquals(1, feedback.calls.size)
        assertEquals(HapticFeedbackType.TextHandleMove, feedback.calls.single())
    }

    @Test
    fun `enabled haptics performs one long press confirm`() {
        val feedback = RecordingHapticFeedback()
        val haptics = AppHaptics(feedback) { true }

        haptics.confirm()

        assertEquals(1, feedback.calls.size)
        assertEquals(HapticFeedbackType.LongPress, feedback.calls.single())
    }

    @Test
    fun `enabled is read on every call so a cached instance follows the switch`() {
        val feedback = RecordingHapticFeedback()
        var enabled = true
        val haptics = AppHaptics(feedback) { enabled }

        haptics.tick()
        enabled = false
        haptics.tick()

        assertEquals(1, feedback.calls.size)
    }
}
