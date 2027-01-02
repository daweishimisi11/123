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
import androidx.compose.ui.unit.Dp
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
 * 液态玻璃光学与动效参数常量（对标 FlClash 通透质感并适配本仓库粉色/玫瑰色系）。
 */
object GlassStyleTokens {
    /** 悬浮底栏胶囊两段式清晰穿透比例（约 28% 清晰穿透 + 72% 模糊） */
    const val PILL_CLEAR_PASSTHROUGH = 0.28f

    /** 悬浮底栏胶囊主模糊半径（ULTRA） */
    val PILL_BLUR_ULTRA = 14.dp
    val PILL_BLUR_STANDARD = 10.dp

    /** 顶栏圆按钮 / 胶囊按钮组模糊半径 */
    val BUTTON_BLUR_ULTRA = 14.dp
    val BUTTON_BLUR_STANDARD = 10.dp

    /** 抬起液态透镜边缘微模糊半径 */
    val LENS_BLUR_ULTRA = 3.dp
    val LENS_BLUR_STANDARD = 5.dp

    /** 选站胶囊抬起透镜边缘微模糊半径 */
    val SWITCHER_LENS_BLUR_ULTRA = 1.5.dp
    val SWITCHER_LENS_BLUR_STANDARD = 0.dp

    /** 下拉菜单 / Popup 纯模糊半径（统一比旧年份菜单 18/12dp 略轻，配合 depth=1f 无清晰穿透） */
    val MENU_BLUR_ULTRA = 15.dp
    val MENU_BLUR_STANDARD = 10.dp

    /** Dialog / AlertDialog / BottomSheet 柔和宽模糊半径 */
    val ALERT_BLUR_ULTRA = 22.dp
    val ALERT_BLUR_STANDARD = 16.dp

    /** Snackbar 轻通透玻璃条模糊半径 */
    val BANNER_BLUR_ULTRA = 16.dp
    val BANNER_BLUR_STANDARD = 11.dp

    /** 深色模式抬起透镜亮度温和提亮系数（避免 OLED 过曝发白） */
    const val DARK_LENS_BRIGHTNESS_MULTIPLIER = 1.12f

    /** 阶段 6 Tab 切换动画时长常量 */
    const val TAB_SLIDE_MS = 300
    const val TAB_FADE_MS = 220
}

/**
 * 统一的 Haze 2.3.0 [GlassStyle] 工厂：
 * - 基于 `haze-glass-material3` 的 [material3] 桥接当前 M3 配色与动态取色；
 * - 深浅色均保持克制的极细描边与柔和边缘高光，杜绝深色 OLED 下刺眼白边与棱角切面；
 * - [LiquidGlassMode.NONE] 下返回纯实色无折射/无模糊兜底样式。
 */
object GlassStyles {

    /** 悬浮底栏胶囊样式（通透柔和 + 极轻边缘折射，无刺眼白边） */
    @Composable
    fun pillStyle(
        mode: LiquidGlassMode = LocalLiquidGlassMode.current,
        colorScheme: ColorScheme = MaterialTheme.colorScheme
    ): GlassStyle = pillStyleInternal(
        mode = mode,
        colorScheme = colorScheme,
        ultraDarkAlpha = 0.42f,
        ultraLightAlpha = 0.66f,
        standardDarkAlpha = 0.58f,
        standardLightAlpha = 0.80f
    )

    /**
     * 站点切换胶囊容器样式：与底栏 [pillStyle] 同源（同折射/模糊/色散/白点参数），
     * 仅保留略高的底色 alpha 以兼顾小尺寸胶囊的可读性，整体通透度与底栏一致。
     */
    @Composable
    fun switcherPillStyle(
        mode: LiquidGlassMode = LocalLiquidGlassMode.current,
        colorScheme: ColorScheme = MaterialTheme.colorScheme
    ): GlassStyle = pillStyleInternal(
        mode = mode,
        colorScheme = colorScheme,
        ultraDarkAlpha = 0.58f,
        ultraLightAlpha = 0.74f,
        standardDarkAlpha = 0.58f,
        standardLightAlpha = 0.80f
    )

    @Composable
    private fun pillStyleInternal(
        mode: LiquidGlassMode,
        colorScheme: ColorScheme,
        ultraDarkAlpha: Float,
        ultraLightAlpha: Float,
        standardDarkAlpha: Float,
        standardLightAlpha: Float
    ): GlassStyle {
        val isDark = colorScheme.surface.luminance() < 0.5f
        val container = if (isDark) {
            lerp(colorScheme.surfaceContainer, colorScheme.surfaceContainerHigh, 0.45f)
        } else {
            Color.White
        }
        val base = GlassStyle.regular.material3(containerColor = container)
        return remember(mode, colorScheme, isDark, container, base, ultraDarkAlpha, ultraLightAlpha, standardDarkAlpha, standardLightAlpha) {
            when (mode) {
                LiquidGlassMode.NONE -> solidFallbackStyle(container, colorScheme.outlineVariant, isDark)
                LiquidGlassMode.STANDARD -> base.then {
                    backgroundColor(container.copy(alpha = if (isDark) standardDarkAlpha else standardLightAlpha))
                    fallbackColor(container)
                    tint(
                        if (isDark) container.copy(alpha = 0.22f)
                        else Color.White.copy(alpha = 0.42f)
                    )
                    optics {
                        copy(
                            refractionStrength = 0.24f,
                            refractionHeightFraction = 0.18f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.PILL_BLUR_STANDARD)
                        )
                    }
                    contentNormalBlend(0f)
                    chromaticAberrationStrength(0f)
                    surfaceProfile(SurfaceProfile.Circle)
                    specularIntensity(0f)
                    rimHighlight(intensity = 0f, width = 0.dp, sides = 0f)
                    edgeOutline(
                        color = Color.Transparent,
                        width = 0.dp,
                        topAndBottomStrength = 0f
                    )
                    edgeShadow(Color.Transparent)
                    ambientResponse(0.15f)
                    whitePoint(if (isDark) 0f else 0.08f)
                    contrast(if (isDark) 0.04f else 0.01f)
                    chromaMultiplier(if (isDark) 1.04f else 1.02f)
                    alpha(1f)
                }
                LiquidGlassMode.ULTRA -> base.then {
                    backgroundColor(container.copy(alpha = if (isDark) ultraDarkAlpha else ultraLightAlpha))
                    fallbackColor(container)
                    tint(
                        if (isDark) {
                            lerp(container, colorScheme.primary, 0.04f).copy(alpha = 0.18f)
                        } else {
                            Color.White.copy(alpha = 0.38f)
                        }
                    )
                    optics {
                        copy(
                            refractionStrength = if (isDark) 0.40f else 0.32f,
                            refractionHeightFraction = 0.22f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.PILL_BLUR_ULTRA),
                            refractionDetailIntensity = 0.48f
                        )
                    }
                    contentNormalBlend(if (isDark) GlassStyleTokens.PILL_CLEAR_PASSTHROUGH else 0.20f)
                    chromaticAberrationStrength(if (isDark) 0.08f else 0.05f)
                    chromaticAberrationMode(ChromaticAberrationMode.Simple)
                    surfaceProfile(SurfaceProfile.Circle)
                    specularIntensity(0f)
                    rimHighlight(intensity = 0f, width = 0.dp, sides = 0f)
                    edgeOutline(
                        color = Color.Transparent,
                        width = 0.dp,
                        topAndBottomStrength = 0f
                    )
                    edgeShadow(Color.Transparent)
                    ambientResponse(0.28f)
                    whitePoint(if (isDark) 0f else 0.08f)
                    contrast(if (isDark) 0.05f else 0.01f)
                    chromaMultiplier(if (isDark) 1.06f else 1.03f)
                    alpha(1f)
                }
            }
        }
    }

    /** 顶栏圆按钮 / 融合胶囊按钮组样式（轻透玻璃质感，高图标对比度） */
    @Composable
    fun buttonStyle(
        mode: LiquidGlassMode = LocalLiquidGlassMode.current,
        colorScheme: ColorScheme = MaterialTheme.colorScheme
    ): GlassStyle {
        val isDark = colorScheme.surface.luminance() < 0.5f
        val container = if (isDark) {
            lerp(colorScheme.surfaceContainer, colorScheme.surfaceContainerHigh, 0.5f)
        } else {
            Color.White
        }
        val base = GlassStyle.regular.material3(containerColor = container)
        return remember(mode, colorScheme, isDark, container, base) {
            when (mode) {
                LiquidGlassMode.NONE -> solidFallbackStyle(container, colorScheme.outlineVariant, isDark)
                LiquidGlassMode.STANDARD -> base.then {
                    backgroundColor(container.copy(alpha = if (isDark) 0.68f else 0.84f))
                    fallbackColor(container)
                    tint(
                        if (isDark) container.copy(alpha = 0.26f)
                        else Color.White.copy(alpha = 0.42f)
                    )
                    optics {
                        copy(
                            refractionStrength = 0.14f,
                            refractionHeightFraction = 0.16f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.BUTTON_BLUR_STANDARD)
                        )
                    }
                    contentNormalBlend(0f)
                    chromaticAberrationStrength(0f)
                    surfaceProfile(SurfaceProfile.Circle)
                    specularIntensity(0f)
                    rimHighlight(intensity = 0f, width = 0.dp, sides = 0f)
                    edgeOutline(
                        color = Color.Transparent,
                        width = 0.dp,
                        topAndBottomStrength = 0f
                    )
                    edgeShadow(Color.Transparent)
                    ambientResponse(0.14f)
                    whitePoint(if (isDark) 0f else 0.08f)
                    chromaMultiplier(if (isDark) 1.03f else 1.02f)
                    alpha(1f)
                }
                LiquidGlassMode.ULTRA -> base.then {
                    backgroundColor(container.copy(alpha = if (isDark) 0.58f else 0.74f))
                    fallbackColor(container)
                    tint(
                        if (isDark) {
                            lerp(container, colorScheme.surface, 0.12f).copy(alpha = 0.28f)
                        } else {
                            Color.White.copy(alpha = 0.40f)
                        }
                    )
                    optics {
                        copy(
                            refractionStrength = 0.18f,
                            refractionHeightFraction = 0.18f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.BUTTON_BLUR_ULTRA),
                            refractionDetailIntensity = 0.36f
                        )
                    }
                    contentNormalBlend(0f)
                    chromaticAberrationStrength(if (isDark) 0.04f else 0.03f)
                    chromaticAberrationMode(ChromaticAberrationMode.Simple)
                    surfaceProfile(SurfaceProfile.Circle)
                    specularIntensity(0f)
                    rimHighlight(intensity = 0f, width = 0.dp, sides = 0f)
                    edgeOutline(
                        color = Color.Transparent,
                        width = 0.dp,
                        topAndBottomStrength = 0f
                    )
                    edgeShadow(Color.Transparent)
                    ambientResponse(0.24f)
                    whitePoint(if (isDark) 0f else 0.08f)
                    contrast(if (isDark) 0.04f else 0.01f)
                    chromaMultiplier(if (isDark) 1.05f else 1.03f)
                    alpha(1f)
                }
            }
        }
    }

    /**
     * 带主题色/自定义底色的液态玻璃样式（如彩色选站胶囊、右侧顶部悬浮分组横条）：
     * 将 [containerColor] 与 [accentColor] 直接融入 Haze 光学层，保留完整折射/色散/模糊，
     * 不在玻璃上方盖不透明纯色遮罩。
     */
    @Composable
    fun tintedGlassStyle(
        containerColor: Color,
        accentColor: Color = containerColor,
        mode: LiquidGlassMode = LocalLiquidGlassMode.current,
        colorScheme: ColorScheme = MaterialTheme.colorScheme,
        surfaceProfile: SurfaceProfile = SurfaceProfile.Circle,
        ultraDarkAlpha: Float = 0.54f,
        ultraLightAlpha: Float = 0.68f,
        standardDarkAlpha: Float = 0.68f,
        standardLightAlpha: Float = 0.80f
    ): GlassStyle {
        val isDark = colorScheme.surface.luminance() < 0.5f
        val base = GlassStyle.regular.material3(containerColor = containerColor)
        return remember(
            mode,
            colorScheme,
            containerColor,
            accentColor,
            isDark,
            surfaceProfile,
            ultraDarkAlpha,
            ultraLightAlpha,
            standardDarkAlpha,
            standardLightAlpha,
            base
        ) {
            when (mode) {
                LiquidGlassMode.NONE -> solidFallbackStyle(containerColor, colorScheme.outlineVariant, isDark)
                LiquidGlassMode.STANDARD -> base.then {
                    backgroundColor(containerColor.copy(alpha = if (isDark) standardDarkAlpha else standardLightAlpha))
                    fallbackColor(containerColor)
                    tint(accentColor.copy(alpha = if (isDark) 0.28f else 0.22f))
                    optics {
                        copy(
                            refractionStrength = 0.18f,
                            refractionHeightFraction = 0.16f,
                            depth = OpticalSizeValue.Fixed(1f),
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.MENU_BLUR_STANDARD)
                        )
                    }
                    contentNormalBlend(0f)
                    chromaticAberrationStrength(0f)
                    surfaceProfile(surfaceProfile)
                    specularIntensity(0f)
                    rimHighlight(intensity = 0f, width = 0.dp, sides = 0f)
                    edgeOutline(
                        color = Color.Transparent,
                        width = 0.dp,
                        topAndBottomStrength = 0f
                    )
                    edgeShadow(Color.Transparent)
                    ambientResponse(0.14f)
                    whitePoint(if (isDark) 0f else 0.04f)
                    chromaMultiplier(if (isDark) 1.04f else 1.02f)
                    alpha(1f)
                }
                LiquidGlassMode.ULTRA -> base.then {
                    backgroundColor(containerColor.copy(alpha = if (isDark) ultraDarkAlpha else ultraLightAlpha))
                    fallbackColor(containerColor)
                    tint(accentColor.copy(alpha = if (isDark) 0.26f else 0.20f))
                    optics {
                        copy(
                            refractionStrength = 0.26f,
                            refractionHeightFraction = 0.20f,
                            depth = OpticalSizeValue.Fixed(1f),
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.MENU_BLUR_ULTRA),
                            refractionDetailIntensity = 0.40f
                        )
                    }
                    contentNormalBlend(0f)
                    chromaticAberrationStrength(if (isDark) 0.05f else 0.03f)
                    chromaticAberrationMode(ChromaticAberrationMode.Simple)
                    surfaceProfile(surfaceProfile)
                    specularIntensity(0f)
                    rimHighlight(intensity = 0f, width = 0.dp, sides = 0f)
                    edgeOutline(
                        color = Color.Transparent,
                        width = 0.dp,
                        topAndBottomStrength = 0f
                    )
                    edgeShadow(Color.Transparent)
                    ambientResponse(0.24f)
                    whitePoint(if (isDark) 0f else 0.05f)
                    contrast(if (isDark) 0.04f else 0.01f)
                    chromaMultiplier(if (isDark) 1.06f else 1.04f)
                    alpha(1f)
                }
            }
        }
    }

    /** 底栏抬起透镜外层样式（仅在抬起/滑动时淡入，圆润曲面无棱角白边） */
    @Composable
    fun lensStyle(
        mode: LiquidGlassMode = LocalLiquidGlassMode.current,
        colorScheme: ColorScheme = MaterialTheme.colorScheme
    ): GlassStyle {
        val isDark = colorScheme.surface.luminance() < 0.5f
        val lensBase = if (isDark) {
            lerp(colorScheme.surfaceContainerHighest, colorScheme.primaryContainer, 0.28f)
        } else {
            lerp(Color.White, colorScheme.primaryContainer, 0.22f)
        }
        val base = GlassStyle.clear.material3(containerColor = lensBase)
        return remember(mode, colorScheme, isDark, lensBase, base) {
            when (mode) {
                LiquidGlassMode.NONE -> solidFallbackStyle(
                    container = colorScheme.primaryContainer.copy(alpha = 0.92f),
                    outline = colorScheme.primary.copy(alpha = 0.20f),
                    isDark = isDark
                )
                LiquidGlassMode.STANDARD -> base.then {
                    backgroundColor(lensBase.copy(alpha = if (isDark) 0.18f else 0.24f))
                    fallbackColor(colorScheme.primaryContainer)
                    tint(colorScheme.primary.copy(alpha = if (isDark) 0.12f else 0.08f))
                    optics {
                        copy(
                            refractionStrength = 0.36f,
                            refractionHeightFraction = 0.26f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.LENS_BLUR_STANDARD)
                        )
                    }
                    surfaceProfile(SurfaceProfile.Circle)
                    chromaticAberrationStrength(0f)
                    specularIntensity(if (isDark) 0.10f else 0.14f)
                    rimHighlight(intensity = 0f, width = 0.dp, sides = 0f)
                    edgeOutline(
                        color = Color.Transparent,
                        width = 0.dp,
                        topAndBottomStrength = 0f
                    )
                    edgeShadow(Color.Transparent)
                    ambientResponse(0.15f)
                    whitePoint(
                        if (isDark) GlassStyleTokens.DARK_LENS_BRIGHTNESS_MULTIPLIER - 1f else 0.02f
                    )
                    chromaMultiplier(if (isDark) 1.06f else 1.03f)
                    alpha(1f)
                }
                LiquidGlassMode.ULTRA -> base.then {
                    backgroundColor(lensBase.copy(alpha = if (isDark) 0.14f else 0.18f))
                    fallbackColor(colorScheme.primaryContainer)
                    tint(colorScheme.primary.copy(alpha = if (isDark) 0.10f else 0.06f))
                    optics {
                        copy(
                            refractionStrength = 0.66f,
                            refractionHeightFraction = 0.30f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.LENS_BLUR_ULTRA),
                            refractionFoldStrength = 0.30f,
                            refractionDetailIntensity = 0.65f
                        )
                    }
                    chromaticAberrationStrength(0.20f)
                    chromaticAberrationMode(ChromaticAberrationMode.Simple)
                    surfaceProfile(SurfaceProfile.Circle)
                    lightPosition(Alignment.TopCenter)
                    specularIntensity(if (isDark) 0.12f else 0.22f)
                    specularExponent(22f)
                    fresnelExponent(2.4f)
                    rimHighlight(intensity = 0f, width = 0.dp, sides = 0f)
                    // 浅色白底上抬起透镜边界偏弱：仅加 0.5dp 细边增强轮廓，背景 alpha 保持 0.18 不变
                    edgeOutline(
                        color = if (isDark) {
                            Color.Transparent
                        } else {
                            colorScheme.outlineVariant.copy(alpha = 0.40f)
                        },
                        width = if (isDark) 0.dp else 0.5.dp,
                        topAndBottomStrength = if (isDark) 0f else 0.7f
                    )
                    edgeShadow(Color.Transparent)
                    ambientResponse(0.55f)
                    whitePoint(
                        if (isDark) GlassStyleTokens.DARK_LENS_BRIGHTNESS_MULTIPLIER - 1f else 0.03f
                    )
                    chromaMultiplier(if (isDark) 1.12f else 1.06f)
                    alpha(1f)
                }
            }
        }
    }

    /** 选站胶囊抬起透镜样式（与 [lensStyle] 同属 Clear 家族，采用温和折射参数确保小字清晰锐利） */
    @Composable
    fun switcherLensStyle(
        mode: LiquidGlassMode = LocalLiquidGlassMode.current,
        colorScheme: ColorScheme = MaterialTheme.colorScheme
    ): GlassStyle {
        val isDark = colorScheme.surface.luminance() < 0.5f
        val tintBase = if (isDark) {
            lerp(colorScheme.surfaceContainerHighest, colorScheme.primaryContainer, 0.28f)
        } else {
            lerp(Color.White, colorScheme.primaryContainer, 0.22f)
        }
        val base = GlassStyle.clear.material3(containerColor = colorScheme.primaryContainer)
        return remember(mode, colorScheme, isDark, tintBase, base) {
            when (mode) {
                LiquidGlassMode.NONE -> solidFallbackStyle(
                    container = colorScheme.primaryContainer,
                    outline = Color.Transparent,
                    isDark = isDark
                )
                LiquidGlassMode.STANDARD -> base.then {
                    backgroundColor(tintBase.copy(alpha = 0.22f))
                    fallbackColor(colorScheme.primaryContainer)
                    tint(colorScheme.primary.copy(alpha = if (isDark) 0.12f else 0.08f))
                    optics {
                        copy(
                            refractionStrength = 0.24f,
                            refractionHeightFraction = 0.26f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.SWITCHER_LENS_BLUR_STANDARD)
                        )
                    }
                    chromaticAberrationStrength(0f)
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
                LiquidGlassMode.ULTRA -> base.then {
                    backgroundColor(tintBase.copy(alpha = 0.14f))
                    fallbackColor(colorScheme.primaryContainer)
                    tint(colorScheme.primary.copy(alpha = if (isDark) 0.12f else 0.08f))
                    optics {
                        copy(
                            refractionStrength = 0.38f,
                            refractionHeightFraction = 0.26f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.SWITCHER_LENS_BLUR_ULTRA)
                        )
                    }
                    chromaticAberrationStrength(0.10f)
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
                            refractionStrength = 0.18f,
                            refractionHeightFraction = 0.16f,
                            blurRadius = OpticalSizeValue.Fixed(0.dp)
                        )
                    }
                    chromaticAberrationStrength(0f)
                    specularIntensity(0f)
                    edgeShadow(Color.Transparent)
                    alpha(1f)
                }
                LiquidGlassMode.ULTRA -> base.then {
                    backgroundColor(Color.Transparent)
                    fallbackColor(Color.Transparent)
                    optics {
                        copy(
                            refractionStrength = 0.36f,
                            refractionHeightFraction = 0.22f,
                            blurRadius = OpticalSizeValue.Fixed(1.dp),
                            refractionDetailIntensity = 0.42f
                        )
                    }
                    chromaticAberrationStrength(0.10f)
                    chromaticAberrationMode(ChromaticAberrationMode.Simple)
                    specularIntensity(0f)
                    whitePoint(if (isDark) 0.08f else 0.02f)
                    edgeShadow(Color.Transparent)
                    alpha(1f)
                }
            }
        }
    }

    /** 下拉菜单 / Popup 样式（全尺寸统一 depth=1f 纯模糊无清晰穿透，深浅色参数对齐，无刺眼白边） */
    @Composable
    fun menuStyle(
        mode: LiquidGlassMode = LocalLiquidGlassMode.current,
        colorScheme: ColorScheme = MaterialTheme.colorScheme
    ): GlassStyle {
        val isDark = colorScheme.surface.luminance() < 0.5f
        val container = if (isDark) colorScheme.surfaceContainer else colorScheme.surfaceContainerLowest
        val base = GlassStyle.regular.material3(containerColor = container)
        return remember(mode, colorScheme, isDark, container, base) {
            when (mode) {
                LiquidGlassMode.NONE -> solidFallbackStyle(container, colorScheme.outlineVariant, isDark)
                LiquidGlassMode.STANDARD -> base.then {
                    backgroundColor(container.copy(alpha = if (isDark) 0.84f else 0.92f))
                    fallbackColor(container)
                    tint(
                        if (isDark) container.copy(alpha = 0.28f)
                        else Color.White.copy(alpha = 0.36f)
                    )
                    optics {
                        copy(
                            refractionStrength = 0.12f,
                            refractionHeightFraction = 0.10f,
                            depth = OpticalSizeValue.Fixed(1f),
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.MENU_BLUR_STANDARD),
                            refractionDetailIntensity = 0.18f
                        )
                    }
                    contentNormalBlend(0f)
                    chromaticAberrationStrength(0f)
                    surfaceProfile(SurfaceProfile.Circle)
                    specularIntensity(0f)
                    rimHighlight(intensity = 0f, width = 0.dp, sides = 0f)
                    edgeOutline(
                        color = Color.Transparent,
                        width = 0.dp,
                        topAndBottomStrength = 0f
                    )
                    edgeShadow(Color.Transparent)
                    ambientResponse(0.14f)
                    whitePoint(if (isDark) 0f else 0.05f)
                    contrast(if (isDark) 0.04f else 0.01f)
                    chromaMultiplier(1.03f)
                    alpha(1f)
                }
                LiquidGlassMode.ULTRA -> base.then {
                    backgroundColor(container.copy(alpha = if (isDark) 0.72f else 0.83f))
                    fallbackColor(container)
                    tint(
                        if (isDark) {
                            lerp(container, colorScheme.primary, 0.03f).copy(alpha = 0.22f)
                        } else {
                            Color.White.copy(alpha = 0.30f)
                        }
                    )
                    optics {
                        copy(
                            refractionStrength = 0.20f,
                            refractionHeightFraction = 0.12f,
                            depth = OpticalSizeValue.Fixed(1f),
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.MENU_BLUR_ULTRA),
                            refractionDetailIntensity = 0.24f,
                            refractionFoldStrength = 0.10f
                        )
                    }
                    contentNormalBlend(0f)
                    chromaticAberrationStrength(0.04f)
                    chromaticAberrationMode(ChromaticAberrationMode.Simple)
                    surfaceProfile(SurfaceProfile.Circle)
                    specularIntensity(0f)
                    rimHighlight(intensity = 0f, width = 0.dp, sides = 0f)
                    edgeOutline(
                        color = Color.Transparent,
                        width = 0.dp,
                        topAndBottomStrength = 0f
                    )
                    edgeShadow(Color.Transparent)
                    ambientResponse(0.20f)
                    whitePoint(if (isDark) 0f else 0.05f)
                    contrast(if (isDark) 0.05f else 0.01f)
                    chromaMultiplier(if (isDark) 1.05f else 1.03f)
                    alpha(1f)
                }
            }
        }
    }

    /** Dialog / AlertDialog / BottomSheet / PreviewCard 样式（宽柔和模糊，极弱描边无刺眼白框） */
    @Composable
    fun alertStyle(
        mode: LiquidGlassMode = LocalLiquidGlassMode.current,
        colorScheme: ColorScheme = MaterialTheme.colorScheme
    ): GlassStyle {
        val isDark = colorScheme.surface.luminance() < 0.5f
        val container = if (isDark) colorScheme.surfaceContainer else colorScheme.surfaceContainerLowest
        val base = GlassStyle.regular.material3(containerColor = container)
        return remember(mode, colorScheme, isDark, container, base) {
            when (mode) {
                LiquidGlassMode.NONE -> solidFallbackStyle(container, colorScheme.outlineVariant, isDark)
                LiquidGlassMode.STANDARD -> base.then {
                    backgroundColor(container.copy(alpha = if (isDark) 0.88f else 0.92f))
                    fallbackColor(container)
                    tint(container.copy(alpha = if (isDark) 0.40f else 0.48f))
                    optics {
                        copy(
                            refractionStrength = 0.14f,
                            refractionHeightFraction = 0.10f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.ALERT_BLUR_STANDARD)
                        )
                    }
                    contentNormalBlend(0f)
                    chromaticAberrationStrength(0f)
                    specularIntensity(0f)
                    rimHighlight(intensity = 0f, width = 0.dp, sides = 0f)
                    edgeOutline(
                        color = Color.Transparent,
                        width = 0.dp,
                        topAndBottomStrength = 0f
                    )
                    edgeShadow(Color.Transparent)
                    ambientResponse(0.14f)
                    whitePoint(if (isDark) 0.02f else 0f)
                    chromaMultiplier(1.03f)
                    alpha(1f)
                }
                LiquidGlassMode.ULTRA -> base.then {
                    backgroundColor(container.copy(alpha = if (isDark) 0.80f else 0.86f))
                    fallbackColor(container)
                    tint(
                        if (isDark) {
                            lerp(container, colorScheme.primary, 0.04f).copy(alpha = 0.32f)
                        } else {
                            lerp(container, Color.White, 0.10f).copy(alpha = 0.38f)
                        }
                    )
                    optics {
                        copy(
                            refractionStrength = 0.18f,
                            refractionHeightFraction = 0.12f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.ALERT_BLUR_ULTRA),
                            refractionDetailIntensity = 0.32f
                        )
                    }
                    contentNormalBlend(0f)
                    chromaticAberrationStrength(0.03f)
                    chromaticAberrationMode(ChromaticAberrationMode.Simple)
                    surfaceProfile(SurfaceProfile.Squircle)
                    specularIntensity(0f)
                    rimHighlight(intensity = 0f, width = 0.dp, sides = 0f)
                    edgeOutline(
                        color = Color.Transparent,
                        width = 0.dp,
                        topAndBottomStrength = 0f
                    )
                    edgeShadow(Color.Transparent)
                    ambientResponse(0.24f)
                    whitePoint(if (isDark) 0.03f else 0.01f)
                    contrast(if (isDark) 0.05f else 0.02f)
                    alpha(1f)
                }
            }
        }
    }

    /** Snackbar 轻通透玻璃条样式（与全 App 胶囊统一的 surfaceContainerHigh 语义底，支持语义 tint 着色） */
    @Composable
    fun bannerStyle(
        mode: LiquidGlassMode = LocalLiquidGlassMode.current,
        colorScheme: ColorScheme = MaterialTheme.colorScheme,
        tint: Color? = null
    ): GlassStyle {
        val isDark = colorScheme.surface.luminance() < 0.5f
        val container = colorScheme.surfaceContainerHigh
        // 深色玻璃态适度压暗并提高底色与染色不透明度，抑制底部亮白文字透出同时保留玻璃质感
        val darkGlassContainer = lerp(container, Color.Black, 0.32f)
        val effectiveTint = tint ?: if (isDark) {
            darkGlassContainer.copy(alpha = 0.48f)
        } else {
            Color.White.copy(alpha = 0.36f)
        }
        val base = GlassStyle.regular.material3(containerColor = container, tint = tint)
        return remember(mode, colorScheme, tint, isDark, container, darkGlassContainer, effectiveTint, base) {
            when (mode) {
                LiquidGlassMode.NONE -> solidFallbackStyle(
                    container = tint?.let { lerp(container, it, 0.22f) } ?: container,
                    outline = colorScheme.outlineVariant,
                    isDark = isDark
                )
                LiquidGlassMode.STANDARD -> base.then {
                    backgroundColor(
                        if (isDark) darkGlassContainer.copy(alpha = 0.90f)
                        else container.copy(alpha = 0.86f)
                    )
                    fallbackColor(container)
                    this.tint(
                        effectiveTint.copy(
                            alpha = effectiveTint.alpha.coerceAtLeast(if (isDark) 0.46f else 0.24f)
                        )
                    )
                    optics {
                        copy(
                            refractionStrength = 0.18f,
                            refractionHeightFraction = 0.14f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.BANNER_BLUR_STANDARD)
                        )
                    }
                    chromaticAberrationStrength(0f)
                    surfaceProfile(SurfaceProfile.Circle)
                    specularIntensity(0f)
                    rimHighlight(intensity = 0f, width = 0.dp, sides = 0f)
                    edgeOutline(
                        color = Color.Transparent,
                        width = 0.dp,
                        topAndBottomStrength = 0f
                    )
                    edgeShadow(Color.Transparent)
                    ambientResponse(0.14f)
                    whitePoint(if (isDark) -0.10f else 0.05f)
                    chromaMultiplier(1.03f)
                    alpha(1f)
                }
                LiquidGlassMode.ULTRA -> base.then {
                    backgroundColor(
                        if (isDark) darkGlassContainer.copy(alpha = 0.88f)
                        else container.copy(alpha = 0.78f)
                    )
                    fallbackColor(container)
                    this.tint(
                        effectiveTint.copy(
                            alpha = effectiveTint.alpha.coerceAtLeast(if (isDark) 0.48f else 0.22f)
                        )
                    )
                    optics {
                        copy(
                            refractionStrength = 0.22f,
                            refractionHeightFraction = 0.16f,
                            blurRadius = OpticalSizeValue.Fixed(GlassStyleTokens.BANNER_BLUR_ULTRA)
                        )
                    }
                    chromaticAberrationStrength(0.05f)
                    chromaticAberrationMode(ChromaticAberrationMode.Simple)
                    surfaceProfile(SurfaceProfile.Circle)
                    specularIntensity(0f)
                    rimHighlight(intensity = 0f, width = 0.dp, sides = 0f)
                    edgeOutline(
                        color = Color.Transparent,
                        width = 0.dp,
                        topAndBottomStrength = 0f
                    )
                    edgeShadow(Color.Transparent)
                    whitePoint(if (isDark) -0.10f else 0.05f)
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
            color = outline.copy(alpha = if (isDark) 0.16f else 0.18f),
            width = if (container == Color.Transparent) 0.dp else 0.5.dp
        )
        edgeShadow(Color.Transparent)
        alpha(1f)
    }
}
