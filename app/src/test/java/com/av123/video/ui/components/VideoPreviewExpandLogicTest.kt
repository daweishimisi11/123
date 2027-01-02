package com.av123.video.ui.components

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoPreviewExpandLogicTest {

    @Test
    fun `missing source bounds falls back to centered scale and fade`() {
        val start = computePreviewExpandTransform(sourceBounds = null, targetBounds = null, progress = 0f)
        assertEquals(0f, start.translationX, 0.0001f)
        assertEquals(0f, start.translationY, 0.0001f)
        assertEquals(0.86f, start.scaleX, 0.0001f)
        assertEquals(0.86f, start.scaleY, 0.0001f)
        assertEquals(0f, start.alpha, 0.0001f)

        val end = computePreviewExpandTransform(sourceBounds = null, targetBounds = null, progress = 1f)
        assertEquals(1f, end.scaleX, 0.0001f)
        assertEquals(1f, end.scaleY, 0.0001f)
        assertEquals(1f, end.alpha, 0.0001f)
    }

    @Test
    fun `valid anchor interpolates uniformly from source center to target center`() {
        val source = Rect(left = 100f, top = 200f, right = 500f, bottom = 450f) // width 400, center (300, 325)
        val target = Rect(left = 100f, top = 600f, right = 900f, bottom = 1100f) // width 800, center (500, 850)

        val start = computePreviewExpandTransform(source, target, progress = 0f)
        assertEquals(-200f, start.translationX, 0.0001f)
        assertEquals(-525f, start.translationY, 0.0001f)
        assertEquals(0.5f, start.scaleX, 0.0001f)
        assertEquals(0.5f, start.scaleY, 0.0001f)
        assertEquals(0f, start.alpha, 0.0001f)

        val mid = computePreviewExpandTransform(source, target, progress = 0.5f)
        assertEquals(-100f, mid.translationX, 0.0001f)
        assertEquals(-262.5f, mid.translationY, 0.0001f)
        assertEquals(0.75f, mid.scaleX, 0.0001f)
        assertEquals(0.75f, mid.scaleY, 0.0001f)
        assertEquals(1f, mid.alpha, 0.0001f)

        val early = computePreviewExpandTransform(source, target, progress = 0.11f)
        assertEquals(0.675f, early.alpha, 0.0001f)

        val end = computePreviewExpandTransform(source, target, progress = 1f)
        assertEquals(0f, end.translationX, 0.0001f)
        assertEquals(0f, end.translationY, 0.0001f)
        assertEquals(1f, end.scaleX, 0.0001f)
        assertEquals(1f, end.scaleY, 0.0001f)
        assertEquals(1f, end.alpha, 0.0001f)
    }

    @Test
    fun `spring overshoot applies subtly to scale and translation while clamping alpha`() {
        val source = Rect(left = 100f, top = 200f, right = 500f, bottom = 450f) // width 400, center (300, 325)
        val target = Rect(left = 100f, top = 600f, right = 900f, bottom = 1100f) // width 800, center (500, 850)

        val overshoot = computePreviewExpandTransform(source, target, progress = 1.04f)
        assertEquals(8f, overshoot.translationX, 0.0001f)
        assertEquals(21f, overshoot.translationY, 0.0001f)
        assertEquals(1.02f, overshoot.scaleX, 0.0001f)
        assertEquals(1.02f, overshoot.scaleY, 0.0001f)
        assertEquals(1f, overshoot.alpha, 0.0001f)

        val extreme = computePreviewExpandTransform(source, target, progress = 2f)
        assertEquals(30f, extreme.translationX, 0.0001f)
        assertEquals(1.075f, extreme.scaleX, 0.0001f)
        assertEquals(1f, extreme.alpha, 0.0001f)
    }

    @Test
    fun `anchor waiting for target placement stays invisible until target is ready`() {
        val source = Rect(left = 50f, top = 100f, right = 350f, bottom = 300f)
        val waiting = computePreviewExpandTransform(source, targetBounds = null, progress = 0f)
        assertEquals(0f, waiting.alpha, 0.0001f)

        val snapped = computePreviewExpandTransform(source, targetBounds = null, progress = 1f)
        assertEquals(1f, snapped.alpha, 0.0001f)
    }

    @Test
    fun `anchor scale is clamped and invalid rects are ignored`() {
        val tinySource = Rect(left = 0f, top = 0f, right = 10f, bottom = 10f)
        val largeTarget = Rect(left = 0f, top = 0f, right = 1000f, bottom = 600f)
        val clamped = computePreviewExpandTransform(tinySource, largeTarget, progress = 0f)
        assertEquals(0.22f, clamped.scaleX, 0.0001f)
        assertEquals(0.22f, clamped.scaleY, 0.0001f)

        val state = PreviewAnchorState()
        state.record(Rect(left = 0f, top = 0f, right = 0f, bottom = 100f))
        assertNull(state.boundsInRoot)

        val valid = Rect(left = 10f, top = 20f, right = 210f, bottom = 140f)
        assertTrue(valid.isValidForPreviewAnchor())
        assertFalse(Rect(left = Float.NaN, top = 0f, right = 10f, bottom = 10f).isValidForPreviewAnchor())
        state.record(valid)
        assertEquals(valid, state.boundsInRoot)
        state.clear()
        assertNull(state.boundsInRoot)
    }
}
