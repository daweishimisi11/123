package com.av123.video.ui.navigation

import android.net.Uri
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.State
import androidx.compose.ui.unit.IntOffset
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.prefs.TabAnimationMode
import com.av123.video.data.repository.CacheKind
import com.av123.video.ui.screens.channels.ChannelScreen
import com.av123.video.ui.screens.channels.ChannelsScreen
import com.av123.video.ui.screens.detail.DetailScreen
import com.av123.video.ui.screens.diagnostics.DiagnosticsScreen
import com.av123.video.ui.screens.downloads.DownloadsScreen
import com.av123.video.ui.screens.favorites.FavoritesScreen
import com.av123.video.ui.screens.favorites.parseFavoritesRouteFilter
import com.av123.video.ui.screens.followed.FollowedScreen
import com.av123.video.ui.screens.history.HistoryScreen
import com.av123.video.ui.screens.home.HomeScreen
import com.av123.video.ui.screens.profile.ProfileScreen
import com.av123.video.ui.screens.search.SearchScreen
import com.av123.video.ui.screens.settings.SettingsCategory
import com.av123.video.ui.screens.settings.SettingsCategoryScreen
import com.av123.video.ui.screens.settings.SettingsScreen
import com.av123.video.ui.screens.stats.StatsScreen
import com.av123.video.ui.screens.storage.StorageDetailScreen
import com.av123.video.ui.screens.storage.StorageScreen
import com.av123.video.ui.theme.Motion

/** 路由常量 */
object Routes {
    const val TOP_LEVEL_HOST = "top_level_host"
    const val HOME = "home"
    const val FOLLOWED = "followed"
    const val FOLLOWED_SUB = "followed_sub"
    const val TAB_HISTORY = "tab_history"
    const val TAB_FAVORITES = "tab_favorites"
    const val PROFILE = "profile"
    const val CHANNELS = "channels"
    const val HISTORY = "history"
    const val SEARCH = "search"
    const val FAVORITES = "favorites?filter={filter}&groupId={groupId}"
    const val SETTINGS = "settings"
    const val SETTINGS_CATEGORY = "settings/{category}"
    const val DOWNLOADS = "downloads"
    const val STATS = "stats"
    const val DIAGNOSTICS = "diagnostics"
    const val STORAGE = "storage"
    const val STORAGE_KIND = "storage/{kind}"
    const val CHANNEL = "channel?siteId={siteId}&title={title}&path={path}&autoRefresh={autoRefresh}"
    const val DETAIL = "detail/{siteId}/{videoId}?autoPlay={autoPlay}"

    /** 展开态右栏空态占位路由（无视频选中时显示品牌空态） */
    const val PANE_EMPTY = "pane_empty"

    /** 收藏页路由：支持直接进入全部、未分组或指定收藏夹 */
    fun favorites(filter: String? = null, groupId: Long? = null): String {
        val f = filter?.trim().orEmpty()
        val g = groupId ?: 0L
        return "favorites?filter=${Uri.encode(f)}&groupId=$g"
    }

    /** 设置子分类页路由 */
    fun settingsCategory(category: SettingsCategory): String =
        "settings/${Uri.encode(category.routeKey)}"

    /** 栏目列表页路由：path 含斜杠与查询串（如 /cn/all?sort=today），必须编码 */
    fun channel(
        title: String,
        path: String,
        siteId: String = DEFAULT_SITE_ID,
        autoRefresh: Boolean = false
    ): String {
        val cleanSite = siteId.ifBlank { DEFAULT_SITE_ID }
        return "channel?siteId=${Uri.encode(cleanSite)}&title=${Uri.encode(title)}&path=${Uri.encode(path)}&autoRefresh=$autoRefresh"
    }

    fun detail(videoId: String, autoPlay: Boolean = false, siteId: String = DEFAULT_SITE_ID): String {
        val cleanSite = siteId.ifBlank { DEFAULT_SITE_ID }
        return "detail/${Uri.encode(cleanSite)}/${Uri.encode(videoId)}?autoPlay=$autoPlay"
    }

    fun storageKind(kind: CacheKind) = "storage/${kind.name}"
}

/** 二级页统一横向滑入（与详情页一致，支持预测性返回跟手） */
internal fun AnimatedContentTransitionScope<*>.horizontalEnter(): EnterTransition =
    slideIntoContainer(
        AnimatedContentTransitionScope.SlideDirection.Start,
        animationSpec = Motion.pageEnter<IntOffset>()
    ) + fadeIn(Motion.PageEnter)

internal fun AnimatedContentTransitionScope<*>.horizontalPopExit(): ExitTransition =
    slideOutOfContainer(
        AnimatedContentTransitionScope.SlideDirection.End,
        animationSpec = Motion.pageExit<IntOffset>()
    ) + fadeOut(Motion.PageExit)

/**
 * 列表侧目的地集合（紧凑态与展开态左栏共用）：
 * 首页 / 关注 / 我的 三个一级 Tab + 分栏 / 历史 / 搜索 / 收藏 / 设置 / 统计 / 栏目流。
 * [onVideoClick] 由外壳决定走向：紧凑态压入本 NavHost 详情，展开态打开右栏。
 */
internal fun NavGraphBuilder.listDestinations(
    navController: NavHostController,
    scrollToTopTicks: Map<String, Int>,
    bottomBarDestinationsState: State<List<TopLevelDestination>>,
    activeTabRouteState: State<String>,
    tabAnimationModeState: State<TabAnimationMode>,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onPlayVideoClick: (siteId: String, videoId: String) -> Unit = onVideoClick
) {
    composable(Routes.TOP_LEVEL_HOST) {
        // 稳定化一级页回调：Tab 宿主过渡重组时不再因新建 lambda 触发整页重组
        val openSearch: () -> Unit = remember(navController) { { navController.navigate(Routes.SEARCH) } }
        val openChannels: () -> Unit = remember(navController) { { navController.navigate(Routes.CHANNELS) } }
        val openSectionMore: (String, String, String) -> Unit = remember(navController) {
            { siteId, title, path ->
                navController.navigate(Routes.channel(title, path, siteId, autoRefresh = true))
            }
        }
        val openFollowedChannel: (String, String, String) -> Unit = remember(navController) {
            { siteId, title, channelPath ->
                navController.navigate(Routes.channel(title, channelPath, siteId))
            }
        }
        val openSettings: () -> Unit = remember(navController) { { navController.navigate(Routes.SETTINGS) } }
        val openFollowedSub: () -> Unit = remember(navController) { { navController.navigate(Routes.FOLLOWED_SUB) } }
        val openFavorites: (String?, Long?) -> Unit = remember(navController) {
            { filter, groupId -> navController.navigate(Routes.favorites(filter, groupId)) }
        }
        val openHistory: () -> Unit = remember(navController) { { navController.navigate(Routes.HISTORY) } }
        val openDownloads: () -> Unit = remember(navController) { { navController.navigate(Routes.DOWNLOADS) } }
        val openStats: () -> Unit = remember(navController) { { navController.navigate(Routes.STATS) } }
        val openDiagnostics: () -> Unit = remember(navController) { { navController.navigate(Routes.DIAGNOSTICS) } }
        val openStorage: () -> Unit = remember(navController) { { navController.navigate(Routes.STORAGE) } }
        // 必须在此 Composable 内读取 State.value，避免 NavGraph builder 仅执行一次导致捕获旧值
        TopLevelTabHost(
            destinations = bottomBarDestinationsState.value,
            activeRoute = activeTabRouteState.value,
            animationMode = tabAnimationModeState.value
        ) { tabRoute ->
            when (tabRoute) {
                Routes.HOME -> HomeScreen(
                    onVideoClick = onVideoClick,
                    onSearchClick = openSearch,
                    onSectionMore = openSectionMore,
                    onOpenChannels = openChannels,
                    scrollToTopTick = scrollToTopTicks[Routes.HOME] ?: 0
                )
                Routes.FOLLOWED -> FollowedScreen(
                    onVideoClick = onVideoClick,
                    onOpenChannel = openFollowedChannel,
                    onBack = null,
                    scrollToTopTick = scrollToTopTicks[Routes.FOLLOWED] ?: 0
                )
                Routes.TAB_HISTORY -> HistoryScreen(
                    onVideoClick = onVideoClick,
                    scrollToTopTick = scrollToTopTicks[Routes.TAB_HISTORY] ?: 0,
                    onBack = null
                )
                Routes.TAB_FAVORITES -> FavoritesScreen(
                    onVideoClick = onVideoClick,
                    onBack = null,
                    scrollToTopTick = scrollToTopTicks[Routes.TAB_FAVORITES] ?: 0
                )
                Routes.PROFILE -> ProfileScreen(
                    onOpenSettings = openSettings,
                    onOpenFollowed = openFollowedSub,
                    onOpenFavorites = openFavorites,
                    onOpenHistory = openHistory,
                    onOpenDownloads = openDownloads,
                    onOpenStats = openStats,
                    onOpenDiagnostics = openDiagnostics,
                    onOpenStorage = openStorage,
                    scrollToTopTick = scrollToTopTicks[Routes.PROFILE] ?: 0
                )
            }
        }
    }
    composable(
        route = Routes.FOLLOWED_SUB,
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) { entry ->
        FollowedScreen(
            onVideoClick = onVideoClick,
            onOpenChannel = { siteId, title, channelPath ->
                navController.navigate(Routes.channel(title, channelPath, siteId))
            },
            onBack = { navController.popBackStackIfCurrent(entry) }
        )
    }
    composable(
        route = Routes.CHANNELS,
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) { entry ->
        ChannelsScreen(
            onChannelClick = { siteId, title, path ->
                navController.navigate(Routes.channel(title, path, siteId))
            },
            onBack = { navController.popBackStackIfCurrent(entry) }
        )
    }
    composable(
        route = Routes.HISTORY,
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) { entry ->
        HistoryScreen(
            onVideoClick = onVideoClick,
            onBack = { navController.popBackStackIfCurrent(entry) }
        )
    }
    composable(
        route = Routes.FAVORITES,
        arguments = listOf(
            navArgument("filter") {
                type = NavType.StringType
                defaultValue = ""
            },
            navArgument("groupId") {
                type = NavType.LongType
                defaultValue = 0L
            }
        ),
        // 我的收藏：与搜索/详情一致横向滑入/滑出，支持预测性返回跟手
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) { entry ->
        val initialDestination = parseFavoritesRouteFilter(
            filter = entry.arguments?.getString("filter"),
            groupId = entry.arguments?.getLong("groupId")
        )
        FavoritesScreen(
            onBack = { navController.popBackStackIfCurrent(entry) },
            onVideoClick = onVideoClick,
            initialDestination = initialDestination
        )
    }
    composable(
        route = Routes.SETTINGS,
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) { entry ->
        SettingsScreen(
            onBack = { navController.popBackStackIfCurrent(entry) },
            onOpenCategory = { category ->
                navController.navigate(Routes.settingsCategory(category))
            }
        )
    }
    composable(
        route = Routes.SETTINGS_CATEGORY,
        arguments = listOf(
            navArgument("category") {
                type = NavType.StringType
                defaultValue = SettingsCategory.APPEARANCE.routeKey
            }
        ),
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) { entry ->
        val category = SettingsCategory.fromRouteKey(entry.arguments?.getString("category"))
        SettingsCategoryScreen(
            category = category,
            onBack = { navController.popBackStackIfCurrent(entry) }
        )
    }
    composable(
        route = Routes.DOWNLOADS,
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) { entry ->
        DownloadsScreen(
            onBack = { navController.popBackStackIfCurrent(entry) },
            onVideoClick = onPlayVideoClick,
            onOpenStorage = { navController.navigate(Routes.STORAGE) }
        )
    }
    composable(
        route = Routes.STATS,
        // 观看统计：与收藏/关注一致横向滑入/滑出，支持预测性返回跟手
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) { entry ->
        StatsScreen(
            onBack = { navController.popBackStackIfCurrent(entry) }
        )
    }
    composable(
        route = Routes.DIAGNOSTICS,
        // 网络诊断：与统计/收藏一致横向滑入/滑出，支持预测性返回跟手
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) { entry ->
        DiagnosticsScreen(onBack = { navController.popBackStackIfCurrent(entry) })
    }
    composable(
        route = Routes.STORAGE,
        // 存储空间：与统计/诊断一致横向滑入/滑出
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) { entry ->
        StorageScreen(
            onBack = { navController.popBackStackIfCurrent(entry) },
            onOpenKind = { kind -> navController.navigate(Routes.storageKind(kind)) }
        )
    }
    composable(
        route = Routes.STORAGE_KIND,
        arguments = listOf(
            navArgument("kind") {
                type = NavType.StringType
                defaultValue = CacheKind.MEDIA.name
            }
        ),
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) { entry ->
        val kind = entry.arguments
            ?.getString("kind")
            ?.let { name -> runCatching { CacheKind.valueOf(name) }.getOrNull() }
            ?: CacheKind.MEDIA
        StorageDetailScreen(
            kind = kind,
            onBack = { navController.popBackStackIfCurrent(entry) },
            onVideoClick = onPlayVideoClick
        )
    }
    composable(
        route = Routes.CHANNEL,
        arguments = listOf(
            navArgument("siteId") {
                type = NavType.StringType
                defaultValue = DEFAULT_SITE_ID
            },
            navArgument("title") {
                type = NavType.StringType
                defaultValue = ""
            },
            navArgument("path") {
                type = NavType.StringType
                defaultValue = ""
            },
            navArgument("autoRefresh") {
                type = NavType.BoolType
                defaultValue = false
            }
        ),
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) { entry ->
        ChannelScreen(
            title = entry.arguments?.getString("title").orEmpty(),
            path = entry.arguments?.getString("path").orEmpty(),
            siteId = entry.arguments?.getString("siteId").orEmpty().ifBlank { DEFAULT_SITE_ID },
            autoRefresh = entry.arguments?.getBoolean("autoRefresh") ?: false,
            onBack = { navController.popBackStackIfCurrent(entry) },
            onVideoClick = onVideoClick,
            onEntryClick = { entrySiteId, entryTitle, entryPath ->
                navController.navigate(Routes.channel(entryTitle, entryPath, entrySiteId))
            },
            onSwitchActressSite = { targetSiteId, targetTitle, targetPath ->
                navController.navigate(Routes.channel(targetTitle, targetPath, targetSiteId))
            }
        )
    }
    composable(
        route = Routes.SEARCH,
        // 搜索页：与详情页一致横向滑入/滑出，支持预测性返回跟手
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) { entry ->
        SearchScreen(
            onBack = { navController.popBackStackIfCurrent(entry) },
            onVideoClick = onVideoClick,
            onEntryClick = { entrySiteId, entryTitle, entryPath ->
                navController.navigate(Routes.channel(entryTitle, entryPath, entrySiteId))
            }
        )
    }
}

/**
 * 详情目的地（紧凑态整屏 / 展开态右栏共用同一组合）：
 * @param resolvePaneCloseButton 按返回栈条目判断是否用关闭（X）语义（仅右栏首层详情为 true）
 * @param onFullscreenStateChange 全屏态上抛（展开态外壳据此收起左栏）；紧凑态传 null
 */
internal fun NavGraphBuilder.detailDestination(
    onBack: (NavBackStackEntry) -> Unit,
    onChannelClick: (siteId: String, title: String, path: String) -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onSwitchVersionNavigate: (siteId: String, videoId: String) -> Unit = onVideoClick,
    onOpenDownloads: () -> Unit = {},
    resolvePaneCloseButton: @Composable (NavBackStackEntry) -> Boolean = { false },
    onFullscreenStateChange: ((Boolean) -> Unit)?
) {
    composable(
        route = Routes.DETAIL,
        arguments = listOf(
            navArgument("siteId") {
                type = NavType.StringType
                defaultValue = DEFAULT_SITE_ID
            },
            navArgument("videoId") { type = NavType.StringType },
            navArgument("autoPlay") {
                type = NavType.BoolType
                defaultValue = false
            }
        ),
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) { entry: NavBackStackEntry ->
        val siteId = entry.arguments?.getString("siteId").orEmpty().ifBlank { DEFAULT_SITE_ID }
        val videoId = entry.arguments?.getString("videoId").orEmpty()
        val autoPlay = entry.arguments?.getBoolean("autoPlay") ?: false
        DetailScreen(
            videoId = videoId,
            siteId = siteId,
            onBack = { onBack(entry) },
            onChannelClick = onChannelClick,
            onVideoClick = onVideoClick,
            onSwitchVersionNavigate = onSwitchVersionNavigate,
            paneCloseButton = resolvePaneCloseButton(entry),
            onFullscreenStateChange = onFullscreenStateChange,
            autoPlay = autoPlay,
            onOpenDownloads = onOpenDownloads
        )
    }
}

/** 仅当 [expectedEntry] 仍是当前栈顶时才弹出，避免快速连点顶栏返回箭头连续弹出两层页面 */
internal fun NavHostController.popBackStackIfCurrent(expectedEntry: NavBackStackEntry) {
    if (currentBackStackEntry?.id == expectedEntry.id) {
        popBackStack()
    }
}
