package com.av123.video.ui.components.player

import androidx.compose.runtime.Immutable
import com.av123.video.data.playback.SegmentCacheState
import com.av123.video.data.prefs.DEFAULT_PLAYBACK_SPEEDS
import com.av123.video.data.prefs.DEFAULT_PROGRESS_BAR_ACTRESS_AVATAR_DP
import com.av123.video.data.prefs.DEFAULT_PROGRESS_BAR_AVATAR_BORDER_DP
import com.av123.video.data.prefs.SeekGestureSensitivity
import com.av123.video.data.prefs.VideoBackBufferSize
import com.av123.video.data.prefs.VideoBufferSize

/**
 * 播放器 UI 配置聚合对象：收敛透传于详情页、播放区、播放器与控制层之间的设置项与缓存展示状态。
 */
@Immutable
data class PlayerUiConfig(
    val pipEnabled: Boolean = true,
    val autoPlayNext: Boolean = true,
    val flipToExitEnabled: Boolean = false,
    val showBufferHealth: Boolean = false,
    val showNetworkSpeed: Boolean = true,
    val showFullscreenNetworkSpeed: Boolean = false,
    val wifiBufferSize: VideoBufferSize = VideoBufferSize.DEFAULT_WIFI,
    val cellularBufferSize: VideoBufferSize = VideoBufferSize.DEFAULT_CELLULAR,
    val backBufferSize: VideoBackBufferSize = VideoBackBufferSize.DEFAULT,
    val seekGestureSensitivity: SeekGestureSensitivity = SeekGestureSensitivity.STANDARD,
    val showSpeedButton: Boolean = true,
    val showEpisodeButton: Boolean = true,
    val showTrackButton: Boolean = true,
    val speedOptions: List<Float> = DEFAULT_PLAYBACK_SPEEDS,
    val progressBarActressAvatarEnabled: Boolean = true,
    val progressBarActressAvatarSizeDp: Int = DEFAULT_PROGRESS_BAR_ACTRESS_AVATAR_DP,
    val progressBarActressAvatarDragZoomEnabled: Boolean = true,
    val progressBarActressAvatarBorderDp: Float = DEFAULT_PROGRESS_BAR_AVATAR_BORDER_DP,
    val actressAvatarUrls: List<String> = emptyList(),
    val cachedSlots: List<SegmentCacheState> = emptyList(),
    val isCachePinned: Boolean = false,
    val memoryOnlySegmentCache: Boolean = false,
    val useMediaCache: Boolean = true
)

/**
 * 播放器与外部业务层的交互回调聚合对象。
 */
@Immutable
data class PlayerUiCallbacks(
    val onFullscreenChange: (Boolean) -> Unit = {},
    val onPlaybackReady: () -> Unit = {},
    val onPlaybackError: () -> Unit = {},
    val onPlaybackErrorDetail: ((androidx.media3.common.PlaybackException) -> Unit)? = null,
    val onReResolve: (() -> Unit)? = null,
    val onSelectEpisode: (Int) -> Unit = {},
    /** 当前选集代次：随切集递增，播放器进度回调原样携带，供业务层拒绝旧实例迟到回调 */
    val playbackEpoch: Int = 0,
    val onPlaybackProgress: (
        episodeIndex: Int,
        positionMs: Long,
        durationMs: Long,
        epoch: Int
    ) -> Unit = { _, _, _, _ -> },
    val onPlayingElapsed: (deltaMs: Long) -> Unit = {},
    val onEpisodeEnded: () -> Unit = {},
    val onAutoPlayNextChange: (Boolean) -> Unit = {},
    val onFlipToExitChange: (Boolean) -> Unit = {},
    val onShowBufferHealthChange: (Boolean) -> Unit = {},
    val onShowNetworkSpeedChange: (Boolean) -> Unit = {},
    val onShowFullscreenNetworkSpeedChange: (Boolean) -> Unit = {},
    val onWifiBufferSizeChange: (VideoBufferSize) -> Unit = {},
    val onCellularBufferSizeChange: (VideoBufferSize) -> Unit = {},
    val onBackBufferSizeChange: (VideoBackBufferSize) -> Unit = {},
    val onShowSpeedButtonChange: (Boolean) -> Unit = {},
    val onShowEpisodeButtonChange: (Boolean) -> Unit = {},
    val onShowTrackButtonChange: (Boolean) -> Unit = {},
    val onSpeedOptionsChange: (List<Float>) -> Unit = {},
    val onProgressBarActressAvatarChange: (Boolean) -> Unit = {},
    val onMemoryOnlySegmentCacheChange: (Boolean) -> Unit = {},
    val onTogglePinCache: () -> Unit = {},
    val onAbLoopChanged: (AbLoopState) -> Unit = {}
)

/**
 * 播放器内部控制层回调聚合对象（由 [VideoPlayer] 提供给 [PlayerControls]）。
 */
@Immutable
internal data class PlayerControlsCallbacks(
    val onTitleBack: () -> Unit = {},
    val onTogglePlay: () -> Unit = {},
    val onSeek: (Long) -> Unit = {},
    val onSeekDragStateChange: (Boolean) -> Unit = {},
    val onSpeedChange: (Float) -> Unit = {},
    val onTrackSelected: (VideoTrack?) -> Unit = {},
    val onControlPopupVisibleChange: (Boolean) -> Unit = {},
    val onToggleFullscreen: () -> Unit = {},
    val onEnterPip: () -> Unit = {},
    val onShowPlaybackStats: () -> Unit = {},
    val onSetAbPointA: () -> Unit = {},
    val onSetAbPointB: () -> Unit = {},
    val onClearAbLoop: () -> Unit = {}
)
