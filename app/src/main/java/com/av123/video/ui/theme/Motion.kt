package com.av123.video.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Color

/**
 * 全局动效 token：统一收口节奏、缓动曲线与弹簧预设，避免各页面各写一套参数。
 *
 * - 页面 push/pop：横滑 300ms、收尾 250ms
 * - 原地换内容（Tab、筛选、同一容器）：淡入淡出 220ms
 * - 浮层/气泡：160ms
 * - 按压：低回弹弹簧；颜色/尺寸形变：不回弹弹簧
 * - 布局让位 / 拖拽落位 / 数字滚动：独立弹簧预设
 */
object Motion {
    const val PAGE_ENTER_MS = 300
    const val PAGE_EXIT_MS = 250
    const val FADE_THROUGH_MS = 220
    /** 浮层/气泡：160ms；封面预览连续展开：320ms */
    const val OVERLAY_MS = 160
    const val PREVIEW_EXPAND_MS = 320

    /** 列表入场错峰步长（ms）与最大错峰项数（总错峰 <= 240ms） */
    const val STAGGER_STEP_MS = 28
    const val STAGGER_MAX_ITEMS = 6

    /** 低频主标题一次性轻入场（总时长 <= 320ms） */
    const val TITLE_ENTRANCE_MS = 280
    const val TITLE_ENTRANCE_STAGGER_MS = 40
    const val TITLE_ENTRANCE_MAX_TOTAL_MS = 320
    const val TITLE_ENTRANCE_OFFSET_DP = 10f

    /** 下拉刷新落定：只轻微压暗，不再闪黑 */
    const val REFRESH_MS = 240
    const val REFRESH_DIM = 0.6f

    /** 骨架扫光一个周期 */
    const val SKELETON_MS = 1200

    /** 快放双箭头的循环周期 */
    const val PULSE_MS = 700

    /** 减速曲线：Tab 横滑与微缩预览滑入 */
    val DecelerateEasing: CubicBezierEasing = CubicBezierEasing(0f, 0f, 0.2f, 1f)

    /** 强调减速：入场、展开、进度扫入 */
    val EmphasizedDecelerateEasing: CubicBezierEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

    /** 强调加速：退场、收起 */
    val EmphasizedAccelerateEasing: CubicBezierEasing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    /** 标准曲线：原地换内容 */
    val StandardEasing: CubicBezierEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** 过冲回弹：仅非弹簧场景（Canvas 重绘、颜色矩阵等）备用 */
    val OvershootEasing: CubicBezierEasing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)

    val PageEnter: TweenSpec<Float> = tween(PAGE_ENTER_MS, easing = FastOutSlowInEasing)
    val PageExit: TweenSpec<Float> = tween(PAGE_EXIT_MS, easing = FastOutSlowInEasing)
    val FadeThrough: TweenSpec<Float> = tween(FADE_THROUGH_MS, easing = FastOutSlowInEasing)
    val Overlay: TweenSpec<Float> = tween(OVERLAY_MS, easing = FastOutSlowInEasing)
    val PreviewExpand: TweenSpec<Float> = tween(PREVIEW_EXPAND_MS, easing = StandardEasing)
    /** 封面预览连续展开弹簧：轻快起步、柔和微弹落定，让从封面展开的轨迹清晰可辨 */
    val PreviewExpandSpring: SpringSpec<Float> = spring(dampingRatio = 0.74f, stiffness = 280f)
    val Refresh: TweenSpec<Float> = tween(REFRESH_MS, easing = FastOutSlowInEasing)
    val TitleEntrance: TweenSpec<Float> = tween(TITLE_ENTRANCE_MS, easing = EmphasizedDecelerateEasing)

    /** 按压反馈：轻微回弹、快速落定 */
    val PressSpring: SpringSpec<Float> = spring(dampingRatio = 0.85f, stiffness = 700f)

    /** 颜色/尺寸形变：不回弹 */
    val MorphSpring: SpringSpec<Float> = spring(dampingRatio = 0.9f, stiffness = 500f)
    val MorphColorSpring: SpringSpec<Color> = spring(dampingRatio = 0.9f, stiffness = 500f)

    /** 邻项让位与尺寸变化：近临界阻尼、干脆收尾 */
    val LayoutSpring: SpringSpec<Float> = spring(dampingRatio = 0.85f, stiffness = 500f)

    /** 拖拽松手落位：柔和回弹落定 */
    val SettleSpring: SpringSpec<Float> = spring(dampingRatio = 0.7f, stiffness = 420f)

    /** 数字滚轮与进度平滑：稳健收敛不抖动 */
    val NumberSpring: SpringSpec<Float> = spring(dampingRatio = 0.88f, stiffness = 420f)

    /** 站点横向翻页吸附：近临界阻尼、轻快跟手落定 */
    val SitePageSnap: SpringSpec<Float> = spring(dampingRatio = 0.92f, stiffness = 500f)

    /** 图标“弹一下”的反馈（收藏/关注）：保留一次明显回弹 */
    val PopSpring: SpringSpec<Float> = spring(
        dampingRatio = 0.55f,
        stiffness = 500f
    )

    /** 弹窗缩放/淡入弹簧 */
    val DialogEnterSpring: SpringSpec<Float> = spring(
        dampingRatio = 0.80f,
        stiffness = 380f
    )

    /** 下拉菜单液滴展开横向弹簧 */
    val MenuDropletScaleXSpring: SpringSpec<Float> = spring(
        dampingRatio = 0.72f,
        stiffness = 460f
    )

    /** 下拉菜单液滴展开纵向弹簧 */
    val MenuDropletScaleYSpring: SpringSpec<Float> = spring(
        dampingRatio = 0.76f,
        stiffness = 380f
    )

    /** 底部抽屉入场与拖拽回弹弹簧 */
    val SheetEnterSpring: SpringSpec<Float> = spring(
        dampingRatio = 0.86f,
        stiffness = 360f
    )

    /** 干脆无回弹收放弹簧（左滑删除行、裁剪辅助线显隐） */
    val SnappyNoBounceSpring: SpringSpec<Float> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
    )

    /** 裁剪双击/重置落定弹簧 */
    val CropSettleSpring: SpringSpec<Float> = spring(
        dampingRatio = 0.88f,
        stiffness = Spring.StiffnessMedium
    )

    /** 环形图按压/拖拽缩放反馈弹簧 */
    val DonutPressSpring: SpringSpec<Float> = spring(
        dampingRatio = 0.5f,
        stiffness = Spring.StiffnessMediumLow
    )

    /** 环形图拖拽松手惯性过冲收回弹簧 */
    val DonutRotationSettleSpring: SpringSpec<Float> = spring(
        dampingRatio = 0.42f,
        stiffness = Spring.StiffnessMediumLow
    )

    /** 环形图松手复位弹簧 */
    val DonutReleaseSpring: SpringSpec<Float> = spring(
        dampingRatio = 0.7f,
        stiffness = Spring.StiffnessMedium
    )

    fun <T> pageEnter(): TweenSpec<T> = tween(PAGE_ENTER_MS, easing = FastOutSlowInEasing)
    fun <T> pageExit(): TweenSpec<T> = tween(PAGE_EXIT_MS, easing = FastOutSlowInEasing)
    fun <T> fadeThrough(): TweenSpec<T> = tween(FADE_THROUGH_MS, easing = FastOutSlowInEasing)
    fun <T> overlay(): TweenSpec<T> = tween(OVERLAY_MS, easing = FastOutSlowInEasing)
    fun <T> morphSpring(): SpringSpec<T> = spring(dampingRatio = 0.9f, stiffness = 500f)
    fun <T> layoutSpring(): SpringSpec<T> = spring(dampingRatio = 0.85f, stiffness = 500f)
    fun <T> settleSpring(): SpringSpec<T> = spring(dampingRatio = 0.7f, stiffness = 420f)
    fun <T> numberSpring(): SpringSpec<T> = spring(dampingRatio = 0.88f, stiffness = 420f)

    /**
     * 将感知回弹度 [bounce]（-1..1）换算为 Compose 弹簧阻尼比 ζ，并做安全钳位保证恒为正且有限。
     * - `bounce == 0f` → `1f`（临界阻尼）
     * - `bounce > 0f` → `max(1 - bounce, 0.05)`（欠阻尼，回弹越强 ζ 越小）
     * - `bounce < 0f` → `1 / max(1 + bounce, 0.05)`（过阻尼，ζ > 1）
     */
    fun bounceToDampingRatio(bounce: Float): Float {
        if (bounce.isNaN()) return 1f
        val clamped = bounce.coerceIn(-1f, 1f)
        return if (clamped < 0f) {
            1f / (1f + clamped).coerceAtLeast(0.05f)
        } else {
            (1f - clamped).coerceAtLeast(0.05f)
        }
    }
}
