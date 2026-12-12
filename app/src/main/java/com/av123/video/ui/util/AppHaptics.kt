package com.av123.video.ui.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import com.av123.video.VideoHubApp

/**
 * 统一触感分级：
 * - [tick] 轻反馈：选中、切页、展开、开关、普通按钮
 * - [confirm] 有后果的提交：删除、清理、重试、起播、分享
 *
 * 页内导航（点卡片进详情、返回上一页）不振动，导航本身已有转场反馈。
 *
 * [enabled] 以函数形式注入而非常量：开关切换后所有已缓存的实例立即读到新值，
 * 无需重建 75 个 `rememberAppHaptics()` 缓存。
 */
@Stable
class AppHaptics internal constructor(
    private val feedback: HapticFeedback,
    private val enabled: () -> Boolean = { true }
) {
    fun tick() {
        if (enabled()) feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    fun confirm() {
        if (enabled()) feedback.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    /** 仅设置页开关自身使用：即使当前为关闭态也要给出一次反馈，避免「开了没感觉」。 */
    fun tickForced() {
        feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
}

@Composable
fun rememberAppHaptics(): AppHaptics {
    val feedback = LocalHapticFeedback.current
    val context = LocalContext.current
    // 直接取 Application 侧持有的同一个 AppContainer（MainActivity 也是取它）：
    // 读取 staticCompositionLocalOf 的 `LocalAppContainer.current` 在未提供时会抛异常，
    // 而 Compose 不允许在 runCatching / try-catch 内读 CompositionLocal，无法就地兜底。
    // 预览与纯 Compose 测试环境不是 VideoHubApp，此时容器为 null，按「始终开启」处理。
    val container = (context.applicationContext as? VideoHubApp)?.container
    // key 不包含开关值：避免开关切换时重建全部实例；enabled 在调用瞬间读取最新值
    return remember(feedback, container) {
        AppHaptics(feedback) {
            container?.appSettingsState?.value?.settings?.hapticsEnabled ?: true
        }
    }
}
