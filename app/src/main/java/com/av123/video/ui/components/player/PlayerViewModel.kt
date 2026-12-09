package com.av123.video.ui.components.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.lifecycle.ViewModel
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.av123.video.data.net.HttpClient
import com.av123.video.data.playback.MediaCache
import com.av123.video.data.playback.MediaCacheVideoMeta
import com.av123.video.data.prefs.VideoBackBufferSize
import com.av123.video.data.prefs.VideoBufferSize
import java.util.concurrent.atomic.AtomicReference

/**
 * 持有 [ExoPlayer] 实例，跨 Activity 配置变更（旋转、分屏等）时保持播放状态，
 * 避免切换横竖屏时重新加载 m3u8。
 */
@androidx.annotation.OptIn(UnstableApi::class)
class PlayerViewModel : ViewModel() {

    private var player: ExoPlayer? = null

    /** 播放源身份：同影片同选集静默换链时原地更新 MediaItem，避免重载重建播放器 */
    private var initializedKey: MediaKey? = null
    private var initializedEpisodeIndex: Int = -1
    private var activeVideoId: String = ""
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
        videoCoverUrl: String = ""
    ): ExoPlayer {
        updateBufferConfig(wifiBufferSize, cellularBufferSize)
        val key = MediaKey(videoId, url, headers.toMap())
        val existing = player
        if (existing != null && initializedKey == key && initializedEpisodeIndex == episodeIndex) {
            return existing
        }

        val routedHeaders = HttpClient.siteHeaderRouter?.invoke(url).orEmpty()
        val effectiveHeaders = buildMap {
            putAll(routedHeaders)
            putAll(headers)
        }
        if (existing != null &&
            videoId.isNotBlank() &&
            initializedKey?.videoId == videoId &&
            initializedEpisodeIndex == episodeIndex
        ) {
            activeHeadersRef.set(effectiveHeaders)
            initializedKey = key
            val resumePos = existing.currentPosition.coerceAtLeast(0L)
            val wasPlayWhenReady = existing.playWhenReady
            existing.setMediaItem(MediaItem.fromUri(url), resumePos)
            existing.prepare()
            existing.playWhenReady = wasPlayWhenReady
            return existing
        }

        // 首次初始化或切换影片/选集时先释放旧播放器
        releasePlayer()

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
                .setUserAgent(currentHeaders["User-Agent"] ?: HttpClient.DEFAULT_USER_AGENT)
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
        // 重复观看/ seek 已缓存区间时不再消耗流量，坏缓存自动忽略回源
        val dataSourceFactory = MediaCache.cacheDataSourceFactory(
            context = appContext,
            upstreamFactory = httpDataSourceFactory,
            videoMeta = videoMeta
        )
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
                setMediaItem(MediaItem.fromUri(url))
                prepare()
                playWhenReady = true
            }

        player = newPlayer
        initializedKey = key
        initializedEpisodeIndex = episodeIndex
        activeVideoId = videoId
        MediaCache.onPlayerCreated(videoId)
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
        unregisterNetworkMonitor()
        if (player != null) {
            MediaCache.onPlayerReleased(activeVideoId)
        }
        player?.release()
        player = null
        initializedKey = null
        initializedEpisodeIndex = -1
        activeVideoId = ""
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
