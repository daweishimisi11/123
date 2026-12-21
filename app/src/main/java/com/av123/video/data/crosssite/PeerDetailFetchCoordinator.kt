package com.av123.video.data.crosssite

import com.av123.video.data.db.PeerVideoHintDao
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoVersionLink
import com.av123.video.data.net.HttpStatusException
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoCodeNormalizer
import com.av123.video.data.source.VideoDetail
import com.av123.video.data.source.VideoSite
import kotlinx.coroutines.CancellationException

/** 对端详情单飞协调结果：详情、版本链接、写入后的提示与瞬时失败标记 */
data class PeerProbeOutcome(
    val detail: VideoDetail? = null,
    val versions: List<VideoVersionLink> = emptyList(),
    val hint: PeerVideoHint? = null,
    val transientFailure: Boolean = false,
    /** 搜索兜底命中时卡片自带的对端封面（未解析，可能为相对 URL；无封面为空串） */
    val coverUrl: String = ""
)

/**
 * 对端详情统一单飞协调器：
 * - 单飞 key 为 `peer-detail:{peerSiteId}:{normalizedCode}`，覆盖整轮候选序列主页面抓取
 *   （`fetchVideoDetailMainOnly`）+ 搜索兜底 + 写提示 + 单次 `persistProbedPeerDetail` 回调；
 * - 回调只在单飞块内部执行一次，并发等待方直接消费返回的 [PeerProbeOutcome]，不再重复写回；
 * - 每次实际 HTTP 请求经 [CrossSiteRateLimiter.pace] 限速（外层仅 `singleFlight`，严禁嵌套许可）。
 */
class PeerDetailFetchCoordinator(
    private val siteProvider: (String) -> VideoSite,
    private val siteRegistry: SiteRegistry,
    private val rateLimiter: CrossSiteRateLimiter,
    private val peerVideoHintDao: PeerVideoHintDao? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    /** 由装配层 / DetailRepository 注入，用于单飞块内命中后最多执行一次对端详情写回 */
    var onPersistProbedPeerDetail: (suspend (sourceVideo: Video, peerDetail: VideoDetail) -> Unit)? = null

    /**
     * 抓取/复用对端详情（外层 singleFlight，内部每次 HTTP 经 pace）。
     *
     * @param onPeerDetailFetched 单次调用专用写回回调；传入时优先于全局 [onPersistProbedPeerDetail]
     *   且不再触发全局写回（避免双写）。当前生产调用方均未传该参数，保留以兼容旧单测/调用方；
     *   若未来有调用方需要全局持久化，应改为不传该参数或在回调内自行调用全局持久化。
     */
    suspend fun fetchPeerDetail(
        sourceVideo: Video,
        peerSiteId: String,
        normalizedCode: String,
        candidates: List<String> = VideoCodeNormalizer.candidatePeerSlugs(sourceVideo.id, sourceVideo.code),
        preferredDetailPath: String? = null,
        onPeerDetailFetched: (suspend (VideoDetail) -> Unit)? = null
    ): PeerProbeOutcome {
        val key = "peer-detail:$peerSiteId:$normalizedCode"
        return rateLimiter.singleFlight(key) {
            fetchPeerDetailUncached(
                sourceVideo = sourceVideo,
                peerSiteId = peerSiteId,
                normalizedCode = normalizedCode,
                candidates = candidates,
                preferredDetailPath = preferredDetailPath,
                onPeerDetailFetched = onPeerDetailFetched
            )
        }
    }

    private suspend fun fetchPeerDetailUncached(
        sourceVideo: Video,
        peerSiteId: String,
        normalizedCode: String,
        candidates: List<String>,
        preferredDetailPath: String?,
        onPeerDetailFetched: (suspend (VideoDetail) -> Unit)?
    ): PeerProbeOutcome {
        val now = clockMs()
        val peerSite = runCatchingCancellable { siteProvider(peerSiteId) }.getOrNull()
            ?: return PeerProbeOutcome()
        val preferred = preferredDetailPath?.trim()?.takeIf { it.isNotBlank() }

        var transientFailure = false
        var sawParseFailure = false
        var sawDefinitiveMiss = false
        val directTargets: List<Pair<String, String>> = if (preferred != null) {
            val slug = preferred.substringAfterLast('/').trim().ifBlank {
                candidates.firstOrNull { it.isNotBlank() }.orEmpty()
            }
            listOf(slug to preferred)
        } else {
            candidates
                .filter { it.isNotBlank() }
                .distinct()
                .map { slug -> slug to buildDetailPath(peerSiteId, slug) }
        }

        for ((candidateSlug, detailPath) in directTargets) {
            val reference = Video(
                id = candidateSlug,
                title = "",
                category = "",
                detailPath = detailPath,
                siteId = peerSiteId
            )
            val detail = try {
                rateLimiter.pace { peerSite.fetchVideoDetailMainOnly(reference) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpStatusException) {
                if (e.code == 404 || e.code == 410) {
                    sawDefinitiveMiss = true
                } else {
                    transientFailure = true
                }
                null
            } catch (_: Throwable) {
                transientFailure = true
                null
            }
            val hit = detail?.video
            if (hit == null && detail != null) {
                // 2xx 但 video 为空（空页面/解析失败）属于非明确结果，不能写 miss
                sawParseFailure = true
            }
            if (hit != null) {
                val normalizedHit = hit.copy(
                    siteId = hit.siteId.ifBlank { peerSiteId },
                    detailPath = hit.detailPath.ifBlank { detailPath }
                )
                val normalizedDetail = detail.copy(video = normalizedHit)
                val hint = writeFullPeerVideoHint(
                    dao = peerVideoHintDao,
                    normalizedCode = normalizedCode,
                    peerSiteId = peerSiteId,
                    peerVideo = normalizedHit,
                    detailPath = normalizedHit.detailPath,
                    sourceVideo = sourceVideo,
                    nowMs = now,
                    fallbackPeerVideoId = candidateSlug
                )
                val perCall = onPeerDetailFetched
                if (perCall != null) {
                    runCatchingCancellable { perCall(normalizedDetail) }
                } else {
                    onPersistProbedPeerDetail?.let { callback ->
                        runCatchingCancellable { callback(sourceVideo, normalizedDetail) }
                    }
                }
                val versions = buildVersionsFromVideo(peerSiteId, sourceVideo, normalizedHit, normalizedHit.detailPath)
                return PeerProbeOutcome(
                    detail = normalizedDetail,
                    versions = versions,
                    hint = hint
                )
            }
        }

        // 已知唯一路径（来自 hasDetailFields=false 部分提示）：只抓该路径，不做搜索兜底，也不写 miss
        if (preferred != null) {
            return PeerProbeOutcome(transientFailure = transientFailure || sawParseFailure)
        }

        val rawBase = sourceVideo.id.ifBlank { sourceVideo.code }.ifBlank { normalizedCode }
        val normSlug = VideoCodeNormalizer.normalizeSlug(rawBase)
        val query = VideoCodeNormalizer.normalizeCode(rawBase).ifBlank { normSlug }
        var searchExecuted = false
        var searchConfirmedNoMatch = false
        val searchPage = try {
            searchExecuted = true
            rateLimiter.pace { peerSite.search(query, 1) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            transientFailure = true
            null
        }
        val searchHits = searchPage?.videos.orEmpty()
            .filter { candidate ->
                normSlug.isNotBlank() && (
                    VideoCodeNormalizer.normalizeSlug(candidate.id) == normSlug ||
                        VideoCodeNormalizer.normalizeSlug(candidate.code) == normSlug
                    )
            }
            .take(2)
        // 空白/不可识别的搜索页（改版解析失败/验证页）不是“确认无匹配”
        val searchPageUnrecognizable = searchPage != null &&
            searchPage.videos.isEmpty() &&
            !isRecognizableSearchPage(searchPage)

        if (searchHits.isNotEmpty()) {
            val first = searchHits.first()
            val firstPath = first.detailPath.trim().ifBlank { buildDetailPath(peerSiteId, first.id) }
            // 搜索卡片仅写部分提示（hasDetailFields=false），不抓详情、不触发 persist 回调
            val hint = writePartialPeerVideoHint(
                dao = peerVideoHintDao,
                normalizedCode = normalizedCode,
                peerSiteId = peerSiteId,
                peerVideoId = first.id,
                peerDetailPath = firstPath,
                peerCode = first.code,
                sourceVideo = sourceVideo,
                nowMs = now
            )
            val versions = searchHits.map { card ->
                val path = card.detailPath.trim().ifBlank { buildDetailPath(peerSiteId, card.id) }
                VideoVersionLink(
                    videoId = card.id,
                    label = VideoCodeNormalizer.inferVersionLabel(
                        siteId = peerSiteId,
                        slug = card.id,
                        code = card.code.ifBlank { sourceVideo.code }
                    ),
                    path = path,
                    siteId = peerSiteId
                )
            }
            return PeerProbeOutcome(
                detail = null,
                versions = versions,
                hint = hint,
                transientFailure = false,
                coverUrl = first.coverUrl.trim()
            )
        }

        if (transientFailure || searchPageUnrecognizable) {
            return PeerProbeOutcome(transientFailure = true)
        }
        if (searchExecuted && searchHits.isEmpty()) {
            // 搜索请求成功且确认无匹配（无异常抛出且页面可识别）
            searchConfirmedNoMatch = true
        }

        // 仅「全部候选明确 404/410、无 200 解析失败/空详情、无瞬时错误、搜索确认无匹配」才写 miss
        if (!sawDefinitiveMiss || !searchExecuted || !searchConfirmedNoMatch) {
            return PeerProbeOutcome(transientFailure = true)
        }
        if (sawParseFailure) {
            return PeerProbeOutcome(transientFailure = true)
        }

        val missHint = writeMissPeerVideoHint(
            dao = peerVideoHintDao,
            normalizedCode = normalizedCode,
            peerSiteId = peerSiteId,
            nowMs = now
        )
        return PeerProbeOutcome(hint = missHint, transientFailure = false)
    }

    /** 空结果搜索页是否带有可识别的正常页面信号（区分确认 0 结果与空白/验证/解析失败页） */
    private fun isRecognizableSearchPage(page: CategoryPage): Boolean =
        page.totalCount != null ||
            page.totalCountText != null ||
            page.pagination != null ||
            page.filters.isNotEmpty() ||
            page.isIndex ||
            page.entries.isNotEmpty()

    private fun buildVersionsFromVideo(
        peerSiteId: String,
        sourceVideo: Video,
        hit: Video,
        detailPath: String
    ): List<VideoVersionLink> {
        val primaryId = hit.id.trim().ifBlank { detailPath.substringAfterLast('/').trim() }
        if (primaryId.isBlank()) return emptyList()
        val primaryPath = detailPath.trim().ifBlank { hit.detailPath.trim() }
            .ifBlank { buildDetailPath(peerSiteId, primaryId) }
        val primary = VideoVersionLink(
            videoId = primaryId,
            label = VideoCodeNormalizer.inferVersionLabel(
                siteId = peerSiteId,
                slug = primaryId,
                code = hit.code.ifBlank { sourceVideo.code }
            ),
            path = primaryPath,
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
                ),
                path = link.path.trim().ifBlank { buildDetailPath(peerSiteId, link.videoId) }
            )
        }
        return listOf(primary) + extras
    }

    private fun buildDetailPath(peerSiteId: String, slug: String): String {
        if (peerSiteId == LTXJAV_SITE_ID) return "/video/$slug"
        val config = runCatching { siteRegistry.siteConfig(peerSiteId) }.getOrNull()
            ?: return if (peerSiteId == DEFAULT_SITE_ID) "/cn/v/$slug" else "/video/$slug"
        val localePrefix = config.localePath.trim('/').let { if (it.isBlank()) "" else "/$it" }
        val videoSeg = config.videoPathSegment.trim('/').ifBlank { "v" }
        return "$localePrefix/$videoSeg/$slug"
    }
}
