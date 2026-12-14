package com.av123.video.ui.components.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 全屏布局的落地时机：
 * - 紧凑屏进入全屏要等窗口真的转到横屏，否则竖屏下会先出现上下巨大黑边；
 * - 退出全屏要等窗口转回竖屏，否则旋转过程会先闪出白底顶栏与标题；
 * - 展开屏 / 多窗口没有方向切换，点击立即生效。
 */
class ResolveEffectiveFullscreenTest {

    @Test
    fun `compact screen waits for landscape before filling the player`() {
        assertFalse(
            resolveEffectiveFullscreen(
                requestedFullscreen = true,
                rotationRequired = true,
                isLandscape = false
            )
        )
    }

    @Test
    fun `compact screen fills the player once the window is landscape`() {
        assertTrue(
            resolveEffectiveFullscreen(
                requestedFullscreen = true,
                rotationRequired = true,
                isLandscape = true
            )
        )
    }

    @Test
    fun `expanded screen or multi window switches immediately in portrait`() {
        assertTrue(
            resolveEffectiveFullscreen(
                requestedFullscreen = true,
                rotationRequired = false,
                isLandscape = false
            )
        )
    }

    @Test
    fun `exiting fullscreen keeps the layout while the window is still landscape`() {
        assertTrue(
            resolveEffectiveFullscreen(
                requestedFullscreen = false,
                rotationRequired = true,
                isLandscape = true,
                exitRotationPending = true
            )
        )
    }

    @Test
    fun `exiting fullscreen lands as soon as the window returns to portrait`() {
        assertFalse(
            resolveEffectiveFullscreen(
                requestedFullscreen = false,
                rotationRequired = true,
                isLandscape = false,
                exitRotationPending = true
            )
        )
    }

    @Test
    fun `plain exit in portrait never keeps the fullscreen layout`() {
        assertFalse(
            resolveEffectiveFullscreen(
                requestedFullscreen = false,
                rotationRequired = true,
                isLandscape = false
            )
        )
    }

    @Test
    fun `pending exit flag never affects the landscape entry decision`() {
        // 退出途中再次点全屏：调用方会先清掉 exitRotationPending，
        // 这里锁定「已清掉」时仍然要等窗口转成横屏才铺满
        assertFalse(
            resolveEffectiveFullscreen(
                requestedFullscreen = true,
                rotationRequired = true,
                isLandscape = false,
                exitRotationPending = false
            )
        )
    }
}
