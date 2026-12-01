package com.av123.video.ui.navigation

import android.net.Uri
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.unit.IntOffset
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.av123.video.data.repository.CacheKind
import com.av123.video.ui.screens.channels.ChannelScreen
import com.av123.video.ui.screens.channels.ChannelsScreen
import com.av123.video.ui.screens.detail.DetailScreen
import com.av123.video.ui.screens.diagnostics.DiagnosticsScreen
import com.av123.video.ui.screens.favorites.FavoritesScreen
import com.av123.video.ui.screens.followed.FollowedScreen
import com.av123.video.ui.screens.history.HistoryScreen
import com.av123.video.ui.screens.home.HomeScreen
import com.av123.video.ui.screens.profile.ProfileScreen
import com.av123.video.ui.screens.search.SearchScreen
import com.av123.video.ui.screens.stats.StatsScreen
import com.av123.video.ui.screens.storage.StorageDetailScreen
import com.av123.video.ui.screens.storage.StorageScreen
import com.av123.video.ui.theme.Motion

/** 路由常量 */
object Routes {
    const val HOME = "home"
    const val CHANNELS = "channels"
    const val HISTORY = "history"
    const val PROFILE = "profile"
    const val SEARCH = "search"
    const val FAVORITES = "favorites"
    const val FOLLOWED = "followed"
    const val STATS = "stats"
    const val DIAGNOSTICS = "diagnostics"
    const val STORAGE = "storage"
    const val STORAGE_KIND = "storage/{kind}"
    const val CHANNEL = "channel?title={title}&path={path}"
    const val DETAIL = "detail/{videoId}?autoPlay={autoPlay}"

    /** 展开态右栏空态占位路由（无视频选中时显示品牌空态） */
    const val PANE_EMPTY = "pane_empty"

    /** 栏目列表页路由：path 含斜杠与查询串（如 /cn/all?sort=today），必须编码 */
    fun channel(title: String, path: String): String =
        "channel?title=${Uri.encode(title)}&path=${Uri.encode(path)}"

    fun detail(videoId: String, autoPlay: Boolean = false) =
        "detail/${Uri.encode(videoId)}?autoPlay=$autoPlay"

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
 * 首页/分栏/历史/我的四个一级 Tab + 搜索/收藏/关注/统计/栏目流。
 * [onVideoClick] 由外壳决定走向：紧凑态压入本 NavHost 详情，展开态打开右栏。
 */
internal fun NavGraphBuilder.listDestinations(
    navController: NavHostController,
    scrollToTopTicks: Map<String, Int>,
    onVideoClick: (String) -> Unit,
    onPlayVideoClick: (String) -> Unit = onVideoClick
) {
    composable(Routes.HOME) {
        HomeScreen(
            onVideoClick = onVideoClick,
            onSearchClick = { navController.navigate(Routes.SEARCH) },
            // 首页区块右上角"查看全部"：进入 path 对应的频道视频流页（如 /cn/new）
            onSectionMore = { title, path ->
                navController.navigate(Routes.channel(title, path))
            },
            scrollToTopTick = scrollToTopTicks[Routes.HOME] ?: 0
        )
    }
    composable(Routes.CHANNELS) {
        ChannelsScreen(
            onChannelClick = { title, path ->
                navController.navigate(Routes.channel(title, path))
            },
            scrollToTopTick = scrollToTopTicks[Routes.CHANNELS] ?: 0
        )
    }
    composable(Routes.HISTORY) {
        HistoryScreen(
            onVideoClick = onVideoClick,
            scrollToTopTick = scrollToTopTicks[Routes.HISTORY] ?: 0
        )
    }
    composable(Routes.PROFILE) {
        ProfileScreen(
            onOpenFavorites = { navController.navigate(Routes.FAVORITES) },
            onOpenFollowed = { navController.navigate(Routes.FOLLOWED) },
            onOpenHistory = {
                // 与底部 Tab 一致：复用已有历史栈，不叠新页面
                navController.navigate(Routes.HISTORY) {
                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            },
            onOpenStats = { navController.navigate(Routes.STATS) },
            onOpenDiagnostics = { navController.navigate(Routes.DIAGNOSTICS) },
            onOpenStorage = { navController.navigate(Routes.STORAGE) },
            scrollToTopTick = scrollToTopTicks[Routes.PROFILE] ?: 0
        )
    }
    composable(
        route = Routes.FAVORITES,
        // 我的收藏：与搜索/详情一致横向滑入/滑出，支持预测性返回跟手
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) {
        FavoritesScreen(
            onBack = { navController.popBackStack() },
            onVideoClick = onVideoClick
        )
    }
    composable(
        route = Routes.FOLLOWED,
        // 我的关注：与收藏页一致横向滑入/滑出，支持预测性返回跟手
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) {
        FollowedScreen(
            onBack = { navController.popBackStack() },
            onVideoClick = onVideoClick,
            onOpenChannel = { title, channelPath ->
                navController.navigate(Routes.channel(title, channelPath))
            }
        )
    }
    composable(
        route = Routes.STATS,
        // 观看统计：与收藏/关注一致横向滑入/滑出，支持预测性返回跟手
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) {
        StatsScreen(
            onBack = { navController.popBackStack() }
        )
    }
    composable(
        route = Routes.DIAGNOSTICS,
        // 网络诊断：与统计/收藏一致横向滑入/滑出，支持预测性返回跟手
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) {
        DiagnosticsScreen(onBack = { navController.popBackStack() })
    }
    composable(
        route = Routes.STORAGE,
        // 存储空间：与统计/诊断一致横向滑入/滑出
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) {
        StorageScreen(
            onBack = { navController.popBackStack() },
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
            onBack = { navController.popBackStack() },
            onVideoClick = onPlayVideoClick
        )
    }
    composable(
        route = Routes.CHANNEL,
        arguments = listOf(
            navArgument("title") {
                type = NavType.StringType
                defaultValue = ""
            },
            navArgument("path") {
                type = NavType.StringType
                defaultValue = ""
            }
        ),
        // 栏目列表页：与搜索/详情一致横向滑入/滑出，支持预测性返回跟手
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) { entry ->
        ChannelScreen(
            title = entry.arguments?.getString("title").orEmpty(),
            path = entry.arguments?.getString("path").orEmpty(),
            onBack = { navController.popBackStack() },
            onVideoClick = onVideoClick,
            // 索引聚合页（类别/演员/发行/系列）点击条目：进入该条目的视频流页
            onEntryClick = { entryTitle, entryPath ->
                navController.navigate(Routes.channel(entryTitle, entryPath))
            }
        )
    }
    composable(
        route = Routes.SEARCH,
        // 搜索页：与详情页一致横向滑入/滑出，支持预测性返回跟手
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) {
        SearchScreen(
            onBack = { navController.popBackStack() },
            onVideoClick = onVideoClick
        )
    }
}

/**
 * 详情目的地（紧凑态整屏 / 展开态右栏共用同一组合）：
 * @param paneCloseButton 展开态右栏顶栏用关闭（X）语义
 * @param onFullscreenStateChange 全屏态上抛（展开态外壳据此收起左栏）；紧凑态传 null
 */
internal fun NavGraphBuilder.detailDestination(
    onBack: () -> Unit,
    onChannelClick: (String, String) -> Unit,
    onVideoClick: (String) -> Unit,
    paneCloseButton: Boolean,
    onFullscreenStateChange: ((Boolean) -> Unit)?
) {
    composable(
        route = Routes.DETAIL,
        arguments = listOf(
            navArgument("videoId") { type = NavType.StringType },
            navArgument("autoPlay") {
                type = NavType.BoolType
                defaultValue = false
            }
        ),
        // 详情页：横向滑入/滑出，预测性返回时随手指跟手
        enterTransition = { horizontalEnter() },
        popExitTransition = { horizontalPopExit() }
    ) { entry: NavBackStackEntry ->
        val videoId = entry.arguments?.getString("videoId").orEmpty()
        val autoPlay = entry.arguments?.getBoolean("autoPlay") ?: false
        DetailScreen(
            videoId = videoId,
            onBack = onBack,
            // 类型/制作商/类别等胶囊：按其 href 推入分类视频流页（标题为胶囊文案）
            onChannelClick = onChannelClick,
            onVideoClick = onVideoClick,
            paneCloseButton = paneCloseButton,
            onFullscreenStateChange = onFullscreenStateChange,
            autoPlay = autoPlay
        )
    }
}
