package com.av123.video.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import dev.chrisbanes.haze.HazeState

/** 悬浮玻璃顶栏主内容区标准高度 */
val FLOATING_HEADER_BAR_HEIGHT: Dp = 56.dp

/** 悬浮玻璃顶栏底部渐变透明溢出高度（拉长羽化区间，确保无硬边自然淡出） */
val FLOATING_HEADER_OVERFLOW_HEIGHT: Dp = 48.dp

/** 顶栏默认渐变起始比例（状态栏上方轻稳承托，随后以五次平滑曲线自然羽化） */
const val FLOATING_HEADER_DEFAULT_FADE_START: Float = 0.12f

/** 圆形玻璃操作按钮标准直径（FlClash 风格 44dp） */
val GLASS_ICON_BUTTON_SIZE: Dp = 44.dp

/** 融合玻璃按钮组内部水平内边距 */
val GLASS_GROUP_HORIZONTAL_PADDING: Dp = 4.dp

/** 融合玻璃按钮组内部子项标准高度 */
val GLASS_GROUP_ITEM_SIZE: Dp = 38.dp

/** 融合玻璃按钮组相邻节点自动合并距离 */
val GLASS_GROUP_MERGE_DISTANCE: Dp = 16.dp

private val HEADER_GROUP_FALLBACK_ELEVATION = GlassSurfaceElevation(
    darkElevation = 3.dp,
    lightElevation = 2.dp,
    darkShadowAlpha = 0.24f,
    lightShadowAlpha = 0.10f,
)

/**
 * 五次平滑过渡曲线（Perlin smootherstep）：
 * 起止点一/二阶导数均为 0，配合 16 阶采样消除浅色纯底与深色 OLED 上的明暗阶跃。
 */
internal fun headerFadeSmootherstep(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * x * (x * (x * 6f - 15f) + 10f)
}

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
 * 构建 16 阶 smootherstep 垂直渐隐色彩数组：
 * 在 `[0f, fadeStart]` 区间保持 [topAlpha]，在 `[fadeStart, 1f]` 区间以零起止斜率平滑衰减至 0f，
 * 避免纯渐变方案在标题栏或底部溢出边界出现生硬横带。
 */
internal fun buildHeaderFadeBrush(
    tintColor: Color,
    topAlpha: Float,
    fadeStart: Float
): Brush {
    val clampedStart = fadeStart.coerceIn(0f, 0.85f)
    val clampedTopAlpha = topAlpha.coerceIn(0f, 1f)
    val steps = 16
    val stops = buildList {
        if (clampedStart > 0f) {
            add(0f to tintColor.copy(alpha = clampedTopAlpha))
            add(clampedStart to tintColor.copy(alpha = clampedTopAlpha))
        }
        val span = (1f - clampedStart).coerceAtLeast(0.01f)
        for (i in 0..steps) {
            val t = i / steps.toFloat()
            val eased = headerFadeSmootherstep(t)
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

/** 返回当前底部系统导航栏/手势横条高度（dp），用于边到边滚动列表底部避让 */
@Composable
fun navigationBarBottomInset(): Dp =
    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

/** 返回悬浮玻璃顶栏实际占据的顶部总高度（状态栏 + 顶栏主行高度） */
@Composable
fun floatingHeaderTopInset(barHeight: Dp = FLOATING_HEADER_BAR_HEIGHT): Dp =
    statusBarTopInset() + barHeight

/**
 * 透明悬浮液态玻璃顶栏（全应用统一参数）：
 * - 背景采用 16 阶 smootherstep 纯垂直渐变遮罩 + 默认 `48dp` 底部羽化溢出（零离屏模糊采样，更省 GPU 且更通透自然）；
 * - 悬浮按钮/胶囊组仍通过 [hazeState] 独立渲染液态玻璃光学效果；
 * - 默认向顶部状态栏延伸背景渐隐层，内容层避让状态栏，列表可上穿至手机最顶部；
 * - 切记：[hazeState] 必须采样本页内容滚动层独立的 [HazeState]，严禁传入 `LocalOverlayHazeState.current`。
 */
@Composable
fun FloatingGlassHeader(
    @Suppress("UNUSED_PARAMETER") hazeState: HazeState?,
    modifier: Modifier = Modifier,
    barHeight: Dp = FLOATING_HEADER_BAR_HEIGHT,
    bottomHeight: Dp = 0.dp,
    bottomContent: (@Composable () -> Unit)? = null,
    overflowHeight: Dp = FLOATING_HEADER_OVERFLOW_HEIGHT,
    fadeStart: Float = FLOATING_HEADER_DEFAULT_FADE_START,
    tintColor: Color = MaterialTheme.colorScheme.surface,
    @Suppress("UNUSED_PARAMETER") showBlurBackdrop: Boolean = false,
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
        LiquidGlassMode.NONE -> 1f
        LiquidGlassMode.STANDARD -> if (isDark) 0.92f else 0.94f
        LiquidGlassMode.ULTRA -> if (isDark) 0.86f else 0.89f
    }
    val fadeBrush = remember(tintColor, topAlpha, fadeStart) {
        buildHeaderFadeBrush(
            tintColor = tintColor,
            topAlpha = topAlpha,
            fadeStart = fadeStart
        )
    }

    Box(
        modifier = modifier.fillMaxWidth()
    ) {
        // 纯垂直渐变遮罩，向下多溢出 overflowHeight（默认 48dp），过渡平滑自然且零模糊采样开销
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(totalBarHeight + overflowHeight)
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
    val fallbackBorder = BorderStroke(
        width = 0.5.dp,
        color = scheme.outlineVariant.copy(alpha = if (isDark) 0.16f else 0.20f)
    )
    val clickableModifier = Modifier.clickable(
        interactionSource = interactionSource,
        indication = ripple(bounded = true, radius = size / 2),
        enabled = enabled,
        role = Role.Button,
        onClick = onClick
    )

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Box(
            modifier = modifier
                .size(size)
                .elasticPress(enabled = enabled, highlightShape = shape)
                .appGlassSurface(
                    hazeState = hazeState,
                    style = buttonStyle,
                    shape = shape,
                    elevation = GlassSurfacePresets.HeaderButton,
                    fallbackColor = if (isDark) scheme.surfaceContainerHigh else scheme.surfaceContainerLowest,
                    fallbackBorder = fallbackBorder,
                )
                .then(clickableModifier),
            contentAlignment = Alignment.Center
        ) {
            content()
        }
    }
}

/**
 * 融合玻璃按钮组：
 * 多个相邻操作按钮共享同一层液态玻璃胶囊轮廓（内部子项无独立 `hazeGlass`，故不再套用单成员 `hazeGlassContainer` 避免零合并额外开销），
 * 并在 `NONE` 档自动回退为实色圆角胶囊容器。
 */
@Composable
fun GlassButtonGroup(
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") mergeDistance: Dp = GLASS_GROUP_MERGE_DISTANCE,
    height: Dp = GLASS_ICON_BUTTON_SIZE,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    content: @Composable RowScope.() -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val glassMode = LocalLiquidGlassMode.current
    val buttonStyle = GlassStyles.buttonStyle(mode = glassMode)
    val capsuleShape = RoundedCornerShape(height / 2)
    val fallbackBorder = BorderStroke(
        width = 0.5.dp,
        color = scheme.outlineVariant.copy(alpha = if (isDark) 0.16f else 0.20f)
    )

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Row(
            modifier = modifier
                .appGlassSurface(
                    hazeState = hazeState,
                    style = buttonStyle,
                    shape = capsuleShape,
                    elevation = GlassSurfacePresets.HeaderButton,
                    fallbackColor = if (isDark) scheme.surfaceContainerHigh else scheme.surfaceContainerLowest,
                    fallbackElevation = HEADER_GROUP_FALLBACK_ELEVATION,
                    fallbackBorder = fallbackBorder,
                )
                .height(height)
                .padding(horizontal = GLASS_GROUP_HORIZONTAL_PADDING),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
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
                .elasticPress(
                    enabled = enabled,
                    pressedScale = 1.08f,
                    maxDragOffset = 2.dp,
                    highlightShape = CircleShape
                )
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
