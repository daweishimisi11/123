package com.av123.video.ui.screens.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.model.FavoriteRecord
import com.av123.video.data.repository.FavoriteGroup
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.screens.favorites.CoverCollage
import com.av123.video.ui.screens.favorites.FavoritesUiState
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.rememberAppHaptics

private val FOLDER_CARD_WIDTH = 164.dp
private val FOLDER_COLLAGE_HEIGHT = 106.dp

/**
 * 「我的收藏夹」横向封面区：
 * - 0 个收藏夹：整条空态引导横幅（点击进收藏总览创建/整理），不留右侧空洞；
 * - 1 个收藏夹：与「全部收藏」并排成双列等宽卡，填满整行；
 * - 多个收藏夹：横向滑动列表（首卡「全部收藏」+ 各收藏夹叠层拼贴卡）。
 */
@Composable
internal fun ProfileFavoritesSection(
    state: FavoritesUiState,
    onOpenOverview: () -> Unit,
    onOpenAll: () -> Unit,
    onOpenGroup: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = rememberAppHaptics()
    Column(modifier = modifier.fillMaxWidth()) {
        ProfileSectionHeader(
            title = stringResource(R.string.favorites_section_groups),
            actionLabel = stringResource(R.string.profile_favorites_view_all),
            onAction = {
                haptics.tick()
                onOpenOverview()
            },
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Spacer(Modifier.height(12.dp))

        when {
            state.groups.isEmpty() -> EmptyFolderBanner(
                favoriteCount = state.records.size,
                onClick = {
                    haptics.tick()
                    onOpenOverview()
                },
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            state.groups.size == 1 -> {
                val group = state.groups.first()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AllFavoritesCard(
                        count = state.records.size,
                        previews = state.records.take(4),
                        onClick = {
                            haptics.tick()
                            onOpenAll()
                        },
                        modifier = Modifier.weight(1f)
                    )
                    FolderStackCard(
                        group = group,
                        previews = state.groupPreview(group.id, limit = 4),
                        count = state.groupCount(group.id),
                        onClick = {
                            haptics.tick()
                            onOpenGroup(group.id)
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            else -> LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "all_favorites") {
                    AllFavoritesCard(
                        count = state.records.size,
                        previews = state.records.take(4),
                        onClick = {
                            haptics.tick()
                            onOpenAll()
                        },
                        modifier = Modifier.width(FOLDER_CARD_WIDTH)
                    )
                }
                items(state.groups, key = { it.id }) { group ->
                    FolderStackCard(
                        group = group,
                        previews = state.groupPreview(group.id, limit = 4),
                        count = state.groupCount(group.id),
                        onClick = {
                            haptics.tick()
                            onOpenGroup(group.id)
                        },
                        modifier = Modifier.width(FOLDER_CARD_WIDTH)
                    )
                }
            }
        }
    }
}

/** 0 收藏夹引导横幅：紧凑单行，说明价值并直达收藏总览整理入口 */
@Composable
private fun EmptyFolderBanner(
    favoriteCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(AppShapes.Large)
            .clickable(onClick = onClick),
        shape = AppShapes.Large,
        color = appCardContainerColor(),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(AppShapes.Medium)
                    .background(scheme.primary.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = AppIcons.Folder,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(23.dp)
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.profile_favorites_no_groups_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = scheme.onSurface
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = if (favoriteCount > 0) {
                        stringResource(
                            R.string.profile_favorites_no_groups_with_count,
                            favoriteCount
                        )
                    } else {
                        stringResource(R.string.profile_favorites_no_groups_empty_subtitle)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .clip(AppShapes.Pill)
                    .background(scheme.primaryContainer)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = stringResource(R.string.profile_favorites_go_organize),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onPrimaryContainer,
                    maxLines = 1
                )
            }
        }
    }
}

/** 全部收藏入口卡：与收藏夹卡同尺寸，顶部叠层区改为单层封面 */
@Composable
private fun AllFavoritesCard(
    count: Int,
    previews: List<FavoriteRecord>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .clip(AppShapes.Large)
            .clickable(onClick = onClick)
            .background(appCardContainerColor())
    ) {
        CoverCollage(
            records = previews,
            modifier = Modifier
                .fillMaxWidth()
                .height(FOLDER_COLLAGE_HEIGHT),
            shape = AppShapes.Large
        )
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = AppIcons.Favorite,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.profile_favorites_all),
                    style = MaterialTheme.typography.titleSmall,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = stringResource(R.string.favorites_group_count, count),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 3.dp),
                maxLines = 1
            )
        }
    }
}

/** 收藏夹叠层卡：上方两层错位圆角衬底模拟文件夹叠片，下方 3:2 拼贴 + 名称数量 */
@Composable
private fun FolderStackCard(
    group: FavoriteGroup,
    previews: List<FavoriteRecord>,
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Box(modifier = modifier) {
        // 最底层叠片：露出 8dp
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .height(24.dp)
                .clip(AppShapes.Medium)
                .background(scheme.surfaceContainerHighest)
        )
        // 中间叠片：露出 5dp
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 5.dp)
                .padding(horizontal = 7.dp)
                .height(24.dp)
                .clip(AppShapes.Medium)
                .background(scheme.surfaceContainerHigh)
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp)
                .clip(AppShapes.Large)
                .clickable(onClick = onClick)
                .background(appCardContainerColor())
        ) {
            CoverCollage(
                records = previews,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(FOLDER_COLLAGE_HEIGHT),
                shape = AppShapes.Large
            )
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(
                    text = group.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(R.string.favorites_group_count, count),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 3.dp),
                    maxLines = 1
                )
            }
        }
    }
}
