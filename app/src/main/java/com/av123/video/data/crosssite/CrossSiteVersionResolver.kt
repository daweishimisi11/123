package com.av123.video.data.crosssite

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoVersionLink
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoCodeNormalizer
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 跨站同片版本聚合解析器：
 * - 以归一化番号匹配对端站点同片版本
 * - 统一输出语义化标签（`123有码` / `123无码` / `LTX`）
 * - 探测结果带 10 分钟 TTL 缓存，且对端条目双写后可直接复用，避免切换版本时二次请求
 * - 失败时静默降级，不影响当前详情页主流程
 */
class CrossSiteVersionResolver(
    private val siteRegistry: SiteRegistry,
    private val rateLimiter: CrossSiteRateLimiter = CrossSiteRateLimiter(),
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {

    /** key 只含对端站点与番号，不含当前站点，正向/反向探测共享同一结果 */
    private data class VersionProbeKey(val peerSiteId: String, val videoId: String)

    private data class CachedVersionProbe(
        val versions: List<VideoVersionLink>,
        val expiresAtMs: Long
    )

    private val probeCacheMutex = Mutex()

    /** 纯 JVM 可运行的 accessOrder LRU，避免 android.util.LruCache 让单测依赖 Robolectric */
    private val versionProbeCache = object : LinkedHashMap<VersionProbeKey, CachedVersionProbe>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<VersionProbeKey, CachedVersionProbe>?
        ): Boolean = size > VERSION_PROBE_CACHE_MAX_ENTRIES
    }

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

        val peerVersions = if (localVersions.any { it.siteId == peerSiteId }) {
            // 对端映射已由缓存条目双写带回（或本站 HTML 已解析出），直接复用，不再发起第二次探测
            emptyList()
        } else {
            runCatchingCancellable {
                rateLimiter.dedup(versionProbeDedupKey(peerSiteId, normSlug)) {
                    probePeerVersions(video, normSlug, peerSiteId)
                }
            }.getOrDefault(emptyList())
        }

        return deduplicateVersions(currentSiteId, video.id, localVersions + peerVersions)
    }

    /** 探测入口：命中 TTL 缓存直接返回；网络异常不写缓存，下次仍可重试 */
    internal suspend fun probePeerVersions(
        sourceVideo: Video,
        normSlug: String,
        peerSiteId: String
    ): List<VideoVersionLink> {
        val key = VersionProbeKey(peerSiteId, normSlug)
        val now = clockMs()
        val cached = probeCacheMutex.withLock { versionProbeCache[key] }
        if (cached != null) {
            if (cached.expiresAtMs > now) return cached.versions
            probeCacheMutex.withLock { versionProbeCache.remove(key) }
        }

        val result = probePeerVersionsUncached(sourceVideo, normSlug, peerSiteId)
        probeCacheMutex.withLock {
            versionProbeCache[key] = CachedVersionProbe(
                versions = result,
                expiresAtMs = clockMs() + VERSION_PROBE_TTL_MS
            )
        }
        return result
    }

    private suspend fun probePeerVersionsUncached(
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
            }.getOrThrow() ?: return emptyList()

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
        }.getOrThrow()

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

    companion object {
        internal const val VERSION_PROBE_TTL_MS = 10 * 60 * 1000L
        private const val VERSION_PROBE_CACHE_MAX_ENTRIES = 64

        /** 与 TTL 缓存同构的 in-flight key：仅 `(peerSiteId, videoId)`，不含当前站点 */
        internal fun versionProbeDedupKey(peerSiteId: String, videoId: String): String =
            "version:$peerSiteId:$videoId"
    }

    /** 每个单测用例前调用，避免同一 JVM 内 TTL 缓存串扰 */
    internal suspend fun clearVersionProbeCacheForTest() {
        probeCacheMutex.withLock { versionProbeCache.clear() }
    }
}
