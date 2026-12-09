package com.av123.video.ui.components

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.LTXJAV_SITE_ID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SiteNavigationComponentsTest {

    private val twoSites = listOf(
        JsoupSiteConfig(
            id = DEFAULT_SITE_ID,
            displayName = "123av",
            shortBadge = "123av"
        ),
        JsoupSiteConfig(
            id = LTXJAV_SITE_ID,
            displayName = "LtxJav",
            shortBadge = "LTX"
        )
    )

    @Test
    fun siteSwitcherLabel_mapsLegacy123avBadgeTo123() {
        assertEquals("123", siteSwitcherLabel(twoSites[0]))
        assertEquals("LTX", siteSwitcherLabel(twoSites[1]))
    }

    @Test
    fun resolveDirectionalSwipeSiteId_switchesOnlyInValidNonLoopingDirection() {
        // 在 123 时左划（deltaX < 0）切到 LTX；右划（deltaX > 0）不循环
        assertEquals(
            LTXJAV_SITE_ID,
            resolveDirectionalSwipeSiteId(twoSites, DEFAULT_SITE_ID, deltaX = -120f, thresholdPx = 72f)
        )
        assertNull(
            resolveDirectionalSwipeSiteId(twoSites, DEFAULT_SITE_ID, deltaX = 120f, thresholdPx = 72f)
        )

        // 在 LTX 时右划（deltaX > 0）切回 123；左划（deltaX < 0）不循环
        assertEquals(
            DEFAULT_SITE_ID,
            resolveDirectionalSwipeSiteId(twoSites, LTXJAV_SITE_ID, deltaX = 120f, thresholdPx = 72f)
        )
        assertNull(
            resolveDirectionalSwipeSiteId(twoSites, LTXJAV_SITE_ID, deltaX = -120f, thresholdPx = 72f)
        )

        // 未达阈值不触发切换
        assertNull(
            resolveDirectionalSwipeSiteId(twoSites, DEFAULT_SITE_ID, deltaX = -71f, thresholdPx = 72f)
        )
    }

    @Test
    fun computeSitePageVisualState_interpolatesScaleAndAlphaWithinRange() {
        val center = computeSitePageVisualState(0f)
        assertEquals(1f, center.scale, 1e-4f)
        assertEquals(1f, center.alpha, 1e-4f)

        val half = computeSitePageVisualState(0.5f)
        assertEquals(0.9825f, half.scale, 1e-4f)
        assertEquals(0.89f, half.alpha, 1e-4f)

        val edgeLeft = computeSitePageVisualState(-1f)
        val edgeRight = computeSitePageVisualState(1f)
        assertEquals(0.965f, edgeLeft.scale, 1e-4f)
        assertEquals(0.78f, edgeLeft.alpha, 1e-4f)
        assertEquals(edgeLeft, edgeRight)

        // 超出 [-1, 1] 时钳位
        val clamped = computeSitePageVisualState(2.5f)
        assertEquals(edgeRight, clamped)
    }
}
