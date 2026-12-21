package com.av123.video.data.repository

import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.crosssite.CrossSiteRateLimiter
import com.av123.video.data.crosssite.CrossSiteVersionResolver
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.model.VideoVersionLink
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.SiteUrls
import com.av123.video.data.source.VideoCodeNormalizer
import com.av123.video.data.source.VideoDetail
import com.av123.video.data.source.VideoSite
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 详情页跨站增强职责：跨站封面升级、对端简介/发布日期补全、跨站版本聚合与缓存回写。
 *
 * 其中 [peerDetailPersistMutex] 负责对端详情缓存写入与版本链接回写之间的互斥，
 * 避免探测回写与补全落盘并发覆盖同一对端缓存条目。
 */
internal class DetailCrossSiteEnricher(
    private val siteProvider: (String) -> VideoSite,
    private val pageCacheStore: PageCacheStore,
    private val siteRegistry: SiteRegistry?,
    private val coverResolver: CrossSiteCoverResolver?,
    private val versionResolver: CrossSiteVersionResolver?,
    private val crossSiteRateLimiter: CrossSiteRateLimiter?,
    private val normalizeSiteId: (String) -> String,
    private val applyLocalCachedCover: suspend (Video) -> Video,
    private val applyLocalCachedActressAvatars: suspend (Video) -> Video,
    private val applyLocalCachedActressJapaneseNames: suspend (Video) -> Video,
    private val mergeChipAvatars: (Video, Video) -> Video,
    private val mergeVideo: (Video, Video, String) -> Video
) {
    private val peerDetailPersistMutex = Mutex()

    /**
     * 异步跨站增强：
     * - LtxJav 尝试升级为同番号 123av 高清封面（详情页允许 search 兜底）
     * - LtxJav 缺少简介 / 发布日期时，按候选 slug 顺序读取/拉取同番号 123av 页面补齐
     * - 双向探测同番号跨站片源版本并聚合到 `alternateVersions`
     * 仅更新增强结果并回写详情磁盘缓存，失败静默降级。
     */
    suspend fun enrichCrossSite(
        video: Video,
        related: List<Video> = emptyList()
    ): Video = coroutineScope {
        val normalized = if (video.siteId.isBlank()) video.copy(siteId = DEFAULT_SITE_ID) else video
        val coverDeferred = async {
            coverResolver?.let {
                runCatchingCancellable { it.resolveCover(normalized, allowSearchFallback = true) }
                    .getOrNull()
            } ?: normalized
        }
        val versionsDeferred = async {
            versionResolver?.let { resolver ->
                runCatchingCancellable {
                    resolver.resolveVersions(normalized) { peerDetail ->
                        persistProbedPeerDetail(
                            sourceVideo = normalized,
                            peerDetail = peerDetail
                        )
                    }
                }.getOrNull()
            }
        }
        val peerDetailDeferred = async {
            if (normalized.siteId == LTXJAV_SITE_ID && needsPeerDetail(normalized)) {
                runCatchingCancellable { resolvePeerDetailForLtx(normalized) }.getOrNull()
            } else {
                null
            }
        }

        val withCover = coverDeferred.await()
        val resolvedVersions = versionsDeferred.await()
        val peerDetail = peerDetailDeferred.await()
        val mergedCover = CoverUrlPolicy.mergePreferBetterCover(withCover, normalized)
        val enriched = mergedCover.copy(
            alternateVersions = resolvedVersions?.ifEmpty { mergedCover.alternateVersions } ?: mergedCover.alternateVersions,
            synopsis = mergedCover.synopsis.ifBlank { peerDetail?.synopsis.orEmpty() },
            infoRows = mergePeerReleaseDateRow(
                current = mergedCover.infoRows,
                peerRows = listOfNotNull(peerDetail?.releaseDateRow)
            )
        )
        if (enriched != normalized) {
            runCatchingCancellable {
                val latestCached = pageCacheStore.getDetail(enriched.id, enriched.siteId)?.first?.video
                val toPersist = if (latestCached != null) {
                    val avatarMerged = mergeChipAvatars(enriched, latestCached)
                    CoverUrlPolicy.mergePreferBetterCover(avatarMerged, latestCached)
                } else {
                    enriched
                }
                pageCacheStore.putDetail(
                    videoId = toPersist.id,
                    video = toPersist,
                    related = related,
                    siteId = toPersist.siteId
                )
                // 把当前站点版本补进对端已存在的缓存条目，切过去后无需再探测
                writeBackVersionToPeerCache(toPersist, resolvedVersions)
            }
        }
        enriched
    }

    /**
     * 探测成功后，仅向“已存在”的对端详情缓存追加当前站点版本链接。
     * 红线：只追加、不去重覆盖对端自身解析出的 alternateVersions，不凭空造缓存条目。
     */
    private suspend fun writeBackVersionToPeerCache(
        currentVideo: Video,
        resolvedVersions: List<VideoVersionLink>?
    ) {
        if (resolvedVersions == null || currentVideo.id.isBlank()) return
        val registry = siteRegistry ?: return
        val currentSiteId = normalizeSiteId(currentVideo.siteId)
        val peerSiteId = if (currentSiteId == LTXJAV_SITE_ID) DEFAULT_SITE_ID else LTXJAV_SITE_ID
        if (peerSiteId == currentSiteId) return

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
        // 优先按探测到的对端链接 id 找条目，兼容两站 slug 不一致的情况
        val peerVideoIds = linkedSetOf<String>()
        resolvedVersions
            .asSequence()
            .filter { registry.normalizeSiteId(it.siteId) == peerSiteId }
            .mapNotNull { it.videoId.takeIf(String::isNotBlank) }
            .forEach(peerVideoIds::add)
        peerVideoIds += currentVideo.id

        for (peerVideoId in peerVideoIds) {
            peerDetailPersistMutex.withLock {
                val cached = pageCacheStore.getDetail(peerVideoId, peerSiteId)?.first ?: return@withLock
                val merged = appendVersionLink(cached.video, currentLink)
                if (merged == cached.video) return@withLock
                runCatchingCancellable {
                    pageCacheStore.putDetail(
                        videoId = merged.id.ifBlank { peerVideoId },
                        video = merged,
                        related = cached.related,
                        siteId = peerSiteId
                    )
                }
            }
        }
    }

    /**
     * 跨站探测或补全拉取到完整对端 [VideoDetail] 后立即预热写入 `pageCacheStore`：
     * - 已有缓存时保留其原有 `alternateVersions` 顺序与更优封面，同时合并新字段与回链；
     * - 尚无缓存时补全本地演员日文名/头像/封面与反向版本链接后落盘，切到对端页直接命中热缓存。
     */
    private suspend fun persistProbedPeerDetail(
        sourceVideo: Video,
        peerDetail: VideoDetail
    ) {
        val rawPeer = peerDetail.video ?: return
        val peerId = rawPeer.id.trim()
        if (peerId.isBlank()) return
        val peerSiteId = normalizeSiteId(rawPeer.siteId.ifBlank { DEFAULT_SITE_ID })
        val normalizedPeer = rawPeer.copy(id = peerId, siteId = peerSiteId)
        val sourceSiteId = normalizeSiteId(sourceVideo.siteId)
        val backLink = if (sourceVideo.id.isNotBlank() && sourceSiteId != peerSiteId) {
            VideoVersionLink(
                videoId = sourceVideo.id,
                label = VideoCodeNormalizer.inferVersionLabel(
                    siteId = sourceSiteId,
                    slug = sourceVideo.id,
                    code = sourceVideo.code
                ),
                path = sourceVideo.detailPath,
                siteId = sourceSiteId
            )
        } else {
            null
        }

        val preparedPeer = applyLocalCachedCover(
            applyLocalCachedActressAvatars(
                applyLocalCachedActressJapaneseNames(normalizedPeer)
            )
        )
        val rawRelated = dedupRelated(peerDetail.relatedStatic, preparedPeer.id, DetailRepository.RELATED_MAX_POOL)
        val upgradedRelated = coverResolver?.let { resolver ->
            runCatchingCancellable { resolver.applyCachedCovers(rawRelated) }.getOrNull()
        } ?: rawRelated

        peerDetailPersistMutex.withLock {
            val existing = pageCacheStore.getDetail(peerId, peerSiteId)?.first
            val mergedVideo = if (existing != null) {
                var merged = mergeVideo(existing.video, preparedPeer, peerSiteId)
                    .copy(alternateVersions = existing.video.alternateVersions)
                preparedPeer.alternateVersions.forEach { link ->
                    merged = appendVersionLink(merged, link)
                }
                if (backLink != null) {
                    merged = appendVersionLink(merged, backLink)
                }
                merged
            } else {
                var fresh = preparedPeer
                if (backLink != null) {
                    fresh = appendVersionLink(fresh, backLink)
                }
                fresh
            }
            val finalRelated = if (existing != null && existing.related.isNotEmpty() && upgradedRelated.isEmpty()) {
                existing.related
            } else {
                upgradedRelated
            }
            runCatchingCancellable {
                pageCacheStore.putDetail(
                    videoId = mergedVideo.id,
                    video = mergedVideo,
                    related = finalRelated,
                    siteId = peerSiteId
                )
            }
        }
    }

    /** 只追加不存在的 `(siteId, videoId)`，保留对端自身解析结果及其顺序 */
    internal fun appendVersionLink(video: Video, link: VideoVersionLink): Video {
        if (video.alternateVersions.any { versionLinkKey(it) == versionLinkKey(link) }) return video
        return video.copy(alternateVersions = video.alternateVersions + link)
    }

    private fun versionLinkKey(link: VideoVersionLink): String =
        "${normalizeSiteId(link.siteId)}|${link.videoId}"

    /**
     * LTX 详情页缺少简介 / 发布日期时才去同番号 123 页面补齐。
     */
    private fun needsPeerDetail(video: Video): Boolean =
        video.synopsis.isBlank() ||
            video.infoRows.none(::isReleaseDateInfoRow)

    /**
     * 读取同番号 123 页面的简介 / 发布日期（与简介搬运同一路径）：
     * 先读本地 123 详情缓存，未命中再按候选 slug 顺序请求 123 详情页。
     */
    private suspend fun resolvePeerDetailForLtx(video: Video): PeerDetailEnrichment? {
        if (video.siteId != LTXJAV_SITE_ID) return null
        if (siteRegistry != null && !siteRegistry.hasSite(DEFAULT_SITE_ID)) return null
        val candidates = VideoCodeNormalizer.candidatePeerSlugs(video.id, video.code)
        if (candidates.isEmpty()) return null

        val peerConfig = siteRegistry?.siteConfig(DEFAULT_SITE_ID)
        val localePrefix = peerConfig?.localePath?.trim('/')?.let { if (it.isBlank()) "" else "/$it" } ?: "/cn"
        val videoSeg = peerConfig?.videoPathSegment?.trim('/')?.ifBlank { "v" } ?: "v"
        val peerSite = siteProvider(DEFAULT_SITE_ID)

        for (candidateSlug in candidates) {
            val cached = runCatchingCancellable {
                pageCacheStore.getDetail(candidateSlug, DEFAULT_SITE_ID)?.first?.video
            }.getOrNull()
            if (cached != null && matchesCurrentLocale(cached, localePrefix)) {
                val fromCache = peerDetailEnrichmentOf(cached)
                if (!fromCache.isEmpty) return fromCache
                continue
            }

            val detailPath = "$localePrefix/$videoSeg/$candidateSlug"
            val fetchedDetail = runCatchingCancellable {
                val fetchAction: suspend () -> VideoDetail? = {
                    peerSite.fetchVideoDetail(
                        Video(
                            id = candidateSlug,
                            title = "",
                            category = "",
                            detailPath = detailPath,
                            siteId = DEFAULT_SITE_ID
                        )
                    )
                }
                crossSiteRateLimiter?.dedup("synopsis:$DEFAULT_SITE_ID:$detailPath", fetchAction)
                    ?: fetchAction()
            }.getOrNull()

            val fetched = fetchedDetail?.video
            if (fetched != null) {
                persistProbedPeerDetail(
                    sourceVideo = video,
                    peerDetail = fetchedDetail.copy(
                        video = fetched.copy(
                            siteId = fetched.siteId.ifBlank { DEFAULT_SITE_ID },
                            detailPath = fetched.detailPath.ifBlank { detailPath }
                        )
                    )
                )
            }
            val fromNetwork = fetched?.let(::peerDetailEnrichmentOf)
            if (fromNetwork != null && !fromNetwork.isEmpty) return fromNetwork
        }
        return null
    }

    /** 从对端 123 条目中提取可补全到 LTX 详情页的字段（空值一律丢弃，避免覆盖本站内容） */
    private fun peerDetailEnrichmentOf(peer: Video): PeerDetailEnrichment =
        PeerDetailEnrichment(
            synopsis = peer.synopsis.trim(),
            releaseDateRow = peer.infoRows.firstOrNull(::isReleaseDateInfoRow)
        )

    /** LTX 详情页从同番号 123av 页面补全的字段 */
    private data class PeerDetailEnrichment(
        val synopsis: String = "",
        val releaseDateRow: VideoInfoRow? = null
    ) {
        val isEmpty: Boolean
            get() = synopsis.isBlank() && releaseDateRow == null
    }

    private fun matchesCurrentLocale(cached: Video, localePrefix: String): Boolean {
        if (localePrefix.isBlank()) return true
        val path = cached.detailPath.ifBlank {
            cached.sourcePageUrl.takeIf { it.startsWith("http", ignoreCase = true) }
                ?.let(SiteUrls::pathAndQuery)
                .orEmpty()
        }.trim()
        if (path.isBlank()) return true
        return path.startsWith("$localePrefix/", ignoreCase = true) ||
            path.equals(localePrefix, ignoreCase = true)
    }
}
