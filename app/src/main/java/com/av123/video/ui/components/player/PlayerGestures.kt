package com.av123.video.ui.components.player

import android.content.Context
import android.media.AudioManager
import android.view.WindowManager
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.media3.exoplayer.ExoPlayer
import com.av123.video.data.prefs.SeekGestureSensitivity
import com.av123.video.ui.util.findActivity

/** 双击左右半屏快退 / 快进的步长（毫秒） */
private const val DOUBLE_TAP_SEEK_STEP_MS = 10_000L

/** 双击中央播放/暂停热区占画面宽度的比例（中间 40%，左右各 30%） */
private const val DOUBLE_TAP_CENTER_ZONE = 0.40f

/** 全屏上下边缘手势死区：避开下拉状态栏/通知栏与上滑导航栏手势 */
private val FULLSCREEN_GESTURE_VERTICAL_DEAD_ZONE = 52.dp

/** 全屏左右边缘手势死区：避开系统侧滑返回手势 */
private val FULLSCREEN_GESTURE_HORIZONTAL_DEAD_ZONE = 24.dp

/**
 * 播放器手势层：
 * - 单击切换控制器（锁定态唤醒解锁键）
 * - 双击左/右半屏快退/快进 10 秒，中央播放/暂停/重播
 * - 长按临时 2 倍速快放，松手恢复
 * - 横滑微调 Seek（抬手确认）
 * - 全屏安全区竖滑：左侧调亮度、右侧调媒体音量
 */
@Composable
internal fun PlayerGestureLayer(
    player: ExoPlayer,
    progressState: PlaybackProgressState,
    isFullscreen: Boolean,
    isInPip: Boolean,
    isLocked: Boolean,
    hasError: Boolean,
    isPlaying: Boolean,
    seekGestureSensitivity: SeekGestureSensitivity,
    onToggleController: () -> Unit,
    onShowController: () -> Unit,
    onLockTap: () -> Unit,
    onTogglePlayOrReplay: () -> Unit,
    onDoubleSeekFeedback: (direction: Int, actualDeltaMs: Long) -> Unit,
    onLongPressSpeedChange: (Boolean) -> Unit,
    onSeekPreviewStart: (Long) -> Unit,
    onSeekPreviewTarget: (Long?) -> Unit,
    onSeekingChange: (Boolean) -> Unit,
    onVerticalGestureUpdate: (VerticalGestureSide, Float) -> Unit,
    onVerticalGestureEnd: () -> Unit,
    onBrightnessAdjusted: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    val hapticFeedback = LocalHapticFeedback.current
    val density = LocalDensity.current
    val verticalGestureDeadZonePx = with(density) { FULLSCREEN_GESTURE_VERTICAL_DEAD_ZONE.toPx() }
    val horizontalGestureDeadZonePx = with(density) { FULLSCREEN_GESTURE_HORIZONTAL_DEAD_ZONE.toPx() }

    val currentFullscreen by rememberUpdatedState(isFullscreen)
    val currentHasError by rememberUpdatedState(hasError)
    val currentIsPlaying by rememberUpdatedState(isPlaying)
    val currentSeekSensitivity by rememberUpdatedState(seekGestureSensitivity)

    val toggleControllerCallback by rememberUpdatedState(onToggleController)
    val showControllerCallback by rememberUpdatedState(onShowController)
    val lockTapCallback by rememberUpdatedState(onLockTap)
    val togglePlayOrReplayCallback by rememberUpdatedState(onTogglePlayOrReplay)
    val doubleSeekFeedbackCallback by rememberUpdatedState(onDoubleSeekFeedback)
    val longPressSpeedChangeCallback by rememberUpdatedState(onLongPressSpeedChange)
    val seekPreviewStartCallback by rememberUpdatedState(onSeekPreviewStart)
    val seekPreviewTargetCallback by rememberUpdatedState(onSeekPreviewTarget)
    val seekingChangeCallback by rememberUpdatedState(onSeekingChange)
    val verticalGestureUpdateCallback by rememberUpdatedState(onVerticalGestureUpdate)
    val verticalGestureEndCallback by rememberUpdatedState(onVerticalGestureEnd)
    val brightnessAdjustedCallback by rememberUpdatedState(onBrightnessAdjusted)

    Box(
        modifier = modifier
            .fillMaxSize()
            // 必须以 player 为 key：缓存命中原地换集时 player 与状态都会重建，
            // 不重启 pointerInput 会继续捕获已释放的旧 player
            .pointerInput(player, isInPip, isLocked) {
                if (isInPip) return@pointerInput
                if (isLocked) {
                    detectTapGestures(
                        onTap = { lockTapCallback() }
                    )
                    return@pointerInput
                }
                var longPressActive = false
                detectTapGestures(
                    onTap = { toggleControllerCallback() },
                    onDoubleTap = { tapOffset ->
                        // 出错时双击不做播放切换（错误层有独立重试按钮）
                        if (!currentHasError) {
                            val widthPx = size.width.toFloat()
                            val x = tapOffset.x.coerceIn(0f, widthPx)
                            val leftBoundary = widthPx * (0.5f - DOUBLE_TAP_CENTER_ZONE / 2f)
                            val rightBoundary = widthPx * (0.5f + DOUBLE_TAP_CENTER_ZONE / 2f)
                            val durationMs = progressState.durationMs
                            val currentPosMs = progressState.positionMs
                            when {
                                // 左半屏：快退 10 秒（总时长未就绪时不触发暂停）
                                x < leftBoundary -> if (durationMs > 0L) {
                                    val target = (currentPosMs - DOUBLE_TAP_SEEK_STEP_MS)
                                        .coerceAtLeast(0L)
                                    val actualDeltaMs = target - currentPosMs
                                    player.seekTo(target)
                                    progressState.positionMs = target
                                    doubleSeekFeedbackCallback(-1, actualDeltaMs)
                                }
                                // 右半屏：快进 10 秒（总时长未就绪时不触发暂停）
                                x > rightBoundary -> if (durationMs > 0L) {
                                    val target = (currentPosMs + DOUBLE_TAP_SEEK_STEP_MS)
                                        .coerceAtMost(durationMs)
                                    val actualDeltaMs = target - currentPosMs
                                    player.seekTo(target)
                                    progressState.positionMs = target
                                    doubleSeekFeedbackCallback(1, actualDeltaMs)
                                }
                                // 中央：播放/暂停（末集播完为重播），显示控制层给即时反馈
                                else -> {
                                    togglePlayOrReplayCallback()
                                    showControllerCallback()
                                }
                            }
                        }
                    },
                    onLongPress = {
                        // 仅正常播放中启用快放；暂停/出错时长按不响应，避免误导
                        if (!currentHasError && currentIsPlaying) {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                            longPressActive = true
                            longPressSpeedChangeCallback(true)
                        }
                    },
                    onPress = {
                        // 等待手指松开（或手势/协程被取消，如进入 PiP/锁屏/移出热区）；
                        // 用 try/finally 确保任何路径下长按快放都能复位
                        try {
                            tryAwaitRelease()
                        } finally {
                            if (longPressActive) {
                                longPressActive = false
                                longPressSpeedChangeCallback(false)
                            }
                        }
                    }
                )
            }
            .pointerInput(
                player,
                isInPip,
                isLocked,
                verticalGestureDeadZonePx,
                horizontalGestureDeadZonePx
            ) {
                if (isInPip || isLocked) return@pointerInput
                var accumulatedDx = 0f
                var startPositionMs = 0L
                var latestTargetMs: Long? = null
                var active = false
                var seekAllowed = false
                detectHorizontalDragGestures(
                    onDragStart = { startOffset ->
                        accumulatedDx = 0f
                        startPositionMs = progressState.positionMs
                        latestTargetMs = null
                        active = false
                        seekAllowed = !currentHasError && (
                            !currentFullscreen || isWithinPlayerGestureSafeZone(
                                startX = startOffset.x,
                                startY = startOffset.y,
                                widthPx = size.width.toFloat(),
                                heightPx = size.height.toFloat(),
                                verticalDeadZonePx = verticalGestureDeadZonePx,
                                horizontalDeadZonePx = horizontalGestureDeadZonePx
                            )
                            )
                    },
                    onDragEnd = {
                        if (active) {
                            latestTargetMs?.let { target ->
                                player.seekTo(target)
                                progressState.positionMs = target
                            }
                            seekingChangeCallback(false)
                        }
                        latestTargetMs = null
                        seekPreviewTargetCallback(null)
                        active = false
                        seekAllowed = false
                    },
                    onDragCancel = {
                        if (active) seekingChangeCallback(false)
                        latestTargetMs = null
                        seekPreviewTargetCallback(null)
                        active = false
                        seekAllowed = false
                    },
                    onHorizontalDrag = { _, dragAmount ->
                        val durationMs = progressState.durationMs
                        if (!seekAllowed || currentHasError || durationMs <= 0L) {
                            return@detectHorizontalDragGestures
                        }
                        if (!active) {
                            active = true
                            seekingChangeCallback(true)
                            seekPreviewStartCallback(startPositionMs)
                        }
                        accumulatedDx += dragAmount
                        val target = computeHorizontalSeekTargetMs(
                            startPositionMs = startPositionMs,
                            accumulatedDx = accumulatedDx,
                            widthPx = size.width.toFloat(),
                            durationMs = durationMs,
                            sensitivity = currentSeekSensitivity
                        )
                        latestTargetMs = target
                        seekPreviewTargetCallback(target)
                    }
                )
            }
            .pointerInput(
                player,
                isInPip,
                isLocked,
                verticalGestureDeadZonePx,
                horizontalGestureDeadZonePx
            ) {
                if (isInPip || isLocked) return@pointerInput
                var gestureSide = VerticalGestureSide.VOLUME
                var accumulatedDy = 0f
                var startValue = 0.5f
                var maxVolume = 15
                var lastAppliedVolume = -1
                var active = false
                var gestureAllowed = false
                detectVerticalDragGestures(
                    onDragStart = { startOffset ->
                        accumulatedDy = 0f
                        active = false
                        gestureAllowed = currentFullscreen &&
                            !currentHasError &&
                            isWithinPlayerGestureSafeZone(
                                startX = startOffset.x,
                                startY = startOffset.y,
                                widthPx = size.width.toFloat(),
                                heightPx = size.height.toFloat(),
                                verticalDeadZonePx = verticalGestureDeadZonePx,
                                horizontalDeadZonePx = horizontalGestureDeadZonePx
                            )
                        if (!gestureAllowed) return@detectVerticalDragGestures
                        gestureSide = classifyVerticalGestureSide(
                            startX = startOffset.x,
                            widthPx = size.width.toFloat().coerceAtLeast(1f)
                        )
                        if (gestureSide == VerticalGestureSide.BRIGHTNESS) {
                            val raw = activity?.window?.attributes?.screenBrightness
                                ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                            startValue = if (raw in 0f..1f) {
                                raw
                            } else {
                                readSystemBrightnessFraction(context)
                            }
                        } else {
                            maxVolume = audioManager
                                .getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                .coerceAtLeast(1)
                            val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                            lastAppliedVolume = currentVol
                            startValue = currentVol.toFloat() / maxVolume.toFloat()
                        }
                    },
                    onDragEnd = {
                        if (active) verticalGestureEndCallback()
                        active = false
                        gestureAllowed = false
                    },
                    onDragCancel = {
                        if (active) verticalGestureEndCallback()
                        active = false
                        gestureAllowed = false
                    },
                    onVerticalDrag = { _, dragAmount ->
                        if (!gestureAllowed || !currentFullscreen || currentHasError) {
                            return@detectVerticalDragGestures
                        }
                        active = true
                        accumulatedDy += dragAmount
                        val heightPx = size.height.toFloat().coerceAtLeast(1f)
                        if (gestureSide == VerticalGestureSide.BRIGHTNESS) {
                            val targetBrightness = computeDraggedBrightness(
                                startBrightness = startValue,
                                accumulatedDy = accumulatedDy,
                                heightPx = heightPx
                            )
                            activity?.window?.let { win ->
                                val lp = win.attributes
                                lp.screenBrightness = targetBrightness
                                win.attributes = lp
                                brightnessAdjustedCallback()
                            }
                            verticalGestureUpdateCallback(
                                VerticalGestureSide.BRIGHTNESS,
                                targetBrightness
                            )
                        } else {
                            val (targetVol, nextFraction) = computeDraggedVolume(
                                startFraction = startValue,
                                accumulatedDy = accumulatedDy,
                                heightPx = heightPx,
                                maxVolume = maxVolume
                            )
                            if (targetVol != lastAppliedVolume) {
                                audioManager.setStreamVolume(
                                    AudioManager.STREAM_MUSIC,
                                    targetVol,
                                    0
                                )
                                lastAppliedVolume = targetVol
                            }
                            verticalGestureUpdateCallback(
                                VerticalGestureSide.VOLUME,
                                nextFraction
                            )
                        }
                    }
                )
            }
    )
}
