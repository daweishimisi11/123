package com.av123.video.ui.navigation

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.av123.video.data.prefs.LiquidGlassMode
import com.av123.video.ui.theme.GlassStyles
import com.av123.video.ui.theme.LocalLiquidGlassMode
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.rememberAppHaptics
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.glass.hazeGlass
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 悬浮液态玻璃底栏（1:1 复刻 FlClash NavigationDock 视觉与手感）：
 * - 按下即膨（k=311, ζ=0.593）+ 指尖径向光晕 + 指示器抬升为外扩 8dp 透明液态透镜；
 * - 拖拽越过 touchSlop 后紧跟手指移动（k=1024, ζ=0.9），跨槽位震动，松手按 100ms 速度惯性预测切换；
 * - 速度/制动驱动果冻拉伸与压扁（最高 +20%），越过两端触发整根胶囊橡皮筋拉伸；
 * - 双层裁剪逐像素变色与放大：外层 `onSurfaceVariant` 排除透镜区域，内层裁剪进透镜并按 `1.16×` 放大着 `primary` 色。
 */
@Composable
internal fun FloatingGlassDock(
    destinations: List<TopLevelDestination>,
    currentRoute: String?,
    hazeState: HazeState?,
    barWidth: Dp,
    barHeight: Dp,
    modifier: Modifier = Modifier,
    onDestinationClick: (destination: TopLevelDestination, isReselect: Boolean) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val glassMode = LocalLiquidGlassMode.current
    val pillGlassStyle = GlassStyles.pillStyle(mode = glassMode)
    val lensGlassStyle = GlassStyles.lensStyle(mode = glassMode)
    val lensContentGlassStyle = GlassStyles.lensContentStyle(mode = glassMode)
    val haptics = rememberAppHaptics()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val tabCount = destinations.size.coerceAtLeast(1)
    val selectedIndex = destinations.indexOfFirst { it.route == currentRoute }.coerceAtLeast(0)
    val currentDestinations by rememberUpdatedState(destinations)
    val currentSelectedIndex by rememberUpdatedState(selectedIndex)
    val currentOnClick by rememberUpdatedState(onDestinationClick)

    val pillCorner = barHeight / 2
    val pillShape = RoundedCornerShape(pillCorner)
    val baseVerticalPadPx = with(density) { 4.dp.toPx() }
    val maxOutsetPx = with(density) { DockPhysicsDefaults.LENS_OUTSET_DP.dp.toPx() }
    val insetPx = with(density) { DockPhysicsDefaults.INDICATOR_HORIZONTAL_INSET_DP.dp.toPx() }
    val minIndWidthPx = with(density) { DockPhysicsDefaults.INDICATOR_MIN_WIDTH_DP.dp.toPx() }
    val maxIndWidthPx = with(density) { DockPhysicsDefaults.INDICATOR_MAX_WIDTH_DP.dp.toPx() }
    val rubberLimitPx = with(density) { DockPhysicsDefaults.RUBBER_BAND_LIMIT_DP.dp.toPx() }

    val widthPx = with(density) { barWidth.toPx() }
    val heightPx = with(density) { barHeight.toPx() }
    val layout = remember(tabCount, widthPx, heightPx) {
        DockLayout(slotCount = tabCount, widthPx = widthPx, heightPx = heightPx)
    }
    val baseIndicatorWidthPx = remember(layout, insetPx, minIndWidthPx, maxIndWidthPx) {
        layout.indicatorWidthPx(insetPx, minIndWidthPx, maxIndWidthPx)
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
            dampingRatio = (1f - DockPhysicsDefaults.TRAVEL_BOUNCE).coerceIn(0.6f, 1f),
            stiffness = Spring.StiffnessMediumLow
        )
    }

    val lensCenterX = remember { Animatable(layout.slotCenterX(selectedIndex)) }
    val lift = remember { Animatable(0f) }
    val pillScale = remember { Animatable(1f) }
    val jellyScaleX = remember { Animatable(1f) }
    val jellyScaleY = remember { Animatable(1f) }
    val pillOvershootPx = remember { Animatable(0f) }

    var isPressed by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var fingerPosition by remember { mutableStateOf(Offset.Zero) }
    var lastHapticSlot by remember { mutableIntStateOf(selectedIndex) }
    var prevLayoutWidth by remember { mutableFloatStateOf(widthPx) }
    var liftJob by remember { mutableStateOf<Job?>(null) }

    // 触发一次“抬升外扩 → 停留滑移 → 平滑落回”的液态透镜脉冲（点击切页 / 外部路由切换复用）
    fun triggerLiftPulse(peakLift: Float = 1f, holdMs: Long = 130L) {
        liftJob?.cancel()
        liftJob = scope.launch {
            lift.animateTo(
                targetValue = peakLift,
                animationSpec = tween(
                    durationMillis = 150,
                    easing = FastOutSlowInEasing
                )
            )
            if (holdMs > 0L) delay(holdMs)
            lift.animateTo(
                targetValue = 0f,
                animationSpec = tween(
                    durationMillis = 240,
                    easing = FastOutSlowInEasing
                )
            )
        }
    }

    // 外部路由变化或槽位宽度变化时平滑驱动指示器到目标槽位
    LaunchedEffect(selectedIndex, layout.widthPx, layout.slotCount) {
        val targetX = layout.slotCenterX(selectedIndex)
        if (!isDragging) {
            if (prevLayoutWidth == 0f || abs(prevLayoutWidth - layout.widthPx) > 1f) {
                lensCenterX.snapTo(targetX)
            } else if (abs(lensCenterX.value - targetX) > 2f) {
                if (!isPressed) {
                    triggerLiftPulse(peakLift = 1f, holdMs = 130L)
                }
                lensCenterX.animateTo(targetX, travelSpring)
            } else {
                lensCenterX.snapTo(targetX)
            }
        }
        prevLayoutWidth = layout.widthPx
        lastHapticSlot = selectedIndex
    }

    val currentLensBounds = layout.lensBounds(
        centerX = lensCenterX.value,
        baseWidthPx = baseIndicatorWidthPx,
        baseVerticalPadPx = baseVerticalPadPx,
        lift = lift.value,
        maxOutsetPx = maxOutsetPx
    )

    // 拉伸后的透镜绘制矩形（围绕中心应用果冻形变）
    val stretchedHalfW = (currentLensBounds.width * jellyScaleX.value) / 2f
    val stretchedHalfH = (currentLensBounds.height * jellyScaleY.value) / 2f
    val visualLensLeft = currentLensBounds.centerX - stretchedHalfW
    val visualLensTop = currentLensBounds.centerY - stretchedHalfH
    val visualLensRight = currentLensBounds.centerX + stretchedHalfW
    val visualLensBottom = currentLensBounds.centerY + stretchedHalfH
    val visualLensWidthPx = (visualLensRight - visualLensLeft).coerceAtLeast(1f)
    val visualLensHeightPx = (visualLensBottom - visualLensTop).coerceAtLeast(1f)
    val visualLensCornerPx = visualLensHeightPx / 2f

    val lensPath = remember(
        visualLensLeft,
        visualLensTop,
        visualLensRight,
        visualLensBottom,
        visualLensCornerPx
    ) {
        Path().apply {
            addRoundRect(
                RoundRect(
                    left = visualLensLeft,
                    top = visualLensTop,
                    right = visualLensRight,
                    bottom = visualLensBottom,
                    cornerRadius = CornerRadius(visualLensCornerPx, visualLensCornerPx)
                )
            )
        }
    }

    val pillStretch = computePillStretch(
        rawOvershootPx = pillOvershootPx.value,
        pillWidthPx = widthPx,
        maxOvershootPx = rubberLimitPx
    )

    val pointerModifier = Modifier.pointerInput(layout.slotCount, layout.widthPx) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val velocityTracker = VelocityTracker()
            velocityTracker.addPosition(down.uptimeMillis, down.position)
            val slop = viewConfiguration.touchSlop
            val downX = down.position.x
            var dragged = false
            var lastVelocityX = 0f
            var lastVelocityTimeMs = down.uptimeMillis
            lastHapticSlot = currentSelectedIndex

            isPressed = true
            isDragging = false
            fingerPosition = down.position

            scope.launch {
                pillScale.animateTo(DockPhysicsDefaults.PILL_PRESSED_SCALE, pressSpring)
            }
            liftJob?.cancel()
            liftJob = scope.launch {
                lift.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = DockPhysicsDefaults.LIFT_DURATION_MS,
                        easing = FastOutSlowInEasing
                    )
                )
            }

            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val pointer = event.changes.firstOrNull { it.id == down.id }
                    if (pointer == null || !pointer.pressed) {
                        break
                    }
                    pointer.consume()
                    fingerPosition = pointer.position
                    velocityTracker.addPosition(pointer.uptimeMillis, pointer.position)

                    if (!dragged && abs(pointer.position.x - downX) > slop) {
                        dragged = true
                        isDragging = true
                    }

                    if (dragged) {
                        val rawX = pointer.position.x
                        val clampedCenterX = rawX.coerceIn(layout.minCenterX, layout.maxCenterX)
                        val overshoot = when {
                            rawX < layout.minCenterX -> rawX - layout.minCenterX
                            rawX > layout.maxCenterX -> rawX - layout.maxCenterX
                            else -> 0f
                        }

                        val velocity = velocityTracker.calculateVelocity()
                        val dtSec = ((pointer.uptimeMillis - lastVelocityTimeMs).coerceAtLeast(1L)) / 1000f
                        val accelerationX = (velocity.x - lastVelocityX) / dtSec
                        lastVelocityX = velocity.x
                        lastVelocityTimeMs = pointer.uptimeMillis

                        val jelly = computeJellyScale(velocity.x, accelerationX)
                        scope.launch {
                            lensCenterX.animateTo(clampedCenterX, followSpring)
                        }
                        scope.launch {
                            jellyScaleX.animateTo(jelly.scaleX, followSpring)
                        }
                        scope.launch {
                            jellyScaleY.animateTo(jelly.scaleY, followSpring)
                        }
                        scope.launch {
                            pillOvershootPx.snapTo(overshoot)
                        }

                        val hoverSlot = layout.indexAtX(clampedCenterX)
                        if (hoverSlot != lastHapticSlot) {
                            lastHapticSlot = hoverSlot
                            haptics.tick()
                        }
                    }
                }
            } finally {
                val releaseVelocityX = velocityTracker.calculateVelocity().x
                val targetSlot = if (dragged) {
                    val clampedX = fingerPosition.x.coerceIn(layout.minCenterX, layout.maxCenterX)
                    projectFlingIndex(
                        currentX = clampedX,
                        velocityX = releaseVelocityX,
                        layout = layout
                    )
                } else {
                    layout.indexAtX(downX)
                }

                isPressed = false
                isDragging = false

                val dest = currentDestinations.getOrNull(targetSlot)
                val isReselect = targetSlot == currentSelectedIndex
                if (dest != null) {
                    if (!dragged || isReselect) {
                        haptics.tick()
                    }
                    currentOnClick(dest, isReselect)
                }

                val targetX = layout.slotCenterX(targetSlot)
                scope.launch { lensCenterX.animateTo(targetX, travelSpring) }
                if (!dragged && !isReselect) {
                    // 短按切换 Tab：保持一次完整的液态透镜外扩→滑移→落回动效，对齐 FlClash 手感
                    triggerLiftPulse(peakLift = 1f, holdMs = 150L)
                } else if (!dragged && isReselect) {
                    triggerLiftPulse(peakLift = 0.6f, holdMs = 60L)
                } else {
                    liftJob?.cancel()
                    liftJob = scope.launch {
                        lift.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(
                                durationMillis = DockPhysicsDefaults.LIFT_DURATION_MS,
                                easing = FastOutSlowInEasing
                            )
                        )
                    }
                }
                scope.launch { pillScale.animateTo(1f, pressSpring) }
                scope.launch { jellyScaleX.animateTo(1f, jellySpring) }
                scope.launch { jellyScaleY.animateTo(1f, jellySpring) }
                scope.launch { pillOvershootPx.animateTo(0f, jellySpring) }
            }
        }
    }

    // 允许透镜在抬升时超出胶囊上下 8dp，因此外层 Box 不做 clip
    Box(
        modifier = modifier
            .width(barWidth)
            .height(barHeight)
            .graphicsLayer {
                scaleX = pillScale.value * pillStretch.scaleX
                scaleY = pillScale.value * pillStretch.scaleY
                translationX = pillStretch.translationX
            }
            .then(pointerModifier),
        contentAlignment = Alignment.Center
    ) {
        // 1. 外层悬浮胶囊本体（ULTRA/STANDARD 使用 hazeGlass，NONE 回退实色 Surface）
        val capsuleShadowAlpha = if (isDark) 0.34f else 0.06f
        val glassCapsuleModifier = Modifier
            .fillMaxSize()
            .shadow(
                elevation = if (isDark) 10.dp else 8.dp,
                shape = pillShape,
                ambientColor = Color.Black.copy(alpha = capsuleShadowAlpha),
                spotColor = Color.Black.copy(alpha = capsuleShadowAlpha)
            )
            .clip(pillShape)

        if (glassMode != LiquidGlassMode.NONE && hazeState != null) {
            Box(
                modifier = glassCapsuleModifier.hazeGlass(
                    input = HazeInput.Sources(hazeState),
                    style = pillGlassStyle
                )
            )
        } else {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .border(
                        width = 0.5.dp,
                        color = scheme.outlineVariant.copy(alpha = if (isDark) 0.18f else 0.22f),
                        shape = pillShape
                    ),
                shape = pillShape,
                color = scheme.surfaceContainerHigh,
                shadowElevation = if (isDark) 6.dp else 8.dp
            ) {}
        }

        // 指尖径向高光（仅按下/拖拽期间激活，不引发静止帧重绘）
        val glowAlpha = lift.value
        if (glowAlpha > 0.01f) {
            val glowColor = if (isDark) Color.White else scheme.primary
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(pillShape)
                    .drawBehind {
                        val radius = size.height * 1.1f
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    glowColor.copy(alpha = (if (isDark) 0.18f else 0.14f) * glowAlpha),
                                    Color.Transparent
                                ),
                                center = fingerPosition,
                                radius = radius
                            ),
                            radius = radius,
                            center = fingerPosition
                        )
                    }
            )
        }

        // 2. 选中项指示器 / 抬升透明液态透镜：
        //    - 静止态渲染为圆润丝滑的半透明主题色胶囊，避免 hazeGlass 描边在宽胶囊上产生棱角切面；
        //    - 抬升/点击切页/拖拽期间平滑淡入透明液态折射透镜（四边外扩 8dp + 柔阴影）。
        val visualLensWidthDp = with(density) { visualLensWidthPx.toDp() }
        val visualLensHeightDp = with(density) { visualLensHeightPx.toDp() }
        val lensShape = RoundedCornerShape(percent = 50)
        val lensLiftFraction = lift.value
        val lensShadowElevation = lerp(0f, if (isDark) 12f else 10f, lensLiftFraction).dp

        Box(modifier = Modifier.fillMaxSize()) {
            val lensBoxModifier = Modifier
                .offset {
                    IntOffset(
                        x = visualLensLeft.roundToInt(),
                        y = visualLensTop.roundToInt()
                    )
                }
                .width(visualLensWidthDp)
                .height(visualLensHeightDp)
                .shadow(
                    elevation = lensShadowElevation,
                    shape = lensShape,
                    ambientColor = Color.Black.copy(alpha = if (isDark) 0.36f else 0.14f),
                    spotColor = Color.Black.copy(alpha = if (isDark) 0.44f else 0.18f)
                )
                .clip(lensShape)

            // 静止态丝滑圆润底色胶囊，抬升时柔和退去化为通透透镜
            Box(
                modifier = lensBoxModifier.background(
                    scheme.primaryContainer.copy(
                        alpha = lerp(
                            if (isDark) 0.62f else 0.78f,
                            if (glassMode == LiquidGlassMode.NONE) 0.72f else 0.08f,
                            lensLiftFraction
                        )
                    )
                )
            )

            // 仅抬升/滑动期间叠入液态玻璃折射透镜层
            if (glassMode != LiquidGlassMode.NONE && hazeState != null && lensLiftFraction > 0.02f) {
                Box(
                    modifier = lensBoxModifier
                        .graphicsLayer { alpha = lensLiftFraction }
                        .hazeGlass(
                            input = HazeInput.Sources(hazeState),
                            style = lensGlassStyle
                        )
                )
            }
        }

        // 3. 双层裁剪逐像素变色与放大：
        //    - 外层（outside）：排除透镜路径，全部使用 onSurface，并加极轻文字投影提升可读性
        //      （不改动玻璃本体参数，保留 ULTRA 穿透观感）
        val labelShadowBlurPx = with(density) { (if (isDark) 3.5.dp else 3.dp).toPx() }
        val unselectedLabelShadow = Shadow(
            color = Color.Black.copy(alpha = if (isDark) 0.45f else 0.24f),
            offset = Offset(0f, with(density) { 0.5.dp.toPx() }),
            blurRadius = labelShadowBlurPx
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    clipPath(path = lensPath, clipOp = ClipOp.Difference) {
                        this@drawWithContent.drawContent()
                    }
                }
        ) {
            DockItemsRow(
                destinations = destinations,
                currentRoute = currentRoute,
                tint = scheme.onSurface,
                boldWhenSelected = false,
                labelShadow = unselectedLabelShadow,
                exposeSemantics = true,
                onAccessibleClick = { dest ->
                    haptics.tick()
                    onDestinationClick(dest, currentRoute == dest.route)
                }
            )
        }

        //    - 内层（inside）：裁剪进透镜路径，全部使用 primary 色并随 lift 放大至 1.16×
        val contentScale = lerp(1f, DockPhysicsDefaults.LENS_SCALE_FACTOR, lift.value)
        val pivotX = if (widthPx > 0f) (currentLensBounds.centerX / widthPx).coerceIn(0f, 1f) else 0.5f
        val pivotY = if (heightPx > 0f) (currentLensBounds.centerY / heightPx).coerceIn(0f, 1f) else 0.5f

        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    clipPath(path = lensPath, clipOp = ClipOp.Intersect) {
                        this@drawWithContent.drawContent()
                    }
                }
        ) {
            // ULTRA 档透镜内部的微折射玻璃层：保持在透镜裁剪内，但绘制在图标/文字下方，
            // 避免把采样画面盖在文字上冲淡对比度；全部光学参数保持不变。
            if (glassMode == LiquidGlassMode.ULTRA && hazeState != null && lensLiftFraction > 0.05f) {
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                x = visualLensLeft.roundToInt(),
                                y = visualLensTop.roundToInt()
                            )
                        }
                        .width(visualLensWidthDp)
                        .height(visualLensHeightDp)
                        .clip(lensShape)
                        .graphicsLayer { alpha = lensLiftFraction * 0.65f }
                        .hazeGlass(
                            input = HazeInput.Sources(hazeState),
                            style = lensContentGlassStyle
                        )
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(pivotX, pivotY)
                        scaleX = contentScale
                        scaleY = contentScale
                    }
            ) {
                DockItemsRow(
                    destinations = destinations,
                    currentRoute = currentRoute,
                    tint = scheme.primary,
                    boldWhenSelected = true,
                    exposeSemantics = false,
                    onAccessibleClick = null
                )
            }
        }
    }
}

@Composable
private fun DockItemsRow(
    destinations: List<TopLevelDestination>,
    currentRoute: String?,
    tint: Color,
    boldWhenSelected: Boolean,
    labelShadow: Shadow? = null,
    exposeSemantics: Boolean,
    onAccessibleClick: ((TopLevelDestination) -> Unit)?
) {
    Row(modifier = Modifier.fillMaxSize()) {
        destinations.forEach { destination ->
            val isSelected = currentRoute == destination.route
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = 4.dp, vertical = 6.dp)
                    .then(
                        if (exposeSemantics) {
                            Modifier.semantics {
                                role = Role.Tab
                                selected = isSelected
                                if (onAccessibleClick != null) {
                                    onClick {
                                        onAccessibleClick(destination)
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
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Crossfade(
                        targetState = isSelected,
                        animationSpec = Motion.FadeThrough,
                        label = "dockIcon"
                    ) { active ->
                        Icon(
                            imageVector = if (active) {
                                destination.selectedIcon
                            } else {
                                destination.unselectedIcon
                            },
                            contentDescription = if (exposeSemantics) {
                                stringResource(destination.labelRes)
                            } else {
                                null
                            },
                            tint = tint,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(destination.labelRes),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (boldWhenSelected || isSelected) {
                                FontWeight.SemiBold
                            } else {
                                FontWeight.Medium
                            },
                            shadow = labelShadow
                        ),
                        color = tint,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
