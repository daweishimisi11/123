package com.av123.video.data.crosssite

import com.av123.video.data.db.AppJson
import com.av123.video.data.db.PeerVideoHintDao
import com.av123.video.data.db.PeerVideoHintEntity
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoVersionLink
import com.av123.video.data.repository.isReleaseDateInfoRow
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import kotlinx.serialization.builtins.ListSerializer

/**
 * 跨站对端详情提示的统一写入入口（封面探测 / 详情协调器 / 详情增强共用）：
 * - 写入失败静默（不向上抛非取消异常），不影响封面/详情/版本主流程；
 * - 写入前均校验来源字段守卫，`sourceSiteId` 仅当来源站点为 LTX 且与对端站点不同才写入；
 * - 部分提示/负向提示不会降级覆盖已有的未过期完整 `hit`；
 * - 禁止在此路径执行全表 DELETE（过期清理由 [PeerVideoHintPruner] 冷启动/节流完成）。
 */
internal suspend fun writeFullPeerVideoHint(
    dao: PeerVideoHintDao?,
    normalizedCode: String,
    peerSiteId: String,
    peerVideo: Video,
    detailPath: String,
    sourceVideo: Video?,
    nowMs: Long,
    fallbackPeerVideoId: String = ""
): PeerVideoHint? {
    if (dao == null) return null
    val code = normalizedCode.trim()
    val siteId = peerSiteId.trim()
    if (code.isBlank() || siteId.isBlank()) return null

    val resolvedDetailPath = detailPath.trim().ifBlank { peerVideo.detailPath.trim() }
    val resolvedPeerVideoId = peerVideo.id.trim()
        .ifBlank { fallbackPeerVideoId.trim() }
        .ifBlank { resolvedDetailPath.substringAfterLast('/').trim() }
    val releaseRow = peerVideo.infoRows.firstOrNull(::isReleaseDateInfoRow)
    val alternateVersionsJson = runCatching {
        AppJson.encodeToString(
            ListSerializer(VideoVersionLink.serializer()),
            peerVideo.alternateVersions
        )
    }.getOrDefault("")
    val existing = runCatchingCancellable { dao.get(code, siteId) }.getOrNull()
    val source = resolveSourceFields(sourceFieldsOf(sourceVideo, siteId), existing)

    val entity = PeerVideoHintEntity(
        normalizedCode = code,
        peerSiteId = siteId,
        status = PEER_HINT_STATUS_HIT,
        hasDetailFields = true,
        peerVideoId = resolvedPeerVideoId,
        peerDetailPath = resolvedDetailPath,
        peerCode = peerVideo.code.trim(),
        synopsis = peerVideo.synopsis.trim(),
        releaseDateLabel = releaseRow?.label?.trim().orEmpty(),
        releaseDateValue = releaseRow?.value?.trim().orEmpty(),
        alternateVersionsJson = alternateVersionsJson,
        sourceSiteId = source.first,
        sourceVideoId = source.second,
        sourceDetailPath = source.third,
        expiresAt = nowMs + PEER_HINT_POSITIVE_TTL_MS,
        updatedAt = nowMs
    )
    runCatchingCancellable { dao.upsert(entity) }
    return entity.toModel()
}

internal suspend fun writePartialPeerVideoHint(
    dao: PeerVideoHintDao?,
    normalizedCode: String,
    peerSiteId: String,
    peerVideoId: String,
    peerDetailPath: String,
    peerCode: String = "",
    sourceVideo: Video?,
    nowMs: Long
): PeerVideoHint? {
    if (dao == null) return null
    val code = normalizedCode.trim()
    val siteId = peerSiteId.trim()
    if (code.isBlank() || siteId.isBlank()) return null

    val existing = runCatchingCancellable { dao.get(code, siteId) }.getOrNull()
    if (existing != null &&
        existing.status == PEER_HINT_STATUS_HIT &&
        existing.hasDetailFields &&
        existing.expiresAt > nowMs
    ) {
        // 已有未过期完整 hit：保留原完整字段，绝不降级 hasDetailFields；仅补全空缺标识与空白来源字段
        val freshSource = sourceFieldsOf(sourceVideo, siteId)
        val merged = existing.copy(
            peerVideoId = existing.peerVideoId.ifBlank { peerVideoId.trim() },
            peerDetailPath = existing.peerDetailPath.ifBlank { peerDetailPath.trim() },
            peerCode = existing.peerCode.ifBlank { peerCode.trim() },
            sourceSiteId = existing.sourceSiteId.ifBlank { freshSource.first },
            sourceVideoId = existing.sourceVideoId.ifBlank { freshSource.second },
            sourceDetailPath = existing.sourceDetailPath.ifBlank { freshSource.third }
        )
        if (merged != existing) {
            val updated = merged.copy(updatedAt = nowMs)
            runCatchingCancellable { dao.upsert(updated) }
            return updated.toModel()
        }
        return existing.toModel()
    }

    val source = resolveSourceFields(sourceFieldsOf(sourceVideo, siteId), existing)
    val entity = PeerVideoHintEntity(
        normalizedCode = code,
        peerSiteId = siteId,
        status = PEER_HINT_STATUS_HIT,
        hasDetailFields = false,
        peerVideoId = peerVideoId.trim(),
        peerDetailPath = peerDetailPath.trim(),
        peerCode = peerCode.trim(),
        synopsis = "",
        releaseDateLabel = "",
        releaseDateValue = "",
        alternateVersionsJson = "",
        sourceSiteId = source.first,
        sourceVideoId = source.second,
        sourceDetailPath = source.third,
        expiresAt = nowMs + PEER_HINT_POSITIVE_TTL_MS,
        updatedAt = nowMs
    )
    runCatchingCancellable { dao.upsert(entity) }
    return entity.toModel()
}

internal suspend fun writeMissPeerVideoHint(
    dao: PeerVideoHintDao?,
    normalizedCode: String,
    peerSiteId: String,
    nowMs: Long
): PeerVideoHint? {
    if (dao == null) return null
    val code = normalizedCode.trim()
    val siteId = peerSiteId.trim()
    if (code.isBlank() || siteId.isBlank()) return null

    val existing = runCatchingCancellable { dao.get(code, siteId) }.getOrNull()
    if (existing != null &&
        existing.status == PEER_HINT_STATUS_HIT &&
        existing.expiresAt > nowMs
    ) {
        return existing.toModel()
    }

    val entity = PeerVideoHintEntity(
        normalizedCode = code,
        peerSiteId = siteId,
        status = PEER_HINT_STATUS_MISS,
        hasDetailFields = false,
        peerVideoId = "",
        peerDetailPath = "",
        peerCode = "",
        synopsis = "",
        releaseDateLabel = "",
        releaseDateValue = "",
        alternateVersionsJson = "",
        sourceSiteId = "",
        sourceVideoId = "",
        sourceDetailPath = "",
        expiresAt = nowMs + PEER_HINT_NEGATIVE_TTL_MS,
        updatedAt = nowMs
    )
    runCatchingCancellable { dao.upsert(entity) }
    return entity.toModel()
}

/**
 * 来源字段守卫：仅当来源视频属于 LTX（跨站来源）且来源站点 != 对端站点时写入；
 * `probeCanonical123AvCover` 等同站 123 衍生版来源恒为空。
 */
private fun sourceFieldsOf(
    sourceVideo: Video?,
    peerSiteId: String
): Triple<String, String, String> {
    val sourceSiteId = sourceVideo?.siteId?.trim().orEmpty()
    if (sourceVideo == null ||
        sourceSiteId != LTXJAV_SITE_ID ||
        sourceVideo.id.isBlank() ||
        peerSiteId == sourceSiteId
    ) {
        return Triple("", "", "")
    }
    return Triple(sourceSiteId, sourceVideo.id, sourceVideo.detailPath)
}

/**
 * Room `REPLACE` 会整行覆盖：新来源字段为空（如 123 同站衍生版探测）时，
 * 逐字段保留已有行中的非空来源字段，避免清空此前记录的 LTX 来源信息。
 */
private fun resolveSourceFields(
    fresh: Triple<String, String, String>,
    existing: PeerVideoHintEntity?
): Triple<String, String, String> {
    if (fresh.first.isNotBlank()) return fresh
    if (existing == null) return fresh
    return Triple(
        fresh.first.ifBlank { existing.sourceSiteId },
        fresh.second.ifBlank { existing.sourceVideoId },
        fresh.third.ifBlank { existing.sourceDetailPath }
    )
}
