package com.av123.video.ui.components.player

import android.content.ComponentCallbacks2
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.lifecycle.ViewModel
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.av123.video.data.net.HttpClient
import com.av123.video.data.playback.MediaCache
import com.av123.video.data.playback.MediaCacheVideoMeta
import com.av123.video.data.playback.isLocalFilePlaybackUrl
import com.av123.video.data.prefs.VideoBackBufferSize
import com.av123.video.data.prefs.VideoBufferSize
import com.av123.video.data.source.isLtxTokenPlaylistUrl
import com.av123.video.shouldReleaseIdlePlayerOnTrimMemory
import java.util.concurrent.atomic.AtomicReference

/**
 * 播放器 detach/续播状态机：与 [ExoPlayer] 解耦，便于单元测试覆盖；
 * 真正释放解码器的副作用由 [PlayerViewModel] 根据该状态机的返回值执行。
 */
internal class PlayerDetachState {
    /** 离开组合前是否正在播放，重新挂载时消费一次 */
    private var wasPlayingBeforeDetach = false

    /** 当前播放器是否已 detach（低内存兜底只释放 detach 状态的实例） */
    var detached = false
        private set

    /** 切版本等场景：下一次 detach 直接释放解码器 */
    private var releaseOnDetach = false

    /**
     * 当前播放器实例是否仍处于首次挂载阶段（允许应用历史 startPositionMs）。
     * 新建实例/clear 后为 true；一旦 detach（保活离开）即置 false，
     * 同实例再次挂载（演员页/标签页返回）不再用旧历史快照重复 seek。
     */
    private var initialSeekAllowed = true

    /**
     * @param playing 传入实例当前是否正在播放
     * @return true 表示需要暂停播放器；false 表示已安排释放，勿再操作该实例（或实例身份不匹配）
     */
    fun markDetached(playing: Boolean): Boolean {
        if (releaseOnDetach) {
            releaseOnDetach = false
            wasPlayingBeforeDetach = false
            initialSeekAllowed = false
            return false
        }
        wasPlayingBeforeDetach = playing || wasPlayingBeforeDetach
        detached = true
        initialSeekAllowed = false
        return true
    }

    /** 同实例已接回后不再允许历史 seek；新建实例/释放重置后恢复 */
    fun shouldApplyInitialSeek(): Boolean = initialSeekAllowed

    /** 仅读取离开前是否处于播放态，不消费续播标记 */
    fun peekWasPlaying(): Boolean = wasPlayingBeforeDetach

    /** 重新挂载时消费一次续播标记，并清掉 detach 状态 */
    fun consumeResumeOnAttach(): Boolean {
        detached = false
        return wasPlayingBeforeDetach.also { wasPlayingBeforeDetach = false }
    }

    fun requestReleaseOnDetach() {
        releaseOnDetach = true
    }

    fun clear() {
        wasPlayingBeforeDetach = false
        detached = false
        releaseOnDetach = false
        initialSeekAllowed = true
    }
}

internal enum class PlayerResumeAction {
    NONE,
    RESUME_PLAY,
    SEEK_INITIAL
}

/**
 * 挂载时续播/初始 seek 的纯决策：
 * - 离开前在播且未锁屏：自动续播；
 * - 仅首次挂载的新实例才允许用历史 startPositionMs 补 seek（保活返回同实例一律跳过）；
 * - 应用锁锁定/待重锁期间不自动续播。
 */
internal fun resolvePlayerResumeAction(
    resumeOnAttach: Boolean,
    appLocked: Boolean,
    initialSeekAllowed: Boolean,
    currentPositionMs: Long,
    startPositionMs: Long,
    toleranceMs: Long
): PlayerResumeAction = when {
    resumeOnAttach && !appLocked -> PlayerResumeAction.RESUME_PLAY
    initialSeekAllowed && currentPositionMs <= toleranceMs && startPositionMs > 0L ->
        PlayerResumeAction.SEEK_INITIAL
    else -> PlayerResumeAction.NONE
}

/**
 * 同一影片同一选集换源（如签名刷新、切码率）时是否允许原地 `setMediaItem` 复用既有 [ExoPlayer]：
 * 仅当底层数据源类型（本地 `file://`、HLS 分片缓存、在线 MP4 Range 缓存、直连 HTTP）完全一致时才可复用，
 * 避免在线 MP4 → 本地 `file://` 等跨类型切换时误用 `DefaultHttpDataSource` 触发 `ClassCastException`。
 */
internal fun shouldReusePlayerInPlace(
    sameVideoEpisode: Boolean,
    currentIsLocalFile: Boolean,
    targetIsLocalFile: Boolean,
    currentUseMediaCache: Boolean,
    targetUseMediaCache: Boolean,
    currentUseMp4RangeCache: Boolean,
    targetUseMp4RangeCache: Boolean
): Boolean =
    sameVideoEpisode &&
        currentIsLocalFile == targetIsLocalFile &&
        currentUseMediaCache == targetUseMediaCache &&
        currentUseMp4RangeCache == targetUseMp4RangeCache

/**
 * 持有 [ExoPlayer] 实例，跨 Activity 配置变更（旋转、分屏等）时保持播放状态，
 * 避免切换横竖屏时重新加载 m3u8。
 */
@androidx.annotation.OptIn(UnstableApi::class)
class PlayerViewModel : ViewModel() {

    private var player: ExoPlayer? = null
    internal val detachState = PlayerDetachState()
    private var coordinator: ActivePlayerCoordinator? = null

    private data class EvictedResumeSnapshot(
        val videoId: String,
        val episodeIndex: Int,
        val positionMs: Long,
        val wasPlaying: Boolean
    )

    private var evictedSnapshot: EvictedResumeSnapshot? = null

    /** 由详情页注入的即时持久化回调：离开/暂停/低内存直调，不依赖播放器周期上报 */
    private var persistProgressCallback: () -> Unit = {}

    /**
     * 由播放器注入的"立刻上报当前进度"回调：落盘前先刷新一次位置，
     * 避免切版本/暂停时用到最多 5s 前的旧进度。
     */
    private var progressReporter: (() -> Unit)? = null

    /** 播放源身份：同影片同选集静默换链时原地更新 MediaItem，避免重载重建播放器 */
    private var initializedKey: MediaKey? = null
    private var initializedEpisodeIndex: Int = -1
    private var activeVideoId: String = ""
    private var initializedIsLocalFile: Boolean = false
    private var initializedUseMediaCache: Boolean = false
    private var usingMp4RangeCache: Boolean = false
    private val activeHeadersRef = AtomicReference<Map<String, String>>(emptyMap())

    @Volatile
    private var wifiBufferSize: VideoBufferSize = VideoBufferSize.DEFAULT_WIFI

    @Volatile
    private var cellularBufferSize: VideoBufferSize = VideoBufferSize.DEFAULT_CELLULAR

    @Volatile
    private var networkCategory: BufferNetworkCategory = BufferNetworkCategory.WIFI

    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private data class MediaKey(
        val videoId: String,
        val url: String,
        val headers: Map<String, String>
    )

    /** 绑定全局单槽播放器协调器：若当前已持有活实例则立即登记槽位 */
    fun bindCoordinator(coordinator: ActivePlayerCoordinator) {
        if (this.coordinator === coordinator) return
        this.coordinator?.release(this)
        this.coordinator = coordinator
        if (player != null) {
            acquireCoordinatorSlot()
        }
    }

    private fun isIdleDetached(): Boolean = detachState.detached && player?.playWhenReady != true

    private fun acquireCoordinatorSlot() {
        coordinator?.acquire(
            owner = this,
            isIdle = { isIdleDetached() },
            onRelease = { evictByCoordinator() }
        )
    }

    /** 被新页面或全局协调器抢占释放：记下当前位置与播/停意图以便原页返回时无缝重建 */
    internal fun evictByCoordinator() {
        val current = player ?: return
        val pos = current.currentPosition.coerceAtLeast(0L)
        val wasPlaying = detachState.peekWasPlaying() || current.playWhenReady
        if (activeVideoId.isNotBlank()) {
            evictedSnapshot = EvictedResumeSnapshot(
                videoId = activeVideoId,
                episodeIndex = initializedEpisodeIndex,
                positionMs = pos,
                wasPlaying = wasPlaying
            )
        }
        persistProgressNow()
        releasePlayerInternal(clearEvictedSnapshot = false, notifyCoordinator = false)
    }

    /** 详情页注入即时落盘通道；解绑时清空，避免持有已销毁的 ViewModel */
    fun setPersistProgressCallback(callback: () -> Unit) {
        persistProgressCallback = callback
    }

    /** 播放器挂载时注入"立刻上报当前进度"；卸载时传 null 解绑 */
    fun setProgressReporter(reporter: (() -> Unit)?) {
        progressReporter = reporter
    }

    /**
     * 仅当仍是同一回调时才解绑：切集时新旧组合的 onDispose/挂载顺序不确定，
     * 避免旧实例晚到的 onDispose 把新实例刚注册的进度上报回调清空。
     */
    fun clearProgressReporter(reporter: () -> Unit) {
        if (progressReporter === reporter) progressReporter = null
    }

    /** 低内存 / 暂停 / detach 时立即落盘，不等播放器 5s 轮询 */
    fun persistProgressNow() {
        // 先让播放器上报当前帧，再落盘：否则切版本/暂停写的是上一次轮询的位置
        progressReporter?.invoke()
        persistProgressCallback()
    }

    /** 仅让播放器上报当前帧（不落盘），供调用方先刷新最新进度再同步阻塞写库 */
    fun reportCurrentProgress() {
        progressReporter?.invoke()
    }

    /**
     * 记录"因导航离开而 detach"：仅当传入实例仍是当前播放器时才生效，
     * 避免换源后旧组合的 onDispose 污染新实例的续播状态。
     * @param wasPlaying 生命周期 ON_PAUSE 已把 playWhenReady 置 false 时，用调用方记录的
     *   "离开前是否在播"补回真实意图，否则同页返回永远判成"用户主动暂停"而不续播。
     * @return true 表示实例仍在、调用方应暂停它；false 表示已安排释放，勿再操作该实例
     */
    fun markDetached(instance: ExoPlayer, wasPlaying: Boolean = false): Boolean {
        if (player !== instance) return false
        val shouldPause = detachState.markDetached(wasPlaying || instance.playWhenReady)
        if (!shouldPause) releasePlayer()
        return shouldPause
    }

    /** 重新挂载时消费一次续播标记，同时把实例标记为已接回 */
    fun consumeResumeOnAttach(): Boolean = detachState.consumeResumeOnAttach()

    /** 本次挂载是否仍允许应用历史 startPositionMs（仅新建实例首次挂载为 true） */
    fun shouldApplyInitialSeek(): Boolean = detachState.shouldApplyInitialSeek()

    /** 切版本等场景：让下一次 onDispose 立即释放，避免跨版本短暂双解码器 */
    fun requestReleaseOnDetach() {
        when {
            player == null -> {
                evictedSnapshot = null
                detachState.clear()
                coordinator?.release(this)
            }
            detachState.detached -> releasePlayer()
            else -> detachState.requestReleaseOnDetach()
        }
    }

    /** 仅在播放器已 detach 且非播放态时释放（低内存兜底） */
    fun releaseIfIdle() {
        if (isIdleDetached()) releasePlayer()
    }

    /** 低内存兜底：先落盘，再按内存等级释放已 detach 的播放器 */
    @Suppress("DEPRECATION")
    fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            persistProgressNow()
        }
        if (shouldReleaseIdlePlayerOnTrimMemory(level)) {
            releaseIfIdle()
            coordinator?.releaseIfIdle()
        }
    }

    fun updateBufferConfig(wifi: VideoBufferSize, cellular: VideoBufferSize) {
        wifiBufferSize = wifi
        cellularBufferSize = cellular
    }

    fun initialize(
        context: Context,
        url: String,
        headers: Map<String, String>,
        wifiBufferSize: VideoBufferSize = VideoBufferSize.DEFAULT_WIFI,
        cellularBufferSize: VideoBufferSize = VideoBufferSize.DEFAULT_CELLULAR,
        backBufferSize: VideoBackBufferSize = VideoBackBufferSize.DEFAULT,
        videoId: String = "",
        episodeIndex: Int = 0,
        videoTitle: String = "",
        videoCode: String = "",
        videoCoverUrl: String = "",
        useMediaCache: Boolean = true,
        useMp4RangeCache: Boolean = false
    ): ExoPlayer {
        updateBufferConfig(wifiBufferSize, cellularBufferSize)
        val key = MediaKey(videoId, url, headers.toMap())
        val existing = player
        if (existing != null && initializedKey == key && initializedEpisodeIndex == episodeIndex) {
            acquireCoordinatorSlot()
            return existing
        }

        val routedHeaders = HttpClient.siteHeaderRouter?.invoke(url).orEmpty()
        val effectiveHeaders = buildMap {
            putAll(routedHeaders)
            putAll(headers)
        }
        val isLocalFile = isLocalFilePlaybackUrl(url)
        val attachMediaCache = !isLocalFile && useMediaCache
        val attachMp4RangeCache = !isLocalFile && useMp4RangeCache
        val sameVideoEpisode = existing != null &&
            videoId.isNotBlank() &&
            initializedKey?.videoId == videoId &&
            initializedEpisodeIndex == episodeIndex

        if (existing != null &&
            shouldReusePlayerInPlace(
                sameVideoEpisode = sameVideoEpisode,
                currentIsLocalFile = initializedIsLocalFile,
                targetIsLocalFile = isLocalFile,
                currentUseMediaCache = initializedUseMediaCache,
                targetUseMediaCache = attachMediaCache,
                currentUseMp4RangeCache = usingMp4RangeCache,
                targetUseMp4RangeCache = attachMp4RangeCache
            )
        ) {
            acquireCoordinatorSlot()
            activeHeadersRef.set(effectiveHeaders)
            initializedKey = key
            val resumePos = existing.currentPosition.coerceAtLeast(0L)
            val wasPlayWhenReady = existing.playWhenReady
            existing.setMediaItem(buildPlaybackMediaItem(url), resumePos)
            existing.prepare()
            existing.playWhenReady = wasPlayWhenReady
            return existing
        }

        // 先向协调器抢占唯一槽位，确保旧页面的 ExoPlayer 与 MediaCodec 在新建实例前释放
        acquireCoordinatorSlot()
        val transitionResume = if (sameVideoEpisode && existing != null) {
            EvictedResumeSnapshot(
                videoId = videoId,
                episodeIndex = episodeIndex,
                positionMs = existing.currentPosition.coerceAtLeast(0L),
                wasPlaying = existing.playWhenReady
            )
        } else {
            null
        }
        val pendingEviction = transitionResume ?: evictedSnapshot?.takeIf {
            videoId.isNotBlank() && it.videoId == videoId && it.episodeIndex == episodeIndex
        }
        // 首次初始化或切换影片/选集时先释放本 VM 残留的旧播放器（不清空刚抢占到的槽位）
        releasePlayerInternal(clearEvictedSnapshot = true, notifyCoordinator = false)

        val appContext = context.applicationContext
        registerNetworkMonitor(appContext)

        // 带宽计量器：作为 TransferListener 挂到 HTTP 数据源上估算带宽，
        // 单例在应用内复用，供自适应码率选择使用
        val meter = DefaultBandwidthMeter.getSingletonInstance(appContext)

        activeHeadersRef.set(effectiveHeaders)
        val httpDataSourceFactory = DataSource.Factory {
            val currentHeaders = activeHeadersRef.get()
            DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setTransferListener(meter)
                .setUserAgent(currentHeaders["User-Agent"] ?: HttpClient.defaultUserAgent)
                .setDefaultRequestProperties(currentHeaders)
                .createDataSource()
        }
        val videoMeta = videoId.takeIf { it.isNotBlank() }?.let {
            MediaCacheVideoMeta(
                videoId = it,
                episodeIndex = episodeIndex,
                title = videoTitle,
                code = videoCode,
                coverUrl = videoCoverUrl
            )
        }
        // 先读本地分片缓存，未命中回源并写回；
        // PROGRESSIVE_MP4 站点（如 Guru）走独立字节块 Range 缓存池（与 exo-media、offline-mp4 三池隔离），
        // 若为本地已下载 MP4（file://），经 DefaultDataSource 直接走 FileDataSource 离线播放。
        val dataSourceFactory: DataSource.Factory = when {
            isLocalFile -> DefaultDataSource.Factory(appContext, httpDataSourceFactory)
            attachMediaCache -> MediaCache.cacheDataSourceFactory(
                context = appContext,
                upstreamFactory = httpDataSourceFactory,
                videoMeta = videoMeta
            )
            attachMp4RangeCache -> com.av123.video.data.playback.Mp4RangeCache.dataSourceFactory(
                context = appContext,
                upstreamFactory = httpDataSourceFactory,
                videoMeta = videoMeta
            )
            else -> DefaultDataSource.Factory(appContext, httpDataSourceFactory)
        }
        val mediaSourceFactory = DefaultMediaSourceFactory(appContext)
            .setDataSourceFactory(dataSourceFactory)
            // 网络抖动/429/5xx 有限重试；403 等签名失效立即失败，交给抓流兜底
            .setLoadErrorHandlingPolicy(RetryLoadErrorHandlingPolicy())

        val loadControl = NetworkAwareLoadControl(backBufferSize = backBufferSize) {
            selectActiveBufferSize(
                category = networkCategory,
                wifiBufferSize = this.wifiBufferSize,
                cellularBufferSize = this.cellularBufferSize
            )
        }

        // 媒体播放音频属性：交由 ExoPlayer 管理音频焦点
        // （与其他音频 App 并发时自动暂停/降低音量、焦点恢复后续播），
        // 并在耳机拔出/蓝牙断开（ACTION_AUDIO_BECOMING_NOISY）时自动暂停
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val newPlayer = ExoPlayer.Builder(appContext)
            .setBandwidthMeter(meter)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
            .apply {
                setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
                setHandleAudioBecomingNoisy(true)
                setMediaItem(buildPlaybackMediaItem(url))
                if (pendingEviction != null && pendingEviction.positionMs > 0L) {
                    seekTo(pendingEviction.positionMs)
                }
                prepare()
                playWhenReady = pendingEviction?.wasPlaying ?: true
            }

        player = newPlayer
        initializedKey = key
        initializedEpisodeIndex = episodeIndex
        activeVideoId = videoId
        initializedIsLocalFile = isLocalFile
        initializedUseMediaCache = attachMediaCache
        usingMp4RangeCache = attachMp4RangeCache
        MediaCache.onPlayerCreated(videoId)
        if (attachMp4RangeCache) {
            com.av123.video.data.playback.Mp4RangeCache.onPlayerCreated(videoId)
        }
        return newPlayer
    }

    private fun registerNetworkMonitor(appContext: Context) {
        networkCategory = readBufferNetworkCategory(appContext)
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                networkCategory = resolveBufferNetworkCategory(
                    hasWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
                    hasEthernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
                    hasCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
                    isMetered = cm.isActiveNetworkMetered
                )
            }

            override fun onLost(network: Network) {
                networkCategory = readBufferNetworkCategory(appContext)
            }
        }
        if (runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess) {
            connectivityManager = cm
            networkCallback = callback
        }
    }

    private fun unregisterNetworkMonitor() {
        val cm = connectivityManager
        val callback = networkCallback
        if (cm != null && callback != null) {
            runCatching { cm.unregisterNetworkCallback(callback) }
        }
        connectivityManager = null
        networkCallback = null
    }

    fun releasePlayer() {
        releasePlayerInternal(clearEvictedSnapshot = true, notifyCoordinator = true)
    }

    private fun releasePlayerInternal(
        clearEvictedSnapshot: Boolean,
        notifyCoordinator: Boolean
    ) {
        unregisterNetworkMonitor()
        progressReporter = null
        if (player != null) {
            MediaCache.onPlayerReleased(activeVideoId)
            if (usingMp4RangeCache) {
                com.av123.video.data.playback.Mp4RangeCache.onPlayerReleased(activeVideoId)
            }
        }
        player?.release()
        player = null
        initializedKey = null
        initializedEpisodeIndex = -1
        activeVideoId = ""
        initializedIsLocalFile = false
        initializedUseMediaCache = false
        usingMp4RangeCache = false
        detachState.clear()
        if (clearEvictedSnapshot) {
            evictedSnapshot = null
        }
        if (notifyCoordinator) {
            coordinator?.release(this)
        }
    }

    /**
     * 释放指定播放器实例：仅当它仍是当前实例时才真正释放。
     * 换源（缓存命中原地换 URL）时 [initialize] 已先释放旧实例并创建新实例，
     * 旧组合的 onDispose 走到这里时身份不匹配，就不会误释新实例。
     */
    fun releasePlayer(instance: ExoPlayer) {
        if (player === instance) {
            releasePlayer()
        }
    }

    override fun onCleared() {
        releasePlayer()
    }
}

/**
 * 为无 `.m3u8` 后缀的 HLS 播放列表地址（如 LTX 新版 `/p/{token}`）显式声明 M3U8 类型，
 * 避免 DefaultMediaSourceFactory 按 URL 后缀误判为 progressive 媒体源。
 */
internal fun buildPlaybackMediaItem(url: String): MediaItem {
    val builder = MediaItem.Builder().setUri(url)
    if (isHlsPlaylistUrl(url)) builder.setMimeType(MimeTypes.APPLICATION_M3U8)
    return builder.build()
}

internal fun isHlsPlaylistUrl(url: String): Boolean =
    url.contains(".m3u8", ignoreCase = true) || isLtxTokenPlaylistUrl(url)
