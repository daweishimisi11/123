package com.av123.video.data.playback

import com.av123.video.data.db.AppJson
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.VideoCodeNormalizer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.io.File

/** 索引条目的归属：流媒体分片缓存（含钉住保护） */
internal const val KIND_CACHE = "cache"

/** 索引条目的归属：手动下载（无容量上限、不参与一键清理，只能从专属入口删除） */
internal const val KIND_DOWNLOAD = "download"

/**
 * 与视频分片缓存关联的影片信息快照：
 * 用于在「存储空间 → 视频分片」按影片归类展示、显示覆盖率条并支持按视频单独清理或锁定。
 */
@Serializable
data class MediaCacheVideoMeta(
    val videoId: String,
    val episodeIndex: Int = 0,
    val title: String,
    val code: String = "",
    val coverUrl: String = ""
) {
    /** 缓存键隔离前缀：区分同一影片的不同选集，防止跨集碰撞 */
    val cacheScope: String
        get() = if (videoId.isBlank()) "" else "$videoId#$episodeIndex"
}

/** 单个分片（或可视化槽位）的本地缓存状态 */
enum class SegmentCacheState {
    UNCACHED,
    AUTO_CACHED,
    OFFLINE_PINNED
}

/** 剧集 HLS 媒体清单快照：用于覆盖率计算、时间段筛选以及免抓流无网播放 */
@Serializable
data class MediaManifestSnapshot(
    val episodeIndex: Int,
    val mediaPlaylistUri: String,
    val mediaPlaylistRaw: String,
    val baseUri: String,
    val headers: Map<String, String> = emptyMap(),
    val segmentKeys: List<String> = emptyList(),
    val segmentDurationsMs: List<Long> = emptyList(),
    val totalDurationMs: Long = 0L,
    val auxiliaryKeys: List<String> = emptyList()
)

/** 分集粒度观看进度快照，独立存于媒体索引，避免多选集切换后前集进度被覆盖 */
@Serializable
data class EpisodeWatchProgress(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAt: Long = 0L
)

/** 存储空间明细页展示的单个（影片 + 选集）已缓存占用汇总 */
data class CachedVideoMedia(
    val videoId: String,
    val episodeIndex: Int = 0,
    val episodeCount: Int = 1,
    val episodeLabel: String = "",
    val title: String,
    val code: String,
    val coverUrl: String,
    val bytes: Long,
    val autoBytes: Long,
    val offlineBytes: Long,
    val segmentCount: Int,
    val totalSegments: Int,
    val coverageFraction: Float,
    val coverageSlots: List<SegmentCacheState>,
    val isPinned: Boolean,
    val hasOfflineManifest: Boolean,
    val lastCachedAt: Long,
    val watchedPositionMs: Long = 0L,
    val watchedDurationMs: Long = 0L,
    val siteId: String = DEFAULT_SITE_ID,
    val rawVideoId: String = videoId,
    val fallbackCoverUrl: String = "",
    val isCoverResolvedFromPeer: Boolean = false,
    val isManualCover: Boolean = false,
    val kind: String = KIND_CACHE
) {
    val isKnownVideo: Boolean get() = videoId.isNotBlank()
    val isManualDownload: Boolean get() = kind == KIND_DOWNLOAD
    val cacheItemKey: String get() = if (videoId.isBlank()) "" else "$videoId#$episodeIndex"
    val isStandard123Cover: Boolean
        get() = !isManualCover &&
            (siteId.trim().ifBlank { DEFAULT_SITE_ID } != LTXJAV_SITE_ID || isCoverResolvedFromPeer)
    val coveragePercent: Int
        get() = if (totalSegments <= 0) 0 else (coverageFraction * 100f).toInt().coerceIn(0, 100)
}

/** 孤儿缓存键对账结果：可归属的键已写回索引，剩余键需要调用方从缓存中物理删除 */
data class OrphanCacheKeyReconcileResult(
    val adoptedKeys: Set<String> = emptySet(),
    val orphanKeys: Set<String> = emptySet()
)

@Serializable
private data class StoredMediaVideoEntry(
    val title: String,
    val code: String = "",
    val coverUrl: String = "",
    val updatedAt: Long = 0L,
    val pinned: Boolean = false,
    val pinnedEpisodes: Set<Int> = emptySet(),

    /**
     * 条目归属（与 [pinned] 正交）："cache" = 流媒体分片（含钉住保护），
     * "download" = 手动下载。JSON 旧文件缺字段时取默认 [KIND_CACHE]，无需 Room 迁移。
     */
    val kind: String = KIND_CACHE,

    /** 已升格为手动下载的选集；空集合表示整部影片都按 [kind] 处理 */
    val downloadedEpisodes: Set<Int> = emptySet(),
    val videoJson: String = "",
    val manifests: Map<Int, MediaManifestSnapshot> = emptyMap(),
    val episodeProgress: Map<Int, EpisodeWatchProgress> = emptyMap()
)

@Serializable
private data class MediaCacheIndexSnapshot(
    val videos: Map<String, StoredMediaVideoEntry> = emptyMap(),
    val keyToVideo: Map<String, String> = emptyMap(),
    val keyToEpisode: Map<String, Int> = emptyMap(),
    /** 历史 kind 归类只跑一次，避免每次启动重复遍历离线池 */
    val migratedKindsV1: Boolean = false
)

/**
 * 持久化 `cacheKey -> (videoId, episodeIndex)`、`videoId -> 影片元数据/清单/分集进度/离线快照` 的统一索引，
 * 自动跟随自动缓存池 (`exo-media`) 与离线保护池 (`offline-media`) 的真实存活分片淘汰过期映射。
 */
internal class MediaCacheIndexStore(
    private val indexFile: File,
    persistDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
    private val progressPersistDebounceMs: Long = RECORD_PERSIST_DEBOUNCE_MS
) {

    private val ioScope = CoroutineScope(SupervisorJob() + persistDispatcher)

    private var loaded = false
    private var indexLoadFailed = false
    private var dirty = false
    private var debounceJob: Job? = null
    private val videos = LinkedHashMap<String, StoredMediaVideoEntry>()
    private val keyToVideo = LinkedHashMap<String, String>()
    private val keyToEpisode = LinkedHashMap<String, Int>()
    /** 记录每部影片上次已归一化的原始 `(title, code, coverUrl)`，避免每个新分片 key 重复跑正则归一化 */
    private val lastRawMetaByVideo = HashMap<String, Triple<String, String, String>>()
    private var migratedKindsV1 = false

    @Synchronized
    fun record(
        cacheKey: String,
        meta: MediaCacheVideoMeta,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (cacheKey.isBlank() || meta.videoId.isBlank()) return
        ensureLoadedLocked()
        val epIdx = meta.episodeIndex.coerceAtLeast(0)
        val existingEntry = videos[meta.videoId]
        val rawMetaKey = Triple(meta.title, meta.code, meta.coverUrl)
        val sameKey = keyToVideo[cacheKey] == meta.videoId && keyToEpisode[cacheKey] == epIdx
        val sameRawMeta = existingEntry != null && lastRawMetaByVideo[meta.videoId] == rawMetaKey
        if (sameKey && sameRawMeta && (nowMs - existingEntry.updatedAt) < TOUCH_THROTTLE_MS) {
            return
        }

        val resolvedTitle: String
        val resolvedCode: String
        val resolvedCover: String
        if (sameRawMeta) {
            resolvedTitle = existingEntry.title
            resolvedCode = existingEntry.code
            resolvedCover = existingEntry.coverUrl
        } else {
            val (siteId, rawId) = MediaStorageKeys.parseStorageKey(meta.videoId)
            val rawTitle = meta.title.ifBlank { existingEntry?.title.orEmpty() }
            val rawCode = meta.code.ifBlank { existingEntry?.code.orEmpty() }
            val normalizedProbe = VideoCodeNormalizer.normalizeVideoPresentation(
                Video(id = rawId, title = rawTitle, category = "", code = rawCode, siteId = siteId)
            )
            resolvedTitle = normalizedProbe.title
            resolvedCode = normalizedProbe.code
            resolvedCover = selectPreferredStoredCover(
                storageId = meta.videoId,
                incomingCoverUrl = meta.coverUrl,
                existingEntry = existingEntry
            )
            lastRawMetaByVideo[meta.videoId] = rawMetaKey
        }
        val sameMeta = existingEntry != null &&
            existingEntry.title == resolvedTitle &&
            existingEntry.code == resolvedCode &&
            existingEntry.coverUrl == resolvedCover &&
            (nowMs - existingEntry.updatedAt) < TOUCH_THROTTLE_MS
        if (sameKey && sameMeta) return

        videos[meta.videoId] = (existingEntry ?: StoredMediaVideoEntry(title = resolvedTitle)).copy(
            title = resolvedTitle,
            code = resolvedCode,
            coverUrl = resolvedCover,
            updatedAt = nowMs
        )
        keyToVideo[cacheKey] = meta.videoId
        keyToEpisode[cacheKey] = epIdx
        dirty = true
        // 只有「这部影片的第一条 key」必须立即落盘：它决定索引里是否存在该条目，
        // 丢了整部片就会变成未归类分片。后续分片 key 走防抖即可——即便进程被杀，
        // reconcileOrphanKeys 也能按 `videoId#ep:` 前缀把残留分片认回来。
        // 之前每个新 key 都同步全量重写 JSON，一集几百个分片就是几百次整索引写盘，
        // 而且发生在播放器的数据加载线程上。
        if (existingEntry == null) {
            persistLocked()
        } else {
            scheduleDebouncedPersistLocked()
        }
    }

    @Synchronized
    internal fun flushIfDirty() {
        if (!dirty) return
        persistLocked()
    }

    @Synchronized
    fun saveManifest(
        meta: MediaCacheVideoMeta,
        manifest: MediaManifestSnapshot,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (meta.videoId.isBlank()) return
        ensureLoadedLocked()
        val epIdx = manifest.episodeIndex.coerceAtLeast(0)
        val existing = videos[meta.videoId]
        val updatedManifests = existing?.manifests.orEmpty().toMutableMap()
        updatedManifests[epIdx] = manifest
        if (manifest.mediaPlaylistUri.isNotBlank()) {
            keyToVideo[manifest.mediaPlaylistUri] = meta.videoId
            keyToEpisode[manifest.mediaPlaylistUri] = epIdx
        }
        manifest.segmentKeys.forEach { segKey ->
            if (segKey.isNotBlank()) {
                keyToVideo[segKey] = meta.videoId
                keyToEpisode[segKey] = epIdx
            }
        }
        manifest.auxiliaryKeys.forEach { auxKey ->
            if (auxKey.isNotBlank()) {
                keyToVideo[auxKey] = meta.videoId
                keyToEpisode[auxKey] = epIdx
            }
        }
        val (siteId, rawId) = MediaStorageKeys.parseStorageKey(meta.videoId)
        val normalizedProbe = VideoCodeNormalizer.normalizeVideoPresentation(
            Video(
                id = rawId,
                title = meta.title.ifBlank { existing?.title.orEmpty() },
                category = "",
                code = meta.code.ifBlank { existing?.code.orEmpty() },
                siteId = siteId
            )
        )
        val resolvedCover = selectPreferredStoredCover(
            storageId = meta.videoId,
            incomingCoverUrl = meta.coverUrl,
            existingEntry = existing
        )
        videos[meta.videoId] = (existing ?: StoredMediaVideoEntry(title = normalizedProbe.title)).copy(
            title = normalizedProbe.title,
            code = normalizedProbe.code,
            coverUrl = resolvedCover,
            updatedAt = nowMs,
            manifests = updatedManifests
        )
        persistLocked()
    }

    @Synchronized
    fun saveEpisodeProgress(
        videoId: String,
        episodeIndex: Int,
        positionMs: Long,
        durationMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (videoId.isBlank() || durationMs <= 0L) return
        ensureLoadedLocked()
        val epIdx = episodeIndex.coerceAtLeast(0)
        val safePos = positionMs.coerceIn(0L, durationMs)
        val existing = videos[videoId] ?: return
        val prev = existing.episodeProgress[epIdx]
        val remainingChangedToDone = (durationMs - safePos) < COMPLETED_CHECK_WINDOW_MS &&
            (prev == null || prev.durationMs <= 0L || (prev.durationMs - prev.positionMs) >= COMPLETED_CHECK_WINDOW_MS)
        val deltaEnough = prev == null ||
            prev.durationMs != durationMs ||
            kotlin.math.abs(safePos - prev.positionMs) >= PROGRESS_PERSIST_DELTA_MS
        if (!remainingChangedToDone && !deltaEnough) return

        val updated = existing.episodeProgress.toMutableMap()
        updated[epIdx] = EpisodeWatchProgress(
            positionMs = safePos,
            durationMs = durationMs,
            updatedAt = nowMs
        )
        videos[videoId] = existing.copy(episodeProgress = updated)
        dirty = true
        // 播放进度每 5s 回调一次：只标记脏并合并到单线程 IO writer 防抖落盘，
        // 避免在调用线程（播放器/主线程回调）同步全量序列化并重写整份索引 JSON。
        scheduleDebouncedPersistLocked()
    }

    @Synchronized
    fun getEpisodeProgress(videoId: String): Map<Int, EpisodeWatchProgress> {
        if (videoId.isBlank()) return emptyMap()
        ensureLoadedLocked()
        return videos[videoId]?.episodeProgress.orEmpty()
    }

    @Synchronized
    fun saveOfflineVideo(
        video: Video,
        pinned: Boolean = true,
        episodeIndex: Int? = null,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (video.id.isBlank()) return
        ensureLoadedLocked()
        val normalizedVideo = VideoCodeNormalizer.normalizeVideoPresentation(video)
        val storageId = MediaStorageKeys.storageKey(normalizedVideo.siteId, normalizedVideo.id)
        val existing = videos[storageId]
        val existingDecoded = existing?.videoJson?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { AppJson.decodeFromString(Video.serializer(), raw) }.getOrNull()
        }
        val mergedVideo = CoverUrlPolicy.mergePreferBetterCover(normalizedVideo, existingDecoded)
        val encoded = runCatching { AppJson.encodeToString(Video.serializer(), mergedVideo) }.getOrNull().orEmpty()
        val updatedPinnedEpisodes = when {
            !pinned -> existing?.pinnedEpisodes.orEmpty()
            episodeIndex != null -> existing?.pinnedEpisodes.orEmpty() + episodeIndex.coerceAtLeast(0)
            else -> existing?.pinnedEpisodes.orEmpty()
        }
        val resolvedCover = selectPreferredStoredCover(
            storageId = storageId,
            incomingCoverUrl = mergedVideo.coverUrl,
            existingEntry = existing
        )
        videos[storageId] = (existing ?: StoredMediaVideoEntry(title = mergedVideo.title)).copy(
            title = mergedVideo.title.ifBlank { existing?.title.orEmpty() },
            code = mergedVideo.code.ifBlank { existing?.code.orEmpty() },
            coverUrl = resolvedCover,
            updatedAt = nowMs,
            pinned = existing?.pinned == true || pinned,
            pinnedEpisodes = updatedPinnedEpisodes,
            videoJson = encoded.ifBlank { existing?.videoJson.orEmpty() }
        )
        persistLocked()
    }

    @Synchronized
    fun setPinned(videoId: String, pinned: Boolean) {
        if (videoId.isBlank()) return
        ensureLoadedLocked()
        val existing = videos[videoId] ?: return
        val updatedEpisodes = if (pinned) {
            val eps = existing.manifests.keys.ifEmpty { setOf(0) }
            existing.pinnedEpisodes + eps
        } else {
            emptySet()
        }
        if (existing.pinned == pinned && existing.pinnedEpisodes == updatedEpisodes) return
        videos[videoId] = existing.copy(
            pinned = pinned,
            pinnedEpisodes = updatedEpisodes
        )
        persistLocked()
    }

    @Synchronized
    fun setPinned(videoId: String, episodeIndex: Int, pinned: Boolean) {
        if (videoId.isBlank()) return
        ensureLoadedLocked()
        val epIdx = episodeIndex.coerceAtLeast(0)
        val existing = videos[videoId] ?: return
        val basePinnedEpisodes = if (existing.pinned && existing.pinnedEpisodes.isEmpty()) {
            existing.manifests.keys.ifEmpty { setOf(0) }
        } else {
            existing.pinnedEpisodes
        }
        val updatedEpisodes = if (pinned) {
            basePinnedEpisodes + epIdx
        } else {
            basePinnedEpisodes - epIdx
        }
        val anyPinned = updatedEpisodes.isNotEmpty()
        if (existing.pinned == anyPinned && existing.pinnedEpisodes == updatedEpisodes) return
        videos[videoId] = existing.copy(
            pinned = anyPinned,
            pinnedEpisodes = updatedEpisodes
        )
        persistLocked()
    }

    @Synchronized
    fun isPinned(videoId: String): Boolean {
        if (videoId.isBlank()) return false
        ensureLoadedLocked()
        val entry = videos[videoId] ?: return false
        return entry.pinned || entry.pinnedEpisodes.isNotEmpty()
    }

    @Synchronized
    fun isPinned(videoId: String, episodeIndex: Int): Boolean {
        if (videoId.isBlank()) return false
        ensureLoadedLocked()
        val epIdx = episodeIndex.coerceAtLeast(0)
        val entry = videos[videoId] ?: return false
        if (epIdx in entry.pinnedEpisodes) return true
        return entry.pinned && entry.pinnedEpisodes.isEmpty() &&
            (entry.manifests.isEmpty() || epIdx in entry.manifests)
    }

    @Synchronized
    fun getCoverUrl(videoId: String): String {
        if (videoId.isBlank()) return ""
        ensureLoadedLocked()
        return videos[videoId]?.coverUrl.orEmpty()
    }

    @Synchronized
    fun getMeta(videoId: String): MediaCacheVideoMeta? {
        if (videoId.isBlank()) return null
        ensureLoadedLocked()
        val entry = videos[videoId] ?: return null
        return MediaCacheVideoMeta(
            videoId = videoId,
            episodeIndex = 0,
            title = entry.title,
            code = entry.code,
            coverUrl = entry.coverUrl
        )
    }

    internal data class CoverLookupInfo(
        val storageId: String,
        val siteId: String,
        val normalizedCode: String,
        val isCoverResolvedFromPeer: Boolean,
        val isManualCover: Boolean = false
    )

    @Synchronized
    fun findCoverInfoByUrl(primaryUrl: String, fallbackUrl: String = ""): CoverLookupInfo? {
        if (primaryUrl.isBlank() && fallbackUrl.isBlank()) return null
        ensureLoadedLocked()
        for ((storageId, entry) in videos) {
            val decoded = entry.videoJson.takeIf { it.isNotBlank() }?.let { raw ->
                runCatching { AppJson.decodeFromString(Video.serializer(), raw) }.getOrNull()
            }
            val matches = (primaryUrl.isNotBlank() &&
                (CoverUrlPolicy.sameResizableCoverOrEqual(entry.coverUrl, primaryUrl) ||
                    CoverUrlPolicy.sameResizableCoverOrEqual(decoded?.coverUrl.orEmpty(), primaryUrl) ||
                    CoverUrlPolicy.sameResizableCoverOrEqual(decoded?.fallbackCoverUrl.orEmpty(), primaryUrl))) ||
                (fallbackUrl.isNotBlank() &&
                    (CoverUrlPolicy.sameResizableCoverOrEqual(entry.coverUrl, fallbackUrl) ||
                        CoverUrlPolicy.sameResizableCoverOrEqual(decoded?.coverUrl.orEmpty(), fallbackUrl) ||
                        CoverUrlPolicy.sameResizableCoverOrEqual(decoded?.fallbackCoverUrl.orEmpty(), fallbackUrl)))
            if (matches) {
                val (parsedSite, rawId) = MediaStorageKeys.parseStorageKey(storageId)
                val siteId = decoded?.siteId?.ifBlank { parsedSite } ?: parsedSite
                val normCode = VideoCodeNormalizer.normalizeCode(
                    entry.code.ifBlank { decoded?.code.orEmpty() }.ifBlank { rawId }
                )
                return CoverLookupInfo(
                    storageId = storageId,
                    siteId = siteId,
                    normalizedCode = normCode,
                    isCoverResolvedFromPeer = decoded?.isCoverResolvedFromPeer == true,
                    isManualCover = decoded?.isManualCover == true
                )
            }
        }
        return null
    }

    @Synchronized
    fun isCoverUrlStillPinned(coverUrl: String, excludeVideoId: String = ""): Boolean =
        isCoverStillPinned(coverUrl = coverUrl, normalizedCode = "", excludeVideoId = excludeVideoId)

    @Synchronized
    fun isCoverStillPinned(
        coverUrl: String,
        normalizedCode: String = "",
        excludeVideoId: String = ""
    ): Boolean {
        if (coverUrl.isBlank() && normalizedCode.isBlank()) return false
        ensureLoadedLocked()
        return videos.any { (id, entry) ->
            if (id == excludeVideoId) return@any false
            // 手动下载（kind=download）与钉住缓存同样受保护，其封面不能被其他条目的清理误删
            val protected = entry.pinned ||
                entry.pinnedEpisodes.isNotEmpty() ||
                entry.kind == KIND_DOWNLOAD
            if (!protected) return@any false
            val matchesUrl = coverUrl.isNotBlank() && entry.coverUrl == coverUrl
            val matchesCode = if (normalizedCode.isNotBlank()) {
                val (_, rawId) = MediaStorageKeys.parseStorageKey(id)
                VideoCodeNormalizer.normalizeCode(entry.code.ifBlank { rawId }) == normalizedCode
            } else {
                false
            }
            matchesUrl || matchesCode
        }
    }

    @Synchronized
    fun getManifest(videoId: String, episodeIndex: Int): MediaManifestSnapshot? {
        if (videoId.isBlank()) return null
        ensureLoadedLocked()
        return videos[videoId]?.manifests?.get(episodeIndex)
    }

    /**
     * 找出「已有存活分片但缺少有效清单快照（或现有清单 0 命中）」的影片 ID，
     * 供运行时从本地已缓存的 `.m3u8` 零流量回填，避免覆盖率条缺失。
     */
    @Synchronized
    fun videoIdsNeedingManifestBackfill(
        autoKeys: Set<String>,
        offlineKeys: Set<String>
    ): List<String> {
        ensureLoadedLocked()
        if (videos.isEmpty()) return emptyList()
        val allLive = HashSet<String>(autoKeys.size + offlineKeys.size).apply {
            addAll(autoKeys)
            addAll(offlineKeys)
        }
        val activeEpisodesByVideo = HashMap<String, MutableSet<Int>>()
        for (key in allLive) {
            val videoId = keyToVideo[key] ?: continue
            val entry = videos[videoId] ?: continue
            val epIdx = resolveEpisodeIndexLocked(key, videoId, entry)
            activeEpisodesByVideo.getOrPut(videoId) { HashSet() }.add(epIdx)
        }
        return activeEpisodesByVideo.entries.mapNotNull { (videoId, liveEps) ->
            val entry = videos[videoId] ?: return@mapNotNull null
            val needsBackfill = liveEps.any { epIdx ->
                val manifest = entry.manifests[epIdx]
                manifest == null || manifest.segmentKeys.none { it in allLive }
            }
            if (needsBackfill) videoId else null
        }
    }

    @Synchronized
    fun getOfflineVideo(videoId: String): Video? {
        if (videoId.isBlank()) return null
        ensureLoadedLocked()
        val raw = videos[videoId]?.videoJson.orEmpty()
        if (raw.isBlank()) return null
        return runCatching { AppJson.decodeFromString(Video.serializer(), raw) }
            .getOrNull()
            ?.let(VideoCodeNormalizer::normalizeVideoPresentation)
    }

    @Synchronized
    fun findOfflineManifestByPlaylistUri(uri: String): MediaManifestSnapshot? {
        if (uri.isBlank()) return null
        ensureLoadedLocked()
        for (entry in videos.values) {
            for (manifest in entry.manifests.values) {
                if (manifest.mediaPlaylistUri == uri && manifest.mediaPlaylistRaw.isNotBlank()) {
                    return manifest
                }
            }
        }
        return null
    }

    /** 影片（或选集）的归属；download 条目中未升格的选集仍按 cache 处理 */
    @Synchronized
    fun kindOf(videoId: String, episodeIndex: Int? = null): String {
        if (videoId.isBlank()) return KIND_CACHE
        ensureLoadedLocked()
        val entry = videos[videoId] ?: return KIND_CACHE
        if (entry.kind != KIND_DOWNLOAD || episodeIndex == null || entry.downloadedEpisodes.isEmpty()) {
            return entry.kind
        }
        return if (episodeIndex in entry.downloadedEpisodes) KIND_DOWNLOAD else KIND_CACHE
    }

    /** 手动下载条目的 videoId 集合，供一键清理时显式保护 */
    @Synchronized
    fun downloadVideoIds(): Set<String> {
        ensureLoadedLocked()
        return videos.filter { it.value.kind == KIND_DOWNLOAD }.keys.toSet()
    }

    /** 下载完成时升格：kind=download + 已升格选集；pinned 仍由用户锁定操作独立管理 */
    @Synchronized
    fun markAsManualDownload(videoId: String, episodes: Set<Int>) {
        if (videoId.isBlank()) return
        ensureLoadedLocked()
        val entry = videos[videoId] ?: return
        val eps = episodes.map { it.coerceAtLeast(0) }.toSet()
        val merged = if (entry.downloadedEpisodes.isEmpty() || eps.isEmpty()) {
            eps
        } else {
            entry.downloadedEpisodes + eps
        }
        videos[videoId] = entry.copy(
            kind = KIND_DOWNLOAD,
            downloadedEpisodes = merged,
            updatedAt = System.currentTimeMillis()
        )
        persistLocked()
    }

    /** 取消/失败回滚：仅把本次升格的选集退回 cache，不改动用户已有的 pin 状态 */
    @Synchronized
    fun rollbackManualKind(videoId: String, episodes: Set<Int>) {
        if (videoId.isBlank()) return
        ensureLoadedLocked()
        val entry = videos[videoId] ?: return
        if (entry.kind != KIND_DOWNLOAD) return
        val remaining = if (entry.downloadedEpisodes.isEmpty()) {
            emptySet()
        } else {
            entry.downloadedEpisodes - episodes
        }
        videos[videoId] = entry.copy(
            kind = if (remaining.isEmpty()) KIND_CACHE else KIND_DOWNLOAD,
            downloadedEpisodes = remaining
        )
        persistLocked()
    }

    /** 只移除本次写入离线池的 key 映射，保留清单快照与影片元数据以支持断点续传 */
    @Synchronized
    fun removeKeyMappings(keys: Collection<String>) {
        if (keys.isEmpty()) return
        ensureLoadedLocked()
        keys.forEach { key ->
            keyToEpisode.remove(key)
            keyToVideo.remove(key)
        }
        persistLocked()
    }

    /**
     * 历史手动下载惰性归类：pinnedEpisodes 在离线池 100% 覆盖时归为 download。
     * 只改索引不搬文件；以 migratedKindsV1 标记保证只跑一次。
     */
    @Synchronized
    fun migrateLegacyKinds(offlineKeys: Set<String>) {
        ensureLoadedLocked()
        if (migratedKindsV1) return
        migratedKindsV1 = true
        // 全新安装（索引尚未落盘）无历史可迁移，直接返回，避免凭空生成索引文件
        if (!indexFile.exists()) return
        videos.entries.forEach { (videoId, entry) ->
            if (entry.kind != KIND_CACHE || entry.pinnedEpisodes.isEmpty()) return@forEach
            val fullyCovered = entry.pinnedEpisodes.all { epIdx ->
                val epKeys = entry.manifests[epIdx]?.segmentKeys?.takeIf { it.isNotEmpty() }
                    ?: keyToVideo.entries.asSequence()
                        .filter { mapping ->
                            mapping.value == videoId &&
                                resolveEpisodeIndexLocked(mapping.key, videoId, entry) == epIdx
                        }
                        .map { it.key }
                        .toList()
                epKeys.isNotEmpty() && epKeys.all { it in offlineKeys }
            }
            if (fullyCovered) {
                videos[videoId] = entry.copy(
                    kind = KIND_DOWNLOAD,
                    downloadedEpisodes = entry.pinnedEpisodes.toSet()
                )
            }
        }
        // 即使没有条目归类，也要把迁移标记写回，保证下次启动不再重复扫描离线池
        persistLocked()
    }

    /**
     * 对账两个池中「已存活但索引没有归属」的历史分片：
     * - 能按 `videoId#epIndex:` 前缀或已有清单快照还原归属的，直接写回映射；
     * - 其余返回给调用方从缓存中物理删除，避免「未归类历史分片」长期占用空间。
     *
     * 本方法幂等，可在每次生成列表时安全调用。
     */
    @Synchronized
    fun reconcileOrphanKeys(
        autoKeys: Set<String>,
        offlineKeys: Set<String>
    ): OrphanCacheKeyReconcileResult {
        ensureLoadedLocked()
        val allLive = HashSet<String>(autoKeys.size + offlineKeys.size).apply {
            addAll(autoKeys)
            addAll(offlineKeys)
        }
        val unmapped = allLive.filter { it !in keyToVideo }
        if (unmapped.isEmpty()) return OrphanCacheKeyReconcileResult()

        // 删除边界：索引里一条影片都没有、两个池却都有存活分片时，更可能是索引丢失/损坏，
        // 而不是"这些分片真的没有归属"。此时宁可让它们暂时以未归类状态占位，
        // 也不能把用户手动下载的内容一起物理删除。
        // 索引加载失败（损坏/读取异常）时，旧分片归属不可信；即使之后新播放写入记录，
        // 本次会话也必须保持“禁止判孤儿”的保守策略，避免误删用户离线池内容。
        if (videos.isEmpty() || indexLoadFailed) return OrphanCacheKeyReconcileResult()

        val ownerByManifestKey = HashMap<String, Pair<String, Int>>()
        for ((videoId, entry) in videos) {
            for ((epIdx, manifest) in entry.manifests) {
                if (manifest.mediaPlaylistUri.isNotBlank()) {
                    ownerByManifestKey.putIfAbsent(manifest.mediaPlaylistUri, videoId to epIdx)
                }
                for (key in manifest.segmentKeys) {
                    if (key.isNotBlank()) ownerByManifestKey.putIfAbsent(key, videoId to epIdx)
                }
                for (key in manifest.auxiliaryKeys) {
                    if (key.isNotBlank()) ownerByManifestKey.putIfAbsent(key, videoId to epIdx)
                }
            }
        }

        val adopted = LinkedHashSet<String>()
        val orphans = LinkedHashSet<String>()
        for (key in unmapped) {
            val scoped = parseScopedCacheKey(key)
            val owner = when {
                scoped != null && videos.containsKey(scoped.first) -> scoped
                else -> ownerByManifestKey[key]
            }
            if (owner != null) {
                keyToVideo[key] = owner.first
                keyToEpisode[key] = owner.second
                adopted += key
            } else {
                orphans += key
            }
        }
        if (adopted.isNotEmpty()) persistLocked()
        return OrphanCacheKeyReconcileResult(adopted, orphans)
    }

    private fun parseScopedCacheKey(key: String): Pair<String, Int>? {
        val hash = key.indexOf('#')
        if (hash <= 0) return null
        val colon = key.indexOf(':', hash + 1)
        if (colon <= hash + 1) return null
        val episode = key.substring(hash + 1, colon).toIntOrNull() ?: return null
        return key.substring(0, hash) to episode
    }

    /**
     * 结合自动池 (`exo-media`) 与离线保护池 (`offline-media`) 的真实存活分片统计生成视频汇总；
     * 顺带剪除两边都不再存在的失效映射。
     * [kindFilter] 为 [KIND_CACHE] 时只返回分片缓存（存储页「视频分片」），
     * 为 [KIND_DOWNLOAD] 时只返回手动下载（存储页「手动下载」）。
     */
    @Synchronized
    fun summarize(
        autoKeyStats: Map<String, Pair<Long, Int>>,
        offlineKeyStats: Map<String, Pair<Long, Int>> = emptyMap(),
        kindFilter: String = KIND_CACHE
    ): List<CachedVideoMedia> {
        ensureLoadedLocked()
        var dirty = false
        val allLiveKeys = HashSet<String>(autoKeyStats.size + offlineKeyStats.size).apply {
            addAll(autoKeyStats.keys)
            addAll(offlineKeyStats.keys)
        }
        val keyIter = keyToVideo.entries.iterator()
        while (keyIter.hasNext()) {
            val entry = keyIter.next()
            if (entry.key !in allLiveKeys) {
                keyToEpisode.remove(entry.key)
                keyIter.remove()
                dirty = true
            }
        }
        val epIter = keyToEpisode.keys.iterator()
        while (epIter.hasNext()) {
            if (epIter.next() !in keyToVideo) {
                epIter.remove()
                dirty = true
            }
        }
        val activeVideoIds = keyToVideo.values.toHashSet()
        val videoIter = videos.entries.iterator()
        while (videoIter.hasNext()) {
            val (videoId, entry) = videoIter.next()
            if (videoId !in activeVideoIds && !entry.pinned && entry.pinnedEpisodes.isEmpty()) {
                videoIter.remove()
                dirty = true
            }
        }
        if (dirty) persistLocked()

        val autoBytesByGroup = HashMap<Pair<String, Int>, Long>()
        val offlineBytesByGroup = HashMap<Pair<String, Int>, Long>()
        val countByGroup = HashMap<Pair<String, Int>, Int>()
        val offlineKeysByGroup = HashMap<Pair<String, Int>, MutableSet<String>>()
        val autoKeysByGroup = HashMap<Pair<String, Int>, MutableSet<String>>()
        val episodesByVideo = HashMap<String, MutableSet<Int>>()

        for ((key, stats) in autoKeyStats) {
            val (bytes, segs) = stats
            if (bytes <= 0L && segs <= 0) continue
            val videoId = keyToVideo[key]
            val entry = if (videoId != null) videos[videoId] else null
            if (videoId != null && entry != null) {
                val epIdx = resolveEpisodeIndexLocked(key, videoId, entry)
                val groupKey = videoId to epIdx
                autoBytesByGroup[groupKey] = (autoBytesByGroup[groupKey] ?: 0L) + bytes
                countByGroup[groupKey] = (countByGroup[groupKey] ?: 0) + segs
                autoKeysByGroup.getOrPut(groupKey) { HashSet() }.add(key)
                episodesByVideo.getOrPut(videoId) { HashSet() }.add(epIdx)
            }
        }

        for ((key, stats) in offlineKeyStats) {
            val (bytes, segs) = stats
            if (bytes <= 0L && segs <= 0) continue
            val videoId = keyToVideo[key]
            val entry = if (videoId != null) videos[videoId] else null
            if (videoId != null && entry != null) {
                val epIdx = resolveEpisodeIndexLocked(key, videoId, entry)
                val groupKey = videoId to epIdx
                offlineBytesByGroup[groupKey] = (offlineBytesByGroup[groupKey] ?: 0L) + bytes
                countByGroup[groupKey] = (countByGroup[groupKey] ?: 0) + segs
                offlineKeysByGroup.getOrPut(groupKey) { HashSet() }.add(key)
                episodesByVideo.getOrPut(videoId) { HashSet() }.add(epIdx)
            }
        }

        fun matchesKindFilter(videoId: String, epIdx: Int): Boolean {
            val entry = videos[videoId] ?: return false
            if (kindFilter == KIND_DOWNLOAD) {
                return entry.kind == KIND_DOWNLOAD &&
                    (entry.downloadedEpisodes.isEmpty() || epIdx in entry.downloadedEpisodes)
            }
            return entry.kind == KIND_CACHE ||
                (entry.kind == KIND_DOWNLOAD &&
                    entry.downloadedEpisodes.isNotEmpty() &&
                    epIdx !in entry.downloadedEpisodes)
        }

        val knownGroups = LinkedHashSet<Pair<String, Int>>().apply {
            (autoBytesByGroup.keys + offlineBytesByGroup.keys).forEach { groupKey ->
                if (matchesKindFilter(groupKey.first, groupKey.second)) add(groupKey)
            }
        }
        val decodedVideos = HashMap<String, Video?>()

        val items = knownGroups.mapNotNull { groupKey ->
            val (videoId, epIdx) = groupKey
            val entry = videos[videoId] ?: return@mapNotNull null
            val autoBytes = autoBytesByGroup[groupKey] ?: 0L
            val offlineBytes = offlineBytesByGroup[groupKey] ?: 0L
            val totalBytes = autoBytes + offlineBytes
            val groupCountForVideo = episodesByVideo[videoId]?.size ?: 1
            val isPinned = offlineBytes > 0L ||
                epIdx in entry.pinnedEpisodes ||
                (entry.pinned && entry.pinnedEpisodes.isEmpty() && groupCountForVideo <= 1)
            val autoKeys = autoKeysByGroup[groupKey].orEmpty()
            val offlineKeys = offlineKeysByGroup[groupKey].orEmpty()

            val manifest = entry.manifests[epIdx]
            val orderedSegments = manifest?.segmentKeys.orEmpty()
            val totalSegments = orderedSegments.size
            val cachedSegmentCount = if (orderedSegments.isNotEmpty()) {
                orderedSegments.count { it in autoKeys || it in offlineKeys }
            } else {
                countByGroup[groupKey] ?: 0
            }
            val coverageFraction = if (totalSegments > 0) {
                (cachedSegmentCount.toFloat() / totalSegments.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            val coverageSlots = buildCoverageSlots(
                segmentKeys = orderedSegments,
                autoKeys = autoKeys,
                offlineKeys = offlineKeys
            )
            val hasOfflineManifest = manifest?.mediaPlaylistRaw?.isNotBlank() == true
            val decodedVideo = decodedVideos.getOrPut(videoId) {
                entry.videoJson.takeIf { it.isNotBlank() }?.let { raw ->
                    runCatching { AppJson.decodeFromString(Video.serializer(), raw) }
                        .getOrNull()
                        ?.let(VideoCodeNormalizer::normalizeVideoPresentation)
                }
            }
            val maxEpIdx = maxOf(
                epIdx,
                episodesByVideo[videoId]?.maxOrNull() ?: 0,
                entry.manifests.keys.maxOrNull() ?: 0
            )
            val epCount = maxOf(decodedVideo?.episodeCount ?: 1, maxEpIdx + 1)
            val epLabel = decodedVideo?.episodes?.getOrNull(epIdx)?.name.orEmpty()
            val epProgress = entry.episodeProgress[epIdx]
            val (parsedSite, parsedRawId) = MediaStorageKeys.parseStorageKey(videoId)
            val resolvedSiteId = decodedVideo?.siteId?.ifBlank { parsedSite } ?: parsedSite
            val normalizedPresentation = VideoCodeNormalizer.normalizeVideoPresentation(
                Video(
                    id = parsedRawId,
                    title = entry.title.ifBlank { parsedRawId },
                    category = "",
                    code = entry.code,
                    siteId = resolvedSiteId
                )
            )

            val resolvedCover = when {
                decodedVideo != null && decodedVideo.isManualCover && decodedVideo.coverUrl.isNotBlank() ->
                    decodedVideo.coverUrl
                decodedVideo != null && decodedVideo.coverUrl.isNotBlank() &&
                    (decodedVideo.isCoverResolvedFromPeer || resolvedSiteId != LTXJAV_SITE_ID || entry.coverUrl.isBlank()) ->
                    CoverUrlPolicy.selectHigherResolutionUrl(entry.coverUrl, decodedVideo.coverUrl)
                else -> entry.coverUrl.ifBlank { decodedVideo?.coverUrl.orEmpty() }
            }

            CachedVideoMedia(
                videoId = videoId,
                episodeIndex = epIdx,
                episodeCount = epCount,
                episodeLabel = epLabel,
                title = normalizedPresentation.title.ifBlank { parsedRawId },
                code = normalizedPresentation.code,
                coverUrl = resolvedCover,
                bytes = totalBytes,
                autoBytes = autoBytes,
                offlineBytes = offlineBytes,
                segmentCount = cachedSegmentCount,
                totalSegments = totalSegments,
                coverageFraction = coverageFraction,
                coverageSlots = coverageSlots,
                isPinned = isPinned,
                hasOfflineManifest = hasOfflineManifest,
                lastCachedAt = entry.updatedAt,
                watchedPositionMs = epProgress?.positionMs ?: 0L,
                watchedDurationMs = epProgress?.durationMs ?: 0L,
                siteId = resolvedSiteId,
                rawVideoId = parsedRawId,
                fallbackCoverUrl = decodedVideo?.fallbackCoverUrl.orEmpty(),
                isCoverResolvedFromPeer = decodedVideo?.isCoverResolvedFromPeer == true,
                isManualCover = decodedVideo?.isManualCover == true,
                kind = entry.kind
            )
        }.sortedWith(
            compareByDescending<CachedVideoMedia> { it.isPinned }
                .thenByDescending { it.bytes }
                .thenByDescending { it.lastCachedAt }
                .thenBy { it.episodeIndex }
        )

        return items
    }

    @Synchronized
    fun keysForVideo(videoId: String, liveKeys: Set<String>): List<String> {
        ensureLoadedLocked()
        return if (videoId.isBlank()) {
            liveKeys.filter { it !in keyToVideo }
        } else {
            keyToVideo.entries
                .asSequence()
                .filter { it.value == videoId && it.key in liveKeys }
                .map { it.key }
                .toList()
        }
    }

    @Synchronized
    fun keysForEpisode(videoId: String, episodeIndex: Int, liveKeys: Set<String>): List<String> {
        if (videoId.isBlank()) return keysForVideo(videoId, liveKeys)
        ensureLoadedLocked()
        val epIdx = episodeIndex.coerceAtLeast(0)
        val entry = videos[videoId]
        return keyToVideo.entries
            .asSequence()
            .filter { (key, vid) ->
                vid == videoId &&
                    key in liveKeys &&
                    resolveEpisodeIndexLocked(key, videoId, entry) == epIdx
            }
            .map { it.key }
            .toList()
    }

    @Synchronized
    fun removeEpisode(videoId: String, episodeIndex: Int) {
        if (videoId.isBlank()) return
        ensureLoadedLocked()
        val epIdx = episodeIndex.coerceAtLeast(0)
        val entry = videos[videoId] ?: return
        var changed = false

        val iter = keyToVideo.entries.iterator()
        while (iter.hasNext()) {
            val (key, vid) = iter.next()
            if (vid == videoId && resolveEpisodeIndexLocked(key, videoId, entry) == epIdx) {
                iter.remove()
                keyToEpisode.remove(key)
                changed = true
            }
        }

        val updatedManifests = entry.manifests.toMutableMap()
        if (updatedManifests.remove(epIdx) != null) changed = true

        val updatedProgress = entry.episodeProgress.toMutableMap()
        if (updatedProgress.remove(epIdx) != null) changed = true

        val basePinned = if (entry.pinned && entry.pinnedEpisodes.isEmpty()) {
            entry.manifests.keys
        } else {
            entry.pinnedEpisodes
        }
        val updatedPinned = basePinned - epIdx
        val anyRemainingKeys = keyToVideo.values.any { it == videoId }
        if (!anyRemainingKeys && updatedManifests.isEmpty() && updatedPinned.isEmpty()) {
            videos.remove(videoId)
            changed = true
        } else {
            videos[videoId] = entry.copy(
                manifests = updatedManifests,
                episodeProgress = updatedProgress,
                pinnedEpisodes = updatedPinned,
                pinned = updatedPinned.isNotEmpty()
            )
            changed = true
        }
        if (changed) persistLocked()
    }

    @Synchronized
    fun removeVideo(videoId: String) {
        if (videoId.isBlank()) return
        ensureLoadedLocked()
        var changed = videos.remove(videoId) != null
        val iter = keyToVideo.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.value == videoId) {
                keyToEpisode.remove(entry.key)
                iter.remove()
                changed = true
            }
        }
        if (changed) persistLocked()
    }

    /**
     * 仅清理自动池失效键，保留已被 Pin/离线保护的影片元数据。
     * [protectedVideoIds] 显式包含 kind=download 的影片，避免将来 pinned 语义调整时误删下载索引。
     */
    @Synchronized
    fun clearAutoOnly(
        remainingOfflineKeys: Set<String>,
        protectedVideoIds: Set<String> = emptySet()
    ) {
        ensureLoadedLocked()
        val keyIter = keyToVideo.entries.iterator()
        while (keyIter.hasNext()) {
            val entry = keyIter.next()
            if (entry.key !in remainingOfflineKeys) {
                keyToEpisode.remove(entry.key)
                keyIter.remove()
            }
        }
        val activeVideoIds = keyToVideo.values.toHashSet()
        val videoIter = videos.entries.iterator()
        while (videoIter.hasNext()) {
            val (videoId, entry) = videoIter.next()
            if (videoId !in activeVideoIds && videoId !in protectedVideoIds &&
                !entry.pinned && entry.pinnedEpisodes.isEmpty() && entry.kind != KIND_DOWNLOAD
            ) {
                videoIter.remove()
            }
        }
        persistLocked()
    }

    @Synchronized
    fun clearAll() {
        loaded = true
        dirty = false
        migratedKindsV1 = false
        debounceJob?.cancel()
        debounceJob = null
        videos.clear()
        keyToVideo.clear()
        keyToEpisode.clear()
        runCatching {
            if (indexFile.exists()) indexFile.delete()
        }
    }

    private fun resolveEpisodeIndexLocked(
        cacheKey: String,
        videoId: String,
        entry: StoredMediaVideoEntry?
    ): Int {
        keyToEpisode[cacheKey]?.let { return it.coerceAtLeast(0) }
        val scopePrefix = "$videoId#"
        if (cacheKey.startsWith(scopePrefix)) {
            cacheKey.removePrefix(scopePrefix)
                .substringBefore(':')
                .toIntOrNull()
                ?.takeIf { it >= 0 }
                ?.let { return it }
        }
        if (entry != null) {
            for ((epIdx, manifest) in entry.manifests) {
                if (cacheKey == manifest.mediaPlaylistUri ||
                    cacheKey in manifest.segmentKeys ||
                    cacheKey in manifest.auxiliaryKeys
                ) {
                    return epIdx.coerceAtLeast(0)
                }
            }
        }
        return 0
    }

    private fun selectPreferredStoredCover(
        storageId: String,
        incomingCoverUrl: String,
        existingEntry: StoredMediaVideoEntry?
    ): String {
        val incoming = incomingCoverUrl.trim()
        val existingUrl = existingEntry?.coverUrl?.trim().orEmpty()
        if (incoming.isBlank()) return existingUrl
        if (existingUrl.isBlank()) return incoming
        val (siteId, rawId) = MediaStorageKeys.parseStorageKey(storageId)
        val existingDecoded = existingEntry?.videoJson?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { AppJson.decodeFromString(Video.serializer(), raw) }.getOrNull()
        }
        if (existingDecoded?.isManualCover == true) return existingUrl
        if (existingDecoded?.isCoverResolvedFromPeer == true && siteId == LTXJAV_SITE_ID &&
            !CoverUrlPolicy.isResizableCoverUrl(incoming)
        ) {
            return existingUrl
        }
        if (CoverUrlPolicy.sameResizableCoverOrEqual(existingUrl, incoming)) {
            return CoverUrlPolicy.selectHigherResolutionUrl(existingUrl, incoming)
        }
        val incomingProbe = Video(
            id = rawId,
            title = "",
            category = "",
            coverUrl = incoming,
            siteId = siteId,
            isCoverResolvedFromPeer = CoverUrlPolicy.isResizableCoverUrl(incoming) && siteId == LTXJAV_SITE_ID
        )
        val existingProbe = existingDecoded ?: Video(
            id = rawId,
            title = "",
            category = "",
            coverUrl = existingUrl,
            siteId = siteId,
            isCoverResolvedFromPeer = CoverUrlPolicy.isResizableCoverUrl(existingUrl) && siteId == LTXJAV_SITE_ID
        )
        return CoverUrlPolicy.mergePreferBetterCover(incomingProbe, existingProbe).coverUrl
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        if (!indexFile.exists()) return
        runCatching {
            val snapshot = AppJson.decodeFromString(
                MediaCacheIndexSnapshot.serializer(),
                indexFile.readText()
            )
            snapshot.videos.forEach { (id, entry) ->
                videos[id] = normalizeStoredEntry(id, entry)
            }
            keyToVideo.putAll(snapshot.keyToVideo)
            keyToEpisode.putAll(snapshot.keyToEpisode)
            migratedKindsV1 = snapshot.migratedKindsV1
        }.onFailure {
            indexLoadFailed = true
        }
    }

    private fun normalizeStoredEntry(
        storageId: String,
        entry: StoredMediaVideoEntry
    ): StoredMediaVideoEntry {
        val (siteId, rawId) = MediaStorageKeys.parseStorageKey(storageId)
        val normalizedJson = if (entry.videoJson.isBlank()) {
            entry.videoJson
        } else {
            runCatching { AppJson.decodeFromString(Video.serializer(), entry.videoJson) }
                .getOrNull()
                ?.let { decoded ->
                    val normalized = VideoCodeNormalizer.normalizeVideoPresentation(decoded)
                    if (normalized == decoded) entry.videoJson
                    else AppJson.encodeToString(Video.serializer(), normalized)
                }
                ?: entry.videoJson
        }
        val probe = VideoCodeNormalizer.normalizeVideoPresentation(
            Video(
                id = rawId,
                title = entry.title,
                category = "",
                code = entry.code,
                siteId = siteId
            )
        )
        if (probe.title == entry.title && probe.code == entry.code && normalizedJson == entry.videoJson) {
            return entry
        }
        return entry.copy(
            title = probe.title,
            code = probe.code,
            videoJson = normalizedJson
        )
    }

    private fun scheduleDebouncedPersistLocked() {
        if (debounceJob?.isActive == true) return
        debounceJob = ioScope.launch {
            delay(progressPersistDebounceMs)
            flushFromDebounce()
        }
    }

    @Synchronized
    private fun flushFromDebounce() {
        debounceJob = null
        if (!dirty) return
        persistLocked()
    }

    private fun persistLocked() {
        debounceJob?.cancel()
        debounceJob = null
        val written = runCatching {
            indexFile.parentFile?.mkdirs()
            val temp = File(indexFile.parentFile, "${indexFile.name}.tmp")
            val payload = AppJson.encodeToString(
                MediaCacheIndexSnapshot.serializer(),
                MediaCacheIndexSnapshot(
                    videos = videos.toMap(),
                    keyToVideo = keyToVideo.toMap(),
                    keyToEpisode = keyToEpisode.toMap(),
                    migratedKindsV1 = migratedKindsV1
                )
            )
            temp.writeText(payload)
            if (!temp.renameTo(indexFile)) {
                indexFile.writeText(payload)
                temp.delete()
            }
        }.isSuccess
        // 落盘失败（磁盘满/临时路径被占）时保留脏标记，下一次 flush 或变更时重试，
        // 否则内存里的最新索引会永远丢失，重启后变成孤儿分片。
        dirty = !written
    }

    private companion object {
        const val TOUCH_THROTTLE_MS = 10_000L
        const val RECORD_PERSIST_DEBOUNCE_MS = 2_500L
        const val PROGRESS_PERSIST_DELTA_MS = 3_000L
        const val COMPLETED_CHECK_WINDOW_MS = 10_000L
    }
}

internal const val DEFAULT_COVERAGE_BUCKETS = 48

/**
 * 将任意数量的分片映射为最多 [maxBuckets] 个可视化状态槽位；
 * 同一槽位包含离线锁定分片时优先标为 [SegmentCacheState.OFFLINE_PINNED]。
 */
internal fun buildCoverageSlots(
    segmentKeys: List<String>,
    autoKeys: Set<String>,
    offlineKeys: Set<String>,
    maxBuckets: Int = DEFAULT_COVERAGE_BUCKETS
): List<SegmentCacheState> {
    if (segmentKeys.isEmpty() || maxBuckets <= 0) return emptyList()
    val total = segmentKeys.size
    if (total <= maxBuckets) {
        return segmentKeys.map { key ->
            when {
                key in offlineKeys -> SegmentCacheState.OFFLINE_PINNED
                key in autoKeys -> SegmentCacheState.AUTO_CACHED
                else -> SegmentCacheState.UNCACHED
            }
        }
    }
    return List(maxBuckets) { bucket ->
        val start = bucket * total / maxBuckets
        val end = ((bucket + 1) * total / maxBuckets).coerceAtLeast(start + 1).coerceAtMost(total)
        var state = SegmentCacheState.UNCACHED
        for (i in start until end) {
            val key = segmentKeys[i]
            if (key in offlineKeys) {
                state = SegmentCacheState.OFFLINE_PINNED
                break
            }
            if (key in autoKeys) {
                state = SegmentCacheState.AUTO_CACHED
            }
        }
        state
    }
}

/** 根据时间区间 `[startMs, endMs]` 筛选所有重叠的 HLS 分片下标列表（用于区间缓存） */
internal fun selectSegmentIndicesInRange(
    segmentDurationsMs: List<Long>,
    startMs: Long,
    endMs: Long
): List<Int> {
    if (segmentDurationsMs.isEmpty()) return emptyList()
    val safeStart = startMs.coerceAtLeast(0L)
    val safeEnd = endMs.coerceAtLeast(safeStart)
    val result = ArrayList<Int>()
    var cursorMs = 0L
    for (i in segmentDurationsMs.indices) {
        val dur = segmentDurationsMs[i].coerceAtLeast(0L)
        val segStart = cursorMs
        val segEnd = cursorMs + dur
        // 与区间 [safeStart, safeEnd] 有交集的分片都保留（含边界所在分片）
        if (segEnd > safeStart && segStart <= safeEnd) {
            result += i
        } else if (dur == 0L && segStart in safeStart..safeEnd) {
            result += i
        }
        cursorMs = segEnd
    }
    if (result.isEmpty() && safeStart <= cursorMs) {
        result += segmentDurationsMs.lastIndex
    }
    return result
}
