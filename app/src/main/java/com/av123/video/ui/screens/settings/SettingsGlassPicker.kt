package com.av123.video.ui.screens.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.prefs.LiquidGlassMode
import com.av123.video.data.prefs.TabAnimationMode
import com.av123.video.ui.components.elasticPress
import com.av123.video.ui.components.rememberSystemMotionEnabled
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.GlassStyleTokens
import com.av123.video.ui.theme.GlassStyles
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.rememberAppHaptics
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

/**
 * 液态玻璃强度与选项卡动画实时缩略预览卡片：
 * - 上方为精简版微型手机框架，实时渲染所选 [glassMode] 的胶囊折射与 [animationMode] 的切换过渡；
 * - 下方提供「关闭 / 标准 / 极致」与「滑动 / 淡入淡出」分段切换入口。
 */
@Composable
internal fun LiquidGlassPreviewCard(
    glassMode: LiquidGlassMode,
    animationMode: TabAnimationMode,
    onSelectGlassMode: (LiquidGlassMode) -> Unit,
    onSelectTabAnimationMode: (TabAnimationMode) -> Unit
) {
    val haptics = rememberAppHaptics()
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f

    Column {
        Text(
            text = stringResource(R.string.settings_liquid_glass_title),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = scheme.primary,
            modifier = Modifier.padding(start = 12.dp, bottom = 8.dp)
        )
        Card(
            shape = AppShapes.Large,
            colors = CardDefaults.cardColors(containerColor = appCardContainerColor()),
            border = BorderStroke(
                width = 0.5.dp,
                color = scheme.outlineVariant.copy(alpha = 0.20f)
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 实时微缩预览窗（支持点击触发一次 Tab 过渡演示）
                MiniPhoneGlassPreview(
                    glassMode = glassMode,
                    animationMode = animationMode,
                    isDark = isDark
                )

                // 液态玻璃强度档位选择器（共享弹簧滑动胶囊指示块）
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val glassModes = listOf(
                        LiquidGlassMode.NONE,
                        LiquidGlassMode.STANDARD,
                        LiquidGlassMode.ULTRA
                    )
                    val glassLabels = listOf(
                        stringResource(R.string.settings_liquid_glass_none),
                        stringResource(R.string.settings_liquid_glass_standard),
                        stringResource(R.string.settings_liquid_glass_ultra)
                    )
                    SegmentedCapsuleSelector(
                        options = glassLabels,
                        selectedIndex = glassModes.indexOf(glassMode).coerceAtLeast(0),
                        onSelect = { idx ->
                            val target = glassModes[idx]
                            if (target != glassMode) {
                                haptics.tick()
                                onSelectGlassMode(target)
                            }
                        }
                    )
                    Text(
                        text = stringResource(R.string.settings_liquid_glass_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                }

                // 选项卡动画模式选择器（共享弹簧滑动胶囊指示块）
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.settings_tab_animation_title),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = scheme.onSurface
                    )
                    val tabAnimModes = listOf(
                        TabAnimationMode.SLIDE,
                        TabAnimationMode.FADE
                    )
                    val tabAnimLabels = listOf(
                        stringResource(R.string.settings_tab_animation_slide),
                        stringResource(R.string.settings_tab_animation_fade)
                    )
                    SegmentedCapsuleSelector(
                        options = tabAnimLabels,
                        selectedIndex = tabAnimModes.indexOf(animationMode).coerceAtLeast(0),
                        onSelect = { idx ->
                            val target = tabAnimModes[idx]
                            if (target != animationMode) {
                                haptics.tick()
                                onSelectTabAnimationMode(target)
                            }
                        }
                    )
                    Text(
                        text = stringResource(R.string.settings_tab_animation_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniPhoneGlassPreview(
    glassMode: LiquidGlassMode,
    animationMode: TabAnimationMode,
    isDark: Boolean
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberAppHaptics()
    val previewHaze = rememberHazeState()
    val pillStyle = GlassStyles.pillStyle(mode = glassMode)
    val buttonStyle = GlassStyles.buttonStyle(mode = glassMode)

    var activeTab by remember { mutableIntStateOf(0) }
    var previousTab by remember { mutableIntStateOf(0) }
    val transition = remember { Animatable(1f) }

    LaunchedEffect(activeTab, animationMode) {
        if (activeTab == previousTab) return@LaunchedEffect
        transition.snapTo(0f)
        if (animationMode == TabAnimationMode.SLIDE) {
            transition.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = GlassStyleTokens.TAB_SLIDE_MS,
                    easing = Motion.DecelerateEasing
                )
            )
        } else {
            transition.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = GlassStyleTokens.TAB_FADE_MS,
                    easing = FastOutSlowInEasing
                )
            )
        }
        previousTab = activeTab
    }

    val frameShape = RoundedCornerShape(22.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(152.dp)
            .clip(frameShape)
            .background(if (isDark) scheme.surfaceContainerLowest else scheme.surfaceContainerLow)
            .border(
                width = 0.6.dp,
                color = scheme.outlineVariant.copy(alpha = if (isDark) 0.22f else 0.34f),
                shape = frameShape
            )
            .clickable {
                haptics.tick()
                activeTab = (activeTab + 1) % 3
            },
        contentAlignment = Alignment.Center
    ) {
        // 内部模拟页面层（作为预览顶栏与底栏玻璃的 Haze 采样源）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(state = previewHaze, zIndex = 0f)
        ) {
            val isTransitioning = activeTab != previousTab && transition.value < 0.999f
            val tabsToDraw = if (isTransitioning) listOf(previousTab, activeTab) else listOf(activeTab)
            tabsToDraw.forEach { tab ->
                val isEntering = tab == activeTab
                val dir = if (activeTab > previousTab) 1f else -1f
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            if (isTransitioning) {
                                val p = transition.value
                                if (animationMode == TabAnimationMode.SLIDE) {
                                    translationX = if (isEntering) {
                                        dir * size.width * (1f - p)
                                    } else {
                                        -dir * size.width * p
                                    }
                                    alpha = 1f
                                } else {
                                    translationX = 0f
                                    alpha = if (isEntering) p else 1f - p
                                }
                            }
                        }
                ) {
                    PreviewMockPageContent(tab = tab, isDark = isDark)
                }
            }
        }

        // 顶部微型悬浮玻璃标题栏
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(38.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            scheme.surface.copy(alpha = if (glassMode == LiquidGlassMode.NONE) 0.95f else 0.72f),
                            Color.Transparent
                        )
                    )
                )
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .width(42.dp)
                    .height(10.dp)
                    .clip(CircleShape)
                    .background(scheme.primary.copy(alpha = 0.85f))
            )
            val actionModifier = Modifier
                .align(Alignment.CenterEnd)
                .size(22.dp)
                .clip(CircleShape)
            if (glassMode != LiquidGlassMode.NONE) {
                Box(
                    modifier = actionModifier.hazeGlass(
                        input = HazeInput.Sources(previewHaze),
                        style = buttonStyle
                    )
                )
            } else {
                Surface(
                    modifier = actionModifier,
                    shape = CircleShape,
                    color = scheme.surfaceContainerHigh
                ) {}
            }
        }

        // 底部微型悬浮液态玻璃胶囊
        val dockShape = CircleShape
        val dockModifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = 10.dp)
            .width(168.dp)
            .height(32.dp)
            .shadow(
                elevation = if (isDark) 6.dp else 8.dp,
                shape = dockShape,
                ambientColor = Color.Black.copy(alpha = 0.22f),
                spotColor = Color.Black.copy(alpha = 0.22f)
            )
            .clip(dockShape)

        Box(
            modifier = if (glassMode != LiquidGlassMode.NONE) {
                dockModifier.hazeGlass(
                    input = HazeInput.Sources(previewHaze),
                    style = pillStyle
                )
            } else {
                dockModifier
                    .background(scheme.surfaceContainerHigh)
                    .border(0.5.dp, scheme.outlineVariant.copy(alpha = 0.20f), dockShape)
            }
        ) {
            val motionEnabled = rememberSystemMotionEnabled()
            val miniIndicatorIndex = animateFloatAsState(
                targetValue = activeTab.toFloat(),
                animationSpec = if (motionEnabled) Motion.MorphSpring else snap(),
                label = "miniDockIndicator"
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 6.dp, vertical = 5.dp)
            ) {
                // 预览微缩底栏共享滑动胶囊（仅在图层阶段读取动画值）
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .layout { measurable, constraints ->
                            val count = 3
                            val totalWidth = constraints.maxWidth
                            val segmentWidth = (totalWidth / count).coerceAtLeast(0)
                            val placeable = measurable.measure(
                                constraints.copy(minWidth = segmentWidth, maxWidth = segmentWidth)
                            )
                            val maxTravel = (totalWidth - segmentWidth).coerceAtLeast(0)
                            val isRtl = layoutDirection == LayoutDirection.Rtl
                            layout(segmentWidth, placeable.height) {
                                placeable.placeRelativeWithLayer(0, 0) {
                                    val fraction = miniIndicatorIndex.value / (count - 1).toFloat()
                                    val travel = maxTravel * fraction
                                    translationX = if (isRtl) -travel else travel
                                }
                            }
                        }
                        .clip(AppShapes.Pill)
                        .background(scheme.primaryContainer.copy(alpha = 0.9f))
                )
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(3) { idx ->
                        val selected = idx == activeTab
                        val dotTint by animateColorAsState(
                            targetValue = if (selected) scheme.primary
                            else scheme.onSurfaceVariant.copy(alpha = 0.7f),
                            animationSpec = if (motionEnabled) Motion.MorphColorSpring else snap(),
                            label = "miniDockDot"
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (selected) 8.dp else 6.dp)
                                    .clip(AppShapes.Pill)
                                    .background(dotTint)
                            )
                        }
                    }
                }
            }
        }

        // 右下轻提示角标
        Text(
            text = stringResource(R.string.settings_glass_preview_hint),
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant.copy(alpha = 0.78f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 12.dp)
        )
    }
}

@Composable
private fun PreviewMockPageContent(tab: Int, isDark: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val accentA = when (tab) {
        0 -> scheme.primary.copy(alpha = if (isDark) 0.55f else 0.42f)
        1 -> scheme.tertiary.copy(alpha = if (isDark) 0.55f else 0.42f)
        else -> scheme.secondary.copy(alpha = if (isDark) 0.55f else 0.42f)
    }
    val accentB = when (tab) {
        0 -> scheme.tertiaryContainer
        1 -> scheme.primaryContainer
        else -> scheme.secondaryContainer
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Spacer(Modifier.height(24.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Brush.linearGradient(listOf(accentA, accentB)))
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Brush.linearGradient(listOf(accentB, accentA)))
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1.3f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Brush.linearGradient(listOf(accentB, scheme.primary.copy(alpha = 0.48f))))
            )
            Box(
                modifier = Modifier
                    .weight(0.7f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(12.dp))
                    .background(accentA)
            )
        }
    }
}

/**
 * 等宽分段选择控件：使用单个共享弹簧滑动胶囊指示块跟随选中项，
 * 位移仅在 `placeRelativeWithLayer` 图层阶段读取动画值，避免每帧重组或重测；
 * 系统关闭动画缩放时自动落终态（`snap()`）。
 */
@Composable
internal fun SegmentedCapsuleSelector(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 42.dp,
    trackPadding: Dp = 4.dp,
    gap: Dp = 4.dp,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
    trackBorderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
    indicatorColor: Color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.78f),
    indicatorBorderColor: Color = MaterialTheme.colorScheme.primary.copy(alpha = 0.52f),
    selectedTextColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    unselectedTextColor: Color = MaterialTheme.colorScheme.onSurface,
    textStyle: TextStyle = MaterialTheme.typography.labelMedium,
    useElasticPress: Boolean = true
) {
    if (options.isEmpty()) return
    val motionEnabled = rememberSystemMotionEnabled()
    val safeIndex = selectedIndex.coerceIn(0, options.lastIndex)
    val animatedIndex = animateFloatAsState(
        targetValue = safeIndex.toFloat(),
        animationSpec = if (motionEnabled) Motion.MorphSpring else snap(),
        label = "segmentedIndicatorIndex"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(AppShapes.Medium)
            .background(trackColor)
            .border(0.5.dp, trackBorderColor, AppShapes.Medium)
            .padding(trackPadding)
    ) {
        // 共享滑动胶囊（同心圆角：AppShapes.Medium 12dp - 4dp = AppShapes.Small 8dp）
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .layout { measurable, constraints ->
                    val count = options.size
                    val totalWidth = constraints.maxWidth
                    val gapPx = gap.roundToPx()
                    val segmentWidth = ((totalWidth - gapPx * (count - 1)) / count)
                        .coerceAtLeast(0)
                    val placeable = measurable.measure(
                        constraints.copy(minWidth = segmentWidth, maxWidth = segmentWidth)
                    )
                    val maxTravel = (totalWidth - segmentWidth).coerceAtLeast(0)
                    val isRtl = layoutDirection == LayoutDirection.Rtl
                    layout(segmentWidth, placeable.height) {
                        placeable.placeRelativeWithLayer(0, 0) {
                            val fraction = if (count > 1) {
                                animatedIndex.value / (count - 1).toFloat()
                            } else {
                                0f
                            }
                            val travel = maxTravel * fraction
                            translationX = if (isRtl) -travel else travel
                        }
                    }
                }
                .clip(AppShapes.Small)
                .background(indicatorColor)
                .border(1.dp, indicatorBorderColor, AppShapes.Small)
        )

        Row(
            modifier = Modifier
                .fillMaxSize()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.CenterVertically
        ) {
            options.forEachIndexed { index, label ->
                val isSelected = index == safeIndex
                val textColor by animateColorAsState(
                    targetValue = if (isSelected) selectedTextColor else unselectedTextColor,
                    animationSpec = if (motionEnabled) Motion.MorphColorSpring else snap(),
                    label = "segmentedOptionText"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .then(if (useElasticPress) Modifier.elasticPress() else Modifier)
                        .clip(AppShapes.Small)
                        .selectable(
                            selected = isSelected,
                            role = Role.RadioButton,
                            onClick = {
                                if (!isSelected) onSelect(index)
                            }
                        )
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = textStyle,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
