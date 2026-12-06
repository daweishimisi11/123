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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jsoup.Jsoup
import java.net.URLEncoder

/**
 * 跨站封面复用解析器：
 * - 为 LtxJav 与 123av 衍生版本（如无码流出）优先复用同主番号 `123av` 标准封面，
 *   并将原站封面保存在 [Video.fallbackCoverUrl]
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
        val siteId = video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
        if (siteId != LTXJAV_SITE_ID && siteId != DEFAULT_SITE_ID) return video
        if (!siteRegistry.hasSite(DEFAULT_SITE_ID)) return video

        val normalizedSlug = VideoCodeNormalizer.normalizeSlug(video.id.ifBlank { video.code })
        val normalizedCode = VideoCodeNormalizer.normalizeCode(video.id.ifBlank { video.code })
        if (normalizedSlug.isBlank() || normalizedCode.isBlank()) return video

        val now = clockMs()
        if (siteId == DEFAULT_SITE_ID) {
            return resolve123AvCover(video, normalizedCode, normalizedSlug, now)
        }

        val shouldAllowSearch = allowSearchFallback ||
            !video.id.trim().equals(normalizedSlug, ignoreCase = true)

        val cached = coverMappingDao.get(normalizedCode)
        if (cached != null) {
            if (!cached.isNegativeHit && cached.coverUrl123av.isNotBlank()) {
                return applyPeerCover(video, cached.coverUrl123av)
            }
            if (cached.isNegativeHit &&
                cached.expiresAt > now &&
                (!shouldAllowSearch || cached.canonicalSlug.endsWith(SEARCHED_NEGATIVE_SUFFIX))
            ) {
                return video
            }
        }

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

    /**
     * 零网络开销预热：将 `123av` 列表/首页/搜索结果中已获取的标准封面批量写入 `cover_mappings`，
     * 供后续切换至 `ltxjav` 时直接复用。
     */
    suspend fun cacheKnown123AvCovers(videos: List<Video>) {
        if (videos.isEmpty() || !siteRegistry.hasSite(DEFAULT_SITE_ID)) return
        val candidates = videos.mapNotNull { video ->
            val siteId = video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
            if (siteId != DEFAULT_SITE_ID || video.coverUrl.isBlank()) return@mapNotNull null
            val normSlug = VideoCodeNormalizer.normalizeSlug(video.id.ifBlank { video.code })
            val normCode = VideoCodeNormalizer.normalizeCode(video.id.ifBlank { video.code })
            if (normSlug.isBlank() || normCode.isBlank()) return@mapNotNull null
            if (!video.id.trim().equals(normSlug, ignoreCase = true)) return@mapNotNull null
            Triple(normCode, normSlug, video.coverUrl)
        }.distinctBy { it.first }
        if (candidates.isEmpty()) return

        val existing = fetchCoverMappingsBatch(candidates.map { it.first })
        val now = clockMs()
        for ((normCode, normSlug, coverUrl) in candidates) {
            val cached = existing[normCode]
            if (cached == null || cached.isNegativeHit || cached.coverUrl123av != coverUrl) {
                coverMappingDao.upsert(
                    CoverMappingEntity(
                        normalizedCode = normCode,
                        canonicalSlug = normSlug,
                        coverUrl123av = coverUrl,
                        isNegativeHit = false,
                        expiresAt = now + POSITIVE_CACHE_TTL_MS,
                        updatedAt = now
                    )
                )
            }
        }
    }

    suspend fun resolveCoverBatch(
        videos: List<Video>,
        maxCount: Int = Int.MAX_VALUE,
        allowSearchFallback: Boolean = false
    ): List<Video> = resolveCoverBatchProgressive(
        videos = videos,
        maxCount = maxCount,
        allowSearchFallback = allowSearchFallback,
        onProgress = {}
    )

    private data class DbPassResult(
        val videos: MutableList<Video>,
        val changed: Boolean,
        val probeIndices: List<Int>
    )

    /**
     * 零网络批量复用本地 `cover_mappings` 已记录的 123av 标准封面，
     * 供页面首次渲染前直接替换已命中条目，避免发出多余的 LTX 原图请求。
     */
    suspend fun applyCachedCovers(videos: List<Video>): List<Video> {
        if (videos.isEmpty() || !siteRegistry.hasSite(DEFAULT_SITE_ID)) return videos
        return runCachedCoverPass(videos, maxCount = 0, allowSearchFallback = false).videos
    }

    /**
     * 分两阶段渐进式批量替换封面：
     * 1) 零网络先批量读取 Room `cover_mappings`，已命中的卡片立即回传刷新 UI；
     * 2) 其余未命中项经 [CrossSiteRateLimiter] 并发探测，并分批增量回调 [onProgress] 实时刷新列表。
     */
    suspend fun resolveCoverBatchProgressive(
        videos: List<Video>,
        maxCount: Int = Int.MAX_VALUE,
        allowSearchFallback: Boolean = false,
        onProgress: suspend (List<Video>) -> Unit
    ): List<Video> {
        if (videos.isEmpty() || !siteRegistry.hasSite(DEFAULT_SITE_ID)) return videos

        // 顺带把列表中已有的 123av 标准封面写入映射表
        cacheKnown123AvCovers(videos)

        val dbPass = runCachedCoverPass(videos, maxCount = maxCount, allowSearchFallback = allowSearchFallback)
        val mutable = dbPass.videos
        val probeIndices = dbPass.probeIndices

        if (dbPass.changed) {
            onProgress(mutable.toList())
        }
        if (probeIndices.isEmpty()) {
            return mutable.toList()
        }

        val stateMutex = Mutex()
        var resolvedVersion = 0
        var emittedVersion = 0
        var lastEmitAt = 0L

        coroutineScope {
            probeIndices.map { idx ->
                async {
                    val original = mutable[idx]
                    val resolved = resolveCover(original, allowSearchFallback = allowSearchFallback)
                    if (resolved != original) {
                        val snapshotToEmit: List<Video>? = stateMutex.withLock {
                            mutable[idx] = resolved
                            resolvedVersion++
                            val nowMs = clockMs()
                            val shouldEmitNow = resolvedVersion <= INITIAL_IMMEDIATE_EMIT_COUNT ||
                                (resolvedVersion - emittedVersion >= PROGRESS_EMIT_BATCH_SIZE &&
                                    nowMs - lastEmitAt >= PROGRESS_EMIT_INTERVAL_MS)
                            if (shouldEmitNow) {
                                emittedVersion = resolvedVersion
                                lastEmitAt = nowMs
                                mutable.toList()
                            } else {
                                null
                            }
                        }
                        if (snapshotToEmit != null) {
                            onProgress(snapshotToEmit)
                        }
                    }
                }
            }.awaitAll()
        }

        val finalSnapshot = stateMutex.withLock {
            if (resolvedVersion > emittedVersion) {
                emittedVersion = resolvedVersion
                mutable.toList()
            } else {
                null
            }
        }
        if (finalSnapshot != null) {
            onProgress(finalSnapshot)
        }
        return mutable.toList()
    }

    private suspend fun runCachedCoverPass(
        videos: List<Video>,
        maxCount: Int,
        allowSearchFallback: Boolean
    ): DbPassResult {
        val mutable = videos.toMutableList()
        val codeByIndex = videos.map { video ->
            VideoCodeNormalizer.normalizeCode(video.id.ifBlank { video.code })
        }
        val existingMap = fetchCoverMappingsBatch(codeByIndex.filter { it.isNotBlank() }.distinct())
        val now = clockMs()

        var changedInDbPass = false
        val probeIndices = mutableListOf<Int>()
        for (i in videos.indices) {
            val video = videos[i]
            val siteId = video.siteId.trim().ifBlank { DEFAULT_SITE_ID }
            val normSlug = VideoCodeNormalizer.normalizeSlug(video.id.ifBlank { video.code })
            val normCode = codeByIndex[i]
            if (normSlug.isBlank() || normCode.isBlank()) continue

            val isStandard123 = siteId == DEFAULT_SITE_ID &&
                video.id.trim().equals(normSlug, ignoreCase = true)
            if (siteId != LTXJAV_SITE_ID && (siteId != DEFAULT_SITE_ID || isStandard123)) continue

            val cached = existingMap[normCode]
            if (cached != null) {
                if (!cached.isNegativeHit && cached.coverUrl123av.isNotBlank()) {
                    val upgraded = applyPeerCover(video, cached.coverUrl123av)
                    if (upgraded != video) {
                        mutable[i] = upgraded
                        changedInDbPass = true
                    }
                    continue
                }
                val shouldAllowSearch = allowSearchFallback ||
                    !video.id.trim().equals(normSlug, ignoreCase = true)
                if (cached.isNegativeHit &&
                    cached.expiresAt > now &&
                    (!shouldAllowSearch || cached.canonicalSlug.endsWith(SEARCHED_NEGATIVE_SUFFIX))
                ) {
                    continue
                }
            }
            if (probeIndices.size < maxCount) {
                probeIndices += i
            }
        }
        return DbPassResult(mutable, changedInDbPass, probeIndices)
    }

    private suspend fun fetchCoverMappingsBatch(codes: List<String>): Map<String, CoverMappingEntity> {
        if (codes.isEmpty()) return emptyMap()
        val result = HashMap<String, CoverMappingEntity>(codes.size)
        for (chunk in codes.chunked(SQLITE_BATCH_CHUNK)) {
            coverMappingDao.getBatch(chunk).forEach { entity ->
                result[entity.normalizedCode] = entity
            }
        }
        return result
    }

    private suspend fun resolve123AvCover(
        video: Video,
        normalizedCode: String,
        normalizedSlug: String,
        now: Long
    ): Video {
        val isStandardSlug = video.id.trim().equals(normalizedSlug, ignoreCase = true)
        val cached = coverMappingDao.get(normalizedCode)
        if (isStandardSlug) {
            if (video.coverUrl.isNotBlank() &&
                (cached == null || cached.isNegativeHit || cached.coverUrl123av != video.coverUrl)
            ) {
                coverMappingDao.upsert(
                    CoverMappingEntity(
                        normalizedCode = normalizedCode,
                        canonicalSlug = normalizedSlug,
                        coverUrl123av = video.coverUrl,
                        isNegativeHit = false,
                        expiresAt = now + POSITIVE_CACHE_TTL_MS,
                        updatedAt = now
                    )
                )
            }
            return video
        }

        if (cached != null) {
            if (!cached.isNegativeHit && cached.coverUrl123av.isNotBlank()) {
                return applyPeerCover(video, cached.coverUrl123av)
            }
            if (cached.isNegativeHit && cached.expiresAt > now) {
                return video
            }
        }

        val resolvedUrl = runCatchingCancellable {
            rateLimiter.dedup("cover:std:$normalizedCode") {
                probeCanonical123AvCover(video, normalizedCode, normalizedSlug)
            }
        }.getOrNull()

        return if (!resolvedUrl.isNullOrBlank()) {
            applyPeerCover(video, resolvedUrl)
        } else {
            video
        }
    }

    private suspend fun probeCanonical123AvCover(
        video: Video,
        normalizedCode: String,
        normalizedSlug: String
    ): String? {
        val existing = coverMappingDao.get(normalizedCode)
        val now = clockMs()
        if (existing != null && !existing.isNegativeHit && existing.coverUrl123av.isNotBlank()) {
            return existing.coverUrl123av
        }

        val peerConfig = siteRegistry.siteConfig(DEFAULT_SITE_ID)
        val baseUrl = peerConfig.baseUrl.trimEnd('/')
        if (baseUrl.isBlank()) return null
        val localePrefix = peerConfig.localePath.trim('/').let { if (it.isBlank()) "" else "/$it" }
        val videoSeg = peerConfig.videoPathSegment.trim('/').ifBlank { "v" }
        val parserSource = JsoupVideoDataSource(peerConfig)

        val standardCandidates = VideoCodeNormalizer.candidatePeerSlugs(video.id, video.code)
            .filter { !it.equals(video.id.trim(), ignoreCase = true) }

        var sawTransientError = false
        for (candidateSlug in standardCandidates) {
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
                    }
                }
                404, 410 -> Unit
                else -> sawTransientError = true
            }
        }

        if (!sawTransientError && video.coverUrl.isNotBlank()) {
            val checkedAt = clockMs()
            coverMappingDao.upsert(
                CoverMappingEntity(
                    normalizedCode = normalizedCode,
                    canonicalSlug = video.id.trim().lowercase().ifBlank { normalizedSlug },
                    coverUrl123av = video.coverUrl,
                    isNegativeHit = false,
                    expiresAt = checkedAt + POSITIVE_CACHE_TTL_MS,
                    updatedAt = checkedAt
                )
            )
            return video.coverUrl
        }
        return null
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
            if (cached.isNegativeHit &&
                cached.expiresAt > now &&
                (!allowSearchFallback || cached.canonicalSlug.endsWith(SEARCHED_NEGATIVE_SUFFIX))
            ) {
                return null
            }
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
            val storedSlug = if (allowSearchFallback) {
                "$normalizedSlug$SEARCHED_NEGATIVE_SUFFIX"
            } else {
                normalizedSlug
            }
            coverMappingDao.upsert(
                CoverMappingEntity(
                    normalizedCode = normalizedCode,
                    canonicalSlug = storedSlug,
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
        private const val SEARCHED_NEGATIVE_SUFFIX = "#searched"
        private const val SQLITE_BATCH_CHUNK = 200
        private const val INITIAL_IMMEDIATE_EMIT_COUNT = 4
        private const val PROGRESS_EMIT_BATCH_SIZE = 2
        private const val PROGRESS_EMIT_INTERVAL_MS = 250L
    }
}
