package com.av123.video.ui.screens.followed

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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

private val OVERVIEW_AVATAR_SIZE = 42.dp
private val OVERVIEW_AVATAR_ICON_SIZE = 20.dp
private val OVERVIEW_AVATAR_GAP = 8.dp
private const val GROUP_CARD_COLUMNS = 3
private const val GROUP_CARD_ROWS = 2

/**
 * 关注总览：分组优先。
 * 顶部「全部关注」大卡 + 「未分组」预览卡 + 两列分组卡（3×2 正圆头像网格）+ 虚线新建卡。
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

    val ungroupedActresses = remember(actresses, memberships) {
        actresses.filter { memberships[it.path].isNullOrEmpty() }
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
            ActressPreviewCard(
                title = stringResource(R.string.followed_all_actresses),
                count = actresses.size,
                previews = actresses,
                onClick = { onOpenFilter(FollowedFilter.All) }
            )
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            ActressPreviewCard(
                title = stringResource(R.string.followed_ungrouped_label),
                count = ungroupedActresses.size,
                previews = ungroupedActresses,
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
                previews = members.take(GROUP_CARD_COLUMNS * GROUP_CARD_ROWS),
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

/**
 * 顶部「全部关注」/「未分组」预览大卡：
 * 顶部一行标题与总数，下方自适应多行正圆头像（最多 3 行）；为空时自动收起为紧凑单行。
 */
@Composable
private fun ActressPreviewCard(
    title: String,
    count: Int,
    previews: List<FollowedActress>,
    onClick: () -> Unit
) {
    val haptics = rememberAppHaptics()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(if (previews.isEmpty()) AppShapes.Medium else AppShapes.Large)
            .background(appCardContainerColor())
            .clickable {
                haptics.tick()
                onClick()
            }
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = stringResource(R.string.followed_group_count, count),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(2.dp))
            Icon(
                imageVector = AppIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
        if (previews.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            AdaptiveActressAvatarGrid(
                actresses = previews,
                maxRows = 3
            )
        }
    }
}

@Composable
private fun AdaptiveActressAvatarGrid(
    actresses: List<FollowedActress>,
    maxRows: Int
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val columns = remember(maxWidth) {
            ((maxWidth.value + OVERVIEW_AVATAR_GAP.value) /
                (OVERVIEW_AVATAR_SIZE.value + OVERVIEW_AVATAR_GAP.value))
                .toInt()
                .coerceIn(5, 8)
        }
        val rows = remember(actresses, columns, maxRows) {
            actresses.take(columns * maxRows).chunked(columns)
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(OVERVIEW_AVATAR_GAP)
        ) {
            rows.forEach { rowItems ->
                AvatarGridRow(
                    actresses = rowItems,
                    columns = columns
                )
            }
        }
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
            .padding(10.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(OVERVIEW_AVATAR_GAP)
        ) {
            repeat(GROUP_CARD_ROWS) { rowIndex ->
                val start = rowIndex * GROUP_CARD_COLUMNS
                val rowItems = if (start < previews.size) {
                    previews.subList(start, minOf(start + GROUP_CARD_COLUMNS, previews.size))
                } else {
                    emptyList()
                }
                AvatarGridRow(
                    actresses = rowItems,
                    columns = GROUP_CARD_COLUMNS
                )
            }
        }
        Spacer(Modifier.height(10.dp))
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
            .heightIn(min = 160.dp)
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

/** 等宽分栏渲染一行正圆头像，空位保持固定高度与留白 */
@Composable
private fun AvatarGridRow(
    actresses: List<FollowedActress>,
    columns: Int
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OVERVIEW_AVATAR_GAP)
    ) {
        repeat(columns) { col ->
            val actress = actresses.getOrNull(col)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(OVERVIEW_AVATAR_SIZE),
                contentAlignment = Alignment.Center
            ) {
                if (actress != null) {
                    ActressAvatar(
                        url = actress.avatarUrl,
                        modifier = Modifier.size(OVERVIEW_AVATAR_SIZE),
                        iconSize = OVERVIEW_AVATAR_ICON_SIZE
                    )
                }
            }
        }
    }
}
