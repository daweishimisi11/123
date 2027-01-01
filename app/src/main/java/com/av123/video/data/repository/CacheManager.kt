package com.av123.video.data.repository

import android.content.Context
import androidx.media3.common.util.UnstableApi
import coil.imageLoader
import com.av123.video.VideoHubApp
import com.av123.video.data.db.ActressAvatarNegativeDao
import com.av123.video.data.db.PeerVideoHintDao
import com.av123.video.data.model.Video
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.model.WatchRecord
import com.av123.video.data.playback.CachedVideoMedia
import com.av123.video.data.playback.MediaCache
import com.av123.video.data.playback.MediaStorageKeys
import com.av123.video.data.playback.MP4_RANGE_CACHE_DIR_NAME
import com.av123.video.data.playback.Mp4DownloadManager
import com.av123.video.data.playback.Mp4RangeCache
import com.av123.video.data.prefs.BYTES_PER_MB
import com.av123.video.data.prefs.DEFAULT_IMAGE_CACHE_BYTES
import com.av123.video.data.prefs.DEFAULT_MEDIA_CACHE_BYTES
import com.av123.video.data.prefs.DEFAULT_PAGE_CACHE_ENTRIES
import com.av123.video.data.prefs.MAX_IMAGE_CACHE_MB
import com.av123.video.data.prefs.MIN_IMAGE_CACHE_MB
import com.av123.video.data.prefs.clampMediaCacheLimitBytes
import com.av123.video.data.prefs.clampPageCacheMaxEntries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** 可单独查看/清理的存储分区；DOWNLOADS 是手动下载专属入口，不参与一键清理 */
enum class CacheKind {
    MEDIA, MP4_RANGE, IMAGE, PAGE, OTHER, DOWNLOADS;

    companion object {
        /** 参与一键清理与占用环的自动缓存分区（手动下载永不在此列） */
        val clearableKinds: List<CacheKind> = listOf(MEDIA, MP4_RANGE, IMAGE, PAGE, OTHER)
    }
}

data class CacheClearResult(val mediaCacheCleared: Boolean)

data class CompletedCacheClearResult(
    val clearedCount: Int,
    val freedBytes: Long
)

/** 分类自动缓存上限配置（不含独立离线/锁定池与网页临时文件） */
data class CategoryCacheLimits(
    val mediaLimitBytes: Long = DEFAULT_MEDIA_CACHE_BYTES,
    val mp4RangeLimitBytes: Long = DEFAULT_MEDIA_CACHE_BYTES,
    val imageLimitBytes: Long = DEFAULT_IMAGE_CACHE_BYTES,
    val pageMaxEntries: Int = DEFAULT_PAGE_CACHE_ENTRIES
)

data class MediaLimitApply(
    val capBytes: Long,
    val deferred: Boolean,
    val trimmedBytes: Long
)

data class ImageLimitApply(
    val capBytes: Long,
    val trimmedBytes: Long
)

data class PageLimitApply(
    val maxEntries: Int,
    val evictedCount: Int
)

/** 分类预算应用结果 */
data class CacheBudgetApply(
    val mediaCapBytes: Long,
    val imageCapBytes: Long,
    val pageMaxEntries: Int,
    val mediaDeferred: Boolean,
    val trimmedMediaBytes: Long = 0L,
    val trimmedImageBytes: Long = 0L,
    val evictedPageEntries: Int = 0
)

/** 诊断页缓存占用明细（图片 / ExoPlayer 分片 / 页面 JSON） */
data class CacheUsage(
    val imageBytes: Long,
    val mediaBytes: Long,
    val pageBytes: Long
) {
    val totalBytes: Long get() = imageBytes + mediaBytes + pageBytes
}

/**
 * 存储空间页的四类自动缓存占用快照 + 独立离线/锁定缓存占用（不计入自动缓存上限）。
 * [otherBytes] 是 cacheDir 里除图片、媒体之外的网页缓存与临时文件（保留锁文件）。
 */
data class CacheBreakdown(
    val mediaBytes: Long,
    val mediaCount: Int,
    val imageBytes: Long,
    val imageCount: Int,
    val pageStats: PageCacheStats,
    val webViewBytes: Long,
    val tempBytes: Long,
    val mediaClearable: Boolean,
    val offlineBytes: Long = 0L,
    val offlineCount: Int = 0,
    /** 手动下载占用：独立统计，不计入 [totalBytes]，不受自动缓存上限裁剪 */
    val manualDownloadBytes: Long = 0L,
    val manualDownloadCount: Int = 0,
    /** 在线 MP4 字节块 Range 缓存池占用（独立配额，与 `exo-media` 及 `offline-mp4` 隔离） */
    val mp4RangeBytes: Long = 0L,
    val mp4RangeSpanCount: Int = 0,
    val mp4RangeEntryCount: Int = 0,
    val mp4RangeClearable: Boolean = true
) {
    val pageBytes: Long get() = pageStats.totalBytes
    val otherBytes: Long get() = webViewBytes + tempBytes
    val totalBytes: Long get() = mediaBytes + mp4RangeBytes + imageBytes + pageBytes + otherBytes

    fun bytesOf(kind: CacheKind): Long = when (kind) {
        CacheKind.MEDIA -> mediaBytes
        CacheKind.MP4_RANGE -> mp4RangeBytes
        CacheKind.IMAGE -> imageBytes
        CacheKind.PAGE -> pageBytes
        CacheKind.OTHER -> otherBytes
        CacheKind.DOWNLOADS -> manualDownloadBytes
    }

    fun countOf(kind: CacheKind): Int = when (kind) {
        CacheKind.MEDIA -> mediaCount
        CacheKind.MP4_RANGE -> mp4RangeSpanCount
        CacheKind.IMAGE -> imageCount
        CacheKind.PAGE -> pageStats.feedCount + pageStats.listCount + pageStats.detailCount
        CacheKind.OTHER -> 0
        CacheKind.DOWNLOADS -> manualDownloadCount
    }

    fun clearableOf(kind: CacheKind): Boolean = when (kind) {
        CacheKind.DOWNLOADS -> false
        CacheKind.MEDIA -> mediaClearable
        CacheKind.MP4_RANGE -> mp4RangeClearable
        else -> true
    }
}

/**
 * 设置页缓存管理：统计图片、媒体分片、页面缓存与网页临时文件，并提供按类清理。
 * 媒体缓存由 SimpleCache 持有，播放中（含画中画）不能释放，清理时跳过。
 */
class CacheManager(
    private val context: Context,
    private val pageCacheStore: PageCacheStore,
    private val imageLimitSyncer: ((Long) -> Unit)? = null,
    private val peerVideoHintDao: PeerVideoHintDao? = null,
    private val actressAvatarNegativeDao: ActressAvatarNegativeDao? = null,
    private val mp4DownloadManagerProvider: (() -> Mp4DownloadManager)? = null
) {
    @androidx.annotation.OptIn(UnstableApi::class)
    suspend fun breakdown(): CacheBreakdown = withContext(Dispatchers.IO) {
        val cacheRoot = context.cacheDir
        var imageBytes = 0L
        var imageCount = 0
        var mediaBytes = 0L
        var mediaCount = 0
        var mp4RangeBytes = 0L
        var mp4RangeSpanCount = 0
        var webViewBytes = 0L
        var tempBytes = 0L

        // 单次遍历 cacheRoot、按顶层目录归类到五桶，替代旧实现「image/media/webView 各扫一遍、
        // 再为 temp 把整个根目录扫一遍」的重复扫盘；applyCategoryLimits 冷启动最多调用 1 次。
        runCatching {
            cacheRoot.listFiles()?.forEach { top ->
                val files = top.walkTopDown().filter { it.isFile }
                when {
                    top.name == IMAGE_CACHE_DIR -> files.forEach {
                        imageBytes += it.length()
                        // Coil 的 DiskCache 目录里还有一个 journal 文件，不算缓存图片
                        if (!it.name.startsWith("journal")) imageCount++
                    }

                    top.name == MEDIA_CACHE_DIR -> files.forEach {
                        mediaBytes += it.length()
                        if (it.name.endsWith(".exo")) mediaCount++
                    }

                    top.name == MP4_RANGE_CACHE_DIR_NAME -> files.forEach {
                        mp4RangeBytes += it.length()
                        if (it.name.endsWith(".blk")) mp4RangeSpanCount++
                    }

                    top.name == WEBVIEW_CACHE_DIR -> files.forEach {
                        webViewBytes += it.length()
                    }

                    else -> files.forEach {
                        tempBytes += it.length()
                    }
                }
            }
        }
        // 仅留空索引 JSON（0 个 .blk 字节块）时按 0 B 展示，避免出现「0 个字节块 · <0.1% / 32 B」
        if (mp4RangeSpanCount == 0) mp4RangeBytes = 0L
        val mp4RangeEntryCount = runCatching {
            if (mp4RangeBytes > 0L) Mp4RangeCache.stats(context).entryCount else 0
        }.getOrDefault(0)

        var offlineBytes = 0L
        var offlineCount = 0
        runCatching {
            val offlineDir = File(context.filesDir, OFFLINE_CACHE_DIR)
            if (offlineDir.exists()) {
                offlineDir.walkTopDown().filter { it.isFile }.forEach {
                    offlineBytes += it.length()
                    if (it.name.endsWith(".exo")) offlineCount++
                }
            }
            val offlineCoverDir = File(context.filesDir, OFFLINE_COVER_DIR)
            if (offlineCoverDir.exists()) {
                offlineCoverDir.walkTopDown().filter { it.isFile }.forEach {
                    offlineBytes += it.length()
                }
            }
        }

        // 手动下载按条目归属统计，与 offlineBytes（离线+锁定总量）严格分开且不计入 totalBytes
        val (hlsManualBytes, hlsManualCount) = runCatching {
            MediaCache.manualDownloadUsage(context)
        }.getOrDefault(0L to 0)
        val (mp4ManualBytes, mp4ManualCount) = runCatching {
            mp4DownloadManagerProvider?.invoke()?.completedUsage() ?: (0L to 0)
        }.getOrDefault(0L to 0)
        val manualDownloadBytes = hlsManualBytes + mp4ManualBytes
        val manualDownloadCount = hlsManualCount + mp4ManualCount
        CacheBreakdown(
            mediaBytes = mediaBytes,
            mediaCount = mediaCount,
            imageBytes = imageBytes,
            imageCount = imageCount,
            pageStats = pageCacheStore.stats(),
            webViewBytes = webViewBytes,
            tempBytes = tempBytes,
            mediaClearable = !MediaCache.isPlaybackActive,
            offlineBytes = offlineBytes,
            offlineCount = offlineCount,
            manualDownloadBytes = manualDownloadBytes,
            manualDownloadCount = manualDownloadCount,
            mp4RangeBytes = mp4RangeBytes,
            mp4RangeSpanCount = mp4RangeSpanCount,
            mp4RangeEntryCount = mp4RangeEntryCount,
            mp4RangeClearable = !Mp4RangeCache.isPlaybackActive
        )
    }

    suspend fun usage(): CacheUsage = withContext(Dispatchers.IO) {
        val breakdown = breakdown()
        CacheUsage(
            imageBytes = breakdown.imageBytes,
            mediaBytes = breakdown.mediaBytes,
            pageBytes = breakdown.pageBytes
        )
    }

    suspend fun sizeBytes(): Long = breakdown().totalBytes

    /** 只清理 [kinds] 指定的分区；媒体分区在播放中会被跳过并返回 false */
    @androidx.annotation.OptIn(UnstableApi::class)
    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    suspend fun clear(kinds: Set<CacheKind>): CacheClearResult = withContext(Dispatchers.IO) {
        val route = resolveCacheClearRoute(kinds)
        if (route.clearImage) {
            runCatching { context.imageLoader.diskCache?.clear() }
        }
        if (route.clearPage) {
            clearPagePartition(
                pageCacheStore = pageCacheStore,
                onClearPageHints = if (route.clearPeerVideoHints) {
                    { peerVideoHintDao?.clear() }
                } else {
                    null
                },
                onClearActressAvatarNegatives = if (route.clearActressAvatarNegatives) {
                    { actressAvatarNegativeDao?.clear() }
                } else {
                    null
                }
            )
        }
        val mediaCleared = if (route.clearMedia) {
            MediaCache.tryClear(context)
        } else {
            true
        }
        val mp4RangeCleared = if (route.clearMp4Range) {
            Mp4RangeCache.tryClear(context)
        } else {
            true
        }
        if (route.clearOther) {
            clearOtherFiles()
        }
        CacheClearResult(mediaCacheCleared = mediaCleared && mp4RangeCleared)
    }

    suspend fun clear(): CacheClearResult = clear(CacheKind.clearableKinds.toSet())

    /** 按影片汇总当前磁盘上的流媒体分片（已排除 kind=download 的手动下载） */
    @androidx.annotation.OptIn(UnstableApi::class)
    suspend fun mediaVideos(): List<CachedVideoMedia> = withContext(Dispatchers.IO) {
        MediaCache.listCachedVideos(context)
    }

    /** 手动下载专属列表，供存储页「手动下载」与下载页「已离线」入口使用（合并 HLS 与 MP4 整片下载） */
    @androidx.annotation.OptIn(UnstableApi::class)
    suspend fun manualDownloadVideos(): List<CachedVideoMedia> = withContext(Dispatchers.IO) {
        val hls = MediaCache.listManualDownloads(context)
        val mp4 = runCatching {
            mp4DownloadManagerProvider?.invoke()?.listCompletedAsCachedMedia().orEmpty()
        }.getOrDefault(emptyList())
        (hls + mp4).sortedByDescending { it.lastCachedAt }
    }

    /**
     * 清理指定影片或选集：先判 kind，下载条目走专属删除（连离线池一起清），
     * 普通缓存只清自动池，绝不误删用户手动下载。播放中则跳过并返回 false。
     */
    @androidx.annotation.OptIn(UnstableApi::class)
    suspend fun clearMediaVideo(videoId: String, episodeIndex: Int? = null): Boolean =
        withContext(Dispatchers.IO) {
            val mp4Manager = mp4DownloadManagerProvider?.invoke()
            if (mp4Manager != null && mp4Manager.hasEntry(videoId, episodeIndex)) {
                return@withContext mp4Manager.deleteDownload(videoId, episodeIndex)
            }
            val isDownload = MediaCache.isManualDownload(context, videoId, episodeIndex)
            val isPinned = if (episodeIndex != null && videoId.isNotBlank()) {
                MediaCache.isEpisodePinned(context, videoId, episodeIndex)
            } else {
                MediaCache.isVideoPinned(context, videoId)
            }
            when (resolveMediaClearAction(isManualDownload = isDownload, isPinned = isPinned)) {
                MediaClearAction.DELETE_DOWNLOAD -> {
                    if (episodeIndex != null && videoId.isNotBlank()) {
                        MediaCache.deleteManualDownload(context, videoId, episodeIndex)
                    } else {
                        MediaCache.deleteManualDownload(context, videoId)
                    }
                }

                MediaClearAction.DELETE_PINNED_OFFLINE -> {
                    // 钉住/离线保护内容位于 offline-media，仅清自动池会返回“成功”却什么都没删
                    if (episodeIndex != null && videoId.isNotBlank()) {
                        MediaCache.clearVideoEpisode(context, videoId, episodeIndex)
                    } else {
                        MediaCache.clearVideo(context, videoId)
                    }
                }

                MediaClearAction.CLEAR_AUTO -> {
                    if (episodeIndex != null && videoId.isNotBlank()) {
                        MediaCache.clearAutoCacheForEpisode(context, videoId, episodeIndex)
                    } else {
                        MediaCache.clearAutoCacheForVideo(context, videoId)
                    }
                }
            }
        }

    /** 清理未锁定的自动缓存分片与内存暂存（保留已锁定/手动离线缓存）；播放中则跳过 */
    @androidx.annotation.OptIn(UnstableApi::class)
    suspend fun clearUnlockedMediaVideo(videoId: String): Boolean = withContext(Dispatchers.IO) {
        MediaCache.clearUnlockedAutoVideo(context, videoId)
    }

    val activePlaybackRevision: StateFlow<Long>
        @androidx.annotation.OptIn(UnstableApi::class)
        get() = MediaCache.activePlaybackRevision

    @androidx.annotation.OptIn(UnstableApi::class)
    fun isMediaVideoActive(videoId: String): Boolean = MediaCache.isVideoPlaybackActive(videoId)

    @androidx.annotation.OptIn(UnstableApi::class)
    suspend fun pinMediaVideo(
        videoId: String,
        video: Video? = null,
        episodeIndex: Int? = null
    ): Boolean = withContext(Dispatchers.IO) {
        MediaCache.pinVideo(context, videoId, video, episodeIndex)
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    suspend fun unpinMediaVideo(videoId: String, episodeIndex: Int? = null): Boolean =
        withContext(Dispatchers.IO) {
            MediaCache.unpinVideo(context, videoId, episodeIndex)
        }

    /** 清理已看完（剩余时长不足 [COMPLETED_CLEAR_REMAINING_THRESHOLD_MS]）且未锁定的自动缓存分集 */
    @androidx.annotation.OptIn(UnstableApi::class)
    suspend fun clearCompletedMediaVideos(records: List<WatchRecord>): CompletedCacheClearResult =
        withContext(Dispatchers.IO) {
            val items = MediaCache.listCachedVideos(context)
            val targets = selectCompletedClearableVideos(
                items = items,
                records = records,
                isVideoActive = { MediaCache.isVideoPlaybackActive(it) }
            )
            var cleared = 0
            var freed = 0L
            for (item in targets) {
                if (MediaCache.clearAutoCacheForEpisode(context, item.videoId, item.episodeIndex)) {
                    cleared++
                    freed += item.bytes
                }
            }
            CompletedCacheClearResult(clearedCount = cleared, freedBytes = freed)
        }

    /**
     * 更新媒体分片自动缓存上限并立即触发裁剪（播放中则推迟至播放结束后生效）；
     * 独立离线/锁定池（`offline-media`）不受影响。
     */
    @androidx.annotation.OptIn(UnstableApi::class)
    suspend fun applyMediaLimit(limitBytes: Long): MediaLimitApply = withContext(Dispatchers.IO) {
        val safeLimit = clampMediaCacheLimitBytes(limitBytes)
        MediaCache.setMaxBytes(safeLimit)
        val deferred = MediaCache.isPlaybackActive
        val trimmed = if (!deferred) {
            runCatching { MediaCache.trimAutoCacheIfNeeded(context) }.getOrDefault(0L)
        } else {
            0L
        }
        MediaLimitApply(
            capBytes = safeLimit,
            deferred = deferred,
            trimmedBytes = trimmed
        )
    }

    /**
     * 更新图片缓存（Coil DiskCache）上限并立即同步运行期配置与执行磁盘 LRU 裁剪；
     * 离线封面池（`offline-covers`）独立存储，不受此上限约束。
     */
    suspend fun applyImageLimit(limitBytes: Long): ImageLimitApply = withContext(Dispatchers.IO) {
        val safeLimit = limitBytes.coerceIn(
            MIN_IMAGE_CACHE_MB * BYTES_PER_MB,
            MAX_IMAGE_CACHE_MB * BYTES_PER_MB
        )
        val imageDir = File(context.cacheDir, IMAGE_CACHE_DIR)
        val beforeBytes = directoryBytes(imageDir)
        runCatching {
            val syncer = imageLimitSyncer
            if (syncer != null) {
                syncer.invoke(safeLimit)
            } else {
                VideoHubApp.syncImageCacheLimit(context, safeLimit)
            }
        }
        val afterBytes = directoryBytes(imageDir)
        ImageLimitApply(
            capBytes = safeLimit,
            trimmedBytes = (beforeBytes - afterBytes).coerceAtLeast(0L)
        )
    }

    /**
     * 更新页面缓存保留条数上限，并立即按最近写入时间淘汰超限旧记录（覆盖首页/列表/详情 JSON）。
     */
    suspend fun applyPageLimit(maxEntries: Int): PageLimitApply = withContext(Dispatchers.IO) {
        applyPageLimitOnStore(pageCacheStore, maxEntries)
    }

    /**
     * 更新在线 MP4 字节块 Range 缓存上限并立即按块级 LRU 裁剪（播放中则推迟至释放后生效）；
     * 不影响 `exo-media` 与 `filesDir/offline-mp4`。
     */
    @androidx.annotation.OptIn(UnstableApi::class)
    suspend fun applyMp4RangeLimit(limitBytes: Long): MediaLimitApply = withContext(Dispatchers.IO) {
        val safeLimit = clampMediaCacheLimitBytes(limitBytes)
        Mp4RangeCache.setMaxBytes(safeLimit)
        val deferred = Mp4RangeCache.isPlaybackActive
        val trimmed = if (!deferred) {
            runCatching { Mp4RangeCache.trimIfNeeded(context) }.getOrDefault(0L)
        } else {
            0L
        }
        MediaLimitApply(
            capBytes = safeLimit,
            deferred = deferred,
            trimmedBytes = trimmed
        )
    }

    /**
     * 按四类独立上限（HLS 媒体分片容量 / 在线 MP4 Range 缓存容量 / 图片缓存容量 / 页面缓存条数）下发并裁剪自动缓存；
     * 网页与临时文件不做自动上限裁剪，离线/锁定缓存池（`offline-media`、`offline-covers`、`offline-mp4`）完全隔离。
     */
    suspend fun applyCategoryLimits(
        limits: CategoryCacheLimits = CategoryCacheLimits()
    ): CacheBudgetApply = withContext(Dispatchers.IO) {
        val mediaRes = applyMediaLimit(limits.mediaLimitBytes)
        applyMp4RangeLimit(limits.mp4RangeLimitBytes)
        val imageRes = applyImageLimit(limits.imageLimitBytes)
        val pageRes = applyPageLimit(limits.pageMaxEntries)
        CacheBudgetApply(
            mediaCapBytes = mediaRes.capBytes,
            imageCapBytes = imageRes.capBytes,
            pageMaxEntries = pageRes.maxEntries,
            mediaDeferred = mediaRes.deferred,
            trimmedMediaBytes = mediaRes.trimmedBytes,
            trimmedImageBytes = imageRes.trimmedBytes,
            evictedPageEntries = pageRes.evictedCount
        )
    }

    private fun directoryBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        return runCatching {
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }

    /** 网页缓存与临时文件：删掉 cacheDir 下除图片、媒体、MP4 在线 Range 缓存与锁文件外的内容 */
    private fun clearOtherFiles() {
        context.cacheDir.listFiles()?.forEach { child ->
            if (child.name == IMAGE_CACHE_DIR ||
                child.name == MEDIA_CACHE_DIR ||
                child.name == MP4_RANGE_CACHE_DIR_NAME
            ) return@forEach
            if (child.name.endsWith(".lck")) return@forEach
            runCatching { child.deleteRecursively() }
        }
    }

    companion object {
        private const val IMAGE_CACHE_DIR = "image-cache"
        private const val MEDIA_CACHE_DIR = "exo-media"
        private const val OFFLINE_CACHE_DIR = "offline-media"
        private const val OFFLINE_COVER_DIR = "offline-covers"
        private const val WEBVIEW_CACHE_DIR = "WebView"

        internal suspend fun applyPageLimitOnStore(
            store: PageCacheStore,
            maxEntries: Int
        ): PageLimitApply {
            val safeLimit = clampPageCacheMaxEntries(maxEntries)
            store.setMaxEntries(safeLimit)
            val evicted = store.pruneToLimit(safeLimit)
            return PageLimitApply(
                maxEntries = safeLimit,
                evictedCount = evicted
            )
        }

        /** 清理页面缓存分区：同时清空派生的对端详情提示表与创作者头像负缓存（失败静默） */
        internal suspend fun clearPagePartition(
            pageCacheStore: PageCacheStore,
            onClearPageHints: (suspend () -> Unit)? = null,
            onClearActressAvatarNegatives: (suspend () -> Unit)? = null
        ) {
            pageCacheStore.clearAll()
            if (onClearPageHints != null) {
                runCatchingCancellable { onClearPageHints() }
            }
            if (onClearActressAvatarNegatives != null) {
                runCatchingCancellable { onClearActressAvatarNegatives() }
            }
        }
    }
}

/** 按清理分区解析出的实际清理动作（纯函数，便于单测验证提示表随 PAGE 清理） */
internal data class CacheClearRoute(
    val clearImage: Boolean,
    val clearPage: Boolean,
    val clearPeerVideoHints: Boolean,
    val clearActressAvatarNegatives: Boolean,
    val clearMedia: Boolean,
    val clearMp4Range: Boolean,
    val clearOther: Boolean
)

internal fun resolveCacheClearRoute(kinds: Set<CacheKind>): CacheClearRoute = CacheClearRoute(
    clearImage = CacheKind.IMAGE in kinds,
    clearPage = CacheKind.PAGE in kinds,
    clearPeerVideoHints = CacheKind.PAGE in kinds,
    clearActressAvatarNegatives = CacheKind.PAGE in kinds,
    clearMedia = CacheKind.MEDIA in kinds,
    clearMp4Range = CacheKind.MP4_RANGE in kinds,
    clearOther = CacheKind.OTHER in kinds
)

/** 单影片/单集清理动作：手动下载、钉住离线保护与普通自动缓存必须走不同删除路径 */
internal enum class MediaClearAction {
    DELETE_DOWNLOAD,
    DELETE_PINNED_OFFLINE,
    CLEAR_AUTO
}

internal fun resolveMediaClearAction(
    isManualDownload: Boolean,
    isPinned: Boolean
): MediaClearAction = when {
    isManualDownload -> MediaClearAction.DELETE_DOWNLOAD
    isPinned -> MediaClearAction.DELETE_PINNED_OFFLINE
    else -> MediaClearAction.CLEAR_AUTO
}

/** 缓存清理视角下的「已看完」门槛：视频剩余未播时长严格小于 10 秒 */
internal const val COMPLETED_CLEAR_REMAINING_THRESHOLD_MS = 10_000L

/** 判定单条进度是否达到可清理缓存的「已看完」标准：已起播、总时长有效且剩余不足 10 秒 */
internal fun isCompletedPositionForCacheClear(positionMs: Long, durationMs: Long): Boolean {
    if (durationMs <= 0L || positionMs <= 0L) return false
    val remainingMs = (durationMs - positionMs).coerceAtLeast(0L)
    return remainingMs < COMPLETED_CLEAR_REMAINING_THRESHOLD_MS
}

/**
 * 筛选满足「该选集已看完（剩余不足 10 秒）且未锁定、未在播放中」的自动缓存条目：
 * - 优先读取媒体索引记录的分集独立进度 [CachedVideoMedia.watchedPositionMs] / [CachedVideoMedia.watchedDurationMs]；
 * - 若尚无分集进度，则仅当历史记录的 `episodeIndex` 与当前缓存条目一致时回退参考历史记录，避免多选集互串。
 */
internal fun selectCompletedClearableVideos(
    items: List<CachedVideoMedia>,
    records: List<WatchRecord>,
    isVideoActive: (String) -> Boolean = { false }
): List<CachedVideoMedia> {
    val recordById = records.associateBy { MediaStorageKeys.storageKey(it.video.siteId, it.video.id) }
    return items.filter { item ->
        if (!item.isKnownVideo || item.isPinned || item.isManualDownload ||
            item.autoBytes <= 0L || isVideoActive(item.videoId)
        ) {
            return@filter false
        }
        val (posMs, durMs) = if (item.watchedDurationMs > 0L) {
            item.watchedPositionMs to item.watchedDurationMs
        } else {
            val rec = recordById[item.videoId]
            if (rec != null && rec.episodeIndex == item.episodeIndex) {
                rec.positionMs to rec.durationMs
            } else {
                0L to 0L
            }
        }
        isCompletedPositionForCacheClear(posMs, durMs)
    }
}

/** 缓存大小的可读格式（B / KB / MB / GB） */
internal fun formatCacheSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.ROOT, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.ROOT, "%.1f MB", mb)
    return String.format(Locale.ROOT, "%.2f GB", mb / 1024.0)
}
