package com.av123.video.data.repository

import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.crosssite.HornyjavCoverFetcher
import com.av123.video.data.db.CoverMappingDao
import com.av123.video.data.db.ManualCoverDao
import com.av123.video.data.db.ManualCoverEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.VideoCodeNormalizer

/** 手动替换封面结果：外部源成功 / LTX 原封面回退固定 / 失败保持原状 */
sealed interface ManualCoverResult {
    data class Replaced(
        val coverUrl: String,
        val source: String,
        val fallbackUrl: String
    ) : ManualCoverResult

    data class FallbackLtx(val coverUrl: String) : ManualCoverResult

    data object Failed : ManualCoverResult
}

/**
 * 手动固定封面仓储：
 * - 成功抓到外部封面写入 `manual_covers` 并清理该编号旧 `cover_mappings`；
 * - 抓取失败但条目为 LTX 且持有原封面时，将 LTX 原封面固定下来避免再次被 123 占位覆盖；
 * - 恢复默认时删除固定记录与对应映射并失效详情页缓存。
 */
class ManualCoverRepository(
    private val manualCoverDao: ManualCoverDao,
    private val coverMappingDao: CoverMappingDao,
    private val hornyjavCoverFetcher: HornyjavCoverFetcher,
    private val coverResolver: CrossSiteCoverResolver? = null,
    private val pageCacheStore: PageCacheStore? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    suspend fun lookup(normalizedCode: String): ManualCoverEntity? =
        manualCoverDao.get(normalizedCode)

    suspend fun replaceCover(video: Video): ManualCoverResult {
        val normalizedCode = VideoCodeNormalizer.normalizeCode(video.code.ifBlank { video.id })
        if (normalizedCode.isBlank()) return ManualCoverResult.Failed

        val currentManualUrl = manualCoverDao.get(normalizedCode)?.coverUrl?.trim().orEmpty()
        val ltxOriginalCover = resolveLtxOriginalCover(video, currentManualUrl)
        val fetched = hornyjavCoverFetcher.fetch(video)

        if (fetched != null) {
            val now = clockMs()
            manualCoverDao.upsert(
                ManualCoverEntity(
                    normalizedCode = normalizedCode,
                    coverUrl = fetched.url,
                    source = HornyjavCoverFetcher.SOURCE_HORNYJAV,
                    updatedAt = now
                )
            )
            coverMappingDao.delete(normalizedCode)
            coverResolver?.notifyManualCoverChanged()
            return ManualCoverResult.Replaced(
                coverUrl = fetched.url,
                source = HornyjavCoverFetcher.SOURCE_HORNYJAV,
                fallbackUrl = ltxOriginalCover
            )
        }

        if (ltxOriginalCover.isNotBlank()) {
            val now = clockMs()
            manualCoverDao.upsert(
                ManualCoverEntity(
                    normalizedCode = normalizedCode,
                    coverUrl = ltxOriginalCover,
                    source = HornyjavCoverFetcher.SOURCE_LTX_FALLBACK,
                    updatedAt = now
                )
            )
            coverMappingDao.delete(normalizedCode)
            coverResolver?.notifyManualCoverChanged()
            return ManualCoverResult.FallbackLtx(ltxOriginalCover)
        }

        return ManualCoverResult.Failed
    }

    private fun resolveLtxOriginalCover(video: Video, currentManualUrl: String): String {
        val siteId = video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
        if (siteId != LTXJAV_SITE_ID) return ""
        val fallback = video.fallbackCoverUrl.trim()
        if (fallback.isNotBlank() && fallback != currentManualUrl) return fallback
        val cover = video.coverUrl.trim()
        if (cover.isNotBlank() &&
            !CoverUrlPolicy.isResizableCoverUrl(cover) &&
            cover != currentManualUrl
        ) {
            return cover
        }
        return ""
    }

    suspend fun restoreDefault(video: Video): Boolean {
        val normalizedCode = VideoCodeNormalizer.normalizeCode(video.code.ifBlank { video.id })
        if (normalizedCode.isBlank()) return false
        val existed = manualCoverDao.get(normalizedCode) != null
        manualCoverDao.delete(normalizedCode)
        coverMappingDao.delete(normalizedCode)
        pageCacheStore?.invalidateDetail(video.id, video.siteId)
        coverResolver?.notifyManualCoverChanged()
        return existed
    }
}
