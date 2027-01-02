@file:OptIn(ExperimentalMaterial3Api::class)
package com.av123.video.ui.components.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.av123.video.R
import com.av123.video.data.model.Episode
import com.av123.video.data.net.NetworkType
import com.av123.video.data.prefs.formatPlaybackSpeed
import com.av123.video.ui.components.rememberSystemMotionEnabled
import com.av123.video.ui.icons.AppIconSize
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppTypeScale
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.formatDuration
import com.av123.video.ui.util.rememberAppHaptics
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 播放器控制层：顶部返回/标题 + 中央播放按钮 + 底部进度/倍速/音量/全屏。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerControls(
    title: String,
    isFullscreen: Boolean,
    isPlaying: Boolean,
    isEnded: Boolean,
    progressState: PlaybackProgressState,
    seekPreviewTargetMs: Long? = null,
    selectedSpeed: Float,
    availableTracks: List<VideoTrack>,
    selectedTrack: VideoTrack?,
    activeTrackHeight: Int = 0,
    episodes: List<Episode>,
    selectedEpisodeIndex: Int,
    abLoopState: AbLoopState = AbLoopState(),
    canEnterPip: Boolean = false,
    uiConfig: PlayerUiConfig = PlayerUiConfig(),
    uiCallbacks: PlayerUiCallbacks = PlayerUiCallbacks(),
    controlsCallbacks: PlayerControlsCallbacks = PlayerControlsCallbacks(),
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptics = rememberAppHaptics()
    val playDescription = stringResource(R.string.common_play)
    val pauseDescription = stringResource(R.string.common_pause)
    val exitFullscreenDescription = stringResource(R.string.player_exit_fullscreen)
    val enterFullscreenDescription = stringResource(R.string.player_enter_fullscreen)
    val muteDescription = stringResource(R.string.player_mute)
    val unmuteDescription = stringResource(R.string.player_unmute)
    val pipDescription = stringResource(R.string.player_pip)
    val trackAutoLabel = stringResource(R.string.player_track_auto)
    val hasExternalQualities = uiConfig.externalQualityOptions.isNotEmpty()
    val hasResolutionInfo = (uiConfig.showTrackButton && hasExternalQualities) ||
        shouldShowTrackButton(
            showTrackButton = uiConfig.showTrackButton,
            availableTrackCount = availableTracks.size,
            activeTrackHeight = activeTrackHeight
        )
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    val maxVolume = remember(audioManager) {
        audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    }
    var showSpeedSheet by remember { mutableStateOf(false) }
    var showTrackSheet by remember { mutableStateOf(false) }
    var showEpisodeSheet by remember { mutableStateOf(false) }
    var showAbRepeatSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var volume by remember {
        mutableIntStateOf(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC))
    }
    var lastNonZeroVolume by remember {
        mutableIntStateOf(volume.coerceAtLeast(0))
    }
    var isMuted by remember {
        mutableStateOf(audioManager.isStreamMute(AudioManager.STREAM_MUSIC))
    }

    LaunchedEffect(volume) {
        if (volume > 0) lastNonZeroVolume = volume
    }

    // 监听系统媒体音量与静音广播（兼容 Android 9+ 物理音量键变化），实时同步静音图标
    DisposableEffect(audioManager, context) {
        val syncVolume = {
            volume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            isMuted = audioManager.isStreamMute(AudioManager.STREAM_MUSIC)
        }
        syncVolume()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val streamType = intent?.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1) ?: -1
                if (isMusicVolumeBroadcast(intent?.action, streamType)) {
                    syncVolume()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(ACTION_VOLUME_CHANGED)
            addAction(ACTION_STREAM_MUTE_CHANGED)
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    val effectivelyMuted = isMuted || volume == 0

    LaunchedEffect(isFullscreen) {
        if (!isFullscreen) {
            showEpisodeSheet = false
            showSettingsSheet = false
            showAbRepeatSheet = false
        }
    }

    LaunchedEffect(uiConfig.showSpeedButton) {
        if (!uiConfig.showSpeedButton) showSpeedSheet = false
    }
    LaunchedEffect(uiConfig.showEpisodeButton) {
        if (!uiConfig.showEpisodeButton) showEpisodeSheet = false
    }
    LaunchedEffect(hasResolutionInfo) {
        if (!hasResolutionInfo) showTrackSheet = false
    }

    val popupVisibleChangeCallback by rememberUpdatedState(controlsCallbacks.onControlPopupVisibleChange)
    LaunchedEffect(
        showSpeedSheet,
        showTrackSheet,
        showEpisodeSheet,
        showAbRepeatSheet,
        showSettingsSheet
    ) {
        popupVisibleChangeCallback(
            showSpeedSheet ||
                showTrackSheet ||
                showEpisodeSheet ||
                showAbRepeatSheet ||
                showSettingsSheet
        )
    }

    // 设置面板打开时，返回键先关面板，不直接退出全屏；三类底部浮层由可聚焦弹层自行拦截返回键
    BackHandler(enabled = showSettingsSheet) {
        showSettingsSheet = false
    }

    DisposableEffect(Unit) {
        onDispose { popupVisibleChangeCallback(false) }
    }

    Box(modifier = modifier) {
        // 顶部渐变遮罩 + 标题/返回（全屏专属系统状态监听仅在此分支内组合）
        if (isFullscreen) {
            val systemMotionEnabled = rememberSystemMotionEnabled()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .background(
                        // 容器高度与渐变终点一致，底部才会真正过渡到全透明
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.68f),
                                Color.Transparent
                            ),
                            startY = 0f,
                            endY = with(LocalDensity.current) { 84.dp.toPx() }
                        )
                    )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 6.dp, top = 4.dp)
                ) {
                    // 居中时钟：独立放置在顶栏水平正中，让网速自然落在右侧最外缘
                    FullscreenClockLabel(
                        modifier = Modifier.align(Alignment.Center)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                haptics.tick()
                                controlsCallbacks.onTitleBack()
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.ArrowBack,
                                contentDescription = exitFullscreenDescription,
                                tint = Color.White,
                                modifier = Modifier.size(AppIconSize.Player)
                            )
                        }
                        Text(
                            text = title,
                            color = Color.White,
                            fontSize = AppTypeScale.Title,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 52.dp)
                                .then(
                                    if (systemMotionEnabled) {
                                        Modifier.basicMarquee(
                                            iterations = Int.MAX_VALUE,
                                            initialDelayMillis = 1200
                                        )
                                    } else {
                                        Modifier
                                    }
                                )
                        )
                        FullscreenSystemStatusRow(
                            canEnterPip = canEnterPip,
                            showNetworkSpeed = uiConfig.showNetworkSpeed,
                            onEnterPip = controlsCallbacks.onEnterPip,
                            onOpenSettings = {
                                haptics.tick()
                                showEpisodeSheet = false
                                showSpeedSheet = false
                                showTrackSheet = false
                                showAbRepeatSheet = false
                                showSettingsSheet = true
                            }
                        )
                    }
                }
            }
        }

        // 竖屏画面小，不放中心键；全屏常显播放/暂停（播完由居中重播按钮接管）
        if (isFullscreen && !isEnded) {
            CenterPlayButton(
                isPlaying = isPlaying,
                onClick = {
                    haptics.tick()
                    controlsCallbacks.onTogglePlay()
                },
                modifier = Modifier.align(Alignment.Center)
            )
        }

        // 底部控制栏：进度条置顶，按钮紧凑排列。
        // 渐变顶部保留一段透明带：居中的中央按钮即使与控制栏区域重叠，
        // 落在透明带内也不会被遮暗；深色段集中在进度条与按钮行所在的下半部分。
        // 终点跟随实际栏高（不写死 120dp）：竖屏控制栏压缩后高度不足 120dp，
        // 写死会让渐变在底部还没到最深就被截断，时间文字在亮画面上发灰。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0f to Color.Transparent,
                            0.34f to Color.Black.copy(alpha = 0.12f),
                            0.67f to Color.Black.copy(alpha = 0.55f),
                            1f to Color.Black.copy(alpha = 0.85f)
                        )
                    )
                )
                .padding(
                    start = (if (isFullscreen) {
                        PLAYER_CONTROLS_HORIZONTAL_INSET_FULLSCREEN_DP
                    } else {
                        PLAYER_CONTROLS_HORIZONTAL_INSET_PORTRAIT_DP
                    }).dp,
                    top = if (isFullscreen) 36.dp else 20.dp,
                    end = (if (isFullscreen) {
                        PLAYER_CONTROLS_HORIZONTAL_INSET_FULLSCREEN_DP
                    } else {
                        PLAYER_CONTROLS_HORIZONTAL_INSET_PORTRAIT_DP
                    }).dp,
                    // 竖屏整体下移：画面矮，控制栏贴住播放器下沿，时间行才不会被顶在画面中间
                    bottom = (if (isFullscreen) {
                        PLAYER_CONTROLS_BOTTOM_INSET_DP
                    } else {
                        PLAYER_CONTROLS_BOTTOM_INSET_PORTRAIT_DP
                    }).dp
                )
        ) {
            val resolvedAvatarSizeDp = if (isFullscreen) {
                uiConfig.progressBarActressAvatarSizeDp
            } else {
                resolvePortraitAvatarSizeDp(uiConfig.progressBarActressAvatarSizeDp)
            }
            val resolvedBorderWidthDp = if (isFullscreen || uiConfig.progressBarActressAvatarBorderDp <= 0f) {
                uiConfig.progressBarActressAvatarBorderDp
            } else {
                (uiConfig.progressBarActressAvatarBorderDp * 9f / 16f).coerceAtLeast(0.5f)
            }
            PlayerProgressSlider(
                progressState = progressState,
                overridePositionMs = seekPreviewTargetMs,
                onSeek = controlsCallbacks.onSeek,
                onDragStateChange = controlsCallbacks.onSeekDragStateChange,
                abLoopState = abLoopState,
                cachedSlots = uiConfig.cachedSlots,
                useActressAvatar = uiConfig.progressBarActressAvatarEnabled,
                actressAvatarUrls = uiConfig.actressAvatarUrls,
                avatarSizeDp = resolvedAvatarSizeDp,
                avatarDragZoomEnabled = uiConfig.progressBarActressAvatarDragZoomEnabled,
                avatarBorderWidthDp = resolvedBorderWidthDp,
                minContainerHeightDp = if (isFullscreen) {
                    PLAYER_SLIDER_CONTAINER_MIN_HEIGHT_DP.dp
                } else {
                    PLAYER_SLIDER_CONTAINER_MIN_HEIGHT_PORTRAIT_DP.dp
                }
            )

            val bottomIconButtonSize = if (isFullscreen) 36.dp else 32.dp
            val bottomPillGap = if (isFullscreen) 8.dp else 5.dp
            val actionRowHeight = if (isFullscreen) {
                PLAYER_CONTROLS_ACTION_ROW_HEIGHT_DP
            } else {
                PLAYER_CONTROLS_ACTION_ROW_HEIGHT_PORTRAIT_DP
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(actionRowHeight.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        haptics.tick()
                        controlsCallbacks.onTogglePlay()
                    },
                    modifier = Modifier.size(bottomIconButtonSize)
                ) {
                    Icon(
                        imageVector = if (isPlaying) AppIcons.Pause else AppIcons.PlayArrow,
                        contentDescription = if (isPlaying) pauseDescription else playDescription,
                        tint = Color.White,
                        modifier = Modifier.size(if (isFullscreen) 24.dp else 22.dp)
                    )
                }

                PlaybackTimeText(
                    progressState = progressState,
                    overridePositionMs = seekPreviewTargetMs
                )

                Spacer(modifier = Modifier.weight(1f))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(bottomPillGap),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (shouldShowAbRepeatButton(isFullscreen)) {
                        Box {
                            val abLabel = when {
                                abLoopState.isActive -> stringResource(R.string.player_ab_repeat)
                                abLoopState.pointAMs != null -> "A·${formatDuration(abLoopState.pointAMs)}"
                                else -> stringResource(R.string.player_ab_repeat)
                            }
                            PlayerControlPillButton(
                                text = abLabel,
                                active = showAbRepeatSheet || abLoopState.pointAMs != null,
                                onClick = {
                                    haptics.tick()
                                    showSpeedSheet = false
                                    showEpisodeSheet = false
                                    showTrackSheet = false
                                    showSettingsSheet = false
                                    showAbRepeatSheet = !showAbRepeatSheet
                                }
                            )
                            AbRepeatPopupMenu(
                                expanded = showAbRepeatSheet,
                                abLoopState = abLoopState,
                                onSetPointA = {
                                    controlsCallbacks.onSetAbPointA()
                                    showAbRepeatSheet = false
                                },
                                onSetPointB = {
                                    controlsCallbacks.onSetAbPointB()
                                    showAbRepeatSheet = false
                                },
                                onClear = {
                                    controlsCallbacks.onClearAbLoop()
                                    showAbRepeatSheet = false
                                },
                                onDismiss = { showAbRepeatSheet = false }
                            )
                        }
                    }

                    if (uiConfig.showSpeedButton) {
                        Box {
                            PlayerControlPillButton(
                                text = "${formatPlaybackSpeed(selectedSpeed)}x",
                                active = showSpeedSheet,
                                onClick = {
                                    haptics.tick()
                                    showAbRepeatSheet = false
                                    showEpisodeSheet = false
                                    showTrackSheet = false
                                    showSettingsSheet = false
                                    showSpeedSheet = !showSpeedSheet
                                }
                            )
                            SpeedPopupMenu(
                                expanded = showSpeedSheet,
                                selected = selectedSpeed,
                                speedOptions = uiConfig.speedOptions,
                                onSelected = {
                                    controlsCallbacks.onSpeedChange(it)
                                    showSpeedSheet = false
                                },
                                onDismiss = { showSpeedSheet = false }
                            )
                        }
                    }

                    // 选集：只在全屏、开启按钮显示、无外部清晰度列表且确实有多集时出现，与倍速/清晰度统一采用上方浮动选项卡
                    if (uiConfig.showEpisodeButton && isFullscreen && !hasExternalQualities && episodes.size > 1) {
                        Box {
                            PlayerControlPillButton(
                                text = stringResource(
                                    R.string.player_episodes_n, selectedEpisodeIndex + 1
                                ),
                                active = showEpisodeSheet,
                                onClick = {
                                    haptics.tick()
                                    showAbRepeatSheet = false
                                    showSpeedSheet = false
                                    showTrackSheet = false
                                    showSettingsSheet = false
                                    showEpisodeSheet = !showEpisodeSheet
                                }
                            )
                            EpisodePopupMenu(
                                expanded = showEpisodeSheet,
                                episodes = episodes,
                                selectedEpisodeIndex = selectedEpisodeIndex,
                                onSelectEpisode = { index ->
                                    uiCallbacks.onSelectEpisode(index)
                                    showEpisodeSheet = false
                                },
                                onDismiss = { showEpisodeSheet = false }
                            )
                        }
                    }

                    if (hasResolutionInfo) {
                        val qualityButtonLabel = if (hasExternalQualities) {
                            uiConfig.externalQualityOptions
                                .firstOrNull { it.index == uiConfig.selectedExternalQualityIndex }
                                ?.label
                                ?: resolveAutoTrackButtonLabel(
                                    selectedTrack = selectedTrack,
                                    activeHeight = activeTrackHeight,
                                    autoFallbackLabel = trackAutoLabel
                                )
                        } else {
                            resolveAutoTrackButtonLabel(
                                selectedTrack = selectedTrack,
                                activeHeight = activeTrackHeight,
                                autoFallbackLabel = trackAutoLabel
                            )
                        }
                        Box {
                            PlayerControlPillButton(
                                text = qualityButtonLabel,
                                active = showTrackSheet,
                                maxWidth = if (isFullscreen) 96.dp else 72.dp,
                                onClick = {
                                    haptics.tick()
                                    showAbRepeatSheet = false
                                    showSpeedSheet = false
                                    showEpisodeSheet = false
                                    showSettingsSheet = false
                                    showTrackSheet = !showTrackSheet
                                }
                            )
                            TrackPopupMenu(
                                expanded = showTrackSheet,
                                tracks = availableTracks,
                                selected = selectedTrack,
                                activeHeight = activeTrackHeight,
                                onSelected = {
                                    controlsCallbacks.onTrackSelected(it)
                                    showTrackSheet = false
                                },
                                onDismiss = { showTrackSheet = false },
                                externalQualityOptions = uiConfig.externalQualityOptions,
                                selectedExternalQualityIndex = uiConfig.selectedExternalQualityIndex,
                                onExternalQualitySelected = { index ->
                                    uiCallbacks.onExternalQualitySelected(index)
                                    showTrackSheet = false
                                }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(if (isFullscreen) 4.dp else 2.dp))

                IconButton(
                    onClick = {
                        // 点击音量按钮直接切换静音 / 取消静音；具体音量大小由全屏右侧上下滑动手势调节
                        haptics.tick()
                        when (
                            val action = resolveVolumeMuteToggle(
                                currentVolume = volume,
                                isMuted = isMuted,
                                lastNonZeroVolume = lastNonZeroVolume,
                                maxVolume = maxVolume
                            )
                        ) {
                            VolumeMuteAction.MuteStream -> {
                                if (volume > 0) lastNonZeroVolume = volume
                                audioManager.adjustStreamVolume(
                                    AudioManager.STREAM_MUSIC,
                                    AudioManager.ADJUST_MUTE,
                                    0
                                )
                                isMuted = true
                            }

                            is VolumeMuteAction.Unmute -> {
                                audioManager.adjustStreamVolume(
                                    AudioManager.STREAM_MUSIC,
                                    AudioManager.ADJUST_UNMUTE,
                                    0
                                )
                                action.restoreVolume?.let { restored ->
                                    audioManager.setStreamVolume(
                                        AudioManager.STREAM_MUSIC,
                                        restored,
                                        0
                                    )
                                    volume = restored
                                }
                                isMuted = audioManager.isStreamMute(AudioManager.STREAM_MUSIC)
                            }
                        }
                    },
                    modifier = Modifier.size(bottomIconButtonSize)
                ) {
                    Icon(
                        imageVector = if (effectivelyMuted) AppIcons.VolumeOff else AppIcons.VolumeUp,
                        contentDescription = if (effectivelyMuted) unmuteDescription else muteDescription,
                        tint = Color.White,
                        modifier = Modifier.size(if (isFullscreen) 20.dp else 19.dp)
                    )
                }

                if (!isFullscreen && canEnterPip) {
                    IconButton(
                        onClick = {
                            haptics.tick()
                            controlsCallbacks.onEnterPip()
                        },
                        modifier = Modifier.size(bottomIconButtonSize)
                    ) {
                        Icon(
                            imageVector = AppIcons.PictureInPictureAlt,
                            contentDescription = pipDescription,
                            tint = Color.White,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                IconButton(
                    onClick = {
                        haptics.tick()
                        controlsCallbacks.onToggleFullscreen()
                    },
                    modifier = Modifier.size(bottomIconButtonSize)
                ) {
                    Icon(
                        imageVector = if (isFullscreen)
                            AppIcons.FullscreenExit else AppIcons.Fullscreen,
                        contentDescription = if (isFullscreen) exitFullscreenDescription
                        else enterFullscreenDescription,
                        tint = Color.White,
                        modifier = Modifier.size(if (isFullscreen) 21.dp else 20.dp)
                    )
                }
            }
        }

        // 全屏设置：右侧滑出面板 + 可点关闭的遮罩
        PlayerSideSheetDrawer(
            visible = showSettingsSheet,
            onDismiss = { showSettingsSheet = false },
            modifier = Modifier.align(Alignment.CenterEnd)
        ) {
            SettingsSheet(
                uiConfig = uiConfig,
                uiCallbacks = uiCallbacks,
                onShowStats = {
                    showSettingsSheet = false
                    controlsCallbacks.onShowPlaybackStats()
                },
                onDismiss = { showSettingsSheet = false }
            )
        }
    }
}

/** 全屏顶栏居中时钟：仅在全屏模式下组合，避免无谓后台定时刷新。 */
@Composable
private fun FullscreenClockLabel(modifier: Modifier = Modifier) {
    val timeFormatter = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    var timeText by remember { mutableStateOf(timeFormatter.format(Date())) }
    LaunchedEffect(timeFormatter) {
        while (true) {
            timeText = timeFormatter.format(Date())
            delay(30_000)
        }
    }
    Text(
        text = timeText,
        color = Color.White.copy(alpha = 0.9f),
        style = TextStyle(
            fontSize = AppTypeScale.Caption,
            fontWeight = FontWeight.Medium,
            fontFeatureSettings = "tnum"
        ),
        maxLines = 1,
        modifier = modifier
    )
}

/**
 * 全屏顶栏右侧状态与操作栏（网速 / 网络 / 电量 + 画中画 / 设置按钮）：
 * 仅在全屏模式下组合，竖屏小窗播放时不注册系统监听与定时协程。
 */
@Composable
private fun FullscreenSystemStatusRow(
    canEnterPip: Boolean,
    showNetworkSpeed: Boolean,
    onEnterPip: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val haptics = rememberAppHaptics()
    val speedText = rememberNetworkSpeedText(enabled = showNetworkSpeed)

    val connectivityManager = remember(context) {
        context.getSystemService(ConnectivityManager::class.java)
    }
    var networkType by remember {
        mutableStateOf(
            networkTypeOf(
                connectivityManager?.activeNetwork?.let {
                    connectivityManager.getNetworkCapabilities(it)
                }
            )
        )
    }
    DisposableEffect(connectivityManager) {
        val cm = connectivityManager
        if (cm == null) {
            onDispose { }
        } else {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    networkType = networkTypeOf(caps)
                }

                override fun onLost(network: Network) {
                    networkType = networkTypeOf(
                        cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
                    )
                }
            }
            val registered = runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess
            onDispose {
                if (registered) {
                    runCatching { cm.unregisterNetworkCallback(callback) }
                }
            }
        }
    }

    var batteryLevel by remember {
        mutableIntStateOf(
            (context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager)
                ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                ?: 100
        )
    }
    var charging by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                if (level >= 0 && scale > 0) batteryLevel = level * 100 / scale
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 状态信息组：按墨水边缘光学间距排布（组内 ~5-6dp，组间 ~10-14dp）
        if (showNetworkSpeed && speedText != null) {
            Box(
                modifier = Modifier.width(54.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                Text(
                    text = speedText,
                    color = Color.White.copy(alpha = 0.9f),
                    style = TextStyle(
                        fontSize = AppTypeScale.Caption,
                        fontWeight = FontWeight.Medium,
                        fontFeatureSettings = "tnum"
                    ),
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    softWrap = false
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
        }
        NetworkGlyph(networkType = networkType)
        // 电池矢量左右自带约 4.5dp 透明留白：左侧补 6dp → 净距 ~10.5dp；右侧不加 Spacer → 净距 ~4.5-5dp
        Spacer(modifier = Modifier.width(6.dp))
        BatteryGlyph(level = batteryLevel, charging = charging)
        Text(
            text = "$batteryLevel%",
            color = if (!charging && batteryLevel <= 15) Color(0xFFFF6B6B)
            else Color.White.copy(alpha = 0.9f),
            style = TextStyle(
                fontSize = AppTypeScale.Caption,
                fontWeight = FontWeight.Medium,
                fontFeatureSettings = "tnum"
            ),
            maxLines = 1
        )
        // 与操作按钮组拉开 13dp 净距（6dp + 34dp 按钮单侧 7dp 留白）
        Spacer(modifier = Modifier.width(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (canEnterPip) {
                IconButton(
                    onClick = {
                        haptics.tick()
                        onEnterPip()
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.PictureInPictureAlt,
                        contentDescription = stringResource(R.string.player_pip),
                        tint = Color.White,
                        modifier = Modifier.size(AppIconSize.Inline)
                    )
                }
            }
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = AppIcons.Settings,
                    contentDescription = stringResource(R.string.player_settings),
                    tint = Color.White,
                    modifier = Modifier.size(AppIconSize.Inline)
                )
            }
        }
    }
}

private fun networkTypeOf(caps: NetworkCapabilities?): NetworkType = when {
    caps == null -> NetworkType.NONE
    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkType.WIFI
    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkType.ETHERNET
    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkType.CELLULAR
    caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> NetworkType.VPN
    else -> NetworkType.OTHER
}

@Composable
private fun PlayerSideSheetDrawer(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(Motion.Overlay),
        exit = fadeOut(Motion.Overlay)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.35f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        )
    }
    AnimatedVisibility(
        visible = visible,
        enter = slideInHorizontally(Motion.overlay<IntOffset>()) { it } +
            fadeIn(Motion.Overlay),
        exit = slideOutHorizontally(Motion.overlay<IntOffset>()) { it } +
            fadeOut(Motion.Overlay),
        modifier = modifier
    ) {
        content()
    }
}

/** 网络状态裸图标：采用 Material Symbols 标准图标，尺寸略小于竖长电池以保持视觉比例协调 */
@Composable
private fun NetworkGlyph(networkType: NetworkType) {
    val icon = when (networkType) {
        NetworkType.WIFI -> AppIcons.Wifi
        NetworkType.CELLULAR -> AppIcons.SignalCellularAlt
        NetworkType.ETHERNET -> AppIcons.SettingsEthernet
        NetworkType.VPN -> AppIcons.VpnLock
        NetworkType.OTHER -> AppIcons.DeviceHub
        NetworkType.NONE -> AppIcons.WifiOff
    }
    val descriptionRes = when (networkType) {
        NetworkType.WIFI -> R.string.diagnostics_net_wifi
        NetworkType.CELLULAR -> R.string.diagnostics_net_cellular
        NetworkType.ETHERNET -> R.string.diagnostics_net_ethernet
        NetworkType.VPN -> R.string.diagnostics_net_vpn
        NetworkType.OTHER -> R.string.diagnostics_net_other
        NetworkType.NONE -> R.string.diagnostics_net_none
    }
    Icon(
        imageVector = icon,
        contentDescription = stringResource(descriptionRes),
        tint = if (networkType == NetworkType.NONE) Color.White.copy(alpha = 0.55f)
        else Color.White.copy(alpha = 0.9f),
        modifier = Modifier.size(16.dp)
    )
}

@Composable
private fun BatteryGlyph(level: Int, charging: Boolean) {
    val icon = when {
        charging -> AppIcons.BatteryChargingFull
        level >= 95 -> AppIcons.BatteryFull
        level >= 80 -> AppIcons.Battery6Bar
        level >= 65 -> AppIcons.Battery5Bar
        level >= 50 -> AppIcons.Battery4Bar
        level >= 35 -> AppIcons.Battery3Bar
        level >= 20 -> AppIcons.Battery2Bar
        level >= 10 -> AppIcons.Battery1Bar
        level >= 5 -> AppIcons.Battery0Bar
        else -> AppIcons.BatteryAlert
    }
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = when {
            charging -> Color(0xFF6EDC8A)
            level <= 15 -> Color(0xFFFF6B6B)
            else -> Color.White.copy(alpha = 0.9f)
        },
        modifier = Modifier.size(AppIconSize.Compact)
    )
}

/** 播放器居中操作图标：纯白裸图标，按压轻微回弹 */
@Composable
private fun CenterIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.90f else 1f,
        animationSpec = Motion.PressSpring,
        label = "centerIconScale"
    )
    Box(
        modifier = modifier
            .size(56.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(AppIconSize.Hero)
        )
    }
}

/** 居中的播放/暂停键 */
@Composable
private fun CenterPlayButton(
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val description = stringResource(
        if (isPlaying) R.string.common_pause else R.string.common_play
    )
    CenterIconButton(
        icon = if (isPlaying) AppIcons.Pause else AppIcons.PlayArrow,
        contentDescription = description,
        onClick = onClick,
        modifier = modifier
    )
}

/** 播完（最后一集/关闭自动连播）的居中重播按钮：无圈图标 + 重播文字 */
@Composable
internal fun ReplayEndedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val replayDescription = stringResource(R.string.player_replay)
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CenterIconButton(
            icon = AppIcons.Replay,
            contentDescription = replayDescription,
            onClick = onClick
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = replayDescription,
            color = Color.White,
            style = TextStyle(
                fontSize = AppTypeScale.Label,
                fontWeight = FontWeight.Medium,
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.65f),
                    offset = Offset(0f, 1.5f),
                    blurRadius = 6f
                )
            )
        )
    }
}
