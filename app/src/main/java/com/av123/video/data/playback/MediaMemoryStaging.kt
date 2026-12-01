package com.av123.video.data.playback

import kotlin.math.min

/** 内存临时缓冲上限（48 MB）：足够容纳起播后 1~2 分钟的 HLS 分片，达到落盘阈值后一次性转存至闪存 */
internal const val DEFAULT_MEMORY_STAGING_MAX_BYTES = 48L * 1024L * 1024L
internal const val DEFAULT_MEMORY_STAGING_MAX_ENTRY_BYTES = 24L * 1024L * 1024L
private const val MIN_MEMORY_STAGING_MAX_BYTES = 8L * 1024L * 1024L
internal const val DEFAULT_MEMORY_STAGING_MAX_MANIFESTS = 20

/** 按 JVM 可用堆上限动态钳制内存暂存上限（上限 48 MB、最低保底 8 MB），防止低配设备 OOM */
internal fun computeDefaultMemoryStagingMaxBytes(
    heapMaxBytes: Long = Runtime.getRuntime().maxMemory()
): Long {
    val bounded = if (heapMaxBytes > 0L && heapMaxBytes < Long.MAX_VALUE) {
        heapMaxBytes / 6L
    } else {
        DEFAULT_MEMORY_STAGING_MAX_BYTES
    }
    return minOf(
        DEFAULT_MEMORY_STAGING_MAX_BYTES,
        bounded.coerceAtLeast(MIN_MEMORY_STAGING_MAX_BYTES)
    )
}

internal data class StagedSliceKey(
    val cacheKey: String,
    val position: Long,
    val length: Long
)

internal data class StagedMediaChunk(
    val videoId: String,
    val episodeIndex: Int,
    val cacheKey: String,
    val uriString: String,
    val position: Long,
    val length: Long,
    val bytes: ByteArray,
    val videoMeta: MediaCacheVideoMeta? = null
)

internal data class StagedManifestEntry(
    val videoMeta: MediaCacheVideoMeta,
    val snapshot: MediaManifestSnapshot
)

internal data class DrainedVideoStaging(
    val manifests: List<StagedManifestEntry>,
    val chunks: List<StagedMediaChunk>
)

/**
 * 未达「真实观看」阈值前的纯内存临时缓存池：
 * - 详情页预加载与试看阶段只写这里，不落闪存、不写索引、不出现在存储空间列表；
 * - 播放达到阈值时通过 [drainVideo] 把已缓存的清单与分片零流量转存到 `exo-media`；
 * - 未达标就退出详情页时通过 [clearVideo] 释放内存，超过 [maxBytes] 时按 LRU 自动淘汰。
 */
internal class MemoryMediaStagingCache(
    private val maxBytes: Long = computeDefaultMemoryStagingMaxBytes(),
    private val maxEntryBytes: Long = DEFAULT_MEMORY_STAGING_MAX_ENTRY_BYTES,
    private val maxManifests: Int = DEFAULT_MEMORY_STAGING_MAX_MANIFESTS
) {
    private val chunks = LinkedHashMap<StagedSliceKey, StagedMediaChunk>(32, 0.75f, true)
    private val manifests = LinkedHashMap<Pair<String, Int>, StagedManifestEntry>(32, 0.75f, true)
    private var usedBytes: Long = 0L

    @Synchronized
    fun currentUsedBytes(): Long = usedBytes

    @Synchronized
    fun chunkCount(): Int = chunks.size

    @Synchronized
    fun manifestCount(): Int = manifests.size

    @Synchronized
    fun putManifest(meta: MediaCacheVideoMeta, snapshot: MediaManifestSnapshot) {
        if (meta.videoId.isBlank() || maxManifests <= 0) return
        manifests[meta.videoId to meta.episodeIndex] = StagedManifestEntry(
            videoMeta = meta,
            snapshot = snapshot
        )
        val iter = manifests.entries.iterator()
        while (manifests.size > maxManifests && iter.hasNext()) {
            iter.next()
            iter.remove()
        }
    }

    @Synchronized
    fun getManifest(videoId: String, episodeIndex: Int): MediaManifestSnapshot? {
        if (videoId.isBlank()) return null
        return manifests[videoId to episodeIndex]?.snapshot
    }

    @Synchronized
    fun putChunk(chunk: StagedMediaChunk): Boolean {
        if (chunk.cacheKey.isBlank() || chunk.bytes.isEmpty()) return false
        val size = chunk.bytes.size.toLong()
        if (size > maxBytes || size > maxEntryBytes) return false

        val sliceKey = StagedSliceKey(chunk.cacheKey, chunk.position, chunk.length)
        val previous = chunks.remove(sliceKey)
        if (previous != null) {
            usedBytes = (usedBytes - previous.bytes.size.toLong()).coerceAtLeast(0L)
        }
        chunks[sliceKey] = chunk
        usedBytes += size
        evictIfNeededLocked()
        return true
    }

    @Synchronized
    fun hasExactChunk(cacheKey: String, position: Long, length: Long): Boolean {
        if (cacheKey.isBlank()) return false
        return StagedSliceKey(cacheKey, position, length) in chunks
    }

    /**
     * 按 [cacheKey] 与区间读取内存中的暂存分片：
     * - 优先精确匹配 `(position, length)`；
     * - 否则若存有完整对象 `(0, -1)` 且请求起始偏移在范围内，则按范围切片返回。
     */
    @Synchronized
    fun readSlice(cacheKey: String, position: Long, length: Long): Pair<String, ByteArray>? {
        if (cacheKey.isBlank()) return null
        val exact = chunks[StagedSliceKey(cacheKey, position, length)]
        if (exact != null) {
            return exact.uriString to exact.bytes
        }
        val whole = chunks[StagedSliceKey(cacheKey, 0L, -1L)] ?: return null
        if (position < 0L || position >= whole.bytes.size.toLong()) return null
        val start = position.toInt()
        val end = if (length > 0L) {
            min(whole.bytes.size.toLong(), position + length).toInt()
        } else {
            whole.bytes.size
        }
        if (end <= start) return null
        val sliced = if (start == 0 && end == whole.bytes.size) {
            whole.bytes
        } else {
            whole.bytes.copyOfRange(start, end)
        }
        return whole.uriString to sliced
    }

    @Synchronized
    fun hasDataForVideo(videoId: String): Boolean {
        if (videoId.isBlank()) return false
        return manifests.keys.any { it.first == videoId } ||
            chunks.values.any { it.videoId == videoId }
    }

    @Synchronized
    fun drainVideo(videoId: String): DrainedVideoStaging {
        if (videoId.isBlank()) return DrainedVideoStaging(emptyList(), emptyList())
        val drainedManifests = ArrayList<StagedManifestEntry>()
        val manifestIter = manifests.entries.iterator()
        while (manifestIter.hasNext()) {
            val entry = manifestIter.next()
            if (entry.key.first == videoId) {
                drainedManifests += entry.value
                manifestIter.remove()
            }
        }

        val drainedChunks = ArrayList<StagedMediaChunk>()
        val chunkIter = chunks.entries.iterator()
        while (chunkIter.hasNext()) {
            val entry = chunkIter.next()
            if (entry.value.videoId == videoId) {
                drainedChunks += entry.value
                usedBytes = (usedBytes - entry.value.bytes.size.toLong()).coerceAtLeast(0L)
                chunkIter.remove()
            }
        }
        return DrainedVideoStaging(manifests = drainedManifests, chunks = drainedChunks)
    }

    @Synchronized
    fun clearVideo(videoId: String) {
        if (videoId.isBlank()) return
        manifests.keys.removeAll { it.first == videoId }
        val iter = chunks.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.value.videoId == videoId) {
                usedBytes = (usedBytes - entry.value.bytes.size.toLong()).coerceAtLeast(0L)
                iter.remove()
            }
        }
    }

    @Synchronized
    fun clearAll() {
        manifests.clear()
        chunks.clear()
        usedBytes = 0L
    }

    private fun evictIfNeededLocked() {
        val iter = chunks.entries.iterator()
        while (usedBytes > maxBytes && iter.hasNext()) {
            val eldest = iter.next()
            usedBytes = (usedBytes - eldest.value.bytes.size.toLong()).coerceAtLeast(0L)
            iter.remove()
        }
    }
}
