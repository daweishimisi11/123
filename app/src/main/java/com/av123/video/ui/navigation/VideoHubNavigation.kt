package com.av123.video.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.av123.video.LocalAppContainer
import com.av123.video.LocalBottomBarInset
import com.av123.video.R
import com.av123.video.data.prefs.LiquidGlassMode
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.components.BrandLogo
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.appErrorText
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.theme.LocalLiquidGlassMode
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.EXPANDED_LIST_PANE_WIDTH_DP
import com.av123.video.ui.util.rememberIsExpandedScreen
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

/**
 * 应用根框架：
 * - 紧凑屏（手机竖屏等，宽度 < 840dp）：单 NavHost + 底部导航，所有页整屏切换；
 * - 展开屏（平板/折叠屏展开，宽度 ≥ 840dp）：左 420dp 列表栏 + 右详情栏双栏，
 *   列表点击在右栏开详情，全屏播放时左栏动画收起到 0、详情铺满。
 *
 * 预测性返回：
 * - Manifest 已开启 android:enableOnBackInvokedCallback="true"
 * - Navigation Compose 2.8+ 原生支持预测性返回手势，
 *   下面配置的 popEnter/popExit 转场会随手势进度实时推进（详情页右滑返回、Tab 页滑回桌面）。
 */
@Composable
fun VideoHubApp(
    openDownloadsRequest: Boolean = false,
    onConsumeOpenDownloads: () -> Unit = {},
    openFavoritesRequest: Boolean = false,
    onConsumeOpenFavorites: () -> Unit = {}
) {
    if (rememberIsExpandedScreen()) {
        ExpandedShell(
            openDownloadsRequest = openDownloadsRequest,
            onConsumeOpenDownloads = onConsumeOpenDownloads,
            openFavoritesRequest = openFavoritesRequest,
            onConsumeOpenFavorites = onConsumeOpenFavorites
        )
    } else {
        CompactShell(
            openDownloadsRequest = openDownloadsRequest,
            onConsumeOpenDownloads = onConsumeOpenDownloads,
            openFavoritesRequest = openFavoritesRequest,
            onConsumeOpenFavorites = onConsumeOpenFavorites
        )
    }
}

/** 全局瞬时错误 Snackbar 收集（各外壳共用）：网络失败事件统一提示，不打断当前页面 */
@Composable
private fun rememberGlobalSnackbarHostState(): SnackbarHostState {
    val container = LocalAppContainer.current
    val appContext = LocalContext.current.applicationContext
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(container) {
        container.errorReporter.events.collect { event ->
            snackbarHostState.showAppSnackbar(
                message = appErrorText(appContext, event.error),
                tone = SnackbarTone.Error
            )
        }
    }
    return snackbarHostState
}

/** 紧凑态外壳：单 NavHost 整屏导航（与双栏改造前行为一致） */
@Composable
private fun CompactShell(
    openDownloadsRequest: Boolean = false,
    onConsumeOpenDownloads: () -> Unit = {},
    openFavoritesRequest: Boolean = false,
    onConsumeOpenFavorites: () -> Unit = {}
) {
    val navController = rememberNavController()
    LaunchedEffect(openDownloadsRequest) {
        if (openDownloadsRequest) {
            navController.navigate(Routes.DOWNLOADS) {
                launchSingleTop = true
            }
            onConsumeOpenDownloads()
        }
    }
    LaunchedEffect(openFavoritesRequest) {
        if (openFavoritesRequest) {
            navController.navigate(Routes.favorites()) {
                launchSingleTop = true
            }
            onConsumeOpenFavorites()
        }
    }
    val container = LocalAppContainer.current
    val settingsState by container.appSettingsState.collectAsStateWithLifecycle()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val bottomBarDestinations = remember(settingsState.settings.bottomBarConfig) {
        resolveBottomBarDestinations(settingsState.settings.bottomBarConfig)
    }
    val activeTopLevelRoutes = remember(bottomBarDestinations) {
        bottomBarDestinations.map { it.route }.toSet()
    }
    var activeTabRoute by rememberSaveable { mutableStateOf(Routes.HOME) }
    val bottomBarDestinationsState = rememberUpdatedState(bottomBarDestinations)
    val activeTabRouteState = rememberUpdatedState(activeTabRoute)
    val tabAnimationModeState = rememberUpdatedState(settingsState.settings.tabAnimationMode)
    LaunchedEffect(activeTopLevelRoutes) {
        if (activeTabRoute !in activeTopLevelRoutes) {
            activeTabRoute = Routes.HOME
        }
    }

    val showBottomBar = currentRoute == Routes.TOP_LEVEL_HOST || currentRoute == null

    // 非首页一级 Tab 按系统返回键回到首页
    BackHandler(enabled = currentRoute == Routes.TOP_LEVEL_HOST && activeTabRoute != Routes.HOME) {
        activeTabRoute = Routes.HOME
    }

    // Scaffold 的 innerPadding 取的是 systemBarsForVisualComponents，系统栏隐藏后不会归零；
    // 全屏播放时主动撤掉外壳内边距，播放器才能铺到状态栏/导航栏区域。
    var detailFullscreen by remember { mutableStateOf(false) }
    LaunchedEffect(currentRoute) {
        if (currentRoute != Routes.DETAIL) detailFullscreen = false
    }

    // 重复点击已选中的一级 Tab：对应路由计数 +1，页面观察后滚动回顶部
    val scrollToTopTicks = remember { mutableStateMapOf<String, Int>() }

    val snackbarHostState = rememberGlobalSnackbarHostState()

    val floatingNavBar = settingsState.settings.floatingNavBar
    val glassMode = LocalLiquidGlassMode.current
    val hazeState = rememberHazeState()
    val compactSnackbarGlass = glassMode != LiquidGlassMode.NONE &&
        currentRoute != Routes.DETAIL &&
        !detailFullscreen
    val needsNavHostHazeSource = floatingNavBar || compactSnackbarGlass

    // 贴底 ↔ 悬浮的形变进度：0 = 贴底满宽，1 = 悬浮胶囊
    val morph by animateFloatAsState(
        targetValue = if (floatingNavBar) 1f else 0f,
        animationSpec = Motion.PageEnter,
        label = "bottomBarMorph"
    )
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // 贴底时给底栏留出占位；切到悬浮时高度动画到 0，内容自然铺开
    val reservedBarHeight by animateDpAsState(
        targetValue = if (!showBottomBar || floatingNavBar) 0.dp else DOCKED_BOTTOM_BAR_HEIGHT + navBarBottom,
        animationSpec = Motion.pageEnter<Dp>(),
        label = "bottomBarReserved"
    )
    // 悬浮时列表底部要让出胶囊高度；二级页与悬浮态内容均贯穿底部手势条，统一通过 LocalBottomBarInset 避让
    val listBottomInset by animateDpAsState(
        targetValue = if (floatingNavBar && showBottomBar) 92.dp else 0.dp,
        animationSpec = Motion.pageEnter<Dp>(),
        label = "bottomBarListInset"
    )
    val effectiveBottomBarInset = listBottomInset +
        if (floatingNavBar || !showBottomBar) navBarBottom else 0.dp

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = {
                AppSnackbarHost(
                    snackbarHostState,
                    // 悬浮态或没有底栏（详情等页面）时槽位高度为 0，Scaffold 不会为提示让位：
                    // 手动补上胶囊高度与手势条，提示才不会贴到屏幕最底
                    modifier = Modifier.padding(bottom = effectiveBottomBarInset),
                    hazeState = if (compactSnackbarGlass) hazeState else null
                )
            },
            bottomBar = { Spacer(Modifier.height(reservedBarHeight)) }
        ) { innerPadding ->
            CompositionLocalProvider(LocalBottomBarInset provides effectiveBottomBarInset) {
                NavHost(
                    navController = navController,
                    startDestination = Routes.TOP_LEVEL_HOST,
                    modifier = Modifier
                        .padding(if (detailFullscreen) PaddingValues(0.dp) else innerPadding)
                        // 悬浮底栏或液态玻璃全局提示开启时，把内容层作为 Haze 的采样源（显式有限 zIndex）
                        .then(
                            if (needsNavHostHazeSource) Modifier.hazeSource(state = hazeState, zIndex = 0f)
                            else Modifier
                        ),
                    // Tab 之间由 TopLevelTabHost 承担；二级页各自带 horizontalEnter / horizontalPopExit
                    enterTransition = { fadeIn(Motion.FadeThrough) },
                    exitTransition = { fadeOut(Motion.FadeThrough) },
                    popEnterTransition = { fadeIn(Motion.FadeThrough) },
                    popExitTransition = { fadeOut(Motion.FadeThrough) }
                ) {
                    listDestinations(
                        navController = navController,
                        scrollToTopTicks = scrollToTopTicks,
                        bottomBarDestinationsState = bottomBarDestinationsState,
                        activeTabRouteState = activeTabRouteState,
                        tabAnimationModeState = tabAnimationModeState,
                        onVideoClick = { siteId, videoId ->
                            navController.navigate(Routes.detail(videoId = videoId, siteId = siteId))
                        },
                        onPlayVideoClick = { siteId, videoId ->
                            navController.navigate(
                                Routes.detail(videoId = videoId, autoPlay = true, siteId = siteId)
                            )
                        }
                    )
                    detailDestination(
                        onBack = { entry -> navController.popBackStackIfCurrent(entry) },
                        onChannelClick = { siteId, title, path ->
                            navController.navigate(Routes.channel(title, path, siteId))
                        },
                        onVideoClick = { siteId, videoId ->
                            navController.navigate(Routes.detail(videoId = videoId, siteId = siteId))
                        },
                        onSwitchVersionNavigate = { targetSiteId, targetVideoId ->
                            navController.navigate(
                                Routes.detail(videoId = targetVideoId, siteId = targetSiteId)
                            )
                        },
                        onOpenDownloads = { navController.navigate(Routes.DOWNLOADS) },
                        onFullscreenStateChange = { detailFullscreen = it }
                    )
                }
            }
        }
        BottomBarWithAnimation(
            visible = showBottomBar,
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            MorphingAppBottomBar(
                navController = navController,
                currentRoute = activeTabRoute,
                scrollToTopTicks = scrollToTopTicks,
                destinations = bottomBarDestinations,
                hazeState = hazeState,
                morph = morph,
                onDestinationSelect = { destination, isReselect ->
                    if (isReselect) {
                        scrollToTopTicks[destination.route] =
                            (scrollToTopTicks[destination.route] ?: 0) + 1
                    } else {
                        activeTabRoute = destination.route
                    }
                }
            )
        }
    }
}

/**
 * 展开态双栏外壳：
 * Row { 左 420dp：Scaffold(列表 NavHost + 底栏)；分隔线；右 weight(1f)：详情 NavHost/空态 }。
 * 全屏播放时左栏宽度动画到 0、底栏与分隔线隐藏，右栏铺满；
 * Row 子树（含详情 PlayerView）全程不增删，只改宽度约束，避免播放器黑帧。
 */
@Composable
private fun ExpandedShell(
    openDownloadsRequest: Boolean = false,
    onConsumeOpenDownloads: () -> Unit = {},
    openFavoritesRequest: Boolean = false,
    onConsumeOpenFavorites: () -> Unit = {}
) {
    val listNav = rememberNavController()
    val detailNav = rememberNavController()
    LaunchedEffect(openDownloadsRequest) {
        if (openDownloadsRequest) {
            listNav.navigate(Routes.DOWNLOADS) {
                launchSingleTop = true
            }
            onConsumeOpenDownloads()
        }
    }
    LaunchedEffect(openFavoritesRequest) {
        if (openFavoritesRequest) {
            listNav.navigate(Routes.favorites()) {
                launchSingleTop = true
            }
            onConsumeOpenFavorites()
        }
    }
    val container = LocalAppContainer.current
    val settingsState by container.appSettingsState.collectAsStateWithLifecycle()
    val bottomBarDestinations = remember(settingsState.settings.bottomBarConfig) {
        resolveBottomBarDestinations(settingsState.settings.bottomBarConfig)
    }
    val activeTopLevelRoutes = remember(bottomBarDestinations) {
        bottomBarDestinations.map { it.route }.toSet()
    }
    var activeTabRoute by rememberSaveable { mutableStateOf(Routes.HOME) }
    val bottomBarDestinationsState = rememberUpdatedState(bottomBarDestinations)
    val activeTabRouteState = rememberUpdatedState(activeTabRoute)
    val tabAnimationModeState = rememberUpdatedState(settingsState.settings.tabAnimationMode)
    LaunchedEffect(activeTopLevelRoutes) {
        if (activeTabRoute !in activeTopLevelRoutes) {
            activeTabRoute = Routes.HOME
        }
    }

    val listEntry by listNav.currentBackStackEntryAsState()
    val detailEntry by detailNav.currentBackStackEntryAsState()
    val listRoute = listEntry?.destination?.route
    val detailRoute = detailEntry?.destination?.route
    val detailOpen = detailRoute != null && detailRoute != Routes.PANE_EMPTY

    var paneNavOrder by remember { mutableStateOf<List<PaneBackEntry>>(emptyList()) }
    LaunchedEffect(listEntry?.id, listRoute) {
        val secondaryListId = listEntry?.id?.takeIf {
            listRoute != null && listRoute != Routes.TOP_LEVEL_HOST && listRoute !in activeTopLevelRoutes
        }
        paneNavOrder = syncExpandedPaneEntry(
            currentOrder = paneNavOrder,
            pane = ExpandedPane.LIST,
            activeEntryId = secondaryListId
        )
    }
    LaunchedEffect(detailEntry?.id, detailRoute) {
        val activeDetailId = detailEntry?.id?.takeIf {
            detailRoute != null && detailRoute != Routes.PANE_EMPTY
        }
        paneNavOrder = syncExpandedPaneEntry(
            currentOrder = paneNavOrder,
            pane = ExpandedPane.DETAIL,
            activeEntryId = activeDetailId
        )
    }
    val topPane = paneNavOrder.lastOrNull()?.pane

    val scrollToTopTicks = remember { mutableStateMapOf<String, Int>() }
    // 右栏详情播放器全屏态（由 DetailScreen 上抛）：收起左栏铺满
    var detailFullscreen by rememberSaveable { mutableStateOf(false) }

    // 详情关闭（回退到空态）时复位全屏标记，避免下次打开残留收起状态
    LaunchedEffect(detailOpen) {
        if (!detailOpen) detailFullscreen = false
    }
    // 左栏二级页是最后入栈时优先弹出左栏（且排在左栏页面内 BackHandler 之后，不截断页内返回）
    BackHandler(enabled = topPane == ExpandedPane.LIST) {
        listNav.popBackStack()
    }
    BackHandler(
        enabled = topPane == null &&
            listRoute == Routes.TOP_LEVEL_HOST &&
            activeTabRoute != Routes.HOME
    ) {
        activeTabRoute = Routes.HOME
    }

    val listPaneWidth by animateDpAsState(
        targetValue = if (detailFullscreen) 0.dp else EXPANDED_LIST_PANE_WIDTH_DP.dp,
        animationSpec = Motion.pageEnter<Dp>(),
        label = "listPaneWidth"
    )

    val snackbarHostState = rememberGlobalSnackbarHostState()
    val glassMode = LocalLiquidGlassMode.current
    val listHazeState = rememberHazeState()
    val listSnackbarGlass = glassMode != LiquidGlassMode.NONE &&
        !detailFullscreen &&
        listRoute != Routes.DETAIL
    val showLeftBottomBar = !detailFullscreen && (listRoute == Routes.TOP_LEVEL_HOST || listRoute == null)
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val leftBottomBarInset = if (!showLeftBottomBar) navBarBottom else 0.dp

    Row(Modifier.fillMaxSize()) {
        // —— 左栏：列表侧（一级 Tab + 收藏/关注/统计/栏目/搜索均在此栏内切换） ——
        Box(
            modifier = Modifier
                .width(listPaneWidth)
                .fillMaxHeight()
        ) {
            Scaffold(
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                snackbarHost = {
                    AppSnackbarHost(
                        snackbarHostState,
                        modifier = Modifier.padding(bottom = leftBottomBarInset),
                        hazeState = if (listSnackbarGlass) listHazeState else null
                    )
                },
                bottomBar = {
                    BottomBarWithAnimation(visible = showLeftBottomBar) {
                        MorphingAppBottomBar(
                            navController = listNav,
                            currentRoute = activeTabRoute,
                            scrollToTopTicks = scrollToTopTicks,
                            destinations = bottomBarDestinations,
                            hazeState = null,
                            morph = 0f,
                            onDestinationSelect = { destination, isReselect ->
                                if (isReselect) {
                                    scrollToTopTicks[destination.route] =
                                        (scrollToTopTicks[destination.route] ?: 0) + 1
                                } else {
                                    activeTabRoute = destination.route
                                }
                            }
                        )
                    }
                }
            ) { innerPadding ->
                CompositionLocalProvider(LocalBottomBarInset provides leftBottomBarInset) {
                    NavHost(
                        navController = listNav,
                        startDestination = Routes.TOP_LEVEL_HOST,
                        modifier = Modifier
                            .padding(innerPadding)
                            // 与左栏 Scaffold 的 snackbarHost 互为兄弟，供全局提示条采样（右栏详情独立不受影响）
                            .then(
                                if (listSnackbarGlass) Modifier.hazeSource(state = listHazeState, zIndex = 0f)
                                else Modifier
                            ),
                        enterTransition = { fadeIn(Motion.FadeThrough) },
                        exitTransition = { fadeOut(Motion.FadeThrough) },
                        popEnterTransition = { fadeIn(Motion.FadeThrough) },
                        popExitTransition = { fadeOut(Motion.FadeThrough) }
                    ) {
                        listDestinations(
                            navController = listNav,
                            scrollToTopTicks = scrollToTopTicks,
                            bottomBarDestinationsState = bottomBarDestinationsState,
                            activeTabRouteState = activeTabRouteState,
                            tabAnimationModeState = tabAnimationModeState,
                            // 列表点视频：展开态一律在右栏打开
                            onVideoClick = { siteId, videoId ->
                                detailNav.navigate(Routes.detail(videoId = videoId, siteId = siteId))
                            },
                            onPlayVideoClick = { siteId, videoId ->
                                detailNav.navigate(
                                    Routes.detail(videoId = videoId, autoPlay = true, siteId = siteId)
                                )
                            }
                        )
                    }
                }
            }
        }

        // —— 分隔线：全屏时淡出（仅视觉元素，不影响详情组合树） ——
        AnimatedVisibility(
            visible = !detailFullscreen,
            enter = fadeIn(Motion.Overlay),
            exit = fadeOut(Motion.Overlay)
        ) {
            VerticalDivider(Modifier.fillMaxHeight())
        }

        // —— 右栏：详情 NavHost，空态显示品牌占位 ——
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.surface)
        ) {
            // 右栏详情是最后入栈时优先弹出右栏：置于左栏之后以覆盖左栏内部状态拦截，同时置于详情 NavHost 之前以保留全屏等内部返回优先
            BackHandler(enabled = topPane == ExpandedPane.DETAIL) {
                detailNav.popBackStack()
            }
            NavHost(
                navController = detailNav,
                startDestination = Routes.PANE_EMPTY,
                enterTransition = { fadeIn(Motion.FadeThrough) },
                exitTransition = { fadeOut(Motion.FadeThrough) },
                popEnterTransition = { fadeIn(Motion.FadeThrough) },
                popExitTransition = { fadeOut(Motion.FadeThrough) }
            ) {
                composable(Routes.PANE_EMPTY) {
                    DetailPaneEmpty()
                }
                detailDestination(
                    onBack = { entry -> detailNav.popBackStackIfCurrent(entry) },
                    // 详情页胶囊：栏目流始终在左栏打开
                    onChannelClick = { siteId, title, path ->
                        listNav.navigate(Routes.channel(title, path, siteId))
                    },
                    // 相关推荐：右栏内继续下钻
                    onVideoClick = { siteId, videoId ->
                        detailNav.navigate(Routes.detail(videoId = videoId, siteId = siteId))
                    },
                    onSwitchVersionNavigate = { targetSiteId, targetVideoId ->
                        detailNav.navigate(
                            Routes.detail(videoId = targetVideoId, siteId = targetSiteId)
                        )
                    },
                    onOpenDownloads = { listNav.navigate(Routes.DOWNLOADS) },
                    resolvePaneCloseButton = { entry ->
                        remember(entry.id) {
                            shouldShowPaneCloseButton(
                                detailNav.previousBackStackEntry?.destination?.route
                            )
                        }
                    },
                    onFullscreenStateChange = { detailFullscreen = it }
                )
            }
        }
    }
}

/** 右栏空态：品牌字标 + 引导文案 */
@Composable
private fun DetailPaneEmpty() {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        BrandLogo(style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.pane_empty_hint),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
