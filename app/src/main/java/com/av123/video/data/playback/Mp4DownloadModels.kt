package com.av123.video.data.playback

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Episode
import com.av123.video.data.model.Video
import com.av123.video.data.source.GuruParsers
import kotlinx.serialization.Serializable
import java.security.MessageDigest

/** 独立 MP4 整片离线下载目录名（位于 `filesDir/` 下，不受自动缓存配额与一键清理影响） */
const val MP4_DOWNLOAD_DIR_NAME = "offline-mp4"

/** 独立 MP4 下载任务持久化索引文件名 */
const val MP4_DOWNLOAD_INDEX_FILE_NAME = "mp4-downloads-index.json"

internal const val MP4_WRONG_IP_MESSAGE = "当前 IP 与视频链接授权不匹配，请尝试切换清晰度或网络环境"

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
    val durationText: String = ""
) {
    /** 转为通用任务模型供下载页、详情页与个人页统一展示 */
    fun toOfflineDownloadTask(): OfflineDownloadTask = OfflineDownloadTask(
        taskKey = taskKey,
        videoId = videoId,
        episodeIndex = episodeIndex,
        title = title,
        mode = OfflineDownloadMode.FULL_EPISODE,
        completedSegments = if (status == OfflineDownloadStatus.COMPLETED) 1 else 0,
        totalSegments = 1,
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
        fallbackCoverUrl = fallbackCoverUrl,
        isCoverResolvedFromPeer = false,
        isManualCover = isManualCover,
        totalBytes = totalBytes.coerceAtLeast(0L),
        isByteProgress = true,
        durationText = durationText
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

/**
 * 进程重启时对持久化 MP4 下载索引与磁盘文件做一致性对账：
 * - 已完成条目：仅保留磁盘 `.mp4` 确实存在且非空的记录，并同步真实文件大小；
 * - 下载中/暂停/失败条目：若 `.mp4` 已完成落盘（如 rename 后进程被杀）则直接升格为 `COMPLETED`；
 *   否则将残留的 `DOWNLOADING` 安全转为 `PAUSED`，并以 `.part` 实际字节数覆盖 `downloadedBytes`。
 */
internal fun reconcileMp4EntriesOnStartup(
    entries: List<Mp4DownloadEntry>,
    fileLengthProvider: (fileName: String) -> Long,
    partLengthProvider: (fileName: String) -> Long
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
            errorMessage = null
        )
    }
    if (entry.status == OfflineDownloadStatus.COMPLETED) {
        return@mapNotNull null
    }
    val partLen = partLengthProvider(entry.fileName).coerceAtLeast(0L)
    val nextStatus = if (entry.status == OfflineDownloadStatus.DOWNLOADING) {
        OfflineDownloadStatus.PAUSED
    } else {
        entry.status
    }
    entry.copy(
        status = nextStatus,
        downloadedBytes = partLen
    )
}
