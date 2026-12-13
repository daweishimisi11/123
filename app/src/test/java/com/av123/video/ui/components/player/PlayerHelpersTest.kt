package com.av123.video.ui.components.player

import android.media.AudioManager
import androidx.compose.ui.Alignment
import androidx.media3.common.Player
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.prefs.SeekGestureSensitivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerHelpersTest {

    @Test
    fun `shouldReResolveOnError triggers re-resolve for 4xx except 429 or repeated failures`() {
        assertTrue(shouldReResolveOnError(httpStatusCode = 403, retryAttempts = 0))
        assertTrue(shouldReResolveOnError(httpStatusCode = 404, retryAttempts = 0))
        assertFalse(shouldReResolveOnError(httpStatusCode = 429, retryAttempts = 0))
        assertFalse(shouldReResolveOnError(httpStatusCode = 502, retryAttempts = 0))
        assertFalse(shouldReResolveOnError(httpStatusCode = null, retryAttempts = 0))
        assertTrue(shouldReResolveOnError(httpStatusCode = null, retryAttempts = 1))
        assertTrue(shouldReResolveOnError(httpStatusCode = 502, retryAttempts = 1))
    }

    @Test
    fun `vertical gesture helpers classify halves and clamp brightness and volume`() {
        assertEquals(
            VerticalGestureSide.BRIGHTNESS,
            classifyVerticalGestureSide(startX = 100f, widthPx = 1000f)
        )
        assertEquals(
            VerticalGestureSide.VOLUME,
            classifyVerticalGestureSide(startX = 500f, widthPx = 1000f)
        )
        assertEquals(
            Alignment.CenterEnd,
            gestureOverlayAlignment(VerticalGestureSide.BRIGHTNESS)
        )
        assertEquals(
            Alignment.CenterStart,
            gestureOverlayAlignment(VerticalGestureSide.VOLUME)
        )

        val brightened = computeDraggedBrightness(
            startBrightness = 0.2f,
            accumulatedDy = -375f,
            heightPx = 1000f
        )
        assertEquals(0.7f, brightened, 0.001f)
        assertEquals(
            0.01f,
            computeDraggedBrightness(startBrightness = 0.1f, accumulatedDy = 500f, heightPx = 1000f),
            0.001f
        )
        assertEquals(
            1.0f,
            computeDraggedBrightness(startBrightness = 0.8f, accumulatedDy = -500f, heightPx = 1000f),
            0.001f
        )

        val (volUp, fracUp) = computeDraggedVolume(
            startFraction = 0.2f,
            accumulatedDy = -375f,
            heightPx = 1000f,
            maxVolume = 15
        )
        assertEquals(0.7f, fracUp, 0.001f)
        assertEquals(11, volUp)
        val (volMin, _) = computeDraggedVolume(
            startFraction = 0.1f,
            accumulatedDy = 500f,
            heightPx = 1000f,
            maxVolume = 15
        )
        assertEquals(0, volMin)
    }

    @Test
    fun `isMusicVolumeBroadcast filters music stream volume and mute events`() {
        assertTrue(isMusicVolumeBroadcast(ACTION_VOLUME_CHANGED, AudioManager.STREAM_MUSIC))
        assertTrue(isMusicVolumeBroadcast(ACTION_STREAM_MUTE_CHANGED, AudioManager.STREAM_MUSIC))
        assertTrue(isMusicVolumeBroadcast(ACTION_VOLUME_CHANGED, -1))
        assertFalse(isMusicVolumeBroadcast(ACTION_VOLUME_CHANGED, AudioManager.STREAM_RING))
        assertFalse(isMusicVolumeBroadcast("android.intent.action.OTHER", AudioManager.STREAM_MUSIC))
    }

    @Test
    fun `shouldKeepScreenOn keeps screen awake during active or fullscreen buffering playback`() {
        assertTrue(
            shouldKeepScreenOn(
                isPlaying = true,
                playWhenReady = true,
                playbackState = Player.STATE_READY,
                isFullscreen = true,
                isInPip = false,
                hasError = false
            )
        )
        assertTrue(
            shouldKeepScreenOn(
                isPlaying = false,
                playWhenReady = true,
                playbackState = Player.STATE_BUFFERING,
                isFullscreen = true,
                isInPip = false,
                hasError = false
            )
        )
        assertFalse(
            shouldKeepScreenOn(
                isPlaying = false,
                playWhenReady = false,
                playbackState = Player.STATE_READY,
                isFullscreen = true,
                isInPip = false,
                hasError = false
            )
        )
        assertFalse(
            shouldKeepScreenOn(
                isPlaying = false,
                playWhenReady = true,
                playbackState = Player.STATE_ENDED,
                isFullscreen = true,
                isInPip = false,
                hasError = false
            )
        )
        assertFalse(
            shouldKeepScreenOn(
                isPlaying = true,
                playWhenReady = true,
                playbackState = Player.STATE_READY,
                isFullscreen = true,
                isInPip = true,
                hasError = false
            )
        )
        assertFalse(
            shouldKeepScreenOn(
                isPlaying = true,
                playWhenReady = true,
                playbackState = Player.STATE_READY,
                isFullscreen = true,
                isInPip = false,
                hasError = true
            )
        )
    }

    @Test
    fun `computeHorizontalSeekTargetMs scales fine scrubbing independently of long duration`() {
        val oneHourMs = 3_600_000L
        val startMs = 600_000L

        // 默认适中档（全屏=90s）：划过 10% 屏幕只微调 9 秒，不会因为长片跳几分钟
        val standard10Pct = computeHorizontalSeekTargetMs(
            startPositionMs = startMs,
            accumulatedDx = 100f,
            widthPx = 1000f,
            durationMs = oneHourMs,
            sensitivity = SeekGestureSensitivity.STANDARD
        )
        assertEquals(609_000L, standard10Pct)

        // 精细档（全屏=60s）：划过 10% 屏幕微调 6 秒
        val fine10Pct = computeHorizontalSeekTargetMs(
            startPositionMs = startMs,
            accumulatedDx = 100f,
            widthPx = 1000f,
            durationMs = oneHourMs,
            sensitivity = SeekGestureSensitivity.FINE
        )
        assertEquals(606_000L, fine10Pct)

        // 较快档（全屏=180s）：划过半屏微调 90 秒
        val fastHalf = computeHorizontalSeekTargetMs(
            startPositionMs = startMs,
            accumulatedDx = -500f,
            widthPx = 1000f,
            durationMs = oneHourMs,
            sensitivity = SeekGestureSensitivity.FAST
        )
        assertEquals(510_000L, fastHalf)

        // 极短视频（30s）：上限钳制到视频总时长，不超出
        val shortClip = computeHorizontalSeekTargetMs(
            startPositionMs = 10_000L,
            accumulatedDx = 500f,
            widthPx = 1000f,
            durationMs = 30_000L,
            sensitivity = SeekGestureSensitivity.STANDARD
        )
        assertEquals(25_000L, shortClip)

        // 边界钳制：不超过 [0, durationMs]
        assertEquals(
            0L,
            computeHorizontalSeekTargetMs(
                startPositionMs = 5_000L,
                accumulatedDx = -800f,
                widthPx = 1000f,
                durationMs = oneHourMs,
                sensitivity = SeekGestureSensitivity.STANDARD
            )
        )
    }

    @Test
    fun `formatSeekDeltaSeconds formats signed second offsets and omits zero`() {
        assertNull(formatSeekDeltaSeconds(10_000L, 10_200L))
        assertEquals("+12s", formatSeekDeltaSeconds(60_000L, 72_000L))
        assertEquals("-8s", formatSeekDeltaSeconds(60_000L, 52_000L))
    }

    @Test
    fun `resolveVolumeMuteToggle mutes active audio and restores previous volume on unmute`() {
        assertEquals(
            VolumeMuteAction.MuteStream,
            resolveVolumeMuteToggle(
                currentVolume = 8,
                isMuted = false,
                lastNonZeroVolume = 8,
                maxVolume = 15
            )
        )
        assertEquals(
            VolumeMuteAction.Unmute(restoreVolume = null),
            resolveVolumeMuteToggle(
                currentVolume = 8,
                isMuted = true,
                lastNonZeroVolume = 8,
                maxVolume = 15
            )
        )
        assertEquals(
            VolumeMuteAction.Unmute(restoreVolume = 8),
            resolveVolumeMuteToggle(
                currentVolume = 0,
                isMuted = true,
                lastNonZeroVolume = 8,
                maxVolume = 15
            )
        )
        assertEquals(
            VolumeMuteAction.Unmute(restoreVolume = 5),
            resolveVolumeMuteToggle(
                currentVolume = 0,
                isMuted = false,
                lastNonZeroVolume = 0,
                maxVolume = 15
            )
        )
    }

    @Test
    fun `isWithinPlayerGestureSafeZone rejects system bar edge dead zones and accepts interior`() {
        val width = 2400f
        val height = 1080f
        val vDead = 150f
        val hDead = 72f

        // 顶部下拉状态栏死区
        assertFalse(isWithinPlayerGestureSafeZone(300f, 80f, width, height, vDead, hDead))
        assertFalse(isWithinPlayerGestureSafeZone(2000f, 149f, width, height, vDead, hDead))

        // 底部上滑导航栏死区
        assertFalse(isWithinPlayerGestureSafeZone(300f, 1000f, width, height, vDead, hDead))
        assertFalse(isWithinPlayerGestureSafeZone(2000f, 931f, width, height, vDead, hDead))

        // 左右全面屏侧滑返回死区
        assertFalse(isWithinPlayerGestureSafeZone(40f, 540f, width, height, vDead, hDead))
        assertFalse(isWithinPlayerGestureSafeZone(2360f, 540f, width, height, vDead, hDead))

        // 左右中间安全区域正常响应亮度与音量手势
        assertTrue(isWithinPlayerGestureSafeZone(300f, 540f, width, height, vDead, hDead))
        assertTrue(isWithinPlayerGestureSafeZone(2000f, 540f, width, height, vDead, hDead))
        assertTrue(isWithinPlayerGestureSafeZone(300f, 150f, width, height, vDead, hDead))
        assertTrue(isWithinPlayerGestureSafeZone(2000f, 930f, width, height, vDead, hDead))
    }

    @Test
    fun `auto track resolution labels show active height directly and fallback cleanly`() {
        assertEquals("720p", formatResolutionBadge(720))
        assertEquals(null, formatResolutionBadge(0))

        // 自动档已识别当前播放高度时，底部直接显示分辨率（480p / 720p / 1080p）
        assertEquals(
            "720p",
            resolveAutoTrackButtonLabel(
                selectedTrack = null,
                activeHeight = 720,
                autoFallbackLabel = "自动"
            )
        )
        assertEquals(
            "自动",
            resolveAutoTrackButtonLabel(
                selectedTrack = null,
                activeHeight = 0,
                autoFallbackLabel = "自动"
            )
        )
        assertEquals(
            "自动 (1080p)",
            resolveAutoTrackMenuLabel(autoLabel = "自动", activeHeight = 1080)
        )
        assertEquals(
            "自动",
            resolveAutoTrackMenuLabel(autoLabel = "自动", activeHeight = 0)
        )
    }

    @Test
    fun `buffer health seconds and health level clamp negatives and classify tiers`() {
        assertEquals(0f, computeBufferHealthSeconds(positionMs = 10_000L, bufferedPositionMs = 8_000L), 0.001f)
        assertEquals(12.4f, computeBufferHealthSeconds(positionMs = 5_000L, bufferedPositionMs = 17_400L), 0.001f)
        assertEquals("12.4s", formatBufferHealthSeconds(12.4f))
        assertEquals("0.0s", formatBufferHealthSeconds(-1.2f))

        assertEquals(BufferHealthLevel.LOW, resolveBufferHealthLevel(1.5f))
        assertEquals(BufferHealthLevel.FAIR, resolveBufferHealthLevel(6.0f))
        assertEquals(BufferHealthLevel.GOOD, resolveBufferHealthLevel(12.4f))
    }

    @Test
    fun `ab loop helpers set points, swap reversed points, and trigger loop seek accurately`() {
        val initial = AbLoopState()
        assertFalse(initial.isActive)

        // 未设 A 点直接设 B 点（>= 500ms）时默认从 0ms 开始循环
        val bOnly = setAbLoopPointB(initial, positionMs = 15_000L, durationMs = 60_000L)
        assertEquals(AbLoopState(pointAMs = 0L, pointBMs = 15_000L), bOnly)
        assertTrue(bOnly.isActive)

        // 设 A 点：若新 A 点晚于旧 B 点附近，自动清空旧 B 点等待重设
        val movedA = setAbLoopPointA(bOnly, positionMs = 20_000L, durationMs = 60_000L)
        assertEquals(AbLoopState(pointAMs = 20_000L, pointBMs = null), movedA)
        assertFalse(movedA.isActive)

        // 再设一个早于 A 点的 B 点：自动交换为 [B, A]
        val swapped = setAbLoopPointB(movedA, positionMs = 8_000L, durationMs = 60_000L)
        assertEquals(AbLoopState(pointAMs = 8_000L, pointBMs = 20_000L), swapped)
        assertTrue(swapped.isActive)

        // 正常设 B 点与触发回跳检查（拖动进度条期间不触发）
        assertNull(shouldTriggerAbLoopSeek(swapped, positionMs = 19_900L, isSeeking = false))
        assertNull(shouldTriggerAbLoopSeek(swapped, positionMs = 20_100L, isSeeking = true))
        assertEquals(8_000L, shouldTriggerAbLoopSeek(swapped, positionMs = 20_000L, isSeeking = false))
        assertEquals(8_000L, shouldTriggerAbLoopSeek(swapped, positionMs = 20_250L, isSeeking = false))
    }

    @Test
    fun `normalizeSystemBrightness handles OEM high max ranges without jumping to 100 percent`() {
        assertEquals(128f / 255f, normalizeSystemBrightness(current = 128, maxBrightness = 255), 0.001f)
        assertEquals(1024f / 2047f, normalizeSystemBrightness(current = 1024, maxBrightness = 2047), 0.001f)
        assertEquals(2048f / 4095f, normalizeSystemBrightness(current = 2048, maxBrightness = 4095), 0.001f)
        assertEquals(3000f / 10000f, normalizeSystemBrightness(current = 3000, maxBrightness = 10000), 0.001f)
        assertEquals(1000f / 2047f, normalizeSystemBrightness(current = 1000, maxBrightness = null), 0.001f)
        assertEquals(3000f / 4095f, normalizeSystemBrightness(current = 3000, maxBrightness = null), 0.001f)
        assertEquals(0.5f, normalizeSystemBrightness(current = 8000, maxBrightness = null), 0.001f)
        assertEquals(0.01f, normalizeSystemBrightness(current = 0, maxBrightness = 255), 0.001f)
    }

    @Test
    fun `resolvePipAspectRatioPair clamps extreme ratios and preserves standard ratios`() {
        assertEquals(16 to 9, resolvePipAspectRatioPair(videoWidth = 0, videoHeight = 0))
        assertEquals(1920 to 1080, resolvePipAspectRatioPair(videoWidth = 1920, videoHeight = 1080))
        assertEquals(4 to 3, resolvePipAspectRatioPair(videoWidth = 4, videoHeight = 3))
        assertEquals(42 to 100, resolvePipAspectRatioPair(videoWidth = 9, videoHeight = 30))
        assertEquals(238 to 100, resolvePipAspectRatioPair(videoWidth = 30, videoHeight = 9))
    }

    @Test
    fun `resolveEffectiveFullscreen synchronizes compact layout with actual window orientation`() {
        // 竖屏进入全屏：屏幕仍在竖屏时保持 false，避免先弹横屏 UI 与上下黑边；横屏帧到达后同步为 true
        assertFalse(
            resolveEffectiveFullscreen(
                requestedFullscreen = true,
                wasEffectiveFullscreen = false,
                isLandscape = false,
                isExpandedScreen = false,
                isInMultiWindow = false,
                rotationFallbackElapsed = false
            )
        )
        assertTrue(
            resolveEffectiveFullscreen(
                requestedFullscreen = true,
                wasEffectiveFullscreen = false,
                isLandscape = true,
                isExpandedScreen = false,
                isInMultiWindow = false,
                rotationFallbackElapsed = false
            )
        )

        // 横屏退出全屏：屏幕仍在横屏时保持 true，避免视频先按 16:9 宽度拉伸；竖屏帧到达后同步为 false
        assertTrue(
            resolveEffectiveFullscreen(
                requestedFullscreen = false,
                wasEffectiveFullscreen = true,
                isLandscape = true,
                isExpandedScreen = false,
                isInMultiWindow = false,
                rotationFallbackElapsed = false
            )
        )
        assertFalse(
            resolveEffectiveFullscreen(
                requestedFullscreen = false,
                wasEffectiveFullscreen = true,
                isLandscape = false,
                isExpandedScreen = false,
                isInMultiWindow = false,
                rotationFallbackElapsed = false
            )
        )

        // 非全屏会话不因横屏倾斜误切全屏；展开屏/分屏/超时兜底直接跟随 requestedFullscreen
        assertFalse(
            resolveEffectiveFullscreen(
                requestedFullscreen = false,
                wasEffectiveFullscreen = false,
                isLandscape = true,
                isExpandedScreen = false,
                isInMultiWindow = false,
                rotationFallbackElapsed = false
            )
        )
        assertTrue(
            resolveEffectiveFullscreen(
                requestedFullscreen = true,
                wasEffectiveFullscreen = false,
                isLandscape = false,
                isExpandedScreen = true,
                isInMultiWindow = false,
                rotationFallbackElapsed = false
            )
        )
        assertTrue(
            resolveEffectiveFullscreen(
                requestedFullscreen = true,
                wasEffectiveFullscreen = false,
                isLandscape = false,
                isExpandedScreen = false,
                isInMultiWindow = true,
                rotationFallbackElapsed = false
            )
        )
        assertTrue(
            resolveEffectiveFullscreen(
                requestedFullscreen = true,
                wasEffectiveFullscreen = false,
                isLandscape = false,
                isExpandedScreen = false,
                isInMultiWindow = false,
                rotationFallbackElapsed = true
            )
        )
    }

    @Test
    fun `accumulateDoubleSeekFeedback accumulates same direction, clamps actual seconds, and resets on direction switch`() {
        val first = accumulateDoubleSeekFeedback(current = null, direction = 1, actualDeltaMs = 10_000L)
        assertEquals(1, first?.direction)
        assertEquals(10, first?.displaySeconds)

        val second = accumulateDoubleSeekFeedback(current = first, direction = 1, actualDeltaMs = 10_000L)
        assertEquals(20, second?.displaySeconds)

        val third = accumulateDoubleSeekFeedback(current = second, direction = 1, actualDeltaMs = 10_000L)
        assertEquals(30, third?.displaySeconds)

        // 接近片尾仅实际前进 4.4s 时，按实际跳转秒数累加为 34s
        val clampedTail = accumulateDoubleSeekFeedback(current = third, direction = 1, actualDeltaMs = 4_400L)
        assertEquals(34, clampedTail?.displaySeconds)

        // 中途切换为快退，立即重置为 -10s
        val reversed = accumulateDoubleSeekFeedback(current = clampedTail, direction = -1, actualDeltaMs = -10_000L)
        assertEquals(-1, reversed?.direction)
        assertEquals(10, reversed?.displaySeconds)

        // 起点/终点 0 位移首次触发时不显示 +0s/-0s
        assertNull(accumulateDoubleSeekFeedback(current = null, direction = -1, actualDeltaMs = 0L))
    }

    @Test
    fun `bottom control visibility rules hide A-B in portrait and allow single-track resolution everywhere`() {
        assertFalse(shouldShowAbRepeatButton(isFullscreen = false))
        assertTrue(shouldShowAbRepeatButton(isFullscreen = true))

        assertFalse(shouldShowTrackButton(showTrackButton = false, availableTrackCount = 2, activeTrackHeight = 720))
        assertFalse(shouldShowTrackButton(showTrackButton = true, availableTrackCount = 0, activeTrackHeight = 0))
        assertTrue(shouldShowTrackButton(showTrackButton = true, availableTrackCount = 1, activeTrackHeight = 0))
        assertTrue(shouldShowTrackButton(showTrackButton = true, availableTrackCount = 0, activeTrackHeight = 720))
    }

    @Test
    fun `extractVideoActressAvatarUrls filters non-actress chips and placeholders while preserving order`() {
        val video = Video(
            id = "demo-1",
            title = "Demo",
            category = "HD",
            infoRows = listOf(
                VideoInfoRow(
                    label = "女优",
                    value = "A B C D",
                    chips = listOf(
                        InfoChip(text = "NoAvatar", path = "/cn/actresses/no-avatar", avatarUrl = ""),
                        InfoChip(
                            text = "SvgPlaceholder",
                            path = "/cn/actresses/svg",
                            avatarUrl = "data:image/svg+xml,%3Csvg%3E%3C/svg%3E"
                        ),
                        InfoChip(
                            text = "ActressOne",
                            path = "/cn/actresses/one",
                            avatarUrl = "https://cdn.example.com/one.jpg"
                        ),
                        InfoChip(
                            text = "ActressTwo",
                            path = "/idol/two",
                            avatarUrl = "https://cdn.example.com/two.webp"
                        ),
                        InfoChip(
                            text = "ActressOneDup",
                            path = "/cn/actresses/one-dup",
                            avatarUrl = "https://cdn.example.com/one.jpg"
                        )
                    )
                ),
                VideoInfoRow(
                    label = "类别",
                    value = "Genre",
                    chips = listOf(
                        InfoChip(
                            text = "GenreChip",
                            path = "/cn/genres/11",
                            avatarUrl = "https://cdn.example.com/genre.jpg"
                        )
                    )
                )
            )
        )
        assertEquals(
            listOf("https://cdn.example.com/one.jpg", "https://cdn.example.com/two.webp"),
            extractVideoActressAvatarUrls(video)
        )
    }

    @Test
    fun `resolveActressThumbAvatarUrl falls back across candidates and disabled state`() {
        val candidates = listOf(
            "data:image/svg+xml,%3Csvg/%3E",
            "https://cdn.example.com/first.jpg",
            "https://cdn.example.com/second.jpg"
        )
        assertNull(resolveActressThumbAvatarUrl(enabled = false, candidateAvatarUrls = candidates, failedUrls = emptySet()))
        assertEquals(
            "https://cdn.example.com/first.jpg",
            resolveActressThumbAvatarUrl(enabled = true, candidateAvatarUrls = candidates, failedUrls = emptySet())
        )
        assertEquals(
            "https://cdn.example.com/second.jpg",
            resolveActressThumbAvatarUrl(
                enabled = true,
                candidateAvatarUrls = candidates,
                failedUrls = setOf("https://cdn.example.com/first.jpg")
            )
        )
        assertNull(
            resolveActressThumbAvatarUrl(
                enabled = true,
                candidateAvatarUrls = candidates,
                failedUrls = setOf("https://cdn.example.com/first.jpg", "https://cdn.example.com/second.jpg")
            )
        )
    }

    @Test
    fun `resolvePortraitAvatarSizeDp scales by 9 over 16 with ceiling rounding`() {
        assertEquals(9, resolvePortraitAvatarSizeDp(16))
        assertEquals(13, resolvePortraitAvatarSizeDp(22))
        assertEquals(18, resolvePortraitAvatarSizeDp(32))
        assertEquals(24, resolvePortraitAvatarSizeDp(42))
    }

    @Test
    fun `resolveHorizontalSeekBubbleBottomPaddingDp derives from slider and overlay geometry`() {
        // 呼出态：8（底栏内边距）+ 42（按钮行）+ 21（容器半高）+ 21（头像半径）+ 10（安全间距）
        // 胶囊底边落在滑块上沿之上，避免盖住头像/圆点
        assertEquals(
            102,
            resolveHorizontalSeekBubbleBottomPaddingDp(
                isControllerVisible = true,
                isFullscreen = false,
                avatarSizeDp = 42,
                sliderContainerHeightDp = 42f
            )
        )
        assertEquals(
            102,
            resolveHorizontalSeekBubbleBottomPaddingDp(
                isControllerVisible = true,
                isFullscreen = true,
                avatarSizeDp = 42,
                sliderContainerHeightDp = 42f
            )
        )
        // 未呼出-横屏：68.5（MiniSeekOverlay 高度）+ 10 → 79
        assertEquals(
            79,
            resolveHorizontalSeekBubbleBottomPaddingDp(
                isControllerVisible = false,
                isFullscreen = true,
                avatarSizeDp = 42,
                sliderContainerHeightDp = 42f,
                miniOverlayHeightDp = 68.5f
            )
        )
        // 未呼出-竖屏：贴底 4dp
        assertEquals(
            4,
            resolveHorizontalSeekBubbleBottomPaddingDp(
                isControllerVisible = false,
                isFullscreen = false,
                avatarSizeDp = 42,
                sliderContainerHeightDp = 42f,
                miniOverlayHeightDp = 68.5f
            )
        )
        // 头像 16dp：thumbRadius = max(7, 8) = 8，容器半高仍为 21
        assertEquals(
            89,
            resolveHorizontalSeekBubbleBottomPaddingDp(
                isControllerVisible = true,
                isFullscreen = false,
                avatarSizeDp = 16,
                sliderContainerHeightDp = 42f
            )
        )
    }

    @Test
    fun `mini seek geometry constants stay in sync with bubble track`() {
        assertEquals(56f, resolveMiniSeekTrackInsetDp(), 0.001f)
        // 头像模式：直径 = (avatar - 2) * 1.25，与 MiniSeekBar 一致
        assertEquals(50f, resolveMiniSeekThumbDiameterDp(42, true), 0.001f)
        assertEquals(25f, resolveMiniSeekThumbDiameterDp(22, true), 0.001f)
        // 未启用头像时回退默认 14dp 圆点
        assertEquals(14f, resolveMiniSeekThumbDiameterDp(42, false), 0.001f)
        // 关闭拖动放大时回退到 (avatar - 2)
        assertEquals(40f, resolveMiniSeekThumbDiameterDp(42, true, false), 0.001f)
        assertEquals(14f, resolveMiniSeekThumbDiameterDp(0, false), 0.001f)
    }

    @Test
    fun `resolveMiniSeekOverlayHeightDp respects avatar size and lower bound`() {
        assertEquals(54f, resolveMiniSeekOverlayHeightDp(false, 42), 0.001f)
        assertEquals(68.5f, resolveMiniSeekOverlayHeightDp(true, 42), 0.001f)
        assertEquals(54f, resolveMiniSeekOverlayHeightDp(true, 16), 0.001f)
    }

    @Test
    fun `resolveThumbRadiusDp respects avatar toggle and lower bound`() {
        assertEquals(7f, resolveThumbRadiusDp(42, false), 0.001f)
        assertEquals(21f, resolveThumbRadiusDp(42, true), 0.001f)
        assertEquals(8f, resolveThumbRadiusDp(16, true), 0.001f)
    }
}
