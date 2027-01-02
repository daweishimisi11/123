package com.av123.video.ui.screens.profile

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import com.av123.video.R
import com.av123.video.data.model.FavoriteRecord
import com.av123.video.data.prefs.LiquidGlassMode
import com.av123.video.data.repository.FavoriteGroup
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.screens.about.NewVersionBeamBadge
import com.av123.video.ui.screens.favorites.FavoriteCoverThumb
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.AppTypeScale
import com.av123.video.ui.theme.LocalLiquidGlassMode
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.components.RollingDurationText
import com.av123.video.ui.components.RollingNumberText
import com.av123.video.ui.components.appGlassBackdropBlur
import com.av123.video.ui.util.relativeTime
import com.av123.video.ui.util.rememberAppHaptics
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

/** 「我的收藏夹」横向区渲染形态（纯函数输出，便于单测验证边界态） */
internal enum class FavoritesShelfMode {
    EMPTY,
    ALL_ONLY,
    PAIR,
    CAROUSEL
}

internal fun resolveFavoritesShelfMode(
    totalCount: Int,
    groupCount: Int,
    ungroupedCount: Int = 0
): FavoritesShelfMode = when {
    totalCount <= 0 && groupCount <= 0 -> FavoritesShelfMode.EMPTY
    groupCount <= 0 -> FavoritesShelfMode.ALL_ONLY
    groupCount == 1 && ungroupedCount > 0 -> FavoritesShelfMode.PAIR
    else -> FavoritesShelfMode.CAROUSEL
}

/** 收藏夹展示项模型：统一表达全部 / 指定收藏夹 / 未分组 */
internal data class ProfileFolderTileModel(
    val key: String,
    val title: String,
    val count: Int,
    val previews: List<FavoriteRecord>,
    val filter: String,
    val groupId: Long? = null
)

/**
 * 按四项核心数据中的最大位数统一计算字号（sp），
 * 确保四个数字在任意量级下保持视觉字号一致且大位数不拥挤。
 */
internal fun resolveHeroMetricNumberSizeSp(vararg counts: Int): Int {
    val maxDigits = counts.maxOfOrNull { abs(it).toString().length } ?: 1
    return when {
        maxDigits <= 3 -> 19
        maxDigits == 4 -> 17
        else -> 14
    }
}

/** 光学玻璃高光描边：顶部亮高光、底部柔和收边，与悬浮底栏保持同一视觉语言 */
private fun profileGlassRimBrush(
    isDark: Boolean,
    outlineVariant: Color
): Brush = Brush.verticalGradient(
    colors = if (isDark) {
        listOf(
            Color.White.copy(alpha = 0.08f),
            outlineVariant.copy(alpha = 0.14f),
            Color.White.copy(alpha = 0.02f)
        )
    } else {
        listOf(
            Color.White.copy(alpha = 0.56f),
            outlineVariant.copy(alpha = 0.22f),
            outlineVariant.copy(alpha = 0.12f)
        )
    }
)

/** 融合卡片内的单个数据快捷入口模型 */
private data class HeroQuickMetricItem(
    val icon: ImageVector,
    val label: String,
    val count: Int,
    val onClick: () -> Unit,
    val badgeCount: Int = 0,
    val badgeIsError: Boolean = false
)

/**
 * 空间概览融合卡片（B-3 弥散光晕 + 光学毛玻璃 + 滚动微视差）：
 * - 底层 Canvas 绘制主题色驱动的三团低饱和弥散光晕，并仅在绘制阶段读取 [scrollProgressProvider]
 *   实现滑动微视差（静止 0 开销，滑动不触发重组）；
 * - 顶层「今日观看」胶囊与内嵌 1×4 快捷托盘通过 [hazeBlur] 模糊底层光晕并配顶部高光光学描边，
 *   静止与滑动均呈现通透细腻的三层质感；
 * - 站点标签（123 / LTX）采用低透明暖调中性色，自然融入卡片底色并跟随动态取色。
 */
@Composable
internal fun WorkspaceOverviewCard(
    workspaceName: String,
    workspaceSubtitle: String,
    todayWatchMs: Long,
    historyCount: Int,
    followedCount: Int,
    favoriteCount: Int,
    offlineCount: Int,
    activeDownloadCount: Int,
    failedDownloadCount: Int,
    onOpenStats: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenFollowed: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenDownloads: () -> Unit,
    modifier: Modifier = Modifier,
    workspaceId: String = "default",
    siteBadges: List<String> = emptyList(),
    scrollProgressProvider: () -> Float = { 0f },
    workspaceActionSlot: (@Composable () -> Unit)? = null,
    availableUpdateVersion: String? = null,
    onOpenUpdate: (() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val glassMode = LocalLiquidGlassMode.current
    val useInnerBlur = glassMode != LiquidGlassMode.NONE
    val haptics = rememberAppHaptics()
    val cardHazeState = rememberHazeState()

    val outerStart = if (isDark) {
        lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.30f)
    } else {
        lerp(scheme.primaryContainer, scheme.surfaceContainerHigh, 0.28f)
    }
    val outerEnd = if (isDark) {
        scheme.surfaceContainer
    } else {
        lerp(scheme.surfaceContainerLow, scheme.surfaceContainer, 0.65f)
    }
    val outerBorder = scheme.outlineVariant.copy(alpha = if (isDark) 0.14f else 0.20f)

    // 弥散光晕色全部跟随主题动态取色，浅深色均保持低饱和柔和层次
    val orbPrimary = if (isDark) {
        lerp(scheme.primary, scheme.primaryContainer, 0.35f).copy(alpha = 0.42f)
    } else {
        lerp(scheme.primary, scheme.primaryContainer, 0.55f).copy(alpha = 0.38f)
    }
    val orbWarm = if (isDark) {
        lerp(scheme.tertiary, scheme.secondaryContainer, 0.35f).copy(alpha = 0.34f)
    } else {
        lerp(scheme.tertiaryContainer, Color(0xFFFFD6C4), 0.48f).copy(alpha = 0.56f)
    }
    val orbAccent = if (isDark) {
        scheme.secondary.copy(alpha = 0.24f)
    } else {
        lerp(scheme.secondaryContainer, scheme.tertiaryContainer, 0.4f).copy(alpha = 0.42f)
    }

    // 内层磨砂色调：微带暖粉/深玫底色，避免纯白突兀，同时保留明暗透光层次
    val innerBase = if (isDark) {
        lerp(scheme.surface, scheme.surfaceContainerLow, 0.85f)
    } else {
        lerp(scheme.surface, scheme.surfaceContainerLow, 0.65f)
    }
    val innerHazeStyle = remember(innerBase, isDark) {
        HazeBlurStyle {
            backgroundColor(innerBase)
            colorEffects(
                listOf(
                    HazeColorEffect.tint(innerBase.copy(alpha = if (isDark) 0.48f else 0.54f))
                )
            )
            blurRadius(22.dp)
            noiseFactor(0.03f)
        }
    }
    val rimBrush = remember(isDark, scheme.outlineVariant) {
        profileGlassRimBrush(isDark, scheme.outlineVariant)
    }
    val dividerColor = scheme.onSurface.copy(alpha = if (isDark) 0.09f else 0.07f)
    // 半透明暖调中性标签，自然吸收底卡色温而不发冷灰突兀
    val siteBadgeBg = scheme.onSurface.copy(alpha = if (isDark) 0.11f else 0.07f)
    val siteBadgeBorder = scheme.onSurface.copy(alpha = if (isDark) 0.10f else 0.09f)

    val metricNumberSizeSp = remember(historyCount, followedCount, favoriteCount, offlineCount) {
        resolveHeroMetricNumberSizeSp(historyCount, followedCount, favoriteCount, offlineCount)
    }
    val downloadBadgeCount = when {
        failedDownloadCount > 0 -> failedDownloadCount
        activeDownloadCount > 0 -> activeDownloadCount
        else -> 0
    }
    val metrics = listOf(
        HeroQuickMetricItem(
            icon = AppIcons.History,
            label = stringResource(R.string.profile_quick_short_history),
            count = historyCount,
            onClick = onOpenHistory
        ),
        HeroQuickMetricItem(
            icon = AppIcons.Stars,
            label = stringResource(R.string.profile_quick_short_followed),
            count = followedCount,
            onClick = onOpenFollowed
        ),
        HeroQuickMetricItem(
            icon = AppIcons.FavoriteBorder,
            label = stringResource(R.string.profile_quick_short_favorites),
            count = favoriteCount,
            onClick = onOpenFavorites
        ),
        HeroQuickMetricItem(
            icon = AppIcons.FileDownload,
            label = stringResource(R.string.profile_quick_short_downloads),
            count = offlineCount,
            badgeCount = downloadBadgeCount,
            badgeIsError = failedDownloadCount > 0,
            onClick = onOpenDownloads
        )
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(AppShapes.ExtraLarge)
            .border(
                width = 0.75.dp,
                color = outerBorder,
                shape = AppShapes.ExtraLarge
            )
    ) {
        // 底层背景 + 弥散光晕（仅此层作为 cardHazeState 光源，绘制阶段读取滚动进度做视差）
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .hazeSource(state = cardHazeState, zIndex = 0f)
        ) {
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(outerStart, outerEnd),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height)
                )
            )
            val progress = scrollProgressProvider().coerceIn(0f, 1f)
            val w = size.width
            val h = size.height

            val c1 = Offset(
                x = w * 0.14f + 48.dp.toPx() * progress,
                y = h * 0.16f + 22.dp.toPx() * progress
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(orbPrimary, Color.Transparent),
                    center = c1,
                    radius = w * 0.48f
                ),
                radius = w * 0.48f,
                center = c1
            )

            val c2 = Offset(
                x = w * 0.88f - 44.dp.toPx() * progress,
                y = h * 0.86f - 20.dp.toPx() * progress
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(orbWarm, Color.Transparent),
                    center = c2,
                    radius = w * 0.50f
                ),
                radius = w * 0.50f,
                center = c2
            )

            val c3 = Offset(
                x = w * 0.52f - 26.dp.toPx() * progress,
                y = h * 0.56f + 18.dp.toPx() * progress
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(orbAccent, Color.Transparent),
                    center = c3,
                    radius = w * 0.38f
                ),
                radius = w * 0.38f,
                center = c3
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 9.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, top = 13.dp, bottom = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(scheme.primary.copy(alpha = if (isDark) 0.18f else 0.12f))
                        .border(
                            width = 0.8.dp,
                            color = scheme.primary.copy(alpha = if (isDark) 0.24f else 0.18f),
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = AppIcons.Person,
                        contentDescription = workspaceId,
                        tint = scheme.primary,
                        modifier = Modifier.size(21.dp)
                    )
                }
                Spacer(Modifier.width(11.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = workspaceName,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold
                            ),
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (siteBadges.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                siteBadges.forEach { badge ->
                                    Box(
                                        modifier = Modifier
                                            .clip(AppShapes.Small)
                                            .background(siteBadgeBg)
                                            .border(
                                                width = 0.5.dp,
                                                color = siteBadgeBorder,
                                                shape = AppShapes.Small
                                            )
                                            .padding(horizontal = 5.dp, vertical = 1.5.dp)
                                    ) {
                                        Text(
                                            text = badge,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                platformStyle = PlatformTextStyle(includeFontPadding = false)
                                            ),
                                            color = scheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = workspaceSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant.copy(alpha = 0.88f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!availableUpdateVersion.isNullOrBlank()) {
                        Spacer(Modifier.height(5.dp))
                        NewVersionBeamBadge(
                            version = availableUpdateVersion,
                            onClick = if (onOpenUpdate != null) {
                                {
                                    haptics.tick()
                                    onOpenUpdate()
                                }
                            } else {
                                null
                            }
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                if (workspaceActionSlot != null) {
                    workspaceActionSlot()
                    Spacer(Modifier.width(6.dp))
                }
                // 今日观看时长入口（毛玻璃 + 光学描边；NONE 档跳过模糊回退半透明底色）
                Row(
                    modifier = Modifier
                        .clip(AppShapes.Medium)
                        .then(
                            if (useInnerBlur) {
                                Modifier.hazeBlur(
                                    input = HazeInput.Sources(cardHazeState),
                                    style = innerHazeStyle
                                )
                            } else {
                                Modifier.background(innerBase.copy(alpha = if (isDark) 0.88f else 0.92f))
                            }
                        )
                        .border(
                            width = 0.8.dp,
                            brush = rimBrush,
                            shape = AppShapes.Medium
                        )
                        .clickable {
                            haptics.tick()
                            onOpenStats()
                        }
                        .padding(start = 10.dp, end = 7.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(horizontalAlignment = Alignment.End) {
                        RollingDurationText(
                            ms = todayWatchMs,
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontSize = AppTypeScale.Title,
                                fontWeight = FontWeight.SemiBold,
                                platformStyle = PlatformTextStyle(includeFontPadding = false)
                            ),
                            color = scheme.primary
                        )
                        Spacer(Modifier.height(1.dp))
                        Text(
                            text = stringResource(R.string.workspace_today_watch),
                            style = MaterialTheme.typography.labelSmall.copy(
                                platformStyle = PlatformTextStyle(includeFontPadding = false)
                            ),
                            color = scheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                    Icon(
                        imageVector = AppIcons.ChevronRight,
                        contentDescription = null,
                        tint = scheme.onSurfaceVariant.copy(alpha = 0.72f),
                        modifier = Modifier.size(15.dp)
                    )
                }
            }

            // 内嵌 1×4 光学毛玻璃数据托盘（NONE 档跳过模糊回退半透明底色）
            Row(
                modifier = Modifier
                    .padding(horizontal = 9.dp)
                    .fillMaxWidth()
                    .clip(AppShapes.Large)
                    .then(
                        if (useInnerBlur) {
                            Modifier.hazeBlur(
                                input = HazeInput.Sources(cardHazeState),
                                style = innerHazeStyle
                            )
                        } else {
                            Modifier.background(innerBase.copy(alpha = if (isDark) 0.88f else 0.92f))
                        }
                    )
                    .border(
                        width = 0.8.dp,
                        brush = rimBrush,
                        shape = AppShapes.Large
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                metrics.forEachIndexed { index, item ->
                    if (index > 0) {
                        Box(
                            modifier = Modifier
                                .width(0.6.dp)
                                .height(42.dp)
                                .background(dividerColor)
                        )
                    }
                    HeroQuickMetricCell(
                        item = item,
                        numberSizeSp = metricNumberSizeSp,
                        badgeRingColor = innerBase,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroQuickMetricCell(
    item: HeroQuickMetricItem,
    numberSizeSp: Int,
    badgeRingColor: Color,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val haptics = rememberAppHaptics()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = Motion.PressSpring,
        label = "heroMetricScale"
    )

    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(AppShapes.Medium)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = {
                    haptics.tick()
                    item.onClick()
                }
            )
            .padding(horizontal = 2.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(scheme.primary.copy(alpha = if (isDark) 0.16f else 0.11f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = item.icon,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(19.dp)
                )
            }
            if (item.badgeCount > 0) {
                Box(
                    modifier = Modifier
                        .widthIn(min = 16.dp)
                        .height(16.dp)
                        .clip(CircleShape)
                        .background(if (item.badgeIsError) scheme.error else scheme.primary)
                        .border(
                            width = 1.5.dp,
                            color = badgeRingColor,
                            shape = CircleShape
                        )
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    RollingNumberText(
                        text = if (item.badgeCount > 99) "99+" else item.badgeCount.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 9.5.sp,
                            lineHeight = 11.sp,
                            fontWeight = FontWeight.Bold,
                            platformStyle = PlatformTextStyle(includeFontPadding = false)
                        ),
                        color = if (item.badgeIsError) scheme.onError else scheme.onPrimary,
                        maxLines = 1
                    )
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        RollingNumberText(
            text = item.count.toString(),
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = numberSizeSp.sp,
                lineHeight = (numberSizeSp + 3).sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.2).sp,
                platformStyle = PlatformTextStyle(includeFontPadding = false)
            ),
            color = scheme.onSurface,
            maxLines = 1
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = item.label,
            style = MaterialTheme.typography.bodySmall.copy(
                fontSize = 12.5.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.Medium,
                platformStyle = PlatformTextStyle(includeFontPadding = false)
            ),
            color = scheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * 「我的收藏夹」横向封面区：
 * 针对 0 收藏 / 有收藏无文件夹 / 1 个文件夹 / 多个文件夹四种数据量自适应排布，
 * 封面采用顶部叠层文件夹轮廓 + 16:10 拼贴框，直观区分于单条视频。
 */
@Composable
internal fun ProfileFavoritesShelf(
    records: List<FavoriteRecord>,
    groups: List<FavoriteGroup>,
    memberships: Map<String, Set<Long>>,
    groupCountOf: (Long) -> Int,
    groupPreviewOf: (Long, Int) -> List<FavoriteRecord>,
    ungroupedCount: Int,
    ungroupedPreviews: List<FavoriteRecord>,
    onOpenOverview: () -> Unit,
    onOpenAll: () -> Unit,
    onOpenUngrouped: () -> Unit,
    onOpenGroup: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberAppHaptics()
    val mode = resolveFavoritesShelfMode(records.size, groups.size, ungroupedCount)
    val allLabel = stringResource(R.string.profile_favorites_all_card)
    val ungroupedLabel = stringResource(R.string.favorites_ungrouped_label)

    Column(modifier = modifier.fillMaxWidth()) {
        // 标题行直接落于页面背景，字色、字号、左缩进与「数据与状态」分组标题对齐
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.profile_section_favorites),
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = FontWeight.SemiBold
                ),
                color = scheme.primary,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp)
            )
            if (records.isNotEmpty() || groups.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .clip(AppShapes.Small)
                        .clickable {
                            haptics.tick()
                            onOpenOverview()
                        }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.profile_favorites_manage_action),
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant
                    )
                    Icon(
                        imageVector = AppIcons.ChevronRight,
                        contentDescription = null,
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        when (mode) {
            FavoritesShelfMode.EMPTY -> {
                Row(
                    modifier = Modifier
                        .padding(horizontal = 16.dp)
                        .fillMaxWidth()
                        .clip(AppShapes.Large)
                        .border(
                            width = 1.dp,
                            color = scheme.outlineVariant.copy(alpha = 0.5f),
                            shape = AppShapes.Large
                        )
                        .clickable {
                            haptics.tick()
                            onOpenAll()
                        }
                        .padding(horizontal = 16.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(AppShapes.Medium)
                            .background(scheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = AppIcons.VideoLibraryOutline,
                            contentDescription = null,
                            tint = scheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.profile_favorites_empty_title),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = scheme.onSurface
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.profile_favorites_empty_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }
            }

            FavoritesShelfMode.ALL_ONLY -> {
                val lastAt = records.firstOrNull()?.favoritedAt
                Card(
                    onClick = {
                        haptics.tick()
                        onOpenAll()
                    },
                    shape = AppShapes.Large,
                    colors = CardDefaults.cardColors(containerColor = appCardContainerColor()),
                    border = BorderStroke(0.6.dp, scheme.outlineVariant.copy(alpha = 0.35f)),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                    modifier = Modifier
                        .padding(horizontal = 16.dp)
                        .fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.width(116.dp)) {
                            StackedFolderFrame(previews = records.take(4), count = records.size)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = allLabel,
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontSize = AppTypeScale.BodyLarge,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = scheme.onSurface
                            )
                            Spacer(Modifier.height(4.dp))
                            RollingNumberText(
                                text = stringResource(R.string.profile_favorites_item_count, records.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant
                            )
                            if (lastAt != null) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = stringResource(
                                        R.string.favorites_total_meta,
                                        relativeTime(lastAt)
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant.copy(alpha = 0.85f)
                                )
                            }
                        }
                        Icon(
                            imageVector = AppIcons.ChevronRight,
                            contentDescription = null,
                            tint = scheme.onSurfaceVariant
                        )
                    }
                }
            }

            FavoritesShelfMode.PAIR -> {
                val singleGroup = groups.first()
                val firstTile = ProfileFolderTileModel(
                    key = "group_${singleGroup.id}",
                    title = singleGroup.name,
                    count = groupCountOf(singleGroup.id),
                    previews = groupPreviewOf(singleGroup.id, 4),
                    filter = "group",
                    groupId = singleGroup.id
                )
                val secondTile = ProfileFolderTileModel(
                    key = "ungrouped",
                    title = ungroupedLabel,
                    count = ungroupedCount,
                    previews = ungroupedPreviews.take(4),
                    filter = "ungrouped"
                )
                Row(
                    modifier = Modifier
                        .padding(horizontal = 16.dp)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    listOf(firstTile, secondTile).forEach { tile ->
                        ProfileFolderTile(
                            tile = tile,
                            onClick = {
                                haptics.tick()
                                when {
                                    tile.groupId != null -> onOpenGroup(tile.groupId)
                                    else -> onOpenUngrouped()
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            FavoritesShelfMode.CAROUSEL -> {
                val tiles = remember(groups, records, memberships, ungroupedCount, ungroupedLabel) {
                    buildList {
                        groups.forEach { group ->
                            add(
                                ProfileFolderTileModel(
                                    key = "group_${group.id}",
                                    title = group.name,
                                    count = groupCountOf(group.id),
                                    previews = groupPreviewOf(group.id, 4),
                                    filter = "group",
                                    groupId = group.id
                                )
                            )
                        }
                        if (ungroupedCount > 0) {
                            add(
                                ProfileFolderTileModel(
                                    key = "ungrouped",
                                    title = ungroupedLabel,
                                    count = ungroupedCount,
                                    previews = ungroupedPreviews.take(4),
                                    filter = "ungrouped"
                                )
                            )
                        }
                    }
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(tiles, key = { it.key }) { tile ->
                        ProfileFolderTile(
                            tile = tile,
                            onClick = {
                                haptics.tick()
                                when {
                                    tile.groupId != null -> onOpenGroup(tile.groupId)
                                    tile.filter == "ungrouped" -> onOpenUngrouped()
                                    else -> onOpenAll()
                                }
                            },
                            modifier = Modifier.width(152.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileFolderTile(
    tile: ProfileFolderTileModel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(AppShapes.Medium)
            .clickable(onClick = onClick)
    ) {
        StackedFolderFrame(previews = tile.previews, count = tile.count)
        Spacer(Modifier.height(7.dp))
        Text(
            text = tile.title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
        RollingNumberText(
            text = stringResource(R.string.profile_favorites_item_count, tile.count),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
    }
}

/**
 * 叠层文件夹封面框：顶部一条内缩的淡色叠层，下方 16:10 圆角封面拼贴，
 * 视觉上与单条视频缩略图明显区分。
 */
@Composable
private fun StackedFolderFrame(
    previews: List<FavoriteRecord>,
    count: Int
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    Column(modifier = Modifier.fillMaxWidth()) {
        // 顶部文件夹叠层“舌片”，提高对比度并保留细微间隙，使叠层轮廓在浅深色下都清晰可辨
        Box(
            modifier = Modifier
                .padding(horizontal = 14.dp)
                .fillMaxWidth()
                .height(5.dp)
                .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                .background(scheme.outlineVariant.copy(alpha = if (isDark) 0.58f else 0.56f))
        )
        Spacer(Modifier.height(1.5.dp))
        val coverHazeState = rememberHazeState()
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.6f)
                .clip(AppShapes.Medium)
                .background(scheme.surfaceContainerHigh)
                .border(
                    width = 0.5.dp,
                    color = scheme.outlineVariant.copy(alpha = 0.18f),
                    shape = AppShapes.Medium
                )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(state = coverHazeState, zIndex = 0f)
            ) {
                when {
                    previews.isEmpty() -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = AppIcons.Folder,
                                contentDescription = null,
                                tint = scheme.onSurfaceVariant.copy(alpha = 0.55f),
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    previews.size == 1 -> {
                        FavoriteCoverThumb(
                            record = previews[0],
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    previews.size == 2 -> {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(1.5.dp)
                        ) {
                            FavoriteCoverThumb(
                                record = previews[0],
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                            FavoriteCoverThumb(
                                record = previews[1],
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                        }
                    }
                    else -> {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(1.5.dp)
                        ) {
                            repeat(2) { row ->
                                Row(
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(1.5.dp)
                                ) {
                                    repeat(2) { col ->
                                        val rec = previews.getOrNull(row * 2 + col)
                                        FavoriteCoverThumb(
                                            record = rec,
                                            modifier = Modifier.weight(1f).fillMaxHeight()
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (count > 0) {
                val badgeBlurStyle = remember {
                    HazeBlurStyle {
                        backgroundColor(Color.Black.copy(alpha = 0.44f))
                        colorEffects(
                            listOf(HazeColorEffect.tint(Color.Black.copy(alpha = 0.34f)))
                        )
                        blurRadius(12.dp)
                        noiseFactor(0.02f)
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(AppShapes.Small)
                        .appGlassBackdropBlur(
                            hazeState = coverHazeState,
                            style = badgeBlurStyle,
                            fallbackColor = Color.Black.copy(alpha = 0.68f),
                        )
                        .border(
                            width = 0.5.dp,
                            color = Color.White.copy(alpha = 0.10f),
                            shape = AppShapes.Small
                        )
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    RollingNumberText(
                        text = count.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = AppTypeScale.Caption,
                            fontWeight = FontWeight.Medium
                        ),
                        color = Color.White,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
