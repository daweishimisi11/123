package com.av123.video.data.playback

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * 独立在线 MP4 字节块 Range 缓存池（与 `exo-media` 和 `filesDir/offline-mp4` 三池彻底隔离）：
 * - 磁盘目录：`cacheDir/mp4-range-cache/`；
 * - 复用 [buildMediaCacheKey] + [siteEphemeralParamsRouter] 剥离 `v-acctoken` 等时效参数生成稳定键；
 * - 支持独立容量上限与块级 LRU 淘汰；
 * - 兼容 30 秒观看时长写盘门槛与「仅内存不写闪存」设置：解锁前仅暂存前 4 MiB（覆盖 `moov` 文件头），
 *   严防无长度上限 `Range: bytes=0-` 造成内存膨胀；达到门槛后零流量落盘。
 */
@UnstableApi
object Mp4RangeCache {

    /** 单个视频解锁前允许暂存在内存中的字节上限（4 MiB，与 [DEFAULT_MP4_RANGE_BLOCK_BYTES] 齐平，足以覆盖 `moov` 文件头） */
    internal const val MAX_PRE_UNLOCK_BYTES: Long = 4L * 1024L * 1024L

    /** 串行后台维护线程，避免释放播放器时触发的延迟淘汰/目录扫描阻塞主线程 */
    private val maintenanceExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "mp4-range-cache-io").apply { isDaemon = true }
    }

    @Volatile
    private var store: Mp4RangeCacheStore? = null

    @Volatile
    private var appContextRef: Context? = null

    @Volatile
    private var maxBytes: Long = DEFAULT_MP4_RANGE_CACHE_BYTES

    @Volatile
    private var memoryOnlySegmentCacheEnabled: Boolean = false

    @Volatile
    private var pendingTrim: Boolean = false

    private val activePlayers = AtomicInteger(0)
    private val activeVideoCounts = ConcurrentHashMap<String, Int>()
    private val unlockedDiskVideos = ConcurrentHashMap.newKeySet<String>()

    /** 解锁前有界内存暂存（仅存 `offset < MAX_PRE_UNLOCK_BYTES` 的头部块，释放播放器即回收） */
    private val preUnlockLock = Any()
    private val preUnlockByVideo = HashMap<String, MutableList<StagedHeadChunk>>()

    private class StagedHeadChunk(
        val meta: Mp4RangeEntryMeta,
        val start: Long,
        val bytes: ByteArray,
        val totalLength: Long
    )

    /** 站点级时效 Query 参数路由器（由 Application 接入 SiteRegistry.ephemeralQueryParamsFor） */
    @Volatile
    internal var siteEphemeralParamsRouter: ((siteId: String?, uriString: String) -> Set<String>)? = null

    val isPlaybackActive: Boolean
        get() = activePlayers.get() > 0

    @Synchronized
    internal fun getStore(context: Context): Mp4RangeCacheStore {
        val appContext = context.applicationContext
        appContextRef = appContext
        return store ?: Mp4RangeCacheStore(
            baseDir = File(appContext.cacheDir, MP4_RANGE_CACHE_DIR_NAME),
            initialMaxBytes = maxBytes
        ).also { store = it }
    }

    fun setMemoryOnlySegmentCache(enabled: Boolean) {
        memoryOnlySegmentCacheEnabled = enabled
        if (enabled) {
            synchronized(preUnlockLock) {
                preUnlockByVideo.clear()
            }
        }
    }

    @Synchronized
    fun setMaxBytes(bytes: Long) {
        val target = bytes.coerceAtLeast(MIN_MP4_RANGE_CACHE_BYTES)
        if (target == maxBytes) return
        maxBytes = target
        val current = store ?: return
        if (activePlayers.get() > 0) {
            pendingTrim = true
            return
        }
        current.setMaxBytes(target)
    }

    @Synchronized
    fun trimIfNeeded(context: Context): Long {
        if (activePlayers.get() > 0) {
            pendingTrim = true
            return 0L
        }
        val current = getStore(context)
        return current.setMaxBytes(maxBytes)
    }

    fun onPlayerCreated(videoId: String = "") {
        activePlayers.incrementAndGet()
        if (videoId.isNotBlank()) {
            activeVideoCounts.compute(videoId) { _, count -> (count ?: 0) + 1 }
        }
    }

    fun onPlayerReleased(videoId: String = "") {
        if (videoId.isNotBlank()) {
            val remaining = activeVideoCounts.computeIfPresent(videoId) { _, count ->
                if (count <= 1) null else count - 1
            }
            if (remaining == null || remaining <= 0) {
                clearPreUnlock(videoId)
            }
        }
        if (activePlayers.decrementAndGet() <= 0) {
            activePlayers.set(0)
            if (pendingTrim) {
                pendingTrim = false
                val ctx = appContextRef
                if (ctx != null) {
                    val limit = maxBytes
                    maintenanceExecutor.execute {
                        runCatching { getStore(ctx).setMaxBytes(limit) }
                    }
                }
            }
        }
    }

    fun isVideoPlaybackActive(videoId: String): Boolean =
        if (videoId.isBlank()) isPlaybackActive else (activeVideoCounts[videoId] ?: 0) > 0

    /** 仅查询内存状态与已加载索引，不做磁盘目录扫描，可安全在主线程调用 */
    fun peekDiskCacheUnlocked(videoId: String): Boolean {
        if (videoId.isBlank()) return false
        if (videoId in unlockedDiskVideos) return true
        val existingStore = store ?: return false
        val hasDisk = existingStore.hasCachedSpansForVideo(videoId)
        if (hasDisk) {
            unlockedDiskVideos.add(videoId)
            return true
        }
        return false
    }

    fun isDiskCacheUnlocked(context: Context, videoId: String): Boolean {
        if (videoId.isBlank()) return false
        if (videoId in unlockedDiskVideos) return true
        val hasDisk = getStore(context).hasCachedSpansForVideo(videoId)
        if (hasDisk) {
            unlockedDiskVideos.add(videoId)
            return true
        }
        return false
    }

    fun canWriteDiskCache(context: Context, videoId: String): Boolean =
        !memoryOnlySegmentCacheEnabled && isDiskCacheUnlocked(context, videoId)

    /** 达到 30 秒真实播放门槛后解锁写盘，并把暂存的头部字节块（含 `moov`）零流量刷入磁盘 */
    fun unlockDiskCache(context: Context, videoId: String): Boolean {
        if (videoId.isBlank() || memoryOnlySegmentCacheEnabled) return false
        val appContext = context.applicationContext
        unlockedDiskVideos.add(videoId)
        val staged = synchronized(preUnlockLock) {
            preUnlockByVideo.remove(videoId).orEmpty()
        }
        if (staged.isNotEmpty()) {
            val current = getStore(appContext)
            for (chunk in staged) {
                current.commitChunk(
                    meta = chunk.meta,
                    start = chunk.start,
                    data = chunk.bytes,
                    length = chunk.bytes.size,
                    totalLength = chunk.totalLength
                )
            }
        }
        return true
    }

    private fun stagePreUnlockChunk(
        meta: Mp4RangeEntryMeta,
        start: Long,
        data: ByteArray,
        length: Int,
        totalLength: Long
    ) {
        if (meta.videoId.isBlank() || memoryOnlySegmentCacheEnabled) return
        if (start < 0L || length <= 0 || start >= MAX_PRE_UNLOCK_BYTES) return
        val allowedLen = minOf(length.toLong(), MAX_PRE_UNLOCK_BYTES - start).toInt()
        if (allowedLen <= 0) return
        synchronized(preUnlockLock) {
            val list = preUnlockByVideo.getOrPut(meta.videoId) { ArrayList(4) }
            val currentBytes = list.sumOf { it.bytes.size.toLong() }
            if (currentBytes + allowedLen > MAX_PRE_UNLOCK_BYTES) return
            if (list.any { it.start == start && it.bytes.size >= allowedLen }) return
            val copy = data.copyOfRange(0, allowedLen)
            list += StagedHeadChunk(
                meta = meta,
                start = start,
                bytes = copy,
                totalLength = totalLength
            )
        }
    }

    private fun clearPreUnlock(videoId: String) {
        synchronized(preUnlockLock) {
            preUnlockByVideo.remove(videoId)
        }
    }

    /** 构建已剥离站点级时效参数（如 `v-acctoken`）的稳定 MP4 Range 缓存键 */
    internal fun cacheKeyFor(
        uriString: String,
        videoMeta: MediaCacheVideoMeta?
    ): String {
        val siteId = videoMeta?.videoId
            ?.takeIf { it.isNotBlank() }
            ?.let { MediaStorageKeys.parseStorageKey(it).first }
        val extraParams = siteEphemeralParamsRouter?.invoke(siteId, uriString).orEmpty()
        val scope = videoMeta?.takeIf { it.videoId.isNotBlank() }?.let {
            "${it.videoId}#${it.episodeIndex}"
        }
        return buildMediaCacheKey(
            uriString = uriString,
            videoScope = scope,
            extraEphemeralQueryParams = extraParams
        )
    }

    fun dataSourceFactory(
        context: Context,
        upstreamFactory: DataSource.Factory,
        videoMeta: MediaCacheVideoMeta?
    ): DataSource.Factory {
        val appContext = context.applicationContext
        // 惰性获取 store：确保首次目录扫描与索引对账发生在 ExoPlayer 后台加载线程，不阻塞主线程
        return Mp4RangeCacheDataSourceFactory(
            storeProvider = { getStore(appContext) },
            upstreamFactory = upstreamFactory,
            metaProvider = { uri ->
                val uriString = uri.toString()
                val key = cacheKeyFor(uriString, videoMeta)
                val siteId = videoMeta?.videoId
                    ?.takeIf { it.isNotBlank() }
                    ?.let { MediaStorageKeys.parseStorageKey(it).first }
                    .orEmpty()
                Mp4RangeEntryMeta(
                    cacheKey = key,
                    videoId = videoMeta?.videoId.orEmpty(),
                    siteId = siteId,
                    episodeIndex = videoMeta?.episodeIndex ?: 0,
                    title = videoMeta?.title.orEmpty(),
                    code = videoMeta?.code.orEmpty(),
                    coverUrl = videoMeta?.coverUrl.orEmpty()
                )
            },
            canWriteDisk = { videoId -> canWriteDiskCache(appContext, videoId) },
            onPreUnlockChunk = ::stagePreUnlockChunk,
            isMemoryOnlyMode = { memoryOnlySegmentCacheEnabled }
        )
    }

    fun stats(context: Context): Mp4RangeCacheStats =
        getStore(context).stats(clearable = !isPlaybackActive)

    fun tryClear(context: Context): Boolean {
        if (isPlaybackActive) return false
        getStore(context).clearAll()
        unlockedDiskVideos.clear()
        synchronized(preUnlockLock) {
            preUnlockByVideo.clear()
        }
        return true
    }

    fun removeVideo(
        context: Context,
        videoId: String,
        ignoreActivePlayback: Boolean = false
    ): Boolean {
        if (!ignoreActivePlayback && isVideoPlaybackActive(videoId)) return false
        getStore(context).removeVideo(videoId)
        unlockedDiskVideos.remove(videoId)
        clearPreUnlock(videoId)
        return true
    }

    fun listEntries(context: Context): List<Mp4RangeCacheEntry> =
        getStore(context).listEntries()
}
