package com.av123.video.data.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsGlassPrefsTest {

    @Test
    fun `AppSettings defaults enable floatingNavBar, ULTRA glass mode, and SLIDE tab animation`() {
        val defaults = AppSettings()
        assertTrue(defaults.floatingNavBar)
        assertEquals(LiquidGlassMode.ULTRA, defaults.liquidGlassMode)
        assertEquals(TabAnimationMode.SLIDE, defaults.tabAnimationMode)
    }

    @Test
    fun `parseLiquidGlassMode handles valid, case-insensitive, blank, null, and unknown values`() {
        assertEquals(LiquidGlassMode.NONE, parseLiquidGlassMode("NONE"))
        assertEquals(LiquidGlassMode.STANDARD, parseLiquidGlassMode(" standard "))
        assertEquals(LiquidGlassMode.ULTRA, parseLiquidGlassMode("ultra"))
        assertEquals(LiquidGlassMode.ULTRA, parseLiquidGlassMode(null))
        assertEquals(LiquidGlassMode.ULTRA, parseLiquidGlassMode(""))
        assertEquals(LiquidGlassMode.ULTRA, parseLiquidGlassMode("   "))
        assertEquals(LiquidGlassMode.ULTRA, parseLiquidGlassMode("UNKNOWN_MODE"))
    }

    @Test
    fun `parseTabAnimationMode handles valid, case-insensitive, blank, null, and unknown values`() {
        assertEquals(TabAnimationMode.FADE, parseTabAnimationMode("FADE"))
        assertEquals(TabAnimationMode.SLIDE, parseTabAnimationMode(" slide "))
        assertEquals(TabAnimationMode.SLIDE, parseTabAnimationMode(null))
        assertEquals(TabAnimationMode.SLIDE, parseTabAnimationMode(""))
        assertEquals(TabAnimationMode.SLIDE, parseTabAnimationMode("   "))
        assertEquals(TabAnimationMode.SLIDE, parseTabAnimationMode("BOUNCE"))
    }
}
