package com.av123.video.data.playback

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 与视频分片缓存关联的影片信息快照：
 * 用于在「存储空间 → 视频分片」按影片归类展示并支持按视频单独清理。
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

/** 存储空间明细页展示的单部已缓存视频占用汇总 */
data class CachedVideoMedia(
    val videoId: String,
    val title: String,
    val code: String,
    val coverUrl: String,
    val bytes: Long,
    val segmentCount: Int,
    val lastCachedAt: Long
) {
    val isKnownVideo: Boolean get() = videoId.isNotBlank()
}

@Serializable
private data class StoredMediaVideoEntry(
    val title: String,
    val code: String = "",
    val coverUrl: String = "",
    val updatedAt: Long = 0L
)

@Serializable
private data class MediaCacheIndexSnapshot(
    val videos: Map<String, StoredMediaVideoEntry> = emptyMap(),
    val keyToVideo: Map<String, String> = emptyMap()
)

/**
 * 持久化 `cacheKey -> videoId` 与 `videoId -> 影片元数据` 的轻量索引，
 * 自动跟随 [SimpleCache] 的真实存活分片淘汰过期映射。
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

        videos[meta.videoId] = StoredMediaVideoEntry(
            title = resolvedTitle,
            code = resolvedCode,
            coverUrl = resolvedCover,
            updatedAt = nowMs
        )
        keyToVideo[cacheKey] = meta.videoId
        persistLocked()
    }

    /**
     * 结合 [SimpleCache] 当前真实存活分片统计（key -> (bytes, segmentCount)）生成视频汇总；
     * 顺带清理已被 LRU 淘汰的失效映射。
     */
    @Synchronized
    fun summarize(liveKeyStats: Map<String, Pair<Long, Int>>): List<CachedVideoMedia> {
        ensureLoadedLocked()
        var dirty = false
        val keyIter = keyToVideo.entries.iterator()
        while (keyIter.hasNext()) {
            val entry = keyIter.next()
            if (entry.key !in liveKeyStats) {
                keyIter.remove()
                dirty = true
            }
        }
        val activeVideoIds = keyToVideo.values.toHashSet()
        val videoIter = videos.keys.iterator()
        while (videoIter.hasNext()) {
            if (videoIter.next() !in activeVideoIds) {
                videoIter.remove()
                dirty = true
            }
        }
        if (dirty) persistLocked()

        val bytesByVideo = HashMap<String, Long>()
        val countByVideo = HashMap<String, Int>()
        var unattributedBytes = 0L
        var unattributedCount = 0

        for ((key, stats) in liveKeyStats) {
            val (bytes, segs) = stats
            if (bytes <= 0L && segs <= 0) continue
            val videoId = keyToVideo[key]
            if (videoId != null && videoId in videos) {
                bytesByVideo[videoId] = (bytesByVideo[videoId] ?: 0L) + bytes
                countByVideo[videoId] = (countByVideo[videoId] ?: 0) + segs
            } else {
                unattributedBytes += bytes
                unattributedCount += segs
            }
        }

        val items = bytesByVideo.entries.mapNotNull { (videoId, bytes) ->
            val entry = videos[videoId] ?: return@mapNotNull null
            CachedVideoMedia(
                videoId = videoId,
                title = entry.title.ifBlank { videoId },
                code = entry.code,
                coverUrl = entry.coverUrl,
                bytes = bytes,
                segmentCount = countByVideo[videoId] ?: 0,
                lastCachedAt = entry.updatedAt
            )
        }.sortedWith(
            compareByDescending<CachedVideoMedia> { it.bytes }
                .thenByDescending { it.lastCachedAt }
        ).toMutableList()

        if (unattributedBytes > 0L || unattributedCount > 0) {
            items += CachedVideoMedia(
                videoId = "",
                title = "",
                code = "",
                coverUrl = "",
                bytes = unattributedBytes,
                segmentCount = unattributedCount,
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

    @Synchronized
    fun clear() {
        loaded = true
        videos.clear()
        keyToVideo.clear()
        runCatching {
            if (indexFile.exists()) indexFile.delete()
        }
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
