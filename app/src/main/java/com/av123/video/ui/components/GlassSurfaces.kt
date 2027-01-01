package com.av123.video.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.av123.video.data.prefs.LiquidGlassMode
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.LocalLiquidGlassMode
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.hazeGlass

/**
 * 统一的液态玻璃表面阴影规格（全仓单一阴影真源）。
 * - 外层统一使用 [Modifier.shadow]，严禁重新开启非透明 `GlassStyle.edgeShadow` 造成双重阴影；
 * - 深/浅色分别配置高度与环境/聚光阴影透明度，默认聚光与环境一致。
 */
@Immutable
data class GlassSurfaceElevation(
    val darkElevation: Dp,
    val lightElevation: Dp,
    val darkShadowAlpha: Float,
    val lightShadowAlpha: Float,
    val darkSpotShadowAlpha: Float = darkShadowAlpha,
    val lightSpotShadowAlpha: Float = lightShadowAlpha,
)

object GlassSurfacePresets {
    val Pill = GlassSurfaceElevation(5.dp, 4.dp, 0.26f, 0.10f)
    val HeaderButton = GlassSurfaceElevation(5.dp, 4.dp, 0.24f, 0.10f)
    val FilterChip = GlassSurfaceElevation(4.dp, 3.dp, 0.24f, 0.10f)
    val FilterResetInactive = GlassSurfaceElevation(1.5.dp, 1.5.dp, 0.24f, 0.08f)
    val FilterResetActive = GlassSurfaceElevation(4.dp, 3.dp, 0.24f, 0.08f)
    val RailHeader = GlassSurfaceElevation(5.dp, 4.dp, 0.28f, 0.08f)
    val SuggestionPanel = GlassSurfaceElevation(8.dp, 6.dp, 0.30f, 0.12f)
    val FloatingBar = GlassSurfaceElevation(10.dp, 8.dp, 0.34f, 0.06f)
    val Snackbar = GlassSurfaceElevation(
        darkElevation = 8.dp,
        lightElevation = 8.dp,
        darkShadowAlpha = 0.34f,
        lightShadowAlpha = 0.12f,
        darkSpotShadowAlpha = 0.38f,
        lightSpotShadowAlpha = 0.14f,
    )
    val Menu = GlassSurfaceElevation(
        darkElevation = 8.dp,
        lightElevation = 8.dp,
        darkShadowAlpha = 0.50f,
        lightShadowAlpha = 0.14f,
        darkSpotShadowAlpha = 0.60f,
        lightSpotShadowAlpha = 0.20f,
    )
    val SheetOrDialog = GlassSurfaceElevation(
        darkElevation = 16.dp,
        lightElevation = 16.dp,
        darkShadowAlpha = 0.55f,
        lightShadowAlpha = 0.16f,
        darkSpotShadowAlpha = 0.65f,
        lightSpotShadowAlpha = 0.22f,
    )
}

/**
 * 将「外层阴影 → 裁剪 → hazeGlass / NONE 实色回退 → 可选描边」收口到单一 Modifier。
 * 供 [AppGlassPill]、[AppGlassBar] 及需直接复用 `Row`/`Column`（零额外嵌套节点）的业务组件共用。
 *
 * 注意：抬起果冻透镜（`FloatingGlassDock` / `SiteSwitcherPill`）因含双层裁剪与动态形变，保留定制实现。
 */
@Composable
fun Modifier.appGlassSurface(
    hazeState: HazeState?,
    style: GlassStyle,
    shape: Shape,
    elevation: GlassSurfaceElevation = GlassSurfacePresets.Pill,
    shadowScale: Float = 1f,
    fallbackColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    fallbackElevation: GlassSurfaceElevation = elevation,
    glassBorder: BorderStroke? = null,
    fallbackBorder: BorderStroke? = null,
): Modifier {
    val glassMode = LocalLiquidGlassMode.current
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val useGlass = glassMode != LiquidGlassMode.NONE && hazeState != null
    val activeElevation = if (useGlass) elevation else fallbackElevation
    val shadowDp = (if (isDark) activeElevation.darkElevation else activeElevation.lightElevation) *
        shadowScale.coerceAtLeast(0f)
    val ambientAlpha = if (isDark) activeElevation.darkShadowAlpha else activeElevation.lightShadowAlpha
    val spotAlpha = if (isDark) activeElevation.darkSpotShadowAlpha else activeElevation.lightSpotShadowAlpha
    val activeBorder = if (useGlass) glassBorder else fallbackBorder

    return this
        .then(
            if (shadowDp > 0.dp) {
                Modifier.shadow(
                    elevation = shadowDp,
                    shape = shape,
                    ambientColor = Color.Black.copy(alpha = ambientAlpha),
                    spotColor = Color.Black.copy(alpha = spotAlpha),
                )
            } else {
                Modifier
            }
        )
        .clip(shape)
        .then(
            if (useGlass) {
                Modifier.hazeGlass(
                    input = HazeInput.Sources(hazeState),
                    style = style,
                )
            } else {
                Modifier.background(fallbackColor)
            }
        )
        .then(
            if (activeBorder != null) {
                Modifier.border(activeBorder, shape)
            } else {
                Modifier
            }
        )
}

/**
 * 通用液态玻璃胶囊/提示条/面板容器（零额外嵌套 [Surface] 开销）。
 * `NONE` 档或 `hazeState == null` 时自动跳过 `hazeGlass` 并回退为 [fallbackColor] 实色底。
 */
@Composable
fun AppGlassPill(
    hazeState: HazeState?,
    style: GlassStyle,
    modifier: Modifier = Modifier,
    shape: Shape = AppShapes.Pill,
    elevation: GlassSurfaceElevation = GlassSurfacePresets.Pill,
    fallbackColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    fallbackElevation: GlassSurfaceElevation = elevation,
    glassBorder: BorderStroke? = null,
    fallbackBorder: BorderStroke? = null,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier.appGlassSurface(
            hazeState = hazeState,
            style = style,
            shape = shape,
            elevation = elevation,
            fallbackColor = fallbackColor,
            fallbackElevation = fallbackElevation,
            glassBorder = glassBorder,
            fallbackBorder = fallbackBorder,
        ),
        contentAlignment = contentAlignment,
        content = content,
    )
}

/**
 * 弹窗/底部抽屉/下拉菜单/预览卡玻璃表面，内建 [overlayHazeInput] 按 [overlayZIndex] 分层采样。
 * 仅供受应用锁保护的浮层宿主组件（如 `AppModalOverlays.kt`、`VideoPreviewDialog.kt`）复用，严禁绕开应用锁。
 */
@Composable
fun AppGlassSheet(
    overlayHazeState: HazeState?,
    overlayZIndex: Float,
    style: GlassStyle,
    shape: Shape,
    modifier: Modifier = Modifier,
    elevation: GlassSurfaceElevation = GlassSurfacePresets.SheetOrDialog,
    fallbackColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    fallbackContentColor: Color = contentColorFor(fallbackColor),
    fallbackTonalElevation: Dp = 6.dp,
    fallbackShadowElevation: Dp = 0.dp,
    glassBorder: BorderStroke? = null,
    fallbackBorder: BorderStroke? = null,
    propagateMinConstraints: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val glassMode = LocalLiquidGlassMode.current
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    if (glassMode != LiquidGlassMode.NONE && overlayHazeState != null) {
        val shadowDp = if (isDark) elevation.darkElevation else elevation.lightElevation
        val ambientAlpha = if (isDark) elevation.darkShadowAlpha else elevation.lightShadowAlpha
        val spotAlpha = if (isDark) elevation.darkSpotShadowAlpha else elevation.lightSpotShadowAlpha
        Box(
            modifier = modifier
                .shadow(
                    elevation = shadowDp,
                    shape = shape,
                    ambientColor = Color.Black.copy(alpha = ambientAlpha),
                    spotColor = Color.Black.copy(alpha = spotAlpha),
                )
                .clip(shape)
                .hazeGlass(
                    input = overlayHazeInput(overlayHazeState, overlayZIndex),
                    style = style,
                )
                .then(if (glassBorder != null) Modifier.border(glassBorder, shape) else Modifier),
            propagateMinConstraints = propagateMinConstraints,
            content = content,
        )
    } else {
        Surface(
            modifier = modifier,
            shape = shape,
            color = fallbackColor,
            contentColor = fallbackContentColor,
            tonalElevation = fallbackTonalElevation,
            shadowElevation = fallbackShadowElevation,
            border = fallbackBorder,
        ) {
            Box(propagateMinConstraints = propagateMinConstraints, content = content)
        }
    }
}

/**
 * 顶栏/底栏液态玻璃底座封装（不含定制拖拽与透镜形变几何逻辑）。
 */
@Composable
fun AppGlassBar(
    hazeState: HazeState?,
    style: GlassStyle,
    shape: Shape,
    modifier: Modifier = Modifier,
    elevation: GlassSurfaceElevation = GlassSurfacePresets.FloatingBar,
    shadowScale: Float = 1f,
    fallbackColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier.appGlassSurface(
            hazeState = hazeState,
            style = style,
            shape = shape,
            elevation = elevation,
            shadowScale = shadowScale,
            fallbackColor = fallbackColor,
        ),
        content = content,
    )
}

/**
 * 局部背景模糊统一入口（强制遵守 `LocalLiquidGlassMode.current != NONE` 门控）。
 * - `enabled == false`、`NONE` 档或 `hazeState == null` 时跳过 [hazeBlur]，仅按需铺设 [fallbackColor]；
 * - 若 [fallbackColor] 为 [Color.Transparent] 且不可用模糊，返回原 [Modifier] 零额外绘制开销。
 */
@Composable
fun Modifier.appGlassBackdropBlur(
    hazeState: HazeState?,
    style: HazeBlurStyle,
    enabled: Boolean = true,
    fallbackColor: Color = Color.Transparent,
): Modifier {
    val glassMode = LocalLiquidGlassMode.current
    return when {
        enabled && glassMode != LiquidGlassMode.NONE && hazeState != null -> {
            this.hazeBlur(
                input = HazeInput.Sources(hazeState),
                style = style,
            )
        }
        fallbackColor != Color.Transparent -> this.background(fallbackColor)
        else -> this
    }
}
