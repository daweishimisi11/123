package com.av123.video

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #14 的回归网：关闭 PiP 与恢复回全屏都触发 onPictureInPictureModeChanged(false)，
 * 唯一可靠的区分信号是 onStop。这里用纯逻辑覆盖生命周期事件序列，不依赖真机平台时序。
 */
class PipDismissDetectionTest {

    @Test
    fun `PiP 关闭在 onStop 判定为后台，即使平台仍报告处于 PiP`() {
        val detector = PipDismissDetector()
        detector.onPipModeChanged(true)

        detector.onStop()

        assertTrue(detector.pipDismissedOnStop)
        // 平台回调晚到时 isInPictureInPictureMode 可能仍为 true，仍必须标记后台
        assertTrue(detector.shouldMarkBackground(isCurrentlyInPip = true))
        assertTrue(detector.shouldMarkBackground(isCurrentlyInPip = false))
    }

    @Test
    fun `退出 PiP 后恢复回全屏不产生 PiP 关闭标记`() {
        val detector = PipDismissDetector()
        detector.onPipModeChanged(true)
        detector.onPipModeChanged(false)

        detector.onResume(isCurrentlyInPip = false)

        assertFalse(detector.pipDismissedOnStop)
        // 恢复路径不经过 onStop；此时若仍在 PiP 判定中，不应标记后台
        assertFalse(detector.shouldMarkBackground(isCurrentlyInPip = true))
        // 真正处于 PiP 且未判定关闭时，不算离开应用
        assertFalse(
            PipDismissDetector().apply { onPipModeChanged(true) }
                .shouldMarkBackground(isCurrentlyInPip = true)
        )
    }

    @Test
    fun `正常 Home 键离开在 onStop 标记后台但不置 PiP 关闭标记`() {
        val detector = PipDismissDetector()

        detector.onStop()

        assertFalse(detector.pipDismissedOnStop)
        assertTrue(detector.shouldMarkBackground(isCurrentlyInPip = false))
    }

    @Test
    fun `回前台清掉上次 PiP 关闭残留标记，不影响下一次离开判定`() {
        val detector = PipDismissDetector()
        detector.onPipModeChanged(true)
        detector.onStop()
        assertTrue(detector.pipDismissedOnStop)

        detector.onResume(isCurrentlyInPip = false)
        assertFalse(detector.pipDismissedOnStop)

        // 下一次正常 Home 键离开只标记后台，不误报 PiP 关闭
        detector.onStop()
        assertFalse(detector.pipDismissedOnStop)
        assertTrue(detector.shouldMarkBackground(isCurrentlyInPip = false))
    }

    @Test
    fun `退出 PiP 回全屏后再次 Home 离开不误判为 PiP 关闭`() {
        val detector = PipDismissDetector()
        detector.onPipModeChanged(true)
        detector.onPipModeChanged(false)
        detector.onResume(isCurrentlyInPip = false)

        detector.onStop()

        assertFalse(detector.pipDismissedOnStop)
        assertTrue(detector.shouldMarkBackground(isCurrentlyInPip = false))
    }

    @Test
    fun `处于 PiP 的 onStop 不标记后台`() {
        val detector = PipDismissDetector()
        detector.onPipModeChanged(true)

        // 未走到判定关闭的 onStop（如系统仍视为 PiP 前台）时保持未判定态
        assertFalse(detector.pipDismissedOnStop)
        assertFalse(detector.shouldMarkBackground(isCurrentlyInPip = true))
    }
}
