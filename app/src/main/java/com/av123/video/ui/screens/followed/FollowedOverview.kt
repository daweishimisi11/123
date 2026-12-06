package com.av123.video.ui.screens.followed

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.repository.FollowedActress
import com.av123.video.data.repository.FollowedActressGroup
import com.av123.video.data.repository.MAX_FOLLOW_GROUPS
import com.av123.video.ui.components.ActressAvatar
import com.av123.video.ui.components.EmptyState
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.rememberAppHaptics

/**
 * 关注总览：分组优先。
 * 顶部「全部关注」大卡 + 未分组快捷行 + 两列分组卡（2×2 头像拼贴）+ 虚线新建卡。
 */
@Composable
internal fun FollowedOverview(
    actresses: List<FollowedActress>,
    groups: List<FollowedActressGroup>,
    memberships: Map<String, Set<Long>>,
    onOpenFilter: (FollowedFilter) -> Unit,
    onNewGroup: () -> Unit,
    onGroupActions: (FollowedActressGroup) -> Unit,
    modifier: Modifier = Modifier
) {
    if (actresses.isEmpty() && groups.isEmpty()) {
        EmptyState(
            icon = AppIcons.PersonAddAltOutline,
            title = stringResource(R.string.followed_empty_title),
            subtitle = stringResource(R.string.followed_empty_subtitle),
            modifier = modifier.fillMaxSize()
        )
        return
    }

    val ungroupedCount = remember(actresses, memberships) {
        actresses.count { memberships[it.path].isNullOrEmpty() }
    }
    val actressesByGroup = remember(actresses, memberships, groups) {
        groups.associate { group ->
            group.id to actresses.filter { group.id in memberships[it.path].orEmpty() }
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            FollowedHero(
                count = actresses.size,
                previews = actresses.take(4),
                onClick = { onOpenFilter(FollowedFilter.All) }
            )
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            UngroupedFollowRow(
                count = ungroupedCount,
                onClick = { onOpenFilter(FollowedFilter.Ungrouped) }
            )
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, top = 8.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Text(
                    text = stringResource(R.string.followed_section_groups),
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = stringResource(R.string.favorites_group_total, groups.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        items(groups, key = { it.id }) { group ->
            val members = actressesByGroup[group.id].orEmpty()
            FollowGroupCard(
                group = group,
                previews = members.take(4),
                count = members.size,
                onClick = { onOpenFilter(FollowedFilter.Group(group.id)) },
                onLongClick = { onGroupActions(group) }
            )
        }
        item {
            NewFollowGroupCard(
                enabled = groups.size < MAX_FOLLOW_GROUPS,
                onClick = onNewGroup
            )
        }
    }
}

@Composable
private fun FollowedHero(
    count: Int,
    previews: List<FollowedActress>,
    onClick: () -> Unit
) {
    val haptics = rememberAppHaptics()
    Row(
        modifier = Modifier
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
        AvatarCollage(previews, Modifier.size(88.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.followed_all_actresses),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = stringResource(R.string.followed_group_count, count),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun UngroupedFollowRow(count: Int, onClick: () -> Unit) {
    val haptics = rememberAppHaptics()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.Medium)
            .background(appCardContainerColor())
            .clickable {
                haptics.tick()
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(AppShapes.Small)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = AppIcons.Inbox,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
        Text(
            text = stringResource(R.string.followed_ungrouped_label),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp)
        )
        Text(
            text = stringResource(R.string.followed_group_count, count),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FollowGroupCard(
    group: FollowedActressGroup,
    previews: List<FollowedActress>,
    count: Int,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val haptics = rememberAppHaptics()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppShapes.Large)
            .background(appCardContainerColor())
            .combinedClickable(
                onClick = {
                    haptics.tick()
                    onClick()
                },
                onLongClick = {
                    haptics.confirm()
                    onLongClick()
                }
            )
    ) {
        AvatarCollage(
            actresses = previews,
            modifier = Modifier
                .fillMaxWidth()
                .height(96.dp)
        )
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Text(
                text = group.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(R.string.followed_group_count, count),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

@Composable
private fun NewFollowGroupCard(enabled: Boolean, onClick: () -> Unit) {
    val haptics = rememberAppHaptics()
    val tint = if (enabled) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 150.dp)
            .clip(AppShapes.Large)
            .border(
                width = 1.5.dp,
                color = tint.copy(alpha = 0.35f),
                shape = AppShapes.Large
            )
            .then(
                if (enabled) {
                    Modifier.clickable {
                        haptics.tick()
                        onClick()
                    }
                } else {
                    Modifier
                }
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(tint.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = AppIcons.Add,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp)
            )
        }
        Text(
            text = if (enabled) {
                stringResource(R.string.followed_new_group)
            } else {
                stringResource(R.string.followed_group_limit_card, MAX_FOLLOW_GROUPS)
            },
            style = MaterialTheme.typography.labelMedium,
            color = tint,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

/** 2×2 圆形头像拼贴：有关注成员的格子渲染圆形头像，空位保持浅底背景 */
@Composable
private fun AvatarCollage(actresses: List<FollowedActress>, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(AppShapes.Medium)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        repeat(2) { row ->
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                repeat(2) { col ->
                    val actress = actresses.getOrNull(row * 2 + col)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        if (actress != null) {
                            ActressAvatar(
                                url = actress.avatarUrl,
                                modifier = Modifier.fillMaxSize(0.88f),
                                iconSize = 18.dp
                            )
                        }
                    }
                }
            }
        }
    }
}
