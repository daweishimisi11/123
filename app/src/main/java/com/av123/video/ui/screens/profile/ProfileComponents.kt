package com.av123.video.ui.screens.profile

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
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
import com.av123.video.data.repository.FavoriteGroup
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.screens.favorites.FavoriteCoverThumb
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.AppTypeScale
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.formatWatchDurationMs
import com.av123.video.ui.util.relativeTime
import com.av123.video.ui.util.rememberAppHaptics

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
        maxDigits <= 3 -> 20
        maxDigits == 4 -> 18
        else -> 15
    }
}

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
 * 空间概览融合卡片（B-1 内嵌柔光托盘版）：
 * - 顶部：本地空间身份、浅灰站点标签（123 / LTX）与今日观看时长入口；
 * - 底部：内嵌低对比微色调托盘，收敛观看历史 / 关注 / 收藏 / 离线 4 项数据快捷入口，
 *   三层底色递进（页面底 → 外卡柔粉渐变 → 内层微 tint 托盘/今日观看），避免纯白突兀。
 * - 不露出空切换按钮或占位文案，仅通过可选 [workspaceActionSlot] 为未来多空间预留挂点。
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
    workspaceActionSlot: (@Composable () -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val haptics = rememberAppHaptics()

    // 三层层次：页面底色(surface) → 外层默认空间渐变(更饱满) → 内层托盘/今日观看(带淡色，介于页面底与外卡之间)
    val outerStart = if (isDark) {
        lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.34f)
    } else {
        lerp(scheme.primaryContainer, scheme.surfaceContainerHigh, 0.22f)
    }
    val outerEnd = if (isDark) {
        scheme.surfaceContainerHigh
    } else {
        lerp(scheme.surfaceContainer, scheme.surfaceContainerHigh, 0.55f)
    }
    val outerBorder = scheme.primary.copy(alpha = if (isDark) 0.16f else 0.14f)
    val innerSurface = if (isDark) {
        lerp(scheme.surface, scheme.surfaceContainerLow, 0.72f)
    } else {
        lerp(scheme.surface, scheme.surfaceContainerLow, 0.65f)
    }
    val innerBorder = scheme.primary.copy(alpha = if (isDark) 0.12f else 0.08f)
    val dividerColor = scheme.primary.copy(alpha = if (isDark) 0.10f else 0.08f)
    val siteBadgeBg = if (isDark) Color(0xFF3A3A3F) else Color(0xFFECECEE)
    val siteBadgeBorder = if (isDark) Color.White.copy(alpha = 0.10f) else Color(0xFFD9DADF)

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

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(AppShapes.ExtraLarge)
            .background(
                Brush.linearGradient(
                    colors = listOf(outerStart, outerEnd)
                )
            )
            .border(
                width = 0.75.dp,
                color = outerBorder,
                shape = AppShapes.ExtraLarge
            )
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
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(scheme.primary.copy(alpha = if (isDark) 0.20f else 0.13f))
                    .border(
                        width = 0.8.dp,
                        color = scheme.primary.copy(alpha = if (isDark) 0.26f else 0.22f),
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = AppIcons.Person,
                    contentDescription = workspaceId,
                    tint = scheme.primary,
                    modifier = Modifier.size(22.dp)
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
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            if (workspaceActionSlot != null) {
                workspaceActionSlot()
                Spacer(Modifier.width(6.dp))
            }
            // 今日观看时长入口（与内层托盘采用同色系微色调底，避免纯白突兀）
            Row(
                modifier = Modifier
                    .clip(AppShapes.Medium)
                    .background(innerSurface)
                    .border(
                        width = 0.6.dp,
                        color = innerBorder,
                        shape = AppShapes.Medium
                    )
                    .clickable {
                        haptics.tick()
                        onOpenStats()
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = formatWatchDurationMs(todayWatchMs),
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontSize = AppTypeScale.Title,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                            platformStyle = PlatformTextStyle(includeFontPadding = false)
                        ),
                        color = scheme.primary,
                        maxLines = 1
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
                    tint = scheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        // 内嵌 1×4 柔光数据托盘
        Row(
            modifier = Modifier
                .padding(horizontal = 9.dp)
                .fillMaxWidth()
                .clip(AppShapes.Large)
                .background(innerSurface)
                .border(
                    width = 0.6.dp,
                    color = innerBorder,
                    shape = AppShapes.Large
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            metrics.forEachIndexed { index, item ->
                if (index > 0) {
                    Box(
                        modifier = Modifier
                            .width(0.6.dp)
                            .height(50.dp)
                            .background(dividerColor)
                    )
                }
                HeroQuickMetricCell(
                    item = item,
                    numberSizeSp = metricNumberSizeSp,
                    badgeRingColor = innerSurface,
                    modifier = Modifier.weight(1f)
                )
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
            .padding(horizontal = 2.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(scheme.primary.copy(alpha = if (isDark) 0.18f else 0.11f))
                    .border(
                        width = 0.5.dp,
                        color = scheme.primary.copy(alpha = if (isDark) 0.18f else 0.12f),
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = item.icon,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(24.dp)
                )
            }
            if (item.badgeCount > 0) {
                Box(
                    modifier = Modifier
                        .widthIn(min = 17.dp)
                        .height(17.dp)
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
                    Text(
                        text = if (item.badgeCount > 99) "99+" else item.badgeCount.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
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
        Spacer(Modifier.height(2.dp))
        Text(
            text = item.count.toString(),
            style = MaterialTheme.typography.titleLarge.copy(
                fontSize = numberSizeSp.sp,
                lineHeight = (numberSizeSp + 2).sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.3).sp,
                fontFeatureSettings = "tnum",
                platformStyle = PlatformTextStyle(includeFontPadding = false)
            ),
            color = scheme.onSurface,
            maxLines = 1
        )
        Text(
            text = item.label,
            style = MaterialTheme.typography.bodySmall.copy(
                fontSize = 13.5.sp,
                lineHeight = 16.sp,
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
                            Text(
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
        Text(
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
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.6f)
                .clip(AppShapes.Medium)
                .background(scheme.surfaceContainerHigh)
                .border(
                    width = 0.6.dp,
                    color = scheme.outlineVariant.copy(alpha = 0.32f),
                    shape = AppShapes.Medium
                )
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
            if (count > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(AppShapes.Small)
                        .background(Color.Black.copy(alpha = 0.58f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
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
