@file:OptIn(ExperimentalMaterial3Api::class)
package com.av123.video.ui.components.player

import android.content.Context
import android.graphics.Rect
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Rational
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.av123.video.MainActivity
import com.av123.video.R
import com.av123.video.VideoHubApp
import com.av123.video.data.diagnostics.DiagnosticLogEntry
import com.av123.video.data.model.Episode
import com.av123.video.data.playback.SegmentCacheState
import com.av123.video.data.prefs.DEFAULT_PROGRESS_BAR_ACTRESS_AVATAR_DP
import com.av123.video.data.prefs.DEFAULT_PROGRESS_BAR_AVATAR_BORDER_DP
import com.av123.video.data.prefs.MIN_PROGRESS_BAR_ACTRESS_AVATAR_DP
import com.av123.video.ui.icons.AppIconSize
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.lock.LocalAppLockState
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.AppLog
import com.av123.video.ui.util.findActivity
import com.av123.video.ui.util.formatDuration
import com.av123.video.ui.util.rememberAppHaptics
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private const val TAG = "VideoPlayer"
private const val CONTROLLER_AUTO_HIDE_MS = 3_000L
private const val POSITION_POLL_MS = 200L
private const val POSITION_POLL_IDLE_MS = 1_000L
internal const val ERROR_OVERLAY_ENTER_MS = 160

/** 播放进度落盘间隔：每播放 5 秒回传一次，退出/切后台时再补最后一次 */
private const val PROGRESS_SAVE_INTERVAL_MS = 5_000L

/** 续播 seek 容差：缓存源先起播、历史进度后到，位置在容差内仍视为"尚未开始观看" */
private const val RESUME_SEEK_TOLERANCE_MS = 1_500L

/** 长按播放器临时倍速（主流 App 的“按住快放、松手恢复”交互） */
private const val LONG_PRESS_SPEED = 2f

/** 双击快退/快进反馈浮层的显示时长 */
private const val DOUBLE_TAP_FEEDBACK_MS = 600L

/** 翻转退出：屏幕朝下时重力 z 轴阈值（静止朝下约 -9.8） */
private const val FLIP_TO_EXIT_FACE_DOWN_Z = -7.0f

/** 翻转退出：连续朝下的最短持续时间，避免翻转过程误触 */
private const val FLIP_TO_EXIT_HOLD_MS = 500L

/** 竖向滑动亮度/音量指示条在松手后的短暂停留时长（毫秒），便于确认最终数值 */
private const val GESTURE_OVERLAY_LINGER_MS = 650L

/**
 * 现代风格流媒体播放器。
 *
 * - 基于 Media3 ExoPlayer + HLS，[PlayerViewModel] 持有 ExoPlayer 实例，
 *   横竖屏切换/Activity 重建时不会重新加载 m3u8。
 * - 自定义深色半透明控制层，支持播放/暂停、进度拖拽、倍速、音量、全屏。
 * - 长按画面临时 2 倍速播放（按住快放、松手恢复菜单所选倍速），带触感与浮层提示。
 * - 双击画面播放/暂停或快进快退；单击切换控制层显示。
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun VideoPlayer(
    url: String,
    headers: Map<String, String>,
    title: String,
    isFullscreen: Boolean,
    modifier: Modifier = Modifier,
    isRotationTransitioning: Boolean = false,
    startPositionMs: Long = 0L,
    episodeIndex: Int = 0,
    videoId: String = "",
    videoTitle: String = "",
    videoCode: String = "",
    videoCoverUrl: String = "",
    episodes: List<Episode> = emptyList(),
    uiConfig: PlayerUiConfig = PlayerUiConfig(),
    uiCallbacks: PlayerUiCallbacks = PlayerUiCallbacks()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = rememberAppHaptics()
    val playerViewModel: PlayerViewModel = viewModel()
    remember(playerViewModel, context) {
        (context.applicationContext as? VideoHubApp)
            ?.activePlayerCoordinatorOrNull()
            ?.let(playerViewModel::bindCoordinator)
        true
    }

    // 初始化/复用 ExoPlayer；ViewModel 保证实例跨配置变更存活
    val player = remember(videoId, url, headers) {
        playerViewModel.initialize(
            context = context.applicationContext,
            url = url,
            headers = headers,
            wifiBufferSize = uiConfig.wifiBufferSize,
            cellularBufferSize = uiConfig.cellularBufferSize,
            backBufferSize = uiConfig.backBufferSize,
            videoId = videoId,
            episodeIndex = episodeIndex,
            videoTitle = videoTitle,
            videoCode = videoCode,
            videoCoverUrl = videoCoverUrl,
            useMediaCache = uiConfig.useMediaCache,
            useMp4RangeCache = uiConfig.useMp4RangeCache
        )
    }
    LaunchedEffect(uiConfig.wifiBufferSize, uiConfig.cellularBufferSize) {
        playerViewModel.updateBufferConfig(uiConfig.wifiBufferSize, uiConfig.cellularBufferSize)
    }

    // PiP 源区域：AndroidView factory 创建后持有 PlayerView 引用，
    // 供 MainActivity 计算小窗动画的起止矩形（不参与重组，用普通数组做持有器）
    val playerViewHolder = remember { arrayOfNulls<PlayerView>(1) }

    // 进度与统计回调均通过 rememberUpdatedState 保持最新引用，避免协程与监听器持有旧闭包
    val progressCallback by rememberUpdatedState(uiCallbacks.onPlaybackProgress)
    // 当前组合所属的选集代次：由详情页随切集递增，旧组合的 reportProgress 仍携带旧代次
    val progressEpoch = uiCallbacks.playbackEpoch
    val playingElapsedCallback by rememberUpdatedState(uiCallbacks.onPlayingElapsed)
    val episodeEndedCallback by rememberUpdatedState(uiCallbacks.onEpisodeEnded)
    val playbackReadyCallback by rememberUpdatedState(uiCallbacks.onPlaybackReady)
    val playbackErrorCallback by rememberUpdatedState(uiCallbacks.onPlaybackError)
    val playbackErrorDetailCallback by rememberUpdatedState(uiCallbacks.onPlaybackErrorDetail)
    val fullscreenChangeCallback by rememberUpdatedState(uiCallbacks.onFullscreenChange)
    val abLoopChangedCallback by rememberUpdatedState(uiCallbacks.onAbLoopChanged)

    // 高频进度状态对象：轮询仅更新字段值，由叶子节点按需订阅，避免 VideoPlayer 整树每秒多次重组
    val progressState = remember(player) {
        PlaybackProgressState(
            initialPositionMs = player.currentPosition,
            initialDurationMs = player.duration.coerceAtLeast(0L),
            initialBufferedPositionMs = player.bufferedPosition
        )
    }

    fun reportProgress() {
        val dur = player.duration.coerceAtLeast(0L)
        if (dur <= 0L) return
        if (player.playbackState == Player.STATE_READY ||
            player.playbackState == Player.STATE_ENDED
        ) {
            val pos = if (player.playbackState == Player.STATE_ENDED) dur
            else player.currentPosition
            progressCallback(episodeIndex, pos, dur, progressEpoch)
        }
    }

    val activity = remember(context) { context.findActivity() }
    val mainActivity = remember(activity) { activity as? MainActivity }

    // 生命周期联动：切后台暂停，返回前台恢复（仅当之前正在播放且未被应用锁锁定）
    val appLockState = LocalAppLockState.current
    val isAppLocked = appLockState?.unlocked == false
    var wasPlayingOnPause by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner, player, appLockState, episodeIndex, progressEpoch, mainActivity) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    reportProgress()
                    // 切后台/按 Home：立即落盘，不等 5s 轮询，也不等 DetailViewModel 作用域调度
                    playerViewModel.persistProgressNow()
                    if (activity?.isInPictureInPictureMode == true) return@LifecycleEventObserver
                    if (!isAppLocked) {
                        wasPlayingOnPause = player.playWhenReady
                    }
                    player.playWhenReady = false
                }

                Lifecycle.Event.ON_RESUME -> {
                    if (wasPlayingOnPause && appLockState?.isLockedOrPendingRelock() != true) {
                        player.playWhenReady = true
                        wasPlayingOnPause = false
                    }
                }

                Lifecycle.Event.ON_STOP -> {
                    reportProgress()
                    playerViewModel.persistProgressNow()
                    // PiP 关闭（点 × / 拖到底部）时彻底清掉续播意图，防止锁屏态关闭 PiP 后下次解锁自动偷播；
                    // 普通切后台保留 wasPlayingOnPause，以便回前台恢复播放。
                    if (mainActivity?.pipDismissedOnStop == true) {
                        wasPlayingOnPause = false
                    }
                    player.playWhenReady = false
                }

                Lifecycle.Event.ON_DESTROY -> {
                    // 路由弹出时 NavBackStackEntry 立即进入 DESTROYED；趁转场动画结束前立刻释放
                    // 播放器与解码器，避免跨站切换版本后短暂出现双声道叠音或解码器抢占。
                    if (activity?.isChangingConfigurations != true) {
                        reportProgress()
                        playerViewModel.persistProgressNow()
                        playerViewModel.releasePlayer(player)
                    }
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(isAppLocked, player) {
        if (isAppLocked) {
            if (player.playWhenReady) {
                wasPlayingOnPause = true
                player.playWhenReady = false
            }
        } else if (wasPlayingOnPause) {
            player.playWhenReady = true
            wasPlayingOnPause = false
        }
    }

    // 播放器状态聚合（全部以 player 为 key，换源后不残留旧实例状态）
    var isPlaying by remember(player) { mutableStateOf(player.isPlaying) }
    var playWhenReady by remember(player) { mutableStateOf(player.playWhenReady) }
    var playbackState by remember(player) { mutableIntStateOf(player.playbackState) }
    var error by remember(player) { mutableStateOf<PlaybackException?>(player.playerError) }
    var errorDiagnostic by remember(player) {
        mutableStateOf<DiagnosticLogEntry?>(
            player.playerError?.let { initialError ->
                recordPlaybackErrorLog(
                    context = context.applicationContext,
                    error = initialError,
                    storageVideoKey = videoId,
                    episodeIndex = episodeIndex,
                    playbackUrl = url,
                    playbackHeaders = headers
                )
            }
        )
    }
    var retryAttempts by remember(player) { mutableIntStateOf(0) }
    LaunchedEffect(url) {
        retryAttempts = 0
    }
    var isControllerVisible by remember { mutableStateOf(true) }
    var controlInteractionTick by remember { mutableIntStateOf(0) }
    var isControlPopupVisible by remember { mutableStateOf(false) }
    var isSeeking by remember(player) { mutableStateOf(false) }
    var selectedSpeed by remember { mutableFloatStateOf(1f) }
    var isInPip by remember { mutableStateOf(false) }
    var isLongPressSpeed by remember(player) { mutableStateOf(false) }
    var availableTracks by remember(player) { mutableStateOf<List<VideoTrack>>(emptyList()) }
    var selectedTrack by remember(player) { mutableStateOf<VideoTrack?>(null) }
    var activeTrackHeight by remember(player) { mutableIntStateOf(0) }
    var videoAspectRatio by remember(player) {
        val (w, h) = resolvePipAspectRatioPair(
            videoWidth = player.videoSize.width,
            videoHeight = player.videoSize.height,
            pixelWidthHeightRatio = player.videoSize.pixelWidthHeightRatio
        )
        mutableStateOf(Rational(w, h))
    }
    var showPlaybackStats by remember { mutableStateOf(false) }
    var abLoopState by remember(player) { mutableStateOf(AbLoopState()) }
    val currentAbLoopState by rememberUpdatedState(abLoopState)
    LaunchedEffect(abLoopState) {
        abLoopChangedCallback(abLoopState)
    }
    var seekPreviewTargetMs by remember(player) { mutableStateOf<Long?>(null) }
    var seekPreviewStartMs by remember(player) { mutableLongStateOf(0L) }
    var doubleSeekFeedback by remember(player) { mutableStateOf<DoubleSeekFeedbackState?>(null) }
    var isLocked by remember(player) { mutableStateOf(false) }
    var isLockControlVisible by remember(player) { mutableStateOf(false) }
    var lockControlInteractionTick by remember { mutableIntStateOf(0) }
    var verticalGestureOverlay by remember { mutableStateOf<Pair<VerticalGestureSide, Float>?>(null) }
    var verticalGestureVisible by remember { mutableStateOf(false) }
    var verticalGestureReleaseTick by remember { mutableIntStateOf(0) }
    var hasAdjustedBrightness by remember { mutableStateOf(false) }

    LaunchedEffect(isInPip, isLocked) {
        if (isInPip || isLocked) {
            isLongPressSpeed = false
            isSeeking = false
            seekPreviewTargetMs = null
            doubleSeekFeedback = null
            verticalGestureVisible = false
            verticalGestureOverlay = null
        }
    }
    LaunchedEffect(verticalGestureReleaseTick, verticalGestureVisible) {
        if (verticalGestureVisible && verticalGestureReleaseTick > 0) {
            delay(GESTURE_OVERLAY_LINGER_MS.milliseconds)
            verticalGestureVisible = false
        }
    }
    LaunchedEffect(isFullscreen) {
        if (!isFullscreen) {
            isLocked = false
            isLockControlVisible = false
            verticalGestureVisible = false
            verticalGestureOverlay = null
            if (hasAdjustedBrightness) {
                activity?.window?.let { win ->
                    val lp = win.attributes
                    lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    win.attributes = lp
                }
                hasAdjustedBrightness = false
            }
        }
    }
    DisposableEffect(activity) {
        onDispose {
            if (hasAdjustedBrightness) {
                activity?.window?.let { win ->
                    val lp = win.attributes
                    lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    win.attributes = lp
                }
            }
        }
    }

    // 进入 PiP 前由 MainActivity 预置标记：让控制层与缓存秒数在同一帧隐藏（#15）
    val pipHidden = isInPip || mainActivity?.isEnteringPipMode == true
    val supportsPip = remember(mainActivity) { mainActivity?.supportsPictureInPicture() == true }
    val canEnterPip = supportsPip && error == null && playbackState != Player.STATE_ENDED

    // 屏幕常亮标志统一交由 PlayerView.keepScreenOn 管理（避免与 Window Flag 重复操作）
    val keepScreenOn = shouldKeepScreenOn(
        isPlaying = isPlaying,
        playWhenReady = playWhenReady,
        playbackState = playbackState,
        isFullscreen = isFullscreen,
        isInPip = isInPip,
        hasError = error != null || isAppLocked
    )

    val currentPipEnabled by rememberUpdatedState(uiConfig.pipEnabled)
    val currentFullscreen by rememberUpdatedState(isFullscreen)
    val currentHasError by rememberUpdatedState(error != null)
    val currentPlaybackState by rememberUpdatedState(playbackState)
    val currentIsPlaying by rememberUpdatedState(isPlaying)
    val currentVideoAspectRatio by rememberUpdatedState(videoAspectRatio)
    val currentIsAppLocked by rememberUpdatedState(isAppLocked)

    // 播放/暂停；已播放结束（末集播完）时改为从头重播
    fun togglePlayOrReplay() {
        if (player.playbackState == Player.STATE_ENDED) {
            player.seekTo(0)
            player.playWhenReady = true
        } else {
            player.playWhenReady = !player.playWhenReady
        }
    }

    // 画中画浮窗快退/快进：在合法时长范围内按增量跳转并同步进度条状态
    fun seekByFromPip(deltaMs: Long) {
        if (currentHasError) return
        val durationMs = player.duration.coerceAtLeast(0L)
        if (durationMs <= 0L) return
        val currentPosMs = player.currentPosition.coerceAtLeast(0L)
        val targetMs = (currentPosMs + deltaMs).coerceIn(0L, durationMs)
        player.seekTo(targetMs)
        progressState.positionMs = targetMs
    }

    val syncPipParams = {
        mainActivity?.let { hostActivity ->
            val eligible = currentPipEnabled &&
                currentFullscreen &&
                currentIsPlaying &&
                !currentHasError &&
                currentPlaybackState != Player.STATE_ENDED &&
                !currentIsAppLocked
            hostActivity.updatePipParams(eligible)
        }
    }

    // 画中画：向 Activity 注册准入判断、源画面区域、视频比例与播放/暂停 RemoteAction
    DisposableEffect(mainActivity, player, appLockState) {
        if (mainActivity != null) {
            mainActivity.pipModeChangedListener = { inPip ->
                isInPip = inPip
                if (inPip) {
                    isControllerVisible = false
                    isControlPopupVisible = false
                    showPlaybackStats = false
                    isLongPressSpeed = false
                    isSeeking = false
                    seekPreviewTargetMs = null
                    doubleSeekFeedback = null
                    verticalGestureVisible = false
                    verticalGestureOverlay = null
                }
            }
            mainActivity.pipEligibilityProvider = {
                currentPipEnabled && currentFullscreen && currentIsPlaying &&
                    !currentHasError &&
                    currentPlaybackState != Player.STATE_ENDED &&
                    appLockState?.isLockedOrPendingRelock() != true
            }
            mainActivity.pipAspectRatioProvider = { currentVideoAspectRatio }
            mainActivity.pipIsPlayingProvider = { currentIsPlaying }
            mainActivity.pipTogglePlayListener = {
                if (appLockState?.isLockedOrPendingRelock() != true) {
                    togglePlayOrReplay()
                }
            }
            mainActivity.pipSeekByListener = { deltaMs ->
                if (appLockState?.isLockedOrPendingRelock() != true) {
                    seekByFromPip(deltaMs)
                }
            }
            mainActivity.pipSourceRectProvider = {
                val playerView = playerViewHolder[0]
                if (playerView == null || !playerView.isAttachedToWindow) {
                    null
                } else {
                    val targetView = playerView.videoSurfaceView?.takeIf {
                        it.isAttachedToWindow && it.width > 0 && it.height > 0
                    } ?: playerView
                    Rect().takeIf { targetView.getGlobalVisibleRect(it) && it.width() > 0 && it.height() > 0 }
                }
            }
        }
        onDispose {
            mainActivity?.let {
                it.pipModeChangedListener = null
                it.pipEligibilityProvider = { false }
                it.pipAspectRatioProvider = null
                it.pipIsPlayingProvider = { false }
                it.pipTogglePlayListener = null
                it.pipSeekByListener = null
                it.pipSourceRectProvider = null
                it.updatePipParams(false)
            }
        }
    }

    // 全屏播放态/视频尺寸/开关/播放状态/应用锁变化时同步 PiP 参数与播放/暂停图标（含 PiP 内切换）
    LaunchedEffect(
        isFullscreen,
        error,
        playbackState,
        uiConfig.pipEnabled,
        videoAspectRatio,
        isPlaying,
        isAppLocked,
        isRotationTransitioning
    ) {
        if (!isRotationTransitioning) {
            syncPipParams()
        }
    }

    // 监听播放器事件
    DisposableEffect(player) {
        var endedNotified = false
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlayWhenReadyChanged(ready: Boolean, reason: Int) {
                playWhenReady = ready
            }

            override fun onPlaybackStateChanged(state: Int) {
                playbackState = state
                progressState.durationMs = player.duration.coerceAtLeast(0L)
                progressState.bufferedPositionMs = player.bufferedPosition
                if (state == Player.STATE_READY) {
                    endedNotified = false
                    retryAttempts = 0
                    playbackReadyCallback()
                }
                if (state == Player.STATE_ENDED) {
                    val activeLoop = currentAbLoopState
                    if (activeLoop.isActive) {
                        val targetA = activeLoop.pointAMs!!
                        player.seekTo(targetA)
                        progressState.positionMs = targetA
                        player.playWhenReady = true
                        return
                    }
                    if (!endedNotified) {
                        endedNotified = true
                        episodeEndedCallback()
                    }
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                progressState.positionMs = player.currentPosition
            }

            override fun onPlayerErrorChanged(e: PlaybackException?) {
                error = e
                AppLog.e(TAG, "播放失败: ${e?.errorCodeName} ${e?.message}")
                if (e != null) {
                    errorDiagnostic = recordPlaybackErrorLog(
                        context = context.applicationContext,
                        error = e,
                        storageVideoKey = videoId,
                        episodeIndex = episodeIndex,
                        playbackUrl = url,
                        playbackHeaders = headers
                    )
                    playbackErrorDetailCallback?.invoke(e) ?: playbackErrorCallback()
                } else {
                    errorDiagnostic = null
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                availableTracks = parseVideoTracks(tracks)
                val selectedHeight = resolveSelectedVideoHeight(tracks)
                if (selectedHeight > 0) activeTrackHeight = selectedHeight
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                val tracksHeight = resolveSelectedVideoHeight(player.currentTracks)
                when {
                    tracksHeight > 0 -> activeTrackHeight = tracksHeight
                    videoSize.height > 0 -> activeTrackHeight = videoSize.height
                }
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val (w, h) = resolvePipAspectRatioPair(
                        videoWidth = videoSize.width,
                        videoHeight = videoSize.height,
                        pixelWidthHeightRatio = videoSize.pixelWidthHeightRatio
                    )
                    videoAspectRatio = Rational(w, h)
                }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // 轮询播放位置：非播放且无控制栏/缓冲胶囊/A-B 循环需求时降频至 1000ms，减少空转消耗
    val activePollingNeeded = isPlaying || isControllerVisible || uiConfig.showBufferHealth || abLoopState.isActive
    LaunchedEffect(player, isPlaying, playbackState, abLoopState.isActive, activePollingNeeded) {
        val pollIntervalMs = when {
            abLoopState.isActive -> 100L
            activePollingNeeded -> POSITION_POLL_MS
            else -> POSITION_POLL_IDLE_MS
        }
        var lastTickMs = SystemClock.elapsedRealtime()
        while (true) {
            val now = SystemClock.elapsedRealtime()
            if (isPlaying && error == null) {
                val elapsedMs = (now - lastTickMs).coerceIn(0L, pollIntervalMs * 2L)
                if (elapsedMs > 0L) playingElapsedCallback(elapsedMs)
            }
            lastTickMs = now
            val currentPos = player.currentPosition
            val currentDur = player.duration.coerceAtLeast(0L)
            val loopTargetA = if (error == null) {
                shouldTriggerAbLoopSeek(
                    state = currentAbLoopState,
                    positionMs = currentPos,
                    isSeeking = isSeeking
                )
            } else {
                null
            }
            if (loopTargetA != null) {
                player.seekTo(loopTargetA)
                progressState.positionMs = loopTargetA
            } else {
                progressState.positionMs = currentPos
            }
            progressState.durationMs = currentDur
            progressState.bufferedPositionMs = player.bufferedPosition
            delay(pollIntervalMs.milliseconds)
        }
    }

    // 续播：
    // - 保活成功（player 未释放）时沿用 player.currentPosition，避免用 init 快照往回跳；
    // - 仅当播放器新建（或位置仍为 0）时才用历史快照 seek；
    // - 因导航离开前正在播放的，接回 surface 后自动续播（应用锁锁定/待重锁期间不续）。
    LaunchedEffect(player, startPositionMs) {
        val resumeOnAttach = playerViewModel.consumeResumeOnAttach()
        when (
            resolvePlayerResumeAction(
                resumeOnAttach = resumeOnAttach,
                appLocked = appLockState?.isLockedOrPendingRelock() == true,
                initialSeekAllowed = playerViewModel.shouldApplyInitialSeek(),
                currentPositionMs = player.currentPosition,
                startPositionMs = startPositionMs,
                toleranceMs = RESUME_SEEK_TOLERANCE_MS
            )
        ) {
            PlayerResumeAction.RESUME_PLAY -> player.playWhenReady = true
            // 缓存源会先起播、历史进度后到：只认「严格等于 0」会漏掉已经播了几百毫秒的情况，
            // 表现为续播位置被忽略、从 0 重看。给一个短容差，用户手动 seek 不会落在这个窗口内。
            PlayerResumeAction.SEEK_INITIAL -> player.seekTo(startPositionMs)
            PlayerResumeAction.NONE -> Unit
        }
    }

    // 周期性落盘播放进度
    LaunchedEffect(player, episodeIndex, progressEpoch) {
        while (true) {
            delay(PROGRESS_SAVE_INTERVAL_MS)
            // 暂停/缓冲时位置不变，周期性写库只会反复刷新 watchedAt 把条目钉在历史首位；
            // 暂停、离开、切后台都有各自的即时落盘路径，不会丢进度。
            if (player.isPlaying) reportProgress()
        }
    }

    // 离开组合（push 演员页/标签页、切版本、切集）只暂停并标记 detach，不再释放：
    // 同页返回时接回同一个 ExoPlayer 自动续播。真正的释放交给 entry 的 ON_DESTROY、
    // 低内存兜底，以及切版本时请求的 releaseOnDetach。
    DisposableEffect(player, episodeIndex, progressEpoch) {
        val reporter = { reportProgress() }
        // 落盘前先上报当前帧：切版本/暂停时不能用最多 5s 前的轮询位置
        playerViewModel.setProgressReporter(reporter)
        onDispose {
            // persistProgressNow 内部会先 reportProgress，再写历史与分片进度
            playerViewModel.persistProgressNow()
            // 仅解绑自己注册的回调，避免旧实例晚到的 onDispose 清掉新实例的上报回调
            playerViewModel.clearProgressReporter(reporter)
            // markDetached 返回 false 表示切版本已安排释放，不能再操作已释放实例
            if (playerViewModel.markDetached(player, wasPlaying = wasPlayingOnPause)) {
                player.playWhenReady = false
            }
        }
    }

    // 控制器自动隐藏（弹窗打开或拖动进度条期间保持常显）
    LaunchedEffect(
        isControllerVisible,
        isControlPopupVisible,
        isPlaying,
        playbackState,
        isSeeking,
        controlInteractionTick
    ) {
        if (isControllerVisible && !isControlPopupVisible && !isSeeking &&
            isPlaying && playbackState == Player.STATE_READY
        ) {
            delay(CONTROLLER_AUTO_HIDE_MS.milliseconds)
            if (!isControlPopupVisible && !isSeeking) {
                isControllerVisible = false
            }
        }
    }

    // 锁定态解锁键也在超时后隐藏，避免一直压在画面上
    LaunchedEffect(isLocked, isLockControlVisible, lockControlInteractionTick) {
        if (isLocked && isLockControlVisible) {
            delay(CONTROLLER_AUTO_HIDE_MS.milliseconds)
            if (isLocked) isLockControlVisible = false
        }
    }

    // 隐私：全屏播放时屏幕朝下持续一段时间，立即暂停并结束任务
    DisposableEffect(uiConfig.flipToExitEnabled, isFullscreen, isInPip, error, player) {
        val sensorManager =
            context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val gravitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val hostActivity = activity
        if (!uiConfig.flipToExitEnabled || !isFullscreen || isInPip || error != null ||
            sensorManager == null || gravitySensor == null || hostActivity == null
        ) {
            onDispose { }
        } else {
            var faceDownSinceMs = 0L
            var triggered = false
            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    if (triggered) return
                    val activelyPlaying = player.playWhenReady &&
                        player.playbackState != Player.STATE_ENDED
                    if (!activelyPlaying) {
                        faceDownSinceMs = 0L
                        return
                    }
                    if (event.values[2] < FLIP_TO_EXIT_FACE_DOWN_Z) {
                        val now = SystemClock.elapsedRealtime()
                        if (faceDownSinceMs == 0L) faceDownSinceMs = now
                        if (now - faceDownSinceMs >= FLIP_TO_EXIT_HOLD_MS) {
                            triggered = true
                            player.pause()
                            hostActivity.finishAndRemoveTask()
                        }
                    } else {
                        faceDownSinceMs = 0L
                    }
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }
            sensorManager.registerListener(
                listener,
                gravitySensor,
                SensorManager.SENSOR_DELAY_UI,
                Handler(Looper.getMainLooper())
            )
            onDispose { sensorManager.unregisterListener(listener) }
        }
    }

    // 长按快放：按住期间强制 2x；松手、换集或播放出错时恢复倍速菜单所选速度
    LaunchedEffect(player, isLongPressSpeed, error) {
        if (isLongPressSpeed && error == null) {
            player.setPlaybackSpeed(LONG_PRESS_SPEED)
        } else {
            player.setPlaybackSpeed(selectedSpeed)
        }
    }

    // 返回键：锁定态先解锁，未锁定再退出全屏
    BackHandler(enabled = isFullscreen) {
        if (isLocked) {
            isLocked = false
            isLockControlVisible = false
            isControllerVisible = true
        } else {
            fullscreenChangeCallback(false)
        }
    }

    val controlsCallbacks = remember(player, uiCallbacks, isFullscreen, mainActivity) {
        PlayerControlsCallbacks(
            onTitleBack = { fullscreenChangeCallback(false) },
            onTogglePlay = {
                togglePlayOrReplay()
                if (!isControllerVisible) isControllerVisible = true
            },
            onSeek = { player.seekTo(it) },
            onSeekDragStateChange = { isSeeking = it },
            onSpeedChange = {
                selectedSpeed = it
                player.setPlaybackSpeed(it)
            },
            onTrackSelected = { track ->
                selectedTrack = track
                applyTrackSelection(player, track)
            },
            onControlPopupVisibleChange = { isControlPopupVisible = it },
            onToggleFullscreen = { fullscreenChangeCallback(!isFullscreen) },
            onEnterPip = {
                if (mainActivity != null) {
                    isControllerVisible = false
                    isControlPopupVisible = false
                    mainActivity.enterPictureInPictureNow()
                }
            },
            onShowPlaybackStats = { showPlaybackStats = true },
            onSetAbPointA = {
                abLoopState = setAbLoopPointA(
                    state = abLoopState,
                    positionMs = player.currentPosition,
                    durationMs = progressState.durationMs
                )
            },
            onSetAbPointB = {
                abLoopState = setAbLoopPointB(
                    state = abLoopState,
                    positionMs = player.currentPosition,
                    durationMs = progressState.durationMs
                )
            },
            onClearAbLoop = { abLoopState = AbLoopState() }
        )
    }

    Box(
        modifier = modifier
            // 自动隐藏计时挂在播放器根部：控件层若铺满 pointerInput，
            // 会盖住下面的单击/长按/横滑手势层
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    controlInteractionTick++
                }
            }
    ) {
        val currentIsRotationTransitioning by rememberUpdatedState(isRotationTransitioning)
        val pipLayoutListener = remember {
            View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                // 进入/已在 PiP 时窗口已是小窗尺寸，不能再用小窗布局反推 sourceRectHint；
                // 旋转过渡期间也不触发 Binder IPC，避免高频布局抖动
                if (mainActivity?.isInPictureInPictureMode != true &&
                    mainActivity?.isEnteringPipMode != true &&
                    !currentIsRotationTransitioning
                ) {
                    syncPipParams()
                }
            }
        }

        // 渲染层：通过 XML inflate texture_view 模式的 PlayerView，避免全屏旋转重排黑帧闪烁
        AndroidView(
            factory = { ctx ->
                (LayoutInflater.from(ctx)
                    .inflate(R.layout.detail_player_view, FrameLayout(ctx), false) as PlayerView)
                    .apply {
                        // 渲染层固定配置（含 resize_mode=fit，旋转时画面不被拉伸）
                        applyPlaybackSurfaceConfig(player = player, keepScreenOn = keepScreenOn)
                        addOnLayoutChangeListener(pipLayoutListener)
                        videoSurfaceView?.takeIf { it !== this }
                            ?.addOnLayoutChangeListener(pipLayoutListener)
                    }.also { playerViewHolder[0] = it }
            },
            update = { playerView ->
                playerView.keepScreenOn = keepScreenOn
                if (playerView.player !== player) playerView.player = player
            },
            onRelease = {
                it.removeOnLayoutChangeListener(pipLayoutListener)
                it.videoSurfaceView?.takeIf { surface -> surface !== it }
                    ?.removeOnLayoutChangeListener(pipLayoutListener)
                playerViewHolder[0] = null
                it.keepScreenOn = false
                it.player = null
            },
            modifier = Modifier.fillMaxSize()
        )

        // 手势层：抽离至 PlayerGestures.kt，隔离多段手势逻辑
        PlayerGestureLayer(
            player = player,
            progressState = progressState,
            isFullscreen = isFullscreen,
            isInPip = isInPip,
            isLocked = isLocked,
            hasError = error != null,
            isPlaying = isPlaying,
            seekGestureSensitivity = uiConfig.seekGestureSensitivity,
            onToggleController = { isControllerVisible = !isControllerVisible },
            onLockTap = {
                isLockControlVisible = true
                lockControlInteractionTick++
            },
            onTogglePlayOrReplay = ::togglePlayOrReplay,
            onDoubleSeekFeedback = { direction, actualDeltaMs ->
                doubleSeekFeedback = accumulateDoubleSeekFeedback(
                    current = doubleSeekFeedback,
                    direction = direction,
                    actualDeltaMs = actualDeltaMs
                )
            },
            onLongPressSpeedChange = { isLongPressSpeed = it },
            onSeekPreviewStart = { seekPreviewStartMs = it },
            onSeekPreviewTarget = { seekPreviewTargetMs = it },
            onSeekingChange = { isSeeking = it },
            onVerticalGestureUpdate = { side, fraction ->
                verticalGestureVisible = true
                verticalGestureReleaseTick = 0
                verticalGestureOverlay = side to fraction
            },
            onVerticalGestureEnd = { verticalGestureReleaseTick++ },
            onBrightnessAdjusted = { hasAdjustedBrightness = true }
        )

        // 全屏且控件隐藏时横滑：只在底部浮出一条细进度条，不展开整个底栏
        AnimatedVisibility(
            visible = isFullscreen && isSeeking && !isControllerVisible &&
                !pipHidden && !isRotationTransitioning,
            enter = fadeIn(Motion.Overlay),
            exit = if (pipHidden) ExitTransition.None else fadeOut(Motion.Overlay),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            MiniSeekOverlay(
                progressState = progressState,
                overridePositionMs = seekPreviewTargetMs,
                cachedSlots = uiConfig.cachedSlots,
                useActressAvatar = uiConfig.progressBarActressAvatarEnabled,
                actressAvatarUrls = uiConfig.actressAvatarUrls,
                avatarSizeDp = uiConfig.progressBarActressAvatarSizeDp,
                avatarDragZoomEnabled = uiConfig.progressBarActressAvatarDragZoomEnabled,
                avatarBorderWidthDp = uiConfig.progressBarActressAvatarBorderDp
            )
        }

        // 竖屏未呼出时横滑：贴播放器下沿浮出一条无圆点的细轨道，与时间胶囊一起显示
        AnimatedVisibility(
            visible = !isFullscreen && isSeeking && !isControllerVisible &&
                !pipHidden && !isRotationTransitioning,
            enter = fadeIn(Motion.Overlay),
            exit = if (pipHidden) ExitTransition.None else fadeOut(Motion.Overlay),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            PortraitMiniSeekBar(
                progressState = progressState,
                overridePositionMs = seekPreviewTargetMs,
                cachedSlots = uiConfig.cachedSlots
            )
        }

        // 双击左右半屏快退/快进的动画反馈（顶部居中，和长按 2× 提示同位置，避免被手指遮挡）
        val feedback = doubleSeekFeedback
        if (feedback != null && !pipHidden && !isRotationTransitioning) {
            LaunchedEffect(feedback) {
                delay(DOUBLE_TAP_FEEDBACK_MS.milliseconds)
                doubleSeekFeedback = null
            }
            DoubleSeekFeedback(
                direction = feedback.direction,
                seconds = feedback.displaySeconds,
                seq = feedback.seq,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = if (isFullscreen) 56.dp else 12.dp)
            )
        }

        // 加载/缓冲动画（内部隔离 progressState.positionMs 读取）
        PlaybackBufferingOverlay(
            hasError = error != null,
            playbackState = playbackState,
            progressState = progressState,
            showNetworkSpeed = uiConfig.showNetworkSpeed,
            isInPip = pipHidden
        )

        // 播完终态（最后一集/关闭自动连播）：居中重播按钮，不随控制层隐藏
        AnimatedVisibility(
            visible = playbackState == Player.STATE_ENDED && error == null &&
                !pipHidden && !isLocked && !isRotationTransitioning,
            enter = scaleIn(animationSpec = Motion.PopSpring) + fadeIn(Motion.Overlay),
            exit = fadeOut(Motion.Overlay),
            modifier = Modifier.align(Alignment.Center)
        ) {
            ReplayEndedButton(
                onClick = {
                    haptics.tick()
                    togglePlayOrReplay()
                }
            )
        }

        // 错误层
        if (error != null) {
            if (pipHidden) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.72f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = AppIcons.ErrorOutline,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier.size(28.dp)
                    )
                }
            } else {
                ErrorOverlay(
                    error = error,
                    onRetry = {
                        val reResolve = uiCallbacks.onReResolve
                        if (reResolve != null && shouldReResolveOnError(error, retryAttempts)) {
                            reResolve()
                        } else {
                            retryAttempts += 1
                            error = null
                            errorDiagnostic = null
                            player.prepare()
                            player.playWhenReady = true
                        }
                    },
                    playbackUrl = url,
                    playbackHeaders = headers,
                    diagnosticEntry = errorDiagnostic,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // 控制层（长按快放/画中画/方向旋转过渡期间隐藏，避免按钮与目标方向错位或闪烁）
        AnimatedVisibility(
            visible = isControllerVisible && error == null && !isLongPressSpeed &&
                !pipHidden && !isLocked && !isRotationTransitioning,
            enter = fadeIn(Motion.Overlay) + slideInVertically(Motion.overlay<IntOffset>()) { 8 },
            exit = if (pipHidden) {
                ExitTransition.None
            } else {
                fadeOut(Motion.Overlay) + slideOutVertically(Motion.overlay<IntOffset>()) { 8 }
            },
            modifier = Modifier.fillMaxSize()
        ) {
            PlayerControls(
                title = title,
                isFullscreen = isFullscreen,
                isPlaying = isPlaying,
                isEnded = playbackState == Player.STATE_ENDED,
                progressState = progressState,
                seekPreviewTargetMs = seekPreviewTargetMs,
                selectedSpeed = selectedSpeed,
                availableTracks = availableTracks,
                selectedTrack = selectedTrack,
                activeTrackHeight = activeTrackHeight,
                episodes = episodes,
                selectedEpisodeIndex = episodeIndex,
                abLoopState = abLoopState,
                canEnterPip = canEnterPip,
                uiConfig = uiConfig,
                uiCallbacks = uiCallbacks,
                controlsCallbacks = controlsCallbacks,
                modifier = Modifier.fillMaxSize()
            )
        }

        // 横滑 Seek 读数：小胶囊，贴在进度条上方并跟随拖动位置（隔离 durationMs 读取）。
        // 必须绘制在控制层之后：控制栏自带 120dp 渐变背景，若先声明胶囊会被渐变盖住而显得"被遮挡"。
        val seekTarget = seekPreviewTargetMs
        if (seekTarget != null && !pipHidden && !isRotationTransitioning) {
            val useSeekAvatar = uiConfig.progressBarActressAvatarEnabled
            val effectiveAvatarDp = if (isFullscreen) {
                uiConfig.progressBarActressAvatarSizeDp
            } else {
                resolvePortraitAvatarSizeDp(uiConfig.progressBarActressAvatarSizeDp)
            }
            val showSeekAvatar = resolveActressThumbAvatarUrl(
                enabled = useSeekAvatar,
                candidateAvatarUrls = uiConfig.actressAvatarUrls,
                failedUrls = emptySet()
            ) != null
            // 未呼出-横屏时胶囊跟随 MiniSeekBar 的内缩轨道；未呼出-竖屏跟随全宽贴底细进度条；呼出态跟随控制栏内边距
            val seekTrackInsetDp = resolveHorizontalSeekTrackInsetDp(
                isControllerVisible = isControllerVisible,
                isFullscreen = isFullscreen
            )
            val seekThumbDiameterDp = resolveHorizontalSeekThumbDiameterDp(
                isControllerVisible = isControllerVisible,
                isFullscreen = isFullscreen,
                avatarSizeDp = uiConfig.progressBarActressAvatarSizeDp,
                showAvatar = showSeekAvatar,
                dragZoomEnabled = uiConfig.progressBarActressAvatarDragZoomEnabled
            )
            HorizontalSeekPreviewOverlay(
                seekTargetMs = seekTarget,
                seekStartMs = seekPreviewStartMs,
                progressState = progressState,
                isControllerVisible = isControllerVisible,
                isFullscreen = isFullscreen,
                // 胶囊底距按「真实滑块上沿 + 固定间距」现算：这里必须是这一帧真实直径
                // （无头像 URL 时 14dp 圆点、有头像时按设置直径、未呼出态还含 1.25 倍拖动放大）。
                thumbDiameterDp = seekThumbDiameterDp,
                sliderContainerHeightDp = maxOf(
                    if (isFullscreen) {
                        PLAYER_SLIDER_CONTAINER_MIN_HEIGHT_DP
                    } else {
                        PLAYER_SLIDER_CONTAINER_MIN_HEIGHT_PORTRAIT_DP
                    },
                    if (showSeekAvatar) effectiveAvatarDp.toFloat() else 14f
                ),
                miniOverlayHeightDp = resolveMiniSeekOverlayHeightDp(
                    // 与上面 thumb 直径用同一个 showSeekAvatar：设置开着但没有头像时，
                    // 真实滑块是 14dp 圆点，此处若按设置预留头像高度，细进度条会比圆点高一截。
                    hasActressAvatar = showSeekAvatar,
                    avatarSizeDp = uiConfig.progressBarActressAvatarSizeDp
                ),
                trackInsetDp = seekTrackInsetDp,
                trackThumbDiameterDp = seekThumbDiameterDp,
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }

        // 全屏锁定键：置于右侧居中，避开横屏时左侧居中的打孔屏摄像头；锁定态下超时隐藏，点画面重新唤出
        val showLockControl = if (isLocked) isLockControlVisible else isControllerVisible
        if (isFullscreen && showLockControl && !isControlPopupVisible && !pipHidden && !isRotationTransitioning) {
            LockButton(
                locked = isLocked,
                onClick = {
                    if (isLocked) {
                        isLocked = false
                        isLockControlVisible = false
                        isControllerVisible = true
                    } else {
                        isLocked = true
                        isLockControlVisible = true
                        lockControlInteractionTick++
                    }
                },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 10.dp)
            )
        }

        // 播放统计信息浮层（类似 YouTube Stats for nerds），点击 X 关闭
        if (showPlaybackStats && error == null && !pipHidden && !isRotationTransitioning) {
            PlaybackStatsOverlay(
                player = player,
                onDismiss = { showPlaybackStats = false },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(
                        start = 12.dp,
                        end = 12.dp,
                        top = if (isFullscreen) 56.dp else 12.dp
                    )
            )
        }

        // 全屏最左侧缓冲健康秒数胶囊（仅在开启开关且统计浮层未打开时避开屏幕圆角留白展示）
        val bufferHealthTopPadding by animateDpAsState(
            targetValue = if (isControllerVisible && !isLocked) 52.dp else 12.dp,
            animationSpec = tween(durationMillis = 180),
            label = "bufferHealthTopPadding"
        )
        AnimatedVisibility(
            visible = isFullscreen &&
                uiConfig.showBufferHealth &&
                error == null &&
                !pipHidden &&
                !showPlaybackStats &&
                !isRotationTransitioning,
            enter = fadeIn(Motion.Overlay),
            exit = if (pipHidden) ExitTransition.None else fadeOut(Motion.Overlay),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 16.dp, top = bufferHealthTopPadding)
        ) {
            PlayerBufferHealthBadge(progressState = progressState)
        }

        // 全屏最右侧实时网速胶囊（与左侧缓冲秒数对称，仅在未呼出控制栏或锁屏时显示）
        val showPersistentSpeedBadge = isFullscreen &&
            uiConfig.showFullscreenNetworkSpeed &&
            (!isControllerVisible || isLocked) &&
            error == null &&
            !pipHidden &&
            !showPlaybackStats &&
            !isRotationTransitioning
        val persistentSpeedText = rememberNetworkSpeedText(enabled = showPersistentSpeedBadge)
        AnimatedVisibility(
            visible = showPersistentSpeedBadge && persistentSpeedText != null,
            enter = fadeIn(Motion.Overlay),
            exit = if (pipHidden) ExitTransition.None else fadeOut(Motion.Overlay),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 16.dp, top = 12.dp)
        ) {
            if (persistentSpeedText != null) {
                NetworkSpeedBadge(speedText = persistentSpeedText)
            }
        }

        // 长按快放提示：顶部居中的紧凑小胶囊（不遮暗画面），松手即消失
        AnimatedVisibility(
            visible = isLongPressSpeed && error == null && !pipHidden && !isLocked && !isRotationTransitioning,
            enter = fadeIn(Motion.Overlay),
            exit = fadeOut(Motion.Overlay),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = if (isFullscreen) 56.dp else 12.dp)
        ) {
            LongPressSpeedBadge(speed = LONG_PRESS_SPEED)
        }

        // 竖滑亮度/音量浮层：停靠在操作对侧，带竖向进度条、百分比与松手淡出
        val gestureState = verticalGestureOverlay
        AnimatedVisibility(
            visible = gestureState != null &&
                verticalGestureVisible &&
                isFullscreen &&
                error == null &&
                !pipHidden &&
                !isLocked,
            enter = fadeIn(Motion.Overlay) + scaleIn(Motion.Overlay, initialScale = 0.94f),
            exit = fadeOut(Motion.Overlay),
            modifier = gestureState?.let {
                Modifier
                    .align(gestureOverlayAlignment(it.first))
                    .padding(horizontal = 36.dp)
            } ?: Modifier.align(Alignment.Center)
        ) {
            if (gestureState != null) {
                GestureLevelOverlay(
                    side = gestureState.first,
                    fraction = gestureState.second
                )
            }
        }
    }
}

@Composable
private fun PlaybackBufferingOverlay(
    hasError: Boolean,
    playbackState: Int,
    progressState: PlaybackProgressState,
    showNetworkSpeed: Boolean,
    isInPip: Boolean = false
) {
    if (hasError) return
    val hasPlaybackStarted by remember(progressState) {
        derivedStateOf { progressState.positionMs > 0L }
    }
    val isInitialBuffering = playbackState == Player.STATE_IDLE ||
        (playbackState == Player.STATE_BUFFERING && !hasPlaybackStarted)
    val isRebuffering = playbackState == Player.STATE_BUFFERING && hasPlaybackStarted
    val speedText = rememberNetworkSpeedText(
        enabled = !isInPip && showNetworkSpeed && (isInitialBuffering || isRebuffering)
    )
    if (isInitialBuffering) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.4f)),
            contentAlignment = Alignment.Center
        ) {
            CenteredBufferingIndicator(
                isInPip = isInPip,
                speedText = if (isInPip) null else speedText
            )
        }
    }
    AnimatedVisibility(
        visible = isRebuffering,
        enter = fadeIn(Motion.Overlay),
        exit = fadeOut(Motion.Overlay),
        modifier = Modifier.fillMaxSize()
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CenteredBufferingIndicator(
                isInPip = isInPip,
                speedText = if (isInPip) null else speedText
            )
        }
    }
}

/**
 * 居中缓冲指示器：转圈始终锚定在容器正中（与播放/暂停键严格同心），
 * 网速文字挂在转圈下沿 10dp，避免显示网速或字体缩放时将转圈顶偏。
 */
@Composable
private fun CenteredBufferingIndicator(
    isInPip: Boolean,
    speedText: String?
) {
    Layout(
        content = {
            CircularProgressIndicator(
                color = Color.White,
                strokeWidth = if (isInPip) 2.5.dp else 3.dp,
                modifier = Modifier.size(if (isInPip) 24.dp else 48.dp)
            )
            if (speedText != null) {
                BufferingSpeedLabel(speedText = speedText)
            }
        }
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val spinner = measurables[0].measure(loose)
        val label = measurables.getOrNull(1)?.measure(loose)
        val width = maxOf(spinner.width, label?.width ?: 0)
        val gapPx = 10.dp.roundToPx()
        val height = if (label != null) {
            spinner.height + (gapPx + label.height) * 2
        } else {
            spinner.height
        }
        val layoutW = width.coerceIn(constraints.minWidth, constraints.maxWidth)
        val layoutH = height.coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(layoutW, layoutH) {
            val spinnerX = (layoutW - spinner.width) / 2
            val spinnerY = (layoutH - spinner.height) / 2
            spinner.placeRelative(spinnerX, spinnerY)
            if (label != null) {
                val labelX = (layoutW - label.width) / 2
                val labelY = spinnerY + spinner.height + gapPx
                label.placeRelative(labelX, labelY)
            }
        }
    }
}

@Composable
private fun BufferingSpeedLabel(speedText: String) {
    Text(
        text = speedText,
        color = Color.White.copy(alpha = 0.92f),
        style = MaterialTheme.typography.labelSmall.copy(
            fontFeatureSettings = "tnum",
            shadow = Shadow(
                color = Color.Black.copy(alpha = 0.65f),
                offset = Offset(0f, 1f),
                blurRadius = 4f
            )
        ),
        textAlign = TextAlign.Center,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.widthIn(min = 56.dp)
    )
}

@Composable
internal fun HorizontalSeekPreviewOverlay(
    seekTargetMs: Long,
    seekStartMs: Long,
    progressState: PlaybackProgressState,
    isControllerVisible: Boolean,
    isFullscreen: Boolean,
    thumbDiameterDp: Float = DEFAULT_PROGRESS_THUMB_DIAMETER_DP,
    sliderContainerHeightDp: Float = 28f,
    miniOverlayHeightDp: Float = 0f,
    trackInsetDp: Float = resolveHorizontalSeekTrackInsetDp(isControllerVisible, isFullscreen),
    trackThumbDiameterDp: Float = if (!isControllerVisible && !isFullscreen) 0f else DEFAULT_PROGRESS_THUMB_DIAMETER_DP,
    modifier: Modifier = Modifier
) {
    val duration = progressState.durationMs
    if (duration <= 0L) return
    val fraction = (seekTargetMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    val bottomPadding = resolveHorizontalSeekBubbleBottomPaddingDp(
        isControllerVisible = isControllerVisible,
        isFullscreen = isFullscreen,
        thumbDiameterDp = thumbDiameterDp,
        sliderContainerHeightDp = sliderContainerHeightDp,
        miniOverlayHeightDp = miniOverlayHeightDp
    ).dp
    Layout(
        content = {
            SeekTimeBubble(
                // 场景 A（控制层呼出）与场景 C（横屏未呼出）页面已有绝对时间，只显示相对秒数；
                // 场景 B（竖屏未呼出）无任何时间文本，胶囊必须同时显示目标时间与相对秒数
                timeText = resolveSeekBubbleTimeText(
                    isControllerVisible = isControllerVisible,
                    isFullscreen = isFullscreen,
                    seekTargetMs = seekTargetMs
                ),
                deltaText = formatSeekDeltaSeconds(seekStartMs, seekTargetMs),
                modifier = Modifier.testTag(HORIZONTAL_SEEK_BUBBLE_TEST_TAG)
            )
        },
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = bottomPadding),
        measurePolicy = { measurables, constraints ->
            val bubble = measurables.firstOrNull()?.measure(Constraints())
            if (bubble == null) {
                // 横屏无 delta 时胶囊不渲染，保持高度 0，绝不回退显示绝对时间
                layout(constraints.maxWidth, 0) {}
            } else {
                // 与真实滑块共用几何：圆心 = 轨道左内缩 + 半径 + fraction * (轨道宽 - 指示点直径)
                // 轨道内缩与指示点直径由调用方按当前场景传入，避免与 MiniSeekBar/PlayerProgressSlider 漂移
                val trackInsetPx = trackInsetDp.dp.roundToPx()
                val trackWidth = (constraints.maxWidth - trackInsetPx * 2).coerceAtLeast(0)
                val thumbDiameterPx = trackThumbDiameterDp.dp.roundToPx()
                val thumbRadiusPx = thumbDiameterPx / 2f
                val travel = (trackWidth - thumbDiameterPx).coerceAtLeast(0)
                val centerX = trackInsetPx + (travel * fraction + thumbRadiusPx).roundToInt()
                // 胶囊在细进度条上方，水平方向允许越过轨道（不会遮挡两侧时间）；只按屏幕安全边距夹紧防裁切
                val screenInsetPx = PLAYER_SEEK_HORIZONTAL_INSET_DP.dp.roundToPx()
                val maxX = (constraints.maxWidth - bubble.width - screenInsetPx)
                    .coerceAtLeast(screenInsetPx)
                layout(constraints.maxWidth, bubble.height) {
                    val x = (centerX - bubble.width / 2).coerceIn(screenInsetPx, maxX)
                    bubble.placeRelative(x, 0)
                }
            }
        }
    )
}

@Composable
internal fun MiniSeekOverlay(
    progressState: PlaybackProgressState,
    overridePositionMs: Long?,
    cachedSlots: List<SegmentCacheState> = emptyList(),
    useActressAvatar: Boolean = false,
    actressAvatarUrls: List<String> = emptyList(),
    avatarSizeDp: Int = DEFAULT_PROGRESS_BAR_ACTRESS_AVATAR_DP,
    avatarDragZoomEnabled: Boolean = true,
    avatarBorderWidthDp: Float = DEFAULT_PROGRESS_BAR_AVATAR_BORDER_DP
) {
    if (progressState.durationMs <= 0L) return
    // 高度必须按「真的有头像 URL」预留：MiniSeekBar 内部同样用 activeAvatarUrl != null 决定滑块直径，
    // 只按设置判断会让细进度条比真实滑块高出一截。
    val hasActressAvatar = remember(useActressAvatar, actressAvatarUrls) {
        resolveActressThumbAvatarUrl(
            enabled = useActressAvatar,
            candidateAvatarUrls = actressAvatarUrls,
            failedUrls = emptySet()
        ) != null
    }
    val overlayHeight = resolveMiniSeekOverlayHeightDp(hasActressAvatar, avatarSizeDp).dp
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(overlayHeight)
            .background(
                Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.35f))
                )
            )
    ) {
        // 轨道两侧分别显示当前目标时间与总时间；tnum 防止拖动时数字宽度变化挤动轨道
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .align(Alignment.Center),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = formatDuration(overridePositionMs ?: progressState.positionMs),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = Color.White.copy(alpha = 0.9f)
            )
            Text(
                text = formatDuration(progressState.durationMs),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = Color.White.copy(alpha = 0.6f)
            )
        }
        MiniSeekBar(
            progressState = progressState,
            overridePositionMs = overridePositionMs,
            cachedSlots = cachedSlots,
            useActressAvatar = useActressAvatar,
            actressAvatarUrls = actressAvatarUrls,
            avatarSizeDp = avatarSizeDp,
            avatarDragZoomEnabled = avatarDragZoomEnabled,
            avatarBorderWidthDp = avatarBorderWidthDp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = resolveMiniSeekTrackInsetDp().dp,
                    vertical = 8.dp
                )
                .align(Alignment.Center)
        )
    }
}

/** 全屏且控件隐藏时，拖动只在底部显示的细进度条（不可交互，跟随预览位置，含缓存分片与女优头像指示点） */
@Composable
private fun MiniSeekBar(
    progressState: PlaybackProgressState,
    overridePositionMs: Long?,
    cachedSlots: List<SegmentCacheState> = emptyList(),
    useActressAvatar: Boolean = false,
    actressAvatarUrls: List<String> = emptyList(),
    avatarSizeDp: Int = DEFAULT_PROGRESS_BAR_ACTRESS_AVATAR_DP,
    avatarDragZoomEnabled: Boolean = true,
    avatarBorderWidthDp: Float = DEFAULT_PROGRESS_BAR_AVATAR_BORDER_DP,
    modifier: Modifier = Modifier
) {
    val safeDuration = progressState.durationMs.coerceAtLeast(1L)
    val position = overridePositionMs ?: progressState.positionMs
    val fraction = (position.toFloat() / safeDuration).coerceIn(0f, 1f)
    val buffered = (progressState.bufferedPositionMs.toFloat() / safeDuration).coerceIn(0f, 1f)
    var failedAvatarUrls by remember(actressAvatarUrls) { mutableStateOf(emptySet<String>()) }
    val activeAvatarUrl = remember(useActressAvatar, actressAvatarUrls, failedAvatarUrls) {
        resolveActressThumbAvatarUrl(
            enabled = useActressAvatar,
            candidateAvatarUrls = actressAvatarUrls,
            failedUrls = failedAvatarUrls
        )
    }
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val thumbSize = rememberProgressThumbSize(
        showingAvatar = activeAvatarUrl != null,
        avatarSizeDp = avatarSizeDp,
        isDragging = entered,
        dragZoomEnabled = avatarDragZoomEnabled,
        isMiniBar = true
    )
    val baseContainerHeight = if (activeAvatarUrl != null) {
        (avatarSizeDp - 2).coerceAtLeast(MIN_PROGRESS_BAR_ACTRESS_AVATAR_DP).dp
    } else {
        14.dp
    }
    val cacheColor = rememberPlayerCacheSegmentColor()
    val primaryColor = rememberPlayerActiveTrackColor()
    BoxWithConstraints(modifier = modifier.height(maxOf(24.dp, baseContainerHeight))) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .height(3.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.24f))
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (fraction > 0f) {
                    drawRect(
                        color = primaryColor,
                        topLeft = Offset.Zero,
                        size = Size(width = fraction * size.width, height = size.height)
                    )
                }
                drawPlayerTrackOverlays(
                    playFrac = fraction,
                    bufferedFraction = buffered,
                    cachedSlots = cachedSlots,
                    cacheColor = cacheColor
                )
            }
        }
        val thumbRadius = thumbSize / 2f
        val thumbOffsetX = (
            thumbRadius + (maxWidth - thumbSize).coerceAtLeast(0.dp) * fraction - thumbRadius
            ).coerceIn(0.dp, (maxWidth - thumbSize).coerceAtLeast(0.dp))
        PlayerProgressThumb(
            thumbSize = thumbSize,
            activeAvatarUrl = activeAvatarUrl,
            onAvatarLoadError = { failedUrl ->
                failedAvatarUrls = failedAvatarUrls + failedUrl
            },
            borderWidthDp = avatarBorderWidthDp,
            modifier = Modifier
                .testTag(MINI_SEEK_THUMB_TEST_TAG)
                .align(Alignment.CenterStart)
                .offset(x = thumbOffsetX)
        )
    }
}

/** 仪器测试用：未呼出-全屏细进度条头像/圆点，供胶囊对齐断言读取真实 bounds */
internal const val MINI_SEEK_THUMB_TEST_TAG = "mini-seek-thumb"

/** 仪器测试用：横滑 Seek 时间胶囊本体（含内边距），供间距断言读取真实底边 */
internal const val HORIZONTAL_SEEK_BUBBLE_TEST_TAG = "horizontal-seek-bubble"

/**
 * 竖屏未呼出时贴播放器下沿的细进度条：无圆点、无渐变、无两侧时间，只保留轨道与缓存分段，
 * 与横滑时间胶囊共同出现，让「未呼出也能看到拖到哪」在竖屏成立。
 */
@Composable
internal fun PortraitMiniSeekBar(
    progressState: PlaybackProgressState,
    overridePositionMs: Long?,
    cachedSlots: List<SegmentCacheState> = emptyList(),
    modifier: Modifier = Modifier
) {
    val safeDuration = progressState.durationMs.coerceAtLeast(1L)
    val position = overridePositionMs ?: progressState.positionMs
    val fraction = (position.toFloat() / safeDuration).coerceIn(0f, 1f)
    val buffered = (progressState.bufferedPositionMs.toFloat() / safeDuration).coerceIn(0f, 1f)
    val cacheColor = rememberPlayerCacheSegmentColor()
    val primaryColor = rememberPlayerActiveTrackColor()
    Canvas(
        modifier = modifier
            .testTag(PORTRAIT_MINI_SEEK_TEST_TAG)
            .fillMaxWidth()
            .height(PORTRAIT_MINI_SEEK_HEIGHT_DP.dp)
    ) {
        drawRect(color = Color.White.copy(alpha = 0.24f))
        if (fraction > 0f) {
            drawRect(
                color = primaryColor,
                topLeft = Offset.Zero,
                size = Size(width = fraction * size.width, height = size.height)
            )
        }
        drawPlayerTrackOverlays(
            playFrac = fraction,
            bufferedFraction = buffered,
            cachedSlots = cachedSlots,
            cacheColor = cacheColor
        )
    }
}

/** 仪器测试用：竖屏未呼出贴底细进度条，供场景 B 胶囊防遮挡断言读取真实 bounds */
internal const val PORTRAIT_MINI_SEEK_TEST_TAG = "portrait-mini-seek-bar"

/** 全屏锁定键：锁定时是唯一可点目标，点一下解锁 */
@Composable
private fun LockButton(
    locked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.45f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (locked) AppIcons.Lock else AppIcons.LockOpen,
            contentDescription = stringResource(
                if (locked) R.string.player_unlock else R.string.player_lock
            ),
            tint = Color.White,
            modifier = Modifier.size(AppIconSize.Inline)
        )
    }
}
