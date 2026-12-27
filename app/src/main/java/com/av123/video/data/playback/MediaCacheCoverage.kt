package com.av123.video.data.playback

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
