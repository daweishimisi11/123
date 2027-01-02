package com.av123.video.ui.screens.favorites

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.av123.video.ui.components.floatingHeaderTopInset
import com.av123.video.ui.components.rememberSystemMotionEnabled
import com.av123.video.ui.lock.LocalAppLockState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.av123.video.LocalAppContainer
import com.av123.video.data.source.DEFAULT_WORKSPACE_ID
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.LocalBottomBarInset
import com.av123.video.R
import com.av123.video.data.playback.MediaStorageKeys
import com.av123.video.ui.theme.Motion
import com.av123.video.data.prefs.VideoLayout
import com.av123.video.data.repository.FavoriteGroup
import com.av123.video.data.repository.GroupEditResult
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.components.GroupSortItem
import com.av123.video.ui.components.GroupSortSheet
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.util.ScrollToTopOnTickEffect
import com.av123.video.ui.util.rememberAppHaptics
import kotlinx.coroutines.launch

/** 收藏夹新建/重命名编辑弹窗状态 */
internal data class GroupEditorState(
    val renaming: FavoriteGroup?,
    val initialName: String
)

/** 收藏页内部导航位置：文件夹总览 / 某个范围（全部·未分组·指定收藏夹）的内容 */
sealed interface FavoritesDestination {
    data object Overview : FavoritesDestination
    data class Content(val filter: FavoritesFilter) : FavoritesDestination
}

/** 收藏页清弹窗范围：清空全部收藏 / 清空未分组 */
private enum class FavoritesClearScope {
    ALL,
    UNGROUPED
}

/**
 * 判断点击返回时是否应直接退出收藏页回到上一级页面（遵循「从哪来回哪去」原则）：
 * - 从外部（如「我的」页）直接点进某个具体视图时，返回直接回上一页；
 * - 从总览进入子视图时，返回先回到总览。
 */
internal fun shouldPopOnBackFromFavorites(
    directContentEntry: Boolean,
    hasBackCallback: Boolean,
    destination: FavoritesDestination
): Boolean = hasBackCallback && (destination is FavoritesDestination.Overview || directContentEntry)

/** 解析收藏路由参数为初始子位置；无效或缺失参数回退到总览 */
internal fun parseFavoritesRouteFilter(filter: String?, groupId: Long?): FavoritesDestination =
    when (filter?.trim()?.lowercase()) {
        "all" -> FavoritesDestination.Content(FavoritesFilter.All)
        "ungrouped" -> FavoritesDestination.Content(FavoritesFilter.Ungrouped)
        "group" -> if (groupId != null && groupId > 0L) {
            FavoritesDestination.Content(FavoritesFilter.Group(groupId))
        } else {
            FavoritesDestination.Overview
        }
        else -> FavoritesDestination.Overview
    }

/** 序列化收藏页当前子位置，确保从视频详情页返回时保留在原收藏夹/全部视频视图 */
private val FavoritesDestinationSaver = Saver<FavoritesDestination, String>(
    save = { dest ->
        when (dest) {
            FavoritesDestination.Overview -> "overview"
            is FavoritesDestination.Content -> when (val filter = dest.filter) {
                FavoritesFilter.All -> "all"
                FavoritesFilter.Ungrouped -> "ungrouped"
                is FavoritesFilter.Group -> "group:${filter.groupId}"
            }
        }
    },
    restore = { raw ->
        when {
            raw == "all" -> FavoritesDestination.Content(FavoritesFilter.All)
            raw == "ungrouped" -> FavoritesDestination.Content(FavoritesFilter.Ungrouped)
            raw.startsWith("group:") -> raw.removePrefix("group:").toLongOrNull()
                ?.let { FavoritesDestination.Content(FavoritesFilter.Group(it)) }
                ?: FavoritesDestination.Overview
            else -> FavoritesDestination.Overview
        }
    }
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FavoritesScreen(
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onBack: (() -> Unit)? = null,
    initialDestination: FavoritesDestination = FavoritesDestination.Overview,
    scrollToTopTick: Int = 0
) {
    val container = LocalAppContainer.current
    val activeWorkspaceId by container.activeWorkspaceId.collectAsStateWithLifecycle()
    val activeWorkspace = remember(activeWorkspaceId) {
        container.workspaceManager.containerForWorkspace(activeWorkspaceId)
    }
    val viewModel: FavoritesViewModel = viewModel(key = "favorites_$activeWorkspaceId") {
        FavoritesViewModel(
            favoriteRepository = activeWorkspace.favoriteRepository,
            coverResolver = container.crossSiteCoverResolver
        )
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val appSettings by container.appSettingsState.collectAsStateWithLifecycle()
    val listLayout = appSettings.settings.videoLayout == VideoLayout.LIST
    // 本页有自己的 SnackbarHost：悬浮底栏占位为 0，需要手动补胶囊与手势条高度
    val floatingNavBar = appSettings.settings.floatingNavBar
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val haptics = rememberAppHaptics()
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val pageHazeState = rememberHazeState()
    val isDefaultWorkspace = activeWorkspaceId == DEFAULT_WORKSPACE_ID
    val importManager = remember(container) { container.favoriteImportManager }
    val importTask by importManager.task.collectAsStateWithLifecycle()

    val directContentEntry = initialDestination is FavoritesDestination.Content
    var destination by rememberSaveable(stateSaver = FavoritesDestinationSaver) {
        mutableStateOf<FavoritesDestination>(initialDestination)
    }
    var clearScope by remember { mutableStateOf<FavoritesClearScope?>(null) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }
    var sort by rememberSaveable { mutableStateOf(FavoritesSort.RECENT) }
    var searchActive by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    // 新建/重命名弹窗；null 不展示
    var groupEditor by remember { mutableStateOf<GroupEditorState?>(null) }
    // 待确认删除的收藏夹；null 不展示
    var pendingDeleteGroup by remember { mutableStateOf<FavoriteGroup?>(null) }
    // 多选“加入收藏夹”底部抽屉
    var showPicker by remember { mutableStateOf(false) }
    // 长按文件夹弹出的操作表；null 不展示
    var folderActionsFor by remember { mutableStateOf<FavoriteGroup?>(null) }
    // 收藏夹顺序编辑面板
    var groupSortEditor by remember { mutableStateOf(false) }
    // 导入视频列表抽屉（Boolean 控显隐 + 可选预选收藏夹 id）
    var showImportSheet by remember { mutableStateOf(false) }
    var importSheetInitialGroupId by remember { mutableStateOf<Long?>(null) }
    var showImportDetail by remember { mutableStateOf(false) }
    var confirmCancelImport by remember { mutableStateOf(false) }

    val contentFilter = (destination as? FavoritesDestination.Content)?.filter
    val selectedGroup = contentFilter as? FavoritesFilter.Group

    fun exitSelection() {
        selectionMode = false
        selectedIds = emptySet()
    }

    fun switchDestination(next: FavoritesDestination) {
        if (destination == next) return
        exitSelection()
        // 搜索属于当前范围：真正切换子页时才收起并清空，从详情页返回时保留
        searchActive = false
        searchQuery = ""
        destination = next
    }

    // 当前查看的收藏夹被删除：直达进入时直接返回来源页，否则回总览（仅首帧快照到达后检查）
    LaunchedEffect(state.loaded, state.groups, destination) {
        if (state.loaded && selectedGroup != null && state.groups.none { it.id == selectedGroup.groupId }) {
            if (directContentEntry && onBack != null) onBack()
            else switchDestination(FavoritesDestination.Overview)
        }
    }

    // 返回键优先级：多选 → 退出多选；直达子视图且有上一页 → 不拦截（交由系统/NavHost 回上一页）；否则回总览
    val shouldReturnToOverview = !directContentEntry && destination !is FavoritesDestination.Overview
    BackHandler(enabled = selectionMode || shouldReturnToOverview) {
        if (selectionMode) exitSelection() else switchDestination(FavoritesDestination.Overview)
    }

    // 重复点击底栏「收藏」Tab：退出多选并回到总览
    ScrollToTopOnTickEffect(scrollToTopTick = scrollToTopTick) {
        exitSelection()
        if (destination !is FavoritesDestination.Overview) {
            switchDestination(FavoritesDestination.Overview)
        }
    }

    val scopedRecords = remember(state, contentFilter) {
        contentFilter?.let { state.filtered(it) } ?: emptyList()
    }
    val visibleRecords = remember(scopedRecords, searchQuery, sort, contentFilter, state) {
        val recentTimestampOf: (com.av123.video.data.model.FavoriteRecord) -> Long =
            when (contentFilter) {
                is FavoritesFilter.Group -> { record -> state.recentTimestampInGroup(contentFilter.groupId, record) }
                else -> { record -> record.favoritedAt }
            }
        sortFavorites(searchFavorites(scopedRecords, searchQuery), sort, recentTimestampOf)
    }
    val visibleKeys = remember(visibleRecords) { visibleRecords.map(::favoriteStorageKey) }

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = destination,
            transitionSpec = {
                // 进入内容：横向滑入；返回总览：反向滑出（与路由横滑同一方向语言）
                (slideInHorizontally(Motion.pageEnter<IntOffset>()) { it / 4 } +
                    fadeIn(Motion.PageEnter)) togetherWith
                    (slideOutHorizontally(Motion.pageExit<IntOffset>()) { it / 4 } +
                        fadeOut(Motion.PageExit))
            },
            label = "favoritesDestination",
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(state = pageHazeState, zIndex = 0f)
        ) { dest ->
            when (dest) {
                FavoritesDestination.Overview ->
                    FavoritesOverview(
                        state = state,
                        onOpenFilter = { filter ->
                            switchDestination(FavoritesDestination.Content(filter))
                        },
                        onFolderActions = { group -> folderActionsFor = group },
                        onEditGroups = { groupSortEditor = true },
                        showImportHintInEmpty = isDefaultWorkspace,
                        importBanner = importTask?.takeIf { isDefaultWorkspace }?.let { activeTask ->
                            {
                                FavoritesImportBanner(
                                    task = activeTask,
                                    onPause = { importManager.pause() },
                                    onResume = { importManager.resume() },
                                    onRetryFailed = { importManager.retryFailed() },
                                    onCopyNotFound = { codes ->
                                        copyCodesToClipboard(context, codes)
                                        scope.launch {
                                            snackbarHostState.showAppSnackbar(
                                                message = resources.getString(
                                                    R.string.favorite_import_copied_not_found,
                                                    codes.size
                                                ),
                                                tone = SnackbarTone.Success,
                                                duration = SnackbarDuration.Short
                                            )
                                        }
                                    },
                                    onOpenDetails = { showImportDetail = true },
                                    onDismiss = { importManager.dismissFinished() },
                                    onRequestCancel = { confirmCancelImport = true }
                                )
                            }
                        },
                        topInset = floatingHeaderTopInset()
                    )

                is FavoritesDestination.Content -> {
                    val lastAddedAt = when (val f = dest.filter) {
                        FavoritesFilter.All -> state.totalLastFavoritedAt
                        FavoritesFilter.Ungrouped -> scopedRecords.firstOrNull()?.favoritedAt
                        is FavoritesFilter.Group -> state.lastAddedAt(f.groupId)
                            ?: state.groups.firstOrNull { it.id == f.groupId }?.createdAt
                    }
                    FavoritesContent(
                        filter = dest.filter,
                        records = visibleRecords,
                        totalCount = scopedRecords.size,
                        lastAddedAt = lastAddedAt,
                        sort = sort,
                        onSortChange = { sort = it },
                        searchActive = searchActive,
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        selectionMode = selectionMode,
                        selectedIds = selectedIds,
                        onToggleSelection = { id ->
                            selectedIds =
                                if (id in selectedIds) selectedIds - id else selectedIds + id
                        },
                        onEnterSelection = { id ->
                            selectionMode = true
                            selectedIds = setOf(id)
                        },
                        onVideoClick = onVideoClick,
                        listLayout = listLayout,
                        topInset = floatingHeaderTopInset(),
                        onSwipeDelete = { record ->
                            val recordKey = MediaStorageKeys.storageKey(record.video.siteId, record.video.id)
                            val groupFilter = dest.filter as? FavoritesFilter.Group
                            if (groupFilter != null) {
                                viewModel.removeFromGroup(
                                    groupFilter.groupId,
                                    listOf(recordKey)
                                )
                                scope.launch {
                                    val result = snackbarHostState.showAppSnackbar(
                                        message = resources.getString(
                                            R.string.favorites_removed_from_group_single
                                        ),
                                        tone = SnackbarTone.Removal,
                                        actionLabel = resources.getString(R.string.favorites_undo),
                                        withDismissAction = true,
                                        duration = SnackbarDuration.Short
                                    )
                                    if (result == SnackbarResult.ActionPerformed) {
                                        viewModel.addToGroup(
                                            groupFilter.groupId,
                                            listOf(recordKey)
                                        )
                                    }
                                }
                            } else {
                                val removedMemberships = state.groupItems.filter {
                                    MediaStorageKeys.storageKey(it.siteId, it.videoId) == recordKey
                                }
                                viewModel.delete(setOf(recordKey))
                                scope.launch {
                                    val result = snackbarHostState.showAppSnackbar(
                                        message = resources.getString(
                                            R.string.favorites_deleted_single
                                        ),
                                        tone = SnackbarTone.Removal,
                                        actionLabel = resources.getString(R.string.favorites_undo),
                                        withDismissAction = true,
                                        duration = SnackbarDuration.Short
                                    )
                                    if (result == SnackbarResult.ActionPerformed) {
                                        viewModel.restore(listOf(record), removedMemberships)
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }

        // 内容页多选 → 多选操作栏叠在普通顶栏之上平滑进退场；锁屏/减少动态效果时立即切换，退场与被遮挡期间禁用点击
        val motionEnabled = rememberSystemMotionEnabled()
        val isLockedOrPending = LocalAppLockState.current?.isLockedOrPendingRelock() == true
        val animateTopBars = motionEnabled && !isLockedOrPending
        val showSelectionBar = selectionMode && destination is FavoritesDestination.Content
        val selectionTransitionState = remember { MutableTransitionState(showSelectionBar) }
        selectionTransitionState.targetState = showSelectionBar
        val currentAllSelected = allVisibleFavoritesSelected(visibleKeys, selectedIds)
        var lastSelectionCount by remember { mutableIntStateOf(0) }
        var lastSelectionAllSelected by remember { mutableStateOf(false) }
        var lastSelectionGroup by remember { mutableStateOf<FavoritesFilter.Group?>(null) }
        LaunchedEffect(showSelectionBar, selectedIds.size, currentAllSelected, selectedGroup) {
            if (showSelectionBar) {
                lastSelectionCount = selectedIds.size
                lastSelectionAllSelected = currentAllSelected
                lastSelectionGroup = selectedGroup
            }
        }
        val selectionEnter = remember(animateTopBars) {
            if (animateTopBars) {
                fadeIn(
                    animationSpec = tween(
                        durationMillis = Motion.FADE_THROUGH_MS,
                        easing = Motion.EmphasizedDecelerateEasing
                    )
                ) + slideInVertically(
                    animationSpec = tween(
                        durationMillis = Motion.FADE_THROUGH_MS,
                        easing = Motion.EmphasizedDecelerateEasing
                    ),
                    initialOffsetY = { -it / 8 }
                )
            } else {
                EnterTransition.None
            }
        }
        val selectionExit = remember(animateTopBars) {
            if (animateTopBars) {
                fadeOut(
                    animationSpec = tween(
                        durationMillis = Motion.OVERLAY_MS,
                        easing = Motion.EmphasizedAccelerateEasing
                    )
                ) + slideOutVertically(
                    animationSpec = tween(
                        durationMillis = Motion.OVERLAY_MS,
                        easing = Motion.EmphasizedAccelerateEasing
                    ),
                    targetOffsetY = { -it / 8 }
                ) + scaleOut(
                    animationSpec = tween(
                        durationMillis = Motion.OVERLAY_MS,
                        easing = Motion.EmphasizedAccelerateEasing
                    ),
                    targetScale = 0.965f,
                    transformOrigin = TransformOrigin(0.5f, 0f)
                )
            } else {
                ExitTransition.None
            }
        }
        val isSelectionFullyShown = showSelectionBar &&
            selectionTransitionState.isIdle &&
            selectionTransitionState.currentState
        val normalBarInteractive = !showSelectionBar && selectionTransitionState.isIdle
        val normalBarAlpha by animateFloatAsState(
            targetValue = if (showSelectionBar) 0f else 1f,
            animationSpec = if (!animateTopBars) {
                snap()
            } else if (showSelectionBar) {
                tween(
                    durationMillis = Motion.OVERLAY_MS,
                    easing = Motion.EmphasizedAccelerateEasing
                )
            } else {
                tween(
                    durationMillis = Motion.FADE_THROUGH_MS,
                    easing = Motion.EmphasizedDecelerateEasing
                )
            },
            label = "favoritesNormalTopBarAlpha"
        )

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
        ) {
            if (!isSelectionFullyShown) {
                Crossfade(
                    targetState = destination to selectedGroup,
                    animationSpec = if (animateTopBars) Motion.FadeThrough else snap(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer { alpha = normalBarAlpha }
                        .then(
                            if (normalBarInteractive) {
                                Modifier
                            } else {
                                Modifier.pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            awaitPointerEvent(PointerEventPass.Initial)
                                                .changes
                                                .forEach { it.consume() }
                                        }
                                    }
                                }
                            }
                        ),
                    label = "favoritesTopBar"
                ) { (dest, _) ->
                    FavoritesTopBar(
                        destination = dest,
                        totalCount = state.records.size,
                        ungroupedCount = state.ungroupedCount,
                        onBack = if (dest is FavoritesDestination.Overview && onBack == null) {
                            null
                        } else {
                            {
                                if (normalBarInteractive) {
                                    if (shouldPopOnBackFromFavorites(directContentEntry, onBack != null, dest)) {
                                        onBack?.invoke()
                                    } else {
                                        switchDestination(FavoritesDestination.Overview)
                                    }
                                }
                            }
                        },
                        onClear = {
                            if (normalBarInteractive) clearScope = FavoritesClearScope.ALL
                        },
                        onClearUngrouped = {
                            if (normalBarInteractive) clearScope = FavoritesClearScope.UNGROUPED
                        },
                        onGroupMenu = { group ->
                            if (normalBarInteractive) folderActionsFor = group
                        },
                        resolveGroup = { id -> state.groups.firstOrNull { it.id == id } },
                        onNewGroup = if (dest is FavoritesDestination.Overview) {
                            {
                                if (normalBarInteractive) {
                                    groupEditor = GroupEditorState(renaming = null, initialName = "")
                                }
                            }
                        } else {
                            null
                        },
                        onImportList = if (dest is FavoritesDestination.Overview && isDefaultWorkspace) {
                            {
                                if (normalBarInteractive) {
                                    importSheetInitialGroupId = null
                                    showImportSheet = true
                                }
                            }
                        } else {
                            null
                        },
                        onSearchClick = if (dest is FavoritesDestination.Content) {
                            {
                                if (normalBarInteractive) {
                                    searchActive = !searchActive
                                    if (!searchActive) searchQuery = ""
                                }
                            }
                        } else {
                            null
                        },
                        hazeState = pageHazeState
                    )
                }
            }

            AnimatedVisibility(
                visibleState = selectionTransitionState,
                enter = selectionEnter,
                exit = selectionExit,
                label = "favoritesSelectionTopBar"
            ) {
                val isInteractive = transition.targetState == EnterExitState.Visible && !isLockedOrPending
                val displayCount = if (isInteractive) selectedIds.size else lastSelectionCount
                val displayAllSelected = if (isInteractive) currentAllSelected else lastSelectionAllSelected
                val displayGroupFilter = if (isInteractive) selectedGroup else lastSelectionGroup
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (isInteractive) {
                                Modifier
                            } else {
                                Modifier.pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            awaitPointerEvent(PointerEventPass.Initial)
                                                .changes
                                                .forEach { it.consume() }
                                        }
                                    }
                                }
                            }
                        )
                ) {
                    SelectionTopBar(
                        count = displayCount,
                        allSelected = displayAllSelected,
                        onClose = {
                            if (isInteractive) exitSelection()
                        },
                        onToggleAll = {
                            if (isInteractive) {
                                selectedIds = toggleSelectAllVisible(visibleKeys, selectedIds)
                            }
                        },
                        onDelete = {
                            if (!isInteractive) return@SelectionTopBar
                            val deletedIds = selectedIds
                            exitSelection()
                            if (displayGroupFilter != null) {
                                viewModel.removeFromGroup(displayGroupFilter.groupId, deletedIds)
                                scope.launch {
                                    val result = snackbarHostState.showAppSnackbar(
                                        message = resources.getString(
                                            R.string.favorites_removed_from_group_multi,
                                            deletedIds.size
                                        ),
                                        tone = SnackbarTone.Removal,
                                        actionLabel = resources.getString(R.string.favorites_undo),
                                        withDismissAction = true,
                                        duration = SnackbarDuration.Short
                                    )
                                    if (result == SnackbarResult.ActionPerformed) {
                                        viewModel.addToGroup(displayGroupFilter.groupId, deletedIds)
                                    }
                                }
                            } else {
                                val deleted = selectedFavoriteRecordsInScope(scopedRecords, deletedIds)
                                val deletedMemberships = state.groupItems.filter {
                                    MediaStorageKeys.storageKey(it.siteId, it.videoId) in deletedIds
                                }
                                viewModel.delete(deletedIds)
                                scope.launch {
                                    val result = snackbarHostState.showAppSnackbar(
                                        message = resources.getString(
                                            R.string.favorites_deleted_multi, deleted.size
                                        ),
                                        tone = SnackbarTone.Removal,
                                        actionLabel = resources.getString(R.string.favorites_undo),
                                        withDismissAction = true,
                                        duration = SnackbarDuration.Short
                                    )
                                    if (result == SnackbarResult.ActionPerformed) {
                                        viewModel.restore(deleted, deletedMemberships)
                                    }
                                }
                            }
                        },
                        onManageGroups = {
                            if (isInteractive) showPicker = true
                        },
                        hazeState = pageHazeState
                    )
                }
            }
        }

        AppSnackbarHost(
            snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = LocalBottomBarInset.current),
            hazeState = pageHazeState
        )
    }

    clearScope?.let { scopeToClear ->
        val isUngroupedClear = scopeToClear == FavoritesClearScope.UNGROUPED
        val targetRecords = if (isUngroupedClear) state.ungroupedRecords else state.records
        AppAlertDialog(
            onDismissRequest = { clearScope = null },
            title = {
                Text(
                    stringResource(
                        if (isUngroupedClear) R.string.favorites_clear_ungrouped
                        else R.string.favorites_clear
                    )
                )
            },
            text = {
                Text(
                    if (isUngroupedClear) {
                        stringResource(R.string.favorites_clear_ungrouped_confirm, targetRecords.size)
                    } else {
                        stringResource(R.string.favorites_clear_confirm)
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    haptics.confirm()
                    // 清空先快照全部记录与分组归属：撤销可按原收藏时间与收藏夹完整恢复
                    val cleared = targetRecords
                    val clearedMemberships = if (isUngroupedClear) emptyList() else state.groupItems
                    if (isUngroupedClear) {
                        viewModel.delete(cleared.map(::favoriteStorageKey))
                    } else {
                        viewModel.clear()
                    }
                    clearScope = null
                    scope.launch {
                        val result = snackbarHostState.showAppSnackbar(
                            message = resources.getString(
                                R.string.favorites_deleted_multi, cleared.size
                            ),
                            tone = SnackbarTone.Removal,
                            actionLabel = resources.getString(R.string.favorites_undo),
                            withDismissAction = true,
                            duration = SnackbarDuration.Short
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            viewModel.restore(cleared, clearedMemberships)
                        }
                    }
                }) { Text(stringResource(R.string.favorites_clear_confirm_yes)) }
            },
            dismissButton = {
                TextButton(onClick = { clearScope = null }) {
                    Text(stringResource(R.string.favorites_clear_confirm_no))
                }
            }
        )
    }

    // 新建/重命名收藏夹命名弹窗
    groupEditor?.let { editor ->
        GroupNameDialog(
            title = if (editor.renaming != null) {
                stringResource(R.string.favorites_rename_group)
            } else {
                stringResource(R.string.favorites_new_group)
            },
            initialName = editor.initialName,
            onDismiss = { groupEditor = null },
            onSubmit = { name ->
                val renaming = editor.renaming
                if (renaming == null) {
                    viewModel.createGroupAndWait(name)
                } else {
                    viewModel.renameGroupAndWait(renaming.id, name)
                }.also { if (it is GroupEditResult.Success) groupEditor = null }
            }
        )
    }

    // 删除收藏夹确认
    pendingDeleteGroup?.let { group ->
        AppAlertDialog(
            onDismissRequest = { pendingDeleteGroup = null },
            title = { Text(stringResource(R.string.favorites_delete_group)) },
            text = { Text(stringResource(R.string.favorites_delete_group_confirm, group.name)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteGroup(group.id)
                    pendingDeleteGroup = null
                }) { Text(stringResource(R.string.favorites_delete_group_confirm_yes)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteGroup = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    // 多选：多对多三态文件夹选择器
    if (showPicker) {
        FolderPickerSheet(
            groups = state.groups,
            memberships = state.memberships,
            selectedVideoIds = selectedIds,
            createGroup = { viewModel.createGroupAndWait(it) },
            onDismiss = { showPicker = false },
            onConfirm = { diff ->
                val targetKeys = selectedIds
                val previousMemberships = state.groupItems.filter {
                    MediaStorageKeys.storageKey(it.siteId, it.videoId) in targetKeys
                }
                showPicker = false
                if (diff.toAddGroupIds.isNotEmpty() || diff.toRemoveGroupIds.isNotEmpty()) {
                    viewModel.applyGroupMembershipChanges(
                        storageKeys = targetKeys,
                        toAddGroupIds = diff.toAddGroupIds,
                        toRemoveGroupIds = diff.toRemoveGroupIds
                    )
                    val allRemovedToUngrouped = diff.toAddGroupIds.isEmpty() &&
                        targetKeys.all { key ->
                            (state.memberships[key].orEmpty() - diff.toRemoveGroupIds).isEmpty()
                        }
                    val message = when {
                        allRemovedToUngrouped -> resources.getString(R.string.favorites_moved_to_ungrouped)
                        diff.toRemoveGroupIds.isEmpty() && diff.toAddGroupIds.size == 1 -> {
                            val groupName = state.groups.firstOrNull {
                                it.id == diff.toAddGroupIds.single()
                            }?.name.orEmpty()
                            resources.getString(R.string.favorites_added_group, groupName)
                        }
                        else -> resources.getString(R.string.favorites_groups_updated)
                    }
                    scope.launch {
                        val result = snackbarHostState.showAppSnackbar(
                            message = message,
                            tone = SnackbarTone.Success,
                            actionLabel = resources.getString(R.string.favorites_undo),
                            withDismissAction = true,
                            duration = SnackbarDuration.Short
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            viewModel.restoreGroupMemberships(targetKeys, previousMemberships)
                        }
                    }
                }
            }
        )
    }

    // 长按文件夹：操作表
    folderActionsFor?.let { group ->
        FolderActionsSheet(
            group = group,
            onDismiss = { folderActionsFor = null },
            onRename = {
                folderActionsFor = null
                groupEditor = GroupEditorState(renaming = group, initialName = group.name)
            },
            onDelete = {
                folderActionsFor = null
                pendingDeleteGroup = group
            },
            onImportIntoGroup = if (isDefaultWorkspace) {
                {
                    folderActionsFor = null
                    importSheetInitialGroupId = group.id
                    showImportSheet = true
                }
            } else {
                null
            }
        )
    }

    if (showImportSheet && isDefaultWorkspace) {
        FavoritesImportSheet(
            groups = state.groups,
            initialGroupId = importSheetInitialGroupId,
            createGroup = { viewModel.createGroupAndWait(it) },
            onStartImport = { groupId, groupName, codes, sources ->
                importManager.startNewTask(
                    groupId = groupId,
                    groupName = groupName,
                    codes = codes,
                    sources = sources
                )
            },
            onDismiss = {
                showImportSheet = false
                importSheetInitialGroupId = null
            }
        )
    }

    if (showImportDetail && isDefaultWorkspace) {
        importTask?.let { task ->
            FavoriteImportDetailSheet(
                task = task,
                onRetryFailed = { importManager.retryFailed() },
                onCopyNotFound = { codes ->
                    copyCodesToClipboard(context, codes)
                    scope.launch {
                        snackbarHostState.showAppSnackbar(
                            message = resources.getString(
                                R.string.favorite_import_copied_not_found,
                                codes.size
                            ),
                            tone = SnackbarTone.Success,
                            duration = SnackbarDuration.Short
                        )
                    }
                },
                onDismiss = { showImportDetail = false }
            )
        }
    }

    if (confirmCancelImport) {
        AppAlertDialog(
            onDismissRequest = { confirmCancelImport = false },
            title = { Text(stringResource(R.string.favorite_import_cancel)) },
            text = { Text(stringResource(R.string.favorite_import_cancel_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    haptics.confirm()
                    importManager.cancelAndClear()
                    confirmCancelImport = false
                    showImportDetail = false
                }) {
                    Text(
                        stringResource(R.string.favorite_import_cancel),
                        color = androidx.compose.material3.MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmCancelImport = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    if (groupSortEditor) {
        GroupSortSheet(
            items = state.groups.map { GroupSortItem(id = it.id, name = it.name) },
            title = stringResource(R.string.favorites_group_sort_title),
            hint = stringResource(R.string.followed_group_sort_hint),
            doneText = stringResource(R.string.favorites_dialog_done),
            onConfirm = { orderedIds -> viewModel.reorderGroups(orderedIds) },
            onDismiss = { groupSortEditor = false }
        )
    }
}
