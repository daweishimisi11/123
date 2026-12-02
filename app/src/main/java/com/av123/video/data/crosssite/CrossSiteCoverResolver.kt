package com.av123.video.data.crosssite

import com.av123.video.data.db.CoverMappingDao
import com.av123.video.data.db.CoverMappingEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.net.HttpClient
import com.av123.video.data.net.HttpResponse
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.JsoupVideoDataSource
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.SiteUrls
import com.av123.video.data.source.VideoCodeNormalizer
import com.av123.video.data.source.parseDetailDocument
import kotlinx.coroutines.CancellationException
import org.jsoup.Jsoup
import java.net.URLEncoder

/**
 * 跨站封面复用解析器：
 * - 为 LtxJav 影片优先匹配 `123av` 同番号高清封面，并将原站封面保存在 [Video.fallbackCoverUrl]
 * - `123av` 域名与路径规则严格从 [SiteRegistry] 动态读取，严禁硬编码
 * - 命中与 404 未命中均持久化至 Room `cover_mappings`（负缓存默认 12 小时）
 */
class CrossSiteCoverResolver(
    private val siteRegistry: SiteRegistry,
    private val coverMappingDao: CoverMappingDao,
    private val rateLimiter: CrossSiteRateLimiter = CrossSiteRateLimiter(),
    private val httpFetcher: suspend (String) -> HttpResponse = { url -> HttpClient.execute(url) },
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {

    suspend fun resolveCover(video: Video, allowSearchFallback: Boolean = false): Video {
        if (video.siteId != LTXJAV_SITE_ID) return video
        if (!siteRegistry.hasSite(DEFAULT_SITE_ID)) return video

        val normalizedSlug = VideoCodeNormalizer.normalizeSlug(video.id.ifBlank { video.code })
        val normalizedCode = VideoCodeNormalizer.normalizeCode(video.id.ifBlank { video.code })
        if (normalizedSlug.isBlank() || normalizedCode.isBlank()) return video

        val now = clockMs()
        val cached = coverMappingDao.get(normalizedCode)
        if (cached != null) {
            if (!cached.isNegativeHit && cached.coverUrl123av.isNotBlank()) {
                return applyPeerCover(video, cached.coverUrl123av)
            }
            if (cached.isNegativeHit && cached.expiresAt > now) {
                return video
            }
        }

        val shouldAllowSearch = allowSearchFallback ||
            !video.id.trim().equals(normalizedSlug, ignoreCase = true)

        val resolvedUrl = runCatchingCancellable {
            rateLimiter.dedup("cover:$normalizedCode:$shouldAllowSearch") {
                probeAndCache(video, normalizedCode, normalizedSlug, shouldAllowSearch)
            }
        }.getOrNull()

        return if (!resolvedUrl.isNullOrBlank()) {
            applyPeerCover(video, resolvedUrl)
        } else {
            video
        }
    }

    suspend fun resolveCoverBatch(
        videos: List<Video>,
        maxCount: Int = Int.MAX_VALUE,
        allowSearchFallback: Boolean = false
    ): List<Video> {
        if (videos.isEmpty()) return videos
        var probed = 0
        return videos.map { video ->
            if (video.siteId != LTXJAV_SITE_ID || probed >= maxCount) {
                video
            } else {
                probed++
                resolveCover(video, allowSearchFallback = allowSearchFallback)
            }
        }
    }

    private suspend fun probeAndCache(
        video: Video,
        normalizedCode: String,
        normalizedSlug: String,
        allowSearchFallback: Boolean
    ): String? {
        val now = clockMs()
        val cached = coverMappingDao.get(normalizedCode)
        if (cached != null) {
            if (!cached.isNegativeHit && cached.coverUrl123av.isNotBlank()) return cached.coverUrl123av
            if (cached.isNegativeHit && cached.expiresAt > now) return null
        }

        val peerConfig = siteRegistry.siteConfig(DEFAULT_SITE_ID)
        val baseUrl = peerConfig.baseUrl.trimEnd('/')
        if (baseUrl.isBlank()) return null

        val localePrefix = peerConfig.localePath.trim('/').let { if (it.isBlank()) "" else "/$it" }
        val videoSeg = peerConfig.videoPathSegment.trim('/').ifBlank { "v" }
        val parserSource = JsoupVideoDataSource(peerConfig)

        var sawDefinitiveMiss = false
        var sawTransientError = false

        val candidates = VideoCodeNormalizer.candidatePeerSlugs(video.id, video.code)
        for (candidateSlug in candidates) {
            val detailPath = "$localePrefix/$videoSeg/$candidateSlug"
            val detailUrl = "$baseUrl$detailPath"
            val response = try {
                httpFetcher(detailUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                sawTransientError = true
                null
            } ?: continue

            when (response.code) {
                in 200..299 -> {
                    val doc = Jsoup.parse(response.body, detailUrl)
                    val parsed = parserSource.parseDetailDocument(
                        doc = doc,
                        reference = Video(
                            id = candidateSlug,
                            title = "",
                            category = "",
                            detailPath = detailPath,
                            siteId = peerConfig.id
                        ),
                        resolvedUrl = detailUrl,
                        jaDoc = null
                    )
                    val rawCover = parsed?.coverUrl?.trim().orEmpty()
                    val cover = if (rawCover.isNotBlank()) SiteUrls.resolve(baseUrl, rawCover) else ""
                    if (cover.isNotBlank()) {
                        val checkedAt = clockMs()
                        coverMappingDao.upsert(
                            CoverMappingEntity(
                                normalizedCode = normalizedCode,
                                canonicalSlug = candidateSlug,
                                coverUrl123av = cover,
                                isNegativeHit = false,
                                expiresAt = checkedAt + POSITIVE_CACHE_TTL_MS,
                                updatedAt = checkedAt
                            )
                        )
                        return cover
                    } else {
                        sawDefinitiveMiss = true
                    }
                }
                404, 410 -> {
                    sawDefinitiveMiss = true
                }
                else -> {
                    sawTransientError = true
                }
            }
        }

        if (allowSearchFallback && !sawTransientError) {
            val searchCover = probeSearchFallback(
                baseUrl = baseUrl,
                localePrefix = localePrefix,
                peerConfig = peerConfig,
                parserSource = parserSource,
                normalizedSlug = normalizedSlug
            )
            when (searchCover) {
                is SearchProbeResult.Hit -> {
                    val checkedAt = clockMs()
                    coverMappingDao.upsert(
                        CoverMappingEntity(
                            normalizedCode = normalizedCode,
                            canonicalSlug = searchCover.videoId,
                            coverUrl123av = searchCover.coverUrl,
                            isNegativeHit = false,
                            expiresAt = checkedAt + POSITIVE_CACHE_TTL_MS,
                            updatedAt = checkedAt
                        )
                    )
                    return searchCover.coverUrl
                }
                SearchProbeResult.Miss -> {
                    sawDefinitiveMiss = true
                }
                SearchProbeResult.TransientError -> {
                    sawTransientError = true
                }
            }
        }

        if (!sawTransientError && sawDefinitiveMiss) {
            val checkedAt = clockMs()
            coverMappingDao.upsert(
                CoverMappingEntity(
                    normalizedCode = normalizedCode,
                    canonicalSlug = normalizedSlug,
                    coverUrl123av = "",
                    isNegativeHit = true,
                    expiresAt = checkedAt + NEGATIVE_CACHE_TTL_MS,
                    updatedAt = checkedAt
                )
            )
        }
        return null
    }

    private suspend fun probeSearchFallback(
        baseUrl: String,
        localePrefix: String,
        peerConfig: com.av123.video.data.source.JsoupSiteConfig,
        parserSource: JsoupVideoDataSource,
        normalizedSlug: String
    ): SearchProbeResult {
        val searchPath = peerConfig.searchPath.trim('/')
        val queryParam = peerConfig.searchQueryParam.ifBlank { "keyword" }
        val encoded = URLEncoder.encode(normalizedSlug, "UTF-8")
        val prefix = if (localePrefix.isBlank()) "" else localePrefix
        val searchUrl = "$baseUrl$prefix/$searchPath?$queryParam=$encoded"
        val response = try {
            httpFetcher(searchUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return SearchProbeResult.TransientError
        }

        if (response.code == 404 || response.code == 410) return SearchProbeResult.Miss
        if (response.code !in 200..299) return SearchProbeResult.TransientError

        val page = parserSource.parseChannelDocument(
            doc = Jsoup.parse(response.body, searchUrl),
            label = "",
            page = 1
        )
        val matched = page.videos.firstOrNull { candidate ->
            VideoCodeNormalizer.normalizeSlug(candidate.id) == normalizedSlug ||
                VideoCodeNormalizer.normalizeSlug(candidate.code) == normalizedSlug
        } ?: return SearchProbeResult.Miss

        val rawCover = matched.coverUrl.trim()
        if (rawCover.isBlank()) return SearchProbeResult.Miss
        val resolvedCover = SiteUrls.resolve(baseUrl, rawCover)
        return SearchProbeResult.Hit(videoId = matched.id, coverUrl = resolvedCover)
    }

    private fun applyPeerCover(video: Video, peerCoverUrl: String): Video {
        if (peerCoverUrl.isBlank() || peerCoverUrl == video.coverUrl) return video
        val fallback = video.fallbackCoverUrl.ifBlank { video.coverUrl }
        return video.copy(
            coverUrl = peerCoverUrl,
            fallbackCoverUrl = fallback,
            isCoverResolvedFromPeer = true
        )
    }

    private sealed interface SearchProbeResult {
        data class Hit(val videoId: String, val coverUrl: String) : SearchProbeResult
        data object Miss : SearchProbeResult
        data object TransientError : SearchProbeResult
    }

    companion object {
        const val NEGATIVE_CACHE_TTL_MS = 12L * 60L * 60L * 1000L
        const val POSITIVE_CACHE_TTL_MS = 30L * 24L * 60L * 60L * 1000L
    }
}
