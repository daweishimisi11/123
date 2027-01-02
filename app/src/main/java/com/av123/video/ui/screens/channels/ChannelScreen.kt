package com.av123.video.ui.screens.channels

import android.content.Context
import com.av123.video.ui.components.copyTextToClipboard
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import com.av123.video.ui.icons.AppIcons

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.prefs.VideoLayout
import com.av123.video.data.repository.ActressAvatarStore
import com.av123.video.data.repository.CategoryPageState
import com.av123.video.data.repository.FollowedActress
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.TpdbProfile
import com.av123.video.data.source.defaultClusterPeerSiteId
import com.av123.video.data.source.SiteUrls
import com.av123.video.data.source.extractActressSlugFromPath
import com.av123.video.data.source.parseActressSearchQuery
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.components.CopyMorphIcon
import com.av123.video.ui.components.EmptyState
import com.av123.video.ui.components.ErrorState
import com.av123.video.ui.components.FLOATING_HEADER_BAR_HEIGHT
import com.av123.video.ui.components.FloatingGlassHeader
import com.av123.video.ui.components.floatingHeaderTopInset
import com.av123.video.ui.components.FloatingHeaderTitle
import com.av123.video.ui.components.GlassButtonGroup
import com.av123.video.ui.components.GlassGroupIconButton
import com.av123.video.ui.components.GlassIconButton
import com.av123.video.ui.components.LoadingState
import com.av123.video.ui.components.LocalPreviewAnchorState
import com.av123.video.ui.components.PaginationBar
import com.av123.video.ui.components.PreviewAnchorState
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.VideoPreviewDialog
import com.av123.video.ui.components.appErrorText
import com.av123.video.ui.components.appOverlayTextShadow
import com.av123.video.ui.components.rememberCopyFeedbackState
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.screens.detail.rememberDetailTextMetrics
import com.av123.video.ui.screens.followed.FollowGroupPickerSheet
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.rememberAppHaptics
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChannelScreen(
    title: String,
    path: String,
    siteId: String = DEFAULT_SITE_ID,
    autoRefresh: Boolean = false,
    onBack: () -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onEntryClick: (siteId: String, title: String, path: String) -> Unit,
    onSwitchActressSite: (targetSiteId: String, targetTitle: String, targetPath: String) -> Unit = { _, _, _ -> }
) {
    val container = LocalAppContainer.current
    val resolvedSiteId = container.siteRegistry.normalizeSiteId(siteId)
    val siteWorkspace = remember(resolvedSiteId) { container.workspaceForSite(resolvedSiteId) }
    val siteCapabilities = remember(resolvedSiteId) { container.siteRegistry.capabilitiesFor(resolvedSiteId) }
    val appSettings by container.appSettingsState.collectAsStateWithLifecycle()
    val followedActresses by siteWorkspace.followedActressRepository.actresses
        .collectAsStateWithLifecycle()
    val viewModel: ChannelViewModel = viewModel(key = "$resolvedSiteId|$path") {
        ChannelViewModel(
            repository = container.videoRepository,
            siteId = resolvedSiteId,
            path = path,
            label = title,
            crossSiteActressResolver = if (siteWorkspace.supportsCrossSite) container.crossSiteActressResolver else null,
            followedActressRepository = siteWorkspace.followedActressRepository,
            followedActressMergeService = if (siteWorkspace.supportsCrossSite) container.followedActressMergeService else null,
            actressOverrideRepository = siteWorkspace.actressOverrideRepository,
            tpdbClient = container.tpdbClient,
            tpdbProfile = siteCapabilities.tpdbProfile,
            avatarDir = if (siteWorkspace.supportsCrossSite) null else siteWorkspace.avatarDir,
            settingsStore = container.settingsStore,
            tokenProvider = { container.appSettingsState.value.settings.tpdbApiToken },
            autoRefresh = autoRefresh
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val peerActress by viewModel.peerActress.collectAsStateWithLifecycle()
    val listLayout = appSettings.settings.videoLayout == VideoLayout.LIST
    val tpdbEnabled = appSettings.settings.tpdbEnrichmentEnabled ||
        siteCapabilities.tpdbProfile == TpdbProfile.WESTERN
    val tpdbHasToken = appSettings.settings.tpdbApiToken.isNotBlank()
    val targetPeerSiteId = remember(resolvedSiteId) {
        defaultClusterPeerSiteId(resolvedSiteId)
    }
    val targetPeerSiteLabel = remember(targetPeerSiteId) {
        if (targetPeerSiteId != null && container.siteRegistry.hasSite(targetPeerSiteId)) {
            container.siteRegistry.shortBadge(targetPeerSiteId)
        } else {
            ""
        }
    }
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) {
        viewModel.snackbarEvents.collect { (message, tone) ->
            snackbarHostState.showAppSnackbar(message = message, tone = tone)
        }
    }

    var showCustomAvatarDialog by remember { mutableStateOf(false) }
    var customAvatarDraftUrl by remember { mutableStateOf("") }
    var cropCustomImageUrl by remember { mutableStateOf<String?>(null) }
    var showManualJapaneseNameDialog by remember { mutableStateOf(false) }
    var showCoverPickerSheet by remember { mutableStateOf(false) }
    var cropTargetVideo by remember { mutableStateOf<Video?>(null) }
    var showTpdbMatchSheet by remember { mutableStateOf(false) }
    var showTpdbImagePickerSheet by remember { mutableStateOf(false) }
    var cropTpdbImageUrl by remember { mutableStateOf<String?>(null) }
    var showManualBindSheet by remember { mutableStateOf(false) }
    val followPickerScope = rememberCoroutineScope()
    val followPickerLoadJob = remember { arrayOfNulls<Job>(1) }
    var followPickerState by remember { mutableStateOf<FollowPickerState?>(null) }
    val context = LocalContext.current
    val resources = LocalResources.current
    val actressHomepageUrl = remember(resolvedSiteId, path) {
        val baseUrl = container.siteRegistry.siteConfig(resolvedSiteId).baseUrl
        SiteUrls.resolve(baseUrl, path)
    }
    val onOpenActressHomepage: (() -> Unit)? = remember(actressHomepageUrl, context, resources) {
        if (actressHomepageUrl.isBlank()) null
        else {
            {
                val intent = Intent(Intent.ACTION_VIEW, actressHomepageUrl.toUri())
                runCatching { context.startActivity(intent) }.onFailure {
                    viewModel.showMessage(
                        resources.getString(R.string.actress_open_homepage_failed),
                        SnackbarTone.Error
                    )
                }
            }
        }
    }
    val actressNameCopyState = rememberCopyFeedbackState(resetKey = "$resolvedSiteId|$path")
    val onCopyActressName: (String) -> Unit = { copied ->
        val clean = copied.trim()
        if (clean.isNotBlank()) {
            copyTextToClipboard(context, clean)
            val profile = state.actressProfile
            val resolvedHeaderName = resolveActressHeaderTitle(
                routeTitle = title,
                profileJapaneseName = profile?.japaneseName.orEmpty(),
                profileName = profile?.name.orEmpty()
            ).trim()
            if (clean.equals(resolvedHeaderName, ignoreCase = true) ||
                clean.equals(title.trim(), ignoreCase = true) ||
                clean.equals(profile?.japaneseName?.trim(), ignoreCase = true) ||
                clean.equals(profile?.name?.trim(), ignoreCase = true)
            ) {
                actressNameCopyState.markCopied()
            }
            viewModel.showMessage(
                resources.getString(R.string.actress_copy_name_copied, clean),
                SnackbarTone.Success
            )
        }
    }
    val tpdbSheetState by viewModel.tpdbSheetState.collectAsStateWithLifecycle()
    val tpdbImagePickerState by viewModel.tpdbImagePickerState.collectAsStateWithLifecycle()
    val manualBindSheetState by viewModel.manualBindSheetState.collectAsStateWithLifecycle()
    val pageCodeVideos = remember(state.videos) {
        extractDeduplicatedPageCodeVideos(state.videos)
    }
    val haptics = rememberAppHaptics()
    val filterSelections by viewModel.filterSelections.collectAsStateWithLifecycle()
    val isPullRefreshing by viewModel.isPullRefreshing.collectAsStateWithLifecycle()
    val refreshTick by viewModel.refreshFinishTick.collectAsStateWithLifecycle()

    // 下拉刷新完成后的瞬间反馈：内容快速压暗再淡入（约 380ms），
    // 即使网页数据没变化，用户也能明确感知“刷新过了”
    val refreshAlpha = remember { Animatable(1f) }
    // 仅刷新压暗动画期间挂载整页 alpha 图层，静止时避免常驻全屏离屏层（视觉完全一致）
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
    val refreshFlashModifier = if (refreshDimActive) {
        Modifier.graphicsLayer { alpha = refreshAlpha.value }
    } else {
        Modifier
    }

    // 长按封面弹出的预览视频；null 表示弹窗关闭
    var previewVideo by remember { mutableStateOf<Video?>(null) }
    val previewAnchorState = remember { PreviewAnchorState() }

    // 女演员页顶栏搜索：false=显示搜索图标（首页同款），true=就地浮出全宽搜索框
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    // 搜索展开时系统返回键优先收起搜索框，而不是直接退出页面
    BackHandler(enabled = searchExpanded) { searchExpanded = false }
    val actressSearchField = state.searchField
    val actressSearchQuery = actressSearchField?.key?.let { filterSelections[it] }.orEmpty()
    val exactActressTarget = remember(actressSearchQuery) {
        parseActressSearchQuery(actressSearchQuery).exactName
    }
    val detailTextMetrics = rememberDetailTextMetrics()
    val isActressDetailPage = remember(path, state.actressProfile) {
        state.actressProfile != null || extractActressSlugFromPath(path) != null
    }
    // 女优详情页标题统一显示日文名，且不再重复显示“x 个视频”（下方资料卡已有）
    val headerTitle = if (isActressDetailPage) {
        resolveActressHeaderTitle(
            routeTitle = title,
            profileJapaneseName = state.actressProfile?.japaneseName.orEmpty(),
            profileName = state.actressProfile?.name.orEmpty()
        )
    } else {
        title
    }
    val countSubtitle = if (isActressDetailPage) {
        null
    } else {
        state.totalCountText
            ?: state.totalCount?.let { count ->
                when {
                    exactActressTarget != null ->
                        stringResource(R.string.channel_actress_exact_count, count)
                    isActressesIndexPath(path) ->
                        stringResource(R.string.channel_actress_count, count)
                    path.substringBefore('?').trimEnd('/').endsWith("/tags", ignoreCase = true) ->
                        "${java.text.NumberFormat.getIntegerInstance().format(count)} 个标签"
                    isSitesIndexPath(path) ->
                        "${java.text.NumberFormat.getIntegerInstance().format(count)} 个片商"
                    isGenresIndexPath(path) ->
                        "${java.text.NumberFormat.getIntegerInstance().format(count)} 个分类"
                    else ->
                        stringResource(R.string.channel_video_count, count)
                }
            }
    }
    // 排序维度与筛选维度拆分：排序与重置按钮进顶栏标题旁，筛选胶囊进玻璃顶栏第二行
    val sortGroup = state.filters.firstOrNull { it.key == "sort" || it.key == "sort_path" }
        ?: state.filters.lastOrNull()?.takeIf { it.label == "排序" || it.label.equals("Sort", ignoreCase = true) }
    val dimensionFilters = state.filters.filter { it.key != sortGroup?.key }
    // “清除筛选”只针对筛选维度（排序独立保留当前选择，不计入筛选激活态；搜索关键词计入）
    val hasActiveFilters = dimensionFilters.any { group ->
        (filterSelections[group.key] ?: group.selectedValue) !=
            (group.options.firstOrNull()?.value ?: "")
    } || actressSearchQuery.isNotBlank()
    val selectedSortValue = sortGroup?.let { filterSelections[it.key] ?: it.selectedValue }.orEmpty()

    val pageHazeState = rememberHazeState()
    val headerBarHeight = when {
        !isActressDetailPage -> FLOATING_HEADER_BAR_HEIGHT
        countSubtitle == null -> maxOf(detailTextMetrics.topBarHeightDp.dp, FLOATING_HEADER_BAR_HEIGHT)
        else -> maxOf(detailTextMetrics.topBarHeightDp, 60).dp
    }
    val hasDimensionFilters = dimensionFilters.isNotEmpty()
    val showResetInHeader = !hasDimensionFilters && actressSearchField != null && actressSearchQuery.isNotBlank()
    var sortMenuExpanded by remember { mutableStateOf(false) }
    val sortOnlyInHeader = actressSearchField == null && !showResetInHeader
    val sortGroupAlpha by animateFloatAsState(
        targetValue = if (sortOnlyInHeader && sortMenuExpanded) 0f else 1f,
        animationSpec = tween(durationMillis = if (sortMenuExpanded) 90 else 160),
        label = "sortGroupAlpha"
    )
    val filterRowHeight = if (hasDimensionFilters) VIDEO_FILTER_ROW_HEIGHT else 0.dp
    val headerTotalHeight = floatingHeaderTopInset(headerBarHeight) + filterRowHeight
    val pullState = rememberPullToRefreshState()

    CompositionLocalProvider(LocalPreviewAnchorState provides previewAnchorState) {
        Box(modifier = Modifier.fillMaxSize()) {
        val contentModifier = Modifier
            .fillMaxSize()
            .hazeSource(state = pageHazeState, zIndex = 0f)
        val hasContent = state.videos.isNotEmpty() || state.entries.isNotEmpty()

        when {
            // 索引聚合页（类别/演员/制作商/系列）：条目网格。
            // 用 isIndex 而非 entries 非空判断：女演员页筛选 0 结果时条目为空，
            // 但搜索框/筛选栏必须保留，否则用户无法改回条件
            state.isIndex -> EntriesGrid(
                entries = state.entries,
                isLoading = state.isLoading,
                currentPage = state.page,
                totalPages = state.pagination?.totalPages,
                // “集合-类别”(/cn/genres) 条目多，保留本地过滤框（网页 x-show 纯前端过滤）
                showLocalFilter = isGenresIndexPath(path),
                // 女演员页（/cn/actresses）：整行卡片 + 服务端筛选（搜索入口在顶栏）
                actressLayout = isActressesIndexPath(path),
                exactSearchTarget = exactActressTarget,
                filterSelections = filterSelections,
                onPageSelected = viewModel::loadPage,
                onEntryClick = { entryTitle, entryPath ->
                    onEntryClick(resolvedSiteId, entryTitle, entryPath)
                },
                followedActresses = followedActresses,
                onRequestFollowPicker = { target ->
                    followPickerLoadJob[0]?.cancel()
                    followPickerLoadJob[0] = followPickerScope.launch {
                        val initialGroups = siteWorkspace.followedActressRepository
                            .groupIdsForActress(target.path, target.japaneseName, target.name)
                        followPickerState = FollowPickerState(
                            target = target,
                            initialGroupIds = initialGroups
                        )
                    }
                },
                modifier = contentModifier,
                topInset = headerTotalHeight
            )
            state.filters.isNotEmpty() -> PullToRefreshBox(
                isRefreshing = isPullRefreshing,
                state = pullState,
                onRefresh = {
                    haptics.confirm()
                    viewModel.refresh()
                },
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = pullState,
                        isRefreshing = isPullRefreshing,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = headerTotalHeight)
                    )
                },
                modifier = contentModifier
            ) {
                when {
                    state.isLoading && state.videos.isEmpty() ->
                        LoadingState(
                            Modifier
                                .fillMaxSize()
                                .padding(top = headerTotalHeight),
                            listLayout = listLayout,
                            coverAspectRatio = com.av123.video.data.playback.CoverUrlPolicy.aspectRatioForSite(resolvedSiteId)
                        )
                    state.error != null && state.videos.isEmpty() ->
                        ErrorState(
                            message = appErrorText(state.error!!),
                            onRetry = viewModel::retry,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = headerTotalHeight),
                            error = state.error
                        )
                    state.videos.isEmpty() -> ChannelEmptyWithPagination(
                        state = state,
                        onRetry = viewModel::retry,
                        onPageSelected = viewModel::loadPage,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = headerTotalHeight)
                    )
                    else -> VideosGrid(
                        state = state,
                        onVideoClick = onVideoClick,
                        onPreview = { previewVideo = it },
                        onPageSelected = viewModel::loadPage,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(refreshFlashModifier),
                        topInset = headerTotalHeight,
                        actressPath = path,
                        siteId = resolvedSiteId,
                        peerActress = peerActress,
                        onSwitchPeerSite = { match ->
                            onSwitchActressSite(match.siteId, match.name.ifBlank { title }, match.path)
                        },
                        onOpenActressPath = { targetSiteId, targetPath ->
                            onSwitchActressSite(targetSiteId, title, targetPath)
                        },
                        onPromotePreferredSitePath = { actress, targetSiteId, preferredPath ->
                            viewModel.promotePreferredSitePath(actress, targetSiteId, preferredPath)
                        },
                        onRemoveAliasPath = { actress, targetSiteId, aliasPath ->
                            viewModel.removeAliasPath(actress, targetSiteId, aliasPath)
                        },
                        onMergeFollowedActress = { primaryPath, duplicatePath ->
                            viewModel.mergeFollowedActress(primaryPath, duplicatePath)
                        },
                        onFollowedActressMerged = { primaryPath ->
                            viewModel.onFollowedActressMerged(primaryPath)
                        },
                        onAliasFeedback = { message, tone ->
                            viewModel.showMessage(message, tone)
                        },
                        listLayout = listLayout,
                        filterSelections = filterSelections,
                        tpdbEnabled = tpdbEnabled,
                        targetPeerSiteLabel = targetPeerSiteLabel,
                        onOpenCustomAvatar = {
                            val currentProfile = state.actressProfile
                            customAvatarDraftUrl = currentProfile?.takeIf {
                                it.hasCustomAvatar && !ActressAvatarStore.isLocalFileAvatarUrl(it.avatarUrl)
                            }?.avatarUrl.orEmpty()
                            showCustomAvatarDialog = true
                        },
                        onOpenCoverCrop = { showCoverPickerSheet = true },
                        onRestoreDefaultAvatar = { viewModel.clearCustomAvatar() },
                        onOpenManualJapaneseName = { showManualJapaneseNameDialog = true },
                        onOpenInBrowser = onOpenActressHomepage,
                        onCopyName = onCopyActressName,
                        onOpenBindPeer = if (targetPeerSiteId != null && targetPeerSiteLabel.isNotBlank()) {
                            {
                                viewModel.openManualBindSheet(targetPeerSiteId)
                                showManualBindSheet = true
                            }
                        } else {
                            null
                        },
                        onUnbindPeer = { viewModel.unbindManualPeerActress() },
                        onOpenTpdbMatch = {
                            viewModel.openTpdbMatchSheet()
                            showTpdbMatchSheet = true
                        },
                        onOpenTpdbImageCrop = {
                            showTpdbImagePickerSheet = true
                            viewModel.tryOpenTpdbImagePickerFromSaved(
                                onFallbackOpenMatch = {
                                    showTpdbImagePickerSheet = false
                                    viewModel.openTpdbMatchSheet()
                                    showTpdbMatchSheet = true
                                }
                            )
                        },
                        onClearTpdb = { viewModel.clearTpdbEnrichment() }
                    )
                }
            }
            state.isLoading && !hasContent -> LoadingState(
                modifier = contentModifier.padding(top = headerTotalHeight),
                listLayout = listLayout,
                coverAspectRatio = com.av123.video.data.playback.CoverUrlPolicy.aspectRatioForSite(resolvedSiteId)
            )
            state.error != null && !hasContent ->
                ErrorState(
                    message = appErrorText(state.error!!),
                    onRetry = viewModel::retry,
                    modifier = contentModifier.padding(top = headerTotalHeight),
                    error = state.error
                )
            !hasContent -> ChannelEmptyWithPagination(
                state = state,
                onRetry = viewModel::retry,
                onPageSelected = viewModel::loadPage,
                modifier = contentModifier.padding(top = headerTotalHeight)
            )
            else -> PullToRefreshBox(
                isRefreshing = isPullRefreshing,
                state = pullState,
                onRefresh = {
                    haptics.confirm()
                    viewModel.refresh()
                },
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = pullState,
                        isRefreshing = isPullRefreshing,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = headerTotalHeight)
                    )
                },
                modifier = contentModifier
            ) {
                VideosGrid(
                    state = state,
                    onVideoClick = onVideoClick,
                    onPreview = { previewVideo = it },
                    onPageSelected = viewModel::loadPage,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(refreshFlashModifier),
                    topInset = headerTotalHeight,
                    actressPath = path,
                    siteId = resolvedSiteId,
                    peerActress = peerActress,
                    onSwitchPeerSite = { match ->
                        onSwitchActressSite(match.siteId, match.name.ifBlank { title }, match.path)
                    },
                    onOpenActressPath = { targetSiteId, targetPath ->
                        onSwitchActressSite(targetSiteId, title, targetPath)
                    },
                    onPromotePreferredSitePath = { actress, targetSiteId, preferredPath ->
                        viewModel.promotePreferredSitePath(actress, targetSiteId, preferredPath)
                    },
                    onRemoveAliasPath = { actress, targetSiteId, aliasPath ->
                        viewModel.removeAliasPath(actress, targetSiteId, aliasPath)
                    },
                    onMergeFollowedActress = { primaryPath, duplicatePath ->
                        viewModel.mergeFollowedActress(primaryPath, duplicatePath)
                    },
                    onFollowedActressMerged = { primaryPath ->
                        viewModel.onFollowedActressMerged(primaryPath)
                    },
                    onAliasFeedback = { message, tone ->
                        viewModel.showMessage(message, tone)
                    },
                    listLayout = listLayout,
                    filterSelections = filterSelections,
                    tpdbEnabled = tpdbEnabled,
                    targetPeerSiteLabel = targetPeerSiteLabel,
                    onOpenCustomAvatar = {
                        val currentProfile = state.actressProfile
                        customAvatarDraftUrl = currentProfile?.takeIf {
                            it.hasCustomAvatar && !ActressAvatarStore.isLocalFileAvatarUrl(it.avatarUrl)
                        }?.avatarUrl.orEmpty()
                        showCustomAvatarDialog = true
                    },
                    onOpenCoverCrop = { showCoverPickerSheet = true },
                    onRestoreDefaultAvatar = { viewModel.clearCustomAvatar() },
                    onOpenManualJapaneseName = { showManualJapaneseNameDialog = true },
                    onOpenInBrowser = onOpenActressHomepage,
                    onCopyName = onCopyActressName,
                    onOpenBindPeer = if (targetPeerSiteId != null && targetPeerSiteLabel.isNotBlank()) {
                        {
                            viewModel.openManualBindSheet(targetPeerSiteId)
                            showManualBindSheet = true
                        }
                    } else {
                        null
                    },
                    onUnbindPeer = { viewModel.unbindManualPeerActress() },
                    onOpenTpdbMatch = {
                        viewModel.openTpdbMatchSheet()
                        showTpdbMatchSheet = true
                    },
                    onOpenTpdbImageCrop = {
                        showTpdbImagePickerSheet = true
                        viewModel.tryOpenTpdbImagePickerFromSaved(
                            onFallbackOpenMatch = {
                                showTpdbImagePickerSheet = false
                                viewModel.openTpdbMatchSheet()
                                showTpdbMatchSheet = true
                            }
                        )
                    },
                    onClearTpdb = { viewModel.clearTpdbEnrichment() }
                )
            }
        }

        // 单套悬浮液态玻璃顶栏：普通态与搜索展开态共用同一 hazeBlur 背景与返回按钮，仅切换内部槽位
        val showExpandedSearch = searchExpanded && actressSearchField != null
        val showHeaderActions = actressSearchField != null ||
            showResetInHeader || sortGroup != null
        FloatingGlassHeader(
            hazeState = pageHazeState,
            modifier = Modifier.align(Alignment.TopCenter),
            barHeight = if (showExpandedSearch) FLOATING_HEADER_BAR_HEIGHT else headerBarHeight,
            bottomHeight = if (showExpandedSearch) 0.dp else filterRowHeight,
            bottomContent = if (hasDimensionFilters && !showExpandedSearch) {
                {
                    VideoFilterRow(
                        groups = dimensionFilters,
                        selections = filterSelections,
                        enabled = !state.isLoading,
                        hasActiveFilters = hasActiveFilters,
                        hazeState = pageHazeState,
                        onSelect = viewModel::applyFilter,
                        onResetFilters = {
                            haptics.tick()
                            viewModel.resetFilters()
                        }
                    )
                }
            } else {
                null
            },
            navigationIcon = {
                GlassIconButton(
                    onClick = {
                        haptics.tick()
                        if (showExpandedSearch) {
                            searchExpanded = false
                        } else {
                            onBack()
                        }
                    },
                    hazeState = pageHazeState
                ) {
                    Icon(
                        imageVector = AppIcons.ArrowBack,
                        contentDescription = stringResource(R.string.channel_back)
                    )
                }
            },
            title = {
                Crossfade(
                    targetState = showExpandedSearch,
                    animationSpec = Motion.Overlay,
                    label = "channelHeaderTitle"
                ) { expanded ->
                    if (expanded && actressSearchField != null) {
                        ActressSearchExpandedField(
                            hint = actressSearchField.hint,
                            committedQuery = filterSelections[actressSearchField.key].orEmpty(),
                            onSubmit = { query ->
                                viewModel.submitSearch(actressSearchField.key, query)
                            }
                        )
                    } else {
                        Column {
                            if (isActressDetailPage) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier
                                        .clip(AppShapes.Small)
                                        .then(
                                            if (headerTitle.isNotBlank()) {
                                                Modifier.combinedClickable(
                                                    onClick = {},
                                                    onLongClick = {
                                                        haptics.tick()
                                                        onCopyActressName(headerTitle)
                                                        actressNameCopyState.markCopied()
                                                    }
                                                )
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .padding(end = 2.dp)
                                ) {
                                    Text(
                                        text = headerTitle,
                                        style = MaterialTheme.typography.titleLarge.copy(
                                            fontSize = detailTextMetrics.headerCodeFontSp.sp,
                                            lineHeight = detailTextMetrics.headerCodeLineHeightSp.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            letterSpacing = (-0.2).sp
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = detailTextMetrics.headerMaxLines,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (headerTitle.isNotBlank()) {
                                        CopyMorphIcon(
                                            copied = actressNameCopyState.copied,
                                            size = 16.dp,
                                            tint = if (actressNameCopyState.copied) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                                            },
                                            contentDescription = null
                                        )
                                    }
                                }
                            } else {
                                FloatingHeaderTitle(text = headerTitle)
                            }
                            countSubtitle?.let { subtitle ->
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        shadow = appOverlayTextShadow()
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            },
            actions = {
                AnimatedVisibility(
                    visible = !showExpandedSearch && showHeaderActions,
                    enter = fadeIn(animationSpec = Motion.Overlay),
                    exit = fadeOut(animationSpec = Motion.Overlay)
                ) {
                    GlassButtonGroup(
                        hazeState = pageHazeState,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.graphicsLayer { alpha = sortGroupAlpha }
                    ) {
                        if (actressSearchField != null) {
                            GlassGroupIconButton(
                                onClick = {
                                    haptics.tick()
                                    searchExpanded = true
                                }
                            ) {
                                Icon(
                                    imageVector = AppIcons.Search,
                                    contentDescription = stringResource(R.string.home_search),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        if (showResetInHeader) {
                            GlassGroupIconButton(
                                onClick = {
                                    haptics.tick()
                                    viewModel.resetFilters()
                                },
                                enabled = !state.isLoading
                            ) {
                                Icon(
                                    imageVector = AppIcons.FilterAltOff,
                                    contentDescription = stringResource(R.string.channel_filters_reset),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        sortGroup?.let { group ->
                            GlassGroupSortButton(
                                group = group,
                                selectedValue = selectedSortValue,
                                enabled = !state.isLoading,
                                onSelect = viewModel::applyFilter,
                                onExpandedChange = { sortMenuExpanded = it }
                            )
                        }
                    }
                }
            }
        )

        // 悬浮在顶栏底缘间隙内的细加载进度条：不占用网格布局空间、不被玻璃顶栏遮挡，且下拉刷新时让位给圆形指示器
        AnimatedVisibility(
            visible = state.isLoading && !isPullRefreshing && hasContent && !searchExpanded,
            enter = fadeIn(animationSpec = tween(durationMillis = 120)),
            exit = fadeOut(animationSpec = tween(durationMillis = 180)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = headerTotalHeight + 1.5.dp, start = 16.dp, end = 16.dp)
        ) {
            LinearProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .clip(CircleShape)
            )
        }

        AppSnackbarHost(
            snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
            hazeState = pageHazeState
        )
        }
    }

    previewVideo?.let { video ->
        VideoPreviewDialog(
            video = video,
            sourceBounds = previewAnchorState.boundsInRoot,
            onDismiss = {
                previewVideo = null
                previewAnchorState.clear()
            },
            onVideoClick = {
                previewVideo = null
                previewAnchorState.clear()
                onVideoClick(it.siteId, it.id)
            }
        )
    }

    if (showCustomAvatarDialog) {
        val currentProfile = state.actressProfile
        CustomAvatarDialog(
            initialUrl = customAvatarDraftUrl,
            hasCustomAvatar = currentProfile?.hasCustomAvatar == true,
            onDismiss = { showCustomAvatarDialog = false },
            onConfirm = { newUrl ->
                showCustomAvatarDialog = false
                viewModel.saveCustomAvatar(newUrl)
            },
            onCropFromUrl = { urlToCrop ->
                customAvatarDraftUrl = urlToCrop
                showCustomAvatarDialog = false
                cropCustomImageUrl = urlToCrop
            },
            onRestoreDefault = {
                showCustomAvatarDialog = false
                viewModel.clearCustomAvatar()
            }
        )
    }

    if (showManualJapaneseNameDialog) {
        val currentProfile = state.actressProfile
        ManualJapaneseNameDialog(
            initialJapaneseName = if (currentProfile?.hasCustomJapaneseName == true) {
                currentProfile.japaneseName
            } else {
                ""
            },
            hasCustomJapaneseName = currentProfile?.hasCustomJapaneseName == true,
            onDismiss = { showManualJapaneseNameDialog = false },
            onConfirm = { jaName ->
                showManualJapaneseNameDialog = false
                viewModel.saveManualJapaneseName(jaName)
            },
            onClearCustom = {
                showManualJapaneseNameDialog = false
                viewModel.clearManualJapaneseName()
            }
        )
    }

    if (showCoverPickerSheet) {
        ActressCoverPickerSheet(
            videos = state.videos,
            onSelectVideo = { picked ->
                showCoverPickerSheet = false
                cropTargetVideo = picked
            },
            onDismiss = { showCoverPickerSheet = false }
        )
    }

    cropTargetVideo?.let { targetVideo ->
        ActressAvatarCropDialog(
            video = targetVideo,
            reselectLabel = stringResource(R.string.actress_cover_crop_reselect),
            onReselect = {
                cropTargetVideo = null
                showCoverPickerSheet = true
            },
            onDismiss = { cropTargetVideo = null },
            onConfirmBitmap = { cropped ->
                cropTargetVideo = null
                viewModel.saveCroppedAvatar(context.applicationContext, cropped)
            }
        )
    }

    cropCustomImageUrl?.let { targetUrl ->
        ActressAvatarCropDialog(
            imageUrl = targetUrl,
            reselectLabel = stringResource(R.string.actress_custom_avatar_reedit_url),
            onReselect = {
                customAvatarDraftUrl = targetUrl
                cropCustomImageUrl = null
                showCustomAvatarDialog = true
            },
            onDismiss = { cropCustomImageUrl = null },
            onConfirmBitmap = { cropped ->
                cropCustomImageUrl = null
                viewModel.saveCroppedAvatar(context.applicationContext, cropped)
            }
        )
    }

    if (showTpdbMatchSheet) {
        TpdbMatchSheet(
            state = tpdbSheetState,
            hasToken = tpdbHasToken,
            codeChips = if (siteCapabilities.tpdbProfile == TpdbProfile.WESTERN) {
                emptyList()
            } else {
                pageCodeVideos.map { it.first }
            },
            onSaveTokenAndSearch = { token -> viewModel.saveTpdbTokenAndSearch(token) },
            onQueryChange = viewModel::updateTpdbQuery,
            onSearch = { q -> viewModel.searchTpdbByQuery(q) },
            onLookupByCode = { code -> viewModel.lookupTpdbByCode(code) },
            onSelectCandidate = viewModel::selectTpdbCandidate,
            onForceAvatarChange = viewModel::updateTpdbForceAvatar,
            onConfirmApply = { candidate, force ->
                showTpdbMatchSheet = false
                viewModel.applyTpdbCandidate(candidate, force)
            },
            onCropFromImages = { candidate ->
                showTpdbMatchSheet = false
                viewModel.openTpdbImagePickerForCandidate(candidate)
                showTpdbImagePickerSheet = true
            },
            onDismiss = { showTpdbMatchSheet = false }
        )
    }

    if (showTpdbImagePickerSheet) {
        TpdbImagePickerSheet(
            imageUrls = tpdbImagePickerState.imageUrls,
            isLoading = tpdbImagePickerState.isLoading,
            errorMessage = tpdbImagePickerState.errorMessage,
            onSelectImageUrl = { url ->
                showTpdbImagePickerSheet = false
                cropTpdbImageUrl = url
            },
            onDismiss = {
                viewModel.dismissTpdbImagePicker()
                showTpdbImagePickerSheet = false
            }
        )
    }

    cropTpdbImageUrl?.let { targetUrl ->
        ActressAvatarCropDialog(
            imageUrl = targetUrl,
            reselectLabel = stringResource(R.string.actress_tpdb_image_picker_reselect),
            onReselect = {
                cropTpdbImageUrl = null
                showTpdbImagePickerSheet = true
            },
            onDismiss = { cropTpdbImageUrl = null },
            onConfirmBitmap = { cropped ->
                cropTpdbImageUrl = null
                viewModel.saveCroppedAvatar(context.applicationContext, cropped)
            }
        )
    }

    if (showManualBindSheet && targetPeerSiteId != null && targetPeerSiteLabel.isNotBlank()) {
        ManualCrossSiteBindSheet(
            targetPeerLabel = targetPeerSiteLabel,
            state = manualBindSheetState,
            codeVideos = pageCodeVideos,
            onQueryChange = viewModel::updateManualBindQuery,
            onSearch = { q -> viewModel.searchManualBindPeer(targetPeerSiteId, q) },
            onLookupByVideo = { code, video ->
                viewModel.lookupManualBindByVideo(targetPeerSiteId, code, video)
            },
            onSelectCandidate = { candidate ->
                viewModel.dismissManualBindSheet()
                showManualBindSheet = false
                viewModel.bindManualPeerActress(candidate, targetPeerSiteLabel)
            },
            onDismiss = {
                viewModel.dismissManualBindSheet()
                showManualBindSheet = false
            }
        )
    }

    followPickerState?.let { pickerState ->
        val target = pickerState.target
        val targetSiteId = target.siteId.ifBlank { resolvedSiteId }
        val groups by siteWorkspace.followedActressRepository.groups
            .collectAsStateWithLifecycle(initialValue = emptyList())
        val isTargetFollowed = remember(followedActresses, target.path, target.japaneseName, target.name) {
            followedActresses.any {
                it.matches(target.path, target.japaneseName, target.name)
            }
        }
        key(targetSiteId, target.path) {
            FollowGroupPickerSheet(
                groups = groups,
                initialGroupIds = pickerState.initialGroupIds,
                isFollowed = isTargetFollowed,
                createGroup = { name -> siteWorkspace.followedActressRepository.createGroup(name) },
                onConfirm = { targetGroupIds ->
                    followPickerScope.launch {
                        siteWorkspace.followedActressRepository.followWithGroups(
                            actress = FollowedActress(
                                path = target.path,
                                name = target.name,
                                avatarUrl = target.avatarUrl,
                                meta = target.meta,
                                primarySiteId = targetSiteId,
                                japaneseName = target.japaneseName,
                                sitePaths = mapOf(targetSiteId to target.path)
                            ),
                            targetGroupIds = targetGroupIds
                        )
                    }
                },
                onUnfollow = {
                    followPickerScope.launch {
                        siteWorkspace.followedActressRepository.unfollow(
                            target.path,
                            target.japaneseName,
                            target.name
                        )
                    }
                },
                onDismiss = {
                    followPickerLoadJob[0]?.cancel()
                    followPickerState = null
                }
            )
        }
    }
}

private data class FollowPickerState(
    val target: ActressFollowPickerTarget,
    val initialGroupIds: Set<Long>
)

/** 列表空态时仍保留底部分页条（如多页筛选或末页空态），避免用户无法翻回上一页或首页 */
@Composable
private fun ChannelEmptyWithPagination(
    state: CategoryPageState,
    onRetry: () -> Unit,
    onPageSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        EmptyState(
            icon = AppIcons.VideoLibraryOutline,
            title = stringResource(R.string.channel_empty_title),
            subtitle = stringResource(R.string.channel_empty_subtitle),
            actionText = stringResource(R.string.common_retry),
            onAction = onRetry,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        )
        state.pagination?.takeIf { it.totalPages > 1 }?.let { pager ->
            PaginationBar(
                currentPage = state.page.coerceIn(1, pager.totalPages),
                totalPages = pager.totalPages,
                enabled = !state.isLoading,
                onPageSelected = onPageSelected,
                modifier = Modifier.padding(bottom = 16.dp)
            )
        }
    }
}
