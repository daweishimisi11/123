package com.av123.video.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class TopLevelTabOrderTest {

    private val fourTabs = listOf(
        Routes.HOME,
        Routes.FOLLOWED,
        Routes.TAB_HISTORY,
        Routes.PROFILE
    )

    @Test
    fun `same tab or missing source produces NONE direction and mounts only target`() {
        val same = resolveTabTransition(fourTabs, Routes.HOME, Routes.HOME)
        assertEquals(TabSlideDirection.NONE, same.direction)
        assertEquals(listOf(Routes.HOME), same.visibleRoutes)

        val missing = resolveTabTransition(fourTabs, null, Routes.PROFILE)
        assertEquals(TabSlideDirection.NONE, missing.direction)
        assertEquals(listOf(Routes.PROFILE), missing.visibleRoutes)

        val unknown = resolveTabTransition(fourTabs, "unknown_route", Routes.FOLLOWED)
        assertEquals(TabSlideDirection.NONE, unknown.direction)
        assertEquals(listOf(Routes.FOLLOWED), unknown.visibleRoutes)
    }

    @Test
    fun `cross-tab forward jump skips intermediate tabs`() {
        val spec = resolveTabTransition(fourTabs, Routes.HOME, Routes.PROFILE)
        assertEquals(TabSlideDirection.FORWARD, spec.direction)
        assertEquals(0, spec.fromIndex)
        assertEquals(3, spec.toIndex)
        assertEquals(listOf(Routes.HOME, Routes.PROFILE), spec.visibleRoutes)
    }

    @Test
    fun `cross-tab backward jump skips intermediate tabs and orders left to right`() {
        val spec = resolveTabTransition(fourTabs, Routes.PROFILE, Routes.HOME)
        assertEquals(TabSlideDirection.BACKWARD, spec.direction)
        assertEquals(3, spec.fromIndex)
        assertEquals(0, spec.toIndex)
        assertEquals(listOf(Routes.HOME, Routes.PROFILE), spec.visibleRoutes)
    }

    @Test
    fun `slide offsets interpolate accurately for forward and backward transitions`() {
        val width = 1000f
        assertEquals(0f, computeTabSlideOffsetPx(TabLayerRole.EXITING, TabSlideDirection.FORWARD, 0f, width), 0.01f)
        assertEquals(-500f, computeTabSlideOffsetPx(TabLayerRole.EXITING, TabSlideDirection.FORWARD, 0.5f, width), 0.01f)
        assertEquals(-1000f, computeTabSlideOffsetPx(TabLayerRole.EXITING, TabSlideDirection.FORWARD, 1f, width), 0.01f)
        assertEquals(1000f, computeTabSlideOffsetPx(TabLayerRole.ENTERING, TabSlideDirection.FORWARD, 0f, width), 0.01f)
        assertEquals(500f, computeTabSlideOffsetPx(TabLayerRole.ENTERING, TabSlideDirection.FORWARD, 0.5f, width), 0.01f)
        assertEquals(0f, computeTabSlideOffsetPx(TabLayerRole.ENTERING, TabSlideDirection.FORWARD, 1f, width), 0.01f)

        assertEquals(0f, computeTabSlideOffsetPx(TabLayerRole.EXITING, TabSlideDirection.BACKWARD, 0f, width), 0.01f)
        assertEquals(500f, computeTabSlideOffsetPx(TabLayerRole.EXITING, TabSlideDirection.BACKWARD, 0.5f, width), 0.01f)
        assertEquals(1000f, computeTabSlideOffsetPx(TabLayerRole.EXITING, TabSlideDirection.BACKWARD, 1f, width), 0.01f)
        assertEquals(-1000f, computeTabSlideOffsetPx(TabLayerRole.ENTERING, TabSlideDirection.BACKWARD, 0f, width), 0.01f)
        assertEquals(-500f, computeTabSlideOffsetPx(TabLayerRole.ENTERING, TabSlideDirection.BACKWARD, 0.5f, width), 0.01f)
        assertEquals(0f, computeTabSlideOffsetPx(TabLayerRole.ENTERING, TabSlideDirection.BACKWARD, 1f, width), 0.01f)
    }

    @Test
    fun `fade alpha clamps progress and cross-fades cleanly`() {
        assertEquals(1f, computeTabFadeAlpha(TabLayerRole.EXITING, -0.2f), 0.01f)
        assertEquals(0.5f, computeTabFadeAlpha(TabLayerRole.EXITING, 0.5f), 0.01f)
        assertEquals(0f, computeTabFadeAlpha(TabLayerRole.EXITING, 1.4f), 0.01f)

        assertEquals(0f, computeTabFadeAlpha(TabLayerRole.ENTERING, -0.2f), 0.01f)
        assertEquals(0.5f, computeTabFadeAlpha(TabLayerRole.ENTERING, 0.5f), 0.01f)
        assertEquals(1f, computeTabFadeAlpha(TabLayerRole.ENTERING, 1.4f), 0.01f)
    }
}
