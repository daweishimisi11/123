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
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.prefs.FollowedSitePreference
import com.av123.video.data.repository.FollowedActress
import com.av123.video.data.repository.FollowedActressGroup
import com.av123.video.data.source.isJapaneseScriptChar
import com.av123.video.ui.components.ActressAvatar
import com.av123.video.ui.components.AppDropdownMenu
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
    val viewModel: FollowedViewModel = viewModel {
        FollowedViewModel(
            followedActressRepository = container.followedActressRepository,
            siteRegistry = container.siteRegistry,
            preferredSiteId = container.videoRepository.activeSiteId.value,
            coverResolver = container.crossSiteCoverResolver,
            crossSiteActressResolver = container.crossSiteActressResolver,
            actressOverrideDao = container.database.actressOverrideDao(),
            actressMappingDao = container.database.actressMappingDao(),
            sitePreferencesFlow = container.followedViewSitePreferencesState,
            onSaveSitePreference = container::setFollowedViewSitePreference,
            activeSiteIdFlow = container.videoRepository.activeSiteId
        )
    }
    val actresses by viewModel.actresses.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val memberships by viewModel.memberships.collectAsStateWithLifecycle()
    val feeds by viewModel.feeds.collectAsStateWithLifecycle()
    val viewSitePreferences by viewModel.viewSitePreferences.collectAsStateWithLifecycle()
    val isPullRefreshing by viewModel.isPullRefreshing.collectAsStateWithLifecycle()
    val refreshTick by viewModel.refreshFinishTick.collectAsStateWithLifecycle()
    val allActressesExpanded by viewModel.allActressesExpanded.collectAsStateWithLifecycle()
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
    var groupSortEditor by remember { mutableStateOf(false) }
    var editingActressGroups by remember { mutableStateOf<FollowedActress?>(null) }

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
        onOpenChannel(targetSite, actress.name, targetPath)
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
                    if (contentFilter != null) {
                        val activePref = viewSitePreferences[followedFilterViewKey(contentFilter)]
                            ?: FollowedSitePreference.FOLLOW_CURRENT
                        FollowedSitePreferenceToggle(
                            current = activePref,
                            activeSiteBadge = container.siteRegistry.shortBadge(activeSiteId),
                            onSelect = { pref ->
                                haptics.tick()
                                viewModel.setSitePreference(contentFilter, pref)
                            }
                        )
                        if (visibleActresses.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    haptics.confirm()
                                    viewModel.refresh(visibleActresses, filter = contentFilter)
                                }
                            ) {
                                Icon(
                                    AppIcons.Refresh,
                                    contentDescription = stringResource(R.string.followed_refresh)
                                )
                            }
                        }
                    } else if (actresses.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                haptics.confirm()
                                viewModel.refresh(actresses, filter = FollowedFilter.All)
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
                    }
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
                        onRefresh = { viewModel.refresh(visibleActresses, filter = currentDest.filter) },
                        onOpenActress = { actress -> openActressDetail(actress, currentDest.filter) },
                        onManageActress = { actress -> editingActressGroups = actress },
                        onRetry = { path -> viewModel.retry(path, filter = currentDest.filter) },
                        onVideoClick = onVideoClick,
                        contentAlpha = refreshAlpha.value
                    )
                }
            }
        }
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

@Composable
private fun FollowedSitePreferenceToggle(
    current: FollowedSitePreference,
    activeSiteBadge: String,
    onSelect: (FollowedSitePreference) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val chipLabel = when (current) {
        FollowedSitePreference.FOLLOW_CURRENT -> stringResource(R.string.followed_site_pref_follow_short)
        FollowedSitePreference.PREFER_123 -> stringResource(R.string.followed_site_pref_123_short)
        FollowedSitePreference.PREFER_LTX -> stringResource(R.string.followed_site_pref_ltx_short)
    }

    Box(modifier = Modifier.padding(end = 4.dp)) {
        Surface(
            shape = CircleShape,
            color = if (current == FollowedSitePreference.FOLLOW_CURRENT) {
                MaterialTheme.colorScheme.surfaceContainerHigh
            } else {
                MaterialTheme.colorScheme.primaryContainer
            },
            modifier = Modifier
                .clip(CircleShape)
                .clickable { expanded = true }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = chipLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = if (current == FollowedSitePreference.FOLLOW_CURRENT) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    }
                )
                Icon(
                    imageVector = AppIcons.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.followed_site_pref_cd),
                    tint = if (current == FollowedSitePreference.FOLLOW_CURRENT) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    },
                    modifier = Modifier.size(16.dp)
                )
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
                    text = { Text(label) },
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FollowedContent(
    actresses: List<FollowedActress>,
    feeds: Map<String, ActressFeedState>,
    isPullRefreshing: Boolean,
    emptyTitle: String,
    emptySubtitle: String,
    onRefresh: () -> Unit,
    onOpenActress: (FollowedActress) -> Unit,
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(actresses, key = { it.path }) { actress ->
                        FollowedActressChip(
                            actress = actress,
                            dimmed = feeds[actress.path].isLoadedEmpty(),
                            onClick = { onOpenActress(actress) },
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
                ActressFeedSection(
                    actress = actress,
                    feed = feeds[actress.path],
                    onOpenChannel = { onOpenActress(actress) },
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

/** 胶囊名字区单行槽位高度与基线偏移：按 FirstBaseline 对齐，消除跨字体/跨语种度量差异 */
private val CHIP_NAME_ROW_HEIGHT = 15.sp
private val CHIP_NAME_BASELINE_OFFSET = 12.sp

private fun isCompactSpace(ch: Char): Boolean = ch == '\u3000' || ch.isWhitespace()
private fun isOpenParen(ch: Char): Boolean = ch == '(' || ch == '（'
private fun isCloseParen(ch: Char): Boolean = ch == ')' || ch == '）'
private fun isAliasDelimiter(ch: Char): Boolean =
    ch == ',' || ch == '，' || ch == '、' || ch == '､' || ch == '/' || ch == '|'

private fun isDuplicateCompactName(primary: String, candidate: String): Boolean {
    if (primary.isEmpty() || candidate.isEmpty()) return false
    return primary.equals(candidate, ignoreCase = true) ||
        primary.contains(candidate, ignoreCase = true)
}

/**
 * 单遍扫描提取括号外主体文本及首个括号位置（处理嵌套括号、全角空格及空白折叠）。
 */
private inline fun scanOutsideParens(
    raw: String,
    start: Int,
    end: Int,
    onResult: (outside: String, firstParenIdx: Int) -> Unit
) {
    var depth = 0
    var firstParenIdx = -1
    var pendingSpace = false
    val sb = StringBuilder(end - start)
    for (i in start until end) {
        val ch = raw[i]
        when {
            isOpenParen(ch) -> {
                if (firstParenIdx < 0) firstParenIdx = i
                if (depth == 0 && sb.isNotEmpty()) pendingSpace = true
                depth++
            }
            isCloseParen(ch) && depth > 0 -> {
                depth--
                if (depth == 0 && sb.isNotEmpty()) pendingSpace = true
            }
            depth == 0 -> {
                if (isCompactSpace(ch)) {
                    if (sb.isNotEmpty()) pendingSpace = true
                } else {
                    if (pendingSpace) {
                        sb.append(' ')
                        pendingSpace = false
                    }
                    sb.append(ch)
                }
            }
        }
    }
    onResult(sb.toString(), firstParenIdx)
}

/**
 * 从首个括号位置起单遍扫描，命中第一个非空括号别名后立即返回（不再重复与英文主名比对）。
 */
private fun extractFirstParenAlias(
    raw: String,
    firstParenIdx: Int,
    end: Int
): String {
    var depth = 0
    val token = StringBuilder()
    var pendingSpace = false
    for (i in firstParenIdx until end) {
        val ch = raw[i]
        when {
            isOpenParen(ch) -> {
                if (depth > 0 && token.isNotEmpty()) return token.toString()
                pendingSpace = false
                depth++
            }
            isCloseParen(ch) -> {
                if (depth > 0) {
                    if (token.isNotEmpty()) return token.toString()
                    pendingSpace = false
                    depth--
                }
            }
            depth > 0 -> {
                when {
                    isAliasDelimiter(ch) -> {
                        if (token.isNotEmpty()) return token.toString()
                        pendingSpace = false
                    }
                    isCompactSpace(ch) -> if (token.isNotEmpty()) pendingSpace = true
                    else -> {
                        if (pendingSpace) {
                            token.append(' ')
                            pendingSpace = false
                        }
                        token.append(ch)
                    }
                }
            }
        }
    }
    return token.toString()
}

private fun stripAllParenCharsAndCollapseSpaces(raw: String, start: Int, end: Int): String {
    val sb = StringBuilder(end - start)
    var pendingSpace = false
    for (i in start until end) {
        val ch = raw[i]
        if (isOpenParen(ch) || isCloseParen(ch) || isCompactSpace(ch)) {
            if (sb.isNotEmpty()) pendingSpace = true
        } else {
            if (pendingSpace) {
                sb.append(' ')
                pendingSpace = false
            }
            sb.append(ch)
        }
    }
    return sb.toString()
}

private fun trimmedBounds(raw: String, includeFullWidthSpace: Boolean): Pair<Int, Int> {
    var start = 0
    var end = raw.length
    while (start < end && (if (includeFullWidthSpace) isCompactSpace(raw[start]) else raw[start] <= ' ')) {
        start++
    }
    while (end > start && (if (includeFullWidthSpace) isCompactSpace(raw[end - 1]) else raw[end - 1] <= ' ')) {
        end--
    }
    return start to end
}

/**
 * 为关注页紧凑展示（胶囊 / 分段头）格式化名称：
 * 剥离 `(...)` / `（...）` 别名后缀；若整串均被括号包裹，则回退保留去括号后的非空文本。
 */
internal fun formatJapaneseNameForCompactDisplay(raw: String): String {
    val (start, end) = trimmedBounds(raw, includeFullWidthSpace = true)
    if (start >= end) return ""
    var result = ""
    scanOutsideParens(raw, start, end) { outside, firstParenIdx ->
        result = if (outside.isNotEmpty() || firstParenIdx < 0) {
            outside
        } else {
            stripAllParenCharsAndCollapseSpaces(raw, start, end)
        }
    }
    return result
}

private fun normalizeCompactPrimaryName(raw: String): String {
    val (start, end) = trimmedBounds(raw, includeFullWidthSpace = false)
    if (start >= end) return ""
    var hasParen = false
    var hasJapanese = false
    for (i in start until end) {
        val ch = raw[i]
        if ((ch in 'a'..'z') || (ch in 'A'..'Z')) {
            // 包含拉丁字母时不剥离括号，提前结束扫描
            return raw.substring(start, end)
        }
        if (!hasParen && (isOpenParen(ch) || isCloseParen(ch))) {
            hasParen = true
        } else if (!hasJapanese && isJapaneseScriptChar(ch)) {
            hasJapanese = true
        }
    }
    val trimmed = raw.substring(start, end)
    return if (hasParen && hasJapanese) formatJapaneseNameForCompactDisplay(trimmed) else trimmed
}

/**
 * 统一解析关注页内页展示用的 `(英文/主名, 次要名)`：
 * - 不限制次要名必须为日语（英文或其他语言均保留）；
 * - 优先取次要名括号外部分，若其为空或与英文主名重复，则从括号内直接取首个非空别名。
 */
private fun resolveActressCompactNames(actress: FollowedActress): Pair<String, String> {
    val cleanPrimary = normalizeCompactPrimaryName(actress.name)
    val (start, end) = trimmedBounds(actress.japaneseName, includeFullWidthSpace = true)
    if (start >= end) return cleanPrimary to ""

    var resolvedSecondary = ""
    scanOutsideParens(actress.japaneseName, start, end) { outside, firstParenIdx ->
        resolvedSecondary = if (outside.isNotEmpty() && !isDuplicateCompactName(cleanPrimary, outside)) {
            outside
        } else if (firstParenIdx >= 0) {
            extractFirstParenAlias(actress.japaneseName, firstParenIdx, end)
        } else {
            ""
        }
    }
    return cleanPrimary to resolvedSecondary
}

internal fun resolveCompactActressLines(actress: FollowedActress): Pair<String, String> {
    val (primaryName, secondaryName) = resolveActressCompactNames(actress)
    return if (primaryName.isNotEmpty()) primaryName to secondaryName else secondaryName to ""
}

internal fun resolveFeedSectionActressLines(actress: FollowedActress): Pair<String, String> {
    val (primaryName, secondaryName) = resolveActressCompactNames(actress)
    return if (secondaryName.isNotEmpty()) secondaryName to primaryName else primaryName to ""
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FollowedActressChip(
    actress: FollowedActress,
    dimmed: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (primaryName, secondaryJa) = remember(actress.name, actress.japaneseName) {
        resolveCompactActressLines(actress)
    }
    // 两行共用同一 TextStyle；按 FirstBaseline 对齐到固定基线槽位，避免英文与日文（汉字/假名）因系统字体回退度量差异导致上下错位
    val nameStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = 11.5.sp,
        lineHeight = TextUnit.Unspecified,
        fontWeight = FontWeight.Medium
    )
    val nameRowHeight = with(LocalDensity.current) { CHIP_NAME_ROW_HEIGHT.toDp() }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .width(74.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        ActressAvatar(
            url = actress.avatarUrl,
            modifier = Modifier.size(56.dp),
            iconSize = 24.dp,
            showUpdateBadge = actress.hasUnreadUpdate,
            badgeSize = 11.dp,
            avatarAlpha = if (dimmed) 0.42f else 1f
        )
        Spacer(Modifier.height(6.dp))
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.Top
        ) {
            // 第一行：英文/主名（按基线对齐；仅日文时占用第一行）
            ChipBaselineAlignedLine(
                text = primaryName,
                style = nameStyle,
                color = MaterialTheme.colorScheme.onSurface,
                rowHeight = nameRowHeight,
                baselineOffset = CHIP_NAME_BASELINE_OFFSET
            )
            // 第二行：日文/次要名（按基线对齐；缺失时占位留白，保持胶囊总高一致）
            ChipBaselineAlignedLine(
                text = secondaryJa,
                style = nameStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                rowHeight = nameRowHeight,
                baselineOffset = CHIP_NAME_BASELINE_OFFSET
            )
        }
    }
}

/**
 * 将单行文本按实际渲染的 [FirstBaseline] 固定对齐到 [baselineOffset]，
 * 不受拉丁字体与 CJK（汉字/平假名/片假名）回退字体 ascent/descent 差异影响，
 * 也不受 `lineHeight` 过紧触发的 `topPadding` 向下偏移影响。
 */
@Composable
private fun ChipBaselineAlignedLine(
    text: String,
    style: TextStyle,
    color: Color,
    rowHeight: Dp,
    baselineOffset: TextUnit,
    modifier: Modifier = Modifier
) {
    if (text.isBlank()) {
        Spacer(
            modifier = modifier
                .fillMaxWidth()
                .height(rowHeight)
        )
        return
    }
    Layout(
        content = {
            Text(
                text = text,
                style = style,
                color = color,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        modifier = modifier
            .fillMaxWidth()
            .height(rowHeight)
    ) { measurables, constraints ->
        val placeable = measurables.first().measure(
            constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity)
        )
        val baseline = placeable[FirstBaseline]
        val targetBaselinePx = baselineOffset.roundToPx()
        val y = if (baseline != AlignmentLine.Unspecified) {
            targetBaselinePx - baseline
        } else {
            ((constraints.maxHeight - placeable.height) / 2).coerceAtLeast(0)
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            val x = ((constraints.maxWidth - placeable.width) / 2).coerceAtLeast(0)
            placeable.placeRelative(x = x, y = y)
        }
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
    val (primaryName, secondaryName) = remember(actress.name, actress.japaneseName) {
        resolveFeedSectionActressLines(actress)
    }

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
                modifier = Modifier.size(34.dp),
                iconSize = 16.dp,
                showUpdateBadge = actress.hasUnreadUpdate,
                badgeSize = 9.dp
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = primaryName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (secondaryName.isNotBlank()) {
                    Text(
                        text = secondaryName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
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
