package com.av123.video.ui.screens.detail

import android.content.ComponentCallbacks2
import com.av123.video.ui.components.copyTextToClipboard
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import androidx.core.net.toUri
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
import androidx.compose.material3.DropdownMenuItem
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
import com.av123.video.data.source.StreamProtocol
import com.av123.video.data.source.TpdbProfile
import com.av123.video.data.source.VideoCodeNormalizer
import com.av123.video.data.tpdb.WesternTpdbAutoEnricher
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.AppDropdownMenu
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.components.CopyMorphIcon
import com.av123.video.ui.components.ErrorState
import com.av123.video.ui.components.FloatingGlassHeader
import com.av123.video.ui.components.GlassIconButton
import com.av123.video.ui.components.LoadingSkeleton
import com.av123.video.ui.components.LoadingState
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.appErrorText
import com.av123.video.ui.components.appOverlayTextShadow
import com.av123.video.ui.components.rememberCopyFeedbackState
import com.av123.video.ui.components.player.AbLoopState
import com.av123.video.ui.components.player.BufferNetworkCategory
import com.av123.video.ui.components.player.ExternalQualityOption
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
import com.av123.video.ui.util.rememberDownloadNotificationPermissionRequester
import com.av123.video.ui.util.rememberAppHaptics
import com.av123.video.ui.util.rememberIsExpandedScreen
import com.av123.video.ui.util.rememberRealLandscape
import com.av123.video.ui.util.rememberResumeTick
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

private const val NEXT_EPISODE_PREFETCH_LEAD_MS = 45_000L

/** 方向切换兜底：窗口迟迟没转过去时放弃过渡，避免卡在「顶栏已隐藏但仍内嵌」 */
private const val ROTATION_FALLBACK_MS = 2000L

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
    val siteCapabilities = remember(resolvedSiteId) {
        container.siteRegistry.capabilitiesFor(resolvedSiteId)
    }
    val siteWorkspace = remember(resolvedSiteId) {
        container.workspaceForSite(resolvedSiteId)
    }
    val isProgressiveMp4 = siteCapabilities.streamProtocol == StreamProtocol.PROGRESSIVE_MP4
    val storageKey = remember(resolvedSiteId, videoId) {
        MediaCache.storageKey(resolvedSiteId, videoId)
    }
    val detailViewModel: DetailViewModel = viewModel(key = "$resolvedSiteId|$videoId") {
        DetailViewModel(
            videoRepository = container.videoRepository,
            historyRepository = siteWorkspace.historyRepository,
            favoriteRepository = siteWorkspace.favoriteRepository,
            videoId = videoId,
            appContext = appContext,
            onDiskCacheCommitted = { container.offlineDownloadManager.notifyCacheChanged() },
            siteId = resolvedSiteId,
            manualCoverRepository = if (siteCapabilities.supportsCrossSite) container.manualCoverRepository else null,
            westernTpdbEnricher = container.westernTpdbEnricherForSite(resolvedSiteId),
            javTpdbEnricher = container.javTpdbEnricherForSite(resolvedSiteId),
            tpdbTokenProvider = { container.appSettingsState.value.settings.tpdbApiToken },
            guruTpdbAutoEnrichEnabledProvider = {
                container.appSettingsState.value.settings.guruTpdbAutoEnrichEnabled
            },
            offlineMp4SourceProvider = { key, epIdx ->
                container.mp4DownloadManager.getCompletedPlaybackSource(key, epIdx)
            },
            offlineMp4SnapshotProvider = { key ->
                container.mp4DownloadManager.getAnyCompletedEntry(key)?.let { entry ->
                    entry.episodeIndex to entry.toVideoSnapshot()
                }
            },
            defaultVideoQualityProvider = {
                container.appSettingsState.value.settings.defaultVideoQuality
            }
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
    val creatorGenders by detailViewModel.creatorGenders.collectAsStateWithLifecycle()
    val creatorBirthdays by detailViewModel.creatorBirthdays.collectAsStateWithLifecycle()
    val resumeTick = rememberResumeTick()
    LaunchedEffect(resumeTick) {
        if (resumeTick > 0) {
            detailViewModel.refreshLocalCreatorBirthdays()
        }
    }
    val video by detailViewModel.video.collectAsStateWithLifecycle()
    val canRestoreManualCover by detailViewModel.canRestoreManualCover.collectAsStateWithLifecycle()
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
    // 清晰度切换入口（MP4 直链站点如 Guru）：保留当前播放进度切换清晰度源
    val requestQualitySwitch: (Int) -> Unit = { index ->
        detailViewModel.selectQuality(index) {
            playerViewModel.reportCurrentProgress()
        }
    }
    // 详情页相关推荐（无头 WebView 渲染后解析，空列表时整区隐藏）
    val relatedVideos by detailViewModel.related.collectAsStateWithLifecycle()
    val relatedLoading by detailViewModel.relatedLoading.collectAsStateWithLifecycle()
    val relatedLoadingMore by detailViewModel.relatedLoadingMore.collectAsStateWithLifecycle()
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
    val mp4Tasks by container.mp4DownloadManager.tasks.collectAsStateWithLifecycle()
    val cacheRevision by container.offlineDownloadManager.revision.collectAsStateWithLifecycle()
    val progressRevision by container.offlineDownloadManager.progressRevision.collectAsStateWithLifecycle()
    val episodeTaskKey = OfflineDownloadManager.taskKey(storageKey, selectedEpisodeIndex)
    val currentEpisodeTask = if (isProgressiveMp4) {
        mp4Tasks[episodeTaskKey]
    } else {
        offlineTasks[episodeTaskKey]
    }
    val activeEpisodeProgressRevision =
        if (currentEpisodeTask?.status == OfflineDownloadStatus.DOWNLOADING) progressRevision else 0L
    var episodeCoverage by remember(storageKey, selectedEpisodeIndex) {
        mutableStateOf(EpisodeCoverageInfo())
    }
    var isCachePinned by remember(storageKey, selectedEpisodeIndex) {
        mutableStateOf(false)
    }
    var localCoverageRefreshTick by remember(storageKey, selectedEpisodeIndex) {
        mutableLongStateOf(0L)
    }
    LaunchedEffect(
        storageKey,
        selectedEpisodeIndex,
        cacheRevision,
        activeEpisodeProgressRevision,
        localCoverageRefreshTick,
        playback,
        isProgressiveMp4,
        currentEpisodeTask?.status,
        currentEpisodeTask?.bytesDownloaded,
        currentEpisodeTask?.totalBytes
    ) {
        if (isProgressiveMp4) {
            val doneTask = currentEpisodeTask?.takeIf { it.status == OfflineDownloadStatus.COMPLETED }
            if (doneTask != null) {
                episodeCoverage = EpisodeCoverageInfo(
                    totalSegments = 1,
                    cachedSegments = 1,
                    isPinned = true,
                    cachedBytes = doneTask.totalBytes.coerceAtLeast(doneTask.bytesDownloaded)
                )
                isCachePinned = true
            } else {
                episodeCoverage = EpisodeCoverageInfo()
                isCachePinned = false
            }
        } else {
            val coverage = withContext(Dispatchers.IO) {
                MediaCache.getEpisodeCoverage(appContext, storageKey, selectedEpisodeIndex)
            }
            episodeCoverage = coverage
            isCachePinned = coverage.isPinned
        }
    }
    var abLoopState by remember(storageKey, selectedEpisodeIndex) { mutableStateOf(AbLoopState()) }
    LaunchedEffect(storageKey, selectedEpisodeIndex, playbackStarted, playback) {
        if (!playbackStarted || playback == null) return@LaunchedEffect
        // 独立按 1.5s 轮询当前播放剧集的磁盘缓存覆盖率：
        // 不再依赖每 5s 且仅播放中才触发的 onPlaybackProgress，暂停缓冲中也能实时看到进度条分段增长。
        while (true) {
            delay(1_500L)
            localCoverageRefreshTick += 1L
        }
    }
    LaunchedEffect(playback, selectedEpisodeIndex, video?.id, storageKey, isProgressiveMp4) {
        if (isProgressiveMp4) return@LaunchedEffect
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
    LaunchedEffect(playback, playbackStarted, startPositionMs, selectedEpisodeIndex, video?.id, storageKey, isProgressiveMp4) {
        if (isProgressiveMp4) return@LaunchedEffect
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
    LaunchedEffect(nextEpisodePrefetchTarget, playbackStarted, appSettings.autoPlayNext, isProgressiveMp4) {
        if (isProgressiveMp4) return@LaunchedEffect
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
        val pageHazeState = rememberHazeState()
        val scope = rememberCoroutineScope()
        val resources = LocalResources.current
        val browserContext = LocalContext.current
        LaunchedEffect(detailViewModel, resources) {
            detailViewModel.coverActionFeedback.collect { feedback ->
                val messageRes = when (feedback) {
                    CoverActionFeedback.REPLACING -> R.string.detail_cover_replacing
                    CoverActionFeedback.REPLACED -> R.string.detail_cover_replaced
                    CoverActionFeedback.FALLBACK_LTX -> R.string.detail_cover_fallback_ltx
                    CoverActionFeedback.REPLACE_FAILED -> R.string.detail_cover_replace_failed
                    CoverActionFeedback.RESTORED -> R.string.detail_cover_restored
                    CoverActionFeedback.RESTORE_FAILED -> R.string.detail_cover_restore_failed
                }
                val tone = when (feedback) {
                    CoverActionFeedback.REPLACED, CoverActionFeedback.RESTORED -> SnackbarTone.Success
                    CoverActionFeedback.REPLACE_FAILED, CoverActionFeedback.RESTORE_FAILED -> SnackbarTone.Error
                    else -> SnackbarTone.Neutral
                }
                snackbarHostState.showAppSnackbar(
                    message = resources.getString(messageRes),
                    tone = tone
                )
            }
        }
        val openInBrowser: (String) -> Unit = { url ->
            runCatching {
                browserContext.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
            }.onFailure {
                scope.launch {
                    snackbarHostState.showAppSnackbar(
                        resources.getString(R.string.detail_open_browser_failed)
                    )
                }
            }
        }
        // 收藏分组弹层：详情页收藏按钮点开，可就地选择收藏夹或取消收藏
        var showFavoritePicker by remember(storageKey) { mutableStateOf(false) }
        var showOfflineSheet by remember(storageKey) { mutableStateOf(false) }
        var showCopyTitleDialog by remember(storageKey) { mutableStateOf(false) }
        var switchingVersion by remember(storageKey) { mutableStateOf(false) }
        var pendingCellularDownload by remember(storageKey) {
            mutableStateOf<Triple<OfflineDownloadMode, Long?, Long?>?>(null)
        }
        var pendingCellularEpisodes by remember(storageKey) {
            mutableStateOf<List<Int>?>(null)
        }
        var multiEpisodeCoverages by remember(storageKey) {
            mutableStateOf<Map<Int, EpisodeCoverageInfo>>(emptyMap())
        }

        val siteBaseUrl = remember(resolvedSiteId) {
            container.siteRegistry.siteConfig(resolvedSiteId).baseUrl
        }
        val detailPageUrl = remember(video, siteBaseUrl) {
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
        val favoriteRemovedText = stringResource(R.string.detail_favorite_removed)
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
                val deleted = if (isProgressiveMp4) {
                    withContext(Dispatchers.IO) {
                        container.mp4DownloadManager.deleteDownload(storageKey, selectedEpisodeIndex)
                    }
                } else {
                    container.cacheManager.clearMediaVideo(
                        videoId = storageKey,
                        episodeIndex = selectedEpisodeIndex
                    )
                }
                if (deleted) {
                    if (!isProgressiveMp4) {
                        container.offlineDownloadManager.removeTask(storageKey, selectedEpisodeIndex)
                    }
                    isCachePinned = false
                    episodeCoverage = if (isProgressiveMp4) {
                        EpisodeCoverageInfo()
                    } else {
                        withContext(Dispatchers.IO) {
                            MediaCache.getEpisodeCoverage(appContext, storageKey, selectedEpisodeIndex)
                        }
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

        val requestNotificationPermissionOnce = rememberDownloadNotificationPermissionRequester()
        val startOfflineDownloadConfirmed: (OfflineDownloadMode, Long?, Long?) -> Unit =
            { mode, rangeStartMs, rangeEndMs ->
                val currentVideo = video
                val source = playback
                if (currentVideo != null) {
                    requestNotificationPermissionOnce()
                    if (isProgressiveMp4) {
                        val effectiveThreads = if (appSettings.mp4MultiThreadEnabled) {
                            appSettings.mp4MultiThreadCount
                        } else {
                            1
                        }
                        val resumed = currentEpisodeTask != null &&
                            currentEpisodeTask.status != OfflineDownloadStatus.COMPLETED &&
                            container.mp4DownloadManager.resumeDownload(
                                storageKey = storageKey,
                                episodeIndex = selectedEpisodeIndex,
                                fallbackSource = source,
                                threadCount = effectiveThreads
                            )
                        if (!resumed) {
                            container.mp4DownloadManager.startDownload(
                                video = currentVideo,
                                episodeIndex = selectedEpisodeIndex,
                                source = source,
                                threadCount = effectiveThreads
                            )
                        }
                        detailViewModel.markDiskCacheCommitted()
                    } else if (source != null) {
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
        val copiedText = stringResource(R.string.player_url_copied)
        val onCopyValue: (String) -> Unit = { value ->
            if (value.isNotBlank()) {
                haptics.tick()
                copyTextToClipboard(appContext, value)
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
            val codeCopyState = rememberCopyFeedbackState(resetKey = standardCodeToCopy)
            FloatingGlassHeader(
                hazeState = null,
                barHeight = detailTextMetrics.topBarHeightDp.dp,
                overflowHeight = 0.dp,
                tintColor = MaterialTheme.colorScheme.background,
                showBlurBackdrop = false,
                navigationIcon = {
                    GlassIconButton(
                        onClick = {
                            haptics.tick()
                            onBack()
                        },
                        hazeState = null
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
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .clip(AppShapes.Small)
                            .then(
                                if (standardCodeToCopy.isNotBlank()) {
                                    Modifier.combinedClickable(
                                        onClick = {},
                                        onLongClick = {
                                            haptics.tick()
                                            copyTextToClipboard(appContext, standardCodeToCopy)
                                            codeCopyState.markCopied()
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
                        if (standardCodeToCopy.isNotBlank()) {
                            CopyMorphIcon(
                                copied = codeCopyState.copied,
                                size = 16.dp,
                                tint = if (codeCopyState.copied) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                                },
                                contentDescription = null
                            )
                        }
                    }
                },
                actions = {
                    var menuExpanded by remember(video?.siteId, video?.id) { mutableStateOf(false) }
                    Box {
                        GlassIconButton(
                            onClick = {
                                haptics.tick()
                                menuExpanded = true
                            },
                            hazeState = null
                        ) {
                            Icon(
                                imageVector = AppIcons.MoreVert,
                                contentDescription = stringResource(R.string.detail_more_actions)
                            )
                        }
                        AppDropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            detailPageUrl?.let { url ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(R.string.detail_menu_open_in_browser),
                                            style = MaterialTheme.typography.labelLarge.copy(
                                                shadow = appOverlayTextShadow()
                                            )
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        haptics.tick()
                                        openInBrowser(url)
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        stringResource(
                                            if (canRestoreManualCover) R.string.detail_menu_restore_cover
                                            else R.string.detail_menu_replace_cover
                                        ),
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            shadow = appOverlayTextShadow()
                                        )
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    haptics.tick()
                                    detailViewModel.toggleManualCover()
                                }
                            )
                        }
                    }
                }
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
                // 详情页没有底栏，Scaffold 不会为提示让出手势条；
                // 采样内容层兄弟节点 pageHazeState，呈现统一液态玻璃提示胶囊
                AppSnackbarHost(
                    snackbarHostState,
                    modifier = Modifier.navigationBarsPadding(),
                    hazeState = pageHazeState
                )
            },
            contentWindowInsets = WindowInsets(0, 0, 0, 0)
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(state = pageHazeState, zIndex = 0f)
            ) {
            val currentVideo = video
            when {
                // 有数据（含首页缓存条目）就立即渲染内容：封面/标题先出来，
                // 详情字段在网络请求返回后同位置补全，避免整屏骨架/黑屏等待
                currentVideo != null -> Box(
                    modifier = Modifier
                        .padding(padding)
                        .fillMaxSize()
                ) {
                    val actressAvatarUrls = remember(currentVideo.infoRows, creatorGenders, siteCapabilities.tpdbProfile) {
                        if (siteCapabilities.tpdbProfile == TpdbProfile.WESTERN) {
                            WesternTpdbAutoEnricher.extractConfirmedNonMaleAvatarUrls(
                                video = currentVideo,
                                gendersByPath = creatorGenders
                            )
                        } else {
                            extractVideoActressAvatarUrls(currentVideo)
                        }
                    }
                    val externalQualityOptions = remember(isProgressiveMp4, currentVideo.episodes) {
                        if (isProgressiveMp4 && currentVideo.episodes.size > 1) {
                            currentVideo.episodes.mapIndexed { idx, ep ->
                                ExternalQualityOption(
                                    index = idx,
                                    label = ep.name.ifBlank { "${idx + 1}" }
                                )
                            }
                        } else {
                            emptyList()
                        }
                    }
                    val playerUiConfig = remember(
                        appSettings,
                        episodeCoverage.slots,
                        isCachePinned,
                        actressAvatarUrls,
                        isProgressiveMp4,
                        externalQualityOptions,
                        selectedEpisodeIndex
                    ) {
                        PlayerUiConfig(
                            pipEnabled = appSettings.pipEnabled,
                            autoPlayNext = appSettings.autoPlayNext,
                            flipToExitEnabled = appSettings.flipToExitEnabled,
                            showBufferHealth = appSettings.showBufferHealth,
                            showNetworkSpeed = appSettings.showNetworkSpeed,
                            showFullscreenNetworkSpeed = appSettings.showFullscreenNetworkSpeed,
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
                            memoryOnlySegmentCache = appSettings.memoryOnlySegmentCache,
                            useMediaCache = !isProgressiveMp4,
                            useMp4RangeCache = isProgressiveMp4,
                            externalQualityOptions = externalQualityOptions,
                            selectedExternalQualityIndex = selectedEpisodeIndex
                        )
                    }
                    val playerUiCallbacks = PlayerUiCallbacks(
                        onFullscreenChange = requestFullscreen,
                        onPlaybackReady = detailViewModel::onPlaybackReady,
                        onPlaybackError = detailViewModel::onPlaybackError,
                        onPlaybackErrorDetail = detailViewModel::onPlaybackError,
                        onReResolve = { detailViewModel.retryResolve() },
                        onSelectEpisode = requestEpisodeSwitch,
                        onExternalQualitySelected = requestQualitySwitch,
                        playbackEpoch = playbackEpoch,
                        onPlaybackProgress = { episodeIndex, positionMs, durationMs, epoch ->
                            if (detailViewModel.savePlaybackProgress(
                                    episodeIndex,
                                    positionMs,
                                    durationMs,
                                    epoch
                                )
                            ) {
                                if (!isProgressiveMp4 &&
                                    appSettings.autoPlayNext &&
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
                            // 自动连播（可在"我的-播放设置"关闭）：仅针对多集影片，MP4 清晰度档位绝不当作下一集连播
                            val nextIndex = selectedEpisodeIndex + 1
                            if (!isProgressiveMp4 &&
                                appSettings.autoPlayNext &&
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
                        onShowNetworkSpeedChange = { enabled ->
                            scope.launch { container.settingsStore.setShowNetworkSpeed(enabled) }
                        },
                        onShowFullscreenNetworkSpeedChange = { enabled ->
                            scope.launch { container.settingsStore.setShowFullscreenNetworkSpeed(enabled) }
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
                        video = currentVideo,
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
                                currentVideo.siteId.ifBlank { resolvedSiteId },
                                chip.japaneseName.ifBlank { chip.text },
                                chip.path
                            )
                        },
                        onCopyValue = onCopyValue,
                        onTitleLongClick = { showCopyTitleDialog = true },
                        relatedVideos = relatedVideos,
                        relatedLoading = relatedLoading,
                        relatedLoadingMore = relatedLoadingMore,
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
                        onOpenOfflineSheet = { showOfflineSheet = true },
                        supportsOfflineDownload = siteCapabilities.supportsOfflineDownload,
                        onOfflineNotSupported = {
                            scope.launch {
                                snackbarHostState.showAppSnackbar(
                                    resources.getString(R.string.detail_offline_not_supported)
                                )
                            }
                        },
                        onCreatorRowInteractingChange = detailViewModel::setCreatorRowInteracting,
                        groupCreatorsByGender = siteCapabilities.tpdbProfile == TpdbProfile.WESTERN,
                        creatorGenders = creatorGenders,
                        creatorBirthdays = creatorBirthdays,
                        showEpisodeSelector = !isProgressiveMp4,
                        supportsPinCache = !isProgressiveMp4
                    )
                    if (!isProgressiveMp4 &&
                        !isLoading &&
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
                            val episodeTargetUrl = currentVideo.episodes
                                .getOrNull(selectedEpisodeIndex)
                                ?.url
                                ?.takeIf { selectedEpisodeIndex > 0 }
                            M3U8CaptureWebView(
                                video = currentVideo,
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
                    if (!isProgressiveMp4 &&
                        relatedLoading &&
                        currentVideo.sourcePageUrl.isNotBlank() &&
                        (playback != null || resolveFailed)
                    ) {
                        RelatedExtractWebView(
                            pageUrl = currentVideo.sourcePageUrl,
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
        }

        if (showFavoritePicker) {
            FavoritePickerSheet(
                groups = favoriteGroups,
                initialGroupIds = favoriteGroupIds,
                isFavorite = isFavorite,
                createGroup = { detailViewModel.createFavoriteGroup(it) },
                onApplyGroups = { groupIds ->
                    detailViewModel.favoriteWithGroups(groupIds)
                },
                onRemoveFavorite = {
                    showFavoritePicker = false
                    detailViewModel.removeFavorite()
                    scope.launch {
                        snackbarHostState.showAppSnackbar(
                            message = favoriteRemovedText,
                            tone = SnackbarTone.Removal
                        )
                    }
                },
                onDismiss = { changed, finalGroupIds ->
                    val wasFavorite = isFavorite
                    showFavoritePicker = false
                    if (changed) {
                        val singleGroupName = finalGroupIds.singleOrNull()?.let { id ->
                            favoriteGroups.firstOrNull { it.id == id }?.name
                        }
                        scope.launch {
                            snackbarHostState.showAppSnackbar(
                                message = when {
                                    singleGroupName != null ->
                                        resources.getString(R.string.detail_favorited_to, singleGroupName)
                                    finalGroupIds.size > 1 ->
                                        resources.getString(R.string.detail_favorited_to_multi, finalGroupIds.size)
                                    wasFavorite ->
                                        resources.getString(R.string.detail_moved_to_ungrouped)
                                    else ->
                                        resources.getString(R.string.detail_added_to_ungrouped)
                                },
                                tone = SnackbarTone.Success
                            )
                        }
                    }
                }
            )
        }

        val startEpisodesDownloadConfirmed: (List<Int>) -> Unit = { indices ->
            val currentVideo = video
            if (currentVideo != null && indices.isNotEmpty()) {
                requestNotificationPermissionOnce()
                scope.launch {
                    var unresolvedCount = 0
                    var startedCount = 0
                    indices.forEach { idx ->
                        val source = when {
                            idx == selectedEpisodeIndex && playback != null -> playback
                            else -> withContext(Dispatchers.IO) {
                                container.videoRepository.getCachedPlayback(
                                    currentVideo.id,
                                    idx,
                                    currentVideo.siteId
                                ) ?: MediaCache.getOfflinePlaybackSource(
                                    appContext,
                                    storageKey,
                                    idx
                                ) ?: container.videoRepository.resolveDirectPlayback(
                                    currentVideo,
                                    idx
                                )
                            }
                        }
                        if (source != null) {
                            container.offlineDownloadManager.startDownload(
                                video = currentVideo,
                                episodeIndex = idx,
                                source = source,
                                mode = OfflineDownloadMode.FULL_EPISODE
                            )
                            startedCount++
                            if (idx == selectedEpisodeIndex) isCachePinned = true
                        } else {
                            unresolvedCount++
                        }
                    }
                    if (startedCount > 0) {
                        detailViewModel.markDiskCacheCommitted()
                    }
                    if (unresolvedCount > 0) {
                        snackbarHostState.showAppSnackbar(
                            message = resources.getString(
                                R.string.detail_offline_episodes_need_switch,
                                unresolvedCount
                            )
                        )
                    }
                }
            }
        }

        val requestStartEpisodesDownload: (List<Int>) -> Unit = { indices ->
            if (appSettings.wifiOnlyOfflineDownload &&
                readBufferNetworkCategory(appContext) != BufferNetworkCategory.WIFI
            ) {
                pendingCellularEpisodes = indices
            } else {
                startEpisodesDownloadConfirmed(indices)
            }
        }

        val offlineSheetVideo = video
        if (showOfflineSheet && offlineSheetVideo != null) {
            val isMultiEpisodeHls = !isProgressiveMp4 && offlineSheetVideo.episodes.size > 1
            val anyEpDownloading = isMultiEpisodeHls && offlineSheetVideo.episodes.indices.any { idx ->
                offlineTasks[OfflineDownloadManager.taskKey(storageKey, idx)]?.status ==
                    OfflineDownloadStatus.DOWNLOADING
            }
            val multiRefreshKey = if (anyEpDownloading) progressRevision else 0L
            LaunchedEffect(
                isMultiEpisodeHls,
                storageKey,
                cacheRevision,
                multiRefreshKey,
                offlineSheetVideo.episodes.size
            ) {
                if (isMultiEpisodeHls) {
                    val map = withContext(Dispatchers.IO) {
                        offlineSheetVideo.episodes.indices.associateWith { idx ->
                            MediaCache.getEpisodeCoverage(appContext, storageKey, idx)
                        }
                    }
                    multiEpisodeCoverages = map
                } else {
                    multiEpisodeCoverages = emptyMap()
                }
            }
            val episodeRows = if (isMultiEpisodeHls) {
                offlineSheetVideo.episodes.mapIndexed { idx, ep ->
                    val cov = multiEpisodeCoverages[idx]
                        ?: if (idx == selectedEpisodeIndex) episodeCoverage else EpisodeCoverageInfo()
                    val epTask = offlineTasks[OfflineDownloadManager.taskKey(storageKey, idx)]
                    OfflineEpisodeRowState(
                        index = idx,
                        label = ep.name.ifBlank {
                            stringResource(R.string.history_episode_badge, idx + 1)
                        },
                        coverage = cov,
                        task = epTask,
                        isPinned = cov.isPinned
                    )
                }
            } else {
                emptyList()
            }

            OfflineCacheSheet(
                video = offlineSheetVideo,
                selectedEpisodeIndex = selectedEpisodeIndex,
                coverage = episodeCoverage,
                isPinned = isCachePinned,
                hasPlaybackSource = playback != null,
                offlineTask = currentEpisodeTask,
                abLoopState = abLoopState,
                onDismiss = { showOfflineSheet = false },
                onSelectEpisode = { idx ->
                    if (isProgressiveMp4) requestQualitySwitch(idx)
                    else requestEpisodeSwitch(idx)
                },
                onTogglePinWatched = onTogglePinCache,
                onStartDownload = requestStartOfflineDownload,
                onPauseTask = {
                    if (isProgressiveMp4) {
                        container.mp4DownloadManager.pauseDownload(storageKey, selectedEpisodeIndex)
                    } else {
                        container.offlineDownloadManager.pauseDownload(storageKey, selectedEpisodeIndex)
                    }
                },
                onResumeTask = requestStartOfflineDownload,
                onCancelTask = {
                    if (isProgressiveMp4) {
                        container.mp4DownloadManager.cancelDownload(storageKey, selectedEpisodeIndex)
                    } else {
                        container.offlineDownloadManager.cancelDownload(storageKey, selectedEpisodeIndex)
                    }
                },
                onDeleteEpisodeCache = onDeleteEpisodeCache,
                onOpenDownloads = onOpenDownloads,
                isProgressiveMp4 = isProgressiveMp4,
                mp4MultiThreadEnabled = appSettings.mp4MultiThreadEnabled,
                mp4MultiThreadCount = appSettings.mp4MultiThreadCount,
                onMp4MultiThreadEnabledChange = { container.setMp4MultiThreadEnabled(it) },
                onMp4MultiThreadCountChange = { container.setMp4MultiThreadCount(it) },
                episodeRows = episodeRows,
                onStartEpisodesDownload = requestStartEpisodesDownload,
                onPauseEpisodeTask = { idx ->
                    container.offlineDownloadManager.pauseDownload(storageKey, idx)
                },
                onResumeEpisodeTask = { idx ->
                    requestNotificationPermissionOnce()
                    val resumed = container.offlineDownloadManager.resumeDownload(storageKey, idx)
                    if (!resumed) {
                        requestStartEpisodesDownload(listOf(idx))
                    }
                },
                onCancelEpisodeTask = { idx ->
                    container.offlineDownloadManager.cancelDownload(storageKey, idx)
                },
                onDeleteSpecificEpisodeCache = { idx ->
                    scope.launch {
                        val deleted = container.cacheManager.clearMediaVideo(
                            videoId = storageKey,
                            episodeIndex = idx
                        )
                        if (deleted) {
                            container.offlineDownloadManager.removeTask(storageKey, idx)
                            if (idx == selectedEpisodeIndex) {
                                isCachePinned = false
                                episodeCoverage = withContext(Dispatchers.IO) {
                                    MediaCache.getEpisodeCoverage(appContext, storageKey, idx)
                                }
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
            )
        }

        val currentVideo = video
        if (showCopyTitleDialog && currentVideo != null) {
            DetailCopyTitleDialog(
                video = currentVideo,
                loadingLocale = localeTitleLoading,
                failedLocales = localeTitleFailed,
                supportsMultilingualTitle = siteCapabilities.supportsMultilingualTitle,
                onRequestLocaleTitle = detailViewModel::ensureLocaleTitle,
                onCopyAll = { textToCopy ->
                    if (textToCopy.isNotBlank()) {
                        copyTextToClipboard(appContext, textToCopy)
                    }
                },
                onDismiss = { showCopyTitleDialog = false }
            )
        }

        val pendingEpisodes = pendingCellularEpisodes
        if (!pendingEpisodes.isNullOrEmpty()) {
            AppAlertDialog(
                onDismissRequest = { pendingCellularEpisodes = null },
                title = { Text(stringResource(R.string.detail_offline_wifi_warn_title)) },
                text = { Text(stringResource(R.string.detail_offline_wifi_warn_body)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingCellularEpisodes = null
                            startEpisodesDownloadConfirmed(pendingEpisodes)
                        }
                    ) {
                        Text(stringResource(R.string.detail_offline_wifi_warn_confirm))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingCellularEpisodes = null }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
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

@Composable
internal fun FullscreenBackFallback(
    isFullscreen: Boolean,
    onExitFullscreen: () -> Unit
) {
    BackHandler(enabled = isFullscreen, onBack = onExitFullscreen)
}
