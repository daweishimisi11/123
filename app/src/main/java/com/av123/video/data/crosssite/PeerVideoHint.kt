package com.av123.video.data.crosssite

import com.av123.video.data.db.AppJson
import com.av123.video.data.db.PeerVideoHintEntity
import com.av123.video.data.model.VideoVersionLink
import kotlinx.serialization.builtins.ListSerializer

/** 正向提示 TTL：对齐 cover_mappings 正向缓存（30 天） */
const val PEER_HINT_POSITIVE_TTL_MS = 30L * 24L * 60L * 60L * 1000L

/** 负向提示 TTL：对齐 cover_mappings 负缓存（12 小时） */
const val PEER_HINT_NEGATIVE_TTL_MS = 12L * 60L * 60L * 1000L

const val PEER_HINT_STATUS_HIT = "hit"
const val PEER_HINT_STATUS_MISS = "miss"

/**
 * 跨站对端详情轻量提示（纯领域模型，供 data/crosssite 各解析器消费，避免直接依赖 Room 实体）：
 * - `hit` 且 [hasDetailFields] = true：已解析对端主页面，synopsis/发布日期/alternateVersionsJson 为权威结果；
 * - `hit` 且 [hasDetailFields] = false：仅搜索卡片命中，已知对端 id/路径，详情字段待进入详情页补齐；
 * - `miss`：候选与搜索均确认无同编号。
 */
data class PeerVideoHint(
    val normalizedCode: String,
    val peerSiteId: String,
    val status: String,
    val hasDetailFields: Boolean = true,
    val peerVideoId: String = "",
    val peerDetailPath: String = "",
    val peerCode: String = "",
    val synopsis: String = "",
    val releaseDateLabel: String = "",
    val releaseDateValue: String = "",
    val alternateVersionsJson: String = "",
    val sourceSiteId: String = "",
    val sourceVideoId: String = "",
    val sourceDetailPath: String = "",
    val expiresAt: Long = 0L,
    val updatedAt: Long = 0L
) {
    val isHit: Boolean get() = status == PEER_HINT_STATUS_HIT
    val isMiss: Boolean get() = status == PEER_HINT_STATUS_MISS

    fun isExpired(nowMs: Long): Boolean = expiresAt <= nowMs
}

internal fun PeerVideoHintEntity.toModel(): PeerVideoHint = PeerVideoHint(
    normalizedCode = normalizedCode,
    peerSiteId = peerSiteId,
    status = status,
    hasDetailFields = hasDetailFields,
    peerVideoId = peerVideoId,
    peerDetailPath = peerDetailPath,
    peerCode = peerCode,
    synopsis = synopsis,
    releaseDateLabel = releaseDateLabel,
    releaseDateValue = releaseDateValue,
    alternateVersionsJson = alternateVersionsJson,
    sourceSiteId = sourceSiteId,
    sourceVideoId = sourceVideoId,
    sourceDetailPath = sourceDetailPath,
    expiresAt = expiresAt,
    updatedAt = updatedAt
)

internal fun PeerVideoHint.toEntity(): PeerVideoHintEntity = PeerVideoHintEntity(
    normalizedCode = normalizedCode,
    peerSiteId = peerSiteId,
    status = status,
    hasDetailFields = hasDetailFields,
    peerVideoId = peerVideoId,
    peerDetailPath = peerDetailPath,
    peerCode = peerCode,
    synopsis = synopsis,
    releaseDateLabel = releaseDateLabel,
    releaseDateValue = releaseDateValue,
    alternateVersionsJson = alternateVersionsJson,
    sourceSiteId = sourceSiteId,
    sourceVideoId = sourceVideoId,
    sourceDetailPath = sourceDetailPath,
    expiresAt = expiresAt,
    updatedAt = updatedAt
)

/** 安全解码对端 `alternateVersionsJson`，损坏/空串返回空列表 */
internal fun decodeAlternateVersions(json: String): List<VideoVersionLink> {
    if (json.isBlank()) return emptyList()
    return runCatching {
        AppJson.decodeFromString(ListSerializer(VideoVersionLink.serializer()), json)
    }.getOrDefault(emptyList())
}
