package com.av123.video.data.playback

import kotlinx.serialization.Serializable
import java.security.MessageDigest

/** 独立在线 MP4 字节块 Range 缓存目录名（位于 `cacheDir/` 下，与 `exo-media` 和 `filesDir/offline-mp4` 彻底隔离） */
const val MP4_RANGE_CACHE_DIR_NAME = "mp4-range-cache"

/** 独立在线 MP4 Range 缓存索引文件名 */
const val MP4_RANGE_CACHE_INDEX_FILE_NAME = "mp4-range-cache-index.json"

/** 单次流式写盘分块目标大小（4 MiB），对齐 4KiB/16KiB 内存页与 2 MiB F2FS Segment，moov 单块覆盖且 fsync 次数降至 1/4 */
const val DEFAULT_MP4_RANGE_BLOCK_BYTES: Int = 4 * 1024 * 1024

/** 允许落盘的最小块大小（与 [DEFAULT_MP4_RANGE_BLOCK_BYTES] 齐平为 4 MiB，仅满块或真实 EOF 才落盘，杜绝碎文件） */
const val DEFAULT_MP4_RANGE_MIN_FLUSH_BYTES: Int = DEFAULT_MP4_RANGE_BLOCK_BYTES

/** 独立在线 MP4 Range 缓存池默认容量上限（1.0 GB） */
const val DEFAULT_MP4_RANGE_CACHE_BYTES: Long = 1L * 1024L * 1024L * 1024L

/** 独立在线 MP4 Range 缓存池最小容量上限（100 MiB） */
const val MIN_MP4_RANGE_CACHE_BYTES: Long = 100L * 1024L * 1024L

/** 半开字节区间 `[start, end)` */
@Serializable
data class ByteInterval(
    val start: Long,
    val end: Long
) {
    val length: Long
        get() = (end - start).coerceAtLeast(0L)
}

/** 单个已落盘的 MP4 字节块元数据（对应 `<entryId>/<start>-<end>.blk`，磁盘字节严格等于 `end - start`） */
@Serializable
data class Mp4RangeSpan(
    val start: Long,
    val end: Long,
    val fileName: String,
    val lastTouchMs: Long = 0L
) {
    val length: Long
        get() = (end - start).coerceAtLeast(0L)

    fun toInterval(): ByteInterval = ByteInterval(start = start, end = end)
}

/** 单个缓存键（影片 + 档位，已剥离时效参数）的稀疏字节块条目 */
@Serializable
data class Mp4RangeCacheEntry(
    val cacheKey: String,
    val entryId: String,
    val videoId: String = "",
    val siteId: String = "",
    val episodeIndex: Int = 0,
    val title: String = "",
    val code: String = "",
    val coverUrl: String = "",
    val totalLength: Long = -1L,
    val spans: List<Mp4RangeSpan> = emptyList(),
    val lastTouchMs: Long = 0L
) {
    val cachedBytes: Long
        get() = spans.sumOf { it.length }
}

/** 持久化元数据快照 */
@Serializable
internal data class Mp4RangeCacheIndexSnapshot(
    val schemaVersion: Int = 1,
    val entries: List<Mp4RangeCacheEntry> = emptyList()
)

/** 创建/更新条目时透传的业务元信息 */
data class Mp4RangeEntryMeta(
    val cacheKey: String,
    val videoId: String = "",
    val siteId: String = "",
    val episodeIndex: Int = 0,
    val title: String = "",
    val code: String = "",
    val coverUrl: String = ""
)

/** 在线 MP4 Range 缓存池统计快照 */
data class Mp4RangeCacheStats(
    val totalBytes: Long = 0L,
    val spanCount: Int = 0,
    val entryCount: Int = 0,
    val clearable: Boolean = true
)

/** 生成稳定的目录 ID（SHA-256 前 24 位十六进制） */
internal fun hashMp4RangeEntryId(cacheKey: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(cacheKey.toByteArray(Charsets.UTF_8))
    return buildString(24) {
        for (i in 0 until 12) {
            val b = digest[i].toInt() and 0xFF
            append("0123456789abcdef"[b ushr 4])
            append("0123456789abcdef"[b and 0x0F])
        }
    }
}

internal fun buildMp4RangeSpanFileName(start: Long, end: Long): String = "$start-$end.blk"

/**
 * 从 [candidate] 中减去已有区间集合 [existing]，返回互不重叠、按 `start` 升序排列的未缓存子区间。
 * 保证同一条目内所有落盘 `.blk` 严格两两不相交。
 */
internal fun subtractByteIntervals(
    candidate: ByteInterval,
    existing: List<ByteInterval>
): List<ByteInterval> {
    if (candidate.end <= candidate.start) return emptyList()
    if (existing.isEmpty()) return listOf(candidate)
    val sorted = existing
        .filter { it.end > candidate.start && it.start < candidate.end }
        .sortedBy { it.start }
    if (sorted.isEmpty()) return listOf(candidate)

    val result = ArrayList<ByteInterval>()
    var cursor = candidate.start
    for (interval in sorted) {
        if (interval.start > cursor) {
            result += ByteInterval(start = cursor, end = interval.start.coerceAtMost(candidate.end))
        }
        if (interval.end > cursor) {
            cursor = interval.end
        }
        if (cursor >= candidate.end) break
    }
    if (cursor < candidate.end) {
        result += ByteInterval(start = cursor, end = candidate.end)
    }
    return result
}

/**
 * 将一组半开字节区间 `[start, end)` 按 `start` 排序并合并相邻或重叠区间，
 * 返回互不重叠、按升序排列的最大连续区间列表。
 */
internal fun mergeContiguousByteIntervals(intervals: List<ByteInterval>): List<ByteInterval> {
    if (intervals.isEmpty()) return emptyList()
    val sorted = intervals
        .filter { it.end > it.start }
        .sortedBy { it.start }
    if (sorted.isEmpty()) return emptyList()

    val merged = ArrayList<ByteInterval>(sorted.size)
    var curStart = sorted[0].start
    var curEnd = sorted[0].end
    for (i in 1 until sorted.size) {
        val next = sorted[i]
        if (next.start <= curEnd) {
            if (next.end > curEnd) curEnd = next.end
        } else {
            merged += ByteInterval(start = curStart, end = curEnd)
            curStart = next.start
            curEnd = next.end
        }
    }
    merged += ByteInterval(start = curStart, end = curEnd)
    return merged
}

/** 查找覆盖字节位置 [offset] 的缓存块（要求 `start <= offset < end`） */
internal fun findCoveringSpan(spans: List<Mp4RangeSpan>, offset: Long): Mp4RangeSpan? {
    if (offset < 0L || spans.isEmpty()) return null
    return spans.firstOrNull { offset >= it.start && offset < it.end }
}

/** 查找严格位于 [offset] 之后的最近缓存块起始位置，用于裁剪上游 Range 避免重复拉取 */
internal fun findNextSpanStartAfter(spans: List<Mp4RangeSpan>, offset: Long): Long? {
    if (spans.isEmpty()) return null
    var best: Long? = null
    for (span in spans) {
        if (span.start > offset && (best == null || span.start < best)) {
            best = span.start
        }
    }
    return best
}

/**
 * 块级 LRU 淘汰选择：优先淘汰非 [protectedEntryId] 的最久未访问块；
 * 若排除保护条目后仍超过 [maxBytes]，再回退到包含保护条目的最久未访问块，确保上限严格生效。
 */
internal fun selectMp4RangeSpansToEvict(
    entries: List<Mp4RangeCacheEntry>,
    maxBytes: Long,
    protectedEntryId: String? = null
): List<Pair<String, Mp4RangeSpan>> {
    val safeLimit = maxBytes.coerceAtLeast(0L)
    val allSpans = ArrayList<Pair<String, Mp4RangeSpan>>()
    var total = 0L
    for (entry in entries) {
        for (span in entry.spans) {
            allSpans += entry.entryId to span
            total += span.length
        }
    }
    if (total <= safeLimit || allSpans.isEmpty()) return emptyList()

    val evicted = ArrayList<Pair<String, Mp4RangeSpan>>()
    var remaining = total

    val nonProtected = if (protectedEntryId.isNullOrBlank()) {
        allSpans
    } else {
        allSpans.filter { it.first != protectedEntryId }
    }
    val nonProtectedEvicted = selectLruItemsToEvict(
        items = nonProtected,
        currentBytes = remaining,
        maxBytes = safeLimit,
        lengthOf = { it.second.length },
        lastTouchOf = { it.second.lastTouchMs }
    )
    for (pair in nonProtectedEvicted) {
        evicted += pair
        remaining = (remaining - pair.second.length).coerceAtLeast(0L)
    }
    if (remaining <= safeLimit || protectedEntryId.isNullOrBlank()) return evicted

    val protectedOnly = allSpans.filter { it.first == protectedEntryId }
    val protectedEvicted = selectLruItemsToEvict(
        items = protectedOnly,
        currentBytes = remaining,
        maxBytes = safeLimit,
        lengthOf = { it.second.length },
        lastTouchOf = { it.second.lastTouchMs }
    )
    evicted += protectedEvicted
    return evicted
}

/**
 * 启动时对账索引与磁盘文件：
 * - 丢弃磁盘不存在或长度与 `end - start` 不匹配的坏块；
 * - 对同条目重叠块按 `start` 去重（保留较新或较长块）；
 * - 丢弃没有任何有效块的空条目。
 */
internal fun reconcileMp4RangeEntriesOnStartup(
    entries: List<Mp4RangeCacheEntry>,
    spanLengthProvider: (entryId: String, fileName: String) -> Long
): List<Mp4RangeCacheEntry> = entries.mapNotNull { entry ->
    if (entry.entryId.isBlank() || entry.cacheKey.isBlank()) return@mapNotNull null
    val validSpans = entry.spans
        .filter { span ->
            span.fileName.isNotBlank() &&
                span.start >= 0L &&
                span.end > span.start &&
                spanLengthProvider(entry.entryId, span.fileName) == span.length
        }
        .sortedWith(compareBy<Mp4RangeSpan> { it.start }.thenByDescending { it.length })
    if (validSpans.isEmpty()) return@mapNotNull null

    val disjoint = ArrayList<Mp4RangeSpan>(validSpans.size)
    var lastEnd = 0L
    for (span in validSpans) {
        if (span.start < lastEnd) continue
        disjoint += span
        lastEnd = span.end
    }
    if (disjoint.isEmpty()) return@mapNotNull null
    entry.copy(
        spans = disjoint,
        lastTouchMs = maxOf(entry.lastTouchMs, disjoint.maxOf { it.lastTouchMs })
    )
}
