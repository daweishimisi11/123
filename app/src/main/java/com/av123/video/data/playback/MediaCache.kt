package com.av123.video.data.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.UriUtil
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSink
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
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
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.av123.video.data.model.Video
import com.av123.video.data.net.HttpClient
import com.av123.video.data.repository.PlaybackSource
import okhttp3.Request
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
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

    /** 预算下发前的初始视频分片上限；正式总额由 CacheManager 启动时按设置下发 */
    const val MAX_CACHE_BYTES = 512L * 1024L * 1024L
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

    /** 当前生效的自动池 LRU 上限；由存储空间的「自动缓存上限」按总额预算动态下发 */
    @Volatile
    private var maxBytes: Long = MAX_CACHE_BYTES

    /** 播放中收到新上限时先记下，等播放器全部释放再重建 */
    private var pendingRebuild = false

    /** 活跃播放器计数：播放/画中画期间禁止释放 SimpleCache */
    private val activePlayers = AtomicInteger(0)

    /** 当前正在播放的 videoId 引用计数，供按视频单独清理时避让播放中的影片 */
    private val activeVideoCounts = ConcurrentHashMap<String, Int>()

    /** 已达到「真实观看时长阈值」或已存在磁盘/锁定缓存的视频集合（本会话内允许写入 `exo-media`） */
    private val unlockedDiskVideos = ConcurrentHashMap.newKeySet<String>()

    /** 达标前的纯内存临时缓冲池：未播或试看退出时不落闪存、不写索引 */
    private val memoryStaging = MemoryMediaStagingCache()

    /** 累计写入缓存的媒体字节数；只增不减，供播放统计按采样窗口求写入速度 */
    private val cacheWriteBytes = AtomicLong(0L)

    val cacheBytesWritten: Long
        get() = cacheWriteBytes.get()

    /** 有播放器持有缓存时不能释放 SimpleCache，存储空间页据此把自动视频分区标为暂不可清 */
    val isPlaybackActive: Boolean
        get() = activePlayers.get() > 0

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
                if (pendingRebuild) releaseAutoLocked()
            }
        }
    }

    fun isVideoPlaybackActive(videoId: String): Boolean =
        if (videoId.isBlank()) isPlaybackActive else (activeVideoCounts[videoId] ?: 0) > 0

    private fun releaseAutoLocked() {
        runCatching { autoCache?.release() }
        autoCache = null
        pendingRebuild = false
    }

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
        val appContext = context.applicationContext
        val cacheDir = File(appContext.cacheDir, AUTO_CACHE_DIR_NAME)
        runCatching {
            SimpleCache.delete(cacheDir, StandaloneDatabaseProvider(appContext))
        }
        cacheDir.deleteRecursively()
        val offlineKeys = getOffline(appContext).keys.toSet()
        getIndexStore(appContext).clearAutoOnly(offlineKeys)
        return true
    }

    @Synchronized
    fun get(context: Context): SimpleCache {
        return autoCache ?: run {
            val appContext = context.applicationContext
            val cacheDir = File(appContext.cacheDir, AUTO_CACHE_DIR_NAME).apply { mkdirs() }
            SimpleCache(
                cacheDir,
                LeastRecentlyUsedCacheEvictor(maxBytes),
                StandaloneDatabaseProvider(appContext)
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
                StandaloneDatabaseProvider(appContext)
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

    /** 列出当前磁盘上真实存活的媒体缓存，按影片归类并给出分片数、覆盖率、锁定态与字节数 */
    fun listCachedVideos(context: Context): List<CachedVideoMedia> {
        val appContext = context.applicationContext
        val auto = get(appContext)
        val offline = getOffline(appContext)
        val store = getIndexStore(appContext)
        backfillMissingManifestsFromCache(auto, offline, store)
        val autoStats = collectLiveStats(auto)
        val offlineStats = collectLiveStats(offline)
        return store.summarize(autoStats, offlineStats)
    }

    /** 读取离线池当前总占用（字节）与受保护影片数量，供存储空间页展示 */
    fun offlineUsage(context: Context): Pair<Long, Int> {
        val items = listCachedVideos(context).filter { it.isPinned && it.offlineBytes > 0L }
        val bytes = items.sumOf { it.offlineBytes }
        val videoCount = items.map { it.videoId }.distinct().size
        return bytes to videoCount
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
        var manifest = store.getManifest(videoId, episodeIndex)
        if (manifest == null) {
            backfillMissingManifestsFromCache(auto, offline, store, targetVideoId = videoId)
            manifest = store.getManifest(videoId, episodeIndex)
        }
        if (manifest == null) return EpisodeCoverageInfo()
        val autoKeys = auto.keys
        val offlineKeys = offline.keys
        val cachedCount = manifest.segmentKeys.count { it in autoKeys || it in offlineKeys }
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
            segmentDurationsMs = manifest.segmentDurationsMs
        )
    }

    fun isVideoPinned(context: Context, videoId: String): Boolean =
        getIndexStore(context.applicationContext).isPinned(videoId)

    fun isEpisodePinned(context: Context, videoId: String, episodeIndex: Int): Boolean {
        if (videoId.isBlank()) return false
        val appContext = context.applicationContext
        val store = getIndexStore(appContext)
        if (store.isPinned(videoId, episodeIndex)) return true
        val offlineKeys = getOffline(appContext).keys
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

    fun markDiskCacheUnlocked(videoId: String) {
        if (videoId.isNotBlank()) unlockedDiskVideos.add(videoId)
    }

    fun clearMemoryStagingIfLocked(context: Context, videoId: String) {
        if (videoId.isBlank()) return
        if (videoId !in unlockedDiskVideos && !isVideoPinned(context, videoId)) {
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
        if (videoId.isBlank()) return@withContext false
        val appContext = context.applicationContext
        markDiskCacheUnlocked(videoId)
        commitStagingToAuto(appContext, videoId, videoMeta)
        val store = getIndexStore(appContext)
        if (store.getManifest(videoId, videoMeta.episodeIndex) == null && fallbackSource != null) {
            resolveAndSnapshotManifest(appContext, fallbackSource.url, fallbackSource.headers, videoMeta)
        }
        true
    }

    /** 清理指定影片（或未归类历史分片：`videoId = ""`）在自动池与离线池中的全部缓存分片 */
    fun clearVideo(context: Context, videoId: String): Boolean {
        if (isVideoPlaybackActive(videoId)) return false
        val appContext = context.applicationContext
        val auto = get(appContext)
        val offline = getOffline(appContext)
        val store = getIndexStore(appContext)
        val coverUrl = store.getCoverUrl(videoId)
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
            if (coverUrl.isNotBlank() && !store.isCoverUrlStillPinned(coverUrl, excludeVideoId = videoId)) {
                OfflineCoverStore.deleteCover(appContext, coverUrl)
            }
        }
        return true
    }

    /** 清理指定影片单个选集的全部缓存分片（自动池与离线池） */
    fun clearVideoEpisode(context: Context, videoId: String, episodeIndex: Int): Boolean {
        if (videoId.isBlank()) return clearVideo(context, videoId)
        if (isVideoPlaybackActive(videoId)) return false
        val appContext = context.applicationContext
        val auto = get(appContext)
        val offline = getOffline(appContext)
        val store = getIndexStore(appContext)
        val coverUrl = store.getCoverUrl(videoId)
        for (key in store.keysForEpisode(videoId, episodeIndex, auto.keys)) {
            runCatching { auto.removeResource(key) }
        }
        for (key in store.keysForEpisode(videoId, episodeIndex, offline.keys)) {
            runCatching { offline.removeResource(key) }
        }
        store.removeEpisode(videoId, episodeIndex)
        if (!store.isPinned(videoId) &&
            coverUrl.isNotBlank() &&
            !store.isCoverUrlStillPinned(coverUrl, excludeVideoId = videoId)
        ) {
            OfflineCoverStore.deleteCover(appContext, coverUrl)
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
        if (store.isPinned(videoId) || store.keysForVideo(videoId, offline.keys).isNotEmpty()) {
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
        if (coverUrl.isNotBlank()) {
            OfflineCoverStore.ensureCached(appContext, coverUrl)
        }
        true
    }

    /**
     * 解除指定影片（或指定选集）的锁定：将分片从 `offline-media` 迁回 `exo-media`，
     * 若当前正在播放中则推迟/拒绝以免文件锁冲突。
     */
    suspend fun unpinVideo(
        context: Context,
        videoId: String,
        episodeIndex: Int? = null
    ): Boolean = withContext(Dispatchers.IO) {
        if (videoId.isBlank() || isVideoPlaybackActive(videoId)) return@withContext false
        val appContext = context.applicationContext
        val auto = get(appContext)
        val offline = getOffline(appContext)
        val store = getIndexStore(appContext)
        val coverUrl = store.getCoverUrl(videoId)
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
            for (key in offlineKeys) {
                runCatching { offline.removeResource(key) }
            }
        }
        if (episodeIndex != null) {
            store.setPinned(videoId, episodeIndex, false)
        } else {
            store.setPinned(videoId, false)
        }
        if (!store.isPinned(videoId) &&
            coverUrl.isNotBlank() &&
            !store.isCoverUrlStillPinned(coverUrl, excludeVideoId = videoId)
        ) {
            OfflineCoverStore.deleteCover(appContext, coverUrl)
        }
        true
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
                    .setUri(Uri.parse("cache://segment"))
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
        upstreamFactory: DefaultHttpDataSource.Factory,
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
            manifestLookup = { uri -> store.findOfflineManifestByPlaylistUri(uri) }
        )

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
            val mergedMeta = entry.videoMeta.copy(
                title = entry.videoMeta.title.ifBlank { fallbackMeta.title },
                code = entry.videoMeta.code.ifBlank { fallbackMeta.code },
                coverUrl = entry.videoMeta.coverUrl.ifBlank { fallbackMeta.coverUrl }
            )
            store.saveManifest(mergedMeta, entry.snapshot)
        }
        for (chunk in drained.chunks) {
            val baseMeta = chunk.videoMeta ?: fallbackMeta.copy(episodeIndex = chunk.episodeIndex)
            val mergedChunk = chunk.copy(
                videoMeta = baseMeta.copy(
                    title = baseMeta.title.ifBlank { fallbackMeta.title },
                    code = baseMeta.code.ifBlank { fallbackMeta.code },
                    coverUrl = baseMeta.coverUrl.ifBlank { fallbackMeta.coverUrl }
                )
            )
            writeChunkToAutoCache(appContext, mergedChunk)
        }
        if (store.getManifest(videoId, fallbackMeta.episodeIndex) == null) {
            backfillMissingManifestsFromCache(auto, offline, store, targetVideoId = videoId)
        }
    }

    internal fun writeChunkToAutoCache(appContext: Context, chunk: StagedMediaChunk) {
        val auto = get(appContext)
        val store = getIndexStore(appContext)
        val meta = chunk.videoMeta ?: store.getMeta(chunk.videoId)?.copy(episodeIndex = chunk.episodeIndex)
        val keyFactory = buildVideoKeyFactory(meta, store)
        val uri = Uri.parse(chunk.uriString)
        val writeSource = CacheDataSource.Factory()
            .setCache(auto)
            .setCacheKeyFactory(keyFactory)
            .setCacheWriteDataSinkFactory(
                CountingCacheDataSinkFactory(auto) { bytes ->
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
        val rootUri = Uri.parse(url)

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
            totalDurationMs = totalDurationMs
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
        val diskUnlocked = isVideoDiskCacheUnlocked(appContext, meta.videoId)
        try {
            val resolved = if (diskUnlocked) {
                loadCachedResolvedManifest(store, meta)
                    ?: resolveAndSnapshotManifest(appContext, url, headers, meta)
            } else {
                loadStagedResolvedManifest(meta)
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
                if (isVideoDiskCacheUnlocked(appContext, meta.videoId)) {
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
        val uri = Uri.parse(snapshot.mediaPlaylistUri)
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
                val playlistUri = Uri.parse(playlistKey)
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
                val durationsMs = parsed.segments.map { (it.durationUs.coerceAtLeast(0L)) / 1_000L }
                store.saveManifest(
                    meta = baseMeta.copy(episodeIndex = epIdx),
                    manifest = MediaManifestSnapshot(
                        episodeIndex = epIdx,
                        mediaPlaylistUri = playlistKey,
                        mediaPlaylistRaw = text,
                        baseUri = parsed.baseUri,
                        segmentKeys = matchedKeys,
                        segmentDurationsMs = durationsMs,
                        totalDurationMs = durationsMs.sum()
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

    internal fun stageOrCommitCapturedChunk(appContext: Context, chunk: StagedMediaChunk) {
        if (chunk.videoId.isBlank() || isVideoDiskCacheUnlocked(appContext, chunk.videoId)) {
            CoroutineScope(Dispatchers.IO).launch {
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
            .setUri(Uri.parse(key))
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
    val segmentDurationsMs: List<Long> = emptyList()
) {
    val coveragePercent: Int
        get() = if (totalSegments <= 0) 0 else (cachedSegments * 100 / totalSegments).coerceIn(0, 100)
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

@androidx.annotation.OptIn(UnstableApi::class)
private object FailingDataSourceFactory : DataSource.Factory {
    override fun createDataSource(): DataSource = object : BaseDataSource(/* isNetwork = */ false) {
        override fun open(dataSpec: DataSpec): Long {
            throw IOException("Cache-only read miss")
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = C.RESULT_END_OF_INPUT
        override fun getUri(): Uri? = null
        override fun close() = Unit
    }
}

/**
 * 动态分流数据源工厂：
 * - 当影片尚未跨过「真实观看时长阈值」时，优先读内存临时池，未命中则走上游并暂存进内存临时池，
 *   绝不向 `exo-media` 或索引文件写入任何数据；
 * - 一旦达到阈值解锁，后续请求切换为标准可写 `exo-media` CacheDataSource。
 */
@androidx.annotation.OptIn(UnstableApi::class)
private class DynamicAutoOrStagingDataSourceFactory(
    private val appContext: Context,
    private val videoMeta: MediaCacheVideoMeta?,
    private val auto: SimpleCache,
    private val pureKeyFactory: CacheKeyFactory,
    private val autoWriteFactory: DataSource.Factory,
    private val autoReadOnlyFactory: DataSource.Factory,
    private val networkFallbackFactory: DataSource.Factory
) : DataSource.Factory {

    override fun createDataSource(): DataSource = DynamicAutoOrStagingDataSource(
        appContext = appContext,
        videoMeta = videoMeta,
        auto = auto,
        pureKeyFactory = pureKeyFactory,
        autoWrite = autoWriteFactory.createDataSource(),
        autoReadOnly = autoReadOnlyFactory.createDataSource(),
        networkFallback = networkFallbackFactory.createDataSource()
    )
}

@androidx.annotation.OptIn(UnstableApi::class)
private class DynamicAutoOrStagingDataSource(
    private val appContext: Context,
    private val videoMeta: MediaCacheVideoMeta?,
    private val auto: SimpleCache,
    private val pureKeyFactory: CacheKeyFactory,
    private val autoWrite: DataSource,
    private val autoReadOnly: DataSource,
    private val networkFallback: DataSource
) : DataSource {

    private var activeDelegate: DataSource? = null
    private var capturingToMemory = false
    private var captureKey: String = ""
    private var captureDataSpec: DataSpec? = null
    private var captureBuffer: ByteArrayOutputStream? = null
    private var captureBytesRead = 0L
    private var captureSawEof = false
    private var captureHadError = false
    private var captureOverflowed = false

    private var memoryBytes: ByteArray? = null
    private var memoryOffset = 0
    private var memoryUri: Uri? = null

    override fun addTransferListener(transferListener: TransferListener) {
        autoWrite.addTransferListener(transferListener)
        autoReadOnly.addTransferListener(transferListener)
        networkFallback.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        resetState()
        val videoId = videoMeta?.videoId.orEmpty()
        if (MediaCache.isVideoDiskCacheUnlocked(appContext, videoId)) {
            activeDelegate = autoWrite
            return autoWrite.open(dataSpec)
        }

        val key = pureKeyFactory.buildCacheKey(dataSpec)
        val staged = MediaCache.readMemoryStagedSlice(key, dataSpec.position, dataSpec.length)
        if (staged != null) {
            memoryUri = Uri.parse(staged.first)
            memoryBytes = staged.second
            memoryOffset = 0
            return staged.second.size.toLong()
        }

        val probeLength = if (dataSpec.length > 0L) dataSpec.length else 1L
        if (auto.isCached(key, dataSpec.position, probeLength)) {
            activeDelegate = autoReadOnly
            return autoReadOnly.open(dataSpec)
        }

        activeDelegate = networkFallback
        capturingToMemory = true
        captureKey = key
        captureDataSpec = dataSpec
        captureBuffer = ByteArrayOutputStream()
        return try {
            networkFallback.open(dataSpec)
        } catch (t: Throwable) {
            captureHadError = true
            throw t
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val mem = memoryBytes
        if (mem != null) {
            val remaining = mem.size - memoryOffset
            if (remaining <= 0) return C.RESULT_END_OF_INPUT
            val toCopy = minOf(length, remaining)
            System.arraycopy(mem, memoryOffset, buffer, offset, toCopy)
            memoryOffset += toCopy
            return toCopy
        }

        val delegate = activeDelegate ?: return C.RESULT_END_OF_INPUT
        return try {
            val n = delegate.read(buffer, offset, length)
            if (capturingToMemory) {
                if (n == C.RESULT_END_OF_INPUT) {
                    captureSawEof = true
                } else if (n > 0) {
                    captureBytesRead += n.toLong()
                    val buf = captureBuffer
                    if (buf != null && !captureOverflowed) {
                        if (buf.size().toLong() + n.toLong() <= DEFAULT_MEMORY_STAGING_MAX_ENTRY_BYTES) {
                            buf.write(buffer, offset, n)
                        } else {
                            captureOverflowed = true
                        }
                    }
                }
            }
            n
        } catch (t: Throwable) {
            if (capturingToMemory) captureHadError = true
            throw t
        }
    }

    override fun getUri(): Uri? = activeDelegate?.uri ?: memoryUri

    override fun close() {
        val delegate = activeDelegate
        val resolvedUri = delegate?.uri
        try {
            delegate?.close()
        } finally {
            if (capturingToMemory) {
                val spec = captureDataSpec
                val buf = captureBuffer
                val expected = spec?.length ?: C.LENGTH_UNSET.toLong()
                val complete = !captureHadError &&
                    !captureOverflowed &&
                    spec != null &&
                    buf != null &&
                    buf.size() > 0 &&
                    (captureSawEof || (expected > 0L && captureBytesRead >= expected))
                if (complete) {
                    val bytes = buf.toByteArray()
                    val chunk = StagedMediaChunk(
                        videoId = videoMeta?.videoId.orEmpty(),
                        episodeIndex = videoMeta?.episodeIndex ?: 0,
                        cacheKey = captureKey,
                        uriString = resolvedUri?.toString() ?: spec.uri.toString(),
                        position = spec.position,
                        length = spec.length,
                        bytes = bytes,
                        videoMeta = videoMeta
                    )
                    MediaCache.stageOrCommitCapturedChunk(appContext, chunk)
                }
            }
            resetState()
        }
    }

    private fun resetState() {
        activeDelegate = null
        capturingToMemory = false
        captureKey = ""
        captureDataSpec = null
        captureBuffer = null
        captureBytesRead = 0L
        captureSawEof = false
        captureHadError = false
        captureOverflowed = false
        memoryBytes = null
        memoryOffset = 0
        memoryUri = null
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
private class InMemoryChunkDataSourceFactory(
    private val bytes: ByteArray,
    private val uri: Uri,
    private val basePosition: Long = 0L
) : DataSource.Factory {
    override fun createDataSource(): DataSource = object : BaseDataSource(/* isNetwork = */ false) {
        private var offset = 0
        private var opened = false

        override fun open(dataSpec: DataSpec): Long {
            val rel = (dataSpec.position - basePosition).toInt()
            if (rel < 0 || rel > bytes.size) {
                throw IOException("Out of range staged slice: pos=${dataSpec.position}, base=$basePosition")
            }
            offset = rel
            opened = true
            transferInitializing(dataSpec)
            transferStarted(dataSpec)
            val available = bytes.size - offset
            return if (dataSpec.length > 0L) minOf(available.toLong(), dataSpec.length) else available.toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val remaining = bytes.size - this.offset
            if (remaining <= 0) return C.RESULT_END_OF_INPUT
            val toCopy = minOf(length, remaining)
            System.arraycopy(bytes, this.offset, buffer, offset, toCopy)
            this.offset += toCopy
            bytesTransferred(toCopy)
            return toCopy
        }

        override fun getUri(): Uri = uri

        override fun close() {
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }
}

/**
 * 离线清单兜底数据源：优先走上游 HTTP；当网络不可达/请求失败且本地存有该播放列表的离线快照时，
 * 直接返回本地 `.m3u8` 内容，使已离线或锁定片段在飞行模式下也能直接起播。
 */
@androidx.annotation.OptIn(UnstableApi::class)
private class OfflineManifestFallbackDataSourceFactory(
    private val upstreamFactory: DataSource.Factory,
    private val manifestLookup: (String) -> MediaManifestSnapshot?
) : DataSource.Factory {

    override fun createDataSource(): DataSource = OfflineManifestFallbackDataSource(
        upstream = upstreamFactory.createDataSource(),
        manifestLookup = manifestLookup
    )
}

@androidx.annotation.OptIn(UnstableApi::class)
private class OfflineManifestFallbackDataSource(
    private val upstream: DataSource,
    private val manifestLookup: (String) -> MediaManifestSnapshot?
) : BaseDataSource(/* isNetwork = */ true) {

    private var activeUpstream = false
    private var localBytes: ByteArray? = null
    private var localOffset = 0
    private var openedUri: Uri? = null

    override fun open(dataSpec: DataSpec): Long {
        openedUri = dataSpec.uri
        return try {
            val len = upstream.open(dataSpec)
            activeUpstream = true
            len
        } catch (ioe: IOException) {
            val snapshot = manifestLookup(dataSpec.uri.toString()) ?: throw ioe
            val bytes = snapshot.mediaPlaylistRaw.toByteArray(Charsets.UTF_8)
            val start = dataSpec.position.toInt().coerceIn(0, bytes.size)
            localBytes = bytes
            localOffset = start
            activeUpstream = false
            transferInitializing(dataSpec)
            transferStarted(dataSpec)
            (bytes.size - start).toLong()
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (activeUpstream) return upstream.read(buffer, offset, length)
        val bytes = localBytes ?: return C.RESULT_END_OF_INPUT
        val remaining = bytes.size - localOffset
        if (remaining <= 0) return C.RESULT_END_OF_INPUT
        val toCopy = minOf(length, remaining)
        System.arraycopy(bytes, localOffset, buffer, offset, toCopy)
        localOffset += toCopy
        bytesTransferred(toCopy)
        return toCopy
    }

    override fun getUri(): Uri? = if (activeUpstream) upstream.uri else openedUri

    override fun close() {
        if (activeUpstream) {
            activeUpstream = false
            upstream.close()
        } else if (localBytes != null) {
            localBytes = null
            transferEnded()
        }
        openedUri = null
    }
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

/**
 * 离线视频封面持久化仓库（`filesDir/offline-covers`）：
 * 锁定或手动离线缓存影片时把封面图保存独立副本（优先零流量从 Coil 磁盘缓存拷贝，
 * 未命中再经 HTTP 拉取），即使自动图片缓存被清理或淘汰，断网状态下封面依然可正常展示。
 */
object OfflineCoverStore {

    internal const val DIR_NAME = "offline-covers"

    fun existingCoverFile(context: Context, coverUrl: String): File? {
        if (coverUrl.isBlank()) return null
        val file = coverFileForUrl(context.applicationContext, coverUrl)
        return file.takeIf { it.isFile && it.length() > 0L }
    }

    @OptIn(ExperimentalCoilApi::class)
    fun ensureCached(context: Context, coverUrl: String): Boolean {
        if (coverUrl.isBlank()) return false
        val appContext = context.applicationContext
        val target = coverFileForUrl(appContext, coverUrl)
        if (target.isFile && target.length() > 0L) return true
        target.parentFile?.mkdirs()

        val copiedFromCoil = runCatching {
            appContext.imageLoader.diskCache?.openSnapshot(coverUrl)?.use { snapshot ->
                val src = snapshot.data.toFile()
                if (!src.isFile || src.length() <= 0L) return@use false
                writeAtomically(target) { out ->
                    src.inputStream().use { input -> input.copyTo(out) }
                }
            } ?: false
        }.getOrDefault(false)
        if (copiedFromCoil) return true

        return runCatching {
            val request = Request.Builder().url(coverUrl).get().build()
            HttpClient.client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use false
                writeAtomically(target) { out ->
                    response.body.byteStream().use { input -> input.copyTo(out) }
                }
            }
        }.getOrDefault(false)
    }

    fun deleteCover(context: Context, coverUrl: String) {
        if (coverUrl.isBlank()) return
        runCatching {
            coverFileForUrl(context.applicationContext, coverUrl).delete()
        }
    }

    private inline fun writeAtomically(target: File, writer: (java.io.OutputStream) -> Unit): Boolean {
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.outputStream().use(writer)
        if (temp.length() <= 0L) {
            temp.delete()
            return false
        }
        if (target.exists()) target.delete()
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
        return true
    }

    private fun coverFileForUrl(context: Context, coverUrl: String): File {
        val dir = File(context.filesDir, DIR_NAME)
        val digest = MessageDigest.getInstance("SHA-256").digest(coverUrl.toByteArray(Charsets.UTF_8))
        val name = digest.joinToString("") { "%02x".format(it) }
        return File(dir, "$name.img")
    }
}
