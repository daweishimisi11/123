package com.av123.video.ui.components.player

import android.content.pm.ActivityInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 09 包：视觉预置与方向请求必须分两阶段执行。
 * 点击全屏时只做黑底/隐藏系统栏/刘海短边，等顶栏淡出后才允许请求横屏方向。
 */
class FullscreenChromeSplitTest {

    private class RecordingWindowHost(
        private val autoRotate: Boolean = false
    ) : FullscreenWindowHost {
        var requestedOrientation: Int? = null
            private set
        var blackBackground: Boolean = false
            private set
        var systemBarsVisible: Boolean = true
            private set
        var shortEdgeCutout: Boolean = false
            private set

        override fun setWindowBackground(black: Boolean) {
            blackBackground = black
        }

        override fun setSystemBarsVisible(visible: Boolean) {
            systemBarsVisible = visible
        }

        override fun setDisplayCutoutShortEdges(shortEdges: Boolean) {
            shortEdgeCutout = shortEdges
        }

        override fun setRequestedOrientation(orientation: Int) {
            requestedOrientation = orientation
        }

        override fun isAutoRotateEnabled(): Boolean = autoRotate
    }

    @Test
    fun `applyFullscreenChrome only previews chrome and never requests orientation`() {
        val host = RecordingWindowHost()

        applyFullscreenChrome(host, fullscreen = true)

        assertNull(host.requestedOrientation)
        assertTrue(host.blackBackground)
        assertFalse(host.systemBarsVisible)
        assertTrue(host.shortEdgeCutout)
    }

    @Test
    fun `requestFullscreenOrientation landscape sets sensor landscape only after chrome`() {
        val host = RecordingWindowHost()
        applyFullscreenChrome(host, fullscreen = true)
        assertNull(host.requestedOrientation)

        requestFullscreenOrientation(host, landscape = true)

        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, host.requestedOrientation)
    }

    @Test
    fun `requestFullscreenOrientation portrait restores orientation immediately`() {
        val host = RecordingWindowHost(autoRotate = true)

        requestFullscreenOrientation(host, landscape = false)

        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, host.requestedOrientation)
    }

    @Test
    fun `auto rotate disabled exits to unspecified orientation`() {
        val host = RecordingWindowHost(autoRotate = false)

        requestFullscreenOrientation(host, landscape = false)

        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, host.requestedOrientation)
    }

    @Test
    fun `expanded screen and multi window never request orientation`() {
        val expanded = RecordingWindowHost()
        requestFullscreenOrientation(expanded, landscape = true, isExpandedScreen = true)
        assertNull(expanded.requestedOrientation)

        val multiWindow = RecordingWindowHost()
        requestFullscreenOrientation(multiWindow, landscape = true, isInMultiWindow = true)
        assertNull(multiWindow.requestedOrientation)
    }

    @Test
    fun `exiting fullscreen chrome restores bars background and cutout`() {
        val host = RecordingWindowHost()
        applyFullscreenChrome(host, fullscreen = true)

        applyFullscreenChrome(host, fullscreen = false)

        assertFalse(host.blackBackground)
        assertTrue(host.systemBarsVisible)
        assertFalse(host.shortEdgeCutout)
        assertNull(host.requestedOrientation)
    }
}
