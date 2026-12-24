package com.av123.video.ui.navigation

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BottomBarMetricsTest {

    @Test
    fun threeTabs_dockedAndFloating_indicatorStaysCompact() {
        val docked = computeBottomBarTabMetrics(containerWidth = 360.dp, tabCount = 3, morph = 0f)
        assertEquals(120f, docked.itemWidth.value, 0.001f)
        assertEquals(68f, docked.indicatorWidth.value, 0.001f)
        assertEquals(32f, docked.indicatorHeight.value, 0.001f)
        assertEquals(16f, docked.indicatorTop.value, 0.001f)

        val floating = computeBottomBarTabMetrics(containerWidth = 304.dp, tabCount = 3, morph = 1f)
        assertEquals(304f / 3f, floating.itemWidth.value, 0.001f)
        assertEquals(64f, floating.indicatorWidth.value, 0.001f)
        assertEquals(8f, floating.indicatorTop.value, 0.001f)
        // 指示块宽度明显小于单格宽度，避免 3 Tab 下的宽扁观感
        assertTrue(floating.indicatorWidth < floating.itemWidth * 0.7f)
    }

    @Test
    fun narrowContainer_indicatorNeverExceedsItemWidth() {
        val metrics = computeBottomBarTabMetrics(containerWidth = 150.dp, tabCount = 3, morph = 0f)
        assertEquals(50f, metrics.itemWidth.value, 0.001f)
        assertEquals(38f, metrics.indicatorWidth.value, 0.001f)
        assertTrue(metrics.indicatorWidth <= metrics.itemWidth - 12.dp)
    }

    @Test
    fun morphProgress_isClamped() {
        val low = computeBottomBarTabMetrics(360.dp, 3, -1f)
        val high = computeBottomBarTabMetrics(360.dp, 3, 2f)
        assertEquals(16f, low.indicatorTop.value, 0.001f)
        assertEquals(68f, low.indicatorWidth.value, 0.001f)
        assertEquals(8f, high.indicatorTop.value, 0.001f)
        assertEquals(64f, high.indicatorWidth.value, 0.001f)
    }
}
