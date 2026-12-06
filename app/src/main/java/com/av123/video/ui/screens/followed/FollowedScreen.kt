package com.av123.video.ui.screens.followed

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.repository.FollowedActress
import com.av123.video.data.repository.FollowedActressGroup
import com.av123.video.ui.components.ActressAvatar
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.components.EmptyState
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.VideoCompactCard
import com.av123.video.ui.components.shimmerPlaceholder
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.rememberAppHaptics
import kotlinx.coroutines.launch

internal sealed interface FollowedDestination {
    data object Overview : FollowedDestination
    data class Content(val filter: FollowedFilter) : FollowedDestination
}

internal data class FollowGroupEditorState(
    val renaming: FollowedActressGroup?,
    val initialName: String
)

private val FollowedDestinationSaver = Saver<FollowedDestination, String>(
    save = { dest ->
        when (dest) {
            FollowedDestination.Overview -> "overview"
            is FollowedDestination.Content -> when (val filter = dest.filter) {
                FollowedFilter.All -> "all"
                FollowedFilter.Ungrouped -> "ungrouped"
                is FollowedFilter.Group -> "group:${filter.groupId}"
            }
        }
    },
    restore = { raw ->
        when {
            raw == "all" -> FollowedDestination.Content(FollowedFilter.All)
            raw == "ungrouped" -> FollowedDestination.Content(FollowedFilter.Ungrouped)
            raw.startsWith("group:") -> raw.removePrefix("group:").toLongOrNull()
                ?.let { FollowedDestination.Content(FollowedFilter.Group(it)) }
                ?: FollowedDestination.Overview
            else -> FollowedDestination.Overview
        }
    }
)

/**
 * “我的关注”页：
 * - 第一级 [FollowedOverview] 展示全部关注、未分组与自定义分组（与「我的收藏」一致的组织方式）；
 * - 第二级 [FollowedContent] 展示当前组内的头像横条 + 分演员新片流，进入优先读取本地缓存，
 *   支持顶部刷新按钮与下拉刷新针对当前分组手动更新，长按头像可调整分组或取消关注。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FollowedScreen(
    onBack: () -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onOpenChannel: (siteId: String, title: String, path: String) -> Unit
) {
    val container = LocalAppContainer.current
    val activeSiteId by container.videoRepository.activeSiteId.collectAsStateWithLifecycle()
    val viewModel: FollowedViewModel = viewModel(key = activeSiteId) {
        FollowedViewModel(
            followedActressRepository = container.followedActressRepository,
            siteRegistry = container.siteRegistry,
            preferredSiteId = activeSiteId,
            coverResolver = container.crossSiteCoverResolver,
            crossSiteActressResolver = container.crossSiteActressResolver
        )
    }
    val actresses by viewModel.actresses.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val memberships by viewModel.memberships.collectAsStateWithLifecycle()
    val feeds by viewModel.feeds.collectAsStateWithLifecycle()
    val isPullRefreshing by viewModel.isPullRefreshing.collectAsStateWithLifecycle()
    val refreshTick by viewModel.refreshFinishTick.collectAsStateWithLifecycle()
    val haptics = rememberAppHaptics()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current

    var destination by rememberSaveable(stateSaver = FollowedDestinationSaver) {
        mutableStateOf<FollowedDestination>(FollowedDestination.Overview)
    }
    var groupEditor by remember { mutableStateOf<FollowGroupEditorState?>(null) }
    var pendingDeleteGroup by remember { mutableStateOf<FollowedActressGroup?>(null) }
    var groupActionsFor by remember { mutableStateOf<FollowedActressGroup?>(null) }
    var editingActressGroups by remember { mutableStateOf<FollowedActress?>(null) }

    val contentFilter = (destination as? FollowedDestination.Content)?.filter
    val activeGroup = (contentFilter as? FollowedFilter.Group)?.let { filter ->
        groups.firstOrNull { it.id == filter.groupId }
    }

    LaunchedEffect(groups, contentFilter) {
        if (contentFilter is FollowedFilter.Group && groups.none { it.id == contentFilter.groupId }) {
            destination = FollowedDestination.Overview
        }
    }

    BackHandler(enabled = destination is FollowedDestination.Content) {
        destination = FollowedDestination.Overview
    }

    val visibleActresses = remember(contentFilter, actresses, memberships) {
        if (contentFilter == null) emptyList()
        else viewModel.filterActresses(contentFilter, actresses, memberships)
    }

    fun performUnfollow(actress: FollowedActress) {
        haptics.confirm()
        val previousGroupIds = memberships[actress.path].orEmpty()
        viewModel.unfollow(actress.path, actress.japaneseName)
        scope.launch {
            val result = snackbarHostState.showAppSnackbar(
                message = resources.getString(R.string.followed_unfollowed, actress.name),
                tone = SnackbarTone.Removal,
                actionLabel = resources.getString(R.string.followed_undo),
                withDismissAction = true,
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                viewModel.followWithGroups(actress, previousGroupIds)
            }
        }
    }

    val refreshAlpha = remember { Animatable(1f) }
    LaunchedEffect(refreshTick) {
        if (refreshTick > 0L) {
            refreshAlpha.snapTo(Motion.REFRESH_DIM)
            refreshAlpha.animateTo(
                targetValue = 1f,
                animationSpec = Motion.Refresh
            )
        }
    }

    val topTitle = when (contentFilter) {
        null -> stringResource(R.string.followed_title)
        FollowedFilter.All -> stringResource(R.string.followed_all_actresses)
        FollowedFilter.Ungrouped -> stringResource(R.string.followed_ungrouped_label)
        is FollowedFilter.Group -> activeGroup?.name ?: stringResource(R.string.followed_title)
    }

    Scaffold(
        snackbarHost = {
            AppSnackbarHost(
                snackbarHostState,
                modifier = Modifier.navigationBarsPadding()
            )
        },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = topTitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            haptics.tick()
                            if (destination is FollowedDestination.Content) {
                                destination = FollowedDestination.Overview
                            } else {
                                onBack()
                            }
                        }
                    ) {
                        Icon(
                            AppIcons.ArrowBack,
                            contentDescription = stringResource(R.string.followed_back)
                        )
                    }
                },
                actions = {
                    if (contentFilter != null && visibleActresses.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                haptics.confirm()
                                viewModel.refresh(visibleActresses)
                            }
                        ) {
                            Icon(
                                AppIcons.Refresh,
                                contentDescription = stringResource(R.string.followed_refresh)
                            )
                        }
                    } else if (contentFilter == null && actresses.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                haptics.confirm()
                                viewModel.refresh(actresses)
                            }
                        ) {
                            Icon(
                                AppIcons.Refresh,
                                contentDescription = stringResource(R.string.followed_refresh)
                            )
                        }
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0)
            )
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { padding ->
        AnimatedContent(
            targetState = destination,
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            transitionSpec = {
                val forward = targetState is FollowedDestination.Content &&
                    initialState is FollowedDestination.Overview
                if (forward) {
                    (slideInHorizontally { it / 4 } + fadeIn(Motion.PageEnter))
                        .togetherWith(slideOutHorizontally { -it / 6 } + fadeOut(Motion.PageExit))
                } else {
                    (slideInHorizontally { -it / 6 } + fadeIn(Motion.PageEnter))
                        .togetherWith(slideOutHorizontally { it / 4 } + fadeOut(Motion.PageExit))
                }
            },
            label = "followedDest"
        ) { currentDest ->
            when (currentDest) {
                FollowedDestination.Overview -> FollowedOverview(
                    actresses = actresses,
                    groups = groups,
                    memberships = memberships,
                    onOpenFilter = { filter ->
                        destination = FollowedDestination.Content(filter)
                    },
                    onNewGroup = { groupEditor = FollowGroupEditorState(null, "") },
                    onGroupActions = { group -> groupActionsFor = group }
                )

                is FollowedDestination.Content -> {
                    val emptySubtitle = when (currentDest.filter) {
                        FollowedFilter.All -> stringResource(R.string.followed_empty_subtitle)
                        FollowedFilter.Ungrouped -> stringResource(R.string.followed_empty_ungrouped_subtitle)
                        is FollowedFilter.Group -> stringResource(R.string.followed_empty_group_subtitle)
                    }
                    FollowedContent(
                        actresses = visibleActresses,
                        feeds = feeds,
                        isPullRefreshing = isPullRefreshing,
                        emptyTitle = if (currentDest.filter == FollowedFilter.All) {
                            stringResource(R.string.followed_empty_title)
                        } else {
                            stringResource(R.string.followed_empty_group_title)
                        },
                        emptySubtitle = emptySubtitle,
                        preferredSiteAndPath = viewModel::preferredSiteAndPath,
                        onRefresh = { viewModel.refresh(visibleActresses) },
                        onOpenChannel = onOpenChannel,
                        onManageActress = { actress -> editingActressGroups = actress },
                        onRetry = { viewModel.retry(it) },
                        onVideoClick = onVideoClick,
                        contentAlpha = refreshAlpha.value
                    )
                }
            }
        }
    }

    groupActionsFor?.let { group ->
        FollowGroupActionsSheet(
            group = group,
            onDismiss = { groupActionsFor = null },
            onRename = {
                groupActionsFor = null
                groupEditor = FollowGroupEditorState(group, group.name)
            },
            onDelete = {
                groupActionsFor = null
                pendingDeleteGroup = group
            }
        )
    }

    groupEditor?.let { editor ->
        FollowGroupNameDialog(
            title = stringResource(
                if (editor.renaming == null) R.string.followed_new_group
                else R.string.followed_rename_group
            ),
            initialName = editor.initialName,
            onDismiss = { groupEditor = null },
            onSubmit = { name ->
                val target = editor.renaming
                if (target == null) viewModel.createGroup(name)
                else viewModel.renameGroup(target.id, name)
            }
        )
    }

    pendingDeleteGroup?.let { group ->
        DeleteFollowGroupDialog(
            group = group,
            onDismiss = { pendingDeleteGroup = null },
            onConfirm = { viewModel.deleteGroup(group.id) }
        )
    }

    editingActressGroups?.let { target ->
        FollowGroupPickerSheet(
            groups = groups,
            initialGroupIds = memberships[target.path].orEmpty(),
            isFollowed = true,
            createGroup = { name -> viewModel.createGroup(name) },
            onConfirm = { newGroupIds ->
                viewModel.replaceActressGroups(target.path, newGroupIds, target.japaneseName)
            },
            onUnfollow = { performUnfollow(target) },
            onDismiss = { editingActressGroups = null }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FollowedContent(
    actresses: List<FollowedActress>,
    feeds: Map<String, ActressFeedState>,
    isPullRefreshing: Boolean,
    emptyTitle: String,
    emptySubtitle: String,
    preferredSiteAndPath: (FollowedActress) -> Pair<String, String>,
    onRefresh: () -> Unit,
    onOpenChannel: (siteId: String, title: String, path: String) -> Unit,
    onManageActress: (FollowedActress) -> Unit,
    onRetry: (String) -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    contentAlpha: Float
) {
    val haptics = rememberAppHaptics()

    if (actresses.isEmpty()) {
        EmptyState(
            icon = AppIcons.PersonAddAltOutline,
            title = emptyTitle,
            subtitle = emptySubtitle,
            modifier = Modifier.fillMaxSize()
        )
        return
    }

    val emptyCount = remember(actresses, feeds) {
        actresses.count { feeds[it.path].isLoadedEmpty() }
    }
    val sections = remember(actresses, feeds) {
        actresses.filter { actress ->
            val feed = feeds[actress.path] ?: return@filter true
            feed.loading || feed.error || feed.videos.isNotEmpty()
        }
    }

    PullToRefreshBox(
        isRefreshing = isPullRefreshing,
        onRefresh = {
            haptics.confirm()
            onRefresh()
        },
        modifier = Modifier.fillMaxSize()
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = contentAlpha },
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(actresses, key = { it.path }) { actress ->
                        val (targetSite, targetPath) = preferredSiteAndPath(actress)
                        FollowedActressChip(
                            actress = actress,
                            dimmed = feeds[actress.path].isLoadedEmpty(),
                            onClick = { onOpenChannel(targetSite, actress.name, targetPath) },
                            onLongClick = {
                                haptics.confirm()
                                onManageActress(actress)
                            }
                        )
                    }
                }
            }

            if (emptyCount > 0) {
                item {
                    Text(
                        text = stringResource(
                            R.string.followed_summary,
                            actresses.size,
                            emptyCount
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }

            items(sections, key = { "section-${it.path}" }) { actress ->
                val (targetSite, targetPath) = preferredSiteAndPath(actress)
                ActressFeedSection(
                    actress = actress,
                    feed = feeds[actress.path],
                    onOpenChannel = { onOpenChannel(targetSite, actress.name, targetPath) },
                    onManage = { onManageActress(actress) },
                    onRetry = {
                        haptics.tick()
                        onRetry(actress.path)
                    },
                    onVideoClick = onVideoClick
                )
            }
        }
    }
}

private fun ActressFeedState?.isLoadedEmpty(): Boolean =
    this != null && !loading && !error && videos.isEmpty()

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FollowedActressChip(
    actress: FollowedActress,
    dimmed: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(64.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        ActressAvatar(
            url = actress.avatarUrl,
            modifier = Modifier
                .size(56.dp)
                .alpha(if (dimmed) 0.42f else 1f),
            iconSize = 24.dp
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = actress.name,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ActressFeedSection(
    actress: FollowedActress,
    feed: ActressFeedState?,
    onOpenChannel: () -> Unit,
    onManage: () -> Unit,
    onRetry: () -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit
) {
    val haptics = rememberAppHaptics()
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = onOpenChannel,
                    onLongClick = {
                        haptics.confirm()
                        onManage()
                    }
                )
                .padding(horizontal = 16.dp, vertical = 4.dp)
        ) {
            ActressAvatar(
                url = actress.avatarUrl,
                modifier = Modifier.size(32.dp),
                iconSize = 16.dp
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = actress.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (!feed?.videos.isNullOrEmpty()) {
                Text(
                    text = "${feed.videos.size}+  ",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = stringResource(R.string.followed_view_all),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Icon(
                AppIcons.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
        }
        Spacer(Modifier.height(10.dp))
        when {
            !feed?.videos.isNullOrEmpty() ->
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(feed.videos, key = { "${it.siteId}_${it.id}" }) { video ->
                        VideoCompactCard(
                            video = video,
                            onClick = { onVideoClick(video.siteId, video.id) },
                            width = 168.dp
                        )
                    }
                }

            feed?.error == true -> FeedErrorRow(onRetry = onRetry)

            else -> FeedSkeletonRow()
        }
    }
}

@Composable
private fun FeedSkeletonRow() {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(3) { FeedCardSkeleton() }
    }
}

@Composable
private fun FeedCardSkeleton() {
    Column(
        modifier = Modifier
            .width(168.dp)
            .clip(AppShapes.Compact)
            .background(appCardContainerColor())
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(CoverUrlPolicy.STANDARD_COVER_ASPECT_RATIO)
                .shimmerPlaceholder()
        )
        Box(
            modifier = Modifier
                .padding(horizontal = 10.dp, vertical = 10.dp)
                .fillMaxWidth(0.72f)
                .height(12.dp)
                .clip(RoundedCornerShape(4.dp))
                .shimmerPlaceholder()
        )
    }
}

@Composable
private fun FeedErrorRow(onRetry: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(AppShapes.Small)
            .background(appCardContainerColor())
            .padding(start = 12.dp, end = 4.dp)
    ) {
        Text(
            text = stringResource(R.string.followed_section_failed),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        TextButton(
            onClick = onRetry,
            contentPadding = PaddingValues(horizontal = 12.dp)
        ) {
            Text(stringResource(R.string.common_retry))
        }
    }
}
