package com.av123.video.data.playback

import com.av123.video.data.db.AppJson
import com.av123.video.data.model.Video
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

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
    val totalDurationMs: Long = 0L
)

/** 存储空间明细页展示的单部已缓存视频占用汇总 */
data class CachedVideoMedia(
    val videoId: String,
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
    val lastCachedAt: Long
) {
    val isKnownVideo: Boolean get() = videoId.isNotBlank()
    val coveragePercent: Int
        get() = if (totalSegments <= 0) 0 else (coverageFraction * 100f).toInt().coerceIn(0, 100)
}

@Serializable
private data class StoredMediaVideoEntry(
    val title: String,
    val code: String = "",
    val coverUrl: String = "",
    val updatedAt: Long = 0L,
    val pinned: Boolean = false,
    val videoJson: String = "",
    val manifests: Map<Int, MediaManifestSnapshot> = emptyMap()
)

@Serializable
private data class MediaCacheIndexSnapshot(
    val videos: Map<String, StoredMediaVideoEntry> = emptyMap(),
    val keyToVideo: Map<String, String> = emptyMap()
)

/**
 * 持久化 `cacheKey -> videoId`、`videoId -> 影片元数据/清单/离线快照` 的统一索引，
 * 自动跟随自动缓存池 (`exo-media`) 与离线保护池 (`offline-media`) 的真实存活分片淘汰过期映射。
 */
internal class MediaCacheIndexStore(private val indexFile: File) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private var loaded = false
    private val videos = LinkedHashMap<String, StoredMediaVideoEntry>()
    private val keyToVideo = LinkedHashMap<String, String>()

    @Synchronized
    fun record(
        cacheKey: String,
        meta: MediaCacheVideoMeta,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (cacheKey.isBlank() || meta.videoId.isBlank()) return
        ensureLoadedLocked()
        val existingEntry = videos[meta.videoId]
        val resolvedTitle = meta.title.ifBlank { existingEntry?.title.orEmpty() }
        val resolvedCode = meta.code.ifBlank { existingEntry?.code.orEmpty() }
        val resolvedCover = meta.coverUrl.ifBlank { existingEntry?.coverUrl.orEmpty() }
        val sameKey = keyToVideo[cacheKey] == meta.videoId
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
        val existing = videos[meta.videoId]
        val updatedManifests = existing?.manifests.orEmpty().toMutableMap()
        updatedManifests[manifest.episodeIndex] = manifest
        manifest.segmentKeys.forEach { segKey ->
            if (segKey.isNotBlank()) keyToVideo[segKey] = meta.videoId
        }
        videos[meta.videoId] = (existing ?: StoredMediaVideoEntry(title = meta.title)).copy(
            title = meta.title.ifBlank { existing?.title.orEmpty() },
            code = meta.code.ifBlank { existing?.code.orEmpty() },
            coverUrl = meta.coverUrl.ifBlank { existing?.coverUrl.orEmpty() },
            updatedAt = nowMs,
            manifests = updatedManifests
        )
        persistLocked()
    }

    @Synchronized
    fun saveOfflineVideo(video: Video, pinned: Boolean = true, nowMs: Long = System.currentTimeMillis()) {
        if (video.id.isBlank()) return
        ensureLoadedLocked()
        val existing = videos[video.id]
        val encoded = runCatching { AppJson.encodeToString(Video.serializer(), video) }.getOrNull().orEmpty()
        videos[video.id] = (existing ?: StoredMediaVideoEntry(title = video.title)).copy(
            title = video.title.ifBlank { existing?.title.orEmpty() },
            code = video.code.ifBlank { existing?.code.orEmpty() },
            coverUrl = video.coverUrl.ifBlank { existing?.coverUrl.orEmpty() },
            updatedAt = nowMs,
            pinned = existing?.pinned == true || pinned,
            videoJson = encoded.ifBlank { existing?.videoJson.orEmpty() }
        )
        persistLocked()
    }

    @Synchronized
    fun setPinned(videoId: String, pinned: Boolean) {
        if (videoId.isBlank()) return
        ensureLoadedLocked()
        val existing = videos[videoId] ?: return
        if (existing.pinned == pinned) return
        videos[videoId] = existing.copy(pinned = pinned)
        persistLocked()
    }

    @Synchronized
    fun isPinned(videoId: String): Boolean {
        if (videoId.isBlank()) return false
        ensureLoadedLocked()
        return videos[videoId]?.pinned == true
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

    @Synchronized
    fun isCoverUrlStillPinned(coverUrl: String, excludeVideoId: String = ""): Boolean {
        if (coverUrl.isBlank()) return false
        ensureLoadedLocked()
        return videos.any { (id, entry) ->
            id != excludeVideoId && entry.pinned && entry.coverUrl == coverUrl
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
        val activeVideoIds = keyToVideo.entries
            .asSequence()
            .filter { it.key in allLive }
            .map { it.value }
            .toHashSet()
        return activeVideoIds.filter { videoId ->
            val entry = videos[videoId] ?: return@filter false
            if (entry.manifests.isEmpty()) return@filter true
            entry.manifests.values.none { manifest ->
                manifest.segmentKeys.any { it in allLive }
            }
        }
    }

    @Synchronized
    fun getOfflineVideo(videoId: String): Video? {
        if (videoId.isBlank()) return null
        ensureLoadedLocked()
        val raw = videos[videoId]?.videoJson.orEmpty()
        if (raw.isBlank()) return null
        return runCatching { AppJson.decodeFromString(Video.serializer(), raw) }.getOrNull()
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

    /**
     * 结合自动池 (`exo-media`) 与离线保护池 (`offline-media`) 的真实存活分片统计生成视频汇总；
     * 顺带剪除两边都不再存在的失效映射。
     */
    @Synchronized
    fun summarize(
        autoKeyStats: Map<String, Pair<Long, Int>>,
        offlineKeyStats: Map<String, Pair<Long, Int>> = emptyMap()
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
                keyIter.remove()
                dirty = true
            }
        }
        val activeVideoIds = keyToVideo.values.toHashSet()
        val videoIter = videos.entries.iterator()
        while (videoIter.hasNext()) {
            val (videoId, entry) = videoIter.next()
            if (videoId !in activeVideoIds && !entry.pinned) {
                videoIter.remove()
                dirty = true
            }
        }
        if (dirty) persistLocked()

        val autoBytesByVideo = HashMap<String, Long>()
        val offlineBytesByVideo = HashMap<String, Long>()
        val countByVideo = HashMap<String, Int>()
        val offlineKeysByVideo = HashMap<String, MutableSet<String>>()
        val autoKeysByVideo = HashMap<String, MutableSet<String>>()
        var unattributedAutoBytes = 0L
        var unattributedOfflineBytes = 0L
        var unattributedCount = 0

        for ((key, stats) in autoKeyStats) {
            val (bytes, segs) = stats
            if (bytes <= 0L && segs <= 0) continue
            val videoId = keyToVideo[key]
            if (videoId != null && videoId in videos) {
                autoBytesByVideo[videoId] = (autoBytesByVideo[videoId] ?: 0L) + bytes
                countByVideo[videoId] = (countByVideo[videoId] ?: 0) + segs
                autoKeysByVideo.getOrPut(videoId) { HashSet() }.add(key)
            } else {
                unattributedAutoBytes += bytes
                unattributedCount += segs
            }
        }

        for ((key, stats) in offlineKeyStats) {
            val (bytes, segs) = stats
            if (bytes <= 0L && segs <= 0) continue
            val videoId = keyToVideo[key]
            if (videoId != null && videoId in videos) {
                offlineBytesByVideo[videoId] = (offlineBytesByVideo[videoId] ?: 0L) + bytes
                countByVideo[videoId] = (countByVideo[videoId] ?: 0) + segs
                offlineKeysByVideo.getOrPut(videoId) { HashSet() }.add(key)
            } else {
                unattributedOfflineBytes += bytes
                unattributedCount += segs
            }
        }

        val knownIds = LinkedHashSet<String>().apply {
            addAll(autoBytesByVideo.keys)
            addAll(offlineBytesByVideo.keys)
        }

        val items = knownIds.mapNotNull { videoId ->
            val entry = videos[videoId] ?: return@mapNotNull null
            val autoBytes = autoBytesByVideo[videoId] ?: 0L
            val offlineBytes = offlineBytesByVideo[videoId] ?: 0L
            val totalBytes = autoBytes + offlineBytes
            val isPinned = entry.pinned || offlineBytes > 0L
            val autoKeys = autoKeysByVideo[videoId].orEmpty()
            val offlineKeys = offlineKeysByVideo[videoId].orEmpty()

            val primaryManifest = selectPrimaryManifest(entry.manifests, autoKeys, offlineKeys)
            val orderedSegments = primaryManifest?.segmentKeys.orEmpty()
            val totalSegments = orderedSegments.size
            val cachedSegmentCount = if (orderedSegments.isNotEmpty()) {
                orderedSegments.count { it in autoKeys || it in offlineKeys }
            } else {
                countByVideo[videoId] ?: 0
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
            val hasOfflineManifest = entry.manifests.values.any { it.mediaPlaylistRaw.isNotBlank() }

            CachedVideoMedia(
                videoId = videoId,
                title = entry.title.ifBlank { videoId },
                code = entry.code,
                coverUrl = entry.coverUrl,
                bytes = totalBytes,
                autoBytes = autoBytes,
                offlineBytes = offlineBytes,
                segmentCount = cachedSegmentCount,
                totalSegments = totalSegments,
                coverageFraction = coverageFraction,
                coverageSlots = coverageSlots,
                isPinned = isPinned,
                hasOfflineManifest = hasOfflineManifest,
                lastCachedAt = entry.updatedAt
            )
        }.sortedWith(
            compareByDescending<CachedVideoMedia> { it.isPinned }
                .thenByDescending { it.bytes }
                .thenByDescending { it.lastCachedAt }
        ).toMutableList()

        val unattributedTotal = unattributedAutoBytes + unattributedOfflineBytes
        if (unattributedTotal > 0L || unattributedCount > 0) {
            items += CachedVideoMedia(
                videoId = "",
                title = "",
                code = "",
                coverUrl = "",
                bytes = unattributedTotal,
                autoBytes = unattributedAutoBytes,
                offlineBytes = unattributedOfflineBytes,
                segmentCount = unattributedCount,
                totalSegments = 0,
                coverageFraction = 0f,
                coverageSlots = emptyList(),
                isPinned = false,
                hasOfflineManifest = false,
                lastCachedAt = 0L
            )
        }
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
    fun removeVideo(videoId: String) {
        if (videoId.isBlank()) return
        ensureLoadedLocked()
        var changed = videos.remove(videoId) != null
        val iter = keyToVideo.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().value == videoId) {
                iter.remove()
                changed = true
            }
        }
        if (changed) persistLocked()
    }

    /** 仅清理自动池失效键，保留已被 Pin/离线保护的影片元数据 */
    @Synchronized
    fun clearAutoOnly(remainingOfflineKeys: Set<String>) {
        ensureLoadedLocked()
        val keyIter = keyToVideo.entries.iterator()
        while (keyIter.hasNext()) {
            val entry = keyIter.next()
            if (entry.key !in remainingOfflineKeys) {
                keyIter.remove()
            }
        }
        val activeVideoIds = keyToVideo.values.toHashSet()
        val videoIter = videos.entries.iterator()
        while (videoIter.hasNext()) {
            val (videoId, entry) = videoIter.next()
            if (videoId !in activeVideoIds && !entry.pinned) {
                videoIter.remove()
            }
        }
        persistLocked()
    }

    @Synchronized
    fun clearAll() {
        loaded = true
        videos.clear()
        keyToVideo.clear()
        runCatching {
            if (indexFile.exists()) indexFile.delete()
        }
    }

    private fun selectPrimaryManifest(
        manifests: Map<Int, MediaManifestSnapshot>,
        autoKeys: Set<String>,
        offlineKeys: Set<String>
    ): MediaManifestSnapshot? {
        if (manifests.isEmpty()) return null
        return manifests.values.maxByOrNull { m ->
            m.segmentKeys.count { it in autoKeys || it in offlineKeys }
        } ?: manifests.values.firstOrNull()
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        if (!indexFile.exists()) return
        runCatching {
            val snapshot = json.decodeFromString(
                MediaCacheIndexSnapshot.serializer(),
                indexFile.readText()
            )
            videos.putAll(snapshot.videos)
            keyToVideo.putAll(snapshot.keyToVideo)
        }
    }

    private fun persistLocked() {
        runCatching {
            indexFile.parentFile?.mkdirs()
            val temp = File(indexFile.parentFile, "${indexFile.name}.tmp")
            val payload = json.encodeToString(
                MediaCacheIndexSnapshot.serializer(),
                MediaCacheIndexSnapshot(
                    videos = videos.toMap(),
                    keyToVideo = keyToVideo.toMap()
                )
            )
            temp.writeText(payload)
            if (indexFile.exists()) indexFile.delete()
            if (!temp.renameTo(indexFile)) {
                indexFile.writeText(payload)
                temp.delete()
            }
        }
    }

    private companion object {
        const val TOUCH_THROTTLE_MS = 10_000L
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
