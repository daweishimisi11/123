package com.av123.video.data.playback

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.source.LTXJAV_SITE_ID
import kotlinx.serialization.Serializable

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
    val kind: String = KIND_CACHE,
    val isMp4File: Boolean = false,
    val durationText: String = ""
) {
    val isKnownVideo: Boolean get() = videoId.isNotBlank()
    val isManualDownload: Boolean get() = kind == KIND_DOWNLOAD
    val cacheItemKey: String get() = if (videoId.isBlank()) "" else "$videoId#$episodeIndex"
    val isStandard123Cover: Boolean
        get() = !isManualCover &&
            (siteId.trim().ifBlank { DEFAULT_SITE_ID } == DEFAULT_SITE_ID || isCoverResolvedFromPeer)
    val coveragePercent: Int
        get() = if (totalSegments <= 0) 0 else (coverageFraction * 100f).toInt().coerceIn(0, 100)
}

/** 孤儿缓存键对账结果：可归属的键已写回索引，剩余键需要调用方从缓存中物理删除 */
data class OrphanCacheKeyReconcileResult(
    val adoptedKeys: Set<String> = emptySet(),
    val orphanKeys: Set<String> = emptySet()
)
