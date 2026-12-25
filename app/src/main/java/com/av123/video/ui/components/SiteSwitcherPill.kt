package com.av123.video.ui.components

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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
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
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** 站点切换胶囊文案：将主站旧短标 `123av` 统一展示为 `123` */
internal fun siteSwitcherLabel(site: JsoupSiteConfig): String {
    val raw = site.shortBadge.ifBlank { site.displayName.ifBlank { site.id } }
    return if (site.id == DEFAULT_SITE_ID && raw.equals("123av", ignoreCase = true)) {
        "123"
    } else {
        raw
    }
}

/**
 * 紧凑双站切换胶囊 `[123 | LTX]`，用于首页顶栏、分栏页与搜索页就地切站。
 * - 保持与 `SiteHorizontalPager` 的 [selectionFraction] 双向实时联动；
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
    hazeState: HazeState? = null
) {
    if (sites.size <= 1) return

    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val glassMode = LocalLiquidGlassMode.current
    val haptics = rememberAppHaptics()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val count = sites.size
    val selectedIndex = sites.indexOfFirst { it.id == activeSiteId }.coerceAtLeast(0)
    val clampedFraction = selectionFraction?.coerceIn(0f, (count - 1).coerceAtLeast(0).toFloat())

    val currentSites by rememberUpdatedState(sites)
    val currentSelectedIndex by rememberUpdatedState(selectedIndex)
    val currentOnSelectSite by rememberUpdatedState(onSelectSite)

    // 温和折射样式：浅色清透奶白、深色细腻暗玻，消除刺眼白边与灰蒙感
    val containerBase = if (isDark) {
        lerp(scheme.surfaceContainer, scheme.surfaceContainerHigh, 0.5f)
    } else {
        Color.White
    }
    val containerGlassBase = GlassStyle.regular.material3(containerColor = containerBase)
    val containerGlassStyle = remember(glassMode, scheme, isDark, containerBase, containerGlassBase) {
        containerGlassBase.then {
            backgroundColor(
                containerBase.copy(
                    alpha = if (glassMode == LiquidGlassMode.ULTRA) {
                        if (isDark) 0.50f else 0.72f
                    } else {
                        if (isDark) 0.64f else 0.82f
                    }
                )
            )
            fallbackColor(containerBase)
            tint(
                if (isDark) lerp(containerBase, scheme.primary, 0.04f).copy(alpha = 0.20f)
                else Color.White.copy(alpha = 0.40f)
            )
            optics {
                copy(
                    refractionStrength = if (glassMode == LiquidGlassMode.ULTRA) 0.22f else 0.14f,
                    refractionHeightFraction = 0.18f,
                    blurRadius = OpticalSizeValue.Fixed(if (glassMode == LiquidGlassMode.ULTRA) 12.dp else 9.dp)
                )
            }
            chromaticAberrationStrength(if (glassMode == LiquidGlassMode.ULTRA) 0.05f else 0f)
            chromaticAberrationMode(ChromaticAberrationMode.Simple)
            surfaceProfile(SurfaceProfile.Squircle)
            specularIntensity(if (isDark) 0.18f else 0.24f)
            rimHighlight(intensity = if (isDark) 0.14f else 0.22f, width = 0.7.dp, sides = 0.45f)
            edgeOutline(
                color = if (isDark) Color.White.copy(alpha = 0.06f)
                else Color.Black.copy(alpha = 0.04f),
                width = 0.5.dp,
                topAndBottomStrength = 0.3f
            )
            edgeShadow(if (isDark) Color.Black.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.02f))
            whitePoint(if (isDark) 0f else 0.08f)
            alpha(1f)
        }
    }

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
            surfaceProfile(SurfaceProfile.Squircle)
            specularIntensity(if (isDark) 0.36f else 0.46f)
            rimHighlight(intensity = if (isDark) 0.28f else 0.46f, width = 0.85.dp, sides = 0.6f)
            edgeOutline(
                color = if (isDark) Color.White.copy(alpha = 0.12f)
                else Color.White.copy(alpha = 0.38f),
                width = 0.55.dp,
                topAndBottomStrength = 0.4f
            )
            edgeShadow(Color.Black.copy(alpha = if (isDark) 0.34f else 0.14f))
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
    val slotWidthEstimatePx = with(density) { 48.dp.toPx() }
    val pillHeightPx = with(density) { 34.dp.toPx() }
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
    var lastHapticSlot by remember { mutableIntStateOf(selectedIndex) }

    // 非拖拽态：优先跟随外部 SiteHorizontalPager 的连续 selectionFraction，否则平滑动画至 activeSiteId
    LaunchedEffect(selectedIndex, clampedFraction, isDragging, layout.widthPx) {
        if (isDragging) return@LaunchedEffect
        val targetCenterX = if (clampedFraction != null) {
            val baseX = layout.slotCenterX(0)
            baseX + clampedFraction * layout.slotWidthPx
        } else {
            layout.slotCenterX(selectedIndex)
        }
        if (clampedFraction != null) {
            lensCenterX.snapTo(targetCenterX)
        } else {
            lensCenterX.animateTo(targetCenterX, travelSpring)
        }
        lastHapticSlot = selectedIndex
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

    val baseWidthPx = layout.slotWidthPx.coerceAtLeast(1f)
    val bounds = layout.lensBounds(
        centerX = lensCenterX.value.coerceIn(layout.minCenterX, layout.maxCenterX),
        baseWidthPx = baseWidthPx,
        baseVerticalPadPx = padPx,
        lift = lift.value,
        maxOutsetPx = maxOutsetPx
    )
    val halfW = (bounds.width * jellyScaleX.value) / 2f
    val halfH = (bounds.height * jellyScaleY.value) / 2f
    val visualLeft = bounds.centerX - halfW
    val visualTop = bounds.centerY - halfH
    val visualRight = bounds.centerX + halfW
    val visualBottom = bounds.centerY + halfH
    val visualWidthPx = (visualRight - visualLeft).coerceAtLeast(1f)
    val visualHeightPx = (visualBottom - visualTop).coerceAtLeast(1f)
    val lensCornerPx = visualHeightPx / 2f

    val lensPath = remember(visualLeft, visualTop, visualRight, visualBottom, lensCornerPx) {
        Path().apply {
            addRoundRect(
                RoundRect(
                    left = visualLeft,
                    top = visualTop,
                    right = visualRight,
                    bottom = visualBottom,
                    cornerRadius = CornerRadius(lensCornerPx, lensCornerPx)
                )
            )
        }
    }

    val pillStretch = computePillStretch(
        rawOvershootPx = pillOvershootPx.value,
        pillWidthPx = effectiveWidthPx,
        maxOvershootPx = rubberLimitPx,
        maxStretchX = 0.05f
    )

    val pillShape = RoundedCornerShape(50)
    val slotWidthDp = with(density) { (layout.slotWidthPx.coerceAtLeast(with(density) { 44.dp.toPx() })).toDp() }
    val fixedPillWidth = (slotWidthDp * count) + 6.dp
    // 按压抬起时外扩 4dp，外层 Box 不做 clip
    Box(
        modifier = modifier
            .height(34.dp)
            .width(fixedPillWidth)
            .onSizeChanged { measuredSize = it }
            .graphicsLayer {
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

        // 2. 选中滑块 / 抬起透明液态透镜
        val lensWidthDp = with(density) { visualWidthPx.toDp() }
        val lensHeightDp = with(density) { visualHeightPx.toDp() }
        val liftFraction = lift.value
        val lensModifier = Modifier
            .align(Alignment.TopStart)
            .offset { IntOffset(visualLeft.roundToInt(), visualTop.roundToInt()) }
            .width(lensWidthDp)
            .height(lensHeightDp)
            .shadow(
                elevation = lerp(1f, if (isDark) 10f else 8f, liftFraction).dp,
                shape = pillShape,
                ambientColor = Color.Black.copy(alpha = if (isDark) 0.38f else 0.16f),
                spotColor = Color.Black.copy(alpha = if (isDark) 0.45f else 0.20f)
            )
            .clip(pillShape)

        if (glassMode != LiquidGlassMode.NONE && hazeState != null) {
            Box(
                modifier = lensModifier
                    .hazeGlass(
                        input = HazeInput.Sources(hazeState),
                        style = liftedLensStyle
                    )
                    // 静止态保留高辨识度主题主色胶囊；按压抬起时透亮化为液态玻璃透镜
                    .background(
                        scheme.primary.copy(alpha = lerp(0.95f, 0.14f, liftFraction))
                    )
            )
        } else {
            Box(
                modifier = lensModifier
                    .background(
                        scheme.primary.copy(alpha = lerp(1f, if (isDark) 0.24f else 0.16f, liftFraction))
                    )
                    .then(
                        if (liftFraction > 0.05f) {
                            Modifier.border(
                                width = 0.75.dp,
                                color = scheme.primary.copy(alpha = 0.42f * liftFraction),
                                shape = pillShape
                            )
                        } else {
                            Modifier
                        }
                    )
            )
        }

        // 3. 双层裁剪文字：
        //    - 外层（透镜外）：onSurfaceVariant Medium
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 3.dp)
                .drawWithContent {
                    clipPath(path = lensPath, clipOp = ClipOp.Difference) {
                        this@drawWithContent.drawContent()
                    }
                }
        ) {
            SiteLabelsRow(
                sites = sites,
                activeSiteId = activeSiteId,
                tint = scheme.onSurfaceVariant,
                fontWeight = FontWeight.Medium,
                exposeSemantics = true,
                onAccessibleSelect = { id ->
                    haptics.tick()
                    onSelectSite(id)
                }
            )
        }

        //    - 内层（透镜内）：静止时 onPrimary Bold，抬起透明透镜时平滑过渡至 primary Bold 并微放大
        val activeTextColor = lerp(scheme.onPrimary, scheme.primary, liftFraction)
        val contentScale = lerp(1f, 1.08f, liftFraction)
        val pivotX = if (effectiveWidthPx > 0f) (bounds.centerX / effectiveWidthPx).coerceIn(0f, 1f) else 0.5f
        val pivotY = if (effectiveHeightPx > 0f) (bounds.centerY / effectiveHeightPx).coerceIn(0f, 1f) else 0.5f
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 3.dp)
                .drawWithContent {
                    clipPath(path = lensPath, clipOp = ClipOp.Intersect) {
                        this@drawWithContent.drawContent()
                    }
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(pivotX, pivotY)
                        scaleX = contentScale
                        scaleY = contentScale
                    }
            ) {
                SiteLabelsRow(
                    sites = sites,
                    activeSiteId = activeSiteId,
                    tint = activeTextColor,
                    fontWeight = FontWeight.Bold,
                    exposeSemantics = false,
                    onAccessibleSelect = null
                )
            }
        }
    }
}

@Composable
private fun SiteLabelsRow(
    sites: List<JsoupSiteConfig>,
    activeSiteId: String,
    tint: Color,
    fontWeight: FontWeight,
    exposeSemantics: Boolean,
    onAccessibleSelect: ((String) -> Unit)?
) {
    Row(modifier = Modifier.fillMaxSize()) {
        sites.forEach { site ->
            val isSelected = site.id == activeSiteId
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .then(
                        if (exposeSemantics) {
                            Modifier.semantics {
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
                Text(
                    text = siteSwitcherLabel(site),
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
