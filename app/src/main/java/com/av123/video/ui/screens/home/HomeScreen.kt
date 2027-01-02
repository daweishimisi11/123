package com.av123.video.ui.screens.home

import com.av123.video.ui.icons.AppIcons

import com.av123.video.ui.theme.AppTypeScale

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.lerp
import com.av123.video.LocalTabActive
import com.av123.video.ui.components.FloatingGlassHeader
import com.av123.video.ui.components.floatingHeaderTopInset
import com.av123.video.ui.components.GlassButtonGroup
import com.av123.video.ui.components.GlassGroupIconButton
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.av123.video.AppContainer
import com.av123.video.LocalAppContainer
import com.av123.video.LocalBottomBarInset
import com.av123.video.ui.components.LocalInWindowOverlayController
import com.av123.video.R
import com.av123.video.data.model.Video
import com.av123.video.data.model.WatchRecord
import com.av123.video.data.playback.MediaStorageKeys
import com.av123.video.data.playback.isContinueWatchingEligible
import com.av123.video.data.prefs.VideoLayout
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.BrandLogo
import com.av123.video.ui.components.EmptyState
import com.av123.video.ui.components.ErrorState
import com.av123.video.ui.components.appErrorText
import com.av123.video.ui.components.FeaturedCard
import com.av123.video.ui.components.LoadingState
import com.av123.video.ui.components.LocalPreviewAnchorState
import com.av123.video.ui.components.PaginationBar
import com.av123.video.ui.components.PreviewAnchorState
import com.av123.video.ui.components.SectionHeader
import com.av123.video.ui.components.SiteHorizontalPager
import com.av123.video.ui.components.SiteSwipeGestureGuard
import com.av123.video.ui.components.SiteSwitcherPill
import com.av123.video.ui.components.VideoCompactCard
import com.av123.video.ui.components.VideoGridCard
import com.av123.video.ui.components.VideoListRow
import com.av123.video.ui.components.VideoPreviewDialog
import com.av123.video.ui.components.excludeFromSiteSwipe
import com.av123.video.ui.components.rememberSitePagerState
import com.av123.video.ui.components.sitePagerSelectionFraction
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.ScrollToTopOnChangeEffect
import com.av123.video.ui.util.ScrollToTopOnTickEffect
import com.av123.video.ui.util.formatDuration
import com.av123.video.ui.util.rememberAppHaptics

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onSearchClick: () -> Unit,
    onSectionMore: (siteId: String, title: String, path: String) -> Unit,
    onOpenChannels: () -> Unit = {},
    scrollToTopTick: Int = 0
) {
    val container = LocalAppContainer.current
    val viewModel: HomeViewModel = viewModel { HomeViewModel(container.videoRepository) }
    val activeSiteId by viewModel.activeSiteId.collectAsStateWithLifecycle()
    val siteUiStates by viewModel.siteUiStates.collectAsStateWithLifecycle()
    val appSettings by container.appSettingsState.collectAsStateWithLifecycle()
    val listLayout = appSettings.settings.videoLayout == VideoLayout.LIST
    val refreshTicksBySite by viewModel.refreshFinishTicksBySite.collectAsStateWithLifecycle()
    val sites = container.siteRegistry.allConfigs()
    val pagerState = rememberSitePagerState(sites = sites, activeSiteId = activeSiteId)
    // 「继续观看」按工作空间缓存：每个站点页只订阅自己所属空间（default = 123/LTX，guru 独立）的历史，
    // 横滑过程中新站页面直接呈现自己的列表，不再沿用旧站内容等切站落定后再闪切。
    val continueWatchingCache = remember { mutableMapOf<String, List<WatchRecord>>() }

    // 长按封面弹出的预览视频；null 表示弹窗关闭
    var previewVideo by remember { mutableStateOf<Video?>(null) }
    val previewAnchorState = remember { PreviewAnchorState() }
    // 长按「继续观看」卡片弹出的删除确认记录
    var pendingDeleteHistory by remember { mutableStateOf<WatchRecord?>(null) }
    val scope = rememberCoroutineScope()
    // 下拉刷新与顶栏按钮共用同一个触感入口
    val haptics = rememberAppHaptics()
    // 本页内容层独立 HazeState（供顶栏 FloatingGlassHeader / GlassButtonGroup / SiteSwitcherPill 采样，不采样 LocalOverlayHazeState）
    val pageHazeState = rememberHazeState()

    CompositionLocalProvider(LocalPreviewAnchorState provides previewAnchorState) {
        Box(modifier = Modifier.fillMaxSize()) {
            SiteHorizontalPager(
            sites = sites,
            activeSiteId = activeSiteId,
            onSwitchSite = container::switchActiveSite,
            pagerState = pagerState,
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(state = pageHazeState, zIndex = 0f)
        ) { site, swipeGuard ->
            val pageUi = siteUiStates[site.id] ?: HomeUiState(activeSiteId = site.id, isLoading = true)
            val pageRefreshTick = refreshTicksBySite[site.id] ?: 0L
            val pageWorkspaceId = remember(site.id) {
                container.workspaceRegistry.workspaceIdForSite(site.id)
            }
            val pageContinueWatching by rememberContinueWatching(
                container = container,
                workspaceId = pageWorkspaceId,
                cache = continueWatchingCache
            )
            // 下拉刷新完成后的瞬间反馈：内容快速压暗再淡入，即使网页数据没变化也能明确感知刷新完成
            val refreshAlpha = remember(site.id) { Animatable(1f) }
            // 仅刷新压暗动画期间挂载整页 alpha 图层，静止时避免常驻全屏离屏层（视觉完全一致）
            var refreshDimActive by remember(site.id) { mutableStateOf(false) }
            LaunchedEffect(pageRefreshTick) {
                if (pageRefreshTick > 0L) {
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
            val surface = when {
                pageUi.isLoading -> HomeSurface.Loading
                pageUi.error != null && pageUi.feed == null -> HomeSurface.Error
                else -> HomeSurface.Content
            }
            Crossfade(
                targetState = surface,
                animationSpec = Motion.FadeThrough,
                label = "homeSurface_${site.id}"
            ) { state ->
                when (state) {
                    HomeSurface.Loading -> LoadingState(
                        Modifier
                            .fillMaxSize()
                            .padding(top = floatingHeaderTopInset()),
                        listLayout = listLayout,
                        coverAspectRatio = com.av123.video.data.playback.CoverUrlPolicy.aspectRatioForSite(site.id)
                    )
                    HomeSurface.Error ->
                        ErrorState(
                            message = pageUi.error?.let { appErrorText(it) }.orEmpty(),
                            onRetry = { viewModel.refresh(site.id) },
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = floatingHeaderTopInset()),
                            error = pageUi.error
                        )
                    HomeSurface.Content -> {
                        val pullState = rememberPullToRefreshState()
                        PullToRefreshBox(
                            isRefreshing = pageUi.isRefreshing,
                            onRefresh = {
                                haptics.confirm()
                                viewModel.refresh(site.id)
                            },
                            state = pullState,
                            indicator = {
                                PullToRefreshDefaults.Indicator(
                                    state = pullState,
                                    isRefreshing = pageUi.isRefreshing,
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .padding(top = floatingHeaderTopInset())
                                )
                            },
                            modifier = Modifier.fillMaxSize()
                        ) {
                            HomeContent(
                                ui = pageUi,
                                continueWatching = pageContinueWatching,
                                listLayout = listLayout,
                                scrollToTopTick = scrollToTopTick,
                                isActiveSite = site.id == activeSiteId,
                                swipeGuard = swipeGuard,
                                onSelectCategory = { viewModel.selectCategory(it, site.id) },
                                onSelectPage = { viewModel.selectPage(it, site.id) },
                                onVideoClick = onVideoClick,
                                onVideoLongClick = { previewVideo = it },
                                onContinueLongClick = { record ->
                                    haptics.tick()
                                    pendingDeleteHistory = record
                                },
                                onSectionMore = onSectionMore,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .then(
                                        if (refreshDimActive) {
                                            Modifier.graphicsLayer { alpha = refreshAlpha.value }
                                        } else {
                                            Modifier
                                        }
                                    )
                            )
                        }
                    }
                }
            }
        }

        FloatingGlassHeader(
            hazeState = pageHazeState,
            modifier = Modifier.align(Alignment.TopCenter),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BrandLogo()
                    Spacer(Modifier.width(8.dp))
                    SiteSwitcherPill(
                        sites = sites,
                        activeSiteId = activeSiteId,
                        onSelectSite = container::switchActiveSite,
                        hazeState = pageHazeState,
                        selectionFractionProvider = { sitePagerSelectionFraction(pagerState, sites.size) }
                    )
                }
            },
            actions = {
                GlassButtonGroup(
                    hazeState = pageHazeState,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ) {
                    GlassGroupIconButton(
                        onClick = {
                            haptics.tick()
                            onSearchClick()
                        }
                    ) {
                        Icon(
                            imageVector = AppIcons.Search,
                            contentDescription = stringResource(R.string.home_search)
                        )
                    }
                    GlassGroupIconButton(
                        onClick = {
                            haptics.tick()
                            onOpenChannels()
                        }
                    ) {
                        Icon(
                            imageVector = AppIcons.CategoryOutline,
                            contentDescription = stringResource(R.string.channels_title)
                        )
                    }
                }
            }
        )
        }
    }

    // 长按封面预览：静音循环播放网页 data-preview 指向的预览视频
    previewVideo?.let { video ->
        VideoPreviewDialog(
            video = video,
            sourceBounds = previewAnchorState.boundsInRoot,
            onDismiss = {
                previewVideo = null
                previewAnchorState.clear()
            },
            // 点击预览视频：先关闭弹窗（释放预览播放器），再进入对应播放页
            onVideoClick = {
                previewVideo = null
                previewAnchorState.clear()
                onVideoClick(it.siteId, it.id)
            }
        )
    }

    pendingDeleteHistory?.let { record ->
        val displayTitle = record.video.code.ifBlank { record.video.title }.ifBlank { record.video.id }
        AppAlertDialog(
            onDismissRequest = { pendingDeleteHistory = null },
            title = { Text(stringResource(R.string.home_continue_delete_title)) },
            text = {
                Text(stringResource(R.string.home_continue_delete_message, displayTitle))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics.confirm()
                        pendingDeleteHistory = null
                        scope.launch {
                            container.workspaceManager
                                .containerForSite(record.video.siteId)
                                .historyRepository
                                .delete(record.video.id, record.video.siteId)
                            container.cacheManager.clearUnlockedMediaVideo(
                                MediaStorageKeys.storageKey(record.video.siteId, record.video.id)
                            )
                            container.offlineDownloadManager.notifyCacheChanged()
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text(stringResource(R.string.home_continue_delete_yes))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteHistory = null }) {
                    Text(stringResource(R.string.home_continue_delete_no))
                }
            }
        )
    }
}

private enum class HomeSurface { Loading, Error, Content }

@Composable
private fun HomeContent(
    ui: HomeUiState,
    continueWatching: List<WatchRecord>,
    listLayout: Boolean,
    scrollToTopTick: Int,
    isActiveSite: Boolean,
    swipeGuard: SiteSwipeGestureGuard,
    onSelectCategory: (CategoryFilter) -> Unit,
    onSelectPage: (Int) -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onVideoLongClick: (Video) -> Unit,
    onContinueLongClick: (WatchRecord) -> Unit,
    onSectionMore: (siteId: String, title: String, path: String) -> Unit,
    modifier: Modifier = Modifier
) {
    // 分类筛选属于"原地内容刷新"：网格容器位置不变，仅内容交叉淡化。
    // 按 M3 规范这属于 Fade 模式（fade through 用于无关联的底部导航切换，
    // shared axis 用于有空间导航关系的页面跳转，均不适合筛选场景）。
    // 参考：https://m2.material.io/design/motion/the-motion-system.html
    Crossfade(
        targetState = ui.selectedCategory,
        animationSpec = Motion.FadeThrough,
        modifier = modifier,
        label = "homeCategorySwitch"
    ) { category ->
        // 分类列表页状态：请求过该分类的列表页且拿到视频时使用它（带分页栏）；
        // 未请求/为空/失败时回退到首页 feed 的分组数据。
        val pageState = category.categoryKey?.let { ui.categoryPages[it] }
        val pagedVideos = pageState?.videos?.takeIf { it.isNotEmpty() }
        // 区块"查看全部"文案（LazyGridScope 内不可直接调 stringResource，提前取出）
        val viewAllText = stringResource(R.string.home_section_view_all)
        val hotTitle = stringResource(R.string.home_section_hot)
        val latestTitle = stringResource(R.string.home_section_latest)
        // 记录当前滚动锚点：单双列切换时两个网格各持独立 LazyGridState，避免过渡期共享状态异常，
        // 同时让新布局从近似位置接着展示而不是突然跳回顶部。
        var savedFirstVisibleIndex by remember { mutableIntStateOf(0) }
        var savedFirstVisibleOffset by remember { mutableIntStateOf(0) }
        AnimatedContent(
            targetState = listLayout,
            transitionSpec = {
                (fadeIn(animationSpec = Motion.fadeThrough()) + scaleIn(
                    initialScale = 0.985f,
                    animationSpec = Motion.fadeThrough()
                )) togetherWith fadeOut(animationSpec = Motion.overlay()) using
                    SizeTransform(clip = false)
            },
            label = "homeLayoutSwitch"
        ) { targetListLayout ->
            val gridState = rememberLazyGridState(
                initialFirstVisibleItemIndex = savedFirstVisibleIndex,
                initialFirstVisibleItemScrollOffset = savedFirstVisibleOffset
            )
            // 仅同步当前激活分支的滚动位置，避免退场网格覆盖新状态
            LaunchedEffect(gridState, targetListLayout == listLayout) {
                if (targetListLayout != listLayout) return@LaunchedEffect
                combine(
                    snapshotFlow { gridState.firstVisibleItemIndex },
                    snapshotFlow { gridState.firstVisibleItemScrollOffset }
                ) { index, offset -> index to offset }
                    .distinctUntilChanged()
                    .collect { (index, offset) ->
                        savedFirstVisibleIndex = index
                        savedFirstVisibleOffset = offset
                    }
            }
            // 翻页后回到列表顶部；从详情页返回时不重置滚动位置
            ScrollToTopOnChangeEffect(
                stateKey = "${ui.activeSiteId}|${pageState?.page}",
                onScrollToTop = { if (pageState?.page != null) gridState.scrollToItem(0) }
            )
            // 重复点击底部 Tab：回到顶部（仅当前激活站点且 tick 真正递增时触发）
            ScrollToTopOnTickEffect(
                scrollToTopTick = scrollToTopTick,
                enabled = isActiveSite && targetListLayout == listLayout,
                onScrollToTop = { gridState.scrollToItem(0) }
            )
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(if (targetListLayout) 1 else 2),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = floatingHeaderTopInset() + 4.dp,
                    bottom = 24.dp + LocalBottomBarInset.current
                ),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                // 单列行更紧凑：间距 10 → 8
                verticalArrangement = Arrangement.spacedBy(if (targetListLayout) 8.dp else 10.dp)
            ) {
                if (category == CategoryFilter.All) {
                    val feed = ui.feed

                    // 精选轮播
                    if (feed != null && feed.featured.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            FeaturedPager(feed.featured, onVideoClick, swipeGuard)
                        }
                    }

                    // 继续观看（未看完的历史，带进度条）
                    if (continueWatching.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            ContinueWatchingSection(
                                records = continueWatching,
                                onVideoClick = onVideoClick,
                                onRecordLongClick = onContinueLongClick,
                                swipeGuard = swipeGuard
                            )
                        }
                    }

                    if (feed != null) {
                        val feedSiteId = feed.siteId.ifBlank { ui.activeSiteId }
                        if (feed.hot.isNotEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                SectionHeader(
                                    title = hotTitle,
                                    actionText = viewAllText.takeIf { feed.hotMorePath.isNotBlank() },
                                    onActionClick = { onSectionMore(feedSiteId, hotTitle, feed.hotMorePath) }
                                )
                            }
                            items(feed.hot, key = { "hot_${it.siteId}_${it.id}" }) { video ->
                                HomeVideoItem(
                                    video = video,
                                    listLayout = targetListLayout,
                                    onClick = { onVideoClick(video.siteId, video.id) },
                                    onLongClick = { if (video.previewUrl.isNotBlank()) onVideoLongClick(video) }
                                )
                            }
                        }

                        if (feed.latest.isNotEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                SectionHeader(
                                    title = latestTitle,
                                    actionText = viewAllText.takeIf { feed.latestMorePath.isNotBlank() },
                                    onActionClick = { onSectionMore(feedSiteId, latestTitle, feed.latestMorePath) }
                                )
                            }
                            items(feed.latest, key = { "latest_${it.siteId}_${it.id}" }) { video ->
                                HomeVideoItem(
                                    video = video,
                                    listLayout = targetListLayout,
                                    onClick = { onVideoClick(video.siteId, video.id) },
                                    onLongClick = { if (video.previewUrl.isNotBlank()) onVideoLongClick(video) }
                                )
                            }
                        }

                        feed.extraSections.forEachIndexed { secIdx, section ->
                            if (section.videos.isNotEmpty()) {
                                val secSiteId = section.siteId.ifBlank { feedSiteId }
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    SectionHeader(
                                        title = section.title,
                                        actionText = viewAllText.takeIf { section.morePath.isNotBlank() },
                                        onActionClick = {
                                            onSectionMore(secSiteId, section.title, section.morePath)
                                        }
                                    )
                                }
                                items(
                                    section.videos,
                                    key = { "sec_${secIdx}_${it.siteId}_${it.id}" }
                                ) { video ->
                                    HomeVideoItem(
                                        video = video,
                                        listLayout = targetListLayout,
                                        onClick = { onVideoClick(video.siteId, video.id) },
                                        onLongClick = { if (video.previewUrl.isNotBlank()) onVideoLongClick(video) }
                                    )
                                }
                            }
                        }

                        val hasAnyHomeSection = feed.featured.isNotEmpty() ||
                            feed.hot.isNotEmpty() ||
                            feed.latest.isNotEmpty() ||
                            feed.extraSections.any { it.videos.isNotEmpty() }
                        if (!hasAnyHomeSection && continueWatching.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Box(modifier = Modifier.height(240.dp)) {
                                    EmptyState(
                                        icon = AppIcons.VideoLibraryOutline,
                                        title = stringResource(R.string.home_category_empty_title),
                                        subtitle = stringResource(R.string.home_category_empty_subtitle)
                                    )
                                }
                            }
                        }
                    }
                } else if (pagedVideos != null) {
                    if (pageState.isLoading) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp)
                            )
                        }
                    }
                    items(pagedVideos, key = { "cat_${it.siteId}_${it.id}" }) { video ->
                        HomeVideoItem(
                            video = video,
                            listLayout = targetListLayout,
                            onClick = { onVideoClick(video.siteId, video.id) },
                            onLongClick = { if (video.previewUrl.isNotBlank()) onVideoLongClick(video) }
                        )
                    }
                    // 仅当网页页脚解析到 .pager 结构时显示换页组件
                    pageState.pagination?.let { pager ->
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            PaginationBar(
                                currentPage = pager.currentPage,
                                totalPages = pager.totalPages,
                                enabled = !pageState.isLoading,
                                onPageSelected = onSelectPage,
                                swipeGuard = swipeGuard
                            )
                        }
                    }
                } else if (pageState?.isLoading == true) {
                    // 首次加载分类列表页
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(modifier = Modifier.height(240.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                } else {
                    // 回退：首页 feed 中按分类名分组的视频（无独立列表页或请求失败）
                    val fallbackVideos = ui.feed?.byCategory?.get(category.categoryKey.orEmpty()).orEmpty()
                    if (fallbackVideos.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(modifier = Modifier.height(240.dp)) {
                                EmptyState(
                                    icon = AppIcons.VideoLibraryOutline,
                                    title = stringResource(R.string.home_category_empty_title),
                                    subtitle = stringResource(R.string.home_category_empty_subtitle),
                                    actionText = viewAllText,
                                    onAction = { onSelectCategory(CategoryFilter.All) }
                                )
                            }
                        }
                    } else {
                        items(fallbackVideos, key = { "fb_${it.siteId}_${it.id}" }) { video ->
                            HomeVideoItem(
                                video = video,
                                listLayout = targetListLayout,
                                onClick = { onVideoClick(video.siteId, video.id) },
                                onLongClick = { if (video.previewUrl.isNotBlank()) onVideoLongClick(video) }
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 首页条目：按全局偏好渲染双列卡或单列行 */
@Composable
private fun HomeVideoItem(
    video: Video,
    listLayout: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?
) {
    if (listLayout) {
        VideoListRow(video = video, onClick = onClick, onLongClick = onLongClick)
    } else {
        VideoGridCard(video = video, onClick = onClick, onLongClick = onLongClick)
    }
}

@Composable
private fun FeaturedPager(
    featured: List<Video>,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    swipeGuard: SiteSwipeGestureGuard
) {
    // 初始定位到中间页：聚焦式轮播居中展开，左右两侧同时有卡片探出
    // 无限循环分页：把起点放在 Int 中段并按页数对齐，
    // 自动轮播只需 currentPage + 1，不再从末页瞬移回第一页。
    val initialPage = remember(featured.size) {
        val base = Int.MAX_VALUE / 2
        base - base % featured.size
    }
    val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { Int.MAX_VALUE })
    val scope = rememberCoroutineScope()
    // 用户触摸轮播后 5s 内不自动翻页
    var lastTouchAt by remember { mutableLongStateOf(0L) }

    // 自动轮播：每 5s 前进一页；仅页面 STARTED 时运行（后台/详情页返回后停止），
    // 用户手动拖动时跳过当拍
    val lifecycleOwner = LocalLifecycleOwner.current
    val overlayController = LocalInWindowOverlayController.current
    val isTabActive = LocalTabActive.current
    LaunchedEffect(pagerState, lifecycleOwner, featured.size, isTabActive) {
        if (featured.size < 2 || !isTabActive) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(FEATURED_AUTO_SCROLL_MS)
                // 浮层开启期间暂停自动轮播，避免折射层持续无意义重绘
                if (overlayController?.hasOverlays == true) continue
                if (SystemClock.uptimeMillis() - lastTouchAt < FEATURED_AUTO_SCROLL_MS) continue
                if (pagerState.isScrollInProgress) continue
                pagerState.animateScrollToPage(pagerState.currentPage + 1)
            }
        }
    }

    // 只有轮播本体接管横滑（多页时），指示点行与单条数据时的留白都交还外层切站。
    Column {
        // 聚焦式轮播：中心页全尺寸高亮，两侧页缩小、变暗从边缘探出（留间隙，不叠压中心卡）
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(horizontal = 44.dp),
            beyondViewportPageCount = 1,
            modifier = Modifier
                .fillMaxWidth()
                .excludeFromSiteSwipe(swipeGuard) { featured.size > 1 }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        lastTouchAt = SystemClock.uptimeMillis()
                    }
                }
        ) { page ->
            val actualPage = page % featured.size
            FeaturedCard(
                video = featured[actualPage],
                // 点击侧边卡：滚动到居中；点击中心卡：进入详情（主流轮播交互）
                onClick = {
                    if (actualPage == pagerState.currentPage % featured.size) {
                        val item = featured[actualPage]
                        onVideoClick(item.siteId, item.id)
                    } else {
                        scope.launch { pagerState.animateScrollToPage(page) }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        // 高频 Pager 状态在图层阶段读取，避免滑动期间每帧触发组合
                        val offset = kotlin.math.abs(
                            pagerState.currentPage - page + pagerState.currentPageOffsetFraction
                        ).coerceIn(0f, 1f)
                        val scale = 1f - 0.14f * offset
                        scaleX = scale
                        scaleY = scale
                        // 侧卡最多淡到 0.7，深色模式下仍能看清封面轮廓
                        alpha = 1f - 0.3f * offset
                    }
            )
        }

        if (featured.size > 1) {
            Spacer(Modifier.height(12.dp))
            key(featured.size) {
                FeaturedPagerIndicators(
                    pageCount = featured.size,
                    currentPageProvider = { pagerState.currentPage }
                )
            }
        }
    }
}

/** 独立轮播指示点：仅订阅页码并全部在 Canvas 绘制阶段更新宽高与颜色，避免翻页/弹性动画带动整行与轮播重组 */
@Composable
private fun FeaturedPagerIndicators(
    pageCount: Int,
    currentPageProvider: () -> Int,
    modifier: Modifier = Modifier
) {
    val activeIndex by remember(pageCount, currentPageProvider) {
        derivedStateOf {
            val raw = currentPageProvider() % pageCount
            if (raw < 0) raw + pageCount else raw
        }
    }
    val dotProgressStates = List(pageCount) { index ->
        animateFloatAsState(
            targetValue = if (index == activeIndex) 1f else 0f,
            animationSpec = Motion.morphSpring<Float>(),
            label = "featuredDotProgress_$index"
        )
    }
    val activeColor = MaterialTheme.colorScheme.primary
    val inactiveColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp)
    ) {
        val dotHeight = size.height
        val minWidth = 6.dp.toPx()
        val maxWidth = 18.dp.toPx()
        val spacing = 6.dp.toPx()
        val corner = CornerRadius(dotHeight / 2f, dotHeight / 2f)
        var totalWidth = spacing * (pageCount - 1)
        for (i in 0 until pageCount) {
            val t = dotProgressStates[i].value.coerceIn(0f, 1f)
            totalWidth += minWidth + (maxWidth - minWidth) * t
        }
        var x = (size.width - totalWidth) / 2f
        for (i in 0 until pageCount) {
            val t = dotProgressStates[i].value.coerceIn(0f, 1f)
            val width = minWidth + (maxWidth - minWidth) * t
            drawRoundRect(
                color = lerp(inactiveColor, activeColor, t),
                topLeft = Offset(x, 0f),
                size = Size(width, dotHeight),
                cornerRadius = corner
            )
            x += width + spacing
        }
    }
}

/**
 * 「继续观看」横向列表是否应拦截外层切站手势：
 * - 首次布局尚未完成（`totalItemsCount == 0`）时默认保护子列表，
 *   避免刚打开 App 或刚返回首页的首帧把横滑误判为不可滚动而触发切站；
 * - 布局完成后按真实可滚动性判定，单条/未铺满时将横滑交还外层切站。
 */
internal fun shouldExcludeContinueWatchingFromSiteSwipe(
    totalItemsCount: Int,
    canScrollForward: Boolean,
    canScrollBackward: Boolean
): Boolean = totalItemsCount == 0 || canScrollForward || canScrollBackward

/** 首页“继续观看”区块：标题 + 带进度条的横向卡片列表（长按弹出删除确认） */
@Composable
private fun ContinueWatchingSection(
    records: List<WatchRecord>,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onRecordLongClick: (WatchRecord) -> Unit,
    swipeGuard: SiteSwipeGestureGuard
) {
    // 只有卡片行本身接管横滑；标题行不标记，横滑标题照样切站。
    // 卡片行按「按下那一刻」的真实可滚动性判定：已滑到尽头或卡片没铺满时，
    // 横滑交还给外层切站，不形成死区；首帧未完成布局时默认保护子列表。
    val rowState = rememberLazyListState()
    Column {
        SectionHeader(title = stringResource(R.string.home_continue_watching))
        LazyRow(
            state = rowState,
            modifier = Modifier.excludeFromSiteSwipe(swipeGuard) {
                shouldExcludeContinueWatchingFromSiteSwipe(
                    totalItemsCount = rowState.layoutInfo.totalItemsCount,
                    canScrollForward = rowState.canScrollForward,
                    canScrollBackward = rowState.canScrollBackward
                )
            },
            contentPadding = PaddingValues(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(records, key = { "${it.video.siteId}:${it.video.id}" }) { record ->
                val cardVideo = remember(record.video, record.durationMs) {
                    if (record.video.durationText.isNotBlank() || record.durationMs <= 0L) {
                        record.video
                    } else {
                        record.video.copy(durationText = formatDuration(record.durationMs))
                    }
                }
                VideoCompactCard(
                    video = cardVideo,
                    onClick = { onVideoClick(record.video.siteId, record.video.id) },
                    onLongClick = { onRecordLongClick(record) },
                    progress = record.progress
                )
            }
        }
    }
}

/** “继续观看”最多展示条数 */
private const val CONTINUE_WATCHING_MAX = 10

/**
 * 订阅指定工作空间的「继续观看」列表（已达到 5 秒写入门槛且未播完的最近 10 条历史）：
 * - 每个首页站点页按自身所属工作空间订阅，横滑时不会先沿用旧站列表；
 * - [cache] 保留各空间上次结果，页面移出组合再回来时直接作为初始值，避免先空后满的闪动。
 */
@Composable
private fun rememberContinueWatching(
    container: AppContainer,
    workspaceId: String,
    cache: MutableMap<String, List<WatchRecord>>
): State<List<WatchRecord>> {
    val workspace = remember(container, workspaceId) {
        container.workspaceManager.containerForWorkspace(workspaceId)
    }
    val flow = remember(workspace, container.crossSiteCoverResolver) {
        val coverRevision = if (workspace.supportsCrossSite) {
            container.crossSiteCoverResolver.mappingRevision
        } else {
            kotlinx.coroutines.flow.flowOf(0L)
        }
        combine(
            workspace.historyRepository.records,
            coverRevision
        ) { records, _ ->
            records
                .filter { isContinueWatchingEligible(it.positionMs, it.durationMs, it.progress) }
                .take(CONTINUE_WATCHING_MAX)
        }.map { slice ->
            if (slice.isEmpty() || !workspace.supportsCrossSite) slice
            else {
                val upgraded = runCatching {
                    container.crossSiteCoverResolver.applyCachedCovers(slice.map { it.video })
                }.getOrNull()
                if (upgraded == null) slice
                else slice.mapIndexed { idx, rec ->
                    val nextVideo = upgraded.getOrElse(idx) { rec.video }
                    if (nextVideo == rec.video) rec else rec.copy(video = nextVideo)
                }
            }
        }.distinctUntilChanged()
    }
    val records = flow.collectAsStateWithLifecycle(
        initialValue = cache[workspaceId] ?: emptyList()
    )
    LaunchedEffect(workspaceId, records.value) {
        cache[workspaceId] = records.value
    }
    return records
}

/** 精选轮播自动翻页间隔 */
private const val FEATURED_AUTO_SCROLL_MS = 5_000L
