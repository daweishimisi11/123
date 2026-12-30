package com.av123.video.ui.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.av123.video.data.prefs.LiquidGlassMode
import com.av123.video.ui.theme.GlassStyles
import com.av123.video.ui.theme.LocalLiquidGlassMode
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.glass.hazeGlassContainer

/** 悬浮玻璃顶栏主内容区标准高度 */
val FLOATING_HEADER_BAR_HEIGHT: Dp = 56.dp

/** 悬浮玻璃顶栏底部渐变透明溢出高度（拉长羽化区间，消除底部模糊界限硬边） */
val FLOATING_HEADER_OVERFLOW_HEIGHT: Dp = 48.dp

/** 顶栏默认渐变起始比例（低起始点配合长尾缓出羽化，呈现 FlClash 式无界平滑渐进感） */
const val FLOATING_HEADER_DEFAULT_FADE_START: Float = 0.08f

/** 圆形玻璃操作按钮标准直径（FlClash 风格 44dp） */
val GLASS_ICON_BUTTON_SIZE: Dp = 44.dp

/** 融合玻璃按钮组内部水平内边距 */
val GLASS_GROUP_HORIZONTAL_PADDING: Dp = 4.dp

/** 融合玻璃按钮组内部子项标准高度 */
val GLASS_GROUP_ITEM_SIZE: Dp = 38.dp

/** 融合玻璃按钮组相邻节点自动合并距离 */
val GLASS_GROUP_MERGE_DISTANCE: Dp = 16.dp

/** 顶栏渐进模糊与渐变遮罩长尾缓出曲线（顶部保持清晰承托，中后段平缓归零消除硬界限） */
private val HeaderSmoothFade = CubicBezierEasing(0.32f, 0f, 0.16f, 1f)

/**
 * 统一的悬浮顶栏标题组件：全应用一级 Tab 与二级页面共用同一字号、字重与中性主题色，
 * 保持克制耐看、比例统一的视觉秩序。
 */
@Composable
fun FloatingHeaderTitle(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
    maxLines: Int = 1
) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge.copy(
            fontSize = 21.sp,
            lineHeight = 28.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.2).sp
        ),
        color = color,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

/**
 * 构建 8 阶 easeInOut 垂直渐隐色彩数组：
 * 在 `[0f, fadeStart]` 区间保持 [topAlpha]，在 `[fadeStart, 1f]` 区间平滑衰减至 0f，
 * 避免滚动时顶栏下方硬边或标题与背后文字叠糊。
 */
internal fun buildHeaderFadeBrush(
    tintColor: Color,
    topAlpha: Float,
    fadeStart: Float
): Brush {
    val clampedStart = fadeStart.coerceIn(0f, 0.85f)
    val clampedTopAlpha = topAlpha.coerceIn(0f, 1f)
    val steps = 8
    val stops = buildList {
        if (clampedStart > 0f) {
            add(0f to tintColor.copy(alpha = clampedTopAlpha))
            add(clampedStart to tintColor.copy(alpha = clampedTopAlpha))
        }
        val span = (1f - clampedStart).coerceAtLeast(0.01f)
        for (i in 0..steps) {
            val t = i / steps.toFloat()
            val eased = HeaderSmoothFade.transform(t)
            val fraction = if (clampedStart > 0f) clampedStart + span * t else t
            val alpha = clampedTopAlpha * (1f - eased)
            if (isEmpty() || fraction > last().first + 0.001f) {
                add(fraction to tintColor.copy(alpha = alpha))
            }
        }
    }
    return Brush.verticalGradient(colorStops = stops.toTypedArray())
}

/** 返回当前顶部状态栏高度（dp），用于沉浸式内容与顶栏协调避让 */
@Composable
fun statusBarTopInset(): Dp =
    WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

/** 返回悬浮玻璃顶栏实际占据的顶部总高度（状态栏 + 顶栏主行高度） */
@Composable
fun floatingHeaderTopInset(barHeight: Dp = FLOATING_HEADER_BAR_HEIGHT): Dp =
    statusBarTopInset() + barHeight

/**
 * 透明悬浮液态玻璃顶栏（全应用统一参数）：
 * - 背景采用 8 阶 `easeInOut` 轻盈渐变遮罩 + 默认 `24dp` 底部羽化溢出，无硬边模糊、无骤然糊字；
 * - 默认向顶部状态栏延伸背景渐进模糊层，内容层避让状态栏，列表可上穿至手机最顶部（对齐 FlClash）；
 * - 切记：[hazeState] 必须采样本页内容滚动层独立的 [HazeState]，严禁传入 `LocalOverlayHazeState.current`。
 */
@Composable
fun FloatingGlassHeader(
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
    barHeight: Dp = FLOATING_HEADER_BAR_HEIGHT,
    bottomHeight: Dp = 0.dp,
    bottomContent: (@Composable () -> Unit)? = null,
    overflowHeight: Dp = FLOATING_HEADER_OVERFLOW_HEIGHT,
    fadeStart: Float = FLOATING_HEADER_DEFAULT_FADE_START,
    tintColor: Color = MaterialTheme.colorScheme.surface,
    showBlurBackdrop: Boolean = true,
    applyStatusBarPadding: Boolean = true,
    contentHorizontalPadding: Dp = 12.dp,
    navigationIcon: (@Composable () -> Unit)? = null,
    title: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {}
) {
    val glassMode = LocalLiquidGlassMode.current
    val isDark = tintColor.luminance() < 0.5f
    val statusBarTop = if (applyStatusBarPadding) statusBarTopInset() else 0.dp
    val hasBottom = bottomContent != null && bottomHeight > 0.dp
    val totalBarHeight = statusBarTop + barHeight + if (hasBottom) bottomHeight else 0.dp
    val topAlpha = when (glassMode) {
        LiquidGlassMode.NONE -> 0.94f
        LiquidGlassMode.STANDARD -> if (isDark) 0.72f else 0.78f
        LiquidGlassMode.ULTRA -> if (isDark) 0.58f else 0.66f
    }
    val fadeBrush = remember(tintColor, topAlpha, fadeStart) {
        buildHeaderFadeBrush(
            tintColor = tintColor,
            topAlpha = topAlpha,
            fadeStart = fadeStart
        )
    }
    val progressiveBlurStyle = remember(tintColor, isDark, glassMode) {
        val radius = when (glassMode) {
            LiquidGlassMode.ULTRA -> 10.dp
            LiquidGlassMode.STANDARD -> 7.dp
            LiquidGlassMode.NONE -> 0.dp
        }
        HazeBlurStyle {
            // fadeBrush 已在上层提供垂直渐隐底色，此处保持透明避免与实色 backgroundColor 叠加发实
            backgroundColor(Color.Transparent)
            colorEffects(
                listOf(
                    HazeColorEffect.tint(
                        tintColor.copy(alpha = if (isDark) 0.12f else 0.14f)
                    )
                )
            )
            blurRadius(radius)
            noiseFactor(if (glassMode == LiquidGlassMode.ULTRA) 0.008f else 0f)
            progressive(
                HazeProgressive.verticalGradient(
                    easing = HeaderSmoothFade,
                    startIntensity = 1f,
                    endIntensity = 0f
                )
            )
        }
    }

    Box(
        modifier = modifier.fillMaxWidth()
    ) {
        // 渐变透明遮罩 + 渐进模糊层，向下多溢出 overflowHeight（默认 24dp），轻盈柔和无硬边
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(totalBarHeight + overflowHeight)
                .then(
                    if (showBlurBackdrop && glassMode != LiquidGlassMode.NONE && hazeState != null) {
                        Modifier.hazeBlur(
                            input = HazeInput.Sources(hazeState),
                            style = progressiveBlurStyle
                        )
                    } else {
                        Modifier
                    }
                )
                .background(fadeBrush)
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = statusBarTop)
        ) {
            // 前景标题行（严格占 barHeight，不吞下方列表热区）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(barHeight)
                    .padding(horizontal = contentHorizontalPadding),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (navigationIcon != null) {
                    navigationIcon()
                    Spacer(Modifier.width(8.dp))
                }
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    title()
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions
                )
            }
            if (hasBottom) {
                // 可选第二行（如筛选胶囊）：与标题同处一块液态玻璃背景内
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(bottomHeight),
                    contentAlignment = Alignment.CenterStart
                ) {
                    bottomContent?.invoke()
                }
            }
        }
    }
}

/**
 * 独立 44dp 圆形液态玻璃操作按钮（内置 [elasticPress] 弹簧按压微膨）。
 * - `ULTRA` / `STANDARD`：使用 [GlassStyles.buttonStyle] + [hazeGlass]；
 * - `NONE`：跳过 `hazeGlass` 回退实色 [Surface]，进一步省 GPU。
 */
@Composable
fun GlassIconButton(
    onClick: () -> Unit,
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = GLASS_ICON_BUTTON_SIZE,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    content: @Composable () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val glassMode = LocalLiquidGlassMode.current
    val buttonStyle = GlassStyles.buttonStyle(mode = glassMode)
    val interactionSource = remember { MutableInteractionSource() }
    val shape = CircleShape
    val shadowAlpha = if (isDark) 0.24f else 0.10f

    val containerModifier = modifier
        .size(size)
        .elasticPress(enabled = enabled)
        .shadow(
            elevation = if (isDark) 5.dp else 4.dp,
            shape = shape,
            ambientColor = Color.Black.copy(alpha = shadowAlpha),
            spotColor = Color.Black.copy(alpha = shadowAlpha)
        )
        .clip(shape)

    val clickableModifier = Modifier.clickable(
        interactionSource = interactionSource,
        indication = ripple(bounded = true, radius = size / 2),
        enabled = enabled,
        role = Role.Button,
        onClick = onClick
    )

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        if (glassMode != LiquidGlassMode.NONE && hazeState != null) {
            Box(
                modifier = containerModifier
                    .hazeGlass(
                        input = HazeInput.Sources(hazeState),
                        style = buttonStyle
                    )
                    .then(clickableModifier),
                contentAlignment = Alignment.Center
            ) {
                content()
            }
        } else {
            Surface(
                modifier = containerModifier
                    .border(
                        width = 0.5.dp,
                        color = scheme.outlineVariant.copy(alpha = if (isDark) 0.16f else 0.20f),
                        shape = shape
                    ),
                shape = shape,
                color = if (isDark) scheme.surfaceContainerHigh else scheme.surfaceContainerLowest
            ) {
                Box(
                    modifier = clickableModifier,
                    contentAlignment = Alignment.Center
                ) {
                    content()
                }
            }
        }
    }
}

/**
 * 基于 Haze 原生 [hazeGlassContainer] 的融合玻璃按钮组：
 * 多个相邻操作按钮共用一层融合液态玻璃胶囊轮廓（默认 `mergeDistance = 16.dp`），
 * 并在 `NONE` 档自动回退为实色圆角胶囊容器。
 */
@Composable
fun GlassButtonGroup(
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
    mergeDistance: Dp = GLASS_GROUP_MERGE_DISTANCE,
    height: Dp = GLASS_ICON_BUTTON_SIZE,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    content: @Composable RowScope.() -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val glassMode = LocalLiquidGlassMode.current
    val buttonStyle = GlassStyles.buttonStyle(mode = glassMode)
    val capsuleShape = RoundedCornerShape(height / 2)
    val shadowAlpha = if (isDark) 0.24f else 0.10f

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        if (glassMode != LiquidGlassMode.NONE && hazeState != null) {
            Row(
                modifier = modifier
                    .hazeGlassContainer(mergeDistance = mergeDistance)
                    .shadow(
                        elevation = if (isDark) 5.dp else 4.dp,
                        shape = capsuleShape,
                        ambientColor = Color.Black.copy(alpha = shadowAlpha),
                        spotColor = Color.Black.copy(alpha = shadowAlpha)
                    )
                    .clip(capsuleShape)
                    .hazeGlass(
                        input = HazeInput.Sources(hazeState),
                        style = buttonStyle
                    )
                    .height(height)
                    .padding(horizontal = GLASS_GROUP_HORIZONTAL_PADDING),
                verticalAlignment = Alignment.CenterVertically,
                content = content
            )
        } else {
            Surface(
                modifier = modifier
                    .height(height)
                    .border(
                        width = 0.5.dp,
                        color = scheme.outlineVariant.copy(alpha = if (isDark) 0.16f else 0.20f),
                        shape = capsuleShape
                    ),
                shape = capsuleShape,
                color = if (isDark) scheme.surfaceContainerHigh else scheme.surfaceContainerLowest,
                shadowElevation = if (isDark) 3.dp else 2.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = GLASS_GROUP_HORIZONTAL_PADDING),
                    verticalAlignment = Alignment.CenterVertically,
                    content = content
                )
            }
        }
    }
}

/** 供 [GlassButtonGroup] 内部使用的轻量弹性图标按钮（无独立背景，由父组统一渲染玻璃融合层） */
@Composable
fun GlassGroupIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = GLASS_GROUP_ITEM_SIZE,
    contentColor: Color = LocalContentColor.current,
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Box(
            modifier = modifier
                .size(size)
                .elasticPress(enabled = enabled, pressedScale = 1.08f, maxDragOffset = 2.dp)
                .clip(CircleShape)
                .clickable(
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick
                ),
            contentAlignment = Alignment.Center
        ) {
            content()
        }
    }
}
