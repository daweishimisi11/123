package com.av123.video.data.crosssite

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoVersionLink
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.defaultClusterPeerSiteId
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoCodeNormalizer
import com.av123.video.data.source.VideoDetail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 版本解析结果：同时暴露本次解析期间协调器产生的对端探测结果（命中本地缓存/提示时为 null） */
data class VersionResolution(
    val versions: List<VideoVersionLink>,
    val peerOutcome: PeerProbeOutcome? = null
)

/**
 * 跨站同片版本聚合解析器：
 * - 以归一化番号匹配对端站点同片版本
 * - 统一输出语义化标签（`123有码` / `123无码` / `LTX`）
 * - 优先消费 `peer_video_hints` 提示与本地详情缓存（零网络），缺失/过期时委托
 *   [PeerDetailFetchCoordinator] 单飞抓主页面；未注入协调器时保留旧探测路径（同样只抓主页面 + pace）
 * - 探测结果带 10 分钟 TTL 缓存，且对端条目双写后可直接复用，避免切换版本时二次请求
 * - 失败时静默降级，不影响当前详情页主流程
 */
class CrossSiteVersionResolver(
    private val siteRegistry: SiteRegistry,
    private val rateLimiter: CrossSiteRateLimiter = CrossSiteRateLimiter(),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val onPeerDetailFetched: (suspend (VideoDetail) -> Unit)? = null,
    private val lookupHintByCode: (suspend (normalizedCode: String, peerSiteId: String) -> PeerVideoHint?)? = null,
    private val lookupHintByPeerVideoId: (suspend (peerSiteId: String, peerVideoId: String) -> PeerVideoHint?)? = null,
    private val cachedPeerDetailLookup: (suspend (siteId: String, videoId: String) -> Video?)? = null,
    private val peerDetailCoordinator: PeerDetailFetchCoordinator? = null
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

    suspend fun resolveVersions(video: Video): List<VideoVersionLink> =
        resolveVersionsDetailed(video).versions

    suspend fun resolveVersions(
        video: Video,
        onPeerDetailFetched: (suspend (VideoDetail) -> Unit)?
    ): List<VideoVersionLink> =
        resolveVersionsDetailedInternal(video, onPeerDetailFetched).versions

    /**
     * 版本解析详细结果：与 [resolveVersions] 同逻辑，额外带回本次版本解析期间协调器产生的
     * [PeerProbeOutcome]，供详情增强顺序消费，避免瞬时失败路径二次发起完整探测。
     */
    suspend fun resolveVersionsDetailed(video: Video): VersionResolution =
        resolveVersionsDetailedInternal(video, onPeerDetailFetched = null)

    private suspend fun resolveVersionsDetailedInternal(
        video: Video,
        onPeerDetailFetched: (suspend (VideoDetail) -> Unit)?
    ): VersionResolution {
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
        if (normSlug.isBlank()) {
            return VersionResolution(deduplicateVersions(currentSiteId, video.id, localVersions))
        }

        val peerSiteId = defaultClusterPeerSiteId(currentSiteId)
            ?: return VersionResolution(deduplicateVersions(currentSiteId, video.id, localVersions))
        if (!siteRegistry.hasSite(peerSiteId)) {
            return VersionResolution(deduplicateVersions(currentSiteId, video.id, localVersions))
        }

        val peerResolution = if (localVersions.any { it.siteId == peerSiteId }) {
            // 对端映射已由缓存条目双写带回（或本站 HTML 已解析出），直接复用，不再发起第二次探测
            VersionResolution(emptyList())
        } else {
            runCatchingCancellable {
                rateLimiter.singleFlight(versionProbeDedupKey(peerSiteId, normSlug)) {
                    resolvePeerVersionsWithHints(
                        video = video,
                        normSlug = normSlug,
                        currentSiteId = currentSiteId,
                        peerSiteId = peerSiteId,
                        onPeerDetailFetched = onPeerDetailFetched
                    )
                }
            }.getOrDefault(VersionResolution(emptyList()))
        }
        val peerVersions = peerResolution.versions

        // 反向播种：把"本站版本"写进对端 slug 的缓存槽，用户切到对端页时
        // key 变成 (本站, 对端 slug)，可直接命中，不再依赖对端详情缓存是否已存在。
        // 这是冷启动（从未访问过对端详情页）下消除二次探测的关键。
        val peerLinks = (localVersions + peerVersions).filter {
            it.siteId == peerSiteId && it.videoId.isNotBlank()
        }
        if (peerLinks.isNotEmpty()) {
            seedReverseProbeCache(currentSiteId, video, peerLinks)
        }

        return VersionResolution(
            versions = deduplicateVersions(currentSiteId, video.id, localVersions + peerVersions),
            peerOutcome = peerResolution.peerOutcome
        )
    }

    /** 版本解析本地优先路由：提示 → 本地详情缓存 → 协调器单飞 → 旧探测回退 */
    private suspend fun resolvePeerVersionsWithHints(
        video: Video,
        normSlug: String,
        currentSiteId: String,
        peerSiteId: String,
        onPeerDetailFetched: (suspend (VideoDetail) -> Unit)?
    ): VersionResolution {
        val now = clockMs()
        val key = VersionProbeKey(peerSiteId, normSlug)
        val cachedProbe = probeCacheMutex.withLock { versionProbeCache[key] }
        if (cachedProbe != null) {
            if (cachedProbe.expiresAtMs > now) return VersionResolution(cachedProbe.versions)
            probeCacheMutex.withLock { versionProbeCache.remove(key) }
        }

        return when (currentSiteId) {
            LTXJAV_SITE_ID -> resolveForwardVersions(video, normSlug, peerSiteId, now, onPeerDetailFetched)
            DEFAULT_SITE_ID -> resolveReverseVersions(video, normSlug, peerSiteId, now, onPeerDetailFetched)
            else -> VersionResolution(emptyList())
        }
    }

    /** 正向（LTX → 123）：提示/本地 123 缓存优先，缺失时协调器单飞或旧探测回退 */
    private suspend fun resolveForwardVersions(
        video: Video,
        normSlug: String,
        peerSiteId: String,
        now: Long,
        onPeerDetailFetched: (suspend (VideoDetail) -> Unit)?
    ): VersionResolution {
        val normalizedCode = VideoCodeNormalizer.normalizeCode(video.id.ifBlank { video.code })

        // 1. 提示表
        val hint = if (normalizedCode.isNotBlank()) {
            runCatchingCancellable { lookupHintByCode?.invoke(normalizedCode, DEFAULT_SITE_ID) }.getOrNull()
        } else {
            null
        }
        if (hint != null && !hint.isExpired(now)) {
            if (hint.isMiss) {
                writeVersionProbeCache(DEFAULT_SITE_ID, normSlug, emptyList())
                return VersionResolution(emptyList())
            }
            if (hint.isHit) {
                val links = buildForwardLinksFromHint(video, hint)
                if (links.isNotEmpty()) {
                    writeVersionProbeCache(DEFAULT_SITE_ID, normSlug, links)
                    return VersionResolution(links)
                }
            }
        }

        // 2. 本地 123 详情缓存（任意语种均可）
        val cachedLookup = cachedPeerDetailLookup
        if (cachedLookup != null) {
            for (candidateSlug in VideoCodeNormalizer.candidatePeerSlugs(video.id, video.code)) {
                val cached = runCatchingCancellable {
                    cachedLookup.invoke(DEFAULT_SITE_ID, candidateSlug)
                }.getOrNull() ?: continue
                val links = buildForwardLinksFromVideo(
                    peerSiteId = DEFAULT_SITE_ID,
                    sourceVideo = video,
                    hit = cached,
                    fallbackDetailPath = buildPeerDetailPath(DEFAULT_SITE_ID, candidateSlug)
                )
                writeVersionProbeCache(DEFAULT_SITE_ID, normSlug, links)
                return VersionResolution(links)
            }
        }

        // 3. 统一协调器（只抓主页面 + 搜索兜底 + 单次写回）
        val coordinator = peerDetailCoordinator
        if (coordinator != null) {
            val outcome = coordinator.fetchPeerDetail(
                sourceVideo = video,
                peerSiteId = DEFAULT_SITE_ID,
                normalizedCode = normalizedCode,
                onPeerDetailFetched = onPeerDetailFetched ?: this.onPeerDetailFetched
            )
            if (outcome.versions.isEmpty() && outcome.transientFailure) {
                return VersionResolution(emptyList(), outcome)
            }
            writeVersionProbeCache(DEFAULT_SITE_ID, normSlug, outcome.versions)
            return VersionResolution(outcome.versions, outcome)
        }

        // 4. 旧探测回退（兼容未注入协调器的单测/调用方）
        return VersionResolution(probePeerVersions(video, normSlug, DEFAULT_SITE_ID, onPeerDetailFetched))
    }

    /** 反向（123 → LTX）：来源字段/提示/本地 LTX 缓存优先，缺失时协调器单飞或旧探测回退 */
    private suspend fun resolveReverseVersions(
        video: Video,
        normSlug: String,
        peerSiteId: String,
        now: Long,
        onPeerDetailFetched: (suspend (VideoDetail) -> Unit)?
    ): VersionResolution {
        val normalizedCode = VideoCodeNormalizer.normalizeCode(video.id.ifBlank { video.code })

        // 1. 123 侧提示的 source 字段（仅 sourceSiteId == LTX 且 sourceVideoId 非空才复用）
        val defaultHint = if (normalizedCode.isNotBlank()) {
            runCatchingCancellable { lookupHintByCode?.invoke(normalizedCode, DEFAULT_SITE_ID) }.getOrNull()
        } else {
            null
        }
        if (defaultHint != null && !defaultHint.isExpired(now)) {
            ltxLinkFromSourceHint(defaultHint)?.let { link ->
                writeVersionProbeCache(LTXJAV_SITE_ID, normSlug, listOf(link))
                return VersionResolution(listOf(link))
            }
        }

        // 2. 按 123 对端 slug 反查提示（先规范化 slug，必要时再试原始 id）
        val peerVideoIdLookup = lookupHintByPeerVideoId
        if (peerVideoIdLookup != null) {
            val keys = listOf(normSlug, video.id.trim()).filter { it.isNotBlank() }.distinct()
            for (key in keys) {
                val hint = runCatchingCancellable {
                    peerVideoIdLookup.invoke(DEFAULT_SITE_ID, key)
                }.getOrNull() ?: continue
                if (hint.isExpired(now)) continue
                ltxLinkFromSourceHint(hint)?.let { link ->
                    writeVersionProbeCache(LTXJAV_SITE_ID, normSlug, listOf(link))
                    return VersionResolution(listOf(link))
                }
            }
        }

        // 3. LTX 侧提示（此前已有 123 → LTX 探测结果）
        val ltxHint = if (normalizedCode.isNotBlank()) {
            runCatchingCancellable { lookupHintByCode?.invoke(normalizedCode, LTXJAV_SITE_ID) }.getOrNull()
        } else {
            null
        }
        if (ltxHint != null && !ltxHint.isExpired(now)) {
            if (ltxHint.isMiss) {
                writeVersionProbeCache(LTXJAV_SITE_ID, normSlug, emptyList())
                return VersionResolution(emptyList())
            }
            if (ltxHint.isHit && ltxHint.peerVideoId.isNotBlank()) {
                val link = VideoVersionLink(
                    videoId = ltxHint.peerVideoId,
                    label = "LTX",
                    path = ltxHint.peerDetailPath.ifBlank { "/video/${ltxHint.peerVideoId}" },
                    siteId = LTXJAV_SITE_ID
                )
                writeVersionProbeCache(LTXJAV_SITE_ID, normSlug, listOf(link))
                return VersionResolution(listOf(link))
            }
        }

        // 4. 本地 LTX 详情缓存
        val cachedLookup = cachedPeerDetailLookup
        if (cachedLookup != null && normSlug.isNotBlank()) {
            val cached = runCatchingCancellable {
                cachedLookup.invoke(LTXJAV_SITE_ID, normSlug)
            }.getOrNull()
            if (cached != null) {
                val link = VideoVersionLink(
                    videoId = cached.id.ifBlank { normSlug },
                    label = "LTX",
                    path = cached.detailPath.ifBlank { "/video/${cached.id.ifBlank { normSlug }}" },
                    siteId = LTXJAV_SITE_ID
                )
                writeVersionProbeCache(LTXJAV_SITE_ID, normSlug, listOf(link))
                return VersionResolution(listOf(link))
            }
        }

        // 5. 网络兜底
        val coordinator = peerDetailCoordinator
        if (coordinator != null) {
            val outcome = coordinator.fetchPeerDetail(
                sourceVideo = video,
                peerSiteId = LTXJAV_SITE_ID,
                normalizedCode = normalizedCode,
                onPeerDetailFetched = onPeerDetailFetched ?: this.onPeerDetailFetched
            )
            if (outcome.versions.isEmpty() && outcome.transientFailure) {
                return VersionResolution(emptyList(), outcome)
            }
            writeVersionProbeCache(LTXJAV_SITE_ID, normSlug, outcome.versions)
            return VersionResolution(outcome.versions, outcome)
        }

        return VersionResolution(probePeerVersions(video, normSlug, LTXJAV_SITE_ID, onPeerDetailFetched))
    }

    private fun buildForwardLinksFromHint(video: Video, hint: PeerVideoHint): List<VideoVersionLink> {
        val primaryId = hint.peerVideoId.trim().ifBlank {
            hint.peerDetailPath.trim().substringAfterLast('/').trim()
        }
        if (primaryId.isBlank()) return emptyList()
        val code = hint.peerCode.ifBlank { video.code }
        val primary = VideoVersionLink(
            videoId = primaryId,
            label = VideoCodeNormalizer.inferVersionLabel(
                siteId = DEFAULT_SITE_ID,
                slug = primaryId,
                code = code
            ),
            path = hint.peerDetailPath.trim().ifBlank { buildPeerDetailPath(DEFAULT_SITE_ID, primaryId) },
            siteId = DEFAULT_SITE_ID
        )
        val extras = if (hint.hasDetailFields) {
            decodeAlternateVersions(hint.alternateVersionsJson).map { link ->
                link.copy(
                    siteId = DEFAULT_SITE_ID,
                    label = VideoCodeNormalizer.inferVersionLabel(
                        siteId = DEFAULT_SITE_ID,
                        slug = link.videoId,
                        code = code,
                        existingLabel = link.label
                    )
                )
            }
        } else {
            emptyList()
        }
        return listOf(primary) + extras
    }

    private fun buildForwardLinksFromVideo(
        peerSiteId: String,
        sourceVideo: Video,
        hit: Video,
        fallbackDetailPath: String
    ): List<VideoVersionLink> {
        val primaryId = hit.id.trim().ifBlank { fallbackDetailPath.substringAfterLast('/').trim() }
        if (primaryId.isBlank()) return emptyList()
        val code = hit.code.ifBlank { sourceVideo.code }
        val primary = VideoVersionLink(
            videoId = primaryId,
            label = VideoCodeNormalizer.inferVersionLabel(
                siteId = peerSiteId,
                slug = primaryId,
                code = code
            ),
            path = hit.detailPath.trim().ifBlank { fallbackDetailPath },
            siteId = peerSiteId
        )
        val extras = hit.alternateVersions.map { link ->
            link.copy(
                siteId = peerSiteId,
                label = VideoCodeNormalizer.inferVersionLabel(
                    siteId = peerSiteId,
                    slug = link.videoId,
                    code = code,
                    existingLabel = link.label
                )
            )
        }
        return listOf(primary) + extras
    }

    /** 反向链接必须校验来源站点为 LTX 且来源 videoId 非空，避免 sourceSiteId=123 误构造 */
    private fun ltxLinkFromSourceHint(hint: PeerVideoHint): VideoVersionLink? {
        if (!hint.isHit) return null
        if (hint.sourceSiteId != LTXJAV_SITE_ID) return null
        val sourceVideoId = hint.sourceVideoId.trim()
        if (sourceVideoId.isBlank()) return null
        return VideoVersionLink(
            videoId = sourceVideoId,
            label = "LTX",
            path = hint.sourceDetailPath.trim().ifBlank { "/video/$sourceVideoId" },
            siteId = LTXJAV_SITE_ID
        )
    }

    private suspend fun writeVersionProbeCache(
        peerSiteId: String,
        normSlug: String,
        versions: List<VideoVersionLink>
    ) {
        val key = VersionProbeKey(peerSiteId, normSlug)
        probeCacheMutex.withLock {
            versionProbeCache[key] = CachedVersionProbe(
                versions = versions,
                expiresAtMs = clockMs() + VERSION_PROBE_TTL_MS
            )
        }
    }

    private fun buildPeerDetailPath(peerSiteId: String, slug: String): String {
        if (peerSiteId == LTXJAV_SITE_ID) return "/video/$slug"
        val config = runCatching { siteRegistry.siteConfig(peerSiteId) }.getOrNull()
        val localePrefix = config?.localePath?.trim('/')?.let { if (it.isBlank()) "" else "/$it" } ?: ""
        val videoSeg = config?.videoPathSegment?.trim('/')?.ifBlank { "v" } ?: "v"
        return "$localePrefix/$videoSeg/$slug"
    }

    /**
     * 以对端 slug 为 key 写入"回到本站"的版本链接，TTL 与正向探测一致。
     * 已有未过期条目时保留原值：对端页可能已经解析出更完整的映射。
     */
    private suspend fun seedReverseProbeCache(
        currentSiteId: String,
        currentVideo: Video,
        peerLinks: List<VideoVersionLink>
    ) {
        val currentLink = VideoVersionLink(
            videoId = currentVideo.id,
            label = VideoCodeNormalizer.inferVersionLabel(
                siteId = currentSiteId,
                slug = currentVideo.id,
                code = currentVideo.code
            ),
            path = currentVideo.detailPath,
            siteId = currentSiteId
        )
        val expiresAt = clockMs() + VERSION_PROBE_TTL_MS
        probeCacheMutex.withLock {
            val now = clockMs()
            peerLinks.forEach { peer ->
                val peerSlug = VideoCodeNormalizer.normalizeSlug(peer.videoId)
                if (peerSlug.isBlank()) return@forEach
                val key = VersionProbeKey(currentSiteId, peerSlug)
                val existing = versionProbeCache[key]
                if (existing != null && existing.expiresAtMs > now) return@forEach
                versionProbeCache[key] = CachedVersionProbe(
                    versions = listOf(currentLink),
                    expiresAtMs = expiresAt
                )
            }
        }
    }

    /** 探测入口：命中 TTL 缓存直接返回；网络异常不写缓存，下次仍可重试 */
    internal suspend fun probePeerVersions(
        sourceVideo: Video,
        normSlug: String,
        peerSiteId: String,
        onPeerDetailFetched: (suspend (VideoDetail) -> Unit)? = null
    ): List<VideoVersionLink> {
        val key = VersionProbeKey(peerSiteId, normSlug)
        val now = clockMs()
        val cached = probeCacheMutex.withLock { versionProbeCache[key] }
        if (cached != null) {
            if (cached.expiresAtMs > now) return cached.versions
            probeCacheMutex.withLock { versionProbeCache.remove(key) }
        }

        val result = try {
            probePeerVersionsUncached(sourceVideo, normSlug, peerSiteId, onPeerDetailFetched)
        } catch (_: TransientProbeFailure) {
            // 详情页瞬时失败且搜索无命中：不能当作“确认无此版本”写入 TTL 缓存
            return emptyList()
        }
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
        peerSiteId: String,
        onPeerDetailFetched: (suspend (VideoDetail) -> Unit)?
    ): List<VideoVersionLink> {
        val peerConfig = siteRegistry.siteConfig(peerSiteId)
        val peerSite = siteRegistry.siteFor(peerSiteId)
        val detailCallback = onPeerDetailFetched ?: this.onPeerDetailFetched

        if (peerSiteId == LTXJAV_SITE_ID) {
            val directPath = "/video/$normSlug"
            var transientFailure = false
            val directDetail = try {
                rateLimiter.pace {
                    peerSite.fetchVideoDetailMainOnly(
                        Video(
                            id = normSlug,
                            title = "",
                            category = "",
                            detailPath = directPath,
                            siteId = LTXJAV_SITE_ID
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                transientFailure = true
                null
            }
            val directHit = directDetail?.video

            if (directHit != null) {
                val normalizedHit = directHit.copy(
                    siteId = directHit.siteId.ifBlank { LTXJAV_SITE_ID },
                    detailPath = directHit.detailPath.ifBlank { directPath }
                )
                detailCallback?.let { cb ->
                    runCatchingCancellable { cb(directDetail.copy(video = normalizedHit)) }
                }
                return listOf(
                    VideoVersionLink(
                        videoId = normalizedHit.id,
                        label = "LTX",
                        path = normalizedHit.detailPath,
                        siteId = LTXJAV_SITE_ID
                    )
                )
            }

            val searchHit = runCatchingCancellable {
                rateLimiter.pace { peerSite.search(VideoCodeNormalizer.normalizeCode(normSlug), 1) }
                    .videos
                    .firstOrNull { candidate ->
                        VideoCodeNormalizer.normalizeSlug(candidate.id) == normSlug ||
                            VideoCodeNormalizer.normalizeSlug(candidate.code) == normSlug
                    }
            }.getOrThrow()
            if (searchHit == null) {
                if (transientFailure) throw TransientProbeFailure()
                return emptyList()
            }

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

        var transientFailure = false
        for (candidateSlug in candidates) {
            val detailPath = "$localePrefix/$videoSeg/$candidateSlug"
            val detail = try {
                rateLimiter.pace {
                    peerSite.fetchVideoDetailMainOnly(
                        Video(
                            id = candidateSlug,
                            title = "",
                            category = "",
                            detailPath = detailPath,
                            siteId = peerSiteId
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                transientFailure = true
                null
            }
            val hit = detail?.video

            if (hit != null) {
                val normalizedHit = hit.copy(
                    siteId = hit.siteId.ifBlank { peerSiteId },
                    detailPath = hit.detailPath.ifBlank { detailPath }
                )
                detailCallback?.let { cb ->
                    runCatchingCancellable { cb(detail.copy(video = normalizedHit)) }
                }
                val primaryLink = VideoVersionLink(
                    videoId = normalizedHit.id,
                    label = VideoCodeNormalizer.inferVersionLabel(
                        siteId = peerSiteId,
                        slug = normalizedHit.id,
                        code = normalizedHit.code.ifBlank { sourceVideo.code }
                    ),
                    path = normalizedHit.detailPath,
                    siteId = peerSiteId
                )
                val extras = normalizedHit.alternateVersions.map { link ->
                    link.copy(
                        siteId = peerSiteId,
                        label = VideoCodeNormalizer.inferVersionLabel(
                            siteId = peerSiteId,
                            slug = link.videoId,
                            code = normalizedHit.code.ifBlank { sourceVideo.code },
                            existingLabel = link.label
                        )
                    )
                }
                return listOf(primaryLink) + extras
            }
        }

        val searchHits = runCatchingCancellable {
            rateLimiter.pace { peerSite.search(VideoCodeNormalizer.normalizeCode(normSlug), 1) }
                .videos
                .filter { candidate ->
                    VideoCodeNormalizer.normalizeSlug(candidate.id) == normSlug ||
                        VideoCodeNormalizer.normalizeSlug(candidate.code) == normSlug
                }
                .take(2)
        }.getOrThrow()
        if (searchHits.isEmpty() && transientFailure) throw TransientProbeFailure()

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

    /** 探测过程中出现瞬时网络/解析失败且未找到明确结果：本次返回空，但不写入 TTL 缓存 */
    private class TransientProbeFailure : Exception()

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
