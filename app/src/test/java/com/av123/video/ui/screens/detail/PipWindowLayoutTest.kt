package com.av123.video.ui.screens.detail

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PiP 小窗布局判定：同时看 PiP 状态标记与真实窗口约束尺寸。
 * 用来在窗口 resize 的同一帧切换 PiP 布局，避免过渡中露出上下黑边或竖屏页面残影。
 */
class PipWindowLayoutTest {

    @Test
    fun `pip window in pip mode uses pip layout`() {
        assertTrue(resolvePipWindowLayout(true, false, 280.dp, 158.dp))
    }

    @Test
    fun `portrait video pip window uses pip layout`() {
        assertTrue(resolvePipWindowLayout(true, false, 160.dp, 284.dp))
    }

    @Test
    fun `tablet pip window uses pip layout`() {
        assertTrue(resolvePipWindowLayout(true, false, 480.dp, 270.dp))
    }

    @Test
    fun `entering pip keeps normal layout until the window actually shrinks`() {
        // 点击 PiP 按钮后、系统缩窗之前窗口仍是整窗：必须保持正常页面，
        // 否则竖屏下会先把播放区拉满整窗（上下大黑边）
        assertFalse(resolvePipWindowLayout(false, true, 411.dp, 915.dp))
        assertFalse(resolvePipWindowLayout(false, true, 915.dp, 411.dp))
    }

    @Test
    fun `entering pip switches as soon as the window shrinks`() {
        assertTrue(resolvePipWindowLayout(false, true, 280.dp, 158.dp))
    }

    @Test
    fun `leaving pip restores normal layout as soon as the window is full size`() {
        // 退出 PiP 时状态回调可能晚一帧，窗口已经恢复整窗就必须立刻切回内嵌布局
        assertFalse(resolvePipWindowLayout(true, false, 411.dp, 915.dp))
        assertFalse(resolvePipWindowLayout(false, false, 411.dp, 915.dp))
    }

    @Test
    fun `split screen multi window never uses pip layout`() {
        assertFalse(resolvePipWindowLayout(false, false, 411.dp, 450.dp))
        assertFalse(resolvePipWindowLayout(false, false, 360.dp, 380.dp))
    }

    @Test
    fun `pip size threshold is exclusive on both axes`() {
        assertTrue(isPipSizedWindow(599.dp, 599.dp))
        assertFalse(isPipSizedWindow(600.dp, 300.dp))
        assertFalse(isPipSizedWindow(300.dp, 600.dp))
    }
}
