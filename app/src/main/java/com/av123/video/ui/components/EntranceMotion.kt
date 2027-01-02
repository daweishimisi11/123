package com.av123.video.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.av123.video.ui.theme.Motion
import kotlinx.coroutines.delay

/**
 * 计算低频标题一次性入场的错峰延迟（ms）。
 * 严格约束「延迟 + 单项时长」总计不超过 [Motion.TITLE_ENTRANCE_MAX_TOTAL_MS]（320ms）。
 */
internal fun computeTitleEntranceDelayMs(order: Int): Int {
    if (order <= 0) return 0
    val maxDelayMs = (Motion.TITLE_ENTRANCE_MAX_TOTAL_MS - Motion.TITLE_ENTRANCE_MS).coerceAtLeast(0)
    return (order.coerceAtMost(1) * Motion.TITLE_ENTRANCE_STAGGER_MS).coerceAtMost(maxDelayMs)
}

/** 计算入场透明度，安全钳位至 [0f, 1f]。 */
internal fun computeTitleEntranceAlpha(progress: Float): Float {
    if (!progress.isFinite()) return 1f
    return progress.coerceIn(0f, 1f)
}

/** 计算入场纵向位移（px），从下方 [distancePx] 轻移至 0f。 */
internal fun computeTitleEntranceTranslationY(progress: Float, distancePx: Float): Float {
    if (!progress.isFinite() || !distancePx.isFinite()) return 0f
    return (1f - progress.coerceIn(0f, 1f)) * distancePx
}

/**
 * 低频标题一次性轻入场（轻微上移 + 淡入，总时长 <= 320ms）。
 *
 * - 高频动画值仅在 [graphicsLayer] 绘制阶段读取，不触发组合期逐帧重组；
 * - 使用 [rememberSaveable] 守护，切 Tab 返回、配置变更或页面重组均不重播；
 * - 系统减弱动态 / 关闭动画时直接落终态，零延迟、零动画开销。
 */
@Composable
fun Modifier.onceTitleEntrance(
    play: Boolean = true,
    order: Int = 0,
    distanceDp: Dp = Motion.TITLE_ENTRANCE_OFFSET_DP.dp
): Modifier {
    val motionEnabled = rememberSystemMotionEnabled()
    val hasPlayed = rememberSaveable { mutableStateOf(!play || !motionEnabled) }
    val animateThisInstance = remember { play && motionEnabled && !hasPlayed.value }
    val progress = remember { Animatable(if (animateThisInstance) 0f else 1f) }
    val distancePx = with(LocalDensity.current) { distanceDp.toPx() }

    LaunchedEffect(animateThisInstance, motionEnabled) {
        if (!motionEnabled) {
            hasPlayed.value = true
            progress.snapTo(1f)
            return@LaunchedEffect
        }
        if (!animateThisInstance) return@LaunchedEffect
        // 启动即标记已播放，确保中途切走再返回也不重播，同时本实例动画不受外界状态翻转打断
        hasPlayed.value = true
        val delayMs = computeTitleEntranceDelayMs(order)
        if (delayMs > 0) {
            delay(delayMs.toLong())
        }
        progress.animateTo(
            targetValue = 1f,
            animationSpec = Motion.TitleEntrance
        )
    }

    return this.graphicsLayer {
        val value = progress.value
        alpha = computeTitleEntranceAlpha(value)
        translationY = computeTitleEntranceTranslationY(value, distancePx)
    }
}
