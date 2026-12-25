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
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.av123.video.LocalBottomBarInset
import com.av123.video.R
import com.av123.video.data.repository.FollowedActress
import com.av123.video.data.repository.FollowedActressGroup
import com.av123.video.data.repository.MAX_FOLLOW_GROUPS
import com.av123.video.ui.components.ActressAvatar
import com.av123.video.ui.components.EmptyState
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.ScrollToTopOnTickEffect
import com.av123.video.ui.util.rememberAppHaptics

private val OVERVIEW_AVATAR_SIZE = 42.dp
private val OVERVIEW_AVATAR_ICON_SIZE = 20.dp
private val OVERVIEW_AVATAR_GAP = 8.dp

/** 分组卡内头像列数（与「全部关注」大卡的自适应列数无关） */
internal const val GROUP_CARD_COLUMNS = 3

/** 分组卡最多 4 行 */
internal const val GROUP_CARD_MAX_ROWS = 4

/** 分组卡最多展示 3 × 4 = 12 个头像 */
internal const val GROUP_CARD_MAX_PREVIEWS = GROUP_CARD_COLUMNS * GROUP_CARD_MAX_ROWS

/** 「全部关注」卡收起时保留的行数 */
internal const val OVERVIEW_COLLAPSED_ROWS = 3

internal const val FOLLOWED_OVERVIEW_TOGGLE_TAG = "followed-overview-toggle"
internal const val FOLLOWED_OVERVIEW_ALL_AVATAR_TAG_PREFIX = "followed-overview-all-avatar"

/** 分组卡最多预览的头像数量：按 3 列 × 4 行封顶 */
internal fun followGroupCardPreviewCount(memberCount: Int): Int =
    memberCount.coerceIn(0, GROUP_CARD_MAX_PREVIEWS)

/** 分组卡按实际人数收紧的可见行数：1 人 1 行，最多 4 行 */
internal fun followGroupCardRows(memberCount: Int): Int {
    val visible = followGroupCardPreviewCount(memberCount)
    return ((visible + GROUP_CARD_COLUMNS - 1) / GROUP_CARD_COLUMNS).coerceIn(1, GROUP_CARD_MAX_ROWS)
}

/**
 * 关注总览：分组优先。
 * 顶部「全部关注」大卡（默认收起 3 行，可展开）+「未分组」预览卡
 * + 两列瀑布流分组卡（3 列 × 1..4 行动态头像网格）+ 虚线新建卡。
 */
@Composable
internal fun FollowedOverview(
    actresses: List<FollowedActress>,
    groups: List<FollowedActressGroup>,
    memberships: Map<String, Set<Long>>,
    sortActresses: (FollowedFilter, List<FollowedActress>, Map<String, Set<Long>>) -> List<FollowedActress>,
    onOpenFilter: (FollowedFilter) -> Unit,
    onOpenActress: (FollowedActress, FollowedFilter) -> Unit,
    onNewGroup: () -> Unit,
    onGroupActions: (FollowedActressGroup) -> Unit,
    onEditGroups: () -> Unit,
    allExpanded: Boolean,
    onToggleAllExpanded: () -> Unit,
    modifier: Modifier = Modifier,
    topInset: Dp = 0.dp,
    scrollToTopTick: Int = 0
) {
    if (actresses.isEmpty() && groups.isEmpty()) {
        EmptyState(
            icon = AppIcons.PersonAddAltOutline,
            title = stringResource(R.string.followed_empty_title),
            subtitle = stringResource(R.string.followed_empty_subtitle),
            modifier = modifier
                .fillMaxSize()
                .padding(top = topInset)
        )
        return
    }

    val allActresses = remember(actresses, memberships) {
        sortActresses(FollowedFilter.All, actresses, memberships)
    }
    val ungroupedActresses = remember(actresses, memberships) {
        sortActresses(FollowedFilter.Ungrouped, actresses, memberships)
    }
    val actressesByGroup = remember(actresses, memberships, groups) {
        groups.associate { group ->
            group.id to sortActresses(FollowedFilter.Group(group.id), actresses, memberships)
        }
    }

    val gridState = rememberLazyStaggeredGridState()
    ScrollToTopOnTickEffect(scrollToTopTick = scrollToTopTick) {
        gridState.scrollToItem(0)
    }

    LazyVerticalStaggeredGrid(
        state = gridState,
        columns = StaggeredGridCells.Fixed(2),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = topInset + 8.dp,
            bottom = 28.dp + LocalBottomBarInset.current
        ),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalItemSpacing = 10.dp
    ) {
        item(span = StaggeredGridItemSpan.FullLine) {
            ActressPreviewCard(
                title = stringResource(R.string.followed_all_actresses),
                count = allActresses.size,
                previews = allActresses,
                maxRows = if (allExpanded) null else OVERVIEW_COLLAPSED_ROWS,
                onHeaderClick = { onOpenFilter(FollowedFilter.All) },
                onAvatarClick = { actress -> onOpenActress(actress, FollowedFilter.All) },
                collapsible = true,
                expanded = allExpanded,
                onToggleExpanded = onToggleAllExpanded,
                avatarTagPrefix = FOLLOWED_OVERVIEW_ALL_AVATAR_TAG_PREFIX
            )
        }
        item(span = StaggeredGridItemSpan.FullLine) {
            ActressPreviewCard(
                title = stringResource(R.string.followed_ungrouped_label),
                count = ungroupedActresses.size,
                previews = ungroupedActresses,
                maxRows = OVERVIEW_COLLAPSED_ROWS,
                onHeaderClick = { onOpenFilter(FollowedFilter.Ungrouped) },
                onAvatarClick = { actress -> onOpenActress(actress, FollowedFilter.Ungrouped) }
            )
        }
        item(span = StaggeredGridItemSpan.FullLine) {
            val haptics = rememberAppHaptics()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, top = 8.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.followed_section_groups),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = stringResource(R.string.favorites_group_total, groups.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (groups.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            haptics.tick()
                            onEditGroups()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.heightIn(min = 32.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.followed_edit_groups),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
        }
        items(groups, key = { it.id }) { group ->
            val members = actressesByGroup[group.id].orEmpty()
            FollowGroupCard(
                group = group,
                previews = members.take(followGroupCardPreviewCount(members.size)),
                count = members.size,
                onClick = { onOpenFilter(FollowedFilter.Group(group.id)) },
                onLongClick = { onGroupActions(group) },
                onAvatarClick = { actress -> onOpenActress(actress, FollowedFilter.Group(group.id)) }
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
 * - 点击标题栏进入对应视频流；
 * - 点击任意头像直达该创作者详情页（遵循该视图独立的优先站源设置）；
 * - [collapsible] 为 true 时（仅「全部关注」）在头像网格下方提供展开/收起文字按钮，
 *   收起态按 [maxRows] 截断，展开态传 null 全量展示。
 */
@Composable
private fun ActressPreviewCard(
    title: String,
    count: Int,
    previews: List<FollowedActress>,
    maxRows: Int?,
    onHeaderClick: () -> Unit,
    onAvatarClick: (FollowedActress) -> Unit,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: () -> Unit = {},
    avatarTagPrefix: String? = null
) {
    val haptics = rememberAppHaptics()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(if (previews.isEmpty()) AppShapes.Medium else AppShapes.Large)
            .background(appCardContainerColor())
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(AppShapes.Small)
                .clickable {
                    haptics.tick()
                    onHeaderClick()
                }
                .padding(vertical = 2.dp),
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
                maxRows = maxRows,
                onAvatarClick = onAvatarClick,
                collapsible = collapsible,
                expanded = expanded,
                totalCount = count,
                onToggleExpanded = onToggleExpanded,
                avatarTagPrefix = avatarTagPrefix
            )
        }
    }
}

@Composable
private fun AdaptiveActressAvatarGrid(
    actresses: List<FollowedActress>,
    maxRows: Int?,
    onAvatarClick: (FollowedActress) -> Unit,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    totalCount: Int = actresses.size,
    onToggleExpanded: () -> Unit = {},
    avatarTagPrefix: String? = null
) {
    val haptics = rememberAppHaptics()
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val columns = remember(maxWidth) {
            ((maxWidth.value + OVERVIEW_AVATAR_GAP.value) /
                (OVERVIEW_AVATAR_SIZE.value + OVERVIEW_AVATAR_GAP.value))
                .toInt()
                .coerceIn(5, 8)
        }
        val rows = remember(actresses, columns, maxRows) {
            val limited = if (maxRows != null) actresses.take(columns * maxRows) else actresses
            limited.chunked(columns)
        }
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(OVERVIEW_AVATAR_GAP)
            ) {
                rows.forEachIndexed { rowIndex, rowItems ->
                    AvatarGridRow(
                        actresses = rowItems,
                        columns = columns,
                        onAvatarClick = onAvatarClick,
                        avatarTagPrefix = avatarTagPrefix,
                        modifier = if (avatarTagPrefix != null) {
                            Modifier.testTag("$avatarTagPrefix-row-$rowIndex")
                        } else {
                            Modifier
                        }
                    )
                }
            }
            if (collapsible && totalCount > columns * OVERVIEW_COLLAPSED_ROWS) {
                TextButton(
                    onClick = {
                        haptics.tick()
                        onToggleExpanded()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(FOLLOWED_OVERVIEW_TOGGLE_TAG),
                    contentPadding = PaddingValues(vertical = 2.dp)
                ) {
                    Text(
                        text = if (expanded) {
                            stringResource(R.string.followed_collapse_all)
                        } else {
                            stringResource(R.string.followed_expand_all, totalCount)
                        },
                        style = MaterialTheme.typography.labelMedium
                    )
                }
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
    onLongClick: () -> Unit,
    onAvatarClick: (FollowedActress) -> Unit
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
            repeat(followGroupCardRows(previews.size)) { rowIndex ->
                val start = rowIndex * GROUP_CARD_COLUMNS
                val rowItems = if (start < previews.size) {
                    previews.subList(start, minOf(start + GROUP_CARD_COLUMNS, previews.size))
                } else {
                    emptyList()
                }
                AvatarGridRow(
                    actresses = rowItems,
                    columns = GROUP_CARD_COLUMNS,
                    onAvatarClick = onAvatarClick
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
    columns: Int,
    onAvatarClick: ((FollowedActress) -> Unit)? = null,
    avatarTagPrefix: String? = null,
    modifier: Modifier = Modifier
) {
    val haptics = rememberAppHaptics()
    val cardBg = appCardContainerColor()
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OVERVIEW_AVATAR_GAP)
    ) {
        repeat(columns) { col ->
            val actress = actresses.getOrNull(col)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(OVERVIEW_AVATAR_SIZE)
                    .then(
                        if (actress != null && onAvatarClick != null) {
                            // 不对单元格做圆角裁剪，避免 AppShapes.Medium 裁掉头像右上角更新红点；改用无边界圆形波纹反馈点击
                            Modifier.clickable(
                                interactionSource = null,
                                indication = ripple(
                                    bounded = false,
                                    radius = OVERVIEW_AVATAR_SIZE / 2 + 4.dp
                                )
                            ) {
                                haptics.tick()
                                onAvatarClick(actress)
                            }
                        } else {
                            Modifier
                        }
                    )
                    .then(
                        if (actress != null && avatarTagPrefix != null) {
                            Modifier.testTag("$avatarTagPrefix-${actress.path}")
                        } else {
                            Modifier
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (actress != null) {
                    ActressAvatar(
                        url = actress.avatarUrl,
                        modifier = Modifier.size(OVERVIEW_AVATAR_SIZE),
                        iconSize = OVERVIEW_AVATAR_ICON_SIZE,
                        showUpdateBadge = actress.hasUnreadUpdate,
                        badgeSize = 9.dp,
                        badgeBorderColor = cardBg
                    )
                }
            }
        }
    }
}
