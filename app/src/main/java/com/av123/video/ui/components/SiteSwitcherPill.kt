package com.av123.video.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Shadow
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.prefs.LiquidGlassMode
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.ui.navigation.DockLayout
import com.av123.video.ui.navigation.DockPhysicsDefaults
import com.av123.video.ui.navigation.computeJellyScale
import com.av123.video.ui.navigation.computePillStretch
import com.av123.video.ui.navigation.projectFlingIndex
import com.av123.video.ui.theme.AppTypeScale
import com.av123.video.ui.theme.GlassStyles
import com.av123.video.ui.theme.LocalLiquidGlassMode
import com.av123.video.ui.util.rememberAppHaptics
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.glass.ChromaticAberrationMode
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.OpticalSizeValue
import dev.chrisbanes.haze.glass.SurfaceProfile
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.glass.material3.material3
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

/** 站点切换胶囊文案：将主站旧短标 `123av` 统一展示为 `123` */
internal fun siteSwitcherLabel(site: JsoupSiteConfig): String {
    val raw = site.shortBadge.ifBlank { site.displayName.ifBlank { site.id } }
    return if (site.id == DEFAULT_SITE_ID && raw.equals("123av", ignoreCase = true)) {
        "123"
    } else {
        raw
    }
}

/** 稳定化站点列表包装：避免不稳定 List 参数导致胶囊文字层在动画帧重组时无法跳过 */
@androidx.compose.runtime.Immutable
private class SwitcherSites(val items: List<JsoupSiteConfig>)

/**
 * 外部切站横滑（SiteHorizontalPager 的连续 selectionFraction）驱动抬起透镜的强度：
 * 停在整槽位时为 0，离开槽位后快速升到 1（透镜外扩并透明化），回弹到整槽位时平滑落回 0。
 */
internal fun switcherSwipeLift(selectionFraction: Float?): Float {
    if (selectionFraction == null) return 0f
    val deviation = abs(selectionFraction - kotlin.math.round(selectionFraction))
    return (deviation * 4f).coerceIn(0f, 1f)
}

/** 切站胶囊透镜几何（像素），在布局/绘制/图层阶段按动画状态实时计算，避免组合期逐帧读取 */
internal data class SwitcherLensGeometry(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val centerX: Float,
    val centerY: Float,
    val lift: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(1f)
    val height: Float get() = (bottom - top).coerceAtLeast(1f)
    val cornerRadius: Float get() = height / 2f
}

internal fun computeSwitcherLensGeometry(
    layout: DockLayout,
    centerX: Float,
    baseWidthPx: Float,
    baseVerticalPadPx: Float,
    lift: Float,
    maxOutsetPx: Float,
    jellyScaleX: Float,
    jellyScaleY: Float
): SwitcherLensGeometry {
    val clampedLift = lift.coerceIn(0f, 1f)
    val clampedCenterX = centerX.coerceIn(layout.minCenterX, layout.maxCenterX)
    val bounds = layout.lensBounds(
        centerX = clampedCenterX,
        baseWidthPx = baseWidthPx,
        baseVerticalPadPx = baseVerticalPadPx,
        lift = clampedLift,
        maxOutsetPx = maxOutsetPx
    )
    val halfW = (bounds.width * jellyScaleX) / 2f
    val halfH = (bounds.height * jellyScaleY) / 2f
    return SwitcherLensGeometry(
        left = bounds.centerX - halfW,
        top = bounds.centerY - halfH,
        right = bounds.centerX + halfW,
        bottom = bounds.centerY + halfH,
        centerX = bounds.centerX,
        centerY = bounds.centerY,
        lift = clampedLift
    )
}

/**
 * 紧凑双站切换胶囊 `[123 | LTX]`，用于首页顶栏、分栏页与搜索页就地切站。
 * - 保持与 `SiteHorizontalPager` 的 [selectionFraction] / [selectionFractionProvider] 双向实时联动；
 * - 优先使用 [selectionFractionProvider] 将连续切站进度推迟到 `snapshotFlow`/绘制/图层阶段读取，避免父页跟手横滑时逐帧重组；
 * - 增强液态玻璃交互：按压微膨并抬起透明透镜、拖拽切站、速度驱动果冻拉伸/压扁、两端橡皮筋回弹；
 * - 双层裁剪逐像素变色与字重变化；`ULTRA` 档采用温和折射参数确保小字清晰锐利。
 */
@Composable
fun SiteSwitcherPill(
    sites: List<JsoupSiteConfig>,
    activeSiteId: String,
    onSelectSite: (String) -> Unit,
    modifier: Modifier = Modifier,
    selectionFraction: Float? = null,
    hazeState: HazeState? = null,
    selectionFractionProvider: (() -> Float?)? = null
) {
    if (sites.size <= 1) return

    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val glassMode = LocalLiquidGlassMode.current
    val haptics = rememberAppHaptics()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val count = sites.size
    val maxFraction = (count - 1).coerceAtLeast(0).toFloat()
    val stableSites = remember(sites) { SwitcherSites(sites) }
    val selectedIndex = sites.indexOfFirst { it.id == activeSiteId }.coerceAtLeast(0)

    val currentSites by rememberUpdatedState(sites)
    val currentSelectedIndex by rememberUpdatedState(selectedIndex)
    val currentOnSelectSite by rememberUpdatedState(onSelectSite)
    val currentSelectionFraction by rememberUpdatedState(selectionFraction)
    val currentSelectionFractionProvider by rememberUpdatedState(selectionFractionProvider)

    // 与底栏 pillStyle 同源的液态玻璃容器样式（不降低原有透明度/折射/模糊/色散）
    val containerGlassStyle = GlassStyles.switcherPillStyle(mode = glassMode)

    val liftedLensBase = GlassStyle.clear.material3(containerColor = scheme.primaryContainer)
    val liftedLensStyle = remember(glassMode, scheme, isDark, liftedLensBase) {
        val tintBase = if (isDark) {
            lerp(scheme.surfaceContainerHighest, scheme.primaryContainer, 0.28f)
        } else {
            lerp(Color.White, scheme.primaryContainer, 0.22f)
        }
        liftedLensBase.then {
            backgroundColor(tintBase.copy(alpha = if (glassMode == LiquidGlassMode.ULTRA) 0.14f else 0.22f))
            fallbackColor(scheme.primaryContainer)
            tint(scheme.primary.copy(alpha = if (isDark) 0.12f else 0.08f))
            optics {
                copy(
                    refractionStrength = if (glassMode == LiquidGlassMode.ULTRA) 0.38f else 0.24f,
                    refractionHeightFraction = 0.26f,
                    blurRadius = OpticalSizeValue.Fixed(if (glassMode == LiquidGlassMode.ULTRA) 1.5.dp else 0.dp)
                )
            }
            chromaticAberrationStrength(if (glassMode == LiquidGlassMode.ULTRA) 0.10f else 0f)
            chromaticAberrationMode(ChromaticAberrationMode.Simple)
            surfaceProfile(SurfaceProfile.Circle)
            specularIntensity(if (isDark) 0.12f else 0.18f)
            rimHighlight(intensity = 0f, width = 0.dp, sides = 0f)
            edgeOutline(
                color = Color.Transparent,
                width = 0.dp,
                topAndBottomStrength = 0f
            )
            edgeShadow(Color.Transparent)
            whitePoint(if (isDark) 0.10f else 0.03f)
            alpha(1f)
        }
    }

    val pressSpring = remember {
        spring<Float>(
            dampingRatio = DockPhysicsDefaults.PRESS_DAMPING_RATIO,
            stiffness = DockPhysicsDefaults.PRESS_STIFFNESS
        )
    }
    val followSpring = remember {
        spring<Float>(
            dampingRatio = DockPhysicsDefaults.FOLLOW_DAMPING_RATIO,
            stiffness = DockPhysicsDefaults.FOLLOW_STIFFNESS
        )
    }
    val jellySpring = remember {
        spring<Float>(
            dampingRatio = DockPhysicsDefaults.JELLY_DAMPING_RATIO,
            stiffness = DockPhysicsDefaults.JELLY_STIFFNESS
        )
    }
    val travelSpring = remember {
        spring<Float>(
            dampingRatio = 0.88f,
            stiffness = Spring.StiffnessMedium
        )
    }

    val padPx = with(density) { 3.dp.toPx() }
    val slotWidthEstimatePx = with(density) { 43.dp.toPx() }
    val pillHeightPx = with(density) { 38.dp.toPx() }
    val maxOutsetPx = with(density) { 4.dp.toPx() }
    val rubberLimitPx = with(density) { 14.dp.toPx() }

    var measuredSize by remember { mutableStateOf(IntSize.Zero) }
    val effectiveWidthPx = if (measuredSize.width > 0) measuredSize.width.toFloat() else slotWidthEstimatePx * count + padPx * 2f
    val effectiveHeightPx = if (measuredSize.height > 0) measuredSize.height.toFloat() else pillHeightPx
    val layout = remember(count, effectiveWidthPx, effectiveHeightPx, padPx) {
        DockLayout(
            slotCount = count,
            widthPx = effectiveWidthPx,
            heightPx = effectiveHeightPx,
            horizontalPaddingPx = padPx
        )
    }

    val lensCenterX = remember { Animatable(layout.slotCenterX(selectedIndex)) }
    val lift = remember { Animatable(0f) }
    val pillScale = remember { Animatable(1f) }
    val jellyScaleX = remember { Animatable(1f) }
    val jellyScaleY = remember { Animatable(1f) }
    val pillOvershootPx = remember { Animatable(0f) }

    var isDragging by remember { mutableStateOf(false) }
    var isPressing by remember { mutableStateOf(false) }
    var lastHapticSlot by remember { mutableIntStateOf(selectedIndex) }
    val currentLayout by rememberUpdatedState(layout)
    val currentIsDragging by rememberUpdatedState(isDragging)
    val currentIsPressing by rememberUpdatedState(isPressing)

    fun readClampedFraction(): Float? {
        val raw = currentSelectionFractionProvider?.invoke() ?: currentSelectionFraction
        return raw?.coerceIn(0f, maxFraction)
    }

    // 非拖拽态：通过 snapshotFlow 监听外部 SiteHorizontalPager 的连续 selectionFraction，避免高频 key 重启协程
    LaunchedEffect(layout.slotCount, layout.widthPx, layout.horizontalPaddingPx) {
        snapshotFlow {
            Triple(readClampedFraction(), currentIsDragging, currentSelectedIndex)
        }.collectLatest { (fraction, dragging, targetIdx) ->
            if (dragging) return@collectLatest
            val curLayout = currentLayout
            val targetCenterX = if (fraction != null) {
                curLayout.slotCenterX(0) + fraction * curLayout.slotWidthPx
            } else {
                curLayout.slotCenterX(targetIdx)
            }
            if (fraction != null) {
                lensCenterX.snapTo(targetCenterX)
            } else {
                lensCenterX.animateTo(targetCenterX, travelSpring)
            }
            lastHapticSlot = targetIdx
        }
    }

    val pointerModifier = Modifier.pointerInput(layout.slotCount, layout.widthPx) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            val slop = viewConfiguration.touchSlop
            val downX = down.position.x
            var lastX = downX
            var dragged = false
            var lastVelocityX = 0f
            var lastTimeMs = down.uptimeMillis
            lastHapticSlot = currentSelectedIndex
            isPressing = true

            scope.launch { pillScale.animateTo(1.05f, pressSpring) }
            scope.launch {
                lift.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = 200,
                        easing = FastOutSlowInEasing
                    )
                )
            }

            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val pointer = event.changes.firstOrNull { it.id == down.id }
                    if (pointer == null || !pointer.pressed) break
                    pointer.consume()
                    lastX = pointer.position.x
                    tracker.addPosition(pointer.uptimeMillis, pointer.position)

                    if (!dragged && abs(pointer.position.x - downX) > slop) {
                        dragged = true
                        isDragging = true
                    }

                    if (dragged) {
                        val rawX = pointer.position.x
                        val clampedX = rawX.coerceIn(layout.minCenterX, layout.maxCenterX)
                        val overshoot = when {
                            rawX < layout.minCenterX -> rawX - layout.minCenterX
                            rawX > layout.maxCenterX -> rawX - layout.maxCenterX
                            else -> 0f
                        }

                        val velocity = tracker.calculateVelocity()
                        val dtSec = ((pointer.uptimeMillis - lastTimeMs).coerceAtLeast(1L)) / 1000f
                        val accelX = (velocity.x - lastVelocityX) / dtSec
                        lastVelocityX = velocity.x
                        lastTimeMs = pointer.uptimeMillis

                        val jelly = computeJellyScale(
                            velocityX = velocity.x,
                            accelerationX = accelX,
                            maxStretchX = 0.14f,
                            velocityReferencePxS = 1400f
                        )
                        scope.launch { lensCenterX.animateTo(clampedX, followSpring) }
                        scope.launch { jellyScaleX.animateTo(jelly.scaleX, followSpring) }
                        scope.launch { jellyScaleY.animateTo(jelly.scaleY, followSpring) }
                        scope.launch { pillOvershootPx.snapTo(overshoot) }

                        val hoverSlot = layout.indexAtX(clampedX)
                        if (hoverSlot != lastHapticSlot) {
                            lastHapticSlot = hoverSlot
                            haptics.tick()
                        }
                    }
                }
            } finally {
                val releaseVelX = tracker.calculateVelocity().x
                val targetSlot = if (dragged) {
                    projectFlingIndex(
                        currentX = lastX.coerceIn(layout.minCenterX, layout.maxCenterX),
                        velocityX = releaseVelX,
                        layout = layout,
                        predictionSeconds = 0.085f
                    )
                } else {
                    layout.indexAtX(downX)
                }

                isDragging = false
                isPressing = false
                val targetSite = currentSites.getOrNull(targetSlot)
                if (targetSite != null && targetSlot != currentSelectedIndex) {
                    if (!dragged) haptics.tick()
                    currentOnSelectSite(targetSite.id)
                }

                val targetX = layout.slotCenterX(targetSlot)
                scope.launch { lensCenterX.animateTo(targetX, travelSpring) }
                scope.launch {
                    lift.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = 220,
                            easing = FastOutSlowInEasing
                        )
                    )
                }
                scope.launch { pillScale.animateTo(1f, pressSpring) }
                scope.launch { jellyScaleX.animateTo(1f, jellySpring) }
                scope.launch { jellyScaleY.animateTo(1f, jellySpring) }
                scope.launch { pillOvershootPx.animateTo(0f, jellySpring) }
            }
        }
    }

    val baseLensWidthPx = layout.slotWidthPx.coerceAtLeast(1f)
    val baseLensHeightPx = (layout.heightPx - padPx * 2f).coerceAtLeast(1f)
    val outerLensPath = remember { Path() }
    val innerLensPath = remember { Path() }

    // 外部切站横滑（Pager selectionFraction 处于槽位之间）同样触发外扩透明透镜；仅在绘制/图层阶段读取
    fun computeEffectiveLift(): Float {
        val swipeLift = if (!currentIsDragging && !currentIsPressing) {
            switcherSwipeLift(readClampedFraction())
        } else {
            0f
        }
        return maxOf(lift.value, swipeLift)
    }

    fun computeLensGeometry(): SwitcherLensGeometry = computeSwitcherLensGeometry(
        layout = currentLayout,
        centerX = lensCenterX.value,
        baseWidthPx = baseLensWidthPx,
        baseVerticalPadPx = padPx,
        lift = computeEffectiveLift(),
        maxOutsetPx = maxOutsetPx,
        jellyScaleX = jellyScaleX.value,
        jellyScaleY = jellyScaleY.value
    )

    val pillShape = remember { RoundedCornerShape(50) }
    val slotWidthDp = with(density) { (layout.slotWidthPx.coerceAtLeast(with(density) { 43.dp.toPx() })).toDp() }
    val fixedPillWidth = (slotWidthDp * count) + 6.dp
    // 按压抬起时外扩 4dp，外层 Box 不做 clip
    Box(
        modifier = modifier
            .height(38.dp)
            .width(fixedPillWidth)
            .onSizeChanged { measuredSize = it }
            .graphicsLayer {
                val pillStretch = computePillStretch(
                    rawOvershootPx = pillOvershootPx.value,
                    pillWidthPx = effectiveWidthPx,
                    maxOvershootPx = rubberLimitPx,
                    maxStretchX = 0.05f
                )
                scaleX = pillScale.value * pillStretch.scaleX
                scaleY = pillScale.value * pillStretch.scaleY
                translationX = pillStretch.translationX
            }
            .then(pointerModifier),
        contentAlignment = Alignment.Center
    ) {
        // 1. 底部胶囊轨道
        if (glassMode != LiquidGlassMode.NONE && hazeState != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .shadow(
                        elevation = if (isDark) 4.dp else 3.dp,
                        shape = pillShape,
                        ambientColor = Color.Black.copy(alpha = if (isDark) 0.28f else 0.10f),
                        spotColor = Color.Black.copy(alpha = if (isDark) 0.28f else 0.10f)
                    )
                    .clip(pillShape)
                    .hazeGlass(
                        input = HazeInput.Sources(hazeState),
                        style = containerGlassStyle
                    )
            )
        } else {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .border(
                        width = 0.55.dp,
                        color = scheme.outlineVariant.copy(alpha = if (isDark) 0.34f else 0.28f),
                        shape = pillShape
                    ),
                shape = pillShape,
                color = scheme.surfaceContainerHigh
            ) {}
        }

        // 2. 选中滑块 / 抬起透明液态透镜：固定基准尺寸，位移/缩放/阴影全部在 graphicsLayer 完成，避免每帧重新 measure/layout
        val baseLensWidthDp = with(density) { baseLensWidthPx.toDp() }
        val baseLensHeightDp = with(density) { baseLensHeightPx.toDp() }
        val lensModifier = Modifier
            .align(Alignment.TopStart)
            .width(baseLensWidthDp)
            .height(baseLensHeightDp)
            .graphicsLayer {
                val g = computeLensGeometry()
                translationX = g.centerX - baseLensWidthPx / 2f
                translationY = g.centerY - baseLensHeightPx / 2f
                scaleX = (g.width / baseLensWidthPx).coerceAtLeast(0.01f)
                scaleY = (g.height / baseLensHeightPx).coerceAtLeast(0.01f)
                shadowElevation = if (glassMode == LiquidGlassMode.NONE) {
                    0f
                } else {
                    lerp(1f, if (isDark) 10f else 8f, g.lift).dp.toPx()
                }
                shape = pillShape
                clip = true
                ambientShadowColor = Color.Black.copy(alpha = if (isDark) 0.38f else 0.16f)
                spotShadowColor = Color.Black.copy(alpha = if (isDark) 0.45f else 0.20f)
            }

        if (glassMode != LiquidGlassMode.NONE && hazeState != null) {
            Box(
                modifier = lensModifier
                    .hazeGlass(
                        input = HazeInput.Sources(hazeState),
                        style = liftedLensStyle
                    )
                    // 静止态为玻璃感主题胶囊（primaryContainer，与底栏静态指示器同源配色）；
                    // 按压/拖动时在绘制阶段淡出底色，过渡为透明液态透镜
                    .drawBehind {
                        drawRect(
                            color = scheme.primaryContainer.copy(
                                alpha = lerp(
                                    if (isDark) 0.62f else 0.78f,
                                    if (isDark) 0.08f else 0.20f,
                                    computeEffectiveLift()
                                )
                            )
                        )
                    }
            )
        } else {
            Box(
                modifier = lensModifier.drawBehind {
                    // NONE 档保持纯实色 primaryContainer，按压/拖动也不降透明度发虚，彻底消除残留玻璃感
                    drawRect(color = scheme.primaryContainer)
                }
            )
        }

        // 3. 双层裁剪文字：
        //    - 外层（透镜外）：onSurface Medium + 玻璃态极轻文字投影（NONE 档去除投影保持纯实色观感）
        val labelShadowBlurPx = with(density) { (if (isDark) 3.5.dp else 3.dp).toPx() }
        val shadowOffsetYPx = with(density) { 0.5.dp.toPx() }
        val outerShadow = remember(glassMode, isDark, labelShadowBlurPx, shadowOffsetYPx) {
            if (glassMode == LiquidGlassMode.NONE) {
                null
            } else {
                Shadow(
                    color = Color.Black.copy(alpha = if (isDark) 0.45f else 0.24f),
                    offset = Offset(0f, shadowOffsetYPx),
                    blurRadius = labelShadowBlurPx
                )
            }
        }
        val liftedInnerShadow = remember(glassMode, isDark, labelShadowBlurPx, shadowOffsetYPx) {
            if (glassMode == LiquidGlassMode.NONE) {
                null
            } else {
                Shadow(
                    color = Color.Black.copy(alpha = if (isDark) 0.50f else 0.30f),
                    offset = Offset(0f, shadowOffsetYPx),
                    blurRadius = labelShadowBlurPx
                )
            }
        }
        // drawWithContent 置于 horizontal padding 之前，使裁剪路径与外层胶囊/透镜坐标系精确对齐
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    val g = computeLensGeometry()
                    outerLensPath.reset()
                    outerLensPath.addRoundRect(
                        RoundRect(
                            left = g.left,
                            top = g.top,
                            right = g.right,
                            bottom = g.bottom,
                            cornerRadius = CornerRadius(g.cornerRadius, g.cornerRadius)
                        )
                    )
                    clipPath(path = outerLensPath, clipOp = ClipOp.Difference) {
                        this@drawWithContent.drawContent()
                    }
                }
                .padding(horizontal = 3.dp)
        ) {
            SiteLabelsRow(
                sites = stableSites,
                activeSiteId = activeSiteId,
                tint = scheme.onSurface,
                fontWeight = FontWeight.Medium,
                textShadow = outerShadow,
                exposeSemantics = true,
                onAccessibleSelect = { id ->
                    haptics.tick()
                    onSelectSite(id)
                }
            )
        }

        //    - 内层（透镜内）：静止时 primary Bold，抬起透明透镜时过渡为高对比 onSurface Bold
        //      + 随 lift 渐显的轻投影（双层 graphicsLayer alpha 交叉渐变，避免每帧重组文字行）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    val g = computeLensGeometry()
                    innerLensPath.reset()
                    innerLensPath.addRoundRect(
                        RoundRect(
                            left = g.left,
                            top = g.top,
                            right = g.right,
                            bottom = g.bottom,
                            cornerRadius = CornerRadius(g.cornerRadius, g.cornerRadius)
                        )
                    )
                    clipPath(path = innerLensPath, clipOp = ClipOp.Intersect) {
                        this@drawWithContent.drawContent()
                    }
                }
                .padding(horizontal = 3.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val g = computeLensGeometry()
                        val contentScale = lerp(1f, 1.08f, g.lift)
                        val pivotX = if (effectiveWidthPx > 0f) (g.centerX / effectiveWidthPx).coerceIn(0f, 1f) else 0.5f
                        val pivotY = if (effectiveHeightPx > 0f) (g.centerY / effectiveHeightPx).coerceIn(0f, 1f) else 0.5f
                        transformOrigin = TransformOrigin(pivotX, pivotY)
                        scaleX = contentScale
                        scaleY = contentScale
                    }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = if (glassMode == LiquidGlassMode.NONE) 1f else 1f - computeEffectiveLift()
                        }
                ) {
                    SiteLabelsRow(
                        sites = stableSites,
                        activeSiteId = activeSiteId,
                        tint = scheme.primary,
                        fontWeight = FontWeight.Bold,
                        textShadow = null,
                        exposeSemantics = false,
                        onAccessibleSelect = null
                    )
                }
                if (glassMode != LiquidGlassMode.NONE) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = computeEffectiveLift() }
                    ) {
                        SiteLabelsRow(
                            sites = stableSites,
                            activeSiteId = activeSiteId,
                            tint = scheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            textShadow = liftedInnerShadow,
                            exposeSemantics = false,
                            onAccessibleSelect = null
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SiteLabelsRow(
    sites: SwitcherSites,
    activeSiteId: String,
    tint: Color,
    fontWeight: FontWeight,
    textShadow: Shadow?,
    exposeSemantics: Boolean,
    onAccessibleSelect: ((String) -> Unit)?
) {
    Row(modifier = Modifier.fillMaxSize()) {
        sites.items.forEach { site ->
            val isSelected = site.id == activeSiteId
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .then(
                        if (exposeSemantics) {
                            Modifier.semantics {
                                contentDescription = siteSwitcherLabel(site)
                                role = Role.Tab
                                selected = isSelected
                                if (onAccessibleSelect != null && !isSelected) {
                                    onClick {
                                        onAccessibleSelect(site.id)
                                        true
                                    }
                                }
                            }
                        } else {
                            Modifier
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (siteSwitcherHasVectorIcon(site.id)) {
                    SiteSwitcherIcon(
                        siteId = site.id,
                        tint = tint,
                        shadowColor = textShadow?.color
                    )
                } else {
                    Text(
                        text = siteSwitcherLabel(site),
                        style = LocalTextStyle.current.copy(shadow = textShadow),
                        color = tint,
                        fontSize = AppTypeScale.Caption,
                        fontWeight = fontWeight,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
