package com.av123.video.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.hypot

/**
 * 弹性按压默认参数（复刻 FlClash ElasticPress：按下即膨 `k = 311, ζ = 0.593`）。
 * 供顶栏玻璃圆按钮、`SiteSwitcherPill`、弹窗按钮及阶段 4 底栏透镜物理统一复用。
 */
object ElasticPressDefaults {
    const val PRESS_STIFFNESS = 311f
    const val PRESS_DAMPING_RATIO = 0.593f
    const val PRESSED_SCALE = 1.06f
    val MaxDragOffset: Dp = 4.dp

    val ScaleSpring = spring<Float>(
        dampingRatio = PRESS_DAMPING_RATIO,
        stiffness = PRESS_STIFFNESS
    )

    val OffsetSpring = spring<Offset>(
        dampingRatio = PRESS_DAMPING_RATIO,
        stiffness = PRESS_STIFFNESS
    )
}

/**
 * 弹性按压与轻微拖拽跟手修饰符（仅作用于 `graphicsLayer`，不影响布局与命中热区）。
 *
 * 使用 [PointerEventPass.Initial] 只读监听指针按下/拖拽/抬起/取消，
 * 不消费任何事件，确保下游 `clickable`、`IconButton` 与无障碍交互原样生效。
 */
@Composable
fun Modifier.elasticPress(
    enabled: Boolean = true,
    pressedScale: Float = ElasticPressDefaults.PRESSED_SCALE,
    maxDragOffset: Dp = ElasticPressDefaults.MaxDragOffset,
    dragFactor: Float = 0.22f
): Modifier = composed {
    if (!enabled) return@composed this

    val scope = rememberCoroutineScope()
    val maxOffsetPx = with(LocalDensity.current) { maxDragOffset.toPx() }.coerceAtLeast(0f)
    val scale = remember { Animatable(1f) }
    val offset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }

    this
        .graphicsLayer {
            val currentScale = scale.value
            scaleX = currentScale
            scaleY = currentScale
            translationX = offset.value.x
            translationY = offset.value.y
        }
        .pointerInput(enabled, pressedScale, maxOffsetPx, dragFactor) {
            awaitEachGesture {
                val down = awaitFirstDown(
                    requireUnconsumed = false,
                    pass = PointerEventPass.Initial
                )
                val origin = down.position
                scope.launch {
                    scale.animateTo(pressedScale, ElasticPressDefaults.ScaleSpring)
                }

                try {
                    while (true) {
                        val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                        val pointer = event.changes.firstOrNull { it.id == down.id }
                        if (pointer == null || !pointer.pressed) {
                            break
                        }
                        if (maxOffsetPx > 0f) {
                            val rawDelta = (pointer.position - origin) * dragFactor
                            val distance = hypot(rawDelta.x, rawDelta.y)
                            val clamped = if (distance > maxOffsetPx && distance > 0f) {
                                // 柔和阻尼限幅，避免拖拽时硬撞边界
                                val damped = maxOffsetPx * (distance / (distance + maxOffsetPx * 0.65f))
                                rawDelta * (damped / distance)
                            } else {
                                rawDelta
                            }
                            scope.launch {
                                offset.snapTo(clamped)
                            }
                        }
                    }
                } finally {
                    scope.launch {
                        scale.animateTo(1f, ElasticPressDefaults.ScaleSpring)
                    }
                    scope.launch {
                        offset.animateTo(Offset.Zero, ElasticPressDefaults.OffsetSpring)
                    }
                }
            }
        }
}
