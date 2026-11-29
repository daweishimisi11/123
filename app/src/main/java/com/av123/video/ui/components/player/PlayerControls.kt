@file:OptIn(ExperimentalMaterial3Api::class)
package com.av123.video.ui.components.player

import com.av123.video.ui.icons.AppIconSize
import com.av123.video.ui.icons.AppIcons

import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.AppTypeScale
import com.av123.video.ui.util.rememberAppHaptics
import com.av123.video.ui.theme.Motion

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.graphics.Rect
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.av123.video.MainActivity
import com.av123.video.R
import com.av123.video.data.model.Episode
import com.av123.video.data.playback.SegmentCacheState
import com.av123.video.data.prefs.AVAILABLE_PLAYBACK_SPEEDS
import com.av123.video.data.prefs.DEFAULT_PLAYBACK_SPEEDS
import com.av123.video.data.prefs.VideoBackBufferSize
import com.av123.video.data.prefs.VideoBufferSize
import com.av123.video.data.prefs.formatPlaybackSpeed
import com.av123.video.data.prefs.togglePlaybackSpeedOption
import com.av123.video.ui.util.AppLog
import com.av123.video.ui.util.findActivity
import com.av123.video.ui.util.formatDuration
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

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
    position: Long,
    duration: Long,
    bufferedPosition: Long,
    selectedSpeed: Float,
    availableTracks: List<VideoTrack>,
    selectedTrack: VideoTrack?,
    activeTrackHeight: Int = 0,
    episodes: List<Episode>,
    selectedEpisodeIndex: Int,
    onTitleBack: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    onSeek: (Long) -> Unit,
    onSeekDragStateChange: (Boolean) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onTrackSelected: (VideoTrack?) -> Unit,
    onSelectEpisode: (Int) -> Unit,
    onControlPopupVisibleChange: (Boolean) -> Unit,
    onToggleFullscreen: () -> Unit,
    onShowPlaybackStats: () -> Unit,
    autoPlayNext: Boolean,
    onAutoPlayNextChange: (Boolean) -> Unit,
    flipToExitEnabled: Boolean,
    onFlipToExitChange: (Boolean) -> Unit,
    showBufferHealth: Boolean = false,
    onShowBufferHealthChange: (Boolean) -> Unit = {},
    wifiBufferSize: VideoBufferSize = VideoBufferSize.DEFAULT_WIFI,
    onWifiBufferSizeChange: (VideoBufferSize) -> Unit = {},
    cellularBufferSize: VideoBufferSize = VideoBufferSize.DEFAULT_CELLULAR,
    onCellularBufferSizeChange: (VideoBufferSize) -> Unit = {},
    backBufferSize: VideoBackBufferSize = VideoBackBufferSize.DEFAULT,
    onBackBufferSizeChange: (VideoBackBufferSize) -> Unit = {},
    abLoopState: AbLoopState = AbLoopState(),
    onSetAbPointA: () -> Unit = {},
    onSetAbPointB: () -> Unit = {},
    onClearAbLoop: () -> Unit = {},
    showSpeedButton: Boolean = true,
    onShowSpeedButtonChange: (Boolean) -> Unit = {},
    showEpisodeButton: Boolean = true,
    onShowEpisodeButtonChange: (Boolean) -> Unit = {},
    showTrackButton: Boolean = true,
    onShowTrackButtonChange: (Boolean) -> Unit = {},
    speedOptions: List<Float> = DEFAULT_PLAYBACK_SPEEDS,
    onSpeedOptionsChange: (List<Float>) -> Unit = {},
    cachedSlots: List<SegmentCacheState> = emptyList(),
    isCachePinned: Boolean = false,
    onTogglePinCache: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptics = rememberAppHaptics()
    val playDescription = stringResource(R.string.common_play)
    val pauseDescription = stringResource(R.string.common_pause)
    val exitFullscreenDescription = stringResource(R.string.player_exit_fullscreen)
    val enterFullscreenDescription = stringResource(R.string.player_enter_fullscreen)
    val seekBackDescription = stringResource(R.string.player_seek_back)
    val seekForwardDescription = stringResource(R.string.player_seek_forward)
    val muteDescription = stringResource(R.string.player_mute)
    val unmuteDescription = stringResource(R.string.player_unmute)
    val trackAutoLabel = stringResource(R.string.player_track_auto)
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
            showTrackSheet = false
        }
    }

    LaunchedEffect(showSpeedButton) {
        if (!showSpeedButton) showSpeedSheet = false
    }
    LaunchedEffect(showEpisodeButton) {
        if (!showEpisodeButton) showEpisodeSheet = false
    }
    LaunchedEffect(showTrackButton) {
        if (!showTrackButton) showTrackSheet = false
    }

    LaunchedEffect(
        showSpeedSheet,
        showTrackSheet,
        showEpisodeSheet,
        showAbRepeatSheet,
        showSettingsSheet
    ) {
        onControlPopupVisibleChange(
            showSpeedSheet ||
                showTrackSheet ||
                showEpisodeSheet ||
                showAbRepeatSheet ||
                showSettingsSheet
        )
    }

    // 全屏顶栏状态胶囊：时间 / 网络 / 电量
    var timeText by remember {
        mutableStateOf(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()))
    }
    LaunchedEffect(Unit) {
        while (true) {
            timeText = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            delay(30_000)
        }
    }

    val connectivityManager = remember(context) {
        context.getSystemService(ConnectivityManager::class.java)
    }
    fun networkLabelOf(caps: NetworkCapabilities?): String = when {
        caps == null -> "离线"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WiFi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "数据"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "有线"
        else -> "在线"
    }
    var networkLabel by remember {
        mutableStateOf(
            networkLabelOf(
                connectivityManager.getNetworkCapabilities(connectivityManager.activeNetwork)
            )
        )
    }
    DisposableEffect(connectivityManager) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                networkLabel = networkLabelOf(caps)
            }

            override fun onLost(network: Network) {
                networkLabel = networkLabelOf(
                    connectivityManager.getNetworkCapabilities(connectivityManager.activeNetwork)
                )
            }
        }
        runCatching { connectivityManager.registerDefaultNetworkCallback(callback) }
        onDispose { runCatching { connectivityManager.unregisterNetworkCallback(callback) } }
    }

    var batteryLevel by remember {
        mutableIntStateOf(
            (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
                .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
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
        onDispose { context.unregisterReceiver(receiver) }
    }

    // 设置面板打开时，返回键先关面板，不直接退出全屏；三类底部浮层由 Popup(focusable=true) 自行拦截返回键
    BackHandler(enabled = showSettingsSheet) {
        showSettingsSheet = false
    }

    DisposableEffect(Unit) {
        onDispose { onControlPopupVisibleChange(false) }
    }

    Box(modifier = modifier) {
        // 顶部渐变遮罩 + 标题/返回
        if (isFullscreen) {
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 8.dp, top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            haptics.tick()
                            onTitleBack()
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
                        modifier = Modifier.weight(1f)
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = timeText,
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = AppTypeScale.Caption,
                            fontWeight = FontWeight.Medium
                        )
                        NetworkPill(label = networkLabel)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BatteryGlyph(level = batteryLevel, charging = charging)
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = "$batteryLevel%",
                                color = Color.White.copy(alpha = 0.82f),
                                fontSize = AppTypeScale.Caption
                            )
                        }
                        IconButton(
                            onClick = {
                                haptics.tick()
                                showEpisodeSheet = false
                                showSpeedSheet = false
                                showTrackSheet = false
                                showAbRepeatSheet = false
                                showSettingsSheet = true
                            },
                            modifier = Modifier.size(40.dp)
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
        }

        // 竖屏画面小，不放中心键；全屏常显播放/暂停（播完由居中重播按钮接管）
        if (isFullscreen && !isEnded) {
            CenterPlayButton(
                isPlaying = isPlaying,
                onClick = {
                    haptics.tick()
                    onTogglePlay()
                },
                modifier = Modifier.align(Alignment.Center)
            )
        }

        // 底部控制栏：进度条置顶，按钮紧凑排列。
        // 渐变顶部保留约 40dp 透明带：居中的中央按钮即使与控制栏区域重叠，
        // 落在透明带内也不会被遮暗；深色段集中在进度条与按钮行所在的下半部分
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
                        ),
                        startY = 0f,
                        endY = with(LocalDensity.current) { 120.dp.toPx() }
                    )
                )
                .padding(start = 12.dp, top = 36.dp, end = 12.dp, bottom = 8.dp)
        ) {
            PlayerProgressSlider(
                position = position,
                duration = duration,
                bufferedPosition = bufferedPosition,
                onSeek = onSeek,
                onDragStateChange = onSeekDragStateChange,
                abLoopState = abLoopState,
                cachedSlots = cachedSlots
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        haptics.tick()
                        onTogglePlay()
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = if (isPlaying) AppIcons.Pause else AppIcons.PlayArrow,
                        contentDescription = if (isPlaying) pauseDescription else playDescription,
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }

                Text(
                    text = formatDuration(position),
                    color = Color.White,
                    fontSize = AppTypeScale.Label,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = " / ${formatDuration(duration)}",
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = AppTypeScale.Label
                )

                Spacer(modifier = Modifier.weight(1f))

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
                            onSetAbPointA()
                            showAbRepeatSheet = false
                        },
                        onSetPointB = {
                            onSetAbPointB()
                            showAbRepeatSheet = false
                        },
                        onClear = {
                            onClearAbLoop()
                            showAbRepeatSheet = false
                        },
                        onDismiss = { showAbRepeatSheet = false }
                    )
                }

                if (showSpeedButton) {
                    Spacer(modifier = Modifier.width(8.dp))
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
                            speedOptions = speedOptions,
                            onSelected = {
                                onSpeedChange(it)
                                showSpeedSheet = false
                            },
                            onDismiss = { showSpeedSheet = false }
                        )
                    }
                }

                // 选集：只在全屏、开启按钮显示且确实有多集时出现，与倍速/清晰度统一采用上方浮动选项卡
                if (showEpisodeButton && isFullscreen && episodes.size > 1) {
                    Spacer(modifier = Modifier.width(8.dp))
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
                                onSelectEpisode(index)
                                showEpisodeSheet = false
                            },
                            onDismiss = { showEpisodeSheet = false }
                        )
                    }
                }

                if (showTrackButton && isFullscreen && availableTracks.isNotEmpty()) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Box {
                        PlayerControlPillButton(
                            text = resolveAutoTrackButtonLabel(
                                selectedTrack = selectedTrack,
                                activeHeight = activeTrackHeight,
                                autoFallbackLabel = trackAutoLabel
                            ),
                            active = showTrackSheet,
                            maxWidth = 96.dp,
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
                                onTrackSelected(it)
                                showTrackSheet = false
                            },
                            onDismiss = { showTrackSheet = false }
                        )
                    }
                }

                Spacer(modifier = Modifier.width(4.dp))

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
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = if (effectivelyMuted) AppIcons.VolumeOff else AppIcons.VolumeUp,
                        contentDescription = if (effectivelyMuted) unmuteDescription else muteDescription,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(
                    onClick = {
                        haptics.tick()
                        onToggleFullscreen()
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = if (isFullscreen)
                            AppIcons.FullscreenExit else AppIcons.Fullscreen,
                        contentDescription = if (isFullscreen) exitFullscreenDescription
                        else enterFullscreenDescription,
                        tint = Color.White,
                        modifier = Modifier.size(21.dp)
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
                showSpeedButton = showSpeedButton,
                onShowSpeedButtonChange = onShowSpeedButtonChange,
                showEpisodeButton = showEpisodeButton,
                onShowEpisodeButtonChange = onShowEpisodeButtonChange,
                showTrackButton = showTrackButton,
                onShowTrackButtonChange = onShowTrackButtonChange,
                speedOptions = speedOptions,
                onSpeedOptionsChange = onSpeedOptionsChange,
                isCachePinned = isCachePinned,
                onTogglePinCache = onTogglePinCache,
                onShowStats = {
                    showSettingsSheet = false
                    onShowPlaybackStats()
                },
                onDismiss = { showSettingsSheet = false }
            )
        }
    }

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

private enum class PlayerSettingsPage { MAIN, BUFFER, BUTTONS, SPEEDS }

/** 全屏设置：右侧滑出面板，倍速 / 选集 / 清晰度均由底栏对应浮动选项卡控制 */
@Composable
internal fun SettingsSheet(
    autoPlayNext: Boolean,
    onAutoPlayNextChange: (Boolean) -> Unit,
    flipToExitEnabled: Boolean,
    onFlipToExitChange: (Boolean) -> Unit,
    showBufferHealth: Boolean = false,
    onShowBufferHealthChange: (Boolean) -> Unit = {},
    wifiBufferSize: VideoBufferSize = VideoBufferSize.DEFAULT_WIFI,
    onWifiBufferSizeChange: (VideoBufferSize) -> Unit = {},
    cellularBufferSize: VideoBufferSize = VideoBufferSize.DEFAULT_CELLULAR,
    onCellularBufferSizeChange: (VideoBufferSize) -> Unit = {},
    backBufferSize: VideoBackBufferSize = VideoBackBufferSize.DEFAULT,
    onBackBufferSizeChange: (VideoBackBufferSize) -> Unit = {},
    showSpeedButton: Boolean = true,
    onShowSpeedButtonChange: (Boolean) -> Unit = {},
    showEpisodeButton: Boolean = true,
    onShowEpisodeButtonChange: (Boolean) -> Unit = {},
    showTrackButton: Boolean = true,
    onShowTrackButtonChange: (Boolean) -> Unit = {},
    speedOptions: List<Float> = DEFAULT_PLAYBACK_SPEEDS,
    onSpeedOptionsChange: (List<Float>) -> Unit = {},
    isCachePinned: Boolean = false,
    onTogglePinCache: () -> Unit = {},
    onShowStats: () -> Unit,
    onDismiss: () -> Unit
) {
    var currentPage by remember { mutableStateOf(PlayerSettingsPage.MAIN) }

    BackHandler(enabled = currentPage != PlayerSettingsPage.MAIN) {
        currentPage = PlayerSettingsPage.MAIN
    }

    Column(
        modifier = Modifier
            .width(280.dp)
            .fillMaxHeight()
            .background(Color(0xFF171214))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        when (currentPage) {
            PlayerSettingsPage.MAIN -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.player_settings_title),
                        color = Color.White,
                        fontSize = AppTypeScale.BodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = AppIcons.Close,
                            contentDescription = stringResource(R.string.common_close),
                            tint = Color.White.copy(alpha = 0.8f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                SettingsSheetDivider()
                SettingsSheetSwitchRow(
                    label = stringResource(R.string.profile_auto_next),
                    checked = autoPlayNext,
                    onCheckedChange = onAutoPlayNextChange
                )
                SettingsSheetDivider()
                SettingsSheetSwitchRow(
                    label = stringResource(R.string.profile_flip_to_exit),
                    checked = flipToExitEnabled,
                    onCheckedChange = onFlipToExitChange
                )
                SettingsSheetDivider()
                SettingsSheetSwitchRow(
                    label = stringResource(R.string.player_settings_buffer_health),
                    checked = showBufferHealth,
                    onCheckedChange = onShowBufferHealthChange
                )
                SettingsSheetDivider()
                val enabledCount = listOf(
                    showSpeedButton,
                    showEpisodeButton,
                    showTrackButton
                ).count { it }
                SettingsSheetRow(
                    label = stringResource(R.string.player_settings_buttons),
                    value = when (enabledCount) {
                        3 -> stringResource(R.string.profile_player_buttons_all)
                        0 -> stringResource(R.string.profile_player_buttons_none)
                        else -> "$enabledCount/3"
                    },
                    onClick = { currentPage = PlayerSettingsPage.BUTTONS }
                )
                SettingsSheetDivider()
                SettingsSheetRow(
                    label = stringResource(R.string.profile_speed_options),
                    value = stringResource(
                        R.string.player_settings_speed_options_count,
                        speedOptions.size
                    ),
                    onClick = { currentPage = PlayerSettingsPage.SPEEDS }
                )
                SettingsSheetDivider()
                SettingsSheetRow(
                    label = stringResource(R.string.player_settings_buffer_size),
                    value = stringResource(
                        R.string.player_settings_buffer_compact_summary,
                        wifiBufferSize.maxSeconds,
                        cellularBufferSize.maxSeconds,
                        backBufferShortLabel(backBufferSize)
                    ),
                    onClick = { currentPage = PlayerSettingsPage.BUFFER }
                )
                SettingsSheetDivider()
                SettingsSheetSwitchRow(
                    label = stringResource(R.string.player_settings_pin_cache),
                    checked = isCachePinned,
                    onCheckedChange = { onTogglePinCache() }
                )
                SettingsSheetDivider()
                SettingsSheetRow(
                    label = stringResource(R.string.player_menu_stats),
                    onClick = onShowStats
                )
            }

            PlayerSettingsPage.BUFFER -> {
                SettingsSheetSubHeader(
                    title = stringResource(R.string.player_settings_buffer_size),
                    onBack = { currentPage = PlayerSettingsPage.MAIN },
                    onDismiss = onDismiss
                )
                Spacer(modifier = Modifier.height(10.dp))
                SettingsSheetBufferGroup(
                    icon = AppIcons.Wifi,
                    title = stringResource(R.string.profile_buffer_network_wifi),
                    selected = wifiBufferSize,
                    onSelect = onWifiBufferSizeChange
                )
                Spacer(modifier = Modifier.height(14.dp))
                SettingsSheetDivider()
                Spacer(modifier = Modifier.height(14.dp))
                SettingsSheetBufferGroup(
                    icon = AppIcons.SignalCellularAlt,
                    title = stringResource(R.string.profile_buffer_network_cellular),
                    selected = cellularBufferSize,
                    onSelect = onCellularBufferSizeChange
                )
                Spacer(modifier = Modifier.height(14.dp))
                SettingsSheetDivider()
                Spacer(modifier = Modifier.height(14.dp))
                SettingsSheetBackBufferGroup(
                    selected = backBufferSize,
                    onSelect = onBackBufferSizeChange
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.player_settings_buffer_auto_note),
                    color = Color.White.copy(alpha = 0.48f),
                    fontSize = AppTypeScale.Caption,
                    lineHeight = 16.sp
                )
            }

            PlayerSettingsPage.BUTTONS -> {
                SettingsSheetSubHeader(
                    title = stringResource(R.string.profile_player_buttons),
                    onBack = { currentPage = PlayerSettingsPage.MAIN },
                    onDismiss = onDismiss
                )
                Spacer(modifier = Modifier.height(6.dp))
                SettingsSheetDivider()
                SettingsSheetSwitchRow(
                    label = stringResource(R.string.player_button_speed),
                    checked = showSpeedButton,
                    onCheckedChange = onShowSpeedButtonChange
                )
                SettingsSheetDivider()
                SettingsSheetSwitchRow(
                    label = stringResource(R.string.player_button_episode),
                    checked = showEpisodeButton,
                    onCheckedChange = onShowEpisodeButtonChange
                )
                SettingsSheetDivider()
                SettingsSheetSwitchRow(
                    label = stringResource(R.string.player_button_track),
                    checked = showTrackButton,
                    onCheckedChange = onShowTrackButtonChange
                )
            }

            PlayerSettingsPage.SPEEDS -> {
                SettingsSheetSubHeader(
                    title = stringResource(R.string.profile_speed_options),
                    onBack = { currentPage = PlayerSettingsPage.MAIN },
                    onDismiss = onDismiss
                )
                Spacer(modifier = Modifier.height(10.dp))
                AVAILABLE_PLAYBACK_SPEEDS.chunked(3).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        row.forEach { speed ->
                            val isSelected = speedOptions.any {
                                kotlin.math.abs(it - speed) < 0.001f
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(34.dp)
                                    .clip(AppShapes.Small)
                                    .background(
                                        if (isSelected) MaterialTheme.colorScheme.primary
                                        else Color.White.copy(alpha = 0.08f)
                                    )
                                    .clickable {
                                        onSpeedOptionsChange(
                                            togglePlaybackSpeedOption(speedOptions, speed)
                                        )
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${formatPlaybackSpeed(speed)}x",
                                    color = if (isSelected) Color.White
                                    else Color.White.copy(alpha = 0.78f),
                                    fontSize = AppTypeScale.Label,
                                    fontWeight = if (isSelected) FontWeight.SemiBold
                                    else FontWeight.Normal,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.player_settings_speed_min_hint),
                        color = Color.White.copy(alpha = 0.48f),
                        fontSize = AppTypeScale.Caption
                    )
                    if (speedOptions != DEFAULT_PLAYBACK_SPEEDS) {
                        Text(
                            text = stringResource(R.string.player_settings_reset_default),
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = AppTypeScale.Caption,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(AppShapes.Small)
                                .clickable { onSpeedOptionsChange(DEFAULT_PLAYBACK_SPEEDS) }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSheetSubHeader(
    title: String,
    onBack: () -> Unit,
    onDismiss: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = AppIcons.ArrowBack,
                contentDescription = stringResource(R.string.common_back),
                tint = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = title,
            color = Color.White,
            fontSize = AppTypeScale.BodyLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
            Icon(
                imageVector = AppIcons.Close,
                contentDescription = stringResource(R.string.common_close),
                tint = Color.White.copy(alpha = 0.8f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun SettingsSheetBufferGroup(
    icon: ImageVector,
    title: String,
    selected: VideoBufferSize,
    onSelect: (VideoBufferSize) -> Unit
) {
    SettingsSheetOptionGroup(
        icon = icon,
        title = title,
        options = VideoBufferSize.entries,
        selected = selected,
        labelOf = { bufferShortLabel(it) },
        tierOf = { bufferTierLabel(it) },
        descOf = { bufferDescLabel(it) },
        onSelect = onSelect
    )
}

@Composable
private fun SettingsSheetBackBufferGroup(
    selected: VideoBackBufferSize,
    onSelect: (VideoBackBufferSize) -> Unit
) {
    SettingsSheetOptionGroup(
        icon = AppIcons.Replay,
        title = stringResource(R.string.profile_back_buffer_title),
        options = VideoBackBufferSize.entries,
        selected = selected,
        labelOf = { backBufferShortLabel(it) },
        tierOf = { backBufferTierLabel(it) },
        descOf = { backBufferDescLabel(it) },
        onSelect = onSelect
    )
}

@Composable
private fun <T> SettingsSheetOptionGroup(
    icon: ImageVector,
    title: String,
    options: List<T>,
    selected: T,
    labelOf: @Composable (T) -> String,
    tierOf: @Composable (T) -> String,
    descOf: @Composable (T) -> String,
    onSelect: (T) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.85f),
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = title,
            color = Color.White.copy(alpha = 0.9f),
            fontSize = AppTypeScale.Body,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = tierOf(selected),
            color = MaterialTheme.colorScheme.primary,
            fontSize = AppTypeScale.Caption,
            fontWeight = FontWeight.SemiBold
        )
    }
    Spacer(modifier = Modifier.height(8.dp))
    val rows = options.chunked(if (options.size <= 4) 4 else 3)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { rowOptions ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowOptions.forEach { option ->
                    val isSelected = option == selected
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .clip(AppShapes.Small)
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primary
                                else Color.White.copy(alpha = 0.08f)
                            )
                            .clickable { onSelect(option) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = labelOf(option),
                            color = if (isSelected) Color.White else Color.White.copy(alpha = 0.78f),
                            fontSize = AppTypeScale.Caption,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
    Spacer(modifier = Modifier.height(6.dp))
    Text(
        text = descOf(selected),
        color = Color.White.copy(alpha = 0.52f),
        fontSize = AppTypeScale.Caption,
        lineHeight = 16.sp
    )
}

@Composable
private fun backBufferShortLabel(size: VideoBackBufferSize): String = when (size) {
    VideoBackBufferSize.OFF -> stringResource(R.string.profile_back_buffer_off)
    VideoBackBufferSize.FIFTEEN_SECONDS -> stringResource(R.string.profile_back_buffer_15s)
    VideoBackBufferSize.THIRTY_SECONDS -> stringResource(R.string.profile_back_buffer_30s)
    VideoBackBufferSize.SIXTY_SECONDS -> stringResource(R.string.profile_back_buffer_60s)
    VideoBackBufferSize.ONE_TWENTY_SECONDS -> stringResource(R.string.profile_back_buffer_120s)
    VideoBackBufferSize.ONE_EIGHTY_SECONDS -> stringResource(R.string.profile_back_buffer_180s)
}

@Composable
private fun backBufferTierLabel(size: VideoBackBufferSize): String = when (size) {
    VideoBackBufferSize.OFF -> stringResource(R.string.profile_back_buffer_off_tier)
    VideoBackBufferSize.FIFTEEN_SECONDS -> stringResource(R.string.profile_back_buffer_15s_tier)
    VideoBackBufferSize.THIRTY_SECONDS -> stringResource(R.string.profile_back_buffer_30s_tier)
    VideoBackBufferSize.SIXTY_SECONDS -> stringResource(R.string.profile_back_buffer_60s_tier)
    VideoBackBufferSize.ONE_TWENTY_SECONDS -> stringResource(R.string.profile_back_buffer_120s_tier)
    VideoBackBufferSize.ONE_EIGHTY_SECONDS -> stringResource(R.string.profile_back_buffer_180s_tier)
}

@Composable
private fun backBufferDescLabel(size: VideoBackBufferSize): String = when (size) {
    VideoBackBufferSize.OFF -> stringResource(R.string.profile_back_buffer_off_desc)
    VideoBackBufferSize.FIFTEEN_SECONDS -> stringResource(R.string.profile_back_buffer_15s_desc)
    VideoBackBufferSize.THIRTY_SECONDS -> stringResource(R.string.profile_back_buffer_30s_desc)
    VideoBackBufferSize.SIXTY_SECONDS -> stringResource(R.string.profile_back_buffer_60s_desc)
    VideoBackBufferSize.ONE_TWENTY_SECONDS -> stringResource(R.string.profile_back_buffer_120s_desc)
    VideoBackBufferSize.ONE_EIGHTY_SECONDS -> stringResource(R.string.profile_back_buffer_180s_desc)
}

@Composable
private fun bufferShortLabel(size: VideoBufferSize): String = when (size) {
    VideoBufferSize.SMALL -> stringResource(R.string.profile_buffer_size_small)
    VideoBufferSize.STANDARD -> stringResource(R.string.profile_buffer_size_standard)
    VideoBufferSize.LARGE -> stringResource(R.string.profile_buffer_size_large)
    VideoBufferSize.ULTRA -> stringResource(R.string.profile_buffer_size_ultra)
}

@Composable
private fun bufferTierLabel(size: VideoBufferSize): String = when (size) {
    VideoBufferSize.SMALL -> stringResource(R.string.profile_buffer_size_small_tier)
    VideoBufferSize.STANDARD -> stringResource(R.string.profile_buffer_size_standard_tier)
    VideoBufferSize.LARGE -> stringResource(R.string.profile_buffer_size_large_tier)
    VideoBufferSize.ULTRA -> stringResource(R.string.profile_buffer_size_ultra_tier)
}

@Composable
private fun bufferDescLabel(size: VideoBufferSize): String = when (size) {
    VideoBufferSize.SMALL -> stringResource(R.string.profile_buffer_size_small_desc)
    VideoBufferSize.STANDARD -> stringResource(R.string.profile_buffer_size_standard_desc)
    VideoBufferSize.LARGE -> stringResource(R.string.profile_buffer_size_large_desc)
    VideoBufferSize.ULTRA -> stringResource(R.string.profile_buffer_size_ultra_desc)
}

@Composable
private fun SettingsSheetSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.88f),
            fontSize = AppTypeScale.Body,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = null,
            modifier = Modifier.scale(0.8f)
        )
    }
}

@Composable
private fun SettingsSheetRow(label: String, value: String? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.88f),
            fontSize = AppTypeScale.Body,
            modifier = Modifier.weight(1f)
        )
        if (value != null) {
            Text(
                text = value,
                color = Color.White.copy(alpha = 0.5f),
                fontSize = AppTypeScale.Label
            )
            Spacer(modifier = Modifier.width(4.dp))
        }
        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.4f),
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun SettingsSheetDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Color.White.copy(alpha = 0.06f))
    )
}

/** 只有网络状态用胶囊，时间和电量保持裸文字/图标 */
@Composable
private fun NetworkPill(label: String) {
    Box(
        modifier = Modifier
            .height(22.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.38f))
            .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.82f),
            fontSize = AppTypeScale.Caption,
            maxLines = 1
        )
    }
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
        else -> AppIcons.Battery0Bar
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

/** 播放器玻璃圆钮：半透明玻璃底 + 细描边 + 手绘柔光，按压轻微回弹 */
@Composable
private fun GlassCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = Motion.PressSpring,
        label = "glassCircleScale"
    )
    Box(
        modifier = modifier.size(96.dp),
        contentAlignment = Alignment.Center
    ) {
        // 手绘径向柔光：不用 shadow，圆形 Outline 的硬件阴影会露出八边形
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawBehind {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.45f),
                                Color.Transparent
                            )
                        )
                    )
                }
        )
        Box(
            modifier = Modifier
                .size(72.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.52f))
                .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape)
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
    GlassCircleButton(
        icon = if (isPlaying) AppIcons.Pause else AppIcons.PlayArrow,
        contentDescription = description,
        onClick = onClick,
        modifier = modifier
    )
}

/** 播完（最后一集/关闭自动连播）的居中重播按钮：玻璃圆钮 + 重播文字 */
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
        GlassCircleButton(
            icon = AppIcons.Replay,
            contentDescription = replayDescription,
            onClick = onClick
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = replayDescription,
            color = Color.White,
            fontSize = AppTypeScale.Label,
            fontWeight = FontWeight.Medium
        )
    }
}
