package com.av123.video.data.crosssite

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoVersionLink
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoCodeNormalizer

/**
 * 跨站同片版本聚合解析器：
 * - 以归一化番号匹配对端站点同片版本
 * - 统一输出语义化标签（`有码版` / `无码版` / `无码流出` / `LTX`），不追加站源前缀
 * - 失败时静默降级，不影响当前详情页主流程
 */
class CrossSiteVersionResolver(
    private val siteRegistry: SiteRegistry,
    private val rateLimiter: CrossSiteRateLimiter = CrossSiteRateLimiter()
) {

    suspend fun resolveVersions(video: Video): List<VideoVersionLink> {
        val currentSiteId = siteRegistry.normalizeSiteId(video.siteId)
        val localVersions = video.alternateVersions.map { link ->
            val targetSite = siteRegistry.normalizeSiteId(link.siteId.ifBlank { currentSiteId })
            link.copy(
                siteId = targetSite,
                label = VideoCodeNormalizer.inferVersionLabel(
                    siteId = targetSite,
                    slug = link.videoId,
                    code = video.code,
                    existingLabel = link.label
                )
            )
        }

        val normSlug = VideoCodeNormalizer.normalizeSlug(video.id.ifBlank { video.code })
        if (normSlug.isBlank()) return deduplicateVersions(currentSiteId, video.id, localVersions)

        val peerSiteId = if (currentSiteId == LTXJAV_SITE_ID) DEFAULT_SITE_ID else LTXJAV_SITE_ID
        if (!siteRegistry.hasSite(peerSiteId)) {
            return deduplicateVersions(currentSiteId, video.id, localVersions)
        }

        val peerVersions = runCatchingCancellable {
            rateLimiter.dedup("version:$currentSiteId:${video.id}:$normSlug") {
                probePeerVersions(video, normSlug, peerSiteId)
            }
        }.getOrDefault(emptyList())

        return deduplicateVersions(currentSiteId, video.id, localVersions + peerVersions)
    }

    private suspend fun probePeerVersions(
        sourceVideo: Video,
        normSlug: String,
        peerSiteId: String
    ): List<VideoVersionLink> {
        val peerConfig = siteRegistry.siteConfig(peerSiteId)
        val peerSite = siteRegistry.siteFor(peerSiteId)

        if (peerSiteId == LTXJAV_SITE_ID) {
            val directPath = "/video/$normSlug"
            val directHit = runCatchingCancellable {
                peerSite.fetchVideoDetail(
                    Video(
                        id = normSlug,
                        title = "",
                        category = "",
                        detailPath = directPath,
                        siteId = LTXJAV_SITE_ID
                    )
                ).video
            }.getOrNull()

            if (directHit != null) {
                return listOf(
                    VideoVersionLink(
                        videoId = directHit.id,
                        label = "LTX",
                        path = directHit.detailPath.ifBlank { directPath },
                        siteId = LTXJAV_SITE_ID
                    )
                )
            }

            val searchHit = runCatchingCancellable {
                peerSite.search(VideoCodeNormalizer.normalizeCode(normSlug), 1)
                    .videos
                    .firstOrNull { candidate ->
                        VideoCodeNormalizer.normalizeSlug(candidate.id) == normSlug ||
                            VideoCodeNormalizer.normalizeSlug(candidate.code) == normSlug
                    }
            }.getOrNull() ?: return emptyList()

            return listOf(
                VideoVersionLink(
                    videoId = searchHit.id,
                    label = "LTX",
                    path = searchHit.detailPath.ifBlank { "/video/${searchHit.id}" },
                    siteId = LTXJAV_SITE_ID
                )
            )
        }

        // peerSiteId == "123av"
        val localePrefix = peerConfig.localePath.trim('/').let { if (it.isBlank()) "" else "/$it" }
        val videoSeg = peerConfig.videoPathSegment.trim('/').ifBlank { "v" }
        val candidates = VideoCodeNormalizer.candidatePeerSlugs(sourceVideo.id, sourceVideo.code)

        for (candidateSlug in candidates) {
            val detailPath = "$localePrefix/$videoSeg/$candidateSlug"
            val hit = runCatchingCancellable {
                peerSite.fetchVideoDetail(
                    Video(
                        id = candidateSlug,
                        title = "",
                        category = "",
                        detailPath = detailPath,
                        siteId = peerSiteId
                    )
                ).video
            }.getOrNull()

            if (hit != null) {
                val primaryLink = VideoVersionLink(
                    videoId = hit.id,
                    label = VideoCodeNormalizer.inferVersionLabel(
                        siteId = peerSiteId,
                        slug = hit.id,
                        code = hit.code.ifBlank { sourceVideo.code }
                    ),
                    path = hit.detailPath.ifBlank { detailPath },
                    siteId = peerSiteId
                )
                val extras = hit.alternateVersions.map { link ->
                    link.copy(
                        siteId = peerSiteId,
                        label = VideoCodeNormalizer.inferVersionLabel(
                            siteId = peerSiteId,
                            slug = link.videoId,
                            code = hit.code.ifBlank { sourceVideo.code },
                            existingLabel = link.label
                        )
                    )
                }
                return listOf(primaryLink) + extras
            }
        }

        val searchHits = runCatchingCancellable {
            peerSite.search(VideoCodeNormalizer.normalizeCode(normSlug), 1)
                .videos
                .filter { candidate ->
                    VideoCodeNormalizer.normalizeSlug(candidate.id) == normSlug ||
                        VideoCodeNormalizer.normalizeSlug(candidate.code) == normSlug
                }
                .take(2)
        }.getOrDefault(emptyList())

        return searchHits.map { hit ->
            VideoVersionLink(
                videoId = hit.id,
                label = VideoCodeNormalizer.inferVersionLabel(
                    siteId = peerSiteId,
                    slug = hit.id,
                    code = hit.code.ifBlank { sourceVideo.code }
                ),
                path = hit.detailPath.ifBlank { "$localePrefix/$videoSeg/${hit.id}" },
                siteId = peerSiteId
            )
        }
    }

    private fun deduplicateVersions(
        currentSiteId: String,
        currentVideoId: String,
        links: List<VideoVersionLink>
    ): List<VideoVersionLink> = links
        .filter { !(it.siteId == currentSiteId && it.videoId == currentVideoId) }
        .distinctBy { "${it.siteId}:${it.videoId}" }
}
