package com.av123.video.pip

import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.av123.video.PipDismissDetector
import com.av123.video.pip.PipLifecycleProbeActivity.Companion.EVENT_PIP_ENTER
import com.av123.video.pip.PipLifecycleProbeActivity.Companion.EVENT_STOP
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * PiP 关闭判定的**平台时序**验证（跑在真机 / 模拟器上，CI 的 `device-tests.yml` 会执行）。
 *
 * 与 `PipDismissDetectionTest`（JVM 纯逻辑）互补：
 * - 纯逻辑测试证明「给定这套事件序列，[PipDismissDetector] 的判定是对的」；
 * - 这里证明「Android 实际会不会按这套序列回调」——这是纯逻辑测试无法覆盖的那一半。
 *
 * [PipDismissDetector] 的核心假设只有一条：**关闭 PiP 必走 onStop，而恢复回全屏不走 onStop**。
 * 一旦某代平台（或某家 ROM）在进入 PiP 时就补一个 onStop，检测器会把「进入」误判成「关闭」
 * 并立刻上锁——这正是这三个用例要挡住的回归。
 *
 * 模拟器能验证的边界：它只能证明 AOSP / Google APIs 镜像的行为，证明不了 OEM ROM 的偏差。
 */
@RunWith(AndroidJUnit4::class)
class PipPlatformTimingTest {

    @Before
    fun requirePictureInPictureSupport() {
        val packageManager = InstrumentationRegistry.getInstrumentation().targetContext.packageManager
        // 设备确实不支持画中画时跳过（属于环境限制，不是回归）
        assumeTrue(
            "当前设备/模拟器不支持画中画，跳过平台时序验证",
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        )
        PipLifecycleProbeActivity.reset()
    }

    /**
     * 最关键的一条：进入 PiP 不能派发 onStop。
     * 若这条失败，说明平台假设已变，`PipDismissDetector` 需要改成「按 onPictureInPictureModeChanged 判定」。
     */
    @Test
    fun enteringPipDispatchesPipEnterWithoutStop() {
        ActivityScenario.launch(PipLifecycleProbeActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val entered = activity.enterPictureInPictureMode(
                    PictureInPictureParams.Builder().build()
                )
                assertTrue(
                    "设备声明支持画中画但 enterPictureInPictureMode() 返回 false，" +
                        "无法验证平台时序（模拟器需保持亮屏且无锁屏）",
                    entered
                )
            }
            assertTrue(
                "未收到 pip:enter，实际事件：${PipLifecycleProbeActivity.events}",
                PipLifecycleProbeActivity.awaitEvent(EVENT_PIP_ENTER)
            )
            // 给可能迟到的 onStop 留出时间窗，避免"只是还没来"被误判成"不会来"
            Thread.sleep(STOP_SETTLE_MS)
            assertFalse(
                "进入 PiP 时派发了 onStop，PipDismissDetector 会把进入误判成关闭并立刻上锁。" +
                    "实际事件：${PipLifecycleProbeActivity.events}",
                PipLifecycleProbeActivity.events.contains(EVENT_STOP)
            )
        }
    }

    /**
     * 关闭 PiP 必须派发 onStop，且此时检测器应判定为「已关闭」→ 允许上锁。
     *
     * 用 `finish()` 近似"用户点 PiP 关闭按钮"（两者都会让 Activity 走到 onStop），
     * 断言的是 onStop 这条信号存在，而不是关闭动作的具体实现。
     */
    @Test
    fun closingPipDispatchesStopAndDetectorMarksDismissed() {
        ActivityScenario.launch(PipLifecycleProbeActivity::class.java).use { scenario ->
            enterPip(scenario)

            val detector = PipDismissDetector()
            detector.onPipModeChanged(true)
            detector.onResume(isCurrentlyInPip = true)
            assertFalse(
                "仍在 PiP 中时不应被判定为离开应用",
                detector.shouldMarkBackground(isCurrentlyInPip = true)
            )

            scenario.onActivity { it.finish() }
            assertTrue(
                "关闭 PiP 未派发 onStop，检测器将永远无法判定关闭。实际事件：${PipLifecycleProbeActivity.events}",
                PipLifecycleProbeActivity.awaitEvent(EVENT_STOP)
            )

            detector.onStop()
            assertTrue("关闭 PiP 后必须判定为已关闭", detector.pipDismissedOnStop)
            // 平台回调晚到时 isInPictureInPictureMode 可能仍为 true，仍必须允许上锁
            assertTrue(detector.shouldMarkBackground(isCurrentlyInPip = true))
        }
    }

    /**
     * 普通退到后台（未进过 PiP）也会走 onStop，但不能被当成"关闭了 PiP"。
     * 这条保证检测器不会因为任何一次 onStop 就误上锁。
     */
    @Test
    fun plainBackgroundStopIsNotTreatedAsPipDismiss() {
        ActivityScenario.launch(PipLifecycleProbeActivity::class.java).use { scenario ->
            val detector = PipDismissDetector()

            scenario.moveToState(Lifecycle.State.CREATED)
            assertTrue(
                "退到后台未派发 onStop。实际事件：${PipLifecycleProbeActivity.events}",
                PipLifecycleProbeActivity.awaitEvent(EVENT_STOP)
            )

            detector.onStop()
            assertFalse(
                "没进过 PiP 的 onStop 不能被判成关闭 PiP",
                detector.pipDismissedOnStop
            )
            assertTrue(detector.shouldMarkBackground(isCurrentlyInPip = false))
            // 回到前台再让 ActivityScenario 关闭，避免在 STOPPED 状态下直接销毁被系统延迟数十秒
            scenario.moveToState(Lifecycle.State.RESUMED)
        }
    }

    private fun enterPip(scenario: ActivityScenario<PipLifecycleProbeActivity>) {
        scenario.onActivity { activity ->
            val entered = activity.enterPictureInPictureMode(
                PictureInPictureParams.Builder().build()
            )
            assertTrue("无法进入画中画，无法验证关闭时序", entered)
        }
        assertTrue(
            "未收到 pip:enter，实际事件：${PipLifecycleProbeActivity.events}",
            PipLifecycleProbeActivity.awaitEvent(EVENT_PIP_ENTER)
        )
    }

    private companion object {
        /** 等 onStop 的观察窗口：太短会把"迟到"当成"不来"，太长会拖慢 CI */
        const val STOP_SETTLE_MS = 600L
    }
}
