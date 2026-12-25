package com.av123.video.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.av123.video.data.prefs.LiquidGlassMode
import dev.chrisbanes.haze.glass.ChromaticAberrationMode
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.OpticalSizeValue
import dev.chrisbanes.haze.glass.SurfaceProfile
import dev.chrisbanes.haze.glass.material3.material3

/** 当前生效的液态玻璃光学档位，由 [VideoHubTheme] 统一注入 */
val LocalLiquidGlassMode: ProvidableCompositionLocal<LiquidGlassMode> =
    compositionLocalOf { LiquidGlassMode.ULTRA }

/**
 * 液态玻璃光学与动效参数常量（对标 FlClash 质感并适配本仓库粉色/玫瑰色系）。
 */
object GlassStyleTokens {
    /** 悬浮底栏胶囊两段式清晰穿透比例（约 28% 清晰穿透 + 72% 模糊） */
    const val PILL_CLEAR_PASSTHROUGH = 0.28f

    /** 底栏胶囊主模糊半径（ULTRA） */
    val PILL_BLUR_ULTRA = 15.6.dp
    val PILL_BLUR_STANDARD = 12.dp

    /** 顶栏圆按钮 / 胶囊按钮组模糊半径 */
    val BUTTON_BLUR_ULTRA = 14.dp
    val BUTTON_BLUR_STANDARD = 10.dp

    /** 抬起液态透镜边缘微模糊半径 */
    val LENS_BLUR_ULTRA = 4.dp
    val LENS_BLUR_STANDARD = 6.dp

    /** 下拉菜单 / Popup 纯模糊半径（无清晰穿透，保文字可读性） */
    val MENU_BLUR_ULTRA = 20.dp
    val MENU_BLUR_STANDARD = 14.dp

    /** Dialog / AlertDialog / BottomSheet 柔和宽模糊半径 */
    val ALERT_BLUR_ULTRA = 26.dp
    val ALERT_BLUR_STANDARD = 18.dp

    /** Snackbar 轻通透玻璃条模糊半径 */
    val BANNER_BLUR_ULTRA = 18.dp
    val BANNER_BLUR_STANDARD = 12.dp

    /** 深色模式抬起透镜亮度提亮系数（对齐 FlClash 1.33×） */
    const val DARK_LENS_BRIGHTNESS_MULTIPLIER = 1.33f

    /** 阶段 6 Tab 切换动画时长常量 */
    const val TAB_SLIDE_MS = 300
    const val TAB_FADE_MS = 220
}

/**
 * 统一的 Haze 2.3.0 [GlassStyle] 工厂：
 * - 基于 `haze-glass-material3` 的 [material3] 桥接当前 M3 配色与动态取色；
 * - 叠加 `.then { ... }` 自定义光学参数（折射、色散、边缘高光、对比度、深色提亮）；
 * - [LiquidGlassMode.NONE] 下返回纯实色无折射/无模糊兜底样式，便于调用方统一挂载或按需关闭。
 */
object GlassStyles {

    /** 悬浮底栏胶囊样式（两段式通透 + 边缘折射 + 顶部/底部高光 + 极细暗线） */
    @Composable
    fun pillStyle(
        mode: LiquidGlassMode = LocalLiquidGlassMode.current,
        colorScheme: ColorScheme = MaterialTheme.colorScheme
    ): GlassStyle {
        val isDark = colorScheme.surface.luminance() < 0.5f
        val container = if (isDark) {
            lerp(colorScheme.surfaceContainerHigh, colorScheme.surfaceContainerHighest, 0.25f)
        } else {
            colorScheme.surfaceContainerHigh
        }
        val base = GlassStyle.regular.material3(containerColor = container)
        return remember(mode, colorScheme, isDark, base) {
            when (mode) {
                LiquidGlassMode.NONE -> solidFallbackStyle(container, colorScheme.outlineVariant, isDark)
                LiquidGlassMode.STANDARD -> base.then {
                    backgroundColor(container.copy(alpha = if (isDark) 0.72f else 0.78f))
                    fallbackColor(container)
                    tint(container.copy(alpha = if (isDark) 0.34f else 0.40f))
                    optics {
                        copy(
                            refractionStrength = 0.34f,
                            refractionHeightFraction = 0.20f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.PILL_BLUR_STANDARD)
                        )
                    }
                    contentNormalBlend(0f)
                    chromaticAberrationStrength(0f)
                    specularIntensity(if (isDark) 0.42f else 0.52f)
                    rimHighlight(intensity = if (isDark) 0.42f else 0.58f, width = 1.dp, sides = 0.65f)
                    edgeOutline(
                        color = colorScheme.outlineVariant.copy(alpha = if (isDark) 0.36f else 0.34f),
                        width = 0.6.dp,
                        topAndBottomStrength = 1f
                    )
                    edgeShadow(Color.Black.copy(alpha = if (isDark) 0.32f else 0.14f))
                    contrast(if (isDark) 0.06f else 0.03f)
                    alpha(1f)
                }
                LiquidGlassMode.ULTRA -> base.then {
                    backgroundColor(container.copy(alpha = if (isDark) 0.50f else 0.58f))
                    fallbackColor(container)
                    tint(
                        if (isDark) {
                            lerp(container, colorScheme.primary, 0.06f).copy(alpha = 0.28f)
                        } else {
                            lerp(container, Color.White, 0.18f).copy(alpha = 0.32f)
                        }
                    )
                    optics {
                        copy(
                            refractionStrength = 0.62f,
                            refractionHeightFraction = 0.28f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.PILL_BLUR_ULTRA),
                            refractionDetailIntensity = 0.72f
                        )
                    }
                    contentNormalBlend(GlassStyleTokens.PILL_CLEAR_PASSTHROUGH)
                    chromaticAberrationStrength(0.18f)
                    chromaticAberrationMode(ChromaticAberrationMode.Simple)
                    surfaceProfile(SurfaceProfile.Squircle)
                    lightPosition(Alignment.TopCenter)
                    specularIntensity(if (isDark) 0.64f else 0.78f)
                    rimHighlight(intensity = if (isDark) 0.56f else 0.76f, width = 1.1.dp, sides = 0.75f)
                    edgeOutline(
                        color = if (isDark) Color.White.copy(alpha = 0.16f)
                        else colorScheme.outlineVariant.copy(alpha = 0.30f),
                        width = 0.55.dp,
                        topAndBottomStrength = 1f
                    )
                    edgeShadow(Color.Black.copy(alpha = if (isDark) 0.38f else 0.16f))
                    ambientResponse(0.65f)
                    contrast(if (isDark) 0.10f else 0.04f)
                    chromaMultiplier(if (isDark) 1.12f else 1.06f)
                    alpha(1f)
                }
            }
        }
    }

    /** 顶栏圆按钮 / 融合胶囊按钮组样式（对应 FlClash regular） */
    @Composable
    fun buttonStyle(
        mode: LiquidGlassMode = LocalLiquidGlassMode.current,
        colorScheme: ColorScheme = MaterialTheme.colorScheme
    ): GlassStyle {
        val isDark = colorScheme.surface.luminance() < 0.5f
        val container = if (isDark) colorScheme.surfaceContainerHigh else colorScheme.surfaceContainerLow
        val base = GlassStyle.regular.material3(containerColor = container)
        return remember(mode, colorScheme, isDark, base) {
            when (mode) {
                LiquidGlassMode.NONE -> solidFallbackStyle(container, colorScheme.outlineVariant, isDark)
                LiquidGlassMode.STANDARD -> base.then {
                    backgroundColor(container.copy(alpha = if (isDark) 0.72f else 0.80f))
                    fallbackColor(container)
                    tint(container.copy(alpha = if (isDark) 0.30f else 0.38f))
                    optics {
                        copy(
                            refractionStrength = 0.32f,
                            refractionHeightFraction = 0.22f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.BUTTON_BLUR_STANDARD)
                        )
                    }
                    chromaticAberrationStrength(0f)
                    specularIntensity(if (isDark) 0.44f else 0.56f)
                    rimHighlight(intensity = if (isDark) 0.44f else 0.62f, width = 0.9.dp, sides = 0.7f)
                    edgeOutline(
                        color = colorScheme.outlineVariant.copy(alpha = if (isDark) 0.34f else 0.32f),
                        width = 0.6.dp
                    )
                    edgeShadow(Color.Black.copy(alpha = if (isDark) 0.28f else 0.12f))
                    alpha(1f)
                }
                LiquidGlassMode.ULTRA -> base.then {
                    backgroundColor(container.copy(alpha = if (isDark) 0.48f else 0.56f))
                    fallbackColor(container)
                    tint(
                        if (isDark) {
                            lerp(container, colorScheme.primary, 0.05f).copy(alpha = 0.24f)
                        } else {
                            lerp(container, Color.White, 0.22f).copy(alpha = 0.30f)
                        }
                    )
                    optics {
                        copy(
                            refractionStrength = 0.56f,
                            refractionHeightFraction = 0.30f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.BUTTON_BLUR_ULTRA),
                            refractionDetailIntensity = 0.68f
                        )
                    }
                    chromaticAberrationStrength(0.14f)
                    chromaticAberrationMode(ChromaticAberrationMode.Simple)
                    surfaceProfile(SurfaceProfile.Circle)
                    lightPosition(Alignment.TopCenter)
                    specularIntensity(if (isDark) 0.68f else 0.80f)
                    rimHighlight(intensity = if (isDark) 0.58f else 0.78f, width = 1.dp, sides = 0.8f)
                    edgeOutline(
                        color = if (isDark) Color.White.copy(alpha = 0.18f)
                        else colorScheme.outlineVariant.copy(alpha = 0.28f),
                        width = 0.55.dp
                    )
                    edgeShadow(Color.Black.copy(alpha = if (isDark) 0.32f else 0.14f))
                    ambientResponse(0.6f)
                    contrast(if (isDark) 0.08f else 0.04f)
                    chromaMultiplier(if (isDark) 1.10f else 1.05f)
                    alpha(1f)
                }
            }
        }
    }

    /** 底栏抬起透镜外层样式（外扩边缘折射 + 色散 + 深色 1.33× 提亮） */
    @Composable
    fun lensStyle(
        mode: LiquidGlassMode = LocalLiquidGlassMode.current,
        colorScheme: ColorScheme = MaterialTheme.colorScheme
    ): GlassStyle {
        val isDark = colorScheme.surface.luminance() < 0.5f
        val lensBase = if (isDark) {
            lerp(colorScheme.surfaceContainerHighest, colorScheme.primaryContainer, 0.22f)
        } else {
            lerp(Color.White, colorScheme.primaryContainer, 0.18f)
        }
        val base = GlassStyle.clear.material3(containerColor = lensBase)
        return remember(mode, colorScheme, isDark, lensBase, base) {
            when (mode) {
                LiquidGlassMode.NONE -> solidFallbackStyle(
                    container = colorScheme.primaryContainer.copy(alpha = 0.92f),
                    outline = colorScheme.primary.copy(alpha = 0.25f),
                    isDark = isDark
                )
                LiquidGlassMode.STANDARD -> base.then {
                    backgroundColor(lensBase.copy(alpha = if (isDark) 0.22f else 0.28f))
                    fallbackColor(colorScheme.primaryContainer)
                    tint(colorScheme.primary.copy(alpha = if (isDark) 0.12f else 0.08f))
                    optics {
                        copy(
                            refractionStrength = 0.44f,
                            refractionHeightFraction = 0.30f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.LENS_BLUR_STANDARD)
                        )
                    }
                    chromaticAberrationStrength(0f)
                    specularIntensity(if (isDark) 0.72f else 0.68f)
                    rimHighlight(intensity = if (isDark) 0.68f else 0.78f, width = 1.2.dp, sides = 0.85f)
                    edgeOutline(
                        color = Color.White.copy(alpha = if (isDark) 0.28f else 0.62f),
                        width = 0.7.dp
                    )
                    edgeShadow(Color.Black.copy(alpha = if (isDark) 0.42f else 0.18f))
                    whitePoint(
                        if (isDark) GlassStyleTokens.DARK_LENS_BRIGHTNESS_MULTIPLIER - 1f else 0.04f
                    )
                    alpha(1f)
                }
                LiquidGlassMode.ULTRA -> base.then {
                    backgroundColor(lensBase.copy(alpha = if (isDark) 0.16f else 0.20f))
                    fallbackColor(colorScheme.primaryContainer)
                    tint(colorScheme.primary.copy(alpha = if (isDark) 0.10f else 0.06f))
                    optics {
                        copy(
                            refractionStrength = 0.88f,
                            refractionHeightFraction = 0.36f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.LENS_BLUR_ULTRA),
                            refractionFoldStrength = 0.42f,
                            refractionDetailIntensity = 0.82f
                        )
                    }
                    chromaticAberrationStrength(0.32f)
                    chromaticAberrationMode(ChromaticAberrationMode.Full)
                    surfaceProfile(SurfaceProfile.Circle)
                    lightPosition(Alignment.TopCenter)
                    specularIntensity(if (isDark) 0.90f else 0.86f)
                    specularExponent(24f)
                    fresnelExponent(2.6f)
                    rimHighlight(intensity = if (isDark) 0.82f else 0.92f, width = 1.3.dp, sides = 0.9f)
                    edgeOutline(
                        color = Color.White.copy(alpha = if (isDark) 0.36f else 0.78f),
                        width = 0.75.dp,
                        topAndBottomStrength = 1f
                    )
                    edgeShadow(Color.Black.copy(alpha = if (isDark) 0.48f else 0.20f))
                    ambientResponse(0.85f)
                    whitePoint(
                        if (isDark) GlassStyleTokens.DARK_LENS_BRIGHTNESS_MULTIPLIER - 1f else 0.06f
                    )
                    chromaMultiplier(if (isDark) 1.18f else 1.08f)
                    alpha(1f)
                }
            }
        }
    }

    /** 抬起透镜内部图标/文字裁剪层光学样式（保留边缘微折射且不糊小字） */
    @Composable
    fun lensContentStyle(
        mode: LiquidGlassMode = LocalLiquidGlassMode.current,
        colorScheme: ColorScheme = MaterialTheme.colorScheme
    ): GlassStyle {
        val isDark = colorScheme.surface.luminance() < 0.5f
        val base = GlassStyle.clear.material3(containerColor = Color.Transparent)
        return remember(mode, colorScheme, isDark, base) {
            when (mode) {
                LiquidGlassMode.NONE -> solidFallbackStyle(Color.Transparent, Color.Transparent, isDark)
                LiquidGlassMode.STANDARD -> base.then {
                    backgroundColor(Color.Transparent)
                    fallbackColor(Color.Transparent)
                    optics {
                        copy(
                            refractionStrength = 0.20f,
                            refractionHeightFraction = 0.18f,
                            blurRadius = OpticalSizeValue.Fixed(0.dp)
                        )
                    }
                    chromaticAberrationStrength(0f)
                    specularIntensity(0.25f)
                    edgeShadow(Color.Transparent)
                    alpha(1f)
                }
                LiquidGlassMode.ULTRA -> base.then {
                    backgroundColor(Color.Transparent)
                    fallbackColor(Color.Transparent)
                    optics {
                        copy(
                            refractionStrength = 0.48f,
                            refractionHeightFraction = 0.26f,
                            blurRadius = OpticalSizeValue.Fixed(1.5.dp),
                            refractionDetailIntensity = 0.55f
                        )
                    }
                    chromaticAberrationStrength(0.18f)
                    chromaticAberrationMode(ChromaticAberrationMode.Simple)
                    specularIntensity(if (isDark) 0.42f else 0.36f)
                    whitePoint(
                        if (isDark) GlassStyleTokens.DARK_LENS_BRIGHTNESS_MULTIPLIER - 1f else 0.02f
                    )
                    edgeShadow(Color.Transparent)
                    alpha(1f)
                }
            }
        }
    }

    /** 下拉菜单 / Popup 样式（纯模糊无清晰穿透，保文字高对比度与可读性） */
    @Composable
    fun menuStyle(
        mode: LiquidGlassMode = LocalLiquidGlassMode.current,
        colorScheme: ColorScheme = MaterialTheme.colorScheme
    ): GlassStyle {
        val isDark = colorScheme.surface.luminance() < 0.5f
        val container = if (isDark) colorScheme.surfaceContainerHigh else colorScheme.surfaceContainerLowest
        val base = GlassStyle.regular.material3(containerColor = container)
        return remember(mode, colorScheme, isDark, container, base) {
            when (mode) {
                LiquidGlassMode.NONE -> solidFallbackStyle(container, colorScheme.outlineVariant, isDark)
                LiquidGlassMode.STANDARD -> base.then {
                    backgroundColor(container.copy(alpha = if (isDark) 0.84f else 0.88f))
                    fallbackColor(container)
                    tint(container.copy(alpha = if (isDark) 0.44f else 0.52f))
                    optics {
                        copy(
                            refractionStrength = 0.20f,
                            refractionHeightFraction = 0.14f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.MENU_BLUR_STANDARD)
                        )
                    }
                    contentNormalBlend(0f)
                    chromaticAberrationStrength(0f)
                    rimHighlight(intensity = if (isDark) 0.34f else 0.48f, width = 0.8.dp, sides = 0.5f)
                    edgeOutline(
                        color = colorScheme.outlineVariant.copy(alpha = if (isDark) 0.38f else 0.34f),
                        width = 0.6.dp
                    )
                    edgeShadow(Color.Black.copy(alpha = if (isDark) 0.42f else 0.16f))
                    contrast(if (isDark) 0.08f else 0.03f)
                    alpha(1f)
                }
                LiquidGlassMode.ULTRA -> base.then {
                    backgroundColor(container.copy(alpha = if (isDark) 0.72f else 0.78f))
                    fallbackColor(container)
                    tint(
                        if (isDark) {
                            lerp(container, colorScheme.primary, 0.04f).copy(alpha = 0.40f)
                        } else {
                            container.copy(alpha = 0.46f)
                        }
                    )
                    optics {
                        copy(
                            refractionStrength = 0.36f,
                            refractionHeightFraction = 0.18f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.MENU_BLUR_ULTRA)
                        )
                    }
                    contentNormalBlend(0f)
                    chromaticAberrationStrength(0.08f)
                    chromaticAberrationMode(ChromaticAberrationMode.Simple)
                    surfaceProfile(SurfaceProfile.Squircle)
                    lightPosition(Alignment.TopCenter)
                    specularIntensity(if (isDark) 0.46f else 0.56f)
                    rimHighlight(intensity = if (isDark) 0.44f else 0.64f, width = 0.9.dp, sides = 0.6f)
                    edgeOutline(
                        color = if (isDark) Color.White.copy(alpha = 0.14f)
                        else colorScheme.outlineVariant.copy(alpha = 0.30f),
                        width = 0.6.dp
                    )
                    edgeShadow(Color.Black.copy(alpha = if (isDark) 0.46f else 0.18f))
                    contrast(if (isDark) 0.12f else 0.05f)
                    alpha(1f)
                }
            }
        }
    }

    /** Dialog / AlertDialog / BottomSheet 样式（宽柔和模糊 + 顶部高光细线 + 深色提亮） */
    @Composable
    fun alertStyle(
        mode: LiquidGlassMode = LocalLiquidGlassMode.current,
        colorScheme: ColorScheme = MaterialTheme.colorScheme
    ): GlassStyle {
        val isDark = colorScheme.surface.luminance() < 0.5f
        val container = if (isDark) colorScheme.surfaceContainerHigh else colorScheme.surfaceContainerLowest
        val base = GlassStyle.regular.material3(containerColor = container)
        return remember(mode, colorScheme, isDark, container, base) {
            when (mode) {
                LiquidGlassMode.NONE -> solidFallbackStyle(container, colorScheme.outlineVariant, isDark)
                LiquidGlassMode.STANDARD -> base.then {
                    backgroundColor(container.copy(alpha = if (isDark) 0.86f else 0.90f))
                    fallbackColor(container)
                    tint(container.copy(alpha = if (isDark) 0.48f else 0.56f))
                    optics {
                        copy(
                            refractionStrength = 0.18f,
                            refractionHeightFraction = 0.12f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.ALERT_BLUR_STANDARD)
                        )
                    }
                    contentNormalBlend(0f)
                    chromaticAberrationStrength(0f)
                    rimHighlight(intensity = if (isDark) 0.40f else 0.54f, width = 0.9.dp, sides = 0.4f)
                    edgeOutline(
                        color = colorScheme.outlineVariant.copy(alpha = if (isDark) 0.40f else 0.32f),
                        width = 0.65.dp,
                        topAndBottomStrength = 1f
                    )
                    edgeShadow(Color.Black.copy(alpha = if (isDark) 0.48f else 0.20f))
                    whitePoint(if (isDark) 0.08f else 0f)
                    alpha(1f)
                }
                LiquidGlassMode.ULTRA -> base.then {
                    backgroundColor(container.copy(alpha = if (isDark) 0.74f else 0.80f))
                    fallbackColor(container)
                    tint(
                        if (isDark) {
                            lerp(container, colorScheme.primary, 0.05f).copy(alpha = 0.42f)
                        } else {
                            lerp(container, Color.White, 0.12f).copy(alpha = 0.48f)
                        }
                    )
                    optics {
                        copy(
                            refractionStrength = 0.34f,
                            refractionHeightFraction = 0.16f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.ALERT_BLUR_ULTRA),
                            refractionDetailIntensity = 0.52f
                        )
                    }
                    contentNormalBlend(0f)
                    chromaticAberrationStrength(0.06f)
                    chromaticAberrationMode(ChromaticAberrationMode.Simple)
                    surfaceProfile(SurfaceProfile.Squircle)
                    lightPosition(Alignment.TopCenter)
                    specularIntensity(if (isDark) 0.54f else 0.64f)
                    rimHighlight(intensity = if (isDark) 0.54f else 0.74f, width = 1.dp, sides = 0.5f)
                    edgeOutline(
                        color = if (isDark) Color.White.copy(alpha = 0.18f)
                        else colorScheme.outlineVariant.copy(alpha = 0.30f),
                        width = 0.65.dp,
                        topAndBottomStrength = 1f
                    )
                    edgeShadow(Color.Black.copy(alpha = if (isDark) 0.52f else 0.22f))
                    ambientResponse(0.55f)
                    whitePoint(if (isDark) 0.14f else 0.02f)
                    contrast(if (isDark) 0.10f else 0.04f)
                    alpha(1f)
                }
            }
        }
    }

    /** Snackbar 轻通透玻璃条样式（支持语义 tint 着色） */
    @Composable
    fun bannerStyle(
        mode: LiquidGlassMode = LocalLiquidGlassMode.current,
        colorScheme: ColorScheme = MaterialTheme.colorScheme,
        tint: Color? = null
    ): GlassStyle {
        val isDark = colorScheme.surface.luminance() < 0.5f
        val container = colorScheme.inverseSurface
        val effectiveTint = tint ?: if (isDark) {
            colorScheme.surfaceContainerHighest.copy(alpha = 0.30f)
        } else {
            container.copy(alpha = 0.52f)
        }
        val base = GlassStyle.regular.material3(containerColor = container, tint = tint)
        return remember(mode, colorScheme, tint, isDark, container, effectiveTint, base) {
            when (mode) {
                LiquidGlassMode.NONE -> solidFallbackStyle(
                    container = tint?.let { lerp(container, it, 0.28f) } ?: container,
                    outline = Color.White.copy(alpha = if (isDark) 0.14f else 0.12f),
                    isDark = isDark
                )
                LiquidGlassMode.STANDARD -> base.then {
                    backgroundColor(container.copy(alpha = if (isDark) 0.78f else 0.84f))
                    fallbackColor(container)
                    this.tint(effectiveTint.copy(alpha = effectiveTint.alpha.coerceAtLeast(0.28f)))
                    optics {
                        copy(
                            refractionStrength = 0.22f,
                            refractionHeightFraction = 0.16f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.BANNER_BLUR_STANDARD)
                        )
                    }
                    chromaticAberrationStrength(0f)
                    edgeOutline(
                        color = Color.White.copy(alpha = if (isDark) 0.16f else 0.20f),
                        width = 0.55.dp
                    )
                    edgeShadow(Color.Black.copy(alpha = 0.24f))
                    alpha(1f)
                }
                LiquidGlassMode.ULTRA -> base.then {
                    backgroundColor(container.copy(alpha = if (isDark) 0.66f else 0.72f))
                    fallbackColor(container)
                    this.tint(effectiveTint.copy(alpha = effectiveTint.alpha.coerceAtLeast(0.26f)))
                    optics {
                        copy(
                            refractionStrength = 0.38f,
                            refractionHeightFraction = 0.22f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.BANNER_BLUR_ULTRA)
                        )
                    }
                    chromaticAberrationStrength(0.10f)
                    chromaticAberrationMode(ChromaticAberrationMode.Simple)
                    surfaceProfile(SurfaceProfile.Squircle)
                    specularIntensity(0.48f)
                    rimHighlight(intensity = 0.52f, width = 0.85.dp, sides = 0.6f)
                    edgeOutline(
                        color = Color.White.copy(alpha = if (isDark) 0.20f else 0.24f),
                        width = 0.6.dp
                    )
                    edgeShadow(Color.Black.copy(alpha = 0.28f))
                    alpha(1f)
                }
            }
        }
    }

    private fun solidFallbackStyle(
        container: Color,
        outline: Color,
        isDark: Boolean
    ): GlassStyle = GlassStyle {
        backgroundColor(container)
        fallbackColor(container)
        tint(Color.Transparent)
        optics {
            copy(
                refractionStrength = 0f,
                refractionHeightFraction = 0f,
                blurRadius = OpticalSizeValue.Fixed(0.dp)
            )
        }
        chromaticAberrationStrength(0f)
        specularIntensity(0f)
        rimHighlight(intensity = 0f, width = 0.dp, sides = 0f)
        edgeOutline(
            color = outline.copy(alpha = if (isDark) 0.36f else 0.32f),
            width = if (container == Color.Transparent) 0.dp else 0.6.dp
        )
        edgeShadow(Color.Transparent)
        alpha(1f)
    }
}
