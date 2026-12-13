package com.av123.video.ui.components.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 09 包：全屏展开态不再等待窗口真正旋转。
 * 竖屏点击全屏立即进入展开态，淡出完成后才请求横屏方向。
 */
class ResolveEffectiveFullscreenTest {

    @Test
    fun `requested fullscreen takes effect immediately in portrait`() {
        assertTrue(
            resolveEffectiveFullscreen(
                requestedFullscreen = true,
                isLandscape = false
            )
        )
    }

    @Test
    fun `requested fullscreen takes effect immediately in landscape`() {
        assertTrue(
            resolveEffectiveFullscreen(
                requestedFullscreen = true,
                isLandscape = true
            )
        )
    }

    @Test
    fun `exit fullscreen takes effect immediately regardless of orientation`() {
        assertFalse(
            resolveEffectiveFullscreen(
                requestedFullscreen = false,
                isLandscape = false
            )
        )
        assertFalse(
            resolveEffectiveFullscreen(
                requestedFullscreen = false,
                isLandscape = true
            )
        )
    }

    @Test
    fun `default orientation argument does not change the decision`() {
        assertTrue(resolveEffectiveFullscreen(requestedFullscreen = true))
        assertFalse(resolveEffectiveFullscreen(requestedFullscreen = false))
    }
}
