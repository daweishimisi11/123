package com.av123.video.ui.screens.followed

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.av123.video.LocalAppContainer
import com.av123.video.LocalBottomBarInset
import com.av123.video.R
import com.av123.video.data.prefs.DEFAULT_FOLLOWED_SITE_PREFERENCE
import com.av123.video.data.prefs.FollowedCardLayout
import com.av123.video.data.prefs.FollowedSitePreference
import com.av123.video.data.prefs.LiquidGlassMode
import com.av123.video.data.repository.FollowedActress
import com.av123.video.data.repository.FollowedActressGroup
import com.av123.video.ui.components.AppDropdownMenu
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.components.FloatingGlassHeader
import com.av123.video.ui.components.floatingHeaderTopInset
import com.av123.video.ui.components.FloatingHeaderTitle
import com.av123.video.ui.components.GLASS_GROUP_ITEM_SIZE
import com.av123.video.ui.components.GlassButtonGroup
import com.av123.video.ui.components.GlassGroupIconButton
import com.av123.video.ui.components.GlassIconButton
import com.av123.video.ui.components.WorkspaceSwitcherChip
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.appOverlayTextShadow
import com.av123.video.ui.components.elasticPress
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.GlassStyles
import com.av123.video.ui.theme.LocalLiquidGlassMode
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.rememberAppHaptics
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.glass.SurfaceProfile
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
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

private val FollowedRailSelectionSaver = Saver<FollowedRailSelection?, String>(
    save = { selection ->
        when (selection) {
            null -> ""
            FollowedRailSelection.AllUpdates -> "__all_updates__"
            is FollowedRailSelection.Actress -> "actress:${selection.path}"
        }
    },
    restore = { raw ->
        when {
            raw.isBlank() -> null
            raw == "__all_updates__" -> FollowedRailSelection.AllUpdates
            raw.startsWith("actress:") -> FollowedRailSelection.Actress(raw.removePrefix("actress:"))
            else -> null
        }
    }
)

/**
 * “我的关注”页：
 * - 第一级 [FollowedOverview] 展示全部关注、未分组与自定义分组（与「我的收藏」一致的组织方式）；
 * - 第二级 [FollowedSplitContent] 采用左创作者竖栏 + 右独立视频流（无顶横条），
 *   有未读更新时在首位上方展示「全部更新」，支持单选上拉加载更多与横卡/大图切换，
 *   长按左侧或右侧顶部创作者条可调整分组或取消关注。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FollowedScreen(
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onOpenChannel: (siteId: String, title: String, path: String) -> Unit,
    onBack: (() -> Unit)? = null,
    scrollToTopTick: Int = 0
) {
    val container = LocalAppContainer.current
    val activeWorkspaceId by container.activeWorkspaceId.collectAsStateWithLifecycle()
    val activeWorkspace = remember(activeWorkspaceId) {
        container.workspaceManager.containerForWorkspace(activeWorkspaceId)
    }
    val activeSiteId by container.videoRepository.activeSiteId.collectAsStateWithLifecycle()
    val appSettings by container.appSettingsState.collectAsStateWithLifecycle()
    val floatingNavBar = appSettings.settings.floatingNavBar
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val viewModel: FollowedViewModel = viewModel(key = "followed_$activeWorkspaceId") {
        FollowedViewModel(
            followedActressRepository = activeWorkspace.followedActressRepository,
            siteRegistry = container.siteRegistry,
            preferredSiteId = container.videoRepository.activeSiteId.value,
            coverResolver = if (activeWorkspace.supportsCrossSite) container.crossSiteCoverResolver else null,
            crossSiteActressResolver = if (activeWorkspace.supportsCrossSite) container.crossSiteActressResolver else null,
            actressOverrideDao = activeWorkspace.database.actressOverrideDao(),
            actressMappingDao = if (activeWorkspace.supportsCrossSite) activeWorkspace.database.actressMappingDao() else null,
            sitePreferencesFlow = container.followedViewSitePreferencesState,
            onSaveSitePreference = container::setFollowedViewSitePreference,
            activeSiteIdFlow = container.videoRepository.activeSiteId,
            followedActressMergeService = if (activeWorkspace.supportsCrossSite) container.followedActressMergeService else null,
            actressPageLoader = if (activeWorkspace.supportsCrossSite) container.actressPageLoader else null
        )
    }
    val actresses by viewModel.actresses.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val memberships by viewModel.memberships.collectAsStateWithLifecycle()
    val feeds by viewModel.feeds.collectAsStateWithLifecycle()
    val newVideosByPath by viewModel.newVideosByPath.collectAsStateWithLifecycle()
    val viewSitePreferences by viewModel.viewSitePreferences.collectAsStateWithLifecycle()
    val isPullRefreshing by viewModel.isPullRefreshing.collectAsStateWithLifecycle()
    val refreshTick by viewModel.refreshFinishTick.collectAsStateWithLifecycle()
    val refreshNewFoundTick by viewModel.refreshNewFoundTick.collectAsStateWithLifecycle()
    val allActressesExpanded by viewModel.allActressesExpanded.collectAsStateWithLifecycle()
    val followedCardLayout = appSettings.settings.followedCardLayout
    val haptics = rememberAppHaptics()
    val snackbarHostState = remember { SnackbarHostState() }
    val pageHazeState = rememberHazeState()
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current

    var destination by rememberSaveable(stateSaver = FollowedDestinationSaver) {
        mutableStateOf<FollowedDestination>(FollowedDestination.Overview)
    }
    var groupEditor by remember { mutableStateOf<FollowGroupEditorState?>(null) }
    var pendingDeleteGroup by remember { mutableStateOf<FollowedActressGroup?>(null) }
    var groupActionsFor by remember { mutableStateOf<FollowedActressGroup?>(null) }
    var groupSortEditor by remember { mutableStateOf(false) }
    var editingActressGroups by remember { mutableStateOf<FollowedActress?>(null) }
    var aliasManageRequest by remember { mutableStateOf<Pair<String, String>?>(null) }
    var mergeTargetSource by remember { mutableStateOf<FollowedActress?>(null) }

    val contentFilter = (destination as? FollowedDestination.Content)?.filter
    val activeGroup = (contentFilter as? FollowedFilter.Group)?.let { filter ->
        groups.firstOrNull { it.id == filter.groupId }
    }

    LaunchedEffect(contentFilter) {
        viewModel.setActiveFilter(contentFilter ?: FollowedFilter.All)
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

    fun openActressDetail(actress: FollowedActress, filter: FollowedFilter) {
        viewModel.clearUnreadUpdate(actress)
        val (targetSite, targetPath) = viewModel.preferredSiteAndPath(actress, filter)
        onOpenChannel(targetSite, actress.japaneseName.ifBlank { actress.name }, targetPath)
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
    // 仅刷新压暗动画期间挂载右侧内容区 alpha 图层，避免动画期逐帧重组整页
    var refreshDimActive by remember { mutableStateOf(false) }
    LaunchedEffect(refreshTick) {
        if (refreshTick > 0L) {
            refreshDimActive = true
            try {
                refreshAlpha.snapTo(Motion.REFRESH_DIM)
                refreshAlpha.animateTo(
                    targetValue = 1f,
                    animationSpec = Motion.Refresh
                )
            } finally {
                refreshDimActive = false
            }
        }
    }

    val topTitle = when (contentFilter) {
        null -> stringResource(R.string.followed_title)
        FollowedFilter.All -> stringResource(R.string.followed_all_actresses)
        FollowedFilter.Ungrouped -> stringResource(R.string.followed_ungrouped_label)
        is FollowedFilter.Group -> activeGroup?.name ?: stringResource(R.string.followed_title)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = destination,
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(state = pageHazeState, zIndex = 0f),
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
                    sortActresses = viewModel::filterActresses,
                    onOpenFilter = { filter ->
                        destination = FollowedDestination.Content(filter)
                    },
                    onOpenActress = ::openActressDetail,
                    onNewGroup = { groupEditor = FollowGroupEditorState(null, "") },
                    onGroupActions = { group -> groupActionsFor = group },
                    onEditGroups = { groupSortEditor = true },
                    allExpanded = allActressesExpanded,
                    onToggleAllExpanded = {
                        viewModel.setAllActressesExpanded(!allActressesExpanded)
                    },
                    topInset = floatingHeaderTopInset(),
                    scrollToTopTick = scrollToTopTick
                )

                is FollowedDestination.Content -> {
                    val emptySubtitle = when (currentDest.filter) {
                        FollowedFilter.All -> stringResource(R.string.followed_empty_subtitle)
                        FollowedFilter.Ungrouped -> stringResource(R.string.followed_empty_ungrouped_subtitle)
                        is FollowedFilter.Group -> stringResource(R.string.followed_empty_group_subtitle)
                    }
                    var railSelection by rememberSaveable(
                        currentDest.filter,
                        stateSaver = FollowedRailSelectionSaver
                    ) {
                        mutableStateOf<FollowedRailSelection?>(null)
                    }
                    LaunchedEffect(refreshNewFoundTick) {
                        if (refreshNewFoundTick > 0L && visibleActresses.any { it.hasUnreadUpdate }) {
                            railSelection = FollowedRailSelection.AllUpdates
                        }
                    }
                    FollowedSplitContent(
                        actresses = visibleActresses,
                        feeds = feeds,
                        newVideosByPath = newVideosByPath,
                        selection = railSelection,
                        cardLayout = followedCardLayout,
                        isPullRefreshing = isPullRefreshing,
                        emptyTitle = if (currentDest.filter == FollowedFilter.All) {
                            stringResource(R.string.followed_empty_title)
                        } else {
                            stringResource(R.string.followed_empty_group_title)
                        },
                        emptySubtitle = emptySubtitle,
                        onSelectAllUpdates = {
                            railSelection = FollowedRailSelection.AllUpdates
                        },
                        onSelectActress = { actress ->
                            railSelection = FollowedRailSelection.Actress(actress.path)
                            viewModel.clearUnreadUpdate(actress)
                        },
                        onRefreshSingle = { actress ->
                            viewModel.refresh(
                                targets = listOf(actress),
                                filter = currentDest.filter,
                                notifyNewFound = false
                            )
                        },
                        onRefreshAll = {
                            viewModel.refresh(
                                targets = visibleActresses,
                                filter = currentDest.filter,
                                notifyNewFound = true
                            )
                        },
                        onClearAllUpdates = {
                            viewModel.clearAllUnreadUpdates(visibleActresses)
                            railSelection = visibleActresses.firstOrNull()?.let {
                                FollowedRailSelection.Actress(it.path)
                            }
                        },
                        onOpenActress = { actress -> openActressDetail(actress, currentDest.filter) },
                        onManageActress = { actress -> editingActressGroups = actress },
                        onRetry = { path -> viewModel.retry(path, filter = currentDest.filter) },
                        onLoadMore = { actress -> viewModel.loadMore(actress, filter = currentDest.filter) },
                        onVideoClick = onVideoClick,
                        contentAlpha = { refreshAlpha.value },
                        contentAlphaActive = refreshDimActive,
                        topInset = floatingHeaderTopInset(),
                        scrollToTopTick = scrollToTopTick
                    )
                }
            }
        }

        FloatingGlassHeader(
            hazeState = pageHazeState,
            contentHorizontalPadding = if (destination is FollowedDestination.Content || onBack != null) 12.dp else 16.dp,
            modifier = Modifier.align(Alignment.TopCenter),
            navigationIcon = if (destination is FollowedDestination.Content || onBack != null) {
                {
                    GlassIconButton(
                        onClick = {
                            haptics.tick()
                            if (destination is FollowedDestination.Content) {
                                destination = FollowedDestination.Overview
                            } else {
                                onBack?.invoke()
                            }
                        },
                        hazeState = pageHazeState
                    ) {
                        Icon(
                            AppIcons.ArrowBack,
                            contentDescription = stringResource(R.string.followed_back)
                        )
                    }
                }
            } else {
                null
            },
            title = {
                FloatingHeaderTitle(text = topTitle)
            },
            actions = {
                if (contentFilter != null) {
                    val activePref = viewSitePreferences[followedFilterViewKey(contentFilter)]
                        ?: DEFAULT_FOLLOWED_SITE_PREFERENCE
                    FollowedSitePreferenceToggle(
                        current = activePref,
                        activeSiteBadge = container.siteRegistry.shortBadge(activeSiteId),
                        hazeState = pageHazeState,
                        onSelect = { pref ->
                            haptics.tick()
                            viewModel.setSitePreference(contentFilter, pref)
                        }
                    )
                    GlassButtonGroup(
                        hazeState = pageHazeState,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    ) {
                        GlassGroupIconButton(
                            onClick = {
                                haptics.tick()
                                val next = if (followedCardLayout == FollowedCardLayout.COMPACT_ROW) {
                                    FollowedCardLayout.LARGE_CARD
                                } else {
                                    FollowedCardLayout.COMPACT_ROW
                                }
                                container.setFollowedCardLayout(next)
                            }
                        ) {
                            Icon(
                                imageVector = if (followedCardLayout == FollowedCardLayout.COMPACT_ROW) {
                                    AppIcons.ViewAgendaOutlined
                                } else {
                                    AppIcons.ViewListCompact
                                },
                                contentDescription = stringResource(
                                    if (followedCardLayout == FollowedCardLayout.COMPACT_ROW) {
                                        R.string.followed_card_layout_to_large
                                    } else {
                                        R.string.followed_card_layout_to_compact
                                    }
                                )
                            )
                        }
                        if (visibleActresses.isNotEmpty()) {
                            GlassGroupIconButton(
                                onClick = {
                                    haptics.confirm()
                                    viewModel.refresh(
                                        targets = visibleActresses,
                                        filter = contentFilter,
                                        notifyNewFound = true
                                    )
                                }
                            ) {
                                Icon(
                                    AppIcons.Refresh,
                                    contentDescription = stringResource(R.string.followed_refresh)
                                )
                            }
                        }
                    }
                } else {
                    WorkspaceSwitcherChip(
                        activeWorkspaceId = activeWorkspaceId,
                        hazeState = pageHazeState,
                        onSelectWorkspace = container::switchActiveWorkspace
                    )
                    if (actresses.isNotEmpty()) {
                        GlassIconButton(
                            onClick = {
                                haptics.confirm()
                                viewModel.refresh(actresses, filter = FollowedFilter.All)
                            },
                            hazeState = pageHazeState,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        ) {
                            Icon(
                                AppIcons.Refresh,
                                contentDescription = stringResource(R.string.followed_refresh)
                            )
                        }
                    }
                }
            }
        )

        AppSnackbarHost(
            snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .then(
                    if (onBack == null) {
                        Modifier.padding(
                            bottom = LocalBottomBarInset.current + if (floatingNavBar) navBarBottom else 0.dp
                        )
                    } else {
                        Modifier.navigationBarsPadding()
                    }
                ),
            hazeState = pageHazeState
        )
    }

    if (groupSortEditor) {
        FollowGroupSortSheet(
            groups = groups,
            onConfirm = { orderedIds -> viewModel.reorderGroups(orderedIds) },
            onDismiss = { groupSortEditor = false }
        )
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
        val aliasSiteId = pickAliasSiteId(target)
        FollowGroupPickerSheet(
            groups = groups,
            initialGroupIds = memberships[target.path].orEmpty(),
            isFollowed = true,
            createGroup = { name -> viewModel.createGroup(name) },
            onConfirm = { newGroupIds ->
                viewModel.replaceActressGroups(target.path, newGroupIds, target.japaneseName)
            },
            onUnfollow = { performUnfollow(target) },
            onManageAliases = aliasSiteId?.let { siteId ->
                { aliasManageRequest = target.path to siteId }
            },
            onMergeToOther = if (actresses.size > 1) {
                { mergeTargetSource = target }
            } else {
                null
            },
            onDismiss = { editingActressGroups = null }
        )
    }

    aliasManageRequest?.let { (actressPath, siteId) ->
        actresses.firstOrNull { it.path == actressPath }?.let { actress ->
            FollowedAliasManageSheet(
                actress = actress,
                siteId = siteId,
                siteLabel = container.siteRegistry.shortBadge(siteId),
                currentPath = null,
                onOpenPath = { targetPath ->
                    aliasManageRequest = null
                    onOpenChannel(siteId, actress.japaneseName.ifBlank { actress.name }, targetPath)
                },
                onPromotePreferred = { target, site, preferred ->
                    activeWorkspace.followedActressRepository.promotePreferredSitePath(
                        target.path,
                        site,
                        preferred
                    )
                },
                onRemoveAlias = { target, site, aliasPath ->
                    container.followedActressMergeService.removeAliasPath(
                        target.path,
                        site,
                        aliasPath
                    )
                },
                onChanged = { primaryPath -> viewModel.onActressMerged(primaryPath) },
                onFeedback = { message, tone ->
                    scope.launch {
                        snackbarHostState.showAppSnackbar(message = message, tone = tone)
                    }
                },
                onDismiss = { aliasManageRequest = null }
            )
        }
    }

    mergeTargetSource?.let { source ->
        val currentSource = actresses.firstOrNull { it.path == source.path } ?: source
        FollowedMergeTargetSheet(
            source = currentSource,
            candidates = actresses,
            onMerge = { primaryPath, duplicatePath ->
                container.followedActressMergeService.mergeFollowedActresses(
                    primaryPath,
                    duplicatePath
                )
            },
            onMerged = { primaryPath -> viewModel.onActressMerged(primaryPath) },
            onFeedback = { message, tone ->
                scope.launch {
                    snackbarHostState.showAppSnackbar(message = message, tone = tone)
                }
            },
            onDismiss = { mergeTargetSource = null }
        )
    }
}

@Composable
private fun FollowedSitePreferenceToggle(
    current: FollowedSitePreference,
    activeSiteBadge: String,
    hazeState: HazeState?,
    onSelect: (FollowedSitePreference) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val chipLabel = when (current) {
        FollowedSitePreference.FOLLOW_CURRENT -> stringResource(R.string.followed_site_pref_follow_short)
        FollowedSitePreference.PREFER_123 -> stringResource(R.string.followed_site_pref_123_short)
        FollowedSitePreference.PREFER_LTX -> stringResource(R.string.followed_site_pref_ltx_short)
    }
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val glassMode = LocalLiquidGlassMode.current
    val isColored = current != FollowedSitePreference.FOLLOW_CURRENT
    val useGlass = glassMode != LiquidGlassMode.NONE && hazeState != null
    val glassStyle = if (isColored) {
        GlassStyles.tintedGlassStyle(
            containerColor = scheme.primaryContainer,
            accentColor = scheme.primary,
            mode = glassMode,
            surfaceProfile = SurfaceProfile.Circle,
            ultraDarkAlpha = 0.52f,
            ultraLightAlpha = 0.66f,
            standardDarkAlpha = 0.66f,
            standardLightAlpha = 0.78f
        )
    } else {
        GlassStyles.buttonStyle(mode = glassMode)
    }
    val contentColor = if (isColored) {
        scheme.onPrimaryContainer
    } else {
        scheme.onSurfaceVariant
    }
    val shadowAlpha = if (isDark) 0.26f else 0.10f
    val chipBody: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .height(GLASS_GROUP_ITEM_SIZE)
                .clickable { expanded = true }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = chipLabel,
                style = MaterialTheme.typography.labelMedium.copy(
                    shadow = appOverlayTextShadow()
                ),
                fontWeight = FontWeight.SemiBold,
                color = contentColor
            )
            Icon(
                imageVector = AppIcons.KeyboardArrowDown,
                contentDescription = stringResource(R.string.followed_site_pref_cd),
                tint = contentColor,
                modifier = Modifier.size(16.dp)
            )
        }
    }

    Box(modifier = Modifier.padding(end = 2.dp)) {
        val containerModifier = Modifier
            .elasticPress()
            .shadow(
                elevation = if (isDark) 5.dp else 4.dp,
                shape = CircleShape,
                ambientColor = Color.Black.copy(alpha = shadowAlpha),
                spotColor = Color.Black.copy(alpha = shadowAlpha)
            )
            .clip(CircleShape)
        if (useGlass) {
            Box(
                modifier = containerModifier.hazeGlass(
                    input = HazeInput.Sources(hazeState),
                    style = glassStyle
                ),
                contentAlignment = Alignment.Center
            ) {
                chipBody()
            }
        } else {
            Surface(
                shape = CircleShape,
                color = if (isColored) scheme.primaryContainer else scheme.surfaceContainerHigh,
                modifier = containerModifier
            ) {
                chipBody()
            }
        }
        AppDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            listOf(
                FollowedSitePreference.FOLLOW_CURRENT to stringResource(
                    R.string.followed_site_pref_follow_option,
                    activeSiteBadge
                ),
                FollowedSitePreference.PREFER_123 to stringResource(R.string.followed_site_pref_123_option),
                FollowedSitePreference.PREFER_LTX to stringResource(R.string.followed_site_pref_ltx_option)
            ).forEach { (pref, label) ->
                DropdownMenuItem(
                    text = {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelLarge.copy(
                                shadow = appOverlayTextShadow(),
                                fontWeight = if (pref == current) FontWeight.SemiBold else null
                            ),
                            color = if (pref == current) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                    },
                    trailingIcon = if (pref == current) {
                        {
                            Icon(
                                imageVector = AppIcons.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    } else {
                        null
                    },
                    onClick = {
                        expanded = false
                        onSelect(pref)
                    }
                )
            }
        }
    }
}
