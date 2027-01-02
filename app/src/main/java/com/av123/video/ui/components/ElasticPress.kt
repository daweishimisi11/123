package com.av123.video.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.av123.video.ui.theme.Motion
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.max

/**
 * 弹性按压默认参数（复刻 FlClash ElasticPress：按下即膨 `k = 311, ζ = 0.593`）。
 * 供顶栏玻璃圆按钮、`SiteSwitcherPill`、弹窗按钮及阶段 4 底栏透镜物理统一复用。
 */
object ElasticPressDefaults {
    const val PRESS_STIFFNESS = 311f
    const val PRESS_DAMPING_RATIO = 0.593f
    const val PRESSED_SCALE = 1.06f

    /** 偏移引起的方向性弹性微拉伸上限（约 ±3.5%，保持面积近似守恒） */
    const val MAX_DIRECTIONAL_STRETCH = 0.035f

    /** 按压态可选径向微高光峰值透明度（仅按下/退场期间绘制，静止态零绘制开销） */
    const val DARK_HIGHLIGHT_MAX_ALPHA = 0.10f
    const val LIGHT_HIGHLIGHT_MAX_ALPHA = 0.18f

    val MaxDragOffset: Dp = 4.dp

    val ScaleSpring = spring<Float>(
        dampingRatio = PRESS_DAMPING_RATIO,
        stiffness = PRESS_STIFFNESS
    )

    val OffsetSpring = spring<Offset>(
        dampingRatio = PRESS_DAMPING_RATIO,
        stiffness = PRESS_STIFFNESS
    )

    val HighlightEnterSpec = tween<Float>(
        durationMillis = 120,
        easing = Motion.StandardEasing
    )

    val HighlightExitSpec = tween<Float>(
        durationMillis = 180,
        easing = Motion.EmphasizedAccelerateEasing
    )
}

@Immutable
internal data class DirectionalStretch(
    val scaleX: Float,
    val scaleY: Float
)

/**
 * 根据当前拖拽偏移与最大偏移量计算极克制的方向性弹性拉伸系数（面积近似守恒）：
 * - 无偏移、无上限或异常浮点值时返回 `(1f, 1f)`；
 * - 沿主轴方向投影：`nx² - ny² ∈ [-1, 1]`（横向略拉宽 X/微收窄 Y，纵向反之，45° 对角保持等比）；
 * - 严格限幅在 `[1 - maxStretch, 1 + maxStretch]` 内。
 */
internal fun computeDirectionalStretch(
    offset: Offset,
    maxOffsetPx: Float,
    maxStretch: Float = ElasticPressDefaults.MAX_DIRECTIONAL_STRETCH
): DirectionalStretch {
    if (!maxOffsetPx.isFinite() || maxOffsetPx <= 0f || !maxStretch.isFinite() || maxStretch <= 0f) {
        return DirectionalStretch(1f, 1f)
    }
    if (!offset.x.isFinite() || !offset.y.isFinite()) {
        return DirectionalStretch(1f, 1f)
    }
    val distance = hypot(offset.x, offset.y)
    if (distance <= 1e-4f) {
        return DirectionalStretch(1f, 1f)
    }
    val clampedStretch = maxStretch.coerceIn(0f, 0.25f)
    val normalizedDistance = (distance / maxOffsetPx).coerceIn(0f, 1f)
    val nx = offset.x / distance
    val ny = offset.y / distance
    val bias = (nx * nx - ny * ny) * normalizedDistance * clampedStretch
    return DirectionalStretch(
        scaleX = (1f + bias).coerceIn(1f - clampedStretch, 1f + clampedStretch),
        scaleY = (1f - bias).coerceIn(1f - clampedStretch, 1f + clampedStretch)
    )
}

/** 解析按压微高光峰值透明度；显式传参时钳位至 `[0f, 1f]`，否则按深浅色取克制默认值 */
internal fun resolveElasticHighlightMaxAlpha(
    explicitMaxAlpha: Float,
    isDark: Boolean
): Float {
    return if (explicitMaxAlpha.isNaN()) {
        if (isDark) ElasticPressDefaults.DARK_HIGHLIGHT_MAX_ALPHA
        else ElasticPressDefaults.LIGHT_HIGHLIGHT_MAX_ALPHA
    } else {
        explicitMaxAlpha.coerceIn(0f, 1f)
    }
}

/**
 * 弹性按压与轻微拖拽跟手修饰符（仅作用于 `graphicsLayer` 与可选按压态 `drawWithCache`，不影响布局与命中热区）。
 *
 * 使用 [PointerEventPass.Initial] 只读监听指针按下/拖拽/抬起/取消，
 * 不消费任何事件，确保下游 `clickable`、`IconButton` 与无障碍交互原样生效。
 *
 * @param directionalStretch 随拖拽偏移产生的方向性微拉伸上限（默认 `0.035f`，传 `0f` 关闭）。
 * @param highlightShape 按压态径向微高光裁剪形状；传 `null`（默认）不附加绘制层，确保静止态零开销。
 * @param highlightMaxAlpha 高光峰值透明度；`Float.NaN` 时自动按深浅色取克制默认值。
 */
@Composable
fun Modifier.elasticPress(
    enabled: Boolean = true,
    pressedScale: Float = ElasticPressDefaults.PRESSED_SCALE,
    maxDragOffset: Dp = ElasticPressDefaults.MaxDragOffset,
    dragFactor: Float = 0.22f,
    directionalStretch: Float = ElasticPressDefaults.MAX_DIRECTIONAL_STRETCH,
    highlightShape: Shape? = null,
    highlightMaxAlpha: Float = Float.NaN
): Modifier = composed {
    if (!enabled) return@composed this

    val scope = rememberCoroutineScope()
    val maxOffsetPx = with(LocalDensity.current) { maxDragOffset.toPx() }.coerceAtLeast(0f)
    val effectiveHighlightAlpha = if (highlightShape != null) {
        val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
        resolveElasticHighlightMaxAlpha(highlightMaxAlpha, isDark)
    } else {
        0f
    }
    val drawHighlight = highlightShape != null && effectiveHighlightAlpha > 0f

    val scale = remember { Animatable(1f) }
    val offset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val highlightAlpha = if (drawHighlight) remember { Animatable(0f) } else null
    val touchPosition = if (drawHighlight) remember { Animatable(Offset.Zero, Offset.VectorConverter) } else null

    this
        .graphicsLayer {
            val currentScale = scale.value
            val currentOffset = offset.value
            val stretch = computeDirectionalStretch(
                offset = currentOffset,
                maxOffsetPx = maxOffsetPx,
                maxStretch = directionalStretch
            )
            scaleX = currentScale * stretch.scaleX
            scaleY = currentScale * stretch.scaleY
            translationX = currentOffset.x
            translationY = currentOffset.y
        }
        .then(
            if (highlightShape != null && highlightAlpha != null && touchPosition != null) {
                Modifier.drawWithCache {
                    val outline = highlightShape.createOutline(size, layoutDirection, this)
                    val radius = (max(size.width, size.height) * 0.72f).coerceAtLeast(1f)
                    onDrawWithContent {
                        drawContent()
                        val progress = highlightAlpha.value
                        if (progress > 0.001f) {
                            val brush = Brush.radialGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = effectiveHighlightAlpha * progress),
                                    Color.Transparent
                                ),
                                center = touchPosition.value,
                                radius = radius
                            )
                            drawOutline(outline = outline, brush = brush)
                        }
                    }
                }
            } else {
                Modifier
            }
        )
        .pointerInput(enabled, pressedScale, maxOffsetPx, dragFactor, drawHighlight) {
            awaitEachGesture {
                val down = awaitFirstDown(
                    requireUnconsumed = false,
                    pass = PointerEventPass.Initial
                )
                val origin = down.position
                scope.launch {
                    scale.animateTo(pressedScale, ElasticPressDefaults.ScaleSpring)
                }
                if (drawHighlight && highlightAlpha != null && touchPosition != null) {
                    scope.launch {
                        touchPosition.snapTo(origin)
                        highlightAlpha.animateTo(1f, ElasticPressDefaults.HighlightEnterSpec)
                    }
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
                        if (drawHighlight && touchPosition != null) {
                            val currentPos = pointer.position
                            scope.launch {
                                touchPosition.snapTo(currentPos)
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
                    if (drawHighlight && highlightAlpha != null) {
                        scope.launch {
                            highlightAlpha.animateTo(0f, ElasticPressDefaults.HighlightExitSpec)
                        }
                    }
                }
            }
        }
}
