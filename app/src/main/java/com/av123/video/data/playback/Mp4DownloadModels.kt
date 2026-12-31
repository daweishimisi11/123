package com.av123.video.data.playback

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Episode
import com.av123.video.data.model.Video
import com.av123.video.data.source.GuruParsers
import kotlinx.serialization.Serializable
import java.io.File
import java.security.MessageDigest

/** 独立 MP4 整片离线下载目录名（位于 `filesDir/` 下，不受自动缓存配额与一键清理影响） */
const val MP4_DOWNLOAD_DIR_NAME = "offline-mp4"

/** 独立 MP4 下载任务持久化索引文件名 */
const val MP4_DOWNLOAD_INDEX_FILE_NAME = "mp4-downloads-index.json"

internal const val MP4_WRONG_IP_MESSAGE = "当前 IP 与视频链接授权不匹配，请尝试切换清晰度或网络环境"

/** 默认单个分片最小字节数（256 KiB），避免小文件被切出过多无意义分片 */
internal const val DEFAULT_MIN_MP4_SEGMENT_BYTES = 256L * 1024L

/** 单个 MP4 多线程下载分片的区间与已落盘进度（闭区间 `[start, end]`） */
@Serializable
data class Mp4SegmentState(
    val index: Int,
    val start: Long,
    val end: Long,
    val downloaded: Long = 0L,
    val completed: Boolean = false
) {
    val totalBytes: Long
        get() = if (end >= start) (end - start + 1L) else 0L

    val remainingBytes: Long
        get() = if (completed) 0L else (totalBytes - downloaded).coerceAtLeast(0L)

    val nextOffset: Long
        get() = (start + downloaded).coerceAtMost(end + 1L)
}

/** 单条 MP4 整片下载任务持久化记录 */
@Serializable
data class Mp4DownloadEntry(
    val taskKey: String,
    val videoId: String,
    val rawVideoId: String,
    val siteId: String = DEFAULT_SITE_ID,
    val episodeIndex: Int = 0,
    val episodeLabel: String = "",
    val episodeCount: Int = 1,
    val title: String,
    val code: String = "",
    val coverUrl: String = "",
    val fallbackCoverUrl: String = "",
    val isManualCover: Boolean = false,
    val sourcePageUrl: String = "",
    val detailPath: String = "",
    val fileName: String,
    val totalBytes: Long = -1L,
    val downloadedBytes: Long = 0L,
    val status: OfflineDownloadStatus = OfflineDownloadStatus.DOWNLOADING,
    val errorMessage: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val createdAtMs: Long = updatedAtMs,
    val durationText: String = "",
    val threadCount: Int = 1,
    val segments: List<Mp4SegmentState> = emptyList()
) {
    /** 转为通用任务模型供下载页、详情页与个人页统一展示 */
    fun toOfflineDownloadTask(): OfflineDownloadTask = OfflineDownloadTask(
        taskKey = taskKey,
        videoId = videoId,
        episodeIndex = episodeIndex,
        title = title,
        mode = OfflineDownloadMode.FULL_EPISODE,
        completedSegments = if (status == OfflineDownloadStatus.COMPLETED) {
            segments.size.coerceAtLeast(1)
        } else if (segments.isNotEmpty()) {
            segments.count { it.completed }
        } else {
            0
        },
        totalSegments = segments.size.coerceAtLeast(1),
        bytesDownloaded = downloadedBytes.coerceAtLeast(0L),
        status = status,
        errorMessage = errorMessage,
        siteId = siteId,
        rawVideoId = rawVideoId,
        code = code,
        coverUrl = coverUrl,
        episodeLabel = episodeLabel,
        episodeCount = episodeCount.coerceAtLeast(1),
        updatedAtMs = updatedAtMs,
        createdAtMs = if (createdAtMs > 0L) createdAtMs else updatedAtMs,
        fallbackCoverUrl = fallbackCoverUrl,
        isCoverResolvedFromPeer = false,
        isManualCover = isManualCover,
        totalBytes = totalBytes.coerceAtLeast(0L),
        isByteProgress = true,
        durationText = durationText,
        threadCount = threadCount.coerceAtLeast(1)
    )

    /** 构造最小 Video 快照，供进程重启续传时重新解析最新播放地址与匹配清晰度档位 */
    fun toVideoSnapshot(): Video {
        val count = maxOf(episodeCount, episodeIndex + 1).coerceAtLeast(1)
        val episodes = List(count) { idx ->
            Episode(
                name = if (idx == episodeIndex) episodeLabel else "",
                url = ""
            )
        }
        return Video(
            id = rawVideoId,
            title = title,
            category = "",
            code = code,
            coverUrl = coverUrl,
            fallbackCoverUrl = fallbackCoverUrl,
            siteId = siteId,
            sourcePageUrl = sourcePageUrl,
            detailPath = detailPath,
            episodes = episodes,
            isManualCover = isManualCover,
            durationText = durationText
        )
    }

    /** 将已完成的 MP4 文件映射为存储明细与离线列表通用的展示条目 */
    fun toCachedVideoMedia(actualBytes: Long): CachedVideoMedia = CachedVideoMedia(
        videoId = videoId,
        episodeIndex = episodeIndex,
        episodeCount = episodeCount.coerceAtLeast(1),
        episodeLabel = episodeLabel,
        title = title,
        code = code,
        coverUrl = coverUrl,
        bytes = actualBytes.coerceAtLeast(0L),
        autoBytes = 0L,
        offlineBytes = actualBytes.coerceAtLeast(0L),
        segmentCount = 1,
        totalSegments = 1,
        coverageFraction = 1f,
        coverageSlots = emptyList(),
        isPinned = true,
        hasOfflineManifest = true,
        lastCachedAt = updatedAtMs,
        siteId = siteId,
        rawVideoId = rawVideoId,
        fallbackCoverUrl = fallbackCoverUrl,
        isCoverResolvedFromPeer = false,
        isManualCover = isManualCover,
        kind = KIND_DOWNLOAD,
        isMp4File = true,
        durationText = durationText
    )
}

/** 持久化索引文件根结构 */
@Serializable
internal data class Mp4DownloadIndexSnapshot(
    val schemaVersion: Int = 1,
    val entries: List<Mp4DownloadEntry> = emptyList()
)

/** HTTP `Content-Range` 响应头解析结果 */
internal data class ParsedContentRange(
    val start: Long,
    val end: Long,
    val total: Long
)

/** Range 续传响应处理动作 */
internal enum class Mp4RangeResponseAction {
    APPEND,
    RESTART_FROM_ZERO,
    ALREADY_COMPLETE,
    INVALID_RANGE
}

private val CONTENT_RANGE_BYTES_REGEX = Regex(
    pattern = """^bytes\s+(\d+)-(\d+)/(\d+|\*)$""",
    option = RegexOption.IGNORE_CASE
)
private val CONTENT_RANGE_UNSAT_REGEX = Regex(
    pattern = """^bytes\s+\*/(\d+)$""",
    option = RegexOption.IGNORE_CASE
)

internal fun parseContentRangeHeader(header: String?): ParsedContentRange? {
    val clean = header?.trim().orEmpty()
    if (clean.isEmpty()) return null
    CONTENT_RANGE_BYTES_REGEX.matchEntire(clean)?.let { match ->
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        if (start < 0L || end < start) return null
        val total = if (match.groupValues[3] == "*") -1L else (match.groupValues[3].toLongOrNull() ?: -1L)
        return ParsedContentRange(start = start, end = end, total = total)
    }
    CONTENT_RANGE_UNSAT_REGEX.matchEntire(clean)?.let { match ->
        val total = match.groupValues[1].toLongOrNull() ?: return null
        return ParsedContentRange(start = -1L, end = -1L, total = total)
    }
    return null
}

internal fun decideMp4RangeAction(
    httpCode: Int,
    requestedOffset: Long,
    contentRange: ParsedContentRange?
): Mp4RangeResponseAction = when (httpCode) {
    206 -> {
        if (contentRange != null && contentRange.start == requestedOffset) {
            Mp4RangeResponseAction.APPEND
        } else {
            Mp4RangeResponseAction.INVALID_RANGE
        }
    }
    200 -> Mp4RangeResponseAction.RESTART_FROM_ZERO
    416 -> {
        if (contentRange != null && contentRange.total > 0L && requestedOffset == contentRange.total) {
            Mp4RangeResponseAction.ALREADY_COMPLETE
        } else {
            Mp4RangeResponseAction.RESTART_FROM_ZERO
        }
    }
    else -> Mp4RangeResponseAction.INVALID_RANGE
}

internal fun buildMp4FileName(taskKey: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(taskKey.toByteArray(Charsets.UTF_8))
    val hex = buildString(24) {
        for (i in 0 until 12) {
            val b = digest[i].toInt() and 0xFF
            append("0123456789abcdef"[b ushr 4])
            append("0123456789abcdef"[b and 0x0F])
        }
    }
    return "$hex.mp4"
}

internal fun isMp4WrongIpError(httpCode: Int, bodySnippet: String): Boolean =
    GuruParsers.isWrongIpResponse(httpCode, bodySnippet)

/** 在线 MP4 Range 缓存复用与去重桥接接口（无 Android Context 依赖，便于纯 JVM 单测注入） */
interface Mp4OnlineCacheBridge {
    fun cacheKeyFor(uriString: String, video: Video, episodeIndex: Int): String
    fun hasPotentialCache(cacheKey: String): Boolean
    fun cachedContiguousIntervals(cacheKey: String, expectedTotalLength: Long): List<ByteInterval>
    fun copyRangeToFile(
        cacheKey: String,
        expectedTotalLength: Long,
        start: Long,
        endExclusive: Long,
        destFile: File
    ): Boolean
    fun removeVideo(storageVideoKey: String)
}

/**
 * 将完整字节长度 `[0, totalBytes - 1]` 切分为若干连续无重叠的闭区间分片：
 * - 若文件小于 `minSegmentBytes * 2` 或请求线程数 `<= 1`，返回空列表（走单线程）；
 * - 否则按 `min(requestedThreads, totalBytes / minSegmentBytes)` 均匀切分，余数归入最后一片。
 */
internal fun planMp4Segments(
    totalBytes: Long,
    requestedThreads: Int,
    minSegmentBytes: Long = DEFAULT_MIN_MP4_SEGMENT_BYTES
): List<Mp4SegmentState> {
    if (totalBytes <= 0L || requestedThreads <= 1) return emptyList()
    val safeMin = minSegmentBytes.coerceAtLeast(1L)
    val maxSegmentsBySize = (totalBytes / safeMin).toInt().coerceAtLeast(1)
    val count = minOf(requestedThreads, maxSegmentsBySize)
    if (count <= 1) return emptyList()
    val baseSize = totalBytes / count
    var offset = 0L
    return List(count) { idx ->
        val end = if (idx == count - 1) totalBytes - 1L else offset + baseSize - 1L
        val seg = Mp4SegmentState(index = idx, start = offset, end = end)
        offset = end + 1L
        seg
    }
}

/**
 * 结合在线 MP4 缓存已命中的连续半开区间规划下载分片：
 * - 先合并并裁剪 [cachedIntervals] 至 `[0, totalBytes)`，再用 [subtractByteIntervals] 得出剩余空洞；
 * - 命中区间作为独立预填分片返回其索引集合（零网络请求，后续直接从缓存安全拷贝到 `.part.{index}`）；
 * - 剩余空洞按 [requestedThreads] 均匀切分（单线程模式每个空洞保持完整一段）；
 * - 最终全部分片严格连续覆盖 `[0, totalBytes - 1]`，可直接沿用现有 `.merge` 原子合并流程；
 * - 若不存在有效缓存区间，则退化为 [planMp4Segments] 并返回空缓存索引集合。
 */
internal fun planMp4SegmentsWithCache(
    totalBytes: Long,
    requestedThreads: Int,
    cachedIntervals: List<ByteInterval>,
    minSegmentBytes: Long = DEFAULT_MIN_MP4_SEGMENT_BYTES
): Pair<List<Mp4SegmentState>, Set<Int>> {
    if (totalBytes <= 0L) return emptyList<Mp4SegmentState>() to emptySet()
    val clampedCached = mergeContiguousByteIntervals(
        cachedIntervals.mapNotNull { interval ->
            val s = interval.start.coerceAtLeast(0L)
            val e = interval.end.coerceAtMost(totalBytes)
            if (e > s) ByteInterval(s, e) else null
        }
    )
    if (clampedCached.isEmpty()) {
        return planMp4Segments(totalBytes, requestedThreads, minSegmentBytes) to emptySet()
    }

    val safeMin = minSegmentBytes.coerceAtLeast(1L)
    val safeThreads = requestedThreads.coerceAtLeast(1)
    val holes = subtractByteIntervals(ByteInterval(0L, totalBytes), clampedCached)
    val networkChunks = ArrayList<ByteInterval>()
    when {
        holes.isEmpty() -> Unit
        safeThreads <= 1 -> networkChunks += holes
        holes.size == 1 -> {
            val hole = holes[0]
            val sub = planMp4Segments(hole.length, safeThreads, safeMin)
            if (sub.isEmpty()) {
                networkChunks += hole
            } else {
                sub.forEach { seg ->
                    networkChunks += ByteInterval(hole.start + seg.start, hole.start + seg.end + 1L)
                }
            }
        }
        else -> {
            val alloc = IntArray(holes.size) { 1 }
            var remainingExtra = (safeThreads - holes.size).coerceAtLeast(0)
            while (remainingExtra > 0) {
                var bestIdx = -1
                var bestScore = 0L
                for (i in holes.indices) {
                    val nextParts = alloc[i] + 1
                    val avgSize = holes[i].length / nextParts
                    if (avgSize >= safeMin && avgSize > bestScore) {
                        bestScore = avgSize
                        bestIdx = i
                    }
                }
                if (bestIdx == -1) break
                alloc[bestIdx]++
                remainingExtra--
            }
            for (i in holes.indices) {
                val hole = holes[i]
                val parts = alloc[i]
                if (parts <= 1) {
                    networkChunks += hole
                } else {
                    val baseSize = hole.length / parts
                    var offset = hole.start
                    for (p in 0 until parts) {
                        val end = if (p == parts - 1) hole.end else offset + baseSize
                        networkChunks += ByteInterval(offset, end)
                        offset = end
                    }
                }
            }
        }
    }

    data class TaggedInterval(val interval: ByteInterval, val isCached: Boolean)
    val combined = ArrayList<TaggedInterval>(clampedCached.size + networkChunks.size)
    clampedCached.forEach { combined += TaggedInterval(it, isCached = true) }
    networkChunks.forEach { combined += TaggedInterval(it, isCached = false) }
    combined.sortBy { it.interval.start }

    val cachedIndices = LinkedHashSet<Int>()
    val segments = combined.mapIndexed { idx, tagged ->
        if (tagged.isCached) cachedIndices += idx
        Mp4SegmentState(
            index = idx,
            start = tagged.interval.start,
            end = tagged.interval.end - 1L
        )
    }
    return segments to cachedIndices
}

/**
 * 进程重启时对持久化 MP4 下载索引与磁盘文件做一致性对账：
 * - 已完成条目：仅保留磁盘 `.mp4` 确实存在且非空的记录，并同步真实文件大小；
 * - 下载中/暂停/失败条目：若 `.mp4` 已完成落盘（如 rename 后进程被杀）则直接升格为 `COMPLETED`；
 *   否则将残留的 `DOWNLOADING` 安全转为 `PAUSED`，并以 `.part` 或各分片 `.part.{index}` 实际字节数覆盖进度。
 */
internal fun reconcileMp4EntriesOnStartup(
    entries: List<Mp4DownloadEntry>,
    fileLengthProvider: (fileName: String) -> Long,
    partLengthProvider: (fileName: String) -> Long,
    segmentPartLengthProvider: (fileName: String, segmentIndex: Int) -> Long = { _, _ -> 0L }
): List<Mp4DownloadEntry> = entries.mapNotNull { entry ->
    if (entry.status == OfflineDownloadStatus.CANCELLED || entry.fileName.isBlank()) {
        return@mapNotNull null
    }
    val finalLen = fileLengthProvider(entry.fileName)
    if (finalLen > 0L) {
        return@mapNotNull entry.copy(
            status = OfflineDownloadStatus.COMPLETED,
            downloadedBytes = finalLen,
            totalBytes = finalLen,
            errorMessage = null,
            segments = emptyList()
        )
    }
    if (entry.status == OfflineDownloadStatus.COMPLETED) {
        return@mapNotNull null
    }
    val nextStatus = if (entry.status == OfflineDownloadStatus.DOWNLOADING) {
        OfflineDownloadStatus.PAUSED
    } else {
        entry.status
    }
    if (entry.segments.isNotEmpty()) {
        val reconciledSegments = entry.segments.map { seg ->
            val maxLen = seg.totalBytes
            val diskLen = segmentPartLengthProvider(entry.fileName, seg.index).coerceIn(0L, maxLen)
            seg.copy(
                downloaded = diskLen,
                completed = maxLen > 0L && diskLen == maxLen
            )
        }
        entry.copy(
            status = nextStatus,
            downloadedBytes = reconciledSegments.sumOf { it.downloaded },
            segments = reconciledSegments
        )
    } else {
        val partLen = partLengthProvider(entry.fileName).coerceAtLeast(0L)
        entry.copy(
            status = nextStatus,
            downloadedBytes = partLen
        )
    }
}
