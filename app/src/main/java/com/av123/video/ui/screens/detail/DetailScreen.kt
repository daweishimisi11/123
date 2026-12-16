package com.av123.video.ui.screens.detail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import com.av123.video.LocalAppContainer
import com.av123.video.MainActivity
import com.av123.video.R
import com.av123.video.data.diagnostics.DiagnosticLogEntry
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoVersionLink
import com.av123.video.data.playback.EpisodeCoverageInfo
import com.av123.video.data.playback.MediaCache
import com.av123.video.data.playback.MediaCacheVideoMeta
import com.av123.video.data.playback.OfflineDownloadManager
import com.av123.video.data.playback.OfflineDownloadMode
import com.av123.video.data.playback.OfflineDownloadStatus
import com.av123.video.data.playback.OfflineDownloadTask
import com.av123.video.data.source.VideoCodeNormalizer
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.components.ErrorState
import com.av123.video.ui.components.LoadingSkeleton
import com.av123.video.ui.components.LoadingState
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.appErrorText
import com.av123.video.ui.components.player.AbLoopState
import com.av123.video.ui.components.player.BufferNetworkCategory
import com.av123.video.ui.components.player.PlayerUiCallbacks
import com.av123.video.ui.components.player.PlayerUiConfig
import com.av123.video.ui.components.player.PlayerViewModel
import com.av123.video.ui.components.player.extractVideoActressAvatarUrls
import com.av123.video.ui.components.player.readBufferNetworkCategory
import com.av123.video.ui.components.player.requestFullscreenOrientation
import com.av123.video.ui.components.player.resolveEffectiveFullscreen
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.findActivity
import com.av123.video.ui.util.rememberAppHaptics
import com.av123.video.ui.util.rememberIsExpandedScreen
import com.av123.video.ui.util.rememberRealLandscape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

private const val NEXT_EPISODE_PREFETCH_LEAD_MS = 45_000L

/** 展开屏（平板/折叠屏）播放区 bounds 插值时长（与 Motion.FadeThrough 一致） */
private const val ROTATION_BOUNDS_MS = Motion.FADE_THROUGH_MS
/** 方向切换兜底：窗口迟迟没转过去时放弃过渡，避免卡在「顶栏已隐藏但仍内嵌」 */
private const val ROTATION_FALLBACK_MS = 2000L
private val RotationBoundsSpec = tween<Dp>(ROTATION_BOUNDS_MS, easing = FastOutSlowInEasing)

/**
 * 详情页顶栏槽位：
 * - 紧凑屏：顶栏跟着页面一起参与窗口旋转（与 YouTube 一致），只在旋转落地的那一帧
 *   随全屏布局整体让位。提前淡出/塌陷会先抖一下再转，正是「顶栏先出现再旋转」的成因。
 * - 展开屏：没有方向切换，随 Scaffold 收放动画让位。
 */
@Composable
internal fun DetailTopBarSlot(
    isExpandedScreen: Boolean,
    chromeHidden: Boolean,
    content: @Composable () -> Unit
) {
    if (isExpandedScreen) {
        DetailTopBarHost(visible = !chromeHidden, isExpandedScreen = true, content = content)
    } else if (!chromeHidden) {
        content()
    }
}

/**
 * 详情页顶栏的显隐宿主（展开屏）：进入全屏时随整个 Scaffold 一起收放。
 *
 * 紧凑屏不经过这里：顶栏要跟着页面一起参与窗口旋转（与 YouTube 一致），
 * 旋转落地那一帧随全屏布局整体让位，提前淡出/塌陷都会在旋转开始前先抖一下。
 */
@Composable
internal fun DetailTopBarHost(
    visible: Boolean,
    isExpandedScreen: Boolean,
    content: @Composable () -> Unit
) {
    if (isExpandedScreen) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(Motion.Overlay) + expandVertically(Motion.fadeThrough<IntSize>()),
            exit = fadeOut(Motion.Overlay) + shrinkVertically(Motion.overlay<IntSize>())
        ) {
            content()
        }
    } else {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(Motion.FadeThrough) + slideInVertically { -it / 6 },
            exit = fadeOut(Motion.Overlay) + slideOutVertically { -it / 6 }
        ) {
            content()
        }
    }
}

/** 播放区四边目标值：竖屏 16:9，全屏铺满当前窗口 */
internal data class PlayerBounds(
    val left: Dp,
    val top: Dp,
    val right: Dp,
    val bottom: Dp
) {
    val width: Dp get() = right - left
    val height: Dp get() = bottom - top
}

internal fun resolvePlayerBounds(
    containerWidth: Dp,
    containerHeight: Dp,
    fullscreen: Boolean
): PlayerBounds = if (fullscreen) {
    PlayerBounds(0.dp, 0.dp, containerWidth, containerHeight)
} else {
    PlayerBounds(0.dp, 0.dp, containerWidth, containerWidth * 9f / 16f)
}

/**
 * PiP 小窗宽高上限：手机 PiP 窗口约 180~340dp、平板约 300~500dp；
 * 而整窗（竖屏高 ≥ 640dp / 横屏宽 ≥ 640dp）至少有一边超过该值，可据此区分「窗口已缩成小窗」
 * 与「点了 PiP 按钮但系统还没开始缩窗」的整窗状态。
 */
private val PIP_WINDOW_MAX_DP = 600.dp

/**
 * 窗口是否已经缩成 PiP 小窗尺寸（宽高同时小于阈值）。
 * 尺寸直接取自真实布局约束，系统 resize 同帧生效。
 */
internal fun isPipSizedWindow(width: Dp, height: Dp): Boolean =
    width < PIP_WINDOW_MAX_DP && height < PIP_WINDOW_MAX_DP

/**
 * 是否按 PiP 小窗布局渲染（播放区铺满窗口、隐藏顶栏与正文）。
 *
 * 必须同时满足「处于/正在进入 PiP」与「窗口约束已缩成小窗」：
 * - 点了 PiP 按钮但系统还没缩窗（整窗尺寸）→ false：保持正常页面，系统过渡从整页裁剪到视频区；
 * - 已退出 PiP 但状态回调未到（窗口已恢复整窗尺寸）→ false：立即恢复内嵌布局，不出现上下黑边；
 * - 分屏等普通多窗口（标记为 false）→ false：不会被小窗尺寸误判。
 */
internal fun resolvePipWindowLayout(
    inPipMode: Boolean,
    enteringPip: Boolean,
    width: Dp,
    height: Dp
): Boolean = (inPipMode || enteringPip) && isPipSizedWindow(width, height)

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DetailScreen(
    videoId: String,
    siteId: String = DEFAULT_SITE_ID,
    onBack: () -> Unit,
    onChannelClick: (siteId: String, title: String, path: String) -> Unit,
    /** 点击相关推荐卡片：紧凑态由导航层 push 新详情，展开态（平板/折叠屏）交右栏 */
    onVideoClick: (siteId: String, videoId: String) -> Unit = { _, _ -> },
    /** 版本切换跳转回调：压入目标站点/版本详情页（保留当前页在返回栈中） */
    onSwitchVersionNavigate: (siteId: String, videoId: String) -> Unit = onVideoClick,
    /** 展开态（双栏）：右栏详情用关闭语义（X）而非返回箭头 */
    paneCloseButton: Boolean = false,
    /** 全屏状态上抛：双栏外壳据此隐藏左栏/底栏让右栏铺满；紧凑态为 null */
    onFullscreenStateChange: ((Boolean) -> Unit)? = null,
    /** 从存储空间等入口直达播放：解析就绪后自动开始播放 */
    autoPlay: Boolean = false,
    /** 跳转全局离线与下载管理页 */
    onOpenDownloads: () -> Unit = {}
) {
    val container = LocalAppContainer.current
    val appContext = LocalContext.current.applicationContext
    val resolvedSiteId = container.siteRegistry.normalizeSiteId(siteId)
    val storageKey = remember(resolvedSiteId, videoId) {
        MediaCache.storageKey(resolvedSiteId, videoId)
    }
    val detailViewModel: DetailViewModel = viewModel(key = "$resolvedSiteId|$videoId") {
        DetailViewModel(
            videoRepository = container.videoRepository,
            historyRepository = container.historyRepository,
            favoriteRepository = container.favoriteRepository,
            videoId = videoId,
            appContext = appContext,
            onDiskCacheCommitted = { container.offlineDownloadManager.notifyCacheChanged() },
            siteId = resolvedSiteId
        )
    }
    // 与 VideoPlayer 内部的 viewModel() 共用同一个 NavBackStackEntry 实例：
    // 用于同步落盘、低内存兜底、全局单槽播放器协调与切版本释放解码器
    val playerViewModel: PlayerViewModel = viewModel()
    remember(playerViewModel, container) {
        playerViewModel.bindCoordinator(container.activePlayerCoordinator)
        true
    }
    LaunchedEffect(detailViewModel, playerViewModel) {
        playerViewModel.setPersistProgressCallback { detailViewModel.persistProgressNow() }
    }
    DisposableEffect(playerViewModel) {
        onDispose { playerViewModel.setPersistProgressCallback({}) }
    }
    // 低内存兜底：先落盘，再按等级释放已 detach 的播放器（挂载点放在详情页，避免改动 MainActivity）
    DisposableEffect(appContext, detailViewModel, playerViewModel) {
        val callbacks = object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
            override fun onLowMemory() {
                playerViewModel.reportCurrentProgress()
                detailViewModel.persistProgressNow()
                playerViewModel.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
            }

            override fun onTrimMemory(level: Int) {
                playerViewModel.onTrimMemory(level)
            }
        }
        appContext.registerComponentCallbacks(callbacks)
        onDispose { appContext.unregisterComponentCallbacks(callbacks) }
    }
    val video by detailViewModel.video.collectAsStateWithLifecycle()
    val isLoading by detailViewModel.isLoading.collectAsStateWithLifecycle()
    val directResolvePending by detailViewModel.directResolvePending.collectAsStateWithLifecycle()
    // 无缓存时的详情加载错误：整屏错误态 + 重试（有缓存时走全局 Snackbar）
    val loadError by detailViewModel.loadError.collectAsStateWithLifecycle()
    // 当前视频是否已收藏（收藏数据在本机持久化，返回详情页时即时反映）
    val isFavorite by detailViewModel.isFavorite.collectAsStateWithLifecycle()
    val favoriteGroups by detailViewModel.favoriteGroups.collectAsStateWithLifecycle()
    val favoriteGroupIds by detailViewModel.favoriteGroupIds.collectAsStateWithLifecycle()
    // WebView 拦截到的真实播放地址（m3u8 + Referer 等请求头）
    val playback by detailViewModel.playback.collectAsStateWithLifecycle()
    // 播放地址解析是否失败（超时/播放页不可达），失败后封面展示重试入口
    val resolveFailed by detailViewModel.resolveFailed.collectAsStateWithLifecycle()
    val resolveError by detailViewModel.resolveError.collectAsStateWithLifecycle()
    // 拦截 WebView 代次：重试时 +1，驱动隐藏 WebView 销毁重建
    val captureEpoch by detailViewModel.captureEpoch.collectAsStateWithLifecycle()
    val silentBackgroundCapture by detailViewModel.silentBackgroundCapture.collectAsStateWithLifecycle()
    // 起播位置快照：seek/prefetch 用，避免实时进度写回引起重复 seek 与重抓
    val startPositionMs by detailViewModel.startPositionMs.collectAsStateWithLifecycle()
    // 当前选中的选集下标：驱动芯片高亮与抓流目标页切换
    val selectedEpisodeIndex by detailViewModel.selectedEpisodeIndex.collectAsStateWithLifecycle()
    // 选集代次：随切集递增，随进度回调下发给 ViewModel 过滤旧播放器迟到进度
    val playbackEpoch by detailViewModel.playbackEpoch.collectAsStateWithLifecycle()
    // 切集统一入口：先让当前播放器同步上报旧集当前帧（仍绑定旧集下标/旧代次），再切换选集
    val requestEpisodeSwitch: (Int) -> Unit = { index ->
        detailViewModel.selectEpisode(index) {
            playerViewModel.reportCurrentProgress()
        }
    }
    // 详情页相关推荐（无头 WebView 渲染后解析，空列表时整区隐藏）
    val relatedVideos by detailViewModel.related.collectAsStateWithLifecycle()
    val relatedLoading by detailViewModel.relatedLoading.collectAsStateWithLifecycle()
    val canLoadMoreRelated by detailViewModel.canLoadMoreRelated
        .collectAsStateWithLifecycle()
    val localeTitleLoading by detailViewModel.localeTitleLoading.collectAsStateWithLifecycle()
    val localeTitleFailed by detailViewModel.localeTitleFailed.collectAsStateWithLifecycle()
    // 画中画开关：控制全屏回桌面时是否自动进入小窗
    val appSettingsState by container.appSettingsState.collectAsStateWithLifecycle()
    val appSettings = appSettingsState.settings
    // 用户点击播放后才交给播放器播放，不自动播放；解析期间点击或 autoPlay 入口则排队待流就绪后自动起播
    // 起播状态上移到 ViewModel：离开页面再返回时播放器能接回 surface 自动续播
    val playbackStarted by detailViewModel.playbackStarted.collectAsStateWithLifecycle()
    var playPending by remember(storageKey) { mutableStateOf(autoPlay) }
    LaunchedEffect(playback, playPending) {
        if (playback != null && playPending) {
            detailViewModel.markPlaybackStartedState(true)
            playPending = false
        }
    }
    LaunchedEffect(playbackStarted, video != null) {
        if (playbackStarted && video != null) detailViewModel.markPlaybackStarted()
    }
    LaunchedEffect(resolveFailed) {
        if (resolveFailed) playPending = false
    }
    val offlineTasks by container.offlineDownloadManager.tasks.collectAsStateWithLifecycle()
    val cacheRevision by container.offlineDownloadManager.revision.collectAsStateWithLifecycle()
    var episodeCoverage by remember(storageKey, selectedEpisodeIndex) {
        mutableStateOf(EpisodeCoverageInfo())
    }
    var isCachePinned by remember(storageKey, selectedEpisodeIndex) {
        mutableStateOf(false)
    }
    LaunchedEffect(storageKey, selectedEpisodeIndex, cacheRevision, playback) {
        val (coverage, pinned) = withContext(Dispatchers.IO) {
            MediaCache.getEpisodeCoverage(appContext, storageKey, selectedEpisodeIndex) to
                MediaCache.isEpisodePinned(appContext, storageKey, selectedEpisodeIndex)
        }
        episodeCoverage = coverage
        isCachePinned = pinned
    }
    val currentEpisodeTask = offlineTasks[
        OfflineDownloadManager.taskKey(storageKey, selectedEpisodeIndex)
    ]
    var abLoopState by remember(storageKey, selectedEpisodeIndex) { mutableStateOf(AbLoopState()) }
    var lastCoverageRefreshMs by remember(storageKey, selectedEpisodeIndex) { mutableLongStateOf(0L) }
    LaunchedEffect(playback, selectedEpisodeIndex, video?.id, storageKey) {
        val source = playback ?: return@LaunchedEffect
        val currentVideo = video
        val meta = MediaCacheVideoMeta(
            videoId = storageKey,
            episodeIndex = selectedEpisodeIndex,
            title = currentVideo?.title.orEmpty(),
            code = currentVideo?.code.orEmpty(),
            coverUrl = currentVideo?.coverUrl.orEmpty()
        )
        if (MediaCache.canWriteAutoDiskCache(appContext, storageKey)) {
            if (!MediaCache.hasManifestSnapshot(appContext, storageKey, selectedEpisodeIndex)) {
                MediaCache.resolveAndSnapshotManifest(
                    context = appContext,
                    url = source.url,
                    headers = source.headers,
                    videoMeta = meta
                )
                container.offlineDownloadManager.notifyCacheChanged()
            }
        } else {
            MediaCache.resolveAndStageManifest(
                context = appContext,
                url = source.url,
                headers = source.headers,
                videoMeta = meta
            )
        }
    }
    LaunchedEffect(playback, playbackStarted, startPositionMs, selectedEpisodeIndex, video?.id, storageKey) {
        val source = playback ?: return@LaunchedEffect
        if (playbackStarted) return@LaunchedEffect
        val currentVideo = video
        MediaCache.prefetchHls(
            context = appContext,
            url = source.url,
            headers = source.headers,
            startPositionMs = startPositionMs,
            videoMeta = MediaCacheVideoMeta(
                videoId = storageKey,
                episodeIndex = selectedEpisodeIndex,
                title = currentVideo?.title.orEmpty(),
                code = currentVideo?.code.orEmpty(),
                coverUrl = currentVideo?.coverUrl.orEmpty()
            )
        )
        if (MediaCache.canWriteAutoDiskCache(appContext, storageKey)) {
            container.offlineDownloadManager.notifyCacheChanged()
        }
    }
    var nextEpisodePrefetchTarget by remember(storageKey) { mutableStateOf<Int?>(null) }
    LaunchedEffect(selectedEpisodeIndex) {
        nextEpisodePrefetchTarget = null
    }
    LaunchedEffect(nextEpisodePrefetchTarget, playbackStarted, appSettings.autoPlayNext) {
        val nextIdx = nextEpisodePrefetchTarget ?: return@LaunchedEffect
        if (!playbackStarted || !appSettings.autoPlayNext) return@LaunchedEffect
        val nextSource = container.videoRepository.getCachedPlayback(videoId, nextIdx, resolvedSiteId)
            ?: return@LaunchedEffect
        if (readBufferNetworkCategory(appContext) != BufferNetworkCategory.WIFI) return@LaunchedEffect
        val currentVideo = video
        MediaCache.prefetchHls(
            context = appContext,
            url = nextSource.url,
            headers = nextSource.headers,
            startPositionMs = 0L,
            videoMeta = MediaCacheVideoMeta(
                videoId = storageKey,
                episodeIndex = nextIdx,
                title = currentVideo?.title.orEmpty(),
                code = currentVideo?.code.orEmpty(),
                coverUrl = currentVideo?.coverUrl.orEmpty()
            )
        )
    }
    // 用真实布局约束判断「窗口是否已缩成 PiP 小窗」：约束随系统 resize 同帧变化，
    // 不依赖 onPictureInPictureModeChanged 回调的到达时机，避免 PiP 进出过渡中露出
    // 「竖屏页面被压进小窗」或「小窗布局撑满整窗（上下大黑边）」的中间帧。
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val haptics = rememberAppHaptics()
        var requestedFullscreen by remember(storageKey) { mutableStateOf(false) }
        val isExpandedScreen = rememberIsExpandedScreen()
        val hostContext = LocalContext.current
        val hostActivity = remember(hostContext) { hostContext.findActivity() }
        val isInMultiWindow = hostActivity?.isInMultiWindowMode == true
        // 真实方向：LocalConfiguration 被 attachBaseContext 的配置覆盖钉死在启动方向，读不到旋转
        val isLandscape = rememberRealLandscape()
        val hostMainActivity = hostActivity as? MainActivity
        // 已确认进入 PiP（窗口已经缩到小窗尺寸）
        val isInPipMode = hostMainActivity?.isInPipMode == true
        // 刚点下 PiP、系统回调还没到
        val isEnteringPip = hostMainActivity?.isEnteringPipMode == true
        // PiP 小窗布局：处于（或正在进入）PiP，且窗口约束已经缩到小窗尺寸。
        // 尺寸取自真实布局约束，窗口 resize 的那一帧就切换，不依赖状态回调的到达时机。
        val pipWindowLayout = resolvePipWindowLayout(
            inPipMode = isInPipMode,
            enteringPip = isEnteringPip,
            width = maxWidth,
            height = maxHeight
        )
        // 紧凑屏（手机）进出全屏都要等窗口真的转过去；展开屏 / 多窗口没有方向切换
        val rotationRequired = !isExpandedScreen && !isInMultiWindow
        // 退出全屏的过渡态：横屏下已请求竖屏，窗口转回竖屏前继续保持全屏形态
        var exitRotationPending by remember(storageKey) { mutableStateOf(false) }
        val fullscreenLayout = resolveEffectiveFullscreen(
            requestedFullscreen = requestedFullscreen,
            rotationRequired = rotationRequired,
            isLandscape = isLandscape,
            exitRotationPending = exitRotationPending
        )
        // 播放区铺满：全屏布局，或窗口本身已经是 PiP 小窗
        val fillPlayerInContainer = fullscreenLayout || pipWindowLayout
        // 顶栏 / 系统栏 / 外壳让位：只跟「播放区是否铺满」走。
        // 进入 PiP 前不再提前把页面涂黑/隐藏正文：系统 PiP 过渡从整页开始裁剪到视频区（与 YouTube 一致），
        // 窗口真正缩成小窗的那一帧才由 pipWindowLayout 同帧切成纯视频。
        val chromeHidden = fillPlayerInContainer
        // 旋转门控：请求与窗口落地之间隐藏播放器控件，避免控件跟着窗口一起转
        val isRotationTransitioning =
            (rotationRequired && requestedFullscreen != fullscreenLayout) || exitRotationPending

        // 统一的全屏切换入口：紧凑屏在点下的同一帧就发方向请求，旋转立刻开始；
        // 退出时先在横屏保持全屏形态，等窗口转回竖屏再落地，避免先闪白底顶栏。
        val requestFullscreen: (Boolean) -> Unit = { want ->
            if (want) {
                exitRotationPending = false
                requestedFullscreen = true
                if (rotationRequired && !isLandscape) {
                    hostActivity?.let { requestFullscreenOrientation(it, landscape = true) }
                }
            } else {
                // 退出时无条件请求竖屏：即使刚才的横屏请求还在路上，也能把窗口拉回竖屏，
                // 避免「进入后立刻退出」把界面留在横屏内嵌态
                exitRotationPending = rotationRequired && isLandscape
                requestedFullscreen = false
                if (rotationRequired) {
                    hostActivity?.let { requestFullscreenOrientation(it, landscape = false) }
                }
            }
        }

        // 退出全屏：窗口转回竖屏后把全屏形态落地（同一帧播放区回到内嵌位置并恢复顶栏）
        LaunchedEffect(isLandscape, exitRotationPending) {
            if (exitRotationPending && !isLandscape) exitRotationPending = false
        }

        // 方向切换失败兜底：既不能卡在「全屏请求了但窗口没转」，也不能卡在退不出的全屏
        LaunchedEffect(requestedFullscreen, exitRotationPending, isLandscape, rotationRequired) {
            if (!rotationRequired) return@LaunchedEffect
            val waitingForLandscape = requestedFullscreen && !isLandscape
            if (!waitingForLandscape && !exitRotationPending) return@LaunchedEffect
            delay(ROTATION_FALLBACK_MS)
            if (requestedFullscreen && !isLandscape) {
                // 横屏方向没生效：放弃全屏请求并把窗口拉回竖屏，避免停在「横屏内嵌」的错位状态
                requestedFullscreen = false
                hostActivity?.let { requestFullscreenOrientation(it, landscape = false) }
            }
            if (exitRotationPending) exitRotationPending = false
        }

        // 切集或重新抓流时 VideoPlayer 会短暂卸载，在详情页外层兜底全屏返回键，
        // 防止返回事件直接穿透到导航栈退出整个详情页
        FullscreenBackFallback(
            isFullscreen = requestedFullscreen || fullscreenLayout,
            onExitFullscreen = { requestFullscreen(false) }
        )

        // 外壳层（CompactShell 撤去系统栏内边距 / ExpandedShell 收起左栏）跟随「播放区是否铺满」。
        // 与播放区同一帧切换：提前撤内边距会让整页在旋转开始前先往上跳一段；
        // 也不能跟着 PiP 预置标记走，否则小窗收缩前会再跳一次。
        var lastReportedFullscreen by remember { mutableStateOf<Boolean?>(null) }
        SideEffect {
            if (lastReportedFullscreen != fillPlayerInContainer) {
                lastReportedFullscreen = fillPlayerInContainer
                onFullscreenStateChange?.invoke(fillPlayerInContainer)
            }
        }
        DisposableEffect(Unit) {
            onDispose {
                onFullscreenStateChange?.invoke(false)
            }
        }

        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        val resources = LocalResources.current
        // 收藏分组弹层：详情页收藏按钮点开，可就地选择收藏夹或取消收藏
        var showFavoritePicker by remember(storageKey) { mutableStateOf(false) }
        var showOfflineSheet by remember(storageKey) { mutableStateOf(false) }
        var showCopyTitleDialog by remember(storageKey) { mutableStateOf(false) }
        var switchingVersion by remember(storageKey) { mutableStateOf(false) }
        var pendingCellularDownload by remember(storageKey) {
            mutableStateOf<Triple<OfflineDownloadMode, Long?, Long?>?>(null)
        }

        val siteBaseUrl = remember(resolvedSiteId) {
            container.siteRegistry.siteConfig(resolvedSiteId).baseUrl
        }
        val shareUrl = remember(video, siteBaseUrl) {
            val v = video ?: return@remember null
            when {
                v.sourcePageUrl.isNotBlank() -> v.sourcePageUrl
                v.detailPath.isNotBlank() -> when {
                    v.detailPath.startsWith("http") -> v.detailPath
                    v.detailPath.startsWith("/") ->
                        siteBaseUrl.trimEnd('/') + v.detailPath
                    else -> siteBaseUrl.trimEnd('/') + "/" + v.detailPath
                }
                else -> null
            }
        }
        val resolvingAutoPlayText = stringResource(R.string.detail_resolving_autoplay)
        val favoriteAddedText = stringResource(R.string.detail_favorite_added)
        val favoriteRemovedText = stringResource(R.string.detail_favorite_removed)
        val favoriteUpdatedText = stringResource(R.string.detail_favorite_updated)
        val autoNextText = stringResource(R.string.detail_auto_next)

        // 收藏按钮：无论是否已收藏都打开分组弹层，支持首次收藏、原地换组及取消收藏
        val onToggleFavorite: () -> Unit = {
            haptics.tick()
            showFavoritePicker = true
        }

        val onTogglePinCache: () -> Unit = {
            haptics.tick()
            scope.launch {
                if (isCachePinned) {
                    val ok = container.cacheManager.unpinMediaVideo(storageKey, selectedEpisodeIndex)
                    if (ok) {
                        isCachePinned = false
                        if (currentEpisodeTask?.status == OfflineDownloadStatus.COMPLETED) {
                            container.offlineDownloadManager.removeTask(storageKey, selectedEpisodeIndex)
                        }
                        container.offlineDownloadManager.notifyCacheChanged()
                        snackbarHostState.showAppSnackbar(
                            message = resources.getString(R.string.storage_media_unpinned_toast)
                        )
                    } else {
                        snackbarHostState.showAppSnackbar(
                            message = resources.getString(R.string.storage_media_unpin_failed),
                            tone = SnackbarTone.Removal
                        )
                    }
                } else {
                    val ok = container.cacheManager.pinMediaVideo(storageKey, video, selectedEpisodeIndex)
                    isCachePinned = withContext(Dispatchers.IO) {
                        MediaCache.isEpisodePinned(appContext, storageKey, selectedEpisodeIndex)
                    }
                    container.offlineDownloadManager.notifyCacheChanged()
                    if (ok) {
                        detailViewModel.markDiskCacheCommitted()
                        snackbarHostState.showAppSnackbar(
                            message = resources.getString(R.string.storage_media_pinned_toast),
                            tone = SnackbarTone.Success
                        )
                    } else {
                        snackbarHostState.showAppSnackbar(
                            message = resources.getString(R.string.detail_offline_pin_empty)
                        )
                    }
                }
            }
        }

        val onDeleteEpisodeCache: () -> Unit = {
            haptics.confirm()
            scope.launch {
                val deleted = container.cacheManager.clearMediaVideo(
                    videoId = storageKey,
                    episodeIndex = selectedEpisodeIndex
                )
                if (deleted) {
                    container.offlineDownloadManager.removeTask(storageKey, selectedEpisodeIndex)
                    isCachePinned = false
                    episodeCoverage = withContext(Dispatchers.IO) {
                        MediaCache.getEpisodeCoverage(appContext, storageKey, selectedEpisodeIndex)
                    }
                    container.offlineDownloadManager.notifyCacheChanged()
                    snackbarHostState.showAppSnackbar(
                        message = resources.getString(R.string.detail_offline_deleted_toast),
                        tone = SnackbarTone.Success
                    )
                } else {
                    snackbarHostState.showAppSnackbar(
                        message = resources.getString(R.string.storage_media_video_busy),
                        tone = SnackbarTone.Error
                    )
                }
            }
        }

        val startOfflineDownloadConfirmed: (OfflineDownloadMode, Long?, Long?) -> Unit =
            { mode, rangeStartMs, rangeEndMs ->
                val currentVideo = video
                val source = playback
                if (currentVideo != null && source != null) {
                    container.offlineDownloadManager.startDownload(
                        video = currentVideo,
                        episodeIndex = selectedEpisodeIndex,
                        source = source,
                        mode = mode,
                        rangeStartMs = rangeStartMs,
                        rangeEndMs = rangeEndMs
                    )
                    detailViewModel.markDiskCacheCommitted()
                    isCachePinned = true
                }
            }

        val requestStartOfflineDownload: (OfflineDownloadMode, Long?, Long?) -> Unit =
            { mode, rangeStartMs, rangeEndMs ->
                if (appSettings.wifiOnlyOfflineDownload &&
                    readBufferNetworkCategory(appContext) != BufferNetworkCategory.WIFI
                ) {
                    pendingCellularDownload = Triple(mode, rangeStartMs, rangeEndMs)
                } else {
                    startOfflineDownloadConfirmed(mode, rangeStartMs, rangeEndMs)
                }
            }

        // 详情表「代码」行：长按复制编号
        val clipboard = LocalContext.current
            .getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val copiedText = stringResource(R.string.player_url_copied)
        val onCopyValue: (String) -> Unit = { value ->
            if (value.isNotBlank()) {
                haptics.tick()
                clipboard?.setPrimaryClip(ClipData.newPlainText(null, value))
                scope.launch { snackbarHostState.showAppSnackbar(copiedText) }
            }
        }

        val detailTextMetrics = rememberDetailTextMetrics()
        // 页面底色跟随「播放区是否铺满」：退出全屏时窗口转回竖屏的同一帧就恢复页面底色，
        // 旋转过程中始终是纯黑，不会先闪白。
        // 只有展开屏需要颜色渐变；紧凑屏直接取纯色，不挂动画——否则每次旋转都会多跑一段
        // 用不到的弹簧动画，白占新方向首帧的主线程时间。
        val scaffoldContainerColor = if (isExpandedScreen) {
            val animatedScaffoldColor by animateColorAsState(
                targetValue = if (chromeHidden) Color.Black else MaterialTheme.colorScheme.background,
                animationSpec = Motion.MorphColorSpring,
                label = "detailScaffoldBg"
            )
            animatedScaffoldColor
        } else if (chromeHidden) {
            // 含「正在进入 PiP」：窗口还在竖屏尺寸时就要转黑，否则小窗收缩过程中
            // 视频下方会露出一条白色页面
            Color.Black
        } else {
            MaterialTheme.colorScheme.background
        }

        val renderTopAppBar: @Composable () -> Unit = {
            val headerTitle = video?.detailHeaderTitle().orEmpty()
            val standardCodeToCopy = video?.detailStandardCodeForCopy().orEmpty()
            TopAppBar(
                expandedHeight = detailTextMetrics.topBarHeightDp.dp,
                title = {
                    Text(
                        text = headerTitle,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = detailTextMetrics.headerCodeFontSp.sp,
                            lineHeight = detailTextMetrics.headerCodeLineHeightSp.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        maxLines = detailTextMetrics.headerMaxLines,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(AppShapes.Small)
                            .then(
                                if (standardCodeToCopy.isNotBlank()) {
                                    Modifier.combinedClickable(
                                        onClick = {},
                                        onLongClick = {
                                            haptics.tick()
                                            clipboard?.setPrimaryClip(ClipData.newPlainText(null, standardCodeToCopy))
                                            scope.launch {
                                                snackbarHostState.showAppSnackbar(
                                                    resources.getString(R.string.detail_copy_code_copied, standardCodeToCopy)
                                                )
                                            }
                                        }
                                    )
                                } else {
                                    Modifier
                                }
                            )
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            haptics.tick()
                            onBack()
                        }
                    ) {
                        // 双栏右栏：关闭详情回到空态占位；紧凑态：返回上一页
                        if (paneCloseButton) {
                            Icon(
                                AppIcons.Close,
                                contentDescription = stringResource(R.string.detail_pane_close)
                            )
                        } else {
                            Icon(
                                AppIcons.ArrowBack,
                                contentDescription = stringResource(R.string.detail_back)
                            )
                        }
                    }
                },
                actions = {
                    // 系统分享：标题 + 详情页链接（纯文本，交给系统选择器）
                    shareUrl?.let { url ->
                        val shareDescription = stringResource(R.string.detail_share)
                        val shareContext = LocalContext.current
                        IconButton(onClick = {
                            haptics.tick()
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(
                                    Intent.EXTRA_TEXT,
                                    "${video?.title.orEmpty()}\n$url"
                                )
                            }
                            runCatching {
                                shareContext.startActivity(
                                    Intent.createChooser(intent, shareDescription)
                                )
                            }
                        }) {
                            Icon(
                                imageVector = AppIcons.IosShare,
                                contentDescription = shareDescription
                            )
                        }
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0)
            )
        }

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = scaffoldContainerColor,
            // 始终走同一个 Scaffold 分支：全屏切换只改播放区尺寸、不替换组合树，避免 PlayerView 销毁重建。
            topBar = {
                DetailTopBarSlot(
                    isExpandedScreen = isExpandedScreen,
                    chromeHidden = chromeHidden
                ) {
                    renderTopAppBar()
                }
            },
            snackbarHost = {
                // 详情页没有底栏，Scaffold 不会为提示让出手势条
                AppSnackbarHost(
                    snackbarHostState,
                    modifier = Modifier.navigationBarsPadding()
                )
            },
            contentWindowInsets = WindowInsets(0, 0, 0, 0)
        ) { padding ->
            when {
                // 有数据（含首页缓存条目）就立即渲染内容：封面/标题先出来，
                // 详情字段在网络请求返回后同位置补全，避免整屏骨架/黑屏等待
                video != null -> Box(
                    modifier = Modifier
                        .padding(padding)
                        .fillMaxSize()
                ) {
                    val actressAvatarUrls = remember(video?.infoRows) {
                        video?.let(::extractVideoActressAvatarUrls).orEmpty()
                    }
                    val playerUiConfig = remember(
                        appSettings,
                        episodeCoverage.slots,
                        isCachePinned,
                        actressAvatarUrls
                    ) {
                        PlayerUiConfig(
                            pipEnabled = appSettings.pipEnabled,
                            autoPlayNext = appSettings.autoPlayNext,
                            flipToExitEnabled = appSettings.flipToExitEnabled,
                            showBufferHealth = appSettings.showBufferHealth,
                            wifiBufferSize = appSettings.wifiBufferSize,
                            cellularBufferSize = appSettings.cellularBufferSize,
                            backBufferSize = appSettings.backBufferSize,
                            seekGestureSensitivity = appSettings.seekGestureSensitivity,
                            showSpeedButton = appSettings.showSpeedButton,
                            showEpisodeButton = appSettings.showEpisodeButton,
                            showTrackButton = appSettings.showTrackButton,
                            speedOptions = appSettings.speedOptions,
                            progressBarActressAvatarEnabled = appSettings.progressBarActressAvatarEnabled,
                            progressBarActressAvatarSizeDp = appSettings.progressBarActressAvatarSizeDp,
                            progressBarActressAvatarDragZoomEnabled =
                                appSettings.progressBarActressAvatarDragZoomEnabled,
                            progressBarActressAvatarBorderDp =
                                appSettings.progressBarActressAvatarBorderDp,
                            actressAvatarUrls = actressAvatarUrls,
                            cachedSlots = episodeCoverage.slots,
                            isCachePinned = isCachePinned,
                            memoryOnlySegmentCache = appSettings.memoryOnlySegmentCache
                        )
                    }
                    val playerUiCallbacks = PlayerUiCallbacks(
                        onFullscreenChange = requestFullscreen,
                        onPlaybackReady = detailViewModel::onPlaybackReady,
                        onPlaybackError = detailViewModel::onPlaybackError,
                        onReResolve = { detailViewModel.retryResolve() },
                        onSelectEpisode = requestEpisodeSwitch,
                        playbackEpoch = playbackEpoch,
                        onPlaybackProgress = { episodeIndex, positionMs, durationMs, epoch ->
                            if (detailViewModel.savePlaybackProgress(
                                    episodeIndex,
                                    positionMs,
                                    durationMs,
                                    epoch
                                )
                            ) {
                                val nowMs = System.currentTimeMillis()
                                if (nowMs - lastCoverageRefreshMs >= 6_000L) {
                                    lastCoverageRefreshMs = nowMs
                                    container.offlineDownloadManager.notifyCacheChanged()
                                }
                                if (appSettings.autoPlayNext &&
                                    durationMs > 0L &&
                                    (durationMs - positionMs) in 1L..NEXT_EPISODE_PREFETCH_LEAD_MS
                                ) {
                                    val nextIdx = episodeIndex + 1
                                    if (nextIdx < (video?.episodes?.size ?: 0) &&
                                        nextEpisodePrefetchTarget != nextIdx
                                    ) {
                                        nextEpisodePrefetchTarget = nextIdx
                                    }
                                }
                            }
                        },
                        onPlayingElapsed = detailViewModel::onPlayingElapsed,
                        onEpisodeEnded = {
                            // 自动连播（可在"我的-播放设置"关闭）：存在下一集时切换，
                            // 末集或开关关闭时不动作，播放器停留/显示重播
                            val nextIndex = selectedEpisodeIndex + 1
                            if (appSettings.autoPlayNext &&
                                nextIndex < (video?.episodes?.size ?: 0)
                            ) {
                                requestEpisodeSwitch(nextIndex)
                                scope.launch {
                                    snackbarHostState.showAppSnackbar(autoNextText)
                                }
                            }
                        },
                        onAutoPlayNextChange = { enabled ->
                            scope.launch { container.settingsStore.setAutoPlayNext(enabled) }
                        },
                        onFlipToExitChange = { enabled ->
                            scope.launch { container.settingsStore.setFlipToExitEnabled(enabled) }
                        },
                        onShowBufferHealthChange = { enabled ->
                            scope.launch { container.settingsStore.setShowBufferHealth(enabled) }
                        },
                        onWifiBufferSizeChange = { size ->
                            scope.launch { container.settingsStore.setWifiBufferSize(size) }
                        },
                        onCellularBufferSizeChange = { size ->
                            scope.launch { container.settingsStore.setCellularBufferSize(size) }
                        },
                        onBackBufferSizeChange = { size ->
                            scope.launch { container.settingsStore.setBackBufferSize(size) }
                        },
                        onShowSpeedButtonChange = { enabled ->
                            scope.launch { container.settingsStore.setShowSpeedButton(enabled) }
                        },
                        onShowEpisodeButtonChange = { enabled ->
                            scope.launch { container.settingsStore.setShowEpisodeButton(enabled) }
                        },
                        onShowTrackButtonChange = { enabled ->
                            scope.launch { container.settingsStore.setShowTrackButton(enabled) }
                        },
                        onSpeedOptionsChange = { speeds ->
                            scope.launch { container.settingsStore.setSpeedOptions(speeds) }
                        },
                        onProgressBarActressAvatarChange = { enabled ->
                            scope.launch {
                                container.settingsStore.setProgressBarActressAvatarEnabled(enabled)
                            }
                        },
                        onMemoryOnlySegmentCacheChange = { enabled ->
                            MediaCache.setMemoryOnlySegmentCache(enabled)
                            scope.launch {
                                container.settingsStore.setMemoryOnlySegmentCache(enabled)
                            }
                        },
                        onTogglePinCache = onTogglePinCache,
                        onAbLoopChanged = { abLoopState = it }
                    )
                    DetailContent(
                        video = video!!,
                        playbackUrl = playback?.url.orEmpty(),
                        playbackHeaders = playback?.headers.orEmpty(),
                        playbackStarted = playbackStarted,
                        playPending = playPending,
                        resolveFailed = resolveFailed,
                        resolveError = resolveError,
                        isFullscreen = fullscreenLayout,
                        fillPlayerInContainer = fillPlayerInContainer,
                        showBody = !chromeHidden,
                        // 黑底/系统栏跟随「播放区是否铺满」：窗口转到横屏的那一帧一起切换，
                        // 退出时保持到窗口真的转回竖屏，旋转全程不会闪白底或状态栏
                        fullscreenChrome = chromeHidden,
                        isRotationTransitioning = isRotationTransitioning,
                        // 紧凑屏的尺寸切换发生在窗口旋转/PiP resize 的那一帧，必须瞬时落位；
                        // 展开屏/多窗口没有方向切换，保留四边插值的展开动画。
                        animatePlayerBounds = !rotationRequired && !pipWindowLayout,
                        animatePaneTransitions = isExpandedScreen,
                        isFavorite = isFavorite,
                        selectedEpisodeIndex = selectedEpisodeIndex,
                        startPositionMs = startPositionMs,
                        onSelectEpisode = requestEpisodeSwitch,
                        onToggleFavorite = onToggleFavorite,
                        onPlay = {
                            when (resolveDetailPlayAction(playback != null, resolveFailed)) {
                                DetailPlayClickAction.START_NOW -> {
                                    playPending = false
                                    detailViewModel.markPlaybackStartedState(true)
                                }
                                DetailPlayClickAction.RETRY_RESOLVE -> {
                                    playPending = true
                                    detailViewModel.retryResolve()
                                }
                                DetailPlayClickAction.QUEUE_PENDING -> {
                                    if (!playPending) {
                                        playPending = true
                                        scope.launch {
                                            snackbarHostState.showAppSnackbar(resolvingAutoPlayText)
                                        }
                                    }
                                }
                            }
                        },
                        onRetry = { detailViewModel.retryResolve() },
                        onChipClick = { chip ->
                            onChannelClick(
                                video!!.siteId.ifBlank { resolvedSiteId },
                                chip.displayText(),
                                chip.path
                            )
                        },
                        onCopyValue = onCopyValue,
                        onTitleLongClick = { showCopyTitleDialog = true },
                        relatedVideos = relatedVideos,
                        relatedLoading = relatedLoading,
                        canLoadMoreRelated = canLoadMoreRelated,
                        onLoadMoreRelated = detailViewModel::loadMoreRelated,
                        onVideoClick = onVideoClick,
                        onSwitchVersion = { version ->
                            if (!switchingVersion) {
                                switchingVersion = true
                                // 切版本前先让播放器上报当前帧，再等待挂起落盘完成（IO 线程执行），
                                // 避免用最多 5s 前的轮询位置；不阻塞主线程。
                                scope.launch {
                                    try {
                                        playerViewModel.reportCurrentProgress()
                                        detailViewModel.persistProgressNowSuspend()
                                        // 同帧卸载播放器与待播意图；旧解码器在 onDispose 时释放，不跨版本保活
                                        playPending = false
                                        detailViewModel.markPlaybackStartedState(false)
                                        playerViewModel.requestReleaseOnDetach()
                                        val targetSite = version.siteId.ifBlank { resolvedSiteId }
                                        container.videoRepository.rememberDetailPath(
                                            version.videoId,
                                            version.path,
                                            targetSite
                                        )
                                        onSwitchVersionNavigate(targetSite, version.videoId)
                                    } finally {
                                        switchingVersion = false
                                    }
                                }
                            }
                        },
                        playerUiConfig = playerUiConfig,
                        playerUiCallbacks = playerUiCallbacks,
                        episodeCoverage = episodeCoverage,
                        offlineTask = currentEpisodeTask,
                        onTogglePinCache = onTogglePinCache,
                        onOpenOfflineSheet = { showOfflineSheet = true }
                    )
                    if (!isLoading &&
                        !directResolvePending &&
                        !resolveFailed &&
                        (playback == null || silentBackgroundCapture)
                    ) {
                        var captureReady by remember(storageKey) { mutableStateOf(false) }
                        LaunchedEffect(storageKey) {
                            kotlinx.coroutines.delay(CAPTURE_WEBVIEW_DELAY_MS.milliseconds)
                            captureReady = true
                        }
                        if (captureReady) {
                            // 无头隐藏 WebView：加载播放器 iframe 页，拦截真实 m3u8 地址。
                            // captureEpoch 变化（重试/缓存失效后重抓）时 DisposableEffect 重建 WebView
                            // 选中非首集时直连该集 iframe 播放页（首集传 null，
                            // 沿用 embedUrl + 超时回退详情页整页的默认路径）
                            val episodeTargetUrl = video!!.episodes
                                .getOrNull(selectedEpisodeIndex)
                                ?.url
                                ?.takeIf { selectedEpisodeIndex > 0 }
                            M3U8CaptureWebView(
                                video = video!!,
                                epoch = captureEpoch,
                                onCaptured = detailViewModel::onPlaybackCaptured,
                                onFailed = { entry, epoch ->
                                    if (silentBackgroundCapture) {
                                        detailViewModel.onSilentBackgroundCaptureFailed(epoch)
                                    } else {
                                        detailViewModel.onResolveFailed(entry, epoch)
                                    }
                                },
                                targetUrl = episodeTargetUrl
                            )
                        }
                    }
                    // 相关推荐：详情就绪后另起一个无头 WebView 真渲染详情页，
                    // 提取前端动态渲染的 .card 推荐区；拿到结果后相关区显示、本组件卸载
                    if (relatedLoading &&
                        video!!.sourcePageUrl.isNotBlank() &&
                        (playback != null || resolveFailed)
                    ) {
                        RelatedExtractWebView(
                            pageUrl = video!!.sourcePageUrl,
                            onExtracted = detailViewModel::onRelatedHtml,
                            onFinished = detailViewModel::onRelatedFinished
                        )
                    }
                }
                isLoading -> LoadingState(
                    Modifier.padding(padding).fillMaxSize(),
                    variant = LoadingSkeleton.Detail
                )
                // 网络/解析失败且无缓存：错误态可重试，不再误报“内容不存在或已下线”
                loadError != null -> ErrorState(
                    message = appErrorText(loadError!!),
                    onRetry = detailViewModel::loadDetail,
                    modifier = Modifier
                        .padding(padding)
                        .fillMaxSize(),
                    error = loadError
                )
                else -> Box(
                    modifier = Modifier
                        .padding(padding)
                        .fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.detail_not_found),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (showFavoritePicker) {
            FavoritePickerSheet(
                groups = favoriteGroups,
                initialGroupIds = favoriteGroupIds,
                isFavorite = isFavorite,
                createGroup = { detailViewModel.createFavoriteGroup(it) },
                onConfirm = { groupIds ->
                    val wasFavorite = isFavorite
                    detailViewModel.favoriteWithGroups(groupIds)
                    val singleGroupName = groupIds.singleOrNull()?.let { id ->
                        favoriteGroups.firstOrNull { it.id == id }?.name
                    }
                    scope.launch {
                        snackbarHostState.showAppSnackbar(
                            message = when {
                                singleGroupName != null ->
                                    resources.getString(R.string.detail_favorited_to, singleGroupName)
                                wasFavorite -> favoriteUpdatedText
                                else -> favoriteAddedText
                            },
                            tone = SnackbarTone.Success
                        )
                    }
                },
                onRemoveFavorite = {
                    detailViewModel.removeFavorite()
                    scope.launch {
                        snackbarHostState.showAppSnackbar(
                            message = favoriteRemovedText,
                            tone = SnackbarTone.Removal
                        )
                    }
                },
                onDismiss = { showFavoritePicker = false }
            )
        }

        if (showOfflineSheet && video != null) {
            OfflineCacheSheet(
                coverage = episodeCoverage,
                isPinned = isCachePinned,
                hasPlaybackSource = playback != null,
                offlineTask = currentEpisodeTask,
                abLoopState = abLoopState,
                onDismiss = { showOfflineSheet = false },
                onTogglePinWatched = onTogglePinCache,
                onStartDownload = requestStartOfflineDownload,
                onPauseTask = {
                    container.offlineDownloadManager.pauseDownload(storageKey, selectedEpisodeIndex)
                },
                onResumeTask = requestStartOfflineDownload,
                onCancelTask = {
                    container.offlineDownloadManager.cancelDownload(storageKey, selectedEpisodeIndex)
                },
                onDeleteEpisodeCache = onDeleteEpisodeCache,
                onOpenDownloads = onOpenDownloads
            )
        }

        val currentVideo = video
        if (showCopyTitleDialog && currentVideo != null) {
            DetailCopyTitleDialog(
                video = currentVideo,
                loadingLocale = localeTitleLoading,
                failedLocales = localeTitleFailed,
                onRequestLocaleTitle = detailViewModel::ensureLocaleTitle,
                onCopyAll = { textToCopy ->
                    showCopyTitleDialog = false
                    onCopyValue(textToCopy)
                },
                onDismiss = { showCopyTitleDialog = false }
            )
        }

        val pendingDownload = pendingCellularDownload
        if (pendingDownload != null) {
            AppAlertDialog(
                onDismissRequest = { pendingCellularDownload = null },
                title = { Text(stringResource(R.string.detail_offline_wifi_warn_title)) },
                text = { Text(stringResource(R.string.detail_offline_wifi_warn_body)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingCellularDownload = null
                            startOfflineDownloadConfirmed(
                                pendingDownload.first,
                                pendingDownload.second,
                                pendingDownload.third
                            )
                        }
                    ) {
                        Text(stringResource(R.string.detail_offline_wifi_warn_confirm))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingCellularDownload = null }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            )
        }
    }
}

internal fun isCodeInfoRowLabel(label: String): Boolean =
    label.contains("代码", ignoreCase = true) ||
        label.contains("代碼", ignoreCase = true) ||
        label.contains("code", ignoreCase = true)

internal fun Video.detailCodeFromInfoRows(): String = infoRows
    .firstOrNull { row -> isCodeInfoRowLabel(row.label) }
    ?.value
    ?.trim()
    .orEmpty()

/** 详情页顶栏与全屏播放器标题：优先取信息行代码，缺失时依次回退 code 与影片标题 */
internal fun Video.detailHeaderTitle(): String =
    detailCodeFromInfoRows()
        .ifBlank { code.trim() }
        .ifBlank { title.trim() }

/** 顶栏长按复制的标准番号：剥离 `-L` / `-U` / `-uncensored` 等后缀并转为大写；无番号时回退原顶栏文本 */
internal fun Video.detailStandardCodeForCopy(): String {
    val rawCode = detailCodeFromInfoRows().ifBlank { code.trim() }
    val normalized = if (rawCode.isNotBlank()) VideoCodeNormalizer.normalizeCode(rawCode) else ""
    return normalized.ifBlank {
        VideoCodeNormalizer.normalizeCode(id).takeIf { rawCode.isNotBlank() }.orEmpty()
    }.ifBlank { detailHeaderTitle() }
}

@Composable
internal fun FullscreenBackFallback(
    isFullscreen: Boolean,
    onExitFullscreen: () -> Unit
) {
    BackHandler(enabled = isFullscreen, onBack = onExitFullscreen)
}

internal enum class DetailPlayClickAction {
    START_NOW,
    QUEUE_PENDING,
    RETRY_RESOLVE
}

internal fun resolveDetailPlayAction(
    hasPlayback: Boolean,
    resolveFailed: Boolean
): DetailPlayClickAction = when {
    hasPlayback -> DetailPlayClickAction.START_NOW
    resolveFailed -> DetailPlayClickAction.RETRY_RESOLVE
    else -> DetailPlayClickAction.QUEUE_PENDING
}

@Composable
private fun DetailContent(
    video: Video,
    playbackUrl: String,
    playbackHeaders: Map<String, String>,
    playbackStarted: Boolean,
    playPending: Boolean,
    resolveFailed: Boolean,
    resolveError: DiagnosticLogEntry? = null,
    isFullscreen: Boolean,
    fillPlayerInContainer: Boolean = isFullscreen,
    /** 正文是否在场：PiP 进入时立刻退场，但播放区尺寸保持不变 */
    showBody: Boolean = !fillPlayerInContainer,
    fullscreenChrome: Boolean = isFullscreen,
    isRotationTransitioning: Boolean = false,
    animatePlayerBounds: Boolean = true,
    animatePaneTransitions: Boolean = false,
    isFavorite: Boolean,
    selectedEpisodeIndex: Int,
    startPositionMs: Long,
    onSelectEpisode: (Int) -> Unit,
    onToggleFavorite: () -> Unit,
    onPlay: () -> Unit,
    onRetry: () -> Unit,
    onChipClick: (InfoChip) -> Unit,
    onCopyValue: (String) -> Unit,
    onTitleLongClick: () -> Unit = {},
    relatedVideos: List<Video>,
    relatedLoading: Boolean,
    canLoadMoreRelated: Boolean,
    onLoadMoreRelated: () -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onSwitchVersion: (VideoVersionLink) -> Unit,
    modifier: Modifier = Modifier,
    playerUiConfig: PlayerUiConfig = PlayerUiConfig(),
    playerUiCallbacks: PlayerUiCallbacks = PlayerUiCallbacks(),
    episodeCoverage: EpisodeCoverageInfo = EpisodeCoverageInfo(),
    offlineTask: OfflineDownloadTask? = null,
    onTogglePinCache: () -> Unit = {},
    onOpenOfflineSheet: () -> Unit = {}
) {
    // 列表状态提升在全屏分支之外：进入全屏 LazyColumn 退出组合后，
    // 回到竖屏仍保持原滚动位置
    val listState = rememberLazyListState()
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val targetBounds = resolvePlayerBounds(maxWidth, maxHeight, fillPlayerInContainer)
        // 红线：四条边用同一时长、同一 easing 同时插值，绝不分别 animate width / height，
        // 否则中间态比例失真。PlayerView 的 resize_mode=fit 保证内容比例不变，只有黑边收放。
        // 紧凑屏的方向切换发生在窗口旋转那一帧，直接使用目标值：连 animateDpAsState(snap)
        // 都不挂——snap 仍要经 SideEffect→Channel→协程 调度，会多拖一帧才落位。
        val bounds = if (animatePlayerBounds) {
            val left by animateDpAsState(targetBounds.left, RotationBoundsSpec, label = "playerLeft")
            val top by animateDpAsState(targetBounds.top, RotationBoundsSpec, label = "playerTop")
            val right by animateDpAsState(targetBounds.right, RotationBoundsSpec, label = "playerRight")
            val bottom by animateDpAsState(targetBounds.bottom, RotationBoundsSpec, label = "playerBottom")
            PlayerBounds(left, top, right, bottom)
        } else {
            targetBounds
        }

        // 播放区永远是第一个子节点：全屏切换只改尺寸、不换组合树，
        // 保证 AndroidView(PlayerView) 调用位置稳定，避免重建黑帧。
        PlayerArea(
            video = video,
            playbackUrl = playbackUrl,
            playbackHeaders = playbackHeaders,
            playbackStarted = playbackStarted,
            playPending = playPending,
            resolveFailed = resolveFailed,
            resolveError = resolveError,
            isFullscreen = isFullscreen,
            fullscreenChrome = fullscreenChrome,
            isRotationTransitioning = isRotationTransitioning,
            selectedEpisodeIndex = selectedEpisodeIndex,
            startPositionMs = startPositionMs,
            onPlayClick = onPlay,
            onRetry = onRetry,
            playerUiConfig = playerUiConfig,
            playerUiCallbacks = playerUiCallbacks,
            modifier = Modifier
                .offset(bounds.left, bounds.top)
                .size(
                    width = bounds.width.coerceAtLeast(0.dp),
                    height = bounds.height.coerceAtLeast(0.dp)
                )
        )

        val renderDetailBody: @Composable () -> Unit = {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState
            ) {
                item {
                    DetailBody(
                        video = video,
                        isFavorite = isFavorite,
                        selectedEpisodeIndex = selectedEpisodeIndex,
                        onSelectEpisode = onSelectEpisode,
                        onToggleFavorite = onToggleFavorite,
                        onChipClick = onChipClick,
                        onCopyValue = onCopyValue,
                        onTitleLongClick = onTitleLongClick,
                        relatedVideos = relatedVideos,
                        relatedLoading = relatedLoading,
                        canLoadMoreRelated = canLoadMoreRelated,
                        onLoadMoreRelated = onLoadMoreRelated,
                        onVideoClick = onVideoClick,
                        onSwitchVersion = onSwitchVersion,
                        isCachePinned = playerUiConfig.isCachePinned,
                        episodeCoverage = episodeCoverage,
                        offlineTask = offlineTask,
                        onTogglePinCache = onTogglePinCache,
                        onOpenOfflineSheet = onOpenOfflineSheet
                    )
                }
            }
        }

        val bodyModifier = Modifier
            .offset(y = bounds.bottom)
            .fillMaxWidth()
            .height((maxHeight - bounds.bottom).coerceAtLeast(0.dp))

        if (animatePaneTransitions) {
            // 展开屏没有方向切换：正文随 Scaffold 的收放动画让位
            AnimatedVisibility(
                visible = showBody,
                enter = fadeIn(Motion.Overlay) + expandVertically(Motion.fadeThrough<IntSize>()),
                exit = fadeOut(Motion.Overlay) + shrinkVertically(Motion.overlay<IntSize>()),
                modifier = bodyModifier
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    renderDetailBody()
                }
            }
        } else if (showBody) {
            // 紧凑屏：正文不挂退场动画，窗口转到横屏的那一帧直接退出组合。
            // 若保留退场动画，整个 LazyColumn 会在旋转期间继续组合并逐帧动画，
            // 拖慢新方向首帧；系统的旋转动画要等应用画出新方向首帧才开始，表现为点完按钮顿一下。
            Box(modifier = bodyModifier) {
                renderDetailBody()
            }
        }
    }
}

/**
 * 播放区下方的详情正文（标题/元信息/收藏/简介/信息行/剧集），
 * 作为 LazyColumn 的单个 item 随页面滚动。
 */
@Composable
private fun DetailBody(
    video: Video,
    isFavorite: Boolean,
    selectedEpisodeIndex: Int,
    onSelectEpisode: (Int) -> Unit,
    onToggleFavorite: () -> Unit,
    onChipClick: (InfoChip) -> Unit,
    onCopyValue: (String) -> Unit,
    onTitleLongClick: () -> Unit = {},
    relatedVideos: List<Video>,
    relatedLoading: Boolean,
    canLoadMoreRelated: Boolean,
    onLoadMoreRelated: () -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onSwitchVersion: (VideoVersionLink) -> Unit = {},
    isCachePinned: Boolean = false,
    episodeCoverage: EpisodeCoverageInfo = EpisodeCoverageInfo(
        totalSegments = 0,
        cachedSegments = 0,
        totalDurationMs = 0L,
        slots = emptyList(),
        isPinned = false,
        segmentDurationsMs = emptyList()
    ),
    offlineTask: OfflineDownloadTask? = null,
    onTogglePinCache: () -> Unit = {},
    onOpenOfflineSheet: () -> Unit = {}
) {
    val detailTextMetrics = rememberDetailTextMetrics()
    Column(Modifier.padding(16.dp)) {
        ExpandableTitle(
            text = video.title,
            titleStyle = MaterialTheme.typography.titleMedium.copy(
                fontSize = detailTextMetrics.videoTitleFontSp.sp,
                lineHeight = detailTextMetrics.videoTitleLineHeightSp.sp,
                fontWeight = FontWeight.SemiBold
            ),
            onLongClick = onTitleLongClick
        )
        Spacer(Modifier.height(10.dp))

        // 元信息：时长 / 观看 / 发布 / 年份。
        // 编号与分类在下方「详情」表里已有对应行，顶栏也显示编号，这里不再重复
        val secondaryMeta = buildList {
            if (video.durationText.isNotBlank()) add(video.durationText)
            if (video.viewsDisplay.isNotBlank()) add(video.viewsDisplay)
            if (video.publishedAgo.isNotBlank()) add(video.publishedAgo)
            if (video.year > 0) add(video.year.toString())
        }
        if (secondaryMeta.isNotEmpty()) {
            Text(
                text = secondaryMeta.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(16.dp))

        DetailCacheActionRow(
            isFavorite = isFavorite,
            onToggleFavorite = onToggleFavorite,
            isPinned = isCachePinned,
            coverage = episodeCoverage,
            offlineTask = offlineTask,
            onTogglePin = onTogglePinCache,
            onOpenOfflineSheet = onOpenOfflineSheet,
            alternateVersions = video.alternateVersions,
            onSwitchVersion = onSwitchVersion
        )

        Spacer(Modifier.height(20.dp))

        // 选集紧贴收藏按钮下方：横向滑动的圆角按钮组，
        // 选中集主题色填充；放在按钮区便于播放前快速选源
        if (video.episodes.size > 1) {
            EpisodeSelector(
                episodes = video.episodes,
                selectedIndex = selectedEpisodeIndex,
                onSelect = onSelectEpisode
            )
            Spacer(Modifier.height(20.dp))
        }

        if (video.synopsis.isNotBlank()) {
            Text(
                text = stringResource(R.string.detail_synopsis),
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.height(6.dp))
            ExpandableSynopsis(text = video.synopsis)
            Spacer(Modifier.height(20.dp))
        }

        if (video.infoRows.isNotEmpty()) {
            Text(
                text = stringResource(R.string.detail_info),
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.height(10.dp))
            // 详情信息逐行排列：代码/发布日期等为纯文本，
            // 类型/演员/制作商/系列/类别/标签为可点击胶囊，点击进入对应视频流；
            // 缺失的行网页中不存在，自然不渲染
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                video.infoRows.forEach { row ->
                    DetailInfoRow(
                        row = row,
                        onChipClick = onChipClick,
                        // 只有「代码」这一行支持长按复制
                        onValueLongPress = if (isCodeInfoRowLabel(row.label)) onCopyValue else null
                    )
                }
            }
        }

        // 相关推荐：非懒加载 2 列网格（整体作为 LazyColumn 的单个 item，
        // 禁止 LazyVerticalGrid 嵌套造成同方向滚动冲突）；
        // 提取中显示骨架，空结果整区不渲染
        if (relatedVideos.isNotEmpty() || relatedLoading) {
            Spacer(Modifier.height(24.dp))
            RelatedSection(
                videos = relatedVideos,
                loading = relatedLoading,
                canLoadMore = canLoadMoreRelated,
                onLoadMore = onLoadMoreRelated,
                onVideoClick = onVideoClick
            )
        }
    }
}

@Composable
private fun DetailCopyTitleDialog(
    video: Video,
    loadingLocale: String?,
    failedLocales: Set<String>,
    onRequestLocaleTitle: (String) -> Unit,
    onCopyAll: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedLocale by remember(video.id, video.siteId) {
        mutableStateOf(
            when {
                video.englishTitle.isNotBlank() -> "en"
                video.japaneseTitle.isNotBlank() -> "ja"
                else -> "en"
            }
        )
    }
    LaunchedEffect(selectedLocale, video.englishTitle, video.japaneseTitle) {
        val missing = when (selectedLocale) {
            "en" -> video.englishTitle.isBlank()
            "ja" -> video.japaneseTitle.isBlank()
            else -> false
        }
        if (missing && selectedLocale !in failedLocales) {
            onRequestLocaleTitle(selectedLocale)
        }
    }

    val activeTitle = when (selectedLocale) {
        "en" -> video.englishTitle.trim()
        "ja" -> video.japaneseTitle.trim()
        else -> video.title.trim()
    }
    val isLoading = loadingLocale == selectedLocale
    val fallbackTitle = video.title.trim()

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.detail_copy_title_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedLocale == "en",
                        onClick = { selectedLocale = "en" },
                        label = { Text(stringResource(R.string.detail_copy_title_tab_english)) }
                    )
                    FilterChip(
                        selected = selectedLocale == "ja",
                        onClick = { selectedLocale = "ja" },
                        label = { Text(stringResource(R.string.detail_copy_title_tab_japanese)) }
                    )
                }

                when {
                    isLoading -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(vertical = 12.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(
                            text = stringResource(R.string.detail_copy_title_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    activeTitle.isNotBlank() -> {
                        Text(
                            text = stringResource(R.string.detail_copy_title_select_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Surface(
                            shape = AppShapes.Medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            SelectionContainer {
                                Text(
                                    text = activeTitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .verticalScroll(rememberScrollState())
                                        .padding(12.dp)
                                )
                            }
                        }
                    }
                    else -> {
                        Text(
                            text = stringResource(R.string.detail_copy_title_unavailable),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (fallbackTitle.isNotBlank()) {
                            Surface(
                                shape = AppShapes.Medium,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                SelectionContainer {
                                    Text(
                                        text = fallbackTitle,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .verticalScroll(rememberScrollState())
                                            .padding(12.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val copyCandidate = activeTitle.ifBlank { fallbackTitle }
            TextButton(
                enabled = !isLoading && copyCandidate.isNotBlank(),
                onClick = { onCopyAll(copyCandidate) }
            ) {
                Text(stringResource(R.string.detail_copy_all))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    )
}
