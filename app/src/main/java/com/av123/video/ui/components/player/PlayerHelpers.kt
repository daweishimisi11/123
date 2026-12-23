package com.av123.video.ui.components.player

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Resources
import androidx.core.graphics.drawable.toDrawable
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.view.WindowManager
import java.util.Locale
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.av123.video.R
import com.av123.video.data.diagnostics.DiagnosticLogEntry
import com.av123.video.data.diagnostics.DiagnosticLogStore
import com.av123.video.data.diagnostics.DiagnosticStage
import com.av123.video.data.model.Video
import com.av123.video.data.model.isUsableAvatarUrl
import com.av123.video.data.net.HttpClient
import com.av123.video.data.source.extractActressSlugFromPath
import com.av123.video.ui.util.formatDuration
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import com.av123.video.data.prefs.MIN_PROGRESS_BAR_ACTRESS_AVATAR_DP
import com.av123.video.data.prefs.SeekGestureSensitivity
import com.av123.video.ui.lock.LocalAppLockState
import com.av123.video.ui.util.findActivity
import com.av123.video.ui.util.rememberIsExpandedScreen

import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val PLAYER_CONTROL_CHARS_REGEX = Regex("""[\u0000-\u0008\u000B\u000C\u000E-\u001F]""")

/** 竖向滑动手势调节手势占屏幕高度的比例（滑过 75% 高度可覆盖全量程） */
private const val VERTICAL_GESTURE_HEIGHT_FRACTION = 0.75f

/**
 * 播放器高频进度状态（200ms / 100ms 轮询刷新）：
 * 封装为 @Stable 引用对象传给叶子组件，避免顶层 VideoPlayer 整树高频重组。
 */
@Stable
internal class PlaybackProgressState(
    initialPositionMs: Long = 0L,
    initialDurationMs: Long = 0L,
    initialBufferedPositionMs: Long = 0L
) {
    var positionMs by mutableLongStateOf(initialPositionMs)
    var durationMs by mutableLongStateOf(initialDurationMs)
    var bufferedPositionMs by mutableLongStateOf(initialBufferedPositionMs)
}

internal enum class VerticalGestureSide {
    BRIGHTNESS,
    VOLUME
}

internal fun classifyVerticalGestureSide(startX: Float, widthPx: Float): VerticalGestureSide =
    if (startX < widthPx / 2f) VerticalGestureSide.BRIGHTNESS else VerticalGestureSide.VOLUME

/**
 * 判断全屏手势起点是否落在有效操作安全区内，避免边缘系统手势误触发亮度/音量/快进调节：
 * - 上下各留 [verticalDeadZonePx] 死区（避开顶部下拉状态栏/通知栏与底部上滑导航栏）；
 * - 左右各留 [horizontalDeadZonePx] 死区（避开全面屏侧边返回手势）；
 * - 对小尺寸窗口按容器尺寸比例做上限钳制，防止安全区被过度压缩。
 */
internal fun isWithinPlayerGestureSafeZone(
    startX: Float,
    startY: Float,
    widthPx: Float,
    heightPx: Float,
    verticalDeadZonePx: Float,
    horizontalDeadZonePx: Float = 0f
): Boolean {
    if (widthPx <= 0f || heightPx <= 0f) return false
    val clampedVDead = verticalDeadZonePx.coerceIn(0f, heightPx * 0.2f)
    val clampedHDead = horizontalDeadZonePx.coerceIn(0f, widthPx * 0.1f)
    return startY >= clampedVDead &&
        startY <= (heightPx - clampedVDead) &&
        startX >= clampedHDead &&
        startX <= (widthPx - clampedHDead)
}

/**
 * 竖滑调节指示条停靠在对侧，避免被调节手指遮挡并让出画面中心视野：
 * 左侧滑调亮度时显示在右侧；右侧滑调音量时显示在左侧。
 */
internal fun gestureOverlayAlignment(side: VerticalGestureSide): Alignment = when (side) {
    VerticalGestureSide.BRIGHTNESS -> Alignment.CenterEnd
    VerticalGestureSide.VOLUME -> Alignment.CenterStart
}

internal fun computeDraggedBrightness(
    startBrightness: Float,
    accumulatedDy: Float,
    heightPx: Float
): Float {
    val safeHeight = heightPx.coerceAtLeast(1f) * VERTICAL_GESTURE_HEIGHT_FRACTION
    val delta = -accumulatedDy / safeHeight
    return (startBrightness + delta).coerceIn(0.01f, 1.0f)
}

@SuppressLint("DiscouragedApi") // PowerManager.getMaximumScreenBrightnessSetting() 为 @hide 隐藏 API，保留 getIdentifier 兜底
internal fun readSystemBrightnessFraction(context: Context): Float {
    val current = runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
    }.getOrNull() ?: return 0.5f
    val systemResources = Resources.getSystem()
    val maxResId = systemResources.getIdentifier(
        "config_screenBrightnessSettingMaximum",
        "integer",
        "android"
    )
    val maxBrightness = if (maxResId != 0) {
        runCatching { systemResources.getInteger(maxResId) }.getOrNull()?.takeIf { it > 0 }
    } else {
        null
    }
    return normalizeSystemBrightness(current = current, maxBrightness = maxBrightness)
}

internal fun normalizeSystemBrightness(current: Int, maxBrightness: Int?): Float {
    if (current < 0) return 0.5f
    val resolvedMax = when {
        maxBrightness != null && maxBrightness > 0 && current <= maxBrightness ->
            maxBrightness.toFloat()
        current <= 255 -> 255f
        current <= 2047 -> 2047f
        current <= 4095 -> 4095f
        else -> return 0.5f
    }
    return (current / resolvedMax).coerceIn(0.01f, 1f)
}

internal fun computeDraggedVolume(
    startFraction: Float,
    accumulatedDy: Float,
    heightPx: Float,
    maxVolume: Int
): Pair<Int, Float> {
    val safeMax = maxVolume.coerceAtLeast(1)
    val safeHeight = heightPx.coerceAtLeast(1f) * VERTICAL_GESTURE_HEIGHT_FRACTION
    val delta = -accumulatedDy / safeHeight
    val nextFraction = (startFraction + delta).coerceIn(0f, 1f)
    val targetIndex = (nextFraction * safeMax).roundToInt().coerceIn(0, safeMax)
    return targetIndex to nextFraction
}

/**
 * 计算横滑 Seek 的目标位置（面向几秒到几十秒级微调）：
 * - 划满全屏宽度对应 [sensitivity.fullSwipeSeconds] 秒，短片自动不超过总时长；
 * - 脱离视频总长按百分比强缩放，避免长片轻滑一次跳过数分钟。
 */
internal fun computeHorizontalSeekTargetMs(
    startPositionMs: Long,
    accumulatedDx: Float,
    widthPx: Float,
    durationMs: Long,
    sensitivity: SeekGestureSensitivity
): Long {
    if (durationMs <= 0L) return 0L
    val safeWidth = widthPx.coerceAtLeast(1f)
    val fullSwipeMs = minOf(sensitivity.fullSwipeSeconds * 1_000L, durationMs).toFloat()
    val deltaMs = (accumulatedDx / safeWidth) * fullSwipeMs
    return (startPositionMs + deltaMs.roundToLong()).coerceIn(0L, durationMs)
}

/** 横滑 Seek 气泡中的相对位移提示（如 "+12s" / "-8s"），未发生整秒位移返回 null */
internal fun formatSeekDeltaSeconds(startPositionMs: Long, targetPositionMs: Long): String? {
    val deltaSec = ((targetPositionMs - startPositionMs) / 1_000.0).roundToInt()
    if (deltaSec == 0) return null
    return if (deltaSec > 0) "+${deltaSec}s" else "${deltaSec}s"
}


/**
 * 是否以「播放区铺满」的全屏形态渲染。
 *
 * 紧凑屏（手机）存在真实的窗口方向切换，时序必须跟着窗口走：
 * - 进入全屏要等窗口真的转到横屏再铺满，否则 16:9 画面会先跳到竖屏正中、上下留巨大黑边，
 *   整个屏幕随后才旋转，观感就是「画面先往下掉一下再横过来」；
 * - 退出全屏时由 [exitRotationPending] 在横屏期间继续保持全屏形态，等窗口转回竖屏才落地，
 *   否则旋转过程会先闪出白底顶栏与标题。
 *
 * 展开屏 / 多窗口没有方向切换，点击即生效。
 */
internal fun resolveEffectiveFullscreen(
    requestedFullscreen: Boolean,
    rotationRequired: Boolean = false,
    isLandscape: Boolean = false,
    exitRotationPending: Boolean = false
): Boolean = (requestedFullscreen && (!rotationRequired || isLandscape)) ||
    (exitRotationPending && rotationRequired && isLandscape)

/**
 * 全屏窗口操作抽象：生产实现包装 Activity，JVM 单测用假实现验证
 * "预置视觉样式"与"请求屏幕方向"互不越界。
 */
internal interface FullscreenWindowHost {
    fun setWindowBackground(black: Boolean)
    fun setSystemBarsVisible(visible: Boolean)
    fun setDisplayCutoutShortEdges(shortEdges: Boolean)
    fun setRequestedOrientation(orientation: Int)
    fun isAutoRotateEnabled(): Boolean
}

/**
 * 根据全屏状态与屏幕方向同步 Activity 方向与系统栏。
 * 应用锁锁定期间暂停干预方向与系统栏（由 AppLockGate 统一保持），解锁后同帧立即接管。
 *
 * 窗口样式（黑底 / 系统栏 / 刘海）必须在**绘制当前帧之前**落地：全屏布局与方向切换
 * 发生在同一帧，晚一帧应用会闪出一帧状态栏或浅色窗口底。方向请求由 DetailScreen 负责。
 */
@Composable
internal fun FullscreenSystemUiSync(isFullscreen: Boolean) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val activity = remember(context) { context.findActivity() }
    val appLockState = LocalAppLockState.current
    val isAppLocked = appLockState?.unlocked == false
    val isExpandedScreen = rememberIsExpandedScreen()
    val isInMultiWindow = activity?.isInMultiWindowMode == true

    SideEffect {
        appLockState?.isFullscreenContentActive = isFullscreen
    }

    // 已应用的窗口样式：避免每次重组都重设 window 属性
    val appliedChrome = remember { arrayOfNulls<Boolean>(1) }
    SideEffect {
        val host = activity ?: return@SideEffect
        if (isAppLocked || host.isInPictureInPictureMode) return@SideEffect
        if (appliedChrome[0] == isFullscreen) return@SideEffect
        appliedChrome[0] = isFullscreen
        applyFullscreenChrome(host, fullscreen = isFullscreen)
    }

    // 非全屏态补一次方向请求：退出全屏时调用方会把全屏形态保持到窗口转回竖屏，
    // 这里只在真正落地后兜底请求竖屏（展开屏/多窗口会自动跳过）。
    LaunchedEffect(
        isFullscreen,
        configuration.orientation,
        isAppLocked,
        isExpandedScreen,
        isInMultiWindow
    ) {
        if (isAppLocked || isFullscreen) return@LaunchedEffect
        activity?.let {
            if (!it.isInPictureInPictureMode) {
                requestFullscreenOrientation(
                    activity = it,
                    landscape = false,
                    isExpandedScreen = isExpandedScreen,
                    isInMultiWindow = isInMultiWindow
                )
            }
        }
    }

    // 播放器离开组合（退出页面）时恢复常规方向与系统栏，避免配置变更或应用锁锁屏期间误恢复
    DisposableEffect(Unit) {
        onDispose {
            appLockState?.isFullscreenContentActive = false
            activity?.let {
                if (!it.isChangingConfigurations && appLockState?.unlocked != false) {
                    restoreNonFullscreenWindowUi(it)
                }
            }
        }
    }
}

private const val PIP_MIN_ASPECT_RATIO = 0.42f
private const val PIP_MAX_ASPECT_RATIO = 2.38f

/**
 * 将视频原始宽高归一化为 Android 画中画合法宽高比（[0.42, 2.38]，落在系统 [1/2.39, 2.39] 安全区内）。
 * 宽高无效时回退默认 16:9。
 */
internal fun resolvePipAspectRatioPair(
    videoWidth: Int,
    videoHeight: Int,
    pixelWidthHeightRatio: Float = 1f
): Pair<Int, Int> {
    if (videoWidth <= 0 || videoHeight <= 0) return 16 to 9
    val ratioScale = if (pixelWidthHeightRatio > 0f && pixelWidthHeightRatio.isFinite()) {
        pixelWidthHeightRatio
    } else {
        1f
    }
    val effectiveWidth = (videoWidth * ratioScale).roundToInt().coerceAtLeast(1)
    val ratio = effectiveWidth.toFloat() / videoHeight.toFloat()
    return when {
        ratio < PIP_MIN_ASPECT_RATIO -> 42 to 100
        ratio > PIP_MAX_ASPECT_RATIO -> 238 to 100
        else -> effectiveWidth to videoHeight
    }
}

private fun isSystemAutoRotateEnabled(context: Context): Boolean = runCatching {
    Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
}.getOrDefault(false)

private class ActivityFullscreenWindowHost(
    private val activity: Activity
) : FullscreenWindowHost {
    override fun setWindowBackground(black: Boolean) {
        if (black) {
            activity.window.setBackgroundDrawable(android.graphics.Color.BLACK.toDrawable())
        } else {
            activity.window.setBackgroundDrawableResource(R.color.window_background)
        }
    }

    override fun setSystemBarsVisible(visible: Boolean) {
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        if (visible) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun setDisplayCutoutShortEdges(shortEdges: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            activity.window.attributes = activity.window.attributes.apply {
                layoutInDisplayCutoutMode = if (shortEdges) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                }
            }
        }
    }

    override fun setRequestedOrientation(orientation: Int) {
        activity.requestedOrientation = orientation
    }

    override fun isAutoRotateEnabled(): Boolean = isSystemAutoRotateEnabled(activity)
}

/** 阶段一：只做视觉预置（黑底 / 系统栏 / 刘海），绝不请求方向 */
internal fun applyFullscreenChrome(host: FullscreenWindowHost, fullscreen: Boolean) {
    host.setDisplayCutoutShortEdges(shortEdges = fullscreen)
    host.setWindowBackground(black = fullscreen)
    host.setSystemBarsVisible(visible = !fullscreen)
}

internal fun applyFullscreenChrome(activity: Activity, fullscreen: Boolean) {
    applyFullscreenChrome(ActivityFullscreenWindowHost(activity), fullscreen)
}

/** 退出全屏后自动旋转开启时保持竖屏；退出详情页再由 onDispose 恢复 UNSPECIFIED */
internal fun resolveFullscreenOrientation(
    landscape: Boolean,
    isExpandedScreen: Boolean,
    isInMultiWindow: Boolean,
    autoRotateEnabled: Boolean
): Int? = when {
    isExpandedScreen || isInMultiWindow -> null
    landscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    autoRotateEnabled -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
}

/** 阶段二：请求方向，必须在顶栏/正文预淡出结束后调用 */
internal fun requestFullscreenOrientation(
    host: FullscreenWindowHost,
    landscape: Boolean,
    isExpandedScreen: Boolean = false,
    isInMultiWindow: Boolean = false
) {
    // 横屏请求固定走 SENSOR_LANDSCAPE，与系统自动旋转开关无关：
    // 跳过 Settings 同步查询，点击路径上少一次 IPC
    val orientation = resolveFullscreenOrientation(
        landscape = landscape,
        isExpandedScreen = isExpandedScreen,
        isInMultiWindow = isInMultiWindow,
        autoRotateEnabled = if (landscape) false else host.isAutoRotateEnabled()
    ) ?: return
    host.setRequestedOrientation(orientation)
}

internal fun requestFullscreenOrientation(
    activity: Activity,
    landscape: Boolean,
    isExpandedScreen: Boolean = false,
    isInMultiWindow: Boolean = false
) {
    requestFullscreenOrientation(
        host = ActivityFullscreenWindowHost(activity),
        landscape = landscape,
        isExpandedScreen = isExpandedScreen,
        isInMultiWindow = isInMultiWindow
    )
}

private fun restoreNonFullscreenWindowUi(activity: Activity) {
    val host = ActivityFullscreenWindowHost(activity)
    host.setSystemBarsVisible(visible = true)
    host.setDisplayCutoutShortEdges(shortEdges = false)
    host.setWindowBackground(black = false)
    host.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
}

// ------------------------------------------------------------------------------------------------
// 清晰度轨道选择
// ------------------------------------------------------------------------------------------------

internal data class VideoTrack(
    val groupIndex: Int,
    val trackIndex: Int,
    val height: Int,
    val bitrate: Int,
    val label: String,
    val mediaTrackGroup: TrackGroup
)

@androidx.annotation.OptIn(UnstableApi::class)
internal fun parseVideoTracks(tracks: Tracks): List<VideoTrack> {
    val result = mutableListOf<VideoTrack>()
    tracks.groups.forEachIndexed { groupIndex, group ->
        if (group.type != C.TRACK_TYPE_VIDEO) return@forEachIndexed
        for (trackIndex in 0 until group.length) {
            val format = group.getTrackFormat(trackIndex)
            val height = format.height
            if (height <= 0) continue
            val bitrate = format.bitrate
            val label = buildString {
                append(height)
                append("P")
                if (bitrate > 0) {
                    append(" ")
                    if (bitrate < 1_000_000) {
                        append(bitrate / 1_000)
                        append("Kbps")
                    } else {
                        append(String.format(Locale.US, "%.1fMbps", bitrate / 1_000_000f))
                    }
                }
            }
            result.add(
                VideoTrack(
                    groupIndex = groupIndex,
                    trackIndex = trackIndex,
                    height = height,
                    bitrate = bitrate,
                    label = label,
                    mediaTrackGroup = group.mediaTrackGroup
                )
            )
        }
    }
    // 按清晰度从高到低排列，同分辨率按码率从高到低排列
    return result.sortedWith(
        compareByDescending<VideoTrack> { it.height }
            .thenByDescending { it.bitrate }
    )
}

/** 将视频高度规范化为紧凑清晰度文案（如 480p / 720p / 1080p）；无效高度返回 null */
internal fun formatResolutionBadge(height: Int): String? =
    height.takeIf { it > 0 }?.let { "${it}p" }

/** A-B 循环按钮仅在全屏模式下显示，竖屏保持紧凑 */
internal fun shouldShowAbRepeatButton(isFullscreen: Boolean): Boolean = isFullscreen

/** 清晰度（分辨率）按钮在开启开关且存在可用轨道或已识别分辨率时显示（竖屏与全屏通用） */
internal fun shouldShowTrackButton(
    showTrackButton: Boolean,
    availableTrackCount: Int,
    activeTrackHeight: Int
): Boolean = showTrackButton && (availableTrackCount > 0 || activeTrackHeight > 0)

/** 底部清晰度按钮文案：手动锁定某轨道时显示轨道名，自动档直接展示当前实际播放分辨率 */
internal fun resolveAutoTrackButtonLabel(
    selectedTrack: VideoTrack?,
    activeHeight: Int,
    autoFallbackLabel: String
): String = selectedTrack?.label ?: formatResolutionBadge(activeHeight) ?: autoFallbackLabel

/** 清晰度菜单内“自动”条目文案：当前分辨率已知时显示“自动 (720p)”以便区分档位 */
internal fun resolveAutoTrackMenuLabel(
    autoLabel: String,
    activeHeight: Int
): String = formatResolutionBadge(activeHeight)?.let { "$autoLabel ($it)" } ?: autoLabel

@androidx.annotation.OptIn(UnstableApi::class)
internal fun resolveSelectedVideoHeight(tracks: Tracks): Int {
    tracks.groups.forEach { group ->
        if (group.type != C.TRACK_TYPE_VIDEO) return@forEach
        for (trackIndex in 0 until group.length) {
            if (group.isTrackSelected(trackIndex)) {
                val height = group.getTrackFormat(trackIndex).height
                if (height > 0) return height
            }
        }
    }
    return 0
}

internal enum class BufferHealthLevel { LOW, FAIR, GOOD }

/** 计算当前播放位置前方的剩余缓冲时长（秒），负差值钳制为 0 */
internal fun computeBufferHealthSeconds(positionMs: Long, bufferedPositionMs: Long): Float =
    (bufferedPositionMs - positionMs).coerceAtLeast(0L) / 1000f

/** 格式化缓冲健康秒数文本（如 12.4s / 0.0s） */
internal fun formatBufferHealthSeconds(bufferSeconds: Float): String =
    String.format(java.util.Locale.US, "%.1fs", bufferSeconds.coerceAtLeast(0f))

/** 缓冲健康分级：低于 3s 告警、3–10s 一般、10s 及以上健康 */
internal fun resolveBufferHealthLevel(bufferSeconds: Float): BufferHealthLevel = when {
    bufferSeconds < 3f -> BufferHealthLevel.LOW
    bufferSeconds < 10f -> BufferHealthLevel.FAIR
    else -> BufferHealthLevel.GOOD
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun buildTrackSelectionParameters(
    currentParameters: TrackSelectionParameters,
    track: VideoTrack?
): TrackSelectionParameters {
    val builder = currentParameters.buildUpon()
    if (track == null) {
        builder.clearOverridesOfType(C.TRACK_TYPE_VIDEO)
    } else {
        builder.setOverrideForType(
            TrackSelectionOverride(track.mediaTrackGroup, listOf(track.trackIndex))
        )
    }
    return builder.build()
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun applyTrackSelection(player: ExoPlayer, track: VideoTrack?) {
    player.trackSelectionParameters =
        buildTrackSelectionParameters(player.trackSelectionParameters, track)
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun extractHttpResponseCode(error: Throwable?): Int? =
    generateSequence(error) { it.cause }
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
        .firstOrNull()
        ?.responseCode

internal data class PlaybackErrorDetails(
    val userMessage: String,
    val technicalLine: String,
    val httpCode: Int? = null,
    val failingUrl: String = "",
    val requestHeaders: Map<String, String> = emptyMap(),
    val responseSnippet: String = "",
    val errorCodeName: String = "",
    val stackTrace: String = ""
)

@androidx.annotation.OptIn(UnstableApi::class)
internal fun describePlaybackError(
    context: Context,
    error: PlaybackException?,
    fallbackUrl: String = "",
    fallbackHeaders: Map<String, String> = emptyMap()
): PlaybackErrorDetails {
    if (error == null) {
        return PlaybackErrorDetails(
            userMessage = context.getString(R.string.error_unknown),
            technicalLine = ""
        )
    }
    val causes = generateSequence<Throwable>(error) { it.cause }.toList()
    val httpStatusEx = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
    val httpSourceEx = causes.filterIsInstance<HttpDataSource.HttpDataSourceException>().firstOrNull()
    val rootCause = causes.lastOrNull() ?: error

    val httpCode = httpStatusEx?.responseCode
    val failingUrl = httpSourceEx?.dataSpec?.uri?.toString().orEmpty().ifBlank { fallbackUrl }
    val requestHeaders = buildMap {
        putAll(fallbackHeaders)
        httpSourceEx?.dataSpec?.httpRequestHeaders?.let(::putAll)
    }
    val responseSnippet = httpStatusEx?.responseBody
        ?.takeIf { it.isNotEmpty() }
        ?.let { bytes ->
            runCatching { bytes.decodeToString() }.getOrDefault("")
                .replace(PLAYER_CONTROL_CHARS_REGEX, " ")
                .trim()
                .take(400)
        }
        .orEmpty()

    val userMessage = when {
        httpCode == 401 || httpCode == 403 ->
            context.getString(R.string.player_error_http_forbidden, httpCode)
        httpCode == 404 || httpCode == 410 ->
            context.getString(R.string.player_error_http_not_found, httpCode)
        httpCode == 429 ->
            context.getString(R.string.player_error_http_too_many, httpCode)
        httpCode != null && httpCode in 500..599 ->
            context.getString(R.string.player_error_http_server, httpCode)
        httpCode != null ->
            context.getString(R.string.player_error_http_other, httpCode)
        causes.any { it is UnknownHostException } ->
            context.getString(R.string.player_error_dns)
        causes.any { it is SSLException } ->
            context.getString(R.string.player_error_ssl)
        causes.any { it is SocketTimeoutException } ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
            context.getString(R.string.error_timeout)
        causes.any { it is ConnectException } ->
            context.getString(R.string.player_error_connect)
        error.errorCode in 2000..2999 -> {
            val detail = rootCause.message?.trim().orEmpty()
            if (detail.isNotBlank()) {
                "${context.getString(R.string.error_network)}（${rootCause::class.java.simpleName}: ${detail.take(80)}）"
            } else {
                context.getString(R.string.error_network)
            }
        }
        error.errorCode in 3000..3999 -> context.getString(R.string.error_parse)
        error.errorCode in 4000..4999 -> context.getString(R.string.player_error_decoder)
        else -> context.getString(R.string.error_unknown)
    }

    val host = runCatching { java.net.URI(failingUrl).host.orEmpty() }.getOrDefault("")
    val causeName = rootCause::class.java.simpleName
    val technicalLine = buildList {
        add("${error.errorCodeName} (${error.errorCode})")
        if (httpCode != null) add("HTTP $httpCode")
        else if (causeName.isNotBlank() && causeName != "ExoPlaybackException") add(causeName)
        if (host.isNotBlank()) add(host)
    }.joinToString(" · ")

    return PlaybackErrorDetails(
        userMessage = userMessage,
        technicalLine = technicalLine,
        httpCode = httpCode,
        failingUrl = failingUrl,
        requestHeaders = requestHeaders,
        responseSnippet = responseSnippet,
        errorCodeName = "${error.errorCodeName} (${error.errorCode})",
        stackTrace = error.stackTraceToString()
    )
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun recordPlaybackErrorLog(
    context: Context,
    error: PlaybackException,
    storageVideoKey: String,
    episodeIndex: Int,
    playbackUrl: String,
    playbackHeaders: Map<String, String>
): DiagnosticLogEntry {
    val routed = HttpClient.siteHeaderRouter?.invoke(playbackUrl).orEmpty()
    val mergedHeaders = buildMap {
        putAll(routed)
        putAll(playbackHeaders)
    }
    val details = describePlaybackError(
        context = context,
        error = error,
        fallbackUrl = playbackUrl,
        fallbackHeaders = mergedHeaders
    )
    val siteId = storageVideoKey.substringBefore(':', "").takeIf { ':' in storageVideoKey }.orEmpty()
    val cleanVideoId = storageVideoKey.substringAfter(':')
    return DiagnosticLogStore.record(
        stage = DiagnosticStage.PLAYBACK_PLAYER,
        summary = details.userMessage,
        siteId = siteId,
        videoId = cleanVideoId,
        episodeIndex = episodeIndex,
        requestUrl = details.failingUrl.ifBlank { playbackUrl },
        httpCode = details.httpCode,
        errorCodeName = details.errorCodeName,
        requestHeaders = details.requestHeaders,
        responseSnippet = details.responseSnippet,
        stackTrace = details.stackTrace
    )
}

/**
 * 判断播放错误层点击重试时是否应重建抓流源而非重复 prepare 同一失效 URL：
 * - HTTP 4xx（除 429 限流外，如 403 签名过期 / 404 不存在）立即重新抓流；
 * - 其余错误允许原地重连一次，再次失败后再重新抓流，避免陷入死循环。
 */
internal fun shouldReResolveOnError(
    httpStatusCode: Int?,
    retryAttempts: Int
): Boolean {
    if (retryAttempts > 0) return true
    return httpStatusCode != null && httpStatusCode != 429 && httpStatusCode in 400..499
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun shouldReResolveOnError(
    error: PlaybackException?,
    retryAttempts: Int
): Boolean = shouldReResolveOnError(extractHttpResponseCode(error), retryAttempts)

internal const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
internal const val ACTION_STREAM_MUTE_CHANGED = "android.media.STREAM_MUTE_CHANGED_ACTION"
internal const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"

internal fun isMusicVolumeBroadcast(action: String?, streamType: Int): Boolean =
    (action == ACTION_VOLUME_CHANGED || action == ACTION_STREAM_MUTE_CHANGED) &&
        (streamType == -1 || streamType == AudioManager.STREAM_MUSIC)

/**
 * 判断播放器当前是否应保持屏幕常亮：
 * - 正常播放中保持常亮，防止长时间观影触发息屏或锁屏；
 * - 全屏状态下缓冲等待时同样保持常亮，避免缓冲期间黑屏；
 * - 暂停、播放结束、出错或进入画中画时释放常亮标志。
 */
internal fun shouldKeepScreenOn(
    isPlaying: Boolean,
    playWhenReady: Boolean,
    playbackState: Int,
    isFullscreen: Boolean,
    isInPip: Boolean,
    hasError: Boolean
): Boolean {
    if (isInPip || hasError) return false
    if (isPlaying) return true
    return isFullscreen &&
        playWhenReady &&
        playbackState != Player.STATE_ENDED &&
        playbackState != Player.STATE_IDLE
}

internal sealed interface VolumeMuteAction {
    data object MuteStream : VolumeMuteAction
    data class Unmute(val restoreVolume: Int?) : VolumeMuteAction
}

/**
 * 计算右下角音量按钮点击时的静音切换动作：
 * - 非静音且音量 > 0 时静音媒体流；
 * - 已静音或音量归零时取消静音，若当前系统音量为 0 则恢复至此前非零音量（或安全默认音量）。
 */
internal fun resolveVolumeMuteToggle(
    currentVolume: Int,
    isMuted: Boolean,
    lastNonZeroVolume: Int,
    maxVolume: Int
): VolumeMuteAction {
    val effectivelyMuted = isMuted || currentVolume <= 0
    if (!effectivelyMuted) return VolumeMuteAction.MuteStream
    if (currentVolume > 0) return VolumeMuteAction.Unmute(restoreVolume = null)
    val safeMax = maxVolume.coerceAtLeast(1)
    val fallbackVolume = (safeMax / 3).coerceAtLeast(1)
    val target = if (lastNonZeroVolume > 0) {
        lastNonZeroVolume.coerceIn(1, safeMax)
    } else {
        fallbackVolume
    }
    return VolumeMuteAction.Unmute(restoreVolume = target)
}

/** A-B 重复起止点的最小有效间隔（毫秒） */
internal const val MIN_AB_LOOP_GAP_MS = 500L

/** 播放器 A-B 片段循环状态；仅当 A、B 均已设置且 B > A 时激活循环 */
data class AbLoopState(
    val pointAMs: Long? = null,
    val pointBMs: Long? = null
) {
    val isActive: Boolean
        get() = pointAMs != null && pointBMs != null && pointBMs > pointAMs
}

/**
 * 设置 A 点：若已有 B 点且新 A 点不早于 B - [MIN_AB_LOOP_GAP_MS]，自动清空旧 B 点以等待重设。
 */
internal fun setAbLoopPointA(
    state: AbLoopState,
    positionMs: Long,
    durationMs: Long
): AbLoopState {
    val maxPos = durationMs.coerceAtLeast(0L)
    val clamped = if (maxPos > 0L) positionMs.coerceIn(0L, maxPos) else positionMs.coerceAtLeast(0L)
    val keepB = state.pointBMs?.takeIf { clamped <= it - MIN_AB_LOOP_GAP_MS }
    return AbLoopState(pointAMs = clamped, pointBMs = keepB)
}

/**
 * 设置 B 点：
 * - 若尚未设置 A 点，默认以 0ms 作为 A 点（要求 B >= [MIN_AB_LOOP_GAP_MS]）；
 * - 若 B 早于已有 A 点至少 [MIN_AB_LOOP_GAP_MS]，自动交换为 [B, A]；
 * - 若与 A 点间隔不足 [MIN_AB_LOOP_GAP_MS]，保持原状态不变。
 */
internal fun setAbLoopPointB(
    state: AbLoopState,
    positionMs: Long,
    durationMs: Long
): AbLoopState {
    val maxPos = durationMs.coerceAtLeast(0L)
    val clamped = if (maxPos > 0L) positionMs.coerceIn(0L, maxPos) else positionMs.coerceAtLeast(0L)
    val a = state.pointAMs ?: return if (clamped >= MIN_AB_LOOP_GAP_MS) {
        AbLoopState(pointAMs = 0L, pointBMs = clamped)
    } else {
        state
    }
    return when {
        clamped >= a + MIN_AB_LOOP_GAP_MS -> AbLoopState(pointAMs = a, pointBMs = clamped)
        clamped <= a - MIN_AB_LOOP_GAP_MS -> AbLoopState(pointAMs = clamped, pointBMs = a)
        else -> state
    }
}

/** 判断当前播放进度是否到达 B 点并需要回跳到 A 点；拖动进度条期间不触发 */
internal fun shouldTriggerAbLoopSeek(
    state: AbLoopState,
    positionMs: Long,
    isSeeking: Boolean
): Long? {
    if (isSeeking || !state.isActive) return null
    val a = state.pointAMs ?: return null
    val b = state.pointBMs ?: return null
    return if (positionMs >= b) a else null
}

/**
 * 双击左/右半屏快退/快进累加提示状态：
 * - [direction] -1=快退（左），1=快进（右）
 * - [totalDeltaMs] 当前窗口内同向实际跳转总毫秒数（非负）
 * - [seq] 递增序号，确保连续双击时也能重置隐藏倒计时与触发轻脉冲动画
 */
internal data class DoubleSeekFeedbackState(
    val direction: Int,
    val totalDeltaMs: Long,
    val seq: Long = 1L
) {
    /** 四舍五入为展示秒数；只要有实际位移（> 0ms）至少展示 1s */
    val displaySeconds: Int
        get() = if (totalDeltaMs <= 0L) 0 else ((totalDeltaMs + 500L) / 1000L).toInt().coerceAtLeast(1)
}

/**
 * 合并连续双击快退/快进的实际跳转量：
 * - 方向相同且提示仍激活时，累加实际跳转毫秒数并递增序号；
 * - 切换方向时立即重置为新方向的实际跳转量（实际位移为 0 时关闭提示）。
 */
internal fun accumulateDoubleSeekFeedback(
    current: DoubleSeekFeedbackState?,
    direction: Int,
    actualDeltaMs: Long
): DoubleSeekFeedbackState? {
    val absDelta = kotlin.math.abs(actualDeltaMs)
    if (current != null && current.direction == direction) {
        val nextTotal = current.totalDeltaMs + absDelta
        return if (nextTotal > 0L) {
            DoubleSeekFeedbackState(
                direction = direction,
                totalDeltaMs = nextTotal,
                seq = current.seq + 1L
            )
        } else {
            null
        }
    }
    return if (absDelta > 0L) {
        DoubleSeekFeedbackState(
            direction = direction,
            totalDeltaMs = absDelta,
            seq = (current?.seq ?: 0L) + 1L
        )
    } else {
        null
    }
}

/**
 * 按详情页演员链接出现顺序提取可用女优头像 URL 列表，自动跳过空白与内联 SVG 占位符。
 */
internal fun extractVideoActressAvatarUrls(video: Video): List<String> =
    video.infoRows.asSequence()
        .flatMap { it.chips.asSequence() }
        .filter { chip ->
            chip.path.isNotBlank() &&
                extractActressSlugFromPath(chip.path) != null &&
                isUsableAvatarUrl(chip.avatarUrl)
        }
        .map { it.avatarUrl.trim() }
        .distinct()
        .toList()

/** 竖屏内嵌播放器进度条头像直径：按全屏设定值的 9/16 缩放，非整数时向上取整 */
internal fun resolvePortraitAvatarSizeDp(fullscreenSizeDp: Int): Int =
    kotlin.math.ceil(fullscreenSizeDp * 9.0 / 16.0).toInt().coerceAtLeast(1)

/**
 * 胶囊底边与滑块（女优头像或默认圆点）**上边缘**之间的固定间距（dp）。
 *
 * 呼出态进度条气泡（`PlayerProgressSlider` 的 `bubbleGap`）与未呼出态小胶囊共用同一个值，
 * 保证两种场景下胶囊与圆点的贴合关系完全一致；改这里必须同步 `bubbleGap`。
 */
internal const val SEEK_BUBBLE_THUMB_GAP_DP = 4f

/** 默认圆点半径（未启用头像时的滑块半径）；默认圆点直径 14dp */
internal const val DEFAULT_PROGRESS_THUMB_RADIUS_DP = 7f

/** 默认圆点直径（dp） */
internal const val DEFAULT_PROGRESS_THUMB_DIAMETER_DP = DEFAULT_PROGRESS_THUMB_RADIUS_DP * 2f

/** 头像指示点拖动放大系数：呼出态与未呼出细进度条共用 */
internal const val AVATAR_THUMB_DRAG_SCALE = 1.25f

/** 底部控制栏自身的底边内边距，供胶囊底距与控制栏布局共用（全屏基准） */
internal const val PLAYER_CONTROLS_BOTTOM_INSET_DP = 8f

/**
 * 竖屏内嵌播放器的底边内边距（dp）：画面本身不高，控制栏整体下移贴住播放器下沿，
 * 时间行才不会被顶在画面中间。必须与 [PlayerControls] 的 Column padding 共用。
 */
internal const val PLAYER_CONTROLS_BOTTOM_INSET_PORTRAIT_DP = 3f

/** 底部控制栏按钮行高度（dp）：进度条容器位于其上方，胶囊底距必须把它算进去（全屏基准） */
internal const val PLAYER_CONTROLS_ACTION_ROW_HEIGHT_DP = 42f

/** 竖屏按钮行高度（dp）：与底边内边距一起压缩，使时间行更靠近下沿 */
internal const val PLAYER_CONTROLS_ACTION_ROW_HEIGHT_PORTRAIT_DP = 34f

/** 进度条容器最小高度（dp，全屏基准）：容纳头像/圆点与上下留白 */
internal const val PLAYER_SLIDER_CONTAINER_MIN_HEIGHT_DP = 28f

/** 竖屏进度条容器最小高度（dp）：压缩轨道到时间行的空白，让进度条更贴近下方时间 */
internal const val PLAYER_SLIDER_CONTAINER_MIN_HEIGHT_PORTRAIT_DP = 22f

/**
 * 竖屏未呼出态贴底细进度条高度（dp）：无圆点、无渐变、无两侧时间，只留一条贴在播放器下沿的轨道。
 * 胶囊底距按「该高度 + 固定间距」贴着它上沿显示。
 */
internal const val PORTRAIT_MINI_SEEK_HEIGHT_DP = 3f

/** 播放器进度条左右安全内边距（dp） */
internal const val PLAYER_SEEK_HORIZONTAL_INSET_DP = 12f

/** 呼出态底部控制栏左右内边距（dp），胶囊与滑块必须共用 */
internal const val PLAYER_CONTROLS_HORIZONTAL_INSET_FULLSCREEN_DP = 12f
internal const val PLAYER_CONTROLS_HORIZONTAL_INSET_PORTRAIT_DP = 8f

/** 未呼出-横屏细进度条两侧时间文本占位宽度（dp）：胶囊轨道必须与之共用，否则端点错位 */
internal const val MINI_SEEK_SIDE_TIME_WIDTH_DP = 44f

/** 未呼出-横屏细进度条轨道左右总内缩（dp） */
internal fun resolveMiniSeekTrackInsetDp(): Float =
    PLAYER_SEEK_HORIZONTAL_INSET_DP + MINI_SEEK_SIDE_TIME_WIDTH_DP

/**
 * 未呼出横滑细进度条整体高度（dp）：头像模式下至少容纳 1.25 倍头像加上下留白。
 *
 * [hasActressAvatar] 必须是「这条影片真的有可用头像 URL」的判定结果，**不能**直接传设置开关。
 * 设置开着但该片没有演员头像时，真实滑块会退回 14dp 圆点；若此处仍按头像高度预留，
 * 细进度条会比真实滑块高出一截（与 [resolveMiniSeekThumbDiameterDp] 的 `showAvatar` 同源）。
 *
 * 该高度只决定细进度条渐变带与指示点圆心位置，胶囊底距由
 * [resolveHorizontalSeekBubbleBottomPaddingDp] 按真实滑块半径现算，不再依赖它兜底。
 */
internal fun resolveMiniSeekOverlayHeightDp(hasActressAvatar: Boolean, avatarSizeDp: Int): Float =
    if (hasActressAvatar) maxOf(54f, avatarSizeDp * 1.25f + 16f) else 54f

/**
 * 未呼出-横屏细进度条指示点直径（dp），与 `MiniSeekBar` 的 `rememberProgressThumbSize(isMiniBar=true)` 同公式。
 * 胶囊圆心必须按这个直径映射，不能退化为 `avatarSizeDp / 2`，否则与真实滑块端点最多差 48dp。
 */
internal fun resolveMiniSeekThumbDiameterDp(
    avatarSizeDp: Int,
    showAvatar: Boolean,
    dragZoomEnabled: Boolean = true
): Float {
    if (!showAvatar) return DEFAULT_PROGRESS_THUMB_DIAMETER_DP
    val baseDp = (avatarSizeDp - 2).coerceAtLeast(MIN_PROGRESS_BAR_ACTRESS_AVATAR_DP).toFloat()
    return if (dragZoomEnabled) baseDp * AVATAR_THUMB_DRAG_SCALE else baseDp
}

/**
 * 播放渲染层的固定配置：`RESIZE_MODE_FIT` 是「旋转过程中画面不被拉伸」的唯一保证
 * （容器宽高插值变化时只收放黑边，内容始终保持源宽高比）。
 *
 * 抽成函数是为了让仪器测试能对**生产配置**做断言——在测试里重新 `setResizeMode` 一遍
 * 只能证明这个枚举存在，证明不了生产真的用了它。
 */
@UnstableApi
internal fun PlayerView.applyPlaybackSurfaceConfig(
    player: Player?,
    keepScreenOn: Boolean
) {
    useController = false
    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
    this.keepScreenOn = keepScreenOn
    this.player = player
}

/**
 * 横滑 Seek 胶囊底距（dp）。锚点统一为「**真实滑块上沿 + 固定间距**」，而不是写死的浮层高度：
 * - 呼出态：底栏内边距 + 按钮行高 + 进度条容器半高 + 滑块半径 + gap（竖屏用更紧凑的一套值）；
 * - 未呼出-横屏：细进度条整体高度的一半（指示点圆心正好在浮层垂直中心）+ 滑块半径 + gap；
 * - 未呼出-竖屏：贴在贴底细进度条（[PORTRAIT_MINI_SEEK_HEIGHT_DP]）上沿 + gap。
 *
 * [thumbDiameterDp] 必须是**这一帧真实滑块直径**：头像 16~42dp 可调、拖动时会放大 1.25 倍，
 * 用设置值或固定高度都会让胶囊与圆点上沿的间距随尺寸漂移（22dp 头像时曾高出一个头像的差距）。
 */
internal fun resolveHorizontalSeekBubbleBottomPaddingDp(
    isControllerVisible: Boolean,
    isFullscreen: Boolean,
    thumbDiameterDp: Float,
    sliderContainerHeightDp: Float,
    controlsBottomInsetDp: Float = if (isFullscreen) {
        PLAYER_CONTROLS_BOTTOM_INSET_DP
    } else {
        PLAYER_CONTROLS_BOTTOM_INSET_PORTRAIT_DP
    },
    actionRowHeightDp: Float = if (isFullscreen) {
        PLAYER_CONTROLS_ACTION_ROW_HEIGHT_DP
    } else {
        PLAYER_CONTROLS_ACTION_ROW_HEIGHT_PORTRAIT_DP
    },
    miniOverlayHeightDp: Float = 0f,
    gapDp: Float = SEEK_BUBBLE_THUMB_GAP_DP
): Int {
    val thumbRadius = thumbDiameterDp.coerceAtLeast(1f) / 2f
    return when {
        isControllerVisible -> (
            controlsBottomInsetDp + actionRowHeightDp +
                sliderContainerHeightDp / 2f + thumbRadius + gapDp
            ).roundToInt()
        isFullscreen -> (miniOverlayHeightDp / 2f + thumbRadius + gapDp).roundToInt()
        else -> (PORTRAIT_MINI_SEEK_HEIGHT_DP + gapDp).roundToInt()
    }
}

/**
 * 分场景决定横滑 Seek 胶囊是否显示目标绝对时间：
 * - 场景 A（控制层呼出）与场景 C（横屏未呼出，MiniSeekOverlay 两侧已有时间）不重复显示，返回 null；
 * - 场景 B（竖屏未呼出，PortraitMiniSeekBar 无两侧时间且控制栏隐藏）必须显示格式化后的目标时间，
 *   否则拖动时屏幕上只有 +/-Ns，完全看不到目标位置。
 */
internal fun resolveSeekBubbleTimeText(
    isControllerVisible: Boolean,
    isFullscreen: Boolean,
    seekTargetMs: Long
): String? = if (!isControllerVisible && !isFullscreen) {
    formatDuration(seekTargetMs)
} else {
    null
}

/**
 * 分场景解析横滑 Seek 胶囊参照轨道的左右内缩（dp）：
 * - 呼出态沿用控制栏水平内边距（横屏 12dp / 竖屏 8dp）；
 * - 未呼出-横屏跟随 MiniSeekBar 两侧时间留白（56dp）；
 * - 未呼出-竖屏对应全宽贴底细进度条 PortraitMiniSeekBar（0dp）。
 */
internal fun resolveHorizontalSeekTrackInsetDp(
    isControllerVisible: Boolean,
    isFullscreen: Boolean
): Float = when {
    isControllerVisible && isFullscreen -> PLAYER_CONTROLS_HORIZONTAL_INSET_FULLSCREEN_DP
    isControllerVisible -> PLAYER_CONTROLS_HORIZONTAL_INSET_PORTRAIT_DP
    isFullscreen -> resolveMiniSeekTrackInsetDp()
    else -> 0f
}

/**
 * 分场景解析横滑 Seek 胶囊参照滑块的真实直径（dp）：
 * - 呼出态按头像或默认圆点尺寸计算；
 * - 未呼出-横屏沿用 MiniSeekBar 指示点直径（含拖动放大）；
 * - 未呼出-竖屏的 PortraitMiniSeekBar 无圆点/头像，直径为 0dp。
 */
internal fun resolveHorizontalSeekThumbDiameterDp(
    isControllerVisible: Boolean,
    isFullscreen: Boolean,
    avatarSizeDp: Int,
    showAvatar: Boolean,
    dragZoomEnabled: Boolean = true
): Float = when {
    isControllerVisible -> if (showAvatar) {
        (if (isFullscreen) avatarSizeDp else resolvePortraitAvatarSizeDp(avatarSizeDp)).toFloat()
    } else {
        DEFAULT_PROGRESS_THUMB_DIAMETER_DP
    }
    isFullscreen -> resolveMiniSeekThumbDiameterDp(
        avatarSizeDp = avatarSizeDp,
        showAvatar = showAvatar,
        dragZoomEnabled = dragZoomEnabled
    )
    else -> 0f
}
