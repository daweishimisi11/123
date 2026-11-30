package com.av123.video.ui.screens.detail

import com.av123.video.ui.icons.AppIcons

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import coil.compose.AsyncImage
import com.av123.video.LocalAppContainer
import com.av123.video.data.playback.EpisodeCoverageInfo
import com.av123.video.data.playback.MediaCache
import com.av123.video.data.playback.MediaCacheVideoMeta
import com.av123.video.data.playback.OfflineDownloadManager
import com.av123.video.data.playback.OfflineDownloadMode
import com.av123.video.data.playback.OfflineDownloadTask
import com.av123.video.data.playback.SegmentCacheState
import com.av123.video.data.prefs.VideoBackBufferSize
import com.av123.video.ui.components.player.AbLoopState
import com.av123.video.ui.components.player.BufferNetworkCategory
import com.av123.video.ui.components.player.VideoPlayer
import com.av123.video.ui.components.player.readBufferNetworkCategory
import com.av123.video.R
import com.av123.video.data.model.Episode
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.model.VideoVersionLink
import com.av123.video.data.prefs.SeekGestureSensitivity
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.components.ErrorState
import com.av123.video.ui.components.LoadingSkeleton
import com.av123.video.ui.components.LoadingState
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.VideoGridCard
import com.av123.video.ui.components.appErrorText
import com.av123.video.ui.components.rememberTogglePopScale
import com.av123.video.ui.components.shimmerPlaceholder
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.rememberAppHaptics
import androidx.compose.ui.platform.LocalResources
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

private const val NEXT_EPISODE_PREFETCH_LEAD_MS = 45_000L

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    videoId: String,
    onBack: () -> Unit,
    onChannelClick: (title: String, path: String) -> Unit,
    /** 点击相关推荐卡片：紧凑态由导航层 push 新详情，展开态（平板/折叠屏）交右栏 */
    onVideoClick: (String) -> Unit = {},
    /** 展开态（双栏）：右栏详情用关闭语义（X）而非返回箭头 */
    paneCloseButton: Boolean = false,
    /** 全屏状态上抛：双栏外壳据此隐藏左栏/底栏让右栏铺满；紧凑态为 null */
    onFullscreenStateChange: ((Boolean) -> Unit)? = null,
    /** 从存储空间等入口直达播放：解析就绪后自动开始播放 */
    autoPlay: Boolean = false
) {
    val container = LocalAppContainer.current
    val appContext = LocalContext.current.applicationContext
    val detailViewModel: DetailViewModel = viewModel(key = videoId) {
        DetailViewModel(
            videoRepository = container.videoRepository,
            historyRepository = container.historyRepository,
            favoriteRepository = container.favoriteRepository,
            videoId = videoId,
            appContext = appContext,
            onDiskCacheCommitted = { container.offlineDownloadManager.notifyCacheChanged() }
        )
    }
    val video by detailViewModel.video.collectAsStateWithLifecycle()
    val isLoading by detailViewModel.isLoading.collectAsStateWithLifecycle()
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
    // 拦截 WebView 代次：重试时 +1，驱动隐藏 WebView 销毁重建
    val captureEpoch by detailViewModel.captureEpoch.collectAsStateWithLifecycle()
    // 上次播放位置：起播后续播
    val resumePositionMs by detailViewModel.resumePositionMs.collectAsStateWithLifecycle()
    // 当前选中的选集下标：驱动芯片高亮与抓流目标页切换
    val selectedEpisodeIndex by detailViewModel.selectedEpisodeIndex.collectAsStateWithLifecycle()
    // 详情页相关推荐（无头 WebView 渲染后解析，空列表时整区隐藏）
    val relatedVideos by detailViewModel.related.collectAsStateWithLifecycle()
    val relatedLoading by detailViewModel.relatedLoading.collectAsStateWithLifecycle()
    val canLoadMoreRelated by detailViewModel.canLoadMoreRelated
        .collectAsStateWithLifecycle()
    // 画中画开关：控制全屏回桌面时是否自动进入小窗
    val appSettingsState by container.appSettingsState.collectAsStateWithLifecycle()
    val appSettings = appSettingsState.settings
    // 用户点击播放后才交给播放器播放，不自动播放；解析期间点击或 autoPlay 入口则排队待流就绪后自动起播
    var playbackStarted by remember(videoId) { mutableStateOf(false) }
    var playPending by remember(videoId) { mutableStateOf(autoPlay) }
    LaunchedEffect(playback, playPending) {
        if (playback != null && playPending) {
            playbackStarted = true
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
    var episodeCoverage by remember(videoId, selectedEpisodeIndex) {
        mutableStateOf(MediaCache.getEpisodeCoverage(appContext, videoId, selectedEpisodeIndex))
    }
    var isCachePinned by remember(videoId, selectedEpisodeIndex) {
        mutableStateOf(MediaCache.isEpisodePinned(appContext, videoId, selectedEpisodeIndex))
    }
    LaunchedEffect(videoId, selectedEpisodeIndex, cacheRevision, playback) {
        episodeCoverage = MediaCache.getEpisodeCoverage(appContext, videoId, selectedEpisodeIndex)
        isCachePinned = MediaCache.isEpisodePinned(appContext, videoId, selectedEpisodeIndex)
    }
    val currentEpisodeTask = offlineTasks[
        OfflineDownloadManager.taskKey(videoId, selectedEpisodeIndex)
    ]
    var abLoopState by remember(videoId, selectedEpisodeIndex) { mutableStateOf(AbLoopState()) }
    var lastCoverageRefreshMs by remember(videoId, selectedEpisodeIndex) { mutableLongStateOf(0L) }
    // 清单快照单独解析：
    // - 若尚未跨过真实播放门槛，仅写入内存临时池（零磁盘写入、不入存储页列表）；
    // - 若已解锁闪存，则持久化快照确保每部已缓存影片都能生成分片覆盖率条。
    LaunchedEffect(playback, selectedEpisodeIndex, video?.id) {
        val source = playback ?: return@LaunchedEffect
        val currentVideo = video
        val meta = MediaCacheVideoMeta(
            videoId = videoId,
            episodeIndex = selectedEpisodeIndex,
            title = currentVideo?.title.orEmpty(),
            code = currentVideo?.code.orEmpty(),
            coverUrl = currentVideo?.coverUrl.orEmpty()
        )
        if (MediaCache.isVideoDiskCacheUnlocked(appContext, videoId)) {
            if (!MediaCache.hasManifestSnapshot(appContext, videoId, selectedEpisodeIndex)) {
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
    // 播放地址就绪但用户尚未点击播放前，预加载起播位置对应的开头分片；
    // 未达落盘门槛时只进内存临时池；一旦开始播放协程自动取消，让 ExoPlayer 主链路直接接管。
    LaunchedEffect(playback, playbackStarted, resumePositionMs, selectedEpisodeIndex, video?.id) {
        val source = playback ?: return@LaunchedEffect
        if (playbackStarted) return@LaunchedEffect
        val currentVideo = video
        MediaCache.prefetchHls(
            context = appContext,
            url = source.url,
            headers = source.headers,
            startPositionMs = resumePositionMs,
            videoMeta = MediaCacheVideoMeta(
                videoId = videoId,
                episodeIndex = selectedEpisodeIndex,
                title = currentVideo?.title.orEmpty(),
                code = currentVideo?.code.orEmpty(),
                coverUrl = currentVideo?.coverUrl.orEmpty()
            )
        )
        if (MediaCache.isVideoDiskCacheUnlocked(appContext, videoId)) {
            container.offlineDownloadManager.notifyCacheChanged()
        }
    }
    var nextEpisodePrefetchTarget by remember(videoId) { mutableStateOf<Int?>(null) }
    LaunchedEffect(selectedEpisodeIndex) {
        nextEpisodePrefetchTarget = null
    }
    LaunchedEffect(nextEpisodePrefetchTarget, playbackStarted, appSettings.autoPlayNext) {
        val nextIdx = nextEpisodePrefetchTarget ?: return@LaunchedEffect
        if (!playbackStarted || !appSettings.autoPlayNext) return@LaunchedEffect
        val nextSource = container.videoRepository.getCachedPlayback(videoId, nextIdx)
            ?: return@LaunchedEffect
        if (readBufferNetworkCategory(appContext) != BufferNetworkCategory.WIFI) return@LaunchedEffect
        val currentVideo = video
        MediaCache.prefetchHls(
            context = appContext,
            url = nextSource.url,
            headers = nextSource.headers,
            startPositionMs = 0L,
            videoMeta = MediaCacheVideoMeta(
                videoId = videoId,
                episodeIndex = nextIdx,
                title = currentVideo?.title.orEmpty(),
                code = currentVideo?.code.orEmpty(),
                coverUrl = currentVideo?.coverUrl.orEmpty()
            )
        )
    }
    val haptics = rememberAppHaptics()
    // 全屏状态：播放器组件内部同步系统栏与 Activity 方向
    var isFullscreen by remember(videoId) { mutableStateOf(false) }

    // 切集或重新抓流时 VideoPlayer 会短暂卸载，在详情页外层兜底全屏返回键，
    // 防止返回事件直接穿透到导航栈退出整个详情页
    FullscreenBackFallback(
        isFullscreen = isFullscreen,
        onExitFullscreen = { isFullscreen = false }
    )

    // 双栏外壳需要跟随全屏隐藏左栏/底栏：每次全屏态变化（含切集重建）都上抛
    LaunchedEffect(isFullscreen, onFullscreenStateChange) {
        onFullscreenStateChange?.invoke(isFullscreen)
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    // 收藏分组弹层：详情页收藏按钮点开，可就地选择收藏夹或取消收藏
    var showFavoritePicker by remember(videoId) { mutableStateOf(false) }
    var showOfflineSheet by remember(videoId) { mutableStateOf(false) }
    var pendingCellularDownload by remember(videoId) {
        mutableStateOf<Triple<OfflineDownloadMode, Long?, Long?>?>(null)
    }

    // 分享链接：优先列表解析到的完整地址，否则用站点根 + 详情相对路径兜底，
    // 两者都缺（异常缓存）时不显示分享按钮
    val shareUrl = remember(video, container.siteBaseUrl) {
        val v = video ?: return@remember null
        when {
            v.sourcePageUrl.isNotBlank() -> v.sourcePageUrl
            v.detailPath.isNotBlank() -> when {
                v.detailPath.startsWith("http") -> v.detailPath
                v.detailPath.startsWith("/") ->
                    container.siteBaseUrl.trimEnd('/') + v.detailPath
                else -> container.siteBaseUrl.trimEnd('/') + "/" + v.detailPath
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
                val ok = container.cacheManager.unpinMediaVideo(videoId, selectedEpisodeIndex)
                if (ok) {
                    isCachePinned = false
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
                val ok = container.cacheManager.pinMediaVideo(videoId, video, selectedEpisodeIndex)
                isCachePinned = MediaCache.isEpisodePinned(appContext, videoId, selectedEpisodeIndex)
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

    val configuration = LocalConfiguration.current
    val isPortrait = configuration.orientation == Configuration.ORIENTATION_PORTRAIT
    val detailTextMetrics = remember(configuration.screenWidthDp, isPortrait) {
        resolveDetailTextMetrics(configuration.screenWidthDp, isPortrait)
    }

    Scaffold(
        // 全屏时隐藏 TopAppBar。始终走同一个 Scaffold 分支：全屏切换只改播放区
        // 尺寸、不替换组合树，避免 AndroidView(PlayerView) 销毁重建产生黑帧
        topBar = {
            if (!isFullscreen) {
                TopAppBar(
                    expandedHeight = detailTextMetrics.topBarHeightDp.dp,
                    title = {
                        Text(
                            text = video?.detailHeaderTitle().orEmpty(),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = detailTextMetrics.headerCodeFontSp.sp,
                                lineHeight = detailTextMetrics.headerCodeLineHeightSp.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            maxLines = detailTextMetrics.headerMaxLines,
                            overflow = TextOverflow.Ellipsis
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
                DetailContent(
                    video = video!!,
                    playbackUrl = playback?.url.orEmpty(),
                    playbackHeaders = playback?.headers.orEmpty(),
                    playbackStarted = playbackStarted,
                    playPending = playPending,
                    resolveFailed = resolveFailed,
                    isFullscreen = isFullscreen,
                    isFavorite = isFavorite,
                    selectedEpisodeIndex = selectedEpisodeIndex,
                    onSelectEpisode = detailViewModel::selectEpisode,
                    onToggleFavorite = onToggleFavorite,
                    onFullscreenChange = { isFullscreen = it },
                    onPlay = {
                        when (resolveDetailPlayAction(playback != null, resolveFailed)) {
                            DetailPlayClickAction.START_NOW -> {
                                playPending = false
                                playbackStarted = true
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
                    onChipClick = { chip -> onChannelClick(chip.displayText(), chip.path) },
                    onCopyValue = onCopyValue,
                    relatedVideos = relatedVideos,
                    relatedLoading = relatedLoading,
                    canLoadMoreRelated = canLoadMoreRelated,
                    onLoadMoreRelated = detailViewModel::loadMoreRelated,
                    onVideoClick = onVideoClick,
                    onSwitchVersion = { version ->
                        container.videoRepository.rememberDetailPath(version.videoId, version.path)
                        onVideoClick(version.videoId)
                    },
                    onPlaybackReady = detailViewModel::onPlaybackReady,
                    onPlaybackError = detailViewModel::onPlaybackError,
                    startPositionMs = resumePositionMs,
                    onPlaybackProgress = { episodeIndex, positionMs, durationMs ->
                        detailViewModel.savePlaybackProgress(episodeIndex, positionMs, durationMs)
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
                    },
                    onPlayingElapsed = detailViewModel::onPlayingElapsed,
                    pipEnabled = appSettings.pipEnabled,
                    autoPlayNext = appSettings.autoPlayNext,
                    onAutoPlayNextChange = { enabled ->
                        scope.launch { container.settingsStore.setAutoPlayNext(enabled) }
                    },
                    flipToExitEnabled = appSettings.flipToExitEnabled,
                    onFlipToExitChange = { enabled ->
                        scope.launch { container.settingsStore.setFlipToExitEnabled(enabled) }
                    },
                    showBufferHealth = appSettings.showBufferHealth,
                    onShowBufferHealthChange = { enabled ->
                        scope.launch { container.settingsStore.setShowBufferHealth(enabled) }
                    },
                    wifiBufferSize = appSettings.wifiBufferSize,
                    onWifiBufferSizeChange = { size ->
                        scope.launch { container.settingsStore.setWifiBufferSize(size) }
                    },
                    cellularBufferSize = appSettings.cellularBufferSize,
                    onCellularBufferSizeChange = { size ->
                        scope.launch { container.settingsStore.setCellularBufferSize(size) }
                    },
                    backBufferSize = appSettings.backBufferSize,
                    onBackBufferSizeChange = { size ->
                        scope.launch { container.settingsStore.setBackBufferSize(size) }
                    },
                    seekGestureSensitivity = appSettings.seekGestureSensitivity,
                    showSpeedButton = appSettings.showSpeedButton,
                    onShowSpeedButtonChange = { enabled ->
                        scope.launch { container.settingsStore.setShowSpeedButton(enabled) }
                    },
                    showEpisodeButton = appSettings.showEpisodeButton,
                    onShowEpisodeButtonChange = { enabled ->
                        scope.launch { container.settingsStore.setShowEpisodeButton(enabled) }
                    },
                    showTrackButton = appSettings.showTrackButton,
                    onShowTrackButtonChange = { enabled ->
                        scope.launch { container.settingsStore.setShowTrackButton(enabled) }
                    },
                    speedOptions = appSettings.speedOptions,
                    onSpeedOptionsChange = { speeds ->
                        scope.launch { container.settingsStore.setSpeedOptions(speeds) }
                    },
                    cachedSlots = episodeCoverage.slots,
                    isCachePinned = isCachePinned,
                    onTogglePinCache = onTogglePinCache,
                    onAbLoopChanged = { abLoopState = it },
                    episodeCoverage = episodeCoverage,
                    offlineTask = currentEpisodeTask,
                    onOpenOfflineSheet = { showOfflineSheet = true },
                    onEpisodeEnded = {
                        // 自动连播（可在"我的-播放设置"关闭）：存在下一集时切换，
                        // 末集或开关关闭时不动作，播放器停留/显示重播
                        val nextIndex = selectedEpisodeIndex + 1
                        if (appSettings.autoPlayNext &&
                            nextIndex < (video?.episodes?.size ?: 0)
                        ) {
                            detailViewModel.selectEpisode(nextIndex)
                            scope.launch {
                                snackbarHostState.showAppSnackbar(autoNextText)
                            }
                        }
                    }
                )
                // 详情数据就绪后延迟 500ms 再创建拦截 WebView：
                // 首次创建 WebView 会初始化 Chromium 内核（主线程数百 ms），
                // 错开页面首帧/封面图加载，避免进详情页时卡顿。
                // 已有播放地址（缓存命中或本轮已抓到）时不再抓流：
                // 缓存命中无需重复解析；刚抓到后也立即销毁隐藏页，省掉其后续分片流量
                // P3.1：同一时刻只允许一个隐藏 WebView。
                // 播放地址解析完成或失败后，才启动相关推荐渲染，避免两个 Chromium 实例并行抢网络/内存。
                if (!isLoading && playback == null && !resolveFailed) {
                    var captureReady by remember(video!!.id) { mutableStateOf(false) }
                    LaunchedEffect(video!!.id) {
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
                            onFailed = { detailViewModel.onResolveFailed() },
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
                    .fillMaxSize()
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
                container.offlineDownloadManager.pauseDownload(videoId, selectedEpisodeIndex)
            },
            onResumeTask = requestStartOfflineDownload,
            onCancelTask = {
                container.offlineDownloadManager.cancelDownload(videoId, selectedEpisodeIndex)
            }
        )
    }

    val pendingDownload = pendingCellularDownload
    if (pendingDownload != null) {
        AlertDialog(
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

internal fun Video.detailCodeFromInfoRows(): String = infoRows
    .firstOrNull { row ->
        row.label.contains("代码", ignoreCase = true) ||
            row.label.contains("代碼", ignoreCase = true) ||
            row.label.contains("code", ignoreCase = true)
    }
    ?.value
    ?.trim()
    .orEmpty()

/** 详情页顶栏与全屏播放器标题：优先取信息行代码，缺失时依次回退 code 与影片标题 */
internal fun Video.detailHeaderTitle(): String =
    detailCodeFromInfoRows()
        .ifBlank { code.trim() }
        .ifBlank { title.trim() }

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
    isFullscreen: Boolean,
    isFavorite: Boolean,
    selectedEpisodeIndex: Int,
    onSelectEpisode: (Int) -> Unit,
    onToggleFavorite: () -> Unit,
    onFullscreenChange: (Boolean) -> Unit,
    onPlay: () -> Unit,
    onRetry: () -> Unit,
    onChipClick: (InfoChip) -> Unit,
    onCopyValue: (String) -> Unit,
    relatedVideos: List<Video>,
    relatedLoading: Boolean,
    canLoadMoreRelated: Boolean,
    onLoadMoreRelated: () -> Unit,
    onVideoClick: (String) -> Unit,
    onSwitchVersion: (VideoVersionLink) -> Unit,
    onPlaybackReady: () -> Unit,
    onPlaybackError: () -> Unit,
    startPositionMs: Long,
    onPlaybackProgress: (Int, Long, Long) -> Unit,
    modifier: Modifier = Modifier,
    onPlayingElapsed: (Long) -> Unit = {},
    pipEnabled: Boolean = true,
    autoPlayNext: Boolean = true,
    onAutoPlayNextChange: (Boolean) -> Unit = {},
    flipToExitEnabled: Boolean = false,
    onFlipToExitChange: (Boolean) -> Unit = {},
    showBufferHealth: Boolean = false,
    onShowBufferHealthChange: (Boolean) -> Unit = {},
    wifiBufferSize: com.av123.video.data.prefs.VideoBufferSize =
        com.av123.video.data.prefs.VideoBufferSize.DEFAULT_WIFI,
    onWifiBufferSizeChange: (com.av123.video.data.prefs.VideoBufferSize) -> Unit = {},
    cellularBufferSize: com.av123.video.data.prefs.VideoBufferSize =
        com.av123.video.data.prefs.VideoBufferSize.DEFAULT_CELLULAR,
    onCellularBufferSizeChange: (com.av123.video.data.prefs.VideoBufferSize) -> Unit = {},
    backBufferSize: VideoBackBufferSize = VideoBackBufferSize.DEFAULT,
    onBackBufferSizeChange: (VideoBackBufferSize) -> Unit = {},
    seekGestureSensitivity: SeekGestureSensitivity = SeekGestureSensitivity.STANDARD,
    showSpeedButton: Boolean = true,
    onShowSpeedButtonChange: (Boolean) -> Unit = {},
    showEpisodeButton: Boolean = true,
    onShowEpisodeButtonChange: (Boolean) -> Unit = {},
    showTrackButton: Boolean = true,
    onShowTrackButtonChange: (Boolean) -> Unit = {},
    speedOptions: List<Float> = com.av123.video.data.prefs.DEFAULT_PLAYBACK_SPEEDS,
    onSpeedOptionsChange: (List<Float>) -> Unit = {},
    cachedSlots: List<SegmentCacheState> = emptyList(),
    isCachePinned: Boolean = false,
    onTogglePinCache: () -> Unit = {},
    onAbLoopChanged: (AbLoopState) -> Unit = {},
    episodeCoverage: EpisodeCoverageInfo = EpisodeCoverageInfo(
        totalSegments = 0,
        cachedSegments = 0,
        totalDurationMs = 0L,
        slots = emptyList(),
        isPinned = false,
        segmentDurationsMs = emptyList()
    ),
    offlineTask: OfflineDownloadTask? = null,
    onOpenOfflineSheet: () -> Unit = {},
    onEpisodeEnded: () -> Unit = {}
) {
    // 列表状态提升在全屏分支之外：进入全屏 LazyColumn 退出组合后，
    // 回到竖屏仍保持原滚动位置
    val listState = rememberLazyListState()
    Column(modifier = modifier.fillMaxSize()) {
        // 播放区永远是第一个子节点：全屏切换只改尺寸、不换组合树，
        // 保证 AndroidView(PlayerView) 调用位置稳定，避免 SurfaceView 重建黑帧；
        // 播放区也不放进 LazyColumn item，避免在懒加载容器内做全屏尺寸突变导致半屏。
        // 尺寸由外部显式给定，PlayerArea 内部不再叠加。
        PlayerArea(
            video = video,
            playbackUrl = playbackUrl,
            playbackHeaders = playbackHeaders,
            playbackStarted = playbackStarted,
            playPending = playPending,
            resolveFailed = resolveFailed,
            isFullscreen = isFullscreen,
            selectedEpisodeIndex = selectedEpisodeIndex,
            onFullscreenChange = onFullscreenChange,
            onPlayClick = onPlay,
            onRetry = onRetry,
            onPlaybackReady = onPlaybackReady,
            onPlaybackError = onPlaybackError,
            startPositionMs = startPositionMs,
            onPlaybackProgress = onPlaybackProgress,
            onPlayingElapsed = onPlayingElapsed,
            pipEnabled = pipEnabled,
            autoPlayNext = autoPlayNext,
            onAutoPlayNextChange = onAutoPlayNextChange,
            flipToExitEnabled = flipToExitEnabled,
            onFlipToExitChange = onFlipToExitChange,
            showBufferHealth = showBufferHealth,
            onShowBufferHealthChange = onShowBufferHealthChange,
            wifiBufferSize = wifiBufferSize,
            onWifiBufferSizeChange = onWifiBufferSizeChange,
            cellularBufferSize = cellularBufferSize,
            onCellularBufferSizeChange = onCellularBufferSizeChange,
            backBufferSize = backBufferSize,
            onBackBufferSizeChange = onBackBufferSizeChange,
            seekGestureSensitivity = seekGestureSensitivity,
            showSpeedButton = showSpeedButton,
            onShowSpeedButtonChange = onShowSpeedButtonChange,
            showEpisodeButton = showEpisodeButton,
            onShowEpisodeButtonChange = onShowEpisodeButtonChange,
            showTrackButton = showTrackButton,
            onShowTrackButtonChange = onShowTrackButtonChange,
            speedOptions = speedOptions,
            onSpeedOptionsChange = onSpeedOptionsChange,
            cachedSlots = cachedSlots,
            isCachePinned = isCachePinned,
            onTogglePinCache = onTogglePinCache,
            onAbLoopChanged = onAbLoopChanged,
            onEpisodeEnded = onEpisodeEnded,
            episodes = video.episodes,
            onSelectEpisode = onSelectEpisode,
            modifier = if (isFullscreen) {
                Modifier.fillMaxSize()
            } else {
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
            }
        )

        if (!isFullscreen) {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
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
                        relatedVideos = relatedVideos,
                        relatedLoading = relatedLoading,
                        canLoadMoreRelated = canLoadMoreRelated,
                        onLoadMoreRelated = onLoadMoreRelated,
                        onVideoClick = onVideoClick,
                        onSwitchVersion = onSwitchVersion,
                        isCachePinned = isCachePinned,
                        episodeCoverage = episodeCoverage,
                        offlineTask = offlineTask,
                        onTogglePinCache = onTogglePinCache,
                        onOpenOfflineSheet = onOpenOfflineSheet
                    )
                }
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
    relatedVideos: List<Video>,
    relatedLoading: Boolean,
    canLoadMoreRelated: Boolean,
    onLoadMoreRelated: () -> Unit,
    onVideoClick: (String) -> Unit,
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
    val haptics = rememberAppHaptics()
    val configuration = LocalConfiguration.current
    val detailTextMetrics = remember(configuration.screenWidthDp, configuration.orientation) {
        resolveDetailTextMetrics(
            screenWidthDp = configuration.screenWidthDp,
            isPortrait = configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        )
    }
    Column(Modifier.padding(16.dp)) {
        ExpandableTitle(
            text = video.title,
            titleStyle = MaterialTheme.typography.titleMedium.copy(
                fontSize = detailTextMetrics.videoTitleFontSp.sp,
                lineHeight = detailTextMetrics.videoTitleLineHeightSp.sp,
                fontWeight = FontWeight.SemiBold
            )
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

        // 整行收藏按钮：播放由封面中央圆形按钮承担，这里只保留收藏操作。
        // 已收藏时切换为 primaryContainer 底 + 实心爱心；底色平滑过渡、爱心弹出、文案淡入
        val favoriteContainer by animateColorAsState(
            targetValue = if (isFavorite) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.primary
            },
            animationSpec = Motion.MorphColorSpring,
            label = "favoriteButtonContainer"
        )
        val favoriteContent by animateColorAsState(
            targetValue = if (isFavorite) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onPrimary
            },
            animationSpec = Motion.MorphColorSpring,
            label = "favoriteButtonContent"
        )
        val favoriteHeartScale = rememberTogglePopScale(active = isFavorite)
        val favoriteButton: @Composable (Modifier) -> Unit = { buttonModifier ->
            Button(
                onClick = {
                    haptics.tick()
                    onToggleFavorite()
                },
                modifier = buttonModifier,
                colors = ButtonDefaults.buttonColors(
                    containerColor = favoriteContainer,
                    contentColor = favoriteContent
                )
            ) {
                Icon(
                    imageVector = if (isFavorite) {
                        AppIcons.Favorite
                    } else {
                        AppIcons.FavoriteBorder
                    },
                    contentDescription = null,
                    modifier = Modifier.graphicsLayer {
                        scaleX = favoriteHeartScale
                        scaleY = favoriteHeartScale
                    }
                )
                Spacer(Modifier.size(8.dp))
                AnimatedContent(
                    targetState = isFavorite,
                    transitionSpec = {
                        fadeIn(animationSpec = Motion.FadeThrough) togetherWith
                            fadeOut(animationSpec = Motion.Overlay)
                    },
                    label = "favoriteLabel"
                ) { favorited ->
                    Text(
                        stringResource(
                            if (favorited) R.string.detail_favorited
                            else R.string.detail_favorite
                        )
                    )
                }
            }
        }
        val alternateVersions = video.alternateVersions
        when (alternateVersions.size) {
            0 -> favoriteButton(Modifier.fillMaxWidth())
            1 -> Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                favoriteButton(Modifier.weight(1f))
                val targetVersion = alternateVersions.first()
                DetailVersionSwitchButton(
                    version = targetVersion,
                    onClick = { onSwitchVersion(targetVersion) }
                )
            }
            else -> {
                favoriteButton(Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    alternateVersions.forEach { targetVersion ->
                        DetailVersionSwitchButton(
                            version = targetVersion,
                            onClick = { onSwitchVersion(targetVersion) }
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        DetailCacheActionRow(
            isPinned = isCachePinned,
            coverage = episodeCoverage,
            offlineTask = offlineTask,
            onTogglePin = onTogglePinCache,
            onOpenOfflineSheet = onOpenOfflineSheet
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
                        onValueLongPress = if (row.label.contains("代码")) onCopyValue else null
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
