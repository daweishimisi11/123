package com.av123.video.ui.screens.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.prefs.LiquidGlassMode
import com.av123.video.data.prefs.TabAnimationMode
import com.av123.video.ui.components.elasticPress
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.GlassStyleTokens
import com.av123.video.ui.theme.GlassStyles
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.rememberAppHaptics
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

private val PreviewSlideEasing = CubicBezierEasing(0f, 0f, 0.2f, 1f)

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

                // 液态玻璃强度档位选择器
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GlassModeOption(
                            label = stringResource(R.string.settings_liquid_glass_none),
                            selected = glassMode == LiquidGlassMode.NONE,
                            onClick = {
                                if (glassMode != LiquidGlassMode.NONE) {
                                    haptics.tick()
                                    onSelectGlassMode(LiquidGlassMode.NONE)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        GlassModeOption(
                            label = stringResource(R.string.settings_liquid_glass_standard),
                            selected = glassMode == LiquidGlassMode.STANDARD,
                            onClick = {
                                if (glassMode != LiquidGlassMode.STANDARD) {
                                    haptics.tick()
                                    onSelectGlassMode(LiquidGlassMode.STANDARD)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        GlassModeOption(
                            label = stringResource(R.string.settings_liquid_glass_ultra),
                            selected = glassMode == LiquidGlassMode.ULTRA,
                            onClick = {
                                if (glassMode != LiquidGlassMode.ULTRA) {
                                    haptics.tick()
                                    onSelectGlassMode(LiquidGlassMode.ULTRA)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Text(
                        text = stringResource(R.string.settings_liquid_glass_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                }

                // 选项卡动画模式选择器
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.settings_tab_animation_title),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = scheme.onSurface
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GlassModeOption(
                            label = stringResource(R.string.settings_tab_animation_slide),
                            selected = animationMode == TabAnimationMode.SLIDE,
                            onClick = {
                                if (animationMode != TabAnimationMode.SLIDE) {
                                    haptics.tick()
                                    onSelectTabAnimationMode(TabAnimationMode.SLIDE)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        GlassModeOption(
                            label = stringResource(R.string.settings_tab_animation_fade),
                            selected = animationMode == TabAnimationMode.FADE,
                            onClick = {
                                if (animationMode != TabAnimationMode.FADE) {
                                    haptics.tick()
                                    onSelectTabAnimationMode(TabAnimationMode.FADE)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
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
                    easing = PreviewSlideEasing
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
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                repeat(3) { idx ->
                    val selected = idx == activeTab
                    val dotBg by animateColorAsState(
                        targetValue = if (selected) scheme.primaryContainer.copy(alpha = 0.9f)
                        else Color.Transparent,
                        label = "miniDockPill"
                    )
                    val dotTint by animateColorAsState(
                        targetValue = if (selected) scheme.primary
                        else scheme.onSurfaceVariant.copy(alpha = 0.7f),
                        label = "miniDockDot"
                    )
                    Box(
                        modifier = Modifier
                            .width(42.dp)
                            .height(22.dp)
                            .clip(CircleShape)
                            .background(dotBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (selected) 8.dp else 6.dp)
                                .clip(CircleShape)
                                .background(dotTint)
                        )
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

@Composable
private fun GlassModeOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val container by animateColorAsState(
        targetValue = if (selected) scheme.primaryContainer.copy(alpha = 0.72f)
        else scheme.surfaceContainerHigh.copy(alpha = 0.65f),
        label = "glassOptionBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) scheme.primary.copy(alpha = 0.52f)
        else scheme.outlineVariant.copy(alpha = 0.20f),
        label = "glassOptionBorder"
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
        label = "glassOptionText"
    )

    Box(
        modifier = modifier
            .elasticPress()
            .height(38.dp)
            .clip(AppShapes.Medium)
            .background(container)
            .border(
                width = if (selected) 1.dp else 0.5.dp,
                color = borderColor,
                shape = AppShapes.Medium
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
