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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    groupCount: Int
): FavoritesShelfMode = when {
    totalCount <= 0 && groupCount <= 0 -> FavoritesShelfMode.EMPTY
    groupCount <= 0 -> FavoritesShelfMode.ALL_ONLY
    groupCount == 1 -> FavoritesShelfMode.PAIR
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
 * 空间概览卡片：轻量、通透的本地空间身份条 + 今日观看时长入口。
 * - 浅色下采用极淡粉调渐变过渡，深色下压低 primaryContainer 饱和度避免闷重；
 * - 不露出空切换按钮或占位文案，仅通过可选 [workspaceActionSlot] 为未来多空间预留挂点。
 */
@Composable
internal fun WorkspaceOverviewCard(
    workspaceName: String,
    workspaceSubtitle: String,
    todayWatchMs: Long,
    onOpenStats: () -> Unit,
    modifier: Modifier = Modifier,
    workspaceId: String = "default",
    workspaceActionSlot: (@Composable () -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val startWash = scheme.primaryContainer.copy(alpha = if (isDark) 0.24f else 0.44f)
    val endWash = scheme.surfaceContainerLow
    val haptics = rememberAppHaptics()

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(AppShapes.ExtraLarge)
            .background(
                Brush.horizontalGradient(
                    colors = listOf(startWash, endWash)
                )
            )
            .border(
                width = 0.7.dp,
                color = scheme.outlineVariant.copy(alpha = 0.4f),
                shape = AppShapes.ExtraLarge
            )
            .padding(horizontal = 16.dp, vertical = 15.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(scheme.primary.copy(alpha = if (isDark) 0.22f else 0.12f))
                    .border(
                        width = 0.8.dp,
                        color = scheme.primary.copy(alpha = 0.2f),
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = AppIcons.Person,
                    contentDescription = workspaceId,
                    tint = scheme.primary,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = workspaceName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = workspaceSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(10.dp))
            if (workspaceActionSlot != null) {
                workspaceActionSlot()
                Spacer(Modifier.width(8.dp))
            }
            // 今日观看时长轻量读数，点击直达统计页
            Column(
                modifier = Modifier
                    .clip(AppShapes.Medium)
                    .clickable {
                        haptics.tick()
                        onOpenStats()
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = formatWatchDurationMs(todayWatchMs),
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontSize = AppTypeScale.Title,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = scheme.primary,
                    maxLines = 1
                )
                Text(
                    text = stringResource(R.string.workspace_today_watch),
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * 一行 4 快捷入口：直接落于页面背景，克制使用统一 tonal 图标底块，
 * 仅在存在进行中或失败下载任务时展示轻量角标。
 */
@Composable
internal fun ProfileQuickActionsRow(
    activeDownloadCount: Int,
    failedDownloadCount: Int,
    onOpenHistory: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenStats: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        QuickActionItem(
            icon = AppIcons.History,
            label = stringResource(R.string.profile_quick_history),
            onClick = onOpenHistory,
            modifier = Modifier.weight(1f)
        )
        QuickActionItem(
            icon = AppIcons.FavoriteBorder,
            label = stringResource(R.string.profile_quick_favorites),
            onClick = onOpenFavorites,
            modifier = Modifier.weight(1f)
        )
        QuickActionItem(
            icon = AppIcons.FileDownload,
            label = stringResource(R.string.profile_quick_downloads),
            badgeCount = when {
                failedDownloadCount > 0 -> failedDownloadCount
                activeDownloadCount > 0 -> activeDownloadCount
                else -> 0
            },
            badgeIsError = failedDownloadCount > 0,
            onClick = onOpenDownloads,
            modifier = Modifier.weight(1f)
        )
        QuickActionItem(
            icon = AppIcons.QueryStats,
            label = stringResource(R.string.profile_quick_stats),
            onClick = onOpenStats,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun QuickActionItem(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badgeCount: Int = 0,
    badgeIsError: Boolean = false
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberAppHaptics()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = Motion.PressSpring,
        label = "quickActionScale"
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
                    onClick()
                }
            )
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(AppShapes.Large)
                    .background(appCardContainerColor())
                    .border(
                        width = 0.6.dp,
                        color = scheme.outlineVariant.copy(alpha = 0.32f),
                        shape = AppShapes.Large
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }
            if (badgeCount > 0) {
                Box(
                    modifier = Modifier
                        .padding(2.dp)
                        .widthIn(min = 17.dp)
                        .height(17.dp)
                        .clip(CircleShape)
                        .background(if (badgeIsError) scheme.error else scheme.primary)
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (badgeCount > 99) "99+" else badgeCount.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = AppTypeScale.Caption),
                        color = if (badgeIsError) scheme.onError else scheme.onPrimary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = scheme.onSurface,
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
    onOpenAll: () -> Unit,
    onOpenUngrouped: () -> Unit,
    onOpenGroup: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberAppHaptics()
    val mode = resolveFavoritesShelfMode(records.size, groups.size)
    val allLabel = stringResource(R.string.profile_favorites_all_card)
    val ungroupedLabel = stringResource(R.string.favorites_ungrouped_label)

    Column(modifier = modifier.fillMaxWidth()) {
        // 标题行直接落于页面背景
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.profile_section_favorites),
                style = MaterialTheme.typography.titleSmall.copy(
                    fontSize = AppTypeScale.BodyLarge,
                    fontWeight = FontWeight.SemiBold
                ),
                color = scheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (records.isNotEmpty() || groups.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .clip(AppShapes.Small)
                        .clickable {
                            haptics.tick()
                            onOpenAll()
                        }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.profile_favorites_all_action, records.size),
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

        Spacer(Modifier.height(10.dp))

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
                val secondTile = if (ungroupedCount > 0) {
                    ProfileFolderTileModel(
                        key = "ungrouped",
                        title = ungroupedLabel,
                        count = ungroupedCount,
                        previews = ungroupedPreviews.take(4),
                        filter = "ungrouped"
                    )
                } else {
                    ProfileFolderTileModel(
                        key = "all",
                        title = allLabel,
                        count = records.size,
                        previews = records.take(4),
                        filter = "all"
                    )
                }
                val firstTile = ProfileFolderTileModel(
                    key = "group_${singleGroup.id}",
                    title = singleGroup.name,
                    count = groupCountOf(singleGroup.id),
                    previews = groupPreviewOf(singleGroup.id, 4),
                    filter = "group",
                    groupId = singleGroup.id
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
                                    tile.filter == "ungrouped" -> onOpenUngrouped()
                                    else -> onOpenAll()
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
