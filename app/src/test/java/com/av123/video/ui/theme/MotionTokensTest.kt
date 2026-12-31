package com.av123.video.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionTokensTest {

    @Test
    fun `all named cubic bezier easings sample cleanly across unit interval`() {
        val easings = listOf(
            "DecelerateEasing" to Motion.DecelerateEasing,
            "EmphasizedDecelerateEasing" to Motion.EmphasizedDecelerateEasing,
            "EmphasizedAccelerateEasing" to Motion.EmphasizedAccelerateEasing,
            "StandardEasing" to Motion.StandardEasing,
            "OvershootEasing" to Motion.OvershootEasing
        )

        for ((name, easing) in easings) {
            val start = easing.transform(0f)
            val end = easing.transform(1f)
            assertEquals("$name start should be 0", 0f, start, 0.001f)
            assertEquals("$name end should be 1", 1f, end, 0.001f)

            for (i in 0..20) {
                val fraction = i / 20f
                val value = easing.transform(fraction)
                assertTrue("$name sample at $fraction should be finite: $value", value.isFinite())
            }
        }
    }

    @Test
    fun `non-overshoot easings remain monotonic across unit interval`() {
        val monotonicEasings = listOf(
            "DecelerateEasing" to Motion.DecelerateEasing,
            "EmphasizedDecelerateEasing" to Motion.EmphasizedDecelerateEasing,
            "EmphasizedAccelerateEasing" to Motion.EmphasizedAccelerateEasing,
            "StandardEasing" to Motion.StandardEasing
        )

        for ((name, easing) in monotonicEasings) {
            var prev = easing.transform(0f)
            for (i in 1..40) {
                val fraction = i / 40f
                val current = easing.transform(fraction)
                assertTrue(
                    "$name should be non-decreasing at $fraction: $prev -> $current",
                    current >= prev - 0.0001f
                )
                prev = current
            }
        }
    }

    @Test
    fun `overshoot easing exceeds 1 before settling at 1`() {
        val peak = (0..40).maxOf { Motion.OvershootEasing.transform(it / 40f) }
        assertTrue("OvershootEasing peak should exceed 1f: $peak", peak > 1.0f)
    }

    @Test
    fun `spring presets match configured damping and stiffness`() {
        assertEquals(0.85f, Motion.LayoutSpring.dampingRatio, 0.0001f)
        assertEquals(500f, Motion.LayoutSpring.stiffness, 0.0001f)
        assertEquals(0.7f, Motion.SettleSpring.dampingRatio, 0.0001f)
        assertEquals(420f, Motion.SettleSpring.stiffness, 0.0001f)
        assertEquals(0.88f, Motion.NumberSpring.dampingRatio, 0.0001f)
        assertEquals(420f, Motion.NumberSpring.stiffness, 0.0001f)
        assertEquals(Motion.LayoutSpring.dampingRatio, Motion.layoutSpring<Float>().dampingRatio, 0.0001f)
        assertEquals(Motion.LayoutSpring.stiffness, Motion.layoutSpring<Float>().stiffness, 0.0001f)
        assertEquals(Motion.SettleSpring.dampingRatio, Motion.settleSpring<Float>().dampingRatio, 0.0001f)
        assertEquals(Motion.SettleSpring.stiffness, Motion.settleSpring<Float>().stiffness, 0.0001f)
        assertEquals(Motion.NumberSpring.dampingRatio, Motion.numberSpring<Float>().dampingRatio, 0.0001f)
        assertEquals(Motion.NumberSpring.stiffness, Motion.numberSpring<Float>().stiffness, 0.0001f)
    }

    @Test
    fun `stagger constants keep total stagger delay within 240ms`() {
        assertTrue(Motion.STAGGER_STEP_MS in 24..32)
        assertTrue(Motion.STAGGER_MAX_ITEMS in 1..6)
        assertTrue(Motion.STAGGER_STEP_MS * Motion.STAGGER_MAX_ITEMS <= 240)
    }

    @Test
    fun `bounceToDampingRatio handles normal and boundary values safely`() {
        assertEquals(1f, Motion.bounceToDampingRatio(0f), 0.0001f)
        assertEquals(0.85f, Motion.bounceToDampingRatio(0.15f), 0.0001f)
        assertEquals(0.7f, Motion.bounceToDampingRatio(0.3f), 0.0001f)
        assertEquals(0.05f, Motion.bounceToDampingRatio(0.95f), 0.0001f)
        assertEquals(0.05f, Motion.bounceToDampingRatio(1f), 0.0001f)
        assertEquals(0.05f, Motion.bounceToDampingRatio(2.5f), 0.0001f)
        assertEquals(2f, Motion.bounceToDampingRatio(-0.5f), 0.0001f)
        assertEquals(20f, Motion.bounceToDampingRatio(-1f), 0.0001f)
        assertEquals(20f, Motion.bounceToDampingRatio(-2.5f), 0.0001f)
        assertEquals(1f, Motion.bounceToDampingRatio(Float.NaN), 0.0001f)
        assertEquals(0.05f, Motion.bounceToDampingRatio(Float.POSITIVE_INFINITY), 0.0001f)
        assertEquals(20f, Motion.bounceToDampingRatio(Float.NEGATIVE_INFINITY), 0.0001f)

        val samples = listOf(-1f, -0.5f, -0.2f, 0f, 0.2f, 0.5f, 0.8f, 1f)
        var prev = Motion.bounceToDampingRatio(samples.first())
        for (bounce in samples.drop(1)) {
            val current = Motion.bounceToDampingRatio(bounce)
            assertTrue("bounceToDampingRatio must be positive & finite at $bounce: $current", current > 0f && current.isFinite())
            assertTrue("bounceToDampingRatio should decrease as bounce increases: $prev -> $current", current <= prev)
            prev = current
        }
    }
}
