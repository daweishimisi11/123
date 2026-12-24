package com.av123.video.data.playback

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.UriUtil
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import com.av123.video.data.db.VideoHubDatabase
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.net.HttpClient
import com.av123.video.data.repository.PlaybackSource
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.VideoCodeNormalizer
import com.av123.video.data.source.isLtxTokenPlaylistUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/**
 * ExoPlayer 媒体分片双池缓存：
 * - 自动缓存池（`cacheDir/exo-media`）：受总预算约束的 [LeastRecentlyUsedCacheEvictor]，边播边存与预加载；
 * - 离线/锁定保护池（`filesDir/offline-media`）：[NoOpCacheEvictor] 永不自动淘汰，也不占用自动缓存配额；
 * - 读取时先查离线保护池，再查自动缓存池，最后回源 HTTP（弱网/断网时可回退本地 `.m3u8` 快照）。
 */
@UnstableApi
object MediaCache {

    private const val AUTO_CACHE_DIR_NAME = "exo-media"
    private const val OFFLINE_CACHE_DIR_NAME = "offline-media"
    private const val INDEX_FILE_NAME = "exo-media-index.json"

    /** 预算下发前的初始视频分片上限；正式上限由 CacheManager 启动时按设置下发 */
    const val MAX_CACHE_BYTES = 1L * 1024L * 1024L * 1024L
    private const val MIN_CACHE_BYTES = 1L * 1024L * 1024L

    /** 增大磁盘写入缓冲（64 KB，默认 20 KB），合并小块写盘系统调用 */
    internal const val SINK_BUFFER_SIZE_BYTES = 64 * 1024

    /** 单次预加载预算上限：默认最多预拉目标位置起 2 个分片且不超过 2.5 MB */
    private const val DEFAULT_PREFETCH_SEGMENTS = 2
    private const val DEFAULT_PREFETCH_MAX_BYTES = 5L * 512L * 1024L
    private const val PREFETCH_TIMEOUT_MS = 12_000
    private const val MAX_PLAYLIST_CACHE_BYTES = 512 * 1024L

    @Volatile
    private var autoCache: SimpleCache? = null

    @Volatile
    private var offlineCache: SimpleCache? = null

    @Volatile
    private var indexStore: MediaCacheIndexStore? = null

    @Volatile
    private var databaseProvider: StandaloneDatabaseProvider? = null

    @Volatile
    private var appContextRef: Context? = null

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 当前生效的自动池 LRU 上限；由存储空间的「自动缓存上限」按总额预算动态下发 */
    @Volatile
    private var maxBytes: Long = MAX_CACHE_BYTES

    /** 播放中收到新上限时先记下，等播放器全部释放再重建 */
    private var pendingRebuild = false

    /** 活跃播放器计数：播放/画中画期间禁止释放 SimpleCache */
    private val activePlayers = AtomicInteger(0)

    /** 当前正在播放的 videoId 引用计数，供按视频单独清理时避让播放中的影片 */
    private val activeVideoCounts = ConcurrentHashMap<String, Int>()

    /** 播放中解除锁定时暂存待从 `offline-media` 移除的 key，等播放器释放后再实际删盘 */
    private val pendingOfflineUnpinKeys = ConcurrentHashMap<String, MutableSet<String>>()

    /** 播放中完成手动下载时暂存待从 `exo-media` 移除的原件 key，等播放器释放后再安全清理 */
    private val pendingAutoCleanupKeys = ConcurrentHashMap<String, MutableSet<String>>()

    /** 正在进行手动下载的 `(videoId#episodeIndex -> generations)`，用于并发播放写入直接分流至离线池 */
    private val activeManualDownloadGenerations = ConcurrentHashMap<String, MutableSet<Long>>()

    /** 已达到「真实观看时长阈值」或已存在磁盘/锁定缓存的视频集合（本会话内允许写入 `exo-media`） */
    private val unlockedDiskVideos = ConcurrentHashMap.newKeySet<String>()

    /** 达标前的纯内存临时缓冲池：未播或试看退出时不落闪存、不写索引 */
    private val memoryStaging = MemoryMediaStagingCache()

    /** 本会话内已尝试过本地清单回填且未命中的 `videoId#episodeIndex`，避免 getEpisodeCoverage 反复扫全池 keys */
    private val manifestBackfillMissScopes = ConcurrentHashMap.newKeySet<String>()

    private fun manifestBackfillMissKey(videoId: String, episodeIndex: Int): String =
        "$videoId#${episodeIndex.coerceAtLeast(0)}"

    private fun clearManifestBackfillMissesForVideo(videoId: String) {
        val prefix = "$videoId#"
        manifestBackfillMissScopes.removeIf { it.startsWith(prefix) }
    }

    /** 是否全局开启「普通播放分片仅缓存在内存，不写入闪存」 */
    @Volatile
    private var memoryOnlySegmentCacheEnabled: Boolean = false

    fun setMemoryOnlySegmentCache(enabled: Boolean) {
        memoryOnlySegmentCacheEnabled = enabled
    }

    fun isMemoryOnlySegmentCacheEnabled(): Boolean = memoryOnlySegmentCacheEnabled

    /** 累计写入缓存的媒体字节数；只增不减，供播放统计按采样窗口求写入速度 */
    private val cacheWriteBytes = AtomicLong(0L)

    val cacheBytesWritten: Long
        get() = cacheWriteBytes.get()

    /** 有播放器持有缓存时不能释放 SimpleCache，存储空间页据此把自动视频分区标为暂不可清 */
    val isPlaybackActive: Boolean
        get() = activePlayers.get() > 0

    /** 多站点隔离媒体存储键：`123av` 保持原 videoId 兼容旧缓存，其余站点采用 `"$siteId:$videoId"` */
    fun storageKey(siteId: String, videoId: String): String =
        MediaStorageKeys.storageKey(siteId, videoId)

    /** 反解存储键得到 `(siteId, rawVideoId)` */
    fun parseStorageKey(storageKey: String): Pair<String, String> =
        MediaStorageKeys.parseStorageKey(storageKey)

    /** 调整自动池视频分片 LRU 上限；SimpleCache 上限在构造时固定，因此空闲时重建实例 */
    @Synchronized
    fun setMaxBytes(bytes: Long) {
        val target = bytes.coerceAtLeast(MIN_CACHE_BYTES)
        if (target == maxBytes) return
        maxBytes = target
        if (activePlayers.get() > 0) {
            pendingRebuild = true
            return
        }
        releaseAutoLocked()
    }

    /**
     * 空闲时立即按当前 [maxBytes] 裁剪自动缓存池（`exo-media`），按最久未访问顺序淘汰超限分片；
     * 若正在播放中则记录待重建并返回 0，由 [onPlayerReleased] 后置触发；绝不触碰 `offline-media`。
     */
    @Synchronized
    fun trimAutoCacheIfNeeded(context: Context): Long {
        val appContext = context.applicationContext
        appContextRef = appContext
        if (activePlayers.get() > 0) {
            pendingRebuild = true
            return 0L
        }
        val cacheDir = File(appContext.cacheDir, AUTO_CACHE_DIR_NAME)
        if (!cacheDir.exists()) return 0L
        val cache = get(appContext)
        val before = cache.cacheSpace
        val limit = maxBytes
        if (before <= limit) return 0L
        val spans = ArrayList<androidx.media3.datasource.cache.CacheSpan>()
        for (key in cache.keys) {
            spans.addAll(cache.getCachedSpans(key))
        }
        val toEvict = selectLruItemsToEvict(
            items = spans,
            currentBytes = before,
            maxBytes = limit,
            lengthOf = { it.length },
            lastTouchOf = { it.lastTouchTimestamp }
        )
        for (span in toEvict) {
            runCatching { cache.removeSpan(span) }
        }
        val after = cache.cacheSpace
        return (before - after).coerceAtLeast(0L)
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
        val releasedUnpinKeys = if (videoId.isNotBlank() && (activeVideoCounts[videoId] ?: 0) == 0) {
            drainPendingKeys(pendingOfflineUnpinKeys, videoId)
        } else {
            emptyList()
        }
        val releasedAutoCleanupKeys = if (videoId.isNotBlank() && (activeVideoCounts[videoId] ?: 0) == 0) {
            drainPendingKeys(pendingAutoCleanupKeys, videoId)
        } else {
            emptyList()
        }
        val ctxForUnpin = appContextRef
        if ((releasedUnpinKeys.isNotEmpty() || releasedAutoCleanupKeys.isNotEmpty()) && ctxForUnpin != null) {
            ioScope.launch {
                if (isVideoPlaybackActive(videoId)) {
                    if (releasedUnpinKeys.isNotEmpty()) queuePendingOfflineUnpin(videoId, releasedUnpinKeys)
                    if (releasedAutoCleanupKeys.isNotEmpty()) queuePendingAutoCleanup(videoId, releasedAutoCleanupKeys)
                    return@launch
                }
                if (releasedUnpinKeys.isNotEmpty()) {
                    val offline = getOffline(ctxForUnpin)
                    for (key in releasedUnpinKeys) {
                        runCatching { offline.removeResource(key) }
                    }
                }
                if (releasedAutoCleanupKeys.isNotEmpty()) {
                    val auto = get(ctxForUnpin)
                    for (key in releasedAutoCleanupKeys) {
                        runCatching { auto.removeResource(key) }
                    }
                }
            }
        }
        activePlayers.updateAndGet { current -> maxOf(0, current - 1) }
        if (activePlayers.get() == 0) {
            val shouldTrim = synchronized(this) {
                val hadPending = pendingRebuild
                if (pendingRebuild) releaseAutoLocked()
                hadPending
            }
            val ctx = appContextRef
            if (shouldTrim && ctx != null) {
                ioScope.launch { trimAutoCacheIfNeeded(ctx) }
            }
            val store = indexStore
            if (store != null) {
                ioScope.launch { store.flushIfDirty() }
            }
        }
    }

    internal fun pendingUnpinsFor(videoId: String): Set<String> =
        if (videoId.isBlank()) emptySet()
        else pendingKeysFor(pendingOfflineUnpinKeys, videoId)

    internal fun queuePendingOfflineUnpin(videoId: String, keys: Collection<String>) {
        if (videoId.isBlank() || keys.isEmpty()) return
        enqueuePendingKeys(pendingOfflineUnpinKeys, videoId, keys)
    }

    internal fun cancelPendingOfflineUnpin(videoId: String, keys: Collection<String>) {
        if (videoId.isBlank() || keys.isEmpty()) return
        removePendingKeys(pendingOfflineUnpinKeys, videoId, keys)
    }

    internal fun queuePendingAutoCleanup(videoId: String, keys: Collection<String>) {
        if (videoId.isBlank() || keys.isEmpty()) return
        enqueuePendingKeys(pendingAutoCleanupKeys, videoId, keys)
    }

    internal fun cancelPendingAutoCleanup(videoId: String, keys: Collection<String>? = null) {
        if (videoId.isBlank()) return
        if (keys == null) {
            pendingAutoCleanupKeys.remove(videoId)
            return
        }
        if (keys.isEmpty()) return
        removePendingKeys(pendingAutoCleanupKeys, videoId, keys)
    }

    /**
     * 在同一 CHM key 的 compute 原子步骤内完成「获取或创建桶 + 写入 key」，
     * 避免与 [removePendingKeys] / [drainPendingKeys] 摘除桶之间出现窗口期导致 key 落入孤立桶。
     */
    private fun enqueuePendingKeys(
        map: ConcurrentHashMap<String, MutableSet<String>>,
        videoId: String,
        keys: Collection<String>
    ) {
        val additions = keys.toList()
        map.compute(videoId) { _, existing ->
            val bucket = existing ?: hashSetOf()
            synchronized(bucket) { bucket.addAll(additions) }
            bucket
        }
    }

    private fun removePendingKeys(
        map: ConcurrentHashMap<String, MutableSet<String>>,
        videoId: String,
        keys: Collection<String>
    ) {
        val removals = keys.toSet()
        map.computeIfPresent(videoId) { _, bucket ->
            synchronized(bucket) {
                bucket.removeAll(removals)
                if (bucket.isEmpty()) null else bucket
            }
        }
    }

    /** 原子摘除整桶并返回其中的 key，保证并发写入不会落入已摘除的桶 */
    private fun drainPendingKeys(
        map: ConcurrentHashMap<String, MutableSet<String>>,
        videoId: String
    ): List<String> {
        if (videoId.isBlank()) return emptyList()
        var drained: List<String> = emptyList()
        map.computeIfPresent(videoId) { _, bucket ->
            synchronized(bucket) { drained = bucket.toList() }
            null
        }
        return drained
    }

    internal fun pendingAutoCleanupKeysForTest(videoId: String): Set<String> =
        if (videoId.isBlank()) emptySet()
        else pendingKeysFor(pendingAutoCleanupKeys, videoId)

    private fun pendingKeysFor(
        map: ConcurrentHashMap<String, MutableSet<String>>,
        videoId: String
    ): Set<String> = map[videoId]?.let { synchronized(it) { it.toSet() } }.orEmpty()

    internal fun pendingOfflineUnpinBucketCountForTest(prefix: String = ""): Int =
        pendingOfflineUnpinKeys.keys.count { it.startsWith(prefix) }

    internal fun pendingAutoCleanupBucketCountForTest(prefix: String = ""): Int =
        pendingAutoCleanupKeys.keys.count { it.startsWith(prefix) }

    internal fun pendingOfflineUnpinEmptyBucketCountForTest(prefix: String = ""): Int =
        pendingOfflineUnpinKeys.entries.count { (key, bucket) ->
            key.startsWith(prefix) && synchronized(bucket) { bucket.isEmpty() }
        }

    internal fun pendingAutoCleanupEmptyBucketCountForTest(prefix: String = ""): Int =
        pendingAutoCleanupKeys.entries.count { (key, bucket) ->
            key.startsWith(prefix) && synchronized(bucket) { bucket.isEmpty() }
        }

    internal fun markManualDownloadActive(videoId: String, episodeIndex: Int, token: Long) {
        if (videoId.isBlank()) return
        val scopeKey = "$videoId#${episodeIndex.coerceAtLeast(0)}"
        activeManualDownloadGenerations.compute(scopeKey) { _, existing ->
            (existing ?: ConcurrentHashMap.newKeySet()).apply { add(token) }
        }
    }

    internal fun clearManualDownloadActive(videoId: String, episodeIndex: Int, token: Long) {
        if (videoId.isBlank()) return
        val scopeKey = "$videoId#${episodeIndex.coerceAtLeast(0)}"
        activeManualDownloadGenerations.computeIfPresent(scopeKey) { _, bucket ->
            bucket.remove(token)
            if (bucket.isEmpty()) null else bucket
        }
    }

    internal fun isManualDownloadActive(videoId: String, episodeIndex: Int): Boolean {
        if (videoId.isBlank()) return false
        val scopeKey = "$videoId#${episodeIndex.coerceAtLeast(0)}"
        return activeManualDownloadGenerations[scopeKey]?.isNotEmpty() == true
    }

    internal fun shouldRoutePlaybackToOfflineCache(
        context: Context,
        videoId: String,
        episodeIndex: Int
    ): Boolean {
        if (videoId.isBlank()) return false
        val normalizedEp = episodeIndex.coerceAtLeast(0)
        return isManualDownloadActive(videoId, normalizedEp) ||
            isManualDownload(context.applicationContext, videoId, normalizedEp)
    }

    fun isVideoPlaybackActive(videoId: String): Boolean =
        if (videoId.isBlank()) isPlaybackActive else (activeVideoCounts[videoId] ?: 0) > 0

    private fun releaseAutoLocked() {
        runCatching { autoCache?.release() }
        autoCache = null
        pendingRebuild = false
    }

    private fun getDatabaseProviderLocked(appContext: Context): StandaloneDatabaseProvider =
        databaseProvider ?: StandaloneDatabaseProvider(appContext).also { databaseProvider = it }

    /**
     * 清理自动缓存池（`exo-media`），保留独立离线/锁定池（`offline-media`）。
     * 正在播放（含画中画）时直接放弃，返回 false。
     */
    @Synchronized
    fun tryClear(context: Context): Boolean {
        if (activePlayers.get() > 0) return false
        releaseAutoLocked()
        unlockedDiskVideos.clear()
        memoryStaging.clearAll()
        manifestBackfillMissScopes.clear()
        pendingAutoCleanupKeys.clear()
        val appContext = context.applicationContext
        val cacheDir = File(appContext.cacheDir, AUTO_CACHE_DIR_NAME)
        runCatching {
            SimpleCache.delete(cacheDir, getDatabaseProviderLocked(appContext))
        }
        cacheDir.deleteRecursively()
        val offlineKeys = getOffline(appContext).keys.toSet()
        val store = getIndexStore(appContext)
        store.clearAutoOnly(offlineKeys, store.downloadVideoIds())
        return true
    }

    @Synchronized
    fun get(context: Context): SimpleCache {
        return autoCache ?: run {
            val appContext = context.applicationContext
            appContextRef = appContext
            val cacheDir = File(appContext.cacheDir, AUTO_CACHE_DIR_NAME).apply { mkdirs() }
            SimpleCache(
                cacheDir,
                LeastRecentlyUsedCacheEvictor(maxBytes),
                getDatabaseProviderLocked(appContext)
            ).also { autoCache = it }
        }
    }

    @Synchronized
    fun getOffline(context: Context): SimpleCache {
        return offlineCache ?: run {
            val appContext = context.applicationContext
            val offlineDir = File(appContext.filesDir, OFFLINE_CACHE_DIR_NAME).apply { mkdirs() }
            SimpleCache(
                offlineDir,
                NoOpCacheEvictor(),
                getDatabaseProviderLocked(appContext)
            ).also { offlineCache = it }
        }
    }

    internal fun getIndexStore(context: Context): MediaCacheIndexStore {
        return indexStore ?: synchronized(this) {
            indexStore ?: MediaCacheIndexStore(
                File(context.applicationContext.filesDir, INDEX_FILE_NAME)
            ).also { indexStore = it }
        }
    }

    /** 统计两个池中真实存活分片的 `key -> (bytes, spanCount)` */
    private fun collectLiveStats(cache: SimpleCache): HashMap<String, Pair<Long, Int>> {
        val result = HashMap<String, Pair<Long, Int>>()
        for (key in cache.keys) {
            val spans = cache.getCachedSpans(key)
            if (spans.isEmpty()) continue
            var bytes = 0L
            for (span in spans) {
                bytes += span.length
            }
            result[key] = bytes to spans.size
        }
        return result
    }

    /**
     * 清理「有缓存文件但没有索引归属」的历史分片：先尝试按 scope 前缀或已有清单回填归属，
     * 完全无法归属的直接从两个池删除，避免它们长期以「未归类历史分片」占位。
     */
    private fun reconcileOrphanKeys(appContext: Context) {
        val auto = get(appContext)
        val offline = getOffline(appContext)
        val result = getIndexStore(appContext).reconcileOrphanKeys(
            autoKeys = auto.keys.toSet(),
            offlineKeys = offline.keys.toSet()
        )
        if (result.orphanKeys.isEmpty()) return
        for (key in result.orphanKeys) {
            runCatching { auto.removeResource(key) }
            runCatching { offline.removeResource(key) }
        }
    }

    /** 列出当前磁盘上真实存活的媒体缓存，按影片归类并给出分片数、覆盖率、锁定态与字节数 */
    fun listCachedVideos(context: Context): List<CachedVideoMedia> {
        val appContext = context.applicationContext
        val auto = get(appContext)
        val offline = getOffline(appContext)
        val store = getIndexStore(appContext)
        backfillMissingManifestsFromCache(auto, offline, store)
        reconcileOrphanKeys(appContext)
        val autoStats = collectLiveStats(auto)
        val offlineStats = collectLiveStats(offline)
        val allPendingUnpins = pendingOfflineUnpinKeys.values.flatMapTo(HashSet()) { bucket ->
            synchronized(bucket) { bucket.toList() }
        }
        if (allPendingUnpins.isNotEmpty()) {
            offlineStats.keys.removeAll(allPendingUnpins)
        }
        // 惰性归类历史手动下载：只改索引不搬文件，且整个进程只跑一次
        store.migrateLegacyKinds(offlineStats.keys)
        return store.summarize(autoStats, offlineStats, KIND_CACHE)
    }

    /** 手动下载专属列表：与流媒体分片列表严格分离，供存储页/下载页入口使用 */
    fun listManualDownloads(context: Context): List<CachedVideoMedia> {
        val appContext = context.applicationContext
        val auto = get(appContext)
        val offline = getOffline(appContext)
        val store = getIndexStore(appContext)
        reconcileOrphanKeys(appContext)
        val autoStats = collectLiveStats(auto)
        val offlineStats = collectLiveStats(offline)
        store.migrateLegacyKinds(offlineStats.keys)
        return store.summarize(
            autoKeyStats = autoStats,
            offlineKeyStats = offlineStats,
            kindFilter = KIND_DOWNLOAD
        )
    }

    /** 读取离线池当前总占用（字节）与受保护影片数量，包含手动下载与用户钉住缓存 */
    fun offlineUsage(context: Context): Pair<Long, Int> {
        val items = (listCachedVideos(context) + listManualDownloads(context))
            .filter { it.offlineBytes > 0L }
        val bytes = items.sumOf { it.offlineBytes }
        val videoCount = items.map { it.videoId }.distinct().size
        return bytes to videoCount
    }

    /** 手动下载占用（字节）与条目数；不含用户钉住的普通离线缓存 */
    fun manualDownloadUsage(context: Context): Pair<Long, Int> {
        val items = listManualDownloads(context).filter { it.offlineBytes > 0L }
        return items.sumOf { it.offlineBytes } to items.size
    }

    fun hasManifestSnapshot(
        context: Context,
        videoId: String,
        episodeIndex: Int
    ): Boolean {
        if (videoId.isBlank()) return false
        return getIndexStore(context.applicationContext).getManifest(videoId, episodeIndex) != null
    }

    /** 获取某集当前分片覆盖状态（供播放器进度条和详情缓存面板展示） */
    fun getEpisodeCoverage(
        context: Context,
        videoId: String,
        episodeIndex: Int
    ): EpisodeCoverageInfo {
        if (videoId.isBlank()) return EpisodeCoverageInfo()
        val appContext = context.applicationContext
        val auto = get(appContext)
        val offline = getOffline(appContext)
        val store = getIndexStore(appContext)
        val missKey = manifestBackfillMissKey(videoId, episodeIndex)
        var manifest = store.getManifest(videoId, episodeIndex)
        if (manifest == null && missKey !in manifestBackfillMissScopes) {
            backfillMissingManifestsFromCache(auto, offline, store, targetVideoId = videoId)
            manifest = store.getManifest(videoId, episodeIndex)
            if (manifest == null) {
                manifestBackfillMissScopes.add(missKey)
            }
        }
        if (manifest == null) return EpisodeCoverageInfo()
        val pendingUnpins = pendingUnpinsFor(videoId)
        val autoKeys = auto.keys
        val offlineKeys = offline.keys - pendingUnpins
        val cachedCount = manifest.segmentKeys.count { it in autoKeys || it in offlineKeys }
        var cachedBytes = 0L
        for (key in manifest.segmentKeys) {
            val spans = when {
                key in offlineKeys -> offline.getCachedSpans(key)
                key in autoKeys -> auto.getCachedSpans(key)
                else -> null
            }
            if (spans != null) {
                for (span in spans) cachedBytes += span.length
            }
        }
        val slots = buildCoverageSlots(
            segmentKeys = manifest.segmentKeys,
            autoKeys = autoKeys,
            offlineKeys = offlineKeys
        )
        return EpisodeCoverageInfo(
            totalSegments = manifest.segmentKeys.size,
            cachedSegments = cachedCount,
            totalDurationMs = manifest.totalDurationMs,
            slots = slots,
            isPinned = store.isPinned(videoId, episodeIndex) ||
                manifest.segmentKeys.any { it in offlineKeys },
            segmentDurationsMs = manifest.segmentDurationsMs,
            cachedBytes = cachedBytes
        )
    }

    fun isVideoPinned(context: Context, videoId: String): Boolean =
        getIndexStore(context.applicationContext).isPinned(videoId)

    fun isEpisodePinned(context: Context, videoId: String, episodeIndex: Int): Boolean {
        if (videoId.isBlank()) return false
        val appContext = context.applicationContext
        val store = getIndexStore(appContext)
        if (store.isPinned(videoId, episodeIndex)) return true
        val pendingUnpins = pendingUnpinsFor(videoId)
        val offlineKeys = getOffline(appContext).keys - pendingUnpins
        return store.keysForEpisode(videoId, episodeIndex, offlineKeys).isNotEmpty()
    }

    fun saveEpisodeProgress(
        context: Context,
        videoId: String,
        episodeIndex: Int,
        positionMs: Long,
        durationMs: Long
    ) {
        if (videoId.isBlank() || durationMs <= 0L) return
        val appContext = context.applicationContext
        if (!isVideoDiskCacheUnlocked(appContext, videoId)) return
        getIndexStore(appContext).saveEpisodeProgress(
            videoId = videoId,
            episodeIndex = episodeIndex,
            positionMs = positionMs,
            durationMs = durationMs
        )
    }

    fun getSavedEpisodeProgress(context: Context, videoId: String): Map<Int, EpisodeWatchProgress> {
        if (videoId.isBlank()) return emptyMap()
        return getIndexStore(context.applicationContext).getEpisodeProgress(videoId)
    }

    /**
     * 判断 [videoId] 是否允许向自动闪存池 (`exo-media`) 写入：
     * - 本会话已跨过真实播放阈值，或已存在闪存/锁定/离线缓存时为 true；
     * - 仅打开详情页未播、或试看尚未达标时为 false，读写仅留在内存临时池。
     */
    fun isVideoDiskCacheUnlocked(context: Context, videoId: String): Boolean {
        if (videoId.isBlank() || videoId in unlockedDiskVideos) return true
        val appContext = context.applicationContext
        val store = getIndexStore(appContext)
        val alreadyStored = store.isPinned(videoId) ||
            store.keysForVideo(videoId, get(appContext).keys).isNotEmpty() ||
            store.keysForVideo(videoId, getOffline(appContext).keys).isNotEmpty()
        if (alreadyStored) {
            unlockedDiskVideos.add(videoId)
            return true
        }
        return false
    }

    fun canWriteAutoDiskCache(context: Context, videoId: String): Boolean =
        !memoryOnlySegmentCacheEnabled && isVideoDiskCacheUnlocked(context, videoId)

    fun markDiskCacheUnlocked(videoId: String) {
        if (videoId.isNotBlank()) unlockedDiskVideos.add(videoId)
    }

    fun clearMemoryStagingIfLocked(context: Context, videoId: String) {
        if (videoId.isBlank()) return
        if (memoryOnlySegmentCacheEnabled ||
            (videoId !in unlockedDiskVideos && !isVideoPinned(context, videoId))
        ) {
            memoryStaging.clearVideo(videoId)
        }
    }

    /**
     * 达到真实播放阈值后，解锁闪存写入并把内存中已暂存的清单与分片零流量转存至 `exo-media`。
     */
    suspend fun unlockAndCommitStaging(
        context: Context,
        videoId: String,
        videoMeta: MediaCacheVideoMeta,
        fallbackSource: PlaybackSource? = null
    ): Boolean = withContext(Dispatchers.IO) {
        if (videoId.isBlank() || memoryOnlySegmentCacheEnabled) return@withContext false
        val appContext = context.applicationContext
        markDiskCacheUnlocked(videoId)
        clearManifestBackfillMissesForVideo(videoId)
        commitStagingToAuto(appContext, videoId, videoMeta)
        val store = getIndexStore(appContext)
        if (store.getManifest(videoId, videoMeta.episodeIndex) == null && fallbackSource != null) {
            resolveAndSnapshotManifest(appContext, fallbackSource.url, fallbackSource.headers, videoMeta)
        }
        true
    }

    /** 该影片（或该选集）是否属于手动下载；下载分片只能从专属入口删除 */
    fun isManualDownload(context: Context, videoId: String, episodeIndex: Int? = null): Boolean =
        getIndexStore(context.applicationContext).kindOf(videoId, episodeIndex) == KIND_DOWNLOAD

    /**
     * 只清自动缓存池中的该影片分片，绝不触碰 kind=download 的条目与离线池。
     * 仍有离线分片（手动下载或用户钉住）时保留索引条目与 pin 状态。
     */
    fun clearAutoCacheForVideo(context: Context, videoId: String): Boolean {
        if (videoId.isBlank()) return clearVideo(context, videoId)
        if (isVideoPlaybackActive(videoId)) return false
        val appContext = context.applicationContext
        val auto = get(appContext)
        val offline = getOffline(appContext)
        val store = getIndexStore(appContext)
        val meta = store.getMeta(videoId)
        val coverUrl = meta?.coverUrl.orEmpty()
        val normCode = resolveNormalizedCodeForStorageKey(videoId, meta?.code.orEmpty())
        for (key in store.keysForVideo(videoId, auto.keys)) {
            runCatching { auto.removeResource(key) }
        }
        cancelPendingAutoCleanup(videoId)
        unlockedDiskVideos.remove(videoId)
        memoryStaging.clearVideo(videoId)
        val stillOffline = store.keysForVideo(videoId, offline.keys).isNotEmpty()
        if (!stillOffline && store.kindOf(videoId) != KIND_DOWNLOAD) {
            store.removeVideo(videoId)
            deleteCoverIfUnused(appContext, store, coverUrl, normCode, excludeVideoId = videoId)
        }
        return true
    }

    /** 只清该选集在自动缓存池中的分片；手动下载的选集保留离线文件与索引 */
    fun clearAutoCacheForEpisode(context: Context, videoId: String, episodeIndex: Int): Boolean {
        if (videoId.isBlank()) return clearVideo(context, videoId)
        if (isVideoPlaybackActive(videoId)) return false
        val appContext = context.applicationContext
        val auto = get(appContext)
        val offline = getOffline(appContext)
        val store = getIndexStore(appContext)
        val meta = store.getMeta(videoId)
        val coverUrl = meta?.coverUrl.orEmpty()
        val normCode = resolveNormalizedCodeForStorageKey(videoId, meta?.code.orEmpty())
        val removedKeys = store.keysForEpisode(videoId, episodeIndex, auto.keys)
        for (key in removedKeys) {
            runCatching { auto.removeResource(key) }
        }
        cancelPendingAutoCleanup(videoId, removedKeys)
        unlockedDiskVideos.remove(videoId)
        val stillOffline = store.keysForEpisode(videoId, episodeIndex, offline.keys).isNotEmpty()
        if (!stillOffline && store.kindOf(videoId, episodeIndex) != KIND_DOWNLOAD) {
            store.removeEpisode(videoId, episodeIndex)
        }
        if (!store.isPinned(videoId)) {
            deleteCoverIfUnused(appContext, store, coverUrl, normCode, excludeVideoId = videoId)
        }
        return true
    }

    /**
     * 只清手动下载：删除离线池全部分片（含未归类桶残留）、索引条目与临时待解绑 key。
     * 绝不删除自动缓存池中的分片；整部下载时 episodeIndex 为 null。
     */
    fun deleteManualDownload(context: Context, videoId: String, episodeIndex: Int? = null): Boolean {
        if (videoId.isBlank()) return false
        if (isVideoPlaybackActive(videoId)) return false
        val appContext = context.applicationContext
        val offline = getOffline(appContext)
        val store = getIndexStore(appContext)
        val meta = store.getMeta(videoId)
        val coverUrl = meta?.coverUrl.orEmpty()
        val normCode = resolveNormalizedCodeForStorageKey(videoId, meta?.code.orEmpty())
        val mappedKeys = if (episodeIndex == null) {
            store.keysForVideo(videoId, offline.keys)
        } else {
            store.keysForEpisode(videoId, episodeIndex, offline.keys)
        }
        // 清理 summarize 的未归类桶残留：索引完全没有映射、但文件名带该 videoKey 前缀的离线分片。
        // 必须排除「已映射到其他选集」的 key，否则单集删除会误删同片其他下载集。
        val allMappedOfflineKeys = store.keysForVideo(videoId, offline.keys).toSet()
        val keyPrefix = "$videoId#"
        val orphanKeys = offline.keys.filter {
            (it.startsWith(keyPrefix) || it == videoId) && it !in allMappedOfflineKeys
        }
        val keysToRemove = (mappedKeys + orphanKeys).distinct()
        for (key in keysToRemove) {
            runCatching { offline.removeResource(key) }
        }
        if (episodeIndex == null) {
            pendingOfflineUnpinKeys.remove(videoId)
            store.removeVideo(videoId)
        } else {
            cancelPendingOfflineUnpin(videoId, keysToRemove)
            store.rollbackManualKind(videoId, setOf(episodeIndex))
            store.removeEpisode(videoId, episodeIndex)
        }
        unlockedDiskVideos.remove(videoId)
        memoryStaging.clearVideo(videoId)
        deleteCoverIfUnused(appContext, store, coverUrl, normCode, excludeVideoId = videoId)
        return true
    }

    /** 只解除用户钉住保护（非下载）：迁回自动池并清除 pin；下载条目拒绝该操作 */
    suspend fun unpinProtectedVideo(
        context: Context,
        videoId: String,
        episodeIndex: Int? = null
    ): Boolean = withContext(Dispatchers.IO) {
        if (videoId.isBlank()) return@withContext false
        if (getIndexStore(context.applicationContext).kindOf(videoId, episodeIndex) == KIND_DOWNLOAD) {
            return@withContext false
        }
        unpinVideo(context, videoId, episodeIndex)
    }

    /** 彻底清理（内部实现）：自动池与离线池全删；UI 的「清理分片」不得直接调用 */
    internal fun clearVideo(context: Context, videoId: String): Boolean {
        if (isVideoPlaybackActive(videoId)) return false
        val appContext = context.applicationContext
        val auto = get(appContext)
        val offline = getOffline(appContext)
        val store = getIndexStore(appContext)
        val meta = store.getMeta(videoId)
        val coverUrl = meta?.coverUrl.orEmpty()
        val normCode = resolveNormalizedCodeForStorageKey(videoId, meta?.code.orEmpty())
        for (key in store.keysForVideo(videoId, auto.keys)) {
            runCatching { auto.removeResource(key) }
        }
        for (key in store.keysForVideo(videoId, offline.keys)) {
            runCatching { offline.removeResource(key) }
        }
        unlockedDiskVideos.remove(videoId)
        memoryStaging.clearVideo(videoId)
        if (videoId.isNotBlank()) {
            store.removeVideo(videoId)
            deleteCoverIfUnused(appContext, store, coverUrl, normCode, excludeVideoId = videoId)
        }
        return true
    }

    /** 清理指定影片单个选集的全部缓存分片（自动池与离线池）；下载条目只清自动池 */
    fun clearVideoEpisode(context: Context, videoId: String, episodeIndex: Int): Boolean {
        if (videoId.isBlank()) return clearVideo(context, videoId)
        val guardStore = getIndexStore(context.applicationContext)
        if (guardStore.kindOf(videoId, episodeIndex) == KIND_DOWNLOAD) {
            return clearAutoCacheForEpisode(context, videoId, episodeIndex)
        }
        if (isVideoPlaybackActive(videoId)) return false
        val appContext = context.applicationContext
        val auto = get(appContext)
        val offline = getOffline(appContext)
        val store = guardStore
        val meta = store.getMeta(videoId)
        val coverUrl = meta?.coverUrl.orEmpty()
        val normCode = resolveNormalizedCodeForStorageKey(videoId, meta?.code.orEmpty())
        val removedKeys = store.keysForEpisode(videoId, episodeIndex, auto.keys)
        for (key in removedKeys) {
            runCatching { auto.removeResource(key) }
        }
        cancelPendingAutoCleanup(videoId, removedKeys)
        for (key in store.keysForEpisode(videoId, episodeIndex, offline.keys)) {
            runCatching { offline.removeResource(key) }
        }
        store.removeEpisode(videoId, episodeIndex)
        if (!store.isPinned(videoId)) {
            deleteCoverIfUnused(appContext, store, coverUrl, normCode, excludeVideoId = videoId)
        }
        return true
    }

    /**
     * 删除观看历史时联动清理未锁定的自动缓存：
     * - 仅清理 `exo-media` 中该影片的分片及内存暂存；
     * - 若影片已被锁定或存在手动离线缓存，则完全保留缓存与封面，不做改动。
     */
    fun clearUnlockedAutoVideo(context: Context, videoId: String): Boolean {
        if (videoId.isBlank()) return false
        memoryStaging.clearVideo(videoId)
        if (isVideoPlaybackActive(videoId)) return false
        val appContext = context.applicationContext
        val store = getIndexStore(appContext)
        val offline = getOffline(appContext)
        if (store.kindOf(videoId) == KIND_DOWNLOAD ||
            store.isPinned(videoId) ||
            store.keysForVideo(videoId, offline.keys).isNotEmpty()
        ) {
            return false
        }
        val auto = get(appContext)
        val autoKeys = store.keysForVideo(videoId, auto.keys)
        for (key in autoKeys) {
            runCatching { auto.removeResource(key) }
        }
        unlockedDiskVideos.remove(videoId)
        store.removeVideo(videoId)
        return autoKeys.isNotEmpty()
    }

    /**
     * 将指定影片（或指定选集）在自动池或内存暂存中已缓存的分片锁定并迁移到永不淘汰的 `offline-media` 保护池。
     * 若未在播放中，迁移后从自动池释放原分片以归还自动缓存配额；播放中则保留原分片避免文件锁冲突。
     */
    suspend fun pinVideo(
        context: Context,
        videoId: String,
        video: Video? = null,
        episodeIndex: Int? = null
    ): Boolean = withContext(Dispatchers.IO) {
        if (videoId.isBlank()) return@withContext false
        val appContext = context.applicationContext
        markDiskCacheUnlocked(videoId)
        if (memoryStaging.hasDataForVideo(videoId)) {
            commitStagingToAuto(
                appContext = appContext,
                videoId = videoId,
                fallbackMeta = MediaCacheVideoMeta(
                    videoId = videoId,
                    episodeIndex = episodeIndex ?: 0,
                    title = video?.title.orEmpty(),
                    code = video?.code.orEmpty(),
                    coverUrl = video?.coverUrl.orEmpty()
                )
            )
        }
        val auto = get(appContext)
        val offline = getOffline(appContext)
        val store = getIndexStore(appContext)
        val autoKeys = if (episodeIndex != null) {
            store.keysForEpisode(videoId, episodeIndex, auto.keys)
        } else {
            store.keysForVideo(videoId, auto.keys)
        }
        val offlineKeys = if (episodeIndex != null) {
            store.keysForEpisode(videoId, episodeIndex, offline.keys)
        } else {
            store.keysForVideo(videoId, offline.keys)
        }
        cancelPendingOfflineUnpin(videoId, offlineKeys)
        if (autoKeys.isEmpty() && offlineKeys.isEmpty()) return@withContext false

        video?.let {
            store.saveOfflineVideo(
                video = it,
                pinned = true,
                episodeIndex = episodeIndex
            )
        }
        if (autoKeys.isNotEmpty()) {
            copyResourcesBetweenCaches(
                sourceCache = auto,
                targetCache = offline,
                keys = autoKeys
            )
            if (!isVideoPlaybackActive(videoId)) {
                for (key in autoKeys) {
                    runCatching { auto.removeResource(key) }
                }
            }
        }
        if (episodeIndex != null) {
            store.setPinned(videoId, episodeIndex, true)
        } else {
            store.setPinned(videoId, true)
        }
        val coverUrl = video?.coverUrl?.takeIf { it.isNotBlank() } ?: store.getCoverUrl(videoId)
        val fallbackCoverUrl = video?.fallbackCoverUrl.orEmpty()
        val normCode = resolveNormalizedCodeForStorageKey(videoId, video?.code.orEmpty())
        val resolvedSiteId = video?.siteId?.ifBlank { parseStorageKey(videoId).first }
            ?: parseStorageKey(videoId).first
        ensureOfflineCoversCached(
            context = appContext,
            primaryCoverUrl = coverUrl,
            fallbackCoverUrl = fallbackCoverUrl,
            normalizedCode = normCode,
            siteId = resolvedSiteId,
            isCoverResolvedFromPeer = video?.isCoverResolvedFromPeer == true,
            isManualCover = video?.isManualCover == true
        )
        true
    }

    /**
     * 持久化离线封面：按主番号统一复用 123av 标准封面，命中本地规范封面或 `cover_mappings` 时直接复用，
     * 避免同主番号多份存盘或重复下载 LTX 封面；123av 主封面失败时才回退缓存原站封面。
     */
    suspend fun ensureOfflineCoversCached(
        context: Context,
        primaryCoverUrl: String,
        fallbackCoverUrl: String = "",
        normalizedCode: String = "",
        siteId: String = "",
        isCoverResolvedFromPeer: Boolean? = null,
        isManualCover: Boolean = false
    ) = withContext(Dispatchers.IO) {
        // 手动固定封面不写入离线封面仓库，避免覆盖既有 123 封面记录或被误删 Coil 缓存
        if (isManualCover) return@withContext
        val appContext = context.applicationContext
        val store = getIndexStore(appContext)
        val lookup = if (normalizedCode.isBlank() || siteId.isBlank() || isCoverResolvedFromPeer == null) {
            store.findCoverInfoByUrl(primaryCoverUrl, fallbackCoverUrl)
        } else {
            null
        }
        val effectiveCode = VideoCodeNormalizer.normalizeCode(
            normalizedCode.ifBlank { lookup?.normalizedCode.orEmpty() }
        )
        val effectiveSiteId = siteId.ifBlank { lookup?.siteId ?: DEFAULT_SITE_ID }
        val resolvedFromPeer = isCoverResolvedFromPeer ?: (lookup?.isCoverResolvedFromPeer == true)
        val isPrimary123 = effectiveSiteId != LTXJAV_SITE_ID || resolvedFromPeer

        if (effectiveCode.isNotBlank() && OfflineCoverStore.hasStandard123Cover(appContext, effectiveCode)) {
            if (primaryCoverUrl.isNotBlank()) OfflineCoverStore.mapUrlToCode(appContext, primaryCoverUrl, effectiveCode)
            if (fallbackCoverUrl.isNotBlank()) OfflineCoverStore.mapUrlToCode(appContext, fallbackCoverUrl, effectiveCode)
            if (!isPrimary123) {
                OfflineCoverStore.ensureCached(
                    context = appContext,
                    coverUrl = primaryCoverUrl,
                    codeOrId = effectiveCode,
                    isStandard123Cover = false,
                    fallbackCoverUrl = fallbackCoverUrl
                )
                if (primaryCoverUrl.isNotBlank()) {
                    CoverCacheManager.evictCoilEntries(appContext, primaryCoverUrl)
                }
                return@withContext
            }
        }

        if (!isPrimary123 && effectiveCode.isNotBlank()) {
            val mapped123Url = runCatching {
                VideoHubDatabase.get(appContext).coverMappingDao().get(effectiveCode)
            }.getOrNull()
                ?.takeIf { !it.isNegativeHit && it.coverUrl123av.isNotBlank() }
                ?.coverUrl123av
                .orEmpty()
            if (mapped123Url.isNotBlank()) {
                val target123Url = selectPreferredOffline123Url(appContext, mapped123Url, effectiveCode)
                if (OfflineCoverStore.ensureCached(
                        context = appContext,
                        coverUrl = target123Url,
                        codeOrId = effectiveCode,
                        isStandard123Cover = true,
                        fallbackCoverUrl = primaryCoverUrl,
                        onEvictReplacedUrl = { replacedUrl ->
                            if (replacedUrl != target123Url) {
                                CoverCacheManager.evictCoilEntries(appContext, replacedUrl)
                            }
                        }
                    )
                ) {
                    if (primaryCoverUrl.isNotBlank() && primaryCoverUrl != target123Url) {
                        CoverCacheManager.evictCoilEntries(appContext, primaryCoverUrl)
                    }
                    return@withContext
                }
            }
        }

        val targetPrimaryUrl = if (isPrimary123 && primaryCoverUrl.isNotBlank()) {
            selectPreferredOffline123Url(appContext, primaryCoverUrl, effectiveCode)
        } else {
            primaryCoverUrl
        }
        var primaryCached = if (targetPrimaryUrl.isNotBlank()) {
            OfflineCoverStore.ensureCached(
                context = appContext,
                coverUrl = targetPrimaryUrl,
                codeOrId = effectiveCode,
                isStandard123Cover = isPrimary123,
                fallbackCoverUrl = fallbackCoverUrl,
                onEvictReplacedUrl = { replacedUrl ->
                    if (replacedUrl != targetPrimaryUrl) {
                        CoverCacheManager.evictCoilEntries(appContext, replacedUrl)
                    }
                }
            )
        } else {
            false
        }
        var effectiveCachedUrl = targetPrimaryUrl
        if (!primaryCached && isPrimary123 && primaryCoverUrl.isNotBlank()) {
            val localCardUrl = CoverUrlPolicy.toCardResolutionUrl(primaryCoverUrl)
            if (localCardUrl != targetPrimaryUrl &&
                CoverCacheManager.hasCoilCacheEntry(appContext, localCardUrl)
            ) {
                primaryCached = OfflineCoverStore.ensureCached(
                    context = appContext,
                    coverUrl = localCardUrl,
                    codeOrId = effectiveCode,
                    isStandard123Cover = true,
                    fallbackCoverUrl = fallbackCoverUrl,
                    onEvictReplacedUrl = { replacedUrl ->
                        if (replacedUrl != localCardUrl) {
                            CoverCacheManager.evictCoilEntries(appContext, replacedUrl)
                        }
                    }
                )
                if (primaryCached) effectiveCachedUrl = localCardUrl
            }
        }
        if (primaryCached && isPrimary123) {
            if (fallbackCoverUrl.isNotBlank() && fallbackCoverUrl != effectiveCachedUrl) {
                CoverCacheManager.evictCoilEntries(appContext, fallbackCoverUrl)
            }
            if (CoverUrlPolicy.extractCoverWidthPx(effectiveCachedUrl) == CoverUrlPolicy.MAX_COVER_WIDTH_PX) {
                val cardUrl = CoverUrlPolicy.toCardResolutionUrl(effectiveCachedUrl)
                if (cardUrl != effectiveCachedUrl) {
                    CoverCacheManager.evictCoilEntries(appContext, cardUrl)
                }
            }
        }
        if (!primaryCached && fallbackCoverUrl.isNotBlank() && fallbackCoverUrl != targetPrimaryUrl) {
            OfflineCoverStore.ensureCached(
                context = appContext,
                coverUrl = fallbackCoverUrl,
                codeOrId = effectiveCode,
                isStandard123Cover = false,
                fallbackCoverUrl = targetPrimaryUrl
            )
        }
    }

    /**
     * 选择离线存储应优先落盘的 123av 封面分辨率：
     * 1. 若原地址已是 `s800` 或 Coil 磁盘/离线仓库已缓存 `s800`，优先存 `s800`；
     * 2. 否则退回卡片统一分辨率，零流量复用卡片缓存，待后续进入详情页加载 `s800` 时再原地升级。
     */
    private fun selectPreferredOffline123Url(
        appContext: Context,
        rawUrl: String,
        codeOrId: String = ""
    ): String {
        val highResUrl = CoverUrlPolicy.toHighResolutionUrl(rawUrl)
        if (highResUrl == rawUrl ||
            CoverCacheManager.hasCoilCacheEntry(appContext, highResUrl) ||
            OfflineCoverStore.existingHighRes123CoverFile(appContext, highResUrl, codeOrId) != null
        ) {
            return highResUrl
        }
        return CoverUrlPolicy.toCardResolutionUrl(rawUrl)
    }

    /**
     * 解除指定影片（或指定选集）的锁定：将分片从 `offline-media` 迁回 `exo-media`，
     * 若当前正在播放中则立即完成逻辑解绑并登记后置清理，等播放器释放后再删 `offline-media` 文件。
     */
    suspend fun unpinVideo(
        context: Context,
        videoId: String,
        episodeIndex: Int? = null
    ): Boolean = withContext(Dispatchers.IO) {
        if (videoId.isBlank()) return@withContext false
        val appContext = context.applicationContext
        val auto = get(appContext)
        val offline = getOffline(appContext)
        val store = getIndexStore(appContext)
        if (store.kindOf(videoId, episodeIndex) == KIND_DOWNLOAD) {
            // 手动下载不能被「解除锁定」迁回自动池，必须从下载专属入口删除
            return@withContext false
        }
        val meta = store.getMeta(videoId)
        val coverUrl = meta?.coverUrl.orEmpty()
        val normCode = resolveNormalizedCodeForStorageKey(videoId, meta?.code.orEmpty())
        val offlineKeys = if (episodeIndex != null) {
            store.keysForEpisode(videoId, episodeIndex, offline.keys)
        } else {
            store.keysForVideo(videoId, offline.keys)
        }
        if (offlineKeys.isNotEmpty()) {
            copyResourcesBetweenCaches(
                sourceCache = offline,
                targetCache = auto,
                keys = offlineKeys
            )
            if (isVideoPlaybackActive(videoId)) {
                queuePendingOfflineUnpin(videoId, offlineKeys)
            } else {
                for (key in offlineKeys) {
                    runCatching { offline.removeResource(key) }
                }
            }
        }
        if (episodeIndex != null) {
            store.setPinned(videoId, episodeIndex, false)
        } else {
            store.setPinned(videoId, false)
        }
        if (!store.isPinned(videoId)) {
            deleteCoverIfUnused(appContext, store, coverUrl, normCode, excludeVideoId = videoId)
        }
        true
    }

    private fun resolveNormalizedCodeForStorageKey(storageKey: String, code: String): String {
        val rawId = parseStorageKey(storageKey).second
        return VideoCodeNormalizer.normalizeCode(code.ifBlank { rawId })
    }

    private fun deleteCoverIfUnused(
        appContext: Context,
        store: MediaCacheIndexStore,
        coverUrl: String,
        normalizedCode: String,
        excludeVideoId: String
    ) {
        if (coverUrl.isBlank() && normalizedCode.isBlank()) return
        if (!store.isCoverStillPinned(coverUrl = coverUrl, normalizedCode = normalizedCode, excludeVideoId = excludeVideoId)) {
            OfflineCoverStore.deleteCover(appContext, coverUrl, normalizedCode)
        }
    }

    fun getOfflineVideoSnapshot(context: Context, videoId: String): Video? =
        getIndexStore(context.applicationContext).getOfflineVideo(videoId)

    fun getOfflinePlaybackSource(
        context: Context,
        videoId: String,
        episodeIndex: Int
    ): PlaybackSource? {
        val appContext = context.applicationContext
        val store = getIndexStore(appContext)
        val manifest = store.getManifest(videoId, episodeIndex) ?: return null
        if (manifest.mediaPlaylistUri.isBlank() || manifest.mediaPlaylistRaw.isBlank()) return null
        val offlineKeys = getOffline(appContext).keys
        val autoKeys = get(appContext).keys
        val hasAnyLocalSegment = manifest.segmentKeys.any { it in offlineKeys || it in autoKeys }
        if (!hasAnyLocalSegment) return null
        return PlaybackSource(
            url = manifest.mediaPlaylistUri,
            headers = manifest.headers
        )
    }

    fun hasLocalCachedSegmentAt(
        context: Context,
        videoId: String,
        episodeIndex: Int,
        positionMs: Long
    ): Boolean {
        if (videoId.isBlank()) return false
        val appContext = context.applicationContext
        val store = getIndexStore(appContext)
        val manifest = store.getManifest(videoId, episodeIndex) ?: return false
        if (manifest.mediaPlaylistUri.isBlank() || manifest.mediaPlaylistRaw.isBlank()) return false
        val segKeys = manifest.segmentKeys
        if (segKeys.isEmpty()) return false
        val targetIndex = if (manifest.segmentDurationsMs.size == segKeys.size) {
            selectPrefetchStartSegmentIndex(
                segmentDurationsUs = manifest.segmentDurationsMs.map { it.coerceAtLeast(0L) * 1_000L },
                startPositionMs = positionMs
            )
        } else {
            0
        }.coerceIn(0, segKeys.lastIndex)
        val offlineKeys = getOffline(appContext).keys
        val autoKeys = get(appContext).keys
        val key = segKeys[targetIndex]
        return key in offlineKeys || key in autoKeys
    }

    fun saveOfflineVideo(
        context: Context,
        video: Video,
        pinned: Boolean = true,
        episodeIndex: Int? = null
    ) {
        getIndexStore(context.applicationContext).saveOfflineVideo(
            video = video,
            pinned = pinned,
            episodeIndex = episodeIndex
        )
    }

    /**
     * 在不同 [SimpleCache] 之间复制指定 key 的已落盘区间，复用 [CacheWriter] 保证索引与元信息完整。
     */
    private fun copyResourcesBetweenCaches(
        sourceCache: SimpleCache,
        targetCache: SimpleCache,
        keys: List<String>
    ) {
        val keyFactory = CacheKeyFactory { dataSpec -> dataSpec.key ?: dataSpec.uri.toString() }
        val readOnlySourceFactory = CacheDataSource.Factory()
            .setCache(sourceCache)
            .setCacheKeyFactory(keyFactory)
            .setCacheWriteDataSinkFactory(null)
            .setUpstreamDataSourceFactory(FailingDataSourceFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val copyDataSource = CacheDataSource.Factory()
            .setCache(targetCache)
            .setCacheKeyFactory(keyFactory)
            .setCacheWriteDataSinkFactory(
                CacheDataSink.Factory()
                    .setCache(targetCache)
                    .setBufferSize(SINK_BUFFER_SIZE_BYTES)
            )
            .setUpstreamDataSourceFactory(readOnlySourceFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()

        val tempBuffer = ByteArray(CacheWriter.DEFAULT_BUFFER_SIZE_BYTES)
        for (key in keys) {
            val spans = sourceCache.getCachedSpans(key)
            for (span in spans) {
                if (!span.isCached || span.length <= 0L) continue
                val spec = DataSpec.Builder()
                    .setUri("cache://segment".toUri())
                    .setKey(key)
                    .setPosition(span.position)
                    .setLength(span.length)
                    .build()
                runCatching {
                    CacheWriter(copyDataSource, spec, tempBuffer, null).cache()
                }
            }
        }
    }

    /**
     * 构建"优先离线保护池 → 自动缓存池 / 未达标内存临时池 → HTTP回源（断网回退离线清单快照）"的数据源工厂。
     * - 未跨过真实播放时长阈值时，读写仅留在内存临时池，不写入 `exo-media` 或索引文件；
     * - 达标解锁后直接读写 `exo-media`；手动离线下载专用工厂见 [offlineWriteDataSourceFactory]。
     */
    fun cacheDataSourceFactory(
        context: Context,
        upstreamFactory: DataSource.Factory,
        videoMeta: MediaCacheVideoMeta? = null
    ): CacheDataSource.Factory {
        val appContext = context.applicationContext
        val auto = get(appContext)
        val offline = getOffline(appContext)
        val store = getIndexStore(appContext)
        val pureKeyFactory = buildPureKeyFactory(videoMeta)
        val recordingKeyFactory = buildVideoKeyFactory(videoMeta, store)

        val offlineManifestFallback = OfflineManifestFallbackDataSourceFactory(
            upstreamFactory = upstreamFactory,
            manifestLookup = { uri ->
                resolveOfflineManifestFallback(uri, store, videoMeta)
            }
        )

        val offlineWriteLayerFactory = CacheDataSource.Factory()
            .setCache(offline)
            .setCacheKeyFactory(recordingKeyFactory)
            .setCacheWriteDataSinkFactory(
                CountingCacheDataSinkFactory(offline) { bytes ->
                    cacheWriteBytes.addAndGet(bytes)
                }
            )
            .setUpstreamDataSourceFactory(
                CacheDataSource.Factory()
                    .setCache(auto)
                    .setCacheKeyFactory(pureKeyFactory)
                    .setCacheWriteDataSinkFactory(null)
                    .setUpstreamDataSourceFactory(offlineManifestFallback)
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            )
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val autoWriteLayerFactory = CacheDataSource.Factory()
            .setCache(auto)
            .setCacheKeyFactory(recordingKeyFactory)
            .setCacheWriteDataSinkFactory(
                CountingCacheDataSinkFactory(auto) { bytes ->
                    cacheWriteBytes.addAndGet(bytes)
                }
            )
            .setUpstreamDataSourceFactory(offlineManifestFallback)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val autoReadOnlyFactory = CacheDataSource.Factory()
            .setCache(auto)
            .setCacheKeyFactory(pureKeyFactory)
            .setCacheWriteDataSinkFactory(null)
            .setUpstreamDataSourceFactory(FailingDataSourceFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val dynamicUpstreamFactory = DynamicAutoOrStagingDataSourceFactory(
            appContext = appContext,
            videoMeta = videoMeta,
            auto = auto,
            pureKeyFactory = pureKeyFactory,
            offlineWriteFactory = offlineWriteLayerFactory,
            autoWriteFactory = autoWriteLayerFactory,
            autoReadOnlyFactory = autoReadOnlyFactory,
            networkFallbackFactory = offlineManifestFallback
        )

        return CacheDataSource.Factory()
            .setCache(offline)
            .setCacheKeyFactory(pureKeyFactory)
            // 常规播放时绝不向离线保护池写入未锁定分片
            .setCacheWriteDataSinkFactory(null)
            .setUpstreamDataSourceFactory(dynamicUpstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /** 专用于手动离线缓存 / 区间缓存的数据源工厂：直接写入不占自动池额度的 `offline-media` */
    fun offlineWriteDataSourceFactory(
        context: Context,
        upstreamFactory: DefaultHttpDataSource.Factory,
        videoMeta: MediaCacheVideoMeta
    ): CacheDataSource.Factory {
        val appContext = context.applicationContext
        val auto = get(appContext)
        val offline = getOffline(appContext)
        val store = getIndexStore(appContext)
        val keyFactory = buildVideoKeyFactory(videoMeta, store)

        // 若自动池里已有该分片，先从自动池直接拷贝进离线池，省一次网络下载
        val autoReadOnlyFactory = CacheDataSource.Factory()
            .setCache(auto)
            .setCacheKeyFactory(keyFactory)
            .setCacheWriteDataSinkFactory(null)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        return CacheDataSource.Factory()
            .setCache(offline)
            .setCacheKeyFactory(keyFactory)
            .setCacheWriteDataSinkFactory(
                CountingCacheDataSinkFactory(offline) { bytes ->
                    cacheWriteBytes.addAndGet(bytes)
                }
            )
            .setUpstreamDataSourceFactory(autoReadOnlyFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /** 计算某个 HLS DataSpec 在双池中使用的统一缓存 key（与下载工厂的 keyFactory 完全一致） */
    internal fun mediaCacheKeyFor(videoMeta: MediaCacheVideoMeta, spec: DataSpec): String =
        buildMediaCacheKey(
            uriString = spec.uri.toString(),
            explicitKey = spec.key,
            videoScope = videoMeta.cacheScope.takeIf { it.isNotBlank() }
        )

    /**
     * 分片已成功写入离线池后，删除自动池中的同一分片，避免双份占空间。
     * 索引映射保留：该 key 现在指向离线池中的存活分片。
     */
    fun removeAutoOriginal(context: Context, key: String) {
        if (key.isBlank()) return
        // SimpleCache.removeResource 对不存在的 key 是 no-op；
        // 不再先取 auto.keys（每次都会复制整份 key 集合），避免逐片下载时的 O(N²) 扫描。
        runCatching { get(context.applicationContext).removeResource(key) }
    }

    /**
     * 批量删除自动池原件：调用方先收集本次任务实际命中的 key，一次去重后统一删除。
     * 若目标视频当前处于播放中，则跳过即刻删除并登记后置清理，待播放器释放后再安全清理，
     * 避免播放中删除造成的文件锁冲突或起播断流。
     */
    fun removeAutoOriginals(
        context: Context,
        keys: Collection<String>,
        videoId: String = ""
    ): Boolean {
        val unique = keys.asSequence().filter { it.isNotBlank() }.toSet()
        when (resolveAutoOriginalsRemovalAction(unique.isNotEmpty(), isVideoPlaybackActive(videoId))) {
            AutoOriginalsRemovalAction.SKIP_EMPTY -> return true
            AutoOriginalsRemovalAction.DEFER_ACTIVE_PLAYBACK -> {
                if (videoId.isNotBlank()) {
                    queuePendingAutoCleanup(videoId, unique)
                }
                return false
            }
            AutoOriginalsRemovalAction.REMOVE_NOW -> {
                val auto = get(context.applicationContext)
                for (key in unique) {
                    runCatching { auto.removeResource(key) }
                }
                if (videoId.isNotBlank()) {
                    cancelPendingAutoCleanup(videoId, unique)
                }
                return true
            }
        }
    }

    /** 下载开始前记录离线池基线，取消时只回滚本次写入，不误删用户已有离线分片 */
    fun baselineOfflineKeysForEpisode(
        context: Context,
        videoId: String,
        episodeIndex: Int
    ): Set<String> {
        val appContext = context.applicationContext
        return getIndexStore(appContext)
            .keysForEpisode(videoId, episodeIndex, getOffline(appContext).keys)
            .toSet()
    }

    /** 全部目标分片落盘后才升格为手动下载；进行中始终保持 kind=cache */
    fun markAsManualDownload(context: Context, videoId: String, episodes: Set<Int>) {
        getIndexStore(context.applicationContext).markAsManualDownload(videoId, episodes)
    }

    /** 取消/失败：删除本次写入离线池的分片与映射，并把索引归回 cache */
    fun rollbackManualDownload(
        context: Context,
        videoId: String,
        episodeIndex: Int,
        baselineOfflineKeys: Set<String>
    ) {
        if (videoId.isBlank()) return
        val appContext = context.applicationContext
        val store = getIndexStore(appContext)
        val offline = getOffline(appContext)
        val currentKeys = store.keysForEpisode(videoId, episodeIndex, offline.keys).toSet()
        val written = currentKeys - baselineOfflineKeys
        for (key in written) {
            runCatching { offline.removeResource(key) }
        }
        store.removeKeyMappings(written)
        store.rollbackManualKind(videoId, setOf(episodeIndex))
    }

    private fun buildPureKeyFactory(videoMeta: MediaCacheVideoMeta?): CacheKeyFactory {
        val scope = videoMeta?.cacheScope?.takeIf { it.isNotBlank() }
        return CacheKeyFactory { dataSpec ->
            buildMediaCacheKey(
                uriString = dataSpec.uri.toString(),
                explicitKey = dataSpec.key,
                videoScope = scope
            )
        }
    }

    private fun buildVideoKeyFactory(
        videoMeta: MediaCacheVideoMeta?,
        store: MediaCacheIndexStore
    ): CacheKeyFactory {
        val scope = videoMeta?.cacheScope?.takeIf { it.isNotBlank() }
        return CacheKeyFactory { dataSpec ->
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
    }

    /**
     * 启动手动下载时，把内存暂存池中该选集的已缓冲清单与分片直接升格写入离线池 (`offline-media`)，
     * 保留其余选集的暂存数据，实现 `<60s` 半缓存分片零流量复用。
     */
    internal fun promoteStagingToOffline(
        context: Context,
        videoId: String,
        episodeIndex: Int,
        fallbackMeta: MediaCacheVideoMeta
    ) {
        if (videoId.isBlank() || !memoryStaging.hasDataForVideo(videoId)) return
        val appContext = context.applicationContext
        val drained = memoryStaging.drainVideo(videoId)
        val store = getIndexStore(appContext)
        val normalizedEp = episodeIndex.coerceAtLeast(0)

        for (entry in drained.manifests) {
            if (entry.videoMeta.episodeIndex != normalizedEp) {
                memoryStaging.putManifest(entry.videoMeta, entry.snapshot)
                continue
            }
            val mergedMeta = mergeStagingMeta(entry.videoMeta, fallbackMeta)
            store.saveManifest(mergedMeta, entry.snapshot)
        }
        for (chunk in drained.chunks) {
            if (chunk.episodeIndex != normalizedEp) {
                memoryStaging.putChunk(chunk)
                continue
            }
            val baseMeta = chunk.videoMeta ?: fallbackMeta.copy(episodeIndex = chunk.episodeIndex)
            val mergedChunk = chunk.copy(videoMeta = mergeStagingMeta(baseMeta, fallbackMeta))
            writeChunkToOfflineCache(appContext, mergedChunk)
        }
    }

    private fun mergeStagingMeta(
        meta: MediaCacheVideoMeta,
        fallbackMeta: MediaCacheVideoMeta
    ): MediaCacheVideoMeta = meta.copy(
        title = meta.title.ifBlank { fallbackMeta.title },
        code = meta.code.ifBlank { fallbackMeta.code },
        coverUrl = meta.coverUrl.ifBlank { fallbackMeta.coverUrl }
    )

    private fun commitStagingToAuto(
        appContext: Context,
        videoId: String,
        fallbackMeta: MediaCacheVideoMeta
    ) {
        val drained = memoryStaging.drainVideo(videoId)
        val auto = get(appContext)
        val offline = getOffline(appContext)
        val store = getIndexStore(appContext)

        for (entry in drained.manifests) {
            val mergedMeta = mergeStagingMeta(entry.videoMeta, fallbackMeta)
            store.saveManifest(mergedMeta, entry.snapshot)
        }
        for (chunk in drained.chunks) {
            val baseMeta = chunk.videoMeta ?: fallbackMeta.copy(episodeIndex = chunk.episodeIndex)
            val mergedChunk = chunk.copy(videoMeta = mergeStagingMeta(baseMeta, fallbackMeta))
            if (shouldRoutePlaybackToOfflineCache(appContext, mergedChunk.videoId, mergedChunk.episodeIndex)) {
                writeChunkToOfflineCache(appContext, mergedChunk)
            } else {
                writeChunkToAutoCache(appContext, mergedChunk)
            }
        }
        if (store.getManifest(videoId, fallbackMeta.episodeIndex) == null) {
            backfillMissingManifestsFromCache(auto, offline, store, targetVideoId = videoId)
        }
    }

    internal fun writeChunkToAutoCache(appContext: Context, chunk: StagedMediaChunk) {
        writeChunkToTargetCache(get(appContext), appContext, chunk)
    }

    internal fun writeChunkToOfflineCache(appContext: Context, chunk: StagedMediaChunk) {
        writeChunkToTargetCache(getOffline(appContext), appContext, chunk)
    }

    private fun writeChunkToTargetCache(
        targetCache: SimpleCache,
        appContext: Context,
        chunk: StagedMediaChunk
    ) {
        val store = getIndexStore(appContext)
        val meta = chunk.videoMeta ?: store.getMeta(chunk.videoId)?.copy(episodeIndex = chunk.episodeIndex)
        val keyFactory = buildVideoKeyFactory(meta, store)
        val uri = chunk.uriString.toUri()
        val writeSource = CacheDataSource.Factory()
            .setCache(targetCache)
            .setCacheKeyFactory(keyFactory)
            .setCacheWriteDataSinkFactory(
                CountingCacheDataSinkFactory(targetCache) { bytes ->
                    cacheWriteBytes.addAndGet(bytes)
                }
            )
            .setUpstreamDataSourceFactory(
                InMemoryChunkDataSourceFactory(
                    bytes = chunk.bytes,
                    uri = uri,
                    basePosition = chunk.position
                )
            )
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()
        val spec = DataSpec.Builder()
            .setUri(uri)
            .setKey(chunk.cacheKey)
            .setPosition(chunk.position)
            .setLength(chunk.bytes.size.toLong())
            .build()
        val tempBuffer = ByteArray(CacheWriter.DEFAULT_BUFFER_SIZE_BYTES)
        runCatching {
            CacheWriter(writeSource, spec, tempBuffer, null).cache()
        }
    }

    /**
     * 解析剧集 HLS 清单并仅放入内存临时池（不写磁盘索引）；供未开始观看前预加载使用。
     */
    suspend fun resolveAndStageManifest(
        context: Context,
        url: String,
        headers: Map<String, String>,
        videoMeta: MediaCacheVideoMeta
    ): ResolvedHlsManifest? = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext null
        val resolved = fetchAndBuildManifest(url, headers, videoMeta) ?: return@withContext null
        memoryStaging.putManifest(videoMeta, resolved.snapshot)
        resolved
    }

    /**
     * 解析并保存剧集 HLS 媒体清单快照（供覆盖率计算、区间下载与无网离线播放使用）。
     * 先校验 `#EXTM3U` 与解析成功再落盘，避免错误页污染缓存。
     */
    suspend fun resolveAndSnapshotManifest(
        context: Context,
        url: String,
        headers: Map<String, String>,
        videoMeta: MediaCacheVideoMeta
    ): ResolvedHlsManifest? = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext null
        val appContext = context.applicationContext
        val store = getIndexStore(appContext)
        val resolved = fetchAndBuildManifest(url, headers, videoMeta) ?: return@withContext null
        manifestBackfillMissScopes.remove(manifestBackfillMissKey(videoMeta.videoId, videoMeta.episodeIndex))
        store.saveManifest(videoMeta, resolved.snapshot)
        resolved
    }

    private suspend fun fetchAndBuildManifest(
        url: String,
        headers: Map<String, String>,
        videoMeta: MediaCacheVideoMeta
    ): ResolvedHlsManifest? {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(PREFETCH_TIMEOUT_MS)
            .setReadTimeoutMs(PREFETCH_TIMEOUT_MS)
            .setUserAgent(headers["User-Agent"] ?: HttpClient.DEFAULT_USER_AGENT)
            .setDefaultRequestProperties(headers)
        val parser = HlsPlaylistParser()
        val rootUri = url.toUri()

        val (rootPlaylist, rootRaw) = fetchAndParsePlaylist(httpFactory, parser, rootUri)
            ?: return null

        val (mediaPlaylistUri, mediaPlaylist, mediaRaw) = when (rootPlaylist) {
            is HlsMultivariantPlaylist -> {
                val variantUri = rootPlaylist.variants.firstOrNull()?.url ?: return null
                coroutineContext.ensureActive()
                val parsed = fetchAndParsePlaylist(httpFactory, parser, variantUri)
                    ?: return null
                val media = parsed.first as? HlsMediaPlaylist ?: return null
                Triple(variantUri, media, parsed.second)
            }
            is HlsMediaPlaylist -> Triple(rootUri, rootPlaylist, rootRaw)
            else -> return null
        }

        val scope = videoMeta.cacheScope.takeIf { it.isNotBlank() }
        val segments = mediaPlaylist.segments
        val segmentKeys = segments.map { seg ->
            val segUri = UriUtil.resolveToUri(mediaPlaylist.baseUri, seg.url)
            buildMediaCacheKey(segUri.toString(), videoScope = scope)
        }
        val auxiliaryKeys = collectHlsAuxiliaryKeys(
            baseUri = mediaPlaylist.baseUri,
            segments = segments,
            videoScope = scope
        )
        val segmentDurationsMs = segments.map { (it.durationUs.coerceAtLeast(0L)) / 1_000L }
        val totalDurationMs = segmentDurationsMs.sum()

        val snapshot = MediaManifestSnapshot(
            episodeIndex = videoMeta.episodeIndex,
            mediaPlaylistUri = mediaPlaylistUri.toString(),
            mediaPlaylistRaw = mediaRaw,
            baseUri = mediaPlaylist.baseUri,
            headers = headers.toMap(),
            segmentKeys = segmentKeys,
            segmentDurationsMs = segmentDurationsMs,
            totalDurationMs = totalDurationMs,
            auxiliaryKeys = auxiliaryKeys
        )
        return ResolvedHlsManifest(
            snapshot = snapshot,
            mediaPlaylistUri = mediaPlaylistUri,
            mediaPlaylist = mediaPlaylist
        )
    }

    /**
     * 预加载 HLS 清单与起播目标位置的开头分片：
     * - 若影片已跨过播放时长阈值（已解锁闪存），直接写入自动缓存池 (`exo-media`) 与清单索引；
     * - 否则仅预拉进内存临时池，不落闪存也不出现在存储空间列表。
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
            .setUserAgent(headers["User-Agent"] ?: HttpClient.DEFAULT_USER_AGENT)
            .setDefaultRequestProperties(headers)

        val meta = videoMeta ?: MediaCacheVideoMeta(videoId = "", title = "")
        val store = getIndexStore(appContext)
        val diskWritable = shouldRoutePlaybackToOfflineCache(appContext, meta.videoId, meta.episodeIndex) ||
            canWriteAutoDiskCache(appContext, meta.videoId)
        try {
            val resolved = if (diskWritable) {
                loadCachedResolvedManifest(store, meta)
                    ?: resolveAndSnapshotManifest(appContext, url, headers, meta)
            } else {
                loadCachedResolvedManifest(store, meta)
                    ?: loadStagedResolvedManifest(meta)
                    ?: resolveAndStageManifest(appContext, url, headers, meta)
            } ?: return@withContext
            val segments = resolved.mediaPlaylist.segments
            if (segments.isEmpty()) return@withContext

            val startIdx = selectPrefetchStartSegmentIndex(
                segmentDurationsUs = segments.map { it.durationUs },
                startPositionMs = startPositionMs
            )
            val targetSegments = segments.subList(startIdx, minOf(segments.size, startIdx + maxSegments))
            val specs = buildHlsDataSpecs(
                mediaPlaylistUri = resolved.mediaPlaylistUri,
                baseUri = resolved.mediaPlaylist.baseUri,
                segments = targetSegments,
                includePlaylist = true
            )

            val dataSource = cacheDataSourceFactory(
                context = appContext,
                upstreamFactory = httpFactory,
                videoMeta = videoMeta
            ).createDataSource()
            val tempBuffer = ByteArray(CacheWriter.DEFAULT_BUFFER_SIZE_BYTES)
            val scope = meta.cacheScope.takeIf { it.isNotBlank() }

            var totalPrefetched = 0L
            for (spec in specs) {
                coroutineContext.ensureActive()
                if (totalPrefetched >= maxBytes) break
                if (shouldRoutePlaybackToOfflineCache(appContext, meta.videoId, meta.episodeIndex) ||
                    canWriteAutoDiskCache(appContext, meta.videoId)
                ) {
                    var currentSpecNewBytes = 0L
                    val writer = CacheWriter(
                        dataSource,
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
                } else {
                    val key = buildMediaCacheKey(
                        uriString = spec.uri.toString(),
                        explicitKey = spec.key,
                        videoScope = scope
                    )
                    if (memoryStaging.hasExactChunk(key, spec.position, spec.length)) continue
                    var specBytes = 0L
                    try {
                        dataSource.open(spec)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = dataSource.read(tempBuffer, 0, tempBuffer.size)
                            if (n == C.RESULT_END_OF_INPUT) break
                            if (n > 0) specBytes += n
                        }
                    } finally {
                        runCatching { dataSource.close() }
                    }
                    totalPrefetched += specBytes
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // 预加载仅作性能优化，网络/解析异常静默忽略，交由播放器主链路处理
        }
    }

    private fun fetchAndParsePlaylist(
        httpFactory: DefaultHttpDataSource.Factory,
        parser: HlsPlaylistParser,
        uri: Uri
    ) = runCatching {
        val raw = DataSourceInputStream(httpFactory.createDataSource(), DataSpec(uri)).use { input ->
            input.readBytes()
        }
        val text = raw.toString(Charsets.UTF_8)
        if (!text.trimStart().startsWith("#EXTM3U")) return@runCatching null
        val playlist = ByteArrayInputStream(raw).use { stream ->
            parser.parse(uri, stream)
        }
        playlist to text
    }.getOrNull()

    internal fun buildHlsDataSpecs(
        mediaPlaylistUri: Uri,
        baseUri: String,
        segments: List<HlsMediaPlaylist.Segment>,
        includePlaylist: Boolean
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
        if (includePlaylist) addSpec(mediaPlaylistUri)
        segments.forEach { seg ->
            seg.initializationSegment?.let { initSeg ->
                addSpec(
                    uri = UriUtil.resolveToUri(baseUri, initSeg.url),
                    position = initSeg.byteRangeOffset,
                    length = if (initSeg.byteRangeLength >= 0L) initSeg.byteRangeLength else C.LENGTH_UNSET.toLong()
                )
            }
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

    private fun loadCachedResolvedManifest(
        store: MediaCacheIndexStore,
        meta: MediaCacheVideoMeta
    ): ResolvedHlsManifest? {
        if (meta.videoId.isBlank()) return null
        val snapshot = store.getManifest(meta.videoId, meta.episodeIndex) ?: return null
        return parseSnapshotToResolved(snapshot)
    }

    private fun loadStagedResolvedManifest(meta: MediaCacheVideoMeta): ResolvedHlsManifest? {
        if (meta.videoId.isBlank()) return null
        val snapshot = memoryStaging.getManifest(meta.videoId, meta.episodeIndex) ?: return null
        return parseSnapshotToResolved(snapshot)
    }

    private fun parseSnapshotToResolved(snapshot: MediaManifestSnapshot): ResolvedHlsManifest? {
        if (snapshot.mediaPlaylistRaw.isBlank() || snapshot.mediaPlaylistUri.isBlank()) return null
        val uri = snapshot.mediaPlaylistUri.toUri()
        val parsed = runCatching {
            ByteArrayInputStream(snapshot.mediaPlaylistRaw.toByteArray(Charsets.UTF_8)).use { stream ->
                HlsPlaylistParser().parse(uri, stream)
            }
        }.getOrNull() as? HlsMediaPlaylist ?: return null
        if (parsed.segments.isEmpty()) return null
        return ResolvedHlsManifest(
            snapshot = snapshot,
            mediaPlaylistUri = uri,
            mediaPlaylist = parsed
        )
    }

    /**
     * 当影片已有缓存分片（例如旧版本已缓、或起播太快取消了预加载、或多码率切换）但缺少可用清单快照时，
     * 直接从本地 `auto`/`offline` SimpleCache 中已落盘的 `.m3u8` 文件零流量回填快照。
     */
    private fun backfillMissingManifestsFromCache(
        auto: SimpleCache,
        offline: SimpleCache,
        store: MediaCacheIndexStore,
        targetVideoId: String? = null
    ) {
        val autoKeys = auto.keys
        val offlineKeys = offline.keys
        val candidates = store.videoIdsNeedingManifestBackfill(autoKeys, offlineKeys).let { list ->
            if (targetVideoId == null) list else list.filter { it == targetVideoId }
        }
        if (candidates.isEmpty()) return

        val allLiveKeys = HashSet<String>(autoKeys.size + offlineKeys.size).apply {
            addAll(autoKeys)
            addAll(offlineKeys)
        }
        val parser = HlsPlaylistParser()

        for (videoId in candidates) {
            val videoKeys = store.keysForVideo(videoId, allLiveKeys)
            if (videoKeys.isEmpty()) continue
            val m3u8Keys = videoKeys.filter { it.contains(".m3u8", ignoreCase = true) }
            val otherSmallKeys = if (m3u8Keys.isEmpty()) {
                videoKeys.filter { key ->
                    val cache = if (key in offlineKeys) offline else auto
                    val len = cache.getCachedSpans(key).sumOf { it.length }
                    len in 32L..MAX_PLAYLIST_CACHE_BYTES
                }.take(4)
            } else {
                emptyList()
            }
            val playlistCandidates = (m3u8Keys + otherSmallKeys).distinct()
            if (playlistCandidates.isEmpty()) continue

            val candidateEpisodes = videoKeys.mapNotNull { key ->
                if (key.startsWith("$videoId#")) {
                    key.removePrefix("$videoId#").substringBefore(':').toIntOrNull()
                } else null
            }.distinct().ifEmpty { listOf(0) }

            val baseMeta = store.getMeta(videoId)
                ?: MediaCacheVideoMeta(videoId = videoId, episodeIndex = 0, title = videoId)

            for (playlistKey in playlistCandidates) {
                val sourceCache = if (playlistKey in offlineKeys) offline else auto
                val spanTotal = sourceCache.getCachedSpans(playlistKey).sumOf { it.length }
                if (spanTotal !in 32L..MAX_PLAYLIST_CACHE_BYTES) continue
                val bytes = readCachedPlaylistBytes(sourceCache, playlistKey) ?: continue
                val text = bytes.toString(Charsets.UTF_8)
                if (!text.trimStart().startsWith("#EXTM3U") || !text.contains("#EXTINF")) continue
                val playlistUri = playlistKey.toUri()
                val parsed = runCatching {
                    ByteArrayInputStream(bytes).use { stream ->
                        parser.parse(playlistUri, stream)
                    }
                }.getOrNull() as? HlsMediaPlaylist ?: continue
                if (parsed.segments.isEmpty()) continue

                var matchedEpisode: Int? = null
                var matchedKeys: List<String> = emptyList()
                var bestHits = 0
                for (epIdx in candidateEpisodes) {
                    val scopedKeys = parsed.segments.map { seg ->
                        val segUri = UriUtil.resolveToUri(parsed.baseUri, seg.url)
                        buildMediaCacheKey(segUri.toString(), videoScope = "$videoId#$epIdx")
                    }
                    val hits = scopedKeys.count { it in allLiveKeys }
                    if (hits > bestHits) {
                        bestHits = hits
                        matchedEpisode = epIdx
                        matchedKeys = scopedKeys
                    }
                }
                if (matchedEpisode == null) {
                    val unscopedKeys = parsed.segments.map { seg ->
                        val segUri = UriUtil.resolveToUri(parsed.baseUri, seg.url)
                        buildMediaCacheKey(segUri.toString(), videoScope = null)
                    }
                    val unscopedHits = unscopedKeys.count { it in allLiveKeys }
                    if (unscopedHits > 0) {
                        matchedEpisode = candidateEpisodes.first()
                        matchedKeys = unscopedKeys
                    }
                }
                val epIdx = matchedEpisode ?: continue
                val auxScope = if (matchedKeys.firstOrNull()?.startsWith("$videoId#") == true) {
                    "$videoId#$epIdx"
                } else {
                    null
                }
                val auxiliaryKeys = collectHlsAuxiliaryKeys(
                    baseUri = parsed.baseUri,
                    segments = parsed.segments,
                    videoScope = auxScope
                )
                val durationsMs = parsed.segments.map { (it.durationUs.coerceAtLeast(0L)) / 1_000L }
                manifestBackfillMissScopes.remove(manifestBackfillMissKey(videoId, epIdx))
                store.saveManifest(
                    meta = baseMeta.copy(episodeIndex = epIdx),
                    manifest = MediaManifestSnapshot(
                        episodeIndex = epIdx,
                        mediaPlaylistUri = playlistKey,
                        mediaPlaylistRaw = text,
                        baseUri = parsed.baseUri,
                        segmentKeys = matchedKeys,
                        segmentDurationsMs = durationsMs,
                        totalDurationMs = durationsMs.sum(),
                        auxiliaryKeys = auxiliaryKeys
                    )
                )
            }
        }
    }

    internal fun readMemoryStagedSlice(
        cacheKey: String,
        position: Long,
        length: Long
    ): Pair<String, ByteArray>? = memoryStaging.readSlice(cacheKey, position, length)

    private fun collectHlsAuxiliaryKeys(
        baseUri: String,
        segments: List<HlsMediaPlaylist.Segment>,
        videoScope: String?
    ): List<String> {
        if (segments.isEmpty()) return emptyList()
        val aux = LinkedHashSet<String>()
        for (seg in segments) {
            seg.initializationSegment?.let { initSeg ->
                val initUri = UriUtil.resolveToUri(baseUri, initSeg.url)
                aux += buildMediaCacheKey(initUri.toString(), videoScope = videoScope)
            }
            seg.fullSegmentEncryptionKeyUri?.let { keyUriStr ->
                val keyUri = UriUtil.resolveToUri(baseUri, keyUriStr)
                aux += buildMediaCacheKey(keyUri.toString(), videoScope = videoScope)
            }
        }
        return aux.toList()
    }

    internal fun stageOrCommitCapturedChunk(appContext: Context, chunk: StagedMediaChunk) {
        if (chunk.videoId.isBlank() && !memoryOnlySegmentCacheEnabled) {
            ioScope.launch {
                writeChunkToAutoCache(appContext, chunk)
            }
        } else if (chunk.videoId.isNotBlank() &&
            shouldRoutePlaybackToOfflineCache(appContext, chunk.videoId, chunk.episodeIndex)
        ) {
            ioScope.launch {
                writeChunkToOfflineCache(appContext, chunk)
            }
        } else if (chunk.videoId.isNotBlank() && canWriteAutoDiskCache(appContext, chunk.videoId)) {
            ioScope.launch {
                writeChunkToAutoCache(appContext, chunk)
            }
        } else {
            memoryStaging.putChunk(chunk)
        }
    }

    private fun readCachedPlaylistBytes(cache: SimpleCache, key: String): ByteArray? = runCatching {
        val ds = CacheDataSource.Factory()
            .setCache(cache)
            .setCacheKeyFactory { it.key ?: it.uri.toString() }
            .setCacheWriteDataSinkFactory(null)
            .setUpstreamDataSourceFactory(FailingDataSourceFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()
        val spec = DataSpec.Builder()
            .setUri(key.toUri())
            .setKey(key)
            .build()
        DataSourceInputStream(ds, spec).use { it.readBytes() }
    }.getOrNull()
}

/** 剧集分片覆盖统计结果 */
data class EpisodeCoverageInfo(
    val totalSegments: Int = 0,
    val cachedSegments: Int = 0,
    val totalDurationMs: Long = 0L,
    val slots: List<SegmentCacheState> = emptyList(),
    val isPinned: Boolean = false,
    val segmentDurationsMs: List<Long> = emptyList(),
    val cachedBytes: Long = 0L
) {
    val coveragePercent: Int
        get() = if (totalSegments <= 0) 0 else (cachedSegments * 100 / totalSegments).coerceIn(0, 100)

    val isFullyCached: Boolean
        get() = totalSegments > 0 && cachedSegments >= totalSegments

    val isFullyOffline: Boolean
        get() = isFullyCached && (isPinned || slots.all { it == SegmentCacheState.OFFLINE_PINNED })
}

@UnstableApi
data class ResolvedHlsManifest(
    val snapshot: MediaManifestSnapshot,
    val mediaPlaylistUri: Uri,
    val mediaPlaylist: HlsMediaPlaylist
)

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

/** 判断 URI 是否为播放列表（`.m3u8` 或 LTX 新版 `/p/{token}`），避免分片失败误回退 m3u8 文本 */
internal fun isPlaylistFallbackUri(uri: String): Boolean {
    if (uri.isBlank()) return false
    val path = uri.substringBefore('#').substringBefore('?')
    return path.endsWith(".m3u8", ignoreCase = true) ||
        com.av123.video.data.source.isLtxTokenPlaylistUrl(uri)
}

internal fun resolveOfflineManifestFallback(
    uri: String,
    store: MediaCacheIndexStore,
    videoMeta: MediaCacheVideoMeta?
): MediaManifestSnapshot? {
    store.findOfflineManifestByPlaylistUri(uri)?.let { return it }
    if (videoMeta == null || !isPlaylistFallbackUri(uri)) return null
    return store.getManifest(videoMeta.videoId, videoMeta.episodeIndex)
        ?.takeIf { it.mediaPlaylistRaw.isNotBlank() }
}

/**
 * LTX 分片地址路径：
 * - `/{前缀}/{token}/segment_000.ts`（前缀与 token 每次拉清单都会轮换，如 `/s/`、`/i/`）
 * - `/videos/{slug}/segment_000.ts`（另一路 CDN 分片路径）
 * 结合 `videoScope`（`videoId#episodeIndex`）统一归一化为 `/ltx-seg/{fileName}`，防止两路路径切换时缓存键分裂。
 */
private val LTX_SEGMENT_TOKEN_PATH_REGEX = Regex("""^/[A-Za-z0-9_-]{1,8}/[A-Za-z0-9_-]{16,}/([^/]+)$""")
private val LTX_SEGMENT_VIDEOS_PATH_REGEX = Regex("""^/videos/[^/]+/([^/]+)$""")

/** LTX 分片时效签名参数值：`?v=<timestamp>-<signature>`（如 `1798007950-hxU-3z56pwN-...`） */
private val LTX_EPHEMERAL_V_PARAM_REGEX = Regex("""^\d{9,}-[A-Za-z0-9_-]{16,}$""")

private fun isLtxHost(host: String?): Boolean {
    if (host.isNullOrBlank()) return false
    val lowerHost = host.lowercase(Locale.ROOT)
    return lowerHost == "ltxjav.com" || lowerHost.endsWith(".ltxjav.com")
}

private fun isLtxEphemeralVParam(host: String?, nameLowercase: String, rawValue: String): Boolean =
    nameLowercase == "v" && isLtxHost(host) && LTX_EPHEMERAL_V_PARAM_REGEX.matches(rawValue)

private fun normalizeLtxSegmentPath(host: String?, path: String): String? {
    if (!isLtxHost(host)) return null
    val fileName = LTX_SEGMENT_TOKEN_PATH_REGEX.matchEntire(path)?.groupValues?.getOrNull(1)
        ?: LTX_SEGMENT_VIDEOS_PATH_REGEX.matchEntire(path)?.groupValues?.getOrNull(1)
        ?: return null
    return "/ltx-seg/$fileName"
}

/** 删除自动池原件时的执行决策 */
internal enum class AutoOriginalsRemovalAction {
    SKIP_EMPTY,
    DEFER_ACTIVE_PLAYBACK,
    REMOVE_NOW
}

/** 根据待删 key 与当前播放状态决定立即删除还是延后到播放器释放后再删 */
internal fun resolveAutoOriginalsRemovalAction(
    hasKeys: Boolean,
    isPlaybackActive: Boolean
): AutoOriginalsRemovalAction = when {
    !hasKeys -> AutoOriginalsRemovalAction.SKIP_EMPTY
    isPlaybackActive -> AutoOriginalsRemovalAction.DEFER_ACTIVE_PLAYBACK
    else -> AutoOriginalsRemovalAction.REMOVE_NOW
}

/**
 * 构建媒体缓存键：
 * - 若调用方显式指定了 [explicitKey]，直接沿用（与 [CacheKeyFactory.DEFAULT] 一致）；
 * - `.m3u8` 及 LTX 无后缀 `/p/{token}` 播放列表保留完整 URI（含域名与签名参数），确保每次拉最新清单且不被旧清单覆盖；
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
    if (pathPart.endsWith(".m3u8", ignoreCase = true) || isLtxTokenPlaylistUrl(uriString)) return uriString

    val keptQuery = if (qIdx >= 0) {
        val rawQuery = withoutFragment.substring(qIdx + 1)
        if (rawQuery.isEmpty()) {
            ""
        } else {
            val kept = rawQuery.split('&').filter { part ->
                val eqIdx = part.indexOf('=')
                val name = (if (eqIdx >= 0) part.substring(0, eqIdx) else part).lowercase(Locale.ROOT)
                val value = if (eqIdx >= 0) part.substring(eqIdx + 1) else ""
                name.isNotEmpty() &&
                    !isEphemeralAuthQueryParam(name) &&
                    !isLtxEphemeralVParam(parsedUri?.host, name, value)
            }
            if (kept.isEmpty()) "" else "?${kept.joinToString("&")}"
        }
    } else {
        ""
    }

    if (!videoScope.isNullOrBlank() && pathPart.isNotBlank()) {
        // LTX 新方案每次拉播放列表都会轮换分片路径中的 token 与前缀（/s/ 或 /i/），
        // 用 videoScope + 归一化后的文件名建键，跨次播放才能命中已缓存分片。
        val scopedPath = normalizeLtxSegmentPath(parsedUri?.host, pathPart) ?: pathPart
        return "$videoScope:$scopedPath$keptQuery$fragment"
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

/** 按最久未访问顺序选出需要淘汰的缓存项，直到总占用不超过 [maxBytes] */
internal fun <T> selectLruItemsToEvict(
    items: List<T>,
    currentBytes: Long,
    maxBytes: Long,
    lengthOf: (T) -> Long,
    lastTouchOf: (T) -> Long
): List<T> {
    if (currentBytes <= maxBytes || items.isEmpty()) return emptyList()
    val sorted = items.sortedBy(lastTouchOf)
    val evicted = ArrayList<T>()
    var remaining = currentBytes
    for (item in sorted) {
        if (remaining <= maxBytes) break
        evicted += item
        remaining = (remaining - lengthOf(item).coerceAtLeast(0L)).coerceAtLeast(0L)
    }
    return evicted
}
