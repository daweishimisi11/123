package com.av123.video.pip

import android.content.res.Configuration
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 仅 debug 变体存在的 PiP 生命周期探针（见 `app/src/debug/AndroidManifest.xml`）。
 *
 * 存在的唯一目的：把系统在「进入 / 关闭 PiP」时**实际派发**的生命周期回调顺序记录下来，
 * 供 [com.av123.video.pip.PipPlatformTimingTest] 断言。
 *
 * [com.av123.video.PipDismissDetector] 的核心假设是「关闭 PiP 必走 onStop、恢复回全屏不走 onStop」，
 * 这个假设无法用纯逻辑测试证伪——纯逻辑测试只能证明「给定这套事件序列，判定是对的」。
 * 真正要验证的是「Android 到底会不会按这个序列回调」，只能在设备/模拟器上跑。
 */
class PipLifecycleProbeActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 不需要任何 UI，给个空容器即可；PiP 需要 Activity 处于 resumed 才能进入
        setContentView(FrameLayout(this))
    }

    override fun onResume() {
        super.onResume()
        record(EVENT_RESUME)
    }

    override fun onPause() {
        record(EVENT_PAUSE)
        super.onPause()
    }

    override fun onStop() {
        record(EVENT_STOP)
        super.onStop()
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        record(if (isInPictureInPictureMode) EVENT_PIP_ENTER else EVENT_PIP_EXIT)
    }

    companion object {
        const val EVENT_RESUME = "resume"
        const val EVENT_PAUSE = "pause"
        const val EVENT_STOP = "stop"
        const val EVENT_PIP_ENTER = "pip:enter"
        const val EVENT_PIP_EXIT = "pip:exit"

        private val recorded = CopyOnWriteArrayList<String>()

        val events: List<String> get() = recorded.toList()

        fun reset() {
            recorded.clear()
        }

        fun record(event: String) {
            recorded += event
        }

        /** 等到某个事件出现；超时返回 false，避免测试直接卡死到整体超时 */
        fun awaitEvent(event: String, timeoutMs: Long = 5_000L): Boolean {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                if (recorded.contains(event)) return true
                Thread.sleep(20L)
            }
            return recorded.contains(event)
        }
    }
}
