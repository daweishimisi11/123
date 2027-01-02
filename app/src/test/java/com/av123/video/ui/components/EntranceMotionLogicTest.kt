package com.av123.video.ui.components

import com.av123.video.ui.theme.Motion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EntranceMotionLogicTest {

    @Test
    fun `title entrance delay and duration never exceed 320ms`() {
        assertEquals(0, computeTitleEntranceDelayMs(-1))
        assertEquals(0, computeTitleEntranceDelayMs(0))
        val secondDelay = computeTitleEntranceDelayMs(1)
        val laterDelay = computeTitleEntranceDelayMs(5)
        assertTrue(secondDelay >= 0)
        assertEquals(secondDelay, laterDelay)
        assertTrue(Motion.TITLE_ENTRANCE_MS + secondDelay <= Motion.TITLE_ENTRANCE_MAX_TOTAL_MS)
        assertTrue(Motion.TITLE_ENTRANCE_MAX_TOTAL_MS <= 320)
    }

    @Test
    fun `title entrance alpha clamps finite values and falls back to visible for non-finite`() {
        assertEquals(0f, computeTitleEntranceAlpha(-0.5f), 0.0001f)
        assertEquals(0f, computeTitleEntranceAlpha(0f), 0.0001f)
        assertEquals(0.45f, computeTitleEntranceAlpha(0.45f), 0.0001f)
        assertEquals(1f, computeTitleEntranceAlpha(1.5f), 0.0001f)
        assertEquals(1f, computeTitleEntranceAlpha(Float.NaN), 0.0001f)
        assertEquals(1f, computeTitleEntranceAlpha(Float.POSITIVE_INFINITY), 0.0001f)
    }

    @Test
    fun `title entrance translation moves from distancePx down to zero`() {
        assertEquals(24f, computeTitleEntranceTranslationY(0f, 24f), 0.0001f)
        assertEquals(12f, computeTitleEntranceTranslationY(0.5f, 24f), 0.0001f)
        assertEquals(0f, computeTitleEntranceTranslationY(1f, 24f), 0.0001f)
        assertEquals(24f, computeTitleEntranceTranslationY(-1f, 24f), 0.0001f)
        assertEquals(0f, computeTitleEntranceTranslationY(2f, 24f), 0.0001f)
        assertEquals(0f, computeTitleEntranceTranslationY(Float.NaN, 24f), 0.0001f)
        assertEquals(0f, computeTitleEntranceTranslationY(0.5f, Float.POSITIVE_INFINITY), 0.0001f)
    }
}
