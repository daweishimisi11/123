package com.av123.video.ui.components

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ElasticPressLogicTest {

    @Test
    fun zeroOrInvalidOffsetReturnsIdentity() {
        assertEquals(DirectionalStretch(1f, 1f), computeDirectionalStretch(Offset.Zero, maxOffsetPx = 12f))
        assertEquals(DirectionalStretch(1f, 1f), computeDirectionalStretch(Offset(5f, 0f), maxOffsetPx = 0f))
        assertEquals(DirectionalStretch(1f, 1f), computeDirectionalStretch(Offset(5f, 0f), maxOffsetPx = -4f))
        assertEquals(DirectionalStretch(1f, 1f), computeDirectionalStretch(Offset(Float.NaN, 2f), maxOffsetPx = 12f))
        assertEquals(
            DirectionalStretch(1f, 1f),
            computeDirectionalStretch(Offset(0f, Float.POSITIVE_INFINITY), maxOffsetPx = 12f)
        )
        assertEquals(
            DirectionalStretch(1f, 1f),
            computeDirectionalStretch(Offset(10f, 0f), maxOffsetPx = 12f, maxStretch = 0f)
        )
    }

    @Test
    fun horizontalDragStretchesXAndCompressesY() {
        val result = computeDirectionalStretch(Offset(12f, 0f), maxOffsetPx = 12f, maxStretch = 0.035f)
        assertEquals(1.035f, result.scaleX, 1e-4f)
        assertEquals(0.965f, result.scaleY, 1e-4f)

        val left = computeDirectionalStretch(Offset(-12f, 0f), maxOffsetPx = 12f, maxStretch = 0.035f)
        assertEquals(result, left)
    }

    @Test
    fun verticalDragStretchesYAndCompressesX() {
        val result = computeDirectionalStretch(Offset(0f, 12f), maxOffsetPx = 12f, maxStretch = 0.035f)
        assertEquals(0.965f, result.scaleX, 1e-4f)
        assertEquals(1.035f, result.scaleY, 1e-4f)
    }

    @Test
    fun diagonalDragStaysUniform() {
        val result = computeDirectionalStretch(Offset(8f, 8f), maxOffsetPx = 12f, maxStretch = 0.035f)
        assertEquals(1f, result.scaleX, 1e-4f)
        assertEquals(1f, result.scaleY, 1e-4f)
    }

    @Test
    fun extremeOffsetIsClampedWithinMaxStretch() {
        val result = computeDirectionalStretch(Offset(1000f, 0f), maxOffsetPx = 12f, maxStretch = 0.035f)
        assertEquals(1.035f, result.scaleX, 1e-4f)
        assertEquals(0.965f, result.scaleY, 1e-4f)
        assertTrue(result.scaleX * result.scaleY > 0.99f)
    }

    @Test
    fun highlightMaxAlphaResolvesThemeDefaultsAndClamps() {
        assertEquals(
            ElasticPressDefaults.DARK_HIGHLIGHT_MAX_ALPHA,
            resolveElasticHighlightMaxAlpha(Float.NaN, isDark = true),
            1e-5f
        )
        assertEquals(
            ElasticPressDefaults.LIGHT_HIGHLIGHT_MAX_ALPHA,
            resolveElasticHighlightMaxAlpha(Float.NaN, isDark = false),
            1e-5f
        )
        assertEquals(0f, resolveElasticHighlightMaxAlpha(-0.2f, isDark = true), 1e-5f)
        assertEquals(1f, resolveElasticHighlightMaxAlpha(1.5f, isDark = false), 1e-5f)
        assertEquals(0.12f, resolveElasticHighlightMaxAlpha(0.12f, isDark = true), 1e-5f)
    }
}
