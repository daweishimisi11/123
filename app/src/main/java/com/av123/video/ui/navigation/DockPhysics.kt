package com.av123.video.ui.navigation

import com.av123.video.ui.components.ElasticPressDefaults
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sign

/**
 * 悬浮液态玻璃底栏物理参数常量（1:1 对齐 FlClash NavigationDock 手感）。
 */
object DockPhysicsDefaults {
    /** 按下即膨弹簧（复用 ElasticPressDefaults: k = 311, ζ = 0.593） */
    const val PRESS_STIFFNESS = ElasticPressDefaults.PRESS_STIFFNESS
    const val PRESS_DAMPING_RATIO = ElasticPressDefaults.PRESS_DAMPING_RATIO

    /** 拖拽跟手横向移动弹簧（k = 1024, ζ = 0.9） */
    const val FOLLOW_STIFFNESS = 1024f
    const val FOLLOW_DAMPING_RATIO = 0.9f

    /** 果冻拉伸/压扁恢复弹簧（k = 100, ζ = 0.4） */
    const val JELLY_STIFFNESS = 100f
    const val JELLY_DAMPING_RATIO = 0.4f

    /** 透镜抬升/落下时长（ms） */
    const val LIFT_DURATION_MS = 250

    /** 非拖拽点选切换位移参考时长与回弹系数 */
    const val TRAVEL_DURATION_MS = 400
    const val TRAVEL_BOUNCE = 0.15f

    /** 抬起透镜内部内容最大放大倍率 */
    const val LENS_SCALE_FACTOR = 1.16f

    /** 抬起透镜四边外扩尺寸（dp） */
    const val LENS_OUTSET_DP = 8f

    /** 悬浮胶囊按压微膨比例 */
    const val PILL_PRESSED_SCALE = 1.035f

    /** 甩动惯性速度前瞻时间（100ms） */
    const val VELOCITY_PREDICTION_SECONDS = 0.100f

    /** 速度驱动果冻横向最大拉伸幅度（+20%） */
    const val MAX_JELLY_STRETCH_X = 0.20f

    /** 触发果冻拉伸的参考速度（px/s） */
    const val JELLY_VELOCITY_REFERENCE_PX_S = 1800f

    /** 越界橡皮筋最大视觉位移（dp） */
    const val RUBBER_BAND_LIMIT_DP = 28f

    /** 胶囊边缘橡皮筋最大拉伸缩放 */
    const val MAX_PILL_STRETCH_X = 0.06f

    /** 指示器胶囊最小/最大宽度（dp） */
    const val INDICATOR_MIN_WIDTH_DP = 56f
    const val INDICATOR_MAX_WIDTH_DP = 104f
    const val INDICATOR_HORIZONTAL_INSET_DP = 8f
}

/** 速度/制动驱动的果冻形变比例 */
data class JellyScale(
    val scaleX: Float = 1f,
    val scaleY: Float = 1f
)

/** 胶囊越界橡皮筋位移与形变 */
data class PillStretch(
    val translationX: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f
)

/** 透镜矩形几何描述（像素坐标系，相对底栏内容框） */
data class LensBoundsPx(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

/**
 * 纯几何布局模型（支持 3 / 4 槽位自适应，便于单测）。
 */
data class DockLayout(
    val slotCount: Int,
    val widthPx: Float,
    val heightPx: Float,
    val horizontalPaddingPx: Float = 0f
) {
    val safeSlotCount: Int = slotCount.coerceAtLeast(1)
    val innerWidthPx: Float = (widthPx - horizontalPaddingPx * 2f).coerceAtLeast(0f)
    val slotWidthPx: Float = innerWidthPx / safeSlotCount
    val minCenterX: Float = slotCenterX(0)
    val maxCenterX: Float = slotCenterX(safeSlotCount - 1)

    fun clampIndex(index: Int): Int = index.coerceIn(0, safeSlotCount - 1)

    fun slotCenterX(index: Int): Float =
        horizontalPaddingPx + slotWidthPx * (clampIndex(index) + 0.5f)

    fun indexAtX(x: Float): Int {
        if (slotWidthPx <= 0f) return 0
        val relative = (x - horizontalPaddingPx) / slotWidthPx
        return clampIndex(floor(relative).toInt())
    }

    /** 计算未抬升时的指示器宽度（钳制在最小/最大宽度区间内） */
    fun indicatorWidthPx(
        insetPx: Float,
        minWidthPx: Float,
        maxWidthPx: Float
    ): Float = (slotWidthPx - insetPx).coerceIn(minWidthPx, maxWidthPx)

    /**
     * 计算当前透镜边界：随 [lift] ∈ [0, 1] 四边各外扩 [maxOutsetPx]。
     */
    fun lensBounds(
        centerX: Float,
        baseWidthPx: Float,
        baseVerticalPadPx: Float,
        lift: Float,
        maxOutsetPx: Float
    ): LensBoundsPx {
        val clampedLift = lift.coerceIn(0f, 1f)
        val outset = maxOutsetPx * clampedLift
        val halfWidth = baseWidthPx / 2f + outset
        val top = (baseVerticalPadPx - outset)
        val bottom = (heightPx - baseVerticalPadPx + outset)
        return LensBoundsPx(
            left = centerX - halfWidth,
            top = top,
            right = centerX + halfWidth,
            bottom = bottom
        )
    }
}

/**
 * 经典双曲渐近橡皮筋阻力函数：
 * 保留符号，小越界近线性跟手，大越界柔和收敛至 [limit]。
 */
fun rubberBand(overshoot: Float, limit: Float): Float {
    if (limit <= 0f || overshoot == 0f) return 0f
    val distance = abs(overshoot)
    val coefficient = 0.55f
    val damped = (1f - 1f / (distance * coefficient / limit + 1f)) * limit
    return damped * sign(overshoot)
}

/**
 * 根据松手位置 [currentX] 与横向速度 [velocityX]（px/s），
 * 按 [predictionSeconds]（默认 100ms）进行惯性预测并返回目标槽位索引。
 */
fun projectFlingIndex(
    currentX: Float,
    velocityX: Float,
    layout: DockLayout,
    predictionSeconds: Float = DockPhysicsDefaults.VELOCITY_PREDICTION_SECONDS
): Int {
    val projectedX = currentX + velocityX * predictionSeconds
    return layout.indexAtX(projectedX)
}

/**
 * 计算速度与制动加速度驱动的果冻拉伸/压扁比例：
 * - 横向最高拉长 `+maxStretchX`（默认 +20%）；
 * - 纵向近似体积守恒压扁（`1 / scaleX`），保证手感 Q 弹不僵硬。
 */
fun computeJellyScale(
    velocityX: Float,
    accelerationX: Float = 0f,
    maxStretchX: Float = DockPhysicsDefaults.MAX_JELLY_STRETCH_X,
    velocityReferencePxS: Float = DockPhysicsDefaults.JELLY_VELOCITY_REFERENCE_PX_S
): JellyScale {
    if (velocityReferencePxS <= 0f || maxStretchX <= 0f) return JellyScale()
    val speedFactor = (abs(velocityX) / velocityReferencePxS).coerceIn(0f, 1.4f)
    // 减速/反向制动瞬间叠加少量惯性拉伸权重
    val brakeFactor = if (velocityX * accelerationX < 0f) {
        (abs(accelerationX) / (velocityReferencePxS * 8f)).coerceIn(0f, 0.35f)
    } else {
        0f
    }
    val combined = (speedFactor * 0.85f + brakeFactor).coerceIn(0f, 1f)
    // 平滑缓出曲线避免低速抖动、高速贴顶
    val eased = combined * (2f - combined)
    val scaleX = 1f + maxStretchX * eased
    val scaleY = 1f / scaleX
    return JellyScale(scaleX = scaleX, scaleY = scaleY)
}

/**
 * 计算手指越过底栏两端时的整根胶囊橡皮筋位移与形变。
 */
fun computePillStretch(
    rawOvershootPx: Float,
    pillWidthPx: Float,
    maxOvershootPx: Float,
    maxStretchX: Float = DockPhysicsDefaults.MAX_PILL_STRETCH_X
): PillStretch {
    if (rawOvershootPx == 0f || pillWidthPx <= 0f || maxOvershootPx <= 0f) {
        return PillStretch()
    }
    val damped = rubberBand(rawOvershootPx, maxOvershootPx)
    val ratio = (abs(damped) / maxOvershootPx).coerceIn(0f, 1f)
    val scaleX = 1f + maxStretchX * ratio
    val scaleY = 1f / (1f + maxStretchX * ratio * 0.45f)
    return PillStretch(
        translationX = damped * 0.45f,
        scaleX = scaleX,
        scaleY = scaleY
    )
}
