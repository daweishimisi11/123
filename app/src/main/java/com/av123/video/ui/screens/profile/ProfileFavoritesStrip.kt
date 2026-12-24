package com.av123.video.ui.screens.profile

import com.av123.video.ui.icons.AppIcons

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.model.FavoriteRecord
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.ui.screens.favorites.CoverCollage
import com.av123.video.ui.screens.favorites.FavoritesUiState
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.relativeTime
import com.av123.video.ui.util.rememberAppHaptics

/** 收藏夹横向区的自适应布局：0 内容 / 单卡铺满 / 两列均分 / 多卡横向滚动 */
internal enum class FavoritesStripLayout {
    EMPTY,
    SINGLE_FULL_WIDTH,
    TWO_COLUMN,
    HORIZONTAL_ROW
}

/**
 * 按「全部收藏」入口卡 + 自定义收藏夹数量选择布局：
 * - 无任何收藏与收藏夹：空态引导卡；
 * - 仅 1 张卡（无自定义收藏夹）：单卡横向铺满，避免右侧留白；
 * - 2 张卡（1 个收藏夹）：两列等宽均分；
 * - 3 张及以上：横向滚动固定宽卡。
 */
internal fun resolveFavoritesStripLayout(
    totalCards: Int,
    hasAnyContent: Boolean
): FavoritesStripLayout = when {
    !hasAnyContent -> FavoritesStripLayout.EMPTY
    totalCards <= 1 -> FavoritesStripLayout.SINGLE_FULL_WIDTH
    totalCards == 2 -> FavoritesStripLayout.TWO_COLUMN
    else -> FavoritesStripLayout.HORIZONTAL_ROW
}

/** 「我的收藏夹」横向封面区：全部收藏入口 + 现有收藏夹封面 */
@Composable
internal fun ProfileFavoritesSection(
    state: FavoritesUiState,
    onOpenOverview: () -> Unit,
    onOpenAll: () -> Unit,
    onOpenGroup: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = rememberAppHaptics()
    val hasAnyContent = state.records.isNotEmpty() || state.groups.isNotEmpty()
    val layout = resolveFavoritesStripLayout(
        totalCards = 1 + state.groups.size,
        hasAnyContent = hasAnyContent
    )
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.favorites_section_groups),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f)
            )
            if (state.loaded && hasAnyContent) {
                if (state.groups.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.favorites_group_total, state.groups.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(
                    onClick = {
                        haptics.tick()
                        onOpenOverview()
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.heightIn(min = 32.dp)
                ) {
                    Text(
                        text = stringResource(R.string.profile_favorites_view_all),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        when {
            !state.loaded -> {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 16.dp)
                        .fillMaxWidth()
                        .height(104.dp)
                        .clip(AppShapes.Large)
                        .background(appCardContainerColor())
                )
            }

            layout == FavoritesStripLayout.EMPTY -> {
                FavoritesEmptyCard(
                    onClick = onOpenOverview,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            layout == FavoritesStripLayout.SINGLE_FULL_WIDTH -> {
                val previews = remember(state.records) { state.records.take(4) }
                FavoritesAllWideCard(
                    count = state.records.size,
                    previews = previews,
                    lastFavoritedAt = state.totalLastFavoritedAt,
                    onClick = onOpenAll,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            layout == FavoritesStripLayout.TWO_COLUMN -> {
                val allPreviews = remember(state.records) { state.records.take(4) }
                val group = state.groups.first()
                val groupPreviews = remember(state.records, state.memberships, group.id) {
                    state.groupPreview(group.id)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FavoritesFolderCard(
                        title = stringResource(R.string.profile_favorites_all_title),
                        count = state.records.size,
                        previews = allPreviews,
                        onClick = onOpenAll,
                        modifier = Modifier.weight(1f)
                    )
                    FavoritesFolderCard(
                        title = group.name,
                        count = state.groupCount(group.id),
                        previews = groupPreviews,
                        onClick = { onOpenGroup(group.id) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            else -> {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item(key = "all") {
                        val previews = remember(state.records) { state.records.take(4) }
                        FavoritesFolderCard(
                            title = stringResource(R.string.profile_favorites_all_title),
                            count = state.records.size,
                            previews = previews,
                            onClick = onOpenAll,
                            modifier = Modifier.width(150.dp)
                        )
                    }
                    items(state.groups, key = { it.id }) { group ->
                        FavoritesFolderCard(
                            title = group.name,
                            count = state.groupCount(group.id),
                            previews = state.groupPreview(group.id),
                            onClick = { onOpenGroup(group.id) },
                            modifier = Modifier.width(150.dp)
                        )
                    }
                }
            }
        }
    }
}

/** 空态引导卡：0 收藏 / 0 收藏夹时保持整行饱满，不留下半屏空洞 */
@Composable
private fun FavoritesEmptyCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberAppHaptics()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(AppShapes.Large)
            .background(appCardContainerColor())
            .border(
                width = 1.dp,
                color = scheme.primary.copy(alpha = 0.14f),
                shape = AppShapes.Large
            )
            .clickable {
                haptics.tick()
                onClick()
            }
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(scheme.primary.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = AppIcons.FavoriteBorder,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.favorites_empty_title),
                style = MaterialTheme.typography.titleSmall,
                color = scheme.onSurface
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.favorites_empty_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant
            )
        }
        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = scheme.onSurfaceVariant
        )
    }
}

/** 无自定义收藏夹时的单卡横向铺满形态：左封面拼贴 + 右总数与最近收藏时间 */
@Composable
private fun FavoritesAllWideCard(
    count: Int,
    previews: List<FavoriteRecord>,
    lastFavoritedAt: Long?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberAppHaptics()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(AppShapes.Large)
            .background(appCardContainerColor())
            .clickable {
                haptics.tick()
                onClick()
            }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(108.dp)
                .aspectRatio(CoverUrlPolicy.STANDARD_COVER_ASPECT_RATIO)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(AppShapes.Medium)
                    .background(scheme.primary.copy(alpha = 0.12f))
            )
            CoverCollage(
                records = previews,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(end = 8.dp, bottom = 8.dp)
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.profile_favorites_all_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.favorites_group_count, count),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant
            )
            if (lastFavoritedAt != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        R.string.favorites_total_meta,
                        relativeTime(lastFavoritedAt)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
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

/** 收藏夹卡：2×2 封面拼贴 + 右下叠层底板（一眼区分收藏夹与单条视频）+ 名称/数量 */
@Composable
private fun FavoritesFolderCard(
    title: String,
    count: Int,
    previews: List<FavoriteRecord>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberAppHaptics()
    Column(
        modifier = modifier
            .clip(AppShapes.Large)
            .background(appCardContainerColor())
            .clickable {
                haptics.tick()
                onClick()
            }
            .padding(8.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(CoverUrlPolicy.STANDARD_COVER_ASPECT_RATIO)
        ) {
            // 叠层底板：向右下错位露出，与单条视频封面形成明确区分
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(AppShapes.Medium)
                    .background(scheme.primary.copy(alpha = 0.12f))
            )
            CoverCollage(
                records = previews,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(end = 8.dp, bottom = 8.dp)
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = scheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = stringResource(R.string.favorites_group_count, count),
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
    }
}
