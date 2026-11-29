package com.av123.video.data.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.UriUtil
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSink
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/**
 * ExoPlayer 媒体分片缓存（m3u8 的 ts/fmp4 分片与播放列表）。
 *
 * - [SimpleCache] 要求同一缓存目录在进程内只有一个实例（文件锁），故用进程级单例，
 *   应用存活期间不释放；
 * - LRU 淘汰，上限 [MAX_CACHE_BYTES]（512MB），索引落在 Room 之外的独立 SQLite 库
 *   （media3 提供的 [StandaloneDatabaseProvider]，目录 cacheDir/exo-media）；
 * - m3u8 地址常带时效签名，但分片本身一般可复用；缓存读取失败时通过
 *   [CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR] 自动回源，坏缓存不影响播放。
 */
@UnstableApi
object MediaCache {

    private const val CACHE_DIR_NAME = "exo-media"
    private const val INDEX_FILE_NAME = "exo-media-index.json"

    /** 预算下发前的初始视频分片上限；1 GB 总额由 CacheManager 启动时下发 */
    const val MAX_CACHE_BYTES = 512L * 1024L * 1024L
    private const val MIN_CACHE_BYTES = 1L * 1024L * 1024L

    /** 增大磁盘写入缓冲（64 KB，默认 20 KB），合并小块写盘系统调用 */
    internal const val SINK_BUFFER_SIZE_BYTES = 64 * 1024

    /** 单次预加载预算上限：默认最多预拉目标位置起 2 个分片且不超过 2.5 MB */
    private const val DEFAULT_PREFETCH_SEGMENTS = 2
    private const val DEFAULT_PREFETCH_MAX_BYTES = 5L * 512L * 1024L
    private const val PREFETCH_TIMEOUT_MS = 6_000

    @Volatile
    private var cache: SimpleCache? = null

    @Volatile
    private var indexStore: MediaCacheIndexStore? = null

    /** 当前生效的 LRU 上限；由存储空间的「缓存上限」按总额预算动态下发 */
    @Volatile
    private var maxBytes: Long = MAX_CACHE_BYTES

    /** 播放中收到新上限时先记下，等播放器全部释放再重建 */
    private var pendingRebuild = false

    /** 活跃播放器计数：播放/画中画期间禁止释放 SimpleCache */
    private val activePlayers = AtomicInteger(0)

    /** 当前正在播放的 videoId 引用计数，供按视频单独清理时避让播放中的影片 */
    private val activeVideoCounts = ConcurrentHashMap<String, Int>()

    /** 累计写入缓存的媒体字节数；只增不减，供播放统计按采样窗口求写入速度 */
    private val cacheWriteBytes = AtomicLong(0L)

    val cacheBytesWritten: Long
        get() = cacheWriteBytes.get()

    /** 有播放器持有缓存时不能释放 SimpleCache，存储空间页据此把视频分区标为暂不可清 */
    val isPlaybackActive: Boolean
        get() = activePlayers.get() > 0

    /** 调整视频分片 LRU 上限；SimpleCache 的上限在构造时固定，因此空闲时重建实例 */
    @Synchronized
    fun setMaxBytes(bytes: Long) {
        val target = bytes.coerceAtLeast(MIN_CACHE_BYTES)
        if (target == maxBytes) return
        maxBytes = target
        if (activePlayers.get() > 0) {
            pendingRebuild = true
            return
        }
        releaseLocked()
    }

    fun onPlayerCreated(videoId: String = "") {
        activePlayers.incrementAndGet()
        if (videoId.isNotBlank()) {
            activeVideoCounts.compute(videoId) { _, count -> (count ?: 0) + 1 }
        }
    }

    fun onPlayerReleased(videoId: String = "") {
        if (videoId.isNotBlank()) {
            activeVideoCounts.computeIfPresent(videoId) { _, count ->
                if (count <= 1) null else count - 1
            }
        }
        activePlayers.updateAndGet { current -> maxOf(0, current - 1) }
        if (activePlayers.get() == 0) {
            synchronized(this) {
                if (pendingRebuild) releaseLocked()
            }
        }
    }

    fun isVideoPlaybackActive(videoId: String): Boolean =
        if (videoId.isBlank()) isPlaybackActive else (activeVideoCounts[videoId] ?: 0) > 0

    private fun releaseLocked() {
        runCatching { cache?.release() }
        cache = null
        pendingRebuild = false
    }

    /**
     * 清理媒体缓存。正在播放（含画中画）时直接放弃，返回 false；
     * 无播放器时释放 SimpleCache、同步清空磁盘分片与 StandaloneDatabaseProvider 索引表，返回 true。
     */
    @Synchronized
    fun tryClear(context: Context): Boolean {
        if (activePlayers.get() > 0) return false
        releaseLocked()
        val appContext = context.applicationContext
        val cacheDir = File(appContext.cacheDir, CACHE_DIR_NAME)
        runCatching {
            SimpleCache.delete(cacheDir, StandaloneDatabaseProvider(appContext))
        }
        cacheDir.deleteRecursively()
        getIndexStore(appContext).clear()
        return true
    }

    private fun getIndexStore(context: Context): MediaCacheIndexStore {
        return indexStore ?: synchronized(this) {
            indexStore ?: MediaCacheIndexStore(
                File(context.applicationContext.filesDir, INDEX_FILE_NAME)
            ).also { indexStore = it }
        }
    }

    /** 列出当前磁盘上真实存活的媒体缓存，按影片归类并给出分片数与字节数 */
    fun listCachedVideos(context: Context): List<CachedVideoMedia> {
        val appContext = context.applicationContext
        val simpleCache = get(appContext)
        val liveKeyStats = HashMap<String, Pair<Long, Int>>()
        for (key in simpleCache.keys) {
            val spans = simpleCache.getCachedSpans(key)
            if (spans.isEmpty()) continue
            var bytes = 0L
            for (span in spans) {
                bytes += span.length
            }
            liveKeyStats[key] = bytes to spans.size
        }
        return getIndexStore(appContext).summarize(liveKeyStats)
    }

    /** 清理指定影片（或未归类历史分片：`videoId = ""`）在 SimpleCache 中的全部缓存分片 */
    fun clearVideo(context: Context, videoId: String): Boolean {
        if (isVideoPlaybackActive(videoId)) return false
        val appContext = context.applicationContext
        val simpleCache = get(appContext)
        val store = getIndexStore(appContext)
        val targetKeys = store.keysForVideo(videoId, simpleCache.keys)
        for (key in targetKeys) {
            runCatching { simpleCache.removeResource(key) }
        }
        if (videoId.isNotBlank()) {
            store.removeVideo(videoId)
        }
        return true
    }

    @Synchronized
    fun get(context: Context): SimpleCache {
        return cache ?: run {
            val appContext = context.applicationContext
            val cacheDir = File(appContext.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
            SimpleCache(
                cacheDir,
                LeastRecentlyUsedCacheEvictor(maxBytes),
                StandaloneDatabaseProvider(appContext)
            ).also { cache = it }
        }
    }

    /**
     * 构建"先读缓存、未命中回源并写回"的数据源工厂。
     * [upstreamFactory] 为真实 HTTP 工厂（携带防盗链请求头与带宽监听器）。
     * 传入 [videoMeta] 后会按 `videoId#episodeIndex` 归一化分片缓存键（忽略轮换的 CDN 域名）
     * 并把命中/写入的分片归属记录到索引，供存储空间页按视频查看与清理。
     */
    fun cacheDataSourceFactory(
        context: Context,
        upstreamFactory: DefaultHttpDataSource.Factory,
        videoMeta: MediaCacheVideoMeta? = null
    ): CacheDataSource.Factory {
        val appContext = context.applicationContext
        val simpleCache = get(appContext)
        val store = getIndexStore(appContext)
        val scope = videoMeta?.cacheScope?.takeIf { it.isNotBlank() }
        val keyFactory = CacheKeyFactory { dataSpec ->
            val key = buildMediaCacheKey(
                uriString = dataSpec.uri.toString(),
                explicitKey = dataSpec.key,
                videoScope = scope
            )
            if (videoMeta != null) {
                store.record(key, videoMeta)
            }
            key
        }
        return CacheDataSource.Factory()
            .setCache(simpleCache)
            .setCacheKeyFactory(keyFactory)
            .setCacheWriteDataSinkFactory(
                CountingCacheDataSinkFactory(simpleCache) { bytes ->
                    cacheWriteBytes.addAndGet(bytes)
                }
            )
            .setUpstreamDataSourceFactory(upstreamFactory)
            // 缓存命中文件损坏/读取异常时不报错，直接走网络
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /**
     * 预加载 HLS 清单与起播目标位置的开头分片到 [SimpleCache]：
     * - 先用上游 HTTP 读取并解析清单，确认是有效 `#EXTM3U` 后再写盘，避免脏响应进缓存；
     * - 根据 [startPositionMs] 定位对应分片（兼顾从头播放与续播），最多预拉 [maxSegments] 片且受 [maxBytes] 约束；
     * - 协程取消时会立即取消正在进行的 [CacheWriter] 以释放缓存分片锁。
     */
    suspend fun prefetchHls(
        context: Context,
        url: String,
        headers: Map<String, String>,
        startPositionMs: Long = 0L,
        maxSegments: Int = DEFAULT_PREFETCH_SEGMENTS,
        maxBytes: Long = DEFAULT_PREFETCH_MAX_BYTES,
        videoMeta: MediaCacheVideoMeta? = null
    ) = withContext(Dispatchers.IO) {
        if (url.isBlank() || maxSegments <= 0 || maxBytes <= 0L) return@withContext
        val appContext = context.applicationContext
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(PREFETCH_TIMEOUT_MS)
            .setReadTimeoutMs(PREFETCH_TIMEOUT_MS)
            .setDefaultRequestProperties(headers)

        val parser = HlsPlaylistParser()
        val cacheDataSource = cacheDataSourceFactory(
            context = appContext,
            upstreamFactory = httpFactory,
            videoMeta = videoMeta
        ).createDataSource()
        val tempBuffer = ByteArray(CacheWriter.DEFAULT_BUFFER_SIZE_BYTES)
        val rootUri = Uri.parse(url)

        try {
            val rootPlaylist = parsePlaylist(httpFactory, parser, rootUri) ?: return@withContext
            val (mediaPlaylistUri, mediaPlaylist) = when (rootPlaylist) {
                is HlsMultivariantPlaylist -> {
                    val variantUri = rootPlaylist.variants.firstOrNull()?.url ?: return@withContext
                    coroutineContext.ensureActive()
                    val media = parsePlaylist(httpFactory, parser, variantUri) as? HlsMediaPlaylist
                        ?: return@withContext
                    variantUri to media
                }
                is HlsMediaPlaylist -> rootUri to rootPlaylist
                else -> return@withContext
            }

            val segments = mediaPlaylist.segments
            if (segments.isEmpty()) return@withContext

            val startIdx = selectPrefetchStartSegmentIndex(
                segmentDurationsUs = segments.map { it.durationUs },
                startPositionMs = startPositionMs
            )
            val targetSegments = segments.subList(startIdx, minOf(segments.size, startIdx + maxSegments))
            val specs = buildPrefetchDataSpecs(
                mediaPlaylistUri = mediaPlaylistUri,
                baseUri = mediaPlaylist.baseUri,
                segments = targetSegments
            )

            var totalPrefetched = 0L
            for (spec in specs) {
                coroutineContext.ensureActive()
                if (totalPrefetched >= maxBytes) break
                var currentSpecNewBytes = 0L
                val writer = CacheWriter(
                    cacheDataSource,
                    spec,
                    tempBuffer
                ) { _, _, newBytesCached ->
                    currentSpecNewBytes += newBytesCached
                }
                val handle = coroutineContext[Job]?.invokeOnCompletion { writer.cancel() }
                try {
                    writer.cache()
                } finally {
                    handle?.dispose()
                }
                totalPrefetched += currentSpecNewBytes
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // 预加载仅作性能优化，网络/解析异常静默忽略，交由播放器主链路处理
        }
    }

    private fun parsePlaylist(
        httpFactory: DefaultHttpDataSource.Factory,
        parser: HlsPlaylistParser,
        uri: Uri
    ) = runCatching {
        DataSourceInputStream(httpFactory.createDataSource(), DataSpec(uri)).use { input ->
            parser.parse(uri, input)
        }
    }.getOrNull()

    private fun buildPrefetchDataSpecs(
        mediaPlaylistUri: Uri,
        baseUri: String,
        segments: List<HlsMediaPlaylist.Segment>
    ): List<DataSpec> {
        val seen = HashSet<String>()
        val result = ArrayList<DataSpec>(segments.size + 3)
        fun addSpec(uri: Uri, position: Long = 0L, length: Long = C.LENGTH_UNSET.toLong()) {
            val dedupKey = "$uri#$position#$length"
            if (seen.add(dedupKey)) {
                result += DataSpec.Builder()
                    .setUri(uri)
                    .setPosition(position)
                    .setLength(length)
                    .build()
            }
        }
        // 已通过解析校验的媒体清单也写入缓存，减少正式起播时的清单拉取往返
        addSpec(mediaPlaylistUri)
        segments.firstOrNull()?.initializationSegment?.let { initSeg ->
            addSpec(
                uri = UriUtil.resolveToUri(baseUri, initSeg.url),
                position = initSeg.byteRangeOffset,
                length = if (initSeg.byteRangeLength >= 0L) initSeg.byteRangeLength else C.LENGTH_UNSET.toLong()
            )
        }
        segments.forEach { seg ->
            seg.fullSegmentEncryptionKeyUri?.let { keyUri ->
                addSpec(UriUtil.resolveToUri(baseUri, keyUri))
            }
            addSpec(
                uri = UriUtil.resolveToUri(baseUri, seg.url),
                position = seg.byteRangeOffset,
                length = if (seg.byteRangeLength >= 0L) seg.byteRangeLength else C.LENGTH_UNSET.toLong()
            )
        }
        return result
    }
}

private val EPHEMERAL_AUTH_QUERY_PARAMS = setOf(
    "token", "access_token", "auth_token", "auth", "auth_key",
    "sign", "sig", "signature", "expires", "expire", "expired", "exp",
    "timestamp", "wssecret", "wstime", "hmac", "verify", "md5", "sha256",
    "cdn_token", "play_token", "st", "hdnts", "policy", "key-pair-id"
)

private val EPHEMERAL_AUTH_QUERY_PREFIXES = listOf(
    "x-amz-", "x-oss-", "x-cos-", "x-obs-", "x-bce-",
    "q-sign-", "q-ak", "q-key-time", "q-header-list", "q-url-param-list", "q-signature"
)

private fun isEphemeralAuthQueryParam(nameLowercase: String): Boolean =
    nameLowercase in EPHEMERAL_AUTH_QUERY_PARAMS ||
        EPHEMERAL_AUTH_QUERY_PREFIXES.any { prefix -> nameLowercase.startsWith(prefix) }

/**
 * 构建媒体缓存键：
 * - 若调用方显式指定了 [explicitKey]，直接沿用（与 [CacheKeyFactory.DEFAULT] 一致）；
 * - `.m3u8` 播放列表保留完整 URI（含域名与签名参数），确保每次拉最新清单且不被旧清单覆盖；
 * - 媒体分片（含伪装成 `.css`/`.svg`/`.webp`/`.woff2` 等后缀的 HLS 分片）：
 *   1) 仅剥离已知的时效鉴权/签名 Query 参数，保留 `id`/`part` 等资源定位参数；
 *   2) 当提供了 [videoScope]（如 `videoId#episodeIndex`）时，用 `videoScope:pathAndQuery` 替代完整域名，
 *      从而消除实测抓流观察到的 CDN 轮换域名（如 `jd50.softtrueheart.site` ↔ `jd50.colton-studio.site`）
 *      导致的跨次缓存失效，同时保证不同影片/选集绝不碰撞。
 */
internal fun buildMediaCacheKey(
    uriString: String,
    explicitKey: String? = null,
    videoScope: String? = null
): String {
    if (!explicitKey.isNullOrBlank()) return explicitKey
    val hashIdx = uriString.indexOf('#')
    val withoutFragment = if (hashIdx >= 0) uriString.substring(0, hashIdx) else uriString
    val fragment = if (hashIdx >= 0) uriString.substring(hashIdx) else ""
    val qIdx = withoutFragment.indexOf('?')
    val base = if (qIdx >= 0) withoutFragment.substring(0, qIdx) else withoutFragment
    val parsedUri = runCatching { URI(uriString) }.getOrNull()
    val pathPart = parsedUri?.rawPath ?: base
    if (pathPart.endsWith(".m3u8", ignoreCase = true)) return uriString

    val keptQuery = if (qIdx >= 0) {
        val rawQuery = withoutFragment.substring(qIdx + 1)
        if (rawQuery.isEmpty()) {
            ""
        } else {
            val kept = rawQuery.split('&').filter { part ->
                val name = part.substringBefore('=').lowercase(Locale.ROOT)
                name.isNotEmpty() && !isEphemeralAuthQueryParam(name)
            }
            if (kept.isEmpty()) "" else "?${kept.joinToString("&")}"
        }
    } else {
        ""
    }

    if (!videoScope.isNullOrBlank() && pathPart.isNotBlank()) {
        return "$videoScope:$pathPart$keptQuery$fragment"
    }
    return "$base$keptQuery$fragment"
}

/** 根据起播位置（ms）从分片时长列表定位首个应预加载的分片下标 */
internal fun selectPrefetchStartSegmentIndex(
    segmentDurationsUs: List<Long>,
    startPositionMs: Long
): Int {
    if (segmentDurationsUs.isEmpty() || startPositionMs <= 0L) return 0
    val targetUs = startPositionMs * 1_000L
    var accumulatedUs = 0L
    for (i in segmentDurationsUs.indices) {
        val segDurationUs = segmentDurationsUs[i].coerceAtLeast(0L)
        if (targetUs < accumulatedUs + segDurationUs) {
            return i
        }
        accumulatedUs += segDurationUs
    }
    return segmentDurationsUs.lastIndex
}

/**
 * 在 [CacheDataSink] 外层统计真正写入缓存的字节数。
 * SimpleCache.cacheSpace 会随 LRU 淘汰回落，不能反映写入速率；
 * 这里按写入调用累加，缓存满后仍能统计到持续写入。
 */
@androidx.annotation.OptIn(UnstableApi::class)
private class CountingCacheDataSinkFactory(
    cache: Cache,
    private val onBytesWritten: (Long) -> Unit
) : DataSink.Factory {

    private val delegateFactory = CacheDataSink.Factory()
        .setCache(cache)
        .setBufferSize(MediaCache.SINK_BUFFER_SIZE_BYTES)

    override fun createDataSink(): DataSink = CountingDataSink(
        delegate = delegateFactory.createDataSink(),
        onBytesWritten = onBytesWritten
    )
}

@androidx.annotation.OptIn(UnstableApi::class)
private class CountingDataSink(
    private val delegate: DataSink,
    private val onBytesWritten: (Long) -> Unit
) : DataSink {

    override fun open(dataSpec: DataSpec) {
        delegate.open(dataSpec)
    }

    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        delegate.write(buffer, offset, length)
        onBytesWritten(length.toLong())
    }

    override fun close() {
        delegate.close()
    }
}
