package com.av123.video.data.importing

import com.av123.video.data.crosssite.CrossSiteRateLimiter
import com.av123.video.data.crosssite.PeerVideoHint
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.net.HttpStatusException
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoCodeNormalizer
import com.av123.video.data.source.VideoDetail
import com.av123.video.data.source.VideoSite
import kotlinx.coroutines.CancellationException

/** 单个编号的跨站探测结果 */
sealed interface ImportResolveResult {
    data class Found(
        val video: Video,
        val source: ImportSourceOption,
        val usedNetwork: Boolean
    ) : ImportResolveResult

    data object NotFound : ImportResolveResult

    data class TransientFailure(
        val reason: String,
        val isRateLimited: Boolean = false
    ) : ImportResolveResult
}

/**
 * 收藏列表导入跨站版本探测器：
 * - 严格按用户指定的 `sources` 顺序探测，命中第 1 个可用版本即停；
 * - 优先查目标夹已有版本、全部收藏、本地详情缓存、`peer_video_hints` 命中提示；
 * - 新任务明确**忽略 `hint.isMiss` 负缓存**，确保重查上次未找到项；
 * - 若策略同时含 `AV123_UNCENSORED` 与 `AV123_CENSORED`，单条仅搜一次 `123` 汇总候选变体后再抓命中顺位详情；
 * - 高顺位源遭遇限流/超时/验证页时立即返回 [ImportResolveResult.TransientFailure]，避免误降级写入低顺位版本。
 */
class FavoriteImportResolver(
    private val siteProvider: (String) -> VideoSite,
    private val siteRegistry: SiteRegistry,
    private val rateLimiter: CrossSiteRateLimiter,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val lookupHintByCode: (suspend (normalizedCode: String, peerSiteId: String) -> PeerVideoHint?)? = null,
    private val cachedDetailLookup: (suspend (siteId: String, videoId: String) -> Video?)? = null,
    private val onDetailFetched: (suspend (VideoDetail) -> Unit)? = null
) {

    private sealed interface ProbeStep<out T> {
        data class Hit<T>(val value: T, val usedNetwork: Boolean) : ProbeStep<T>
        data object Miss : ProbeStep<Nothing>
        data class Fail(val reason: String, val isRateLimited: Boolean) : ProbeStep<Nothing>
    }

    suspend fun resolve(
        normalizedCode: String,
        sources: List<ImportSourceOption>,
        localCandidates: List<Video> = emptyList()
    ): ImportResolveResult {
        val code = VideoCodeNormalizer.normalizeCode(normalizedCode)
        val normSlug = VideoCodeNormalizer.normalizeSlug(code)
        if (code.isBlank() || normSlug.isBlank() || sources.isEmpty()) {
            return ImportResolveResult.NotFound
        }

        val isFc2 = VideoCodeNormalizer.isFc2Code(code)
        val needsBoth123 = sources.contains(ImportSourceOption.AV123_UNCENSORED) &&
            sources.contains(ImportSourceOption.AV123_CENSORED)

        // 单条生命周期内懒加载缓存：避免同一编号对 123 发起两次重复搜索
        var cached123Search: ProbeStep<List<Video>>? = null

        suspend fun search123Once(): ProbeStep<List<Video>> {
            cached123Search?.let { return it }
            val result = searchSiteCards(DEFAULT_SITE_ID, code, normSlug)
            cached123Search = result
            return result
        }

        for (source in sources) {
            if (isFc2 && source == ImportSourceOption.AV123_CENSORED) {
                continue
            }
            if (!siteRegistry.hasSite(siteIdOf(source))) {
                continue
            }

            // 1. 本地已有（目标夹已有或全部收藏中已有）
            localCandidates.firstOrNull { source.matches(it) }?.let { localVideo ->
                return ImportResolveResult.Found(
                    video = VideoCodeNormalizer.normalizeVideoPresentation(localVideo),
                    source = source,
                    usedNetwork = false
                )
            }

            // 2. 按目标源探测（本地缓存 / 命中提示 → 网络）
            val step = when (source) {
                ImportSourceOption.LTX -> resolveLtx(code, normSlug)
                ImportSourceOption.AV123_UNCENSORED -> resolve123(
                    code = code,
                    normSlug = normSlug,
                    target = source,
                    preferSharedSearch = needsBoth123,
                    search123Once = ::search123Once
                )
                ImportSourceOption.AV123_CENSORED -> resolve123(
                    code = code,
                    normSlug = normSlug,
                    target = source,
                    preferSharedSearch = needsBoth123,
                    search123Once = ::search123Once
                )
            }

            when (step) {
                is ProbeStep.Hit -> return ImportResolveResult.Found(
                    video = VideoCodeNormalizer.normalizeVideoPresentation(step.value),
                    source = source,
                    usedNetwork = step.usedNetwork
                )
                is ProbeStep.Fail -> return ImportResolveResult.TransientFailure(
                    reason = step.reason,
                    isRateLimited = step.isRateLimited
                )
                ProbeStep.Miss -> continue
            }
        }

        return ImportResolveResult.NotFound
    }

    private suspend fun resolveLtx(code: String, normSlug: String): ProbeStep<Video> {
        val now = clockMs()
        // 本地详情缓存
        cachedDetailLookup?.let { lookup ->
            runCatchingCancellable { lookup(LTXJAV_SITE_ID, normSlug) }.getOrNull()
                ?.takeIf { ImportSourceOption.LTX.matches(it) }
                ?.let { return ProbeStep.Hit(it, usedNetwork = false) }
        }

        // 提示表命中项（严格忽略 isMiss，重查上次未找到项）
        val hint = runCatchingCancellable {
            lookupHintByCode?.invoke(code, LTXJAV_SITE_ID)
        }.getOrNull()?.takeIf { !it.isExpired(now) && it.isHit && it.peerVideoId.isNotBlank() }

        if (hint != null) {
            cachedDetailLookup?.let { lookup ->
                runCatchingCancellable { lookup(LTXJAV_SITE_ID, hint.peerVideoId) }.getOrNull()
                    ?.takeIf { ImportSourceOption.LTX.matches(it) }
                    ?.let { return ProbeStep.Hit(it, usedNetwork = false) }
            }
            val hintPath = hint.peerDetailPath.ifBlank { buildDetailPath(LTXJAV_SITE_ID, hint.peerVideoId) }
            val fetched = fetchDetail(LTXJAV_SITE_ID, hint.peerVideoId, hintPath)
            if (fetched is ProbeStep.Hit) return fetched
            if (fetched is ProbeStep.Fail) return fetched
        }

        // 直连详情页
        val directPath = buildDetailPath(LTXJAV_SITE_ID, normSlug)
        val direct = fetchDetail(LTXJAV_SITE_ID, normSlug, directPath)
        when (direct) {
            is ProbeStep.Hit -> return direct
            is ProbeStep.Fail -> return direct
            ProbeStep.Miss -> Unit
        }

        // 搜索兜底
        val search = searchSiteCards(LTXJAV_SITE_ID, code, normSlug)
        return when (search) {
            is ProbeStep.Fail -> search
            ProbeStep.Miss -> ProbeStep.Miss
            is ProbeStep.Hit -> {
                val card = search.value.firstOrNull() ?: return ProbeStep.Miss
                val path = card.detailPath.trim().ifBlank { buildDetailPath(LTXJAV_SITE_ID, card.id) }
                when (val detail = fetchDetail(LTXJAV_SITE_ID, card.id, path)) {
                    is ProbeStep.Hit -> detail
                    is ProbeStep.Fail -> detail
                    ProbeStep.Miss -> ProbeStep.Miss
                }
            }
        }
    }

    private suspend fun resolve123(
        code: String,
        normSlug: String,
        target: ImportSourceOption,
        preferSharedSearch: Boolean,
        search123Once: suspend () -> ProbeStep<List<Video>>
    ): ProbeStep<Video> {
        val now = clockMs()
        val candidateSlugs = candidate123Slugs(normSlug, target)

        // 1. 本地详情缓存
        cachedDetailLookup?.let { lookup ->
            for (slug in candidateSlugs) {
                val cached = runCatchingCancellable { lookup(DEFAULT_SITE_ID, slug) }.getOrNull()
                    ?: continue
                if (target.matches(cached)) {
                    return ProbeStep.Hit(cached, usedNetwork = false)
                }
            }
        }

        // 2. 提示表命中项（严格忽略 isMiss）
        val hint = runCatchingCancellable {
            lookupHintByCode?.invoke(code, DEFAULT_SITE_ID)
        }.getOrNull()?.takeIf { !it.isExpired(now) && it.isHit && it.peerVideoId.isNotBlank() }

        if (hint != null) {
            val hintProbe = Video(
                id = hint.peerVideoId,
                title = "",
                category = "",
                code = hint.peerCode.ifBlank { code },
                detailPath = hint.peerDetailPath,
                siteId = DEFAULT_SITE_ID
            )
            if (target.matches(hintProbe)) {
                cachedDetailLookup?.let { lookup ->
                    runCatchingCancellable { lookup(DEFAULT_SITE_ID, hint.peerVideoId) }.getOrNull()
                        ?.takeIf { target.matches(it) }
                        ?.let { return ProbeStep.Hit(it, usedNetwork = false) }
                }
                val hintPath = hint.peerDetailPath.ifBlank {
                    buildDetailPath(DEFAULT_SITE_ID, hint.peerVideoId)
                }
                val fetched = fetchDetail(DEFAULT_SITE_ID, hint.peerVideoId, hintPath)
                if (fetched is ProbeStep.Hit && target.matches(fetched.value)) return fetched
                if (fetched is ProbeStep.Fail) return fetched
            }
        }

        // 3. 若同时包含 123 无码与有码：共享一次搜索，再按桶只抓命中的目标详情
        if (preferSharedSearch) {
            return when (val search = search123Once()) {
                is ProbeStep.Fail -> search
                ProbeStep.Miss -> ProbeStep.Miss
                is ProbeStep.Hit -> {
                    val card = search.value.firstOrNull { target.matches(it) } ?: return ProbeStep.Miss
                    val path = card.detailPath.trim().ifBlank { buildDetailPath(DEFAULT_SITE_ID, card.id) }
                    when (val detail = fetchDetail(DEFAULT_SITE_ID, card.id, path)) {
                        is ProbeStep.Hit -> if (target.matches(detail.value)) detail else ProbeStep.Miss
                        is ProbeStep.Fail -> detail
                        ProbeStep.Miss -> ProbeStep.Miss
                    }
                }
            }
        }

        // 4. 仅需单一 123 版本：先尝试直连候选 slug，明确 404 再搜一次兜底
        for (slug in candidateSlugs) {
            val path = buildDetailPath(DEFAULT_SITE_ID, slug)
            when (val direct = fetchDetail(DEFAULT_SITE_ID, slug, path)) {
                is ProbeStep.Hit -> if (target.matches(direct.value)) return direct
                is ProbeStep.Fail -> return direct
                ProbeStep.Miss -> continue
            }
        }

        return when (val search = search123Once()) {
            is ProbeStep.Fail -> search
            ProbeStep.Miss -> ProbeStep.Miss
            is ProbeStep.Hit -> {
                val card = search.value.firstOrNull { target.matches(it) } ?: return ProbeStep.Miss
                val path = card.detailPath.trim().ifBlank { buildDetailPath(DEFAULT_SITE_ID, card.id) }
                when (val detail = fetchDetail(DEFAULT_SITE_ID, card.id, path)) {
                    is ProbeStep.Hit -> if (target.matches(detail.value)) detail else ProbeStep.Miss
                    is ProbeStep.Fail -> detail
                    ProbeStep.Miss -> ProbeStep.Miss
                }
            }
        }
    }

    private suspend fun fetchDetail(
        siteId: String,
        slug: String,
        detailPath: String
    ): ProbeStep<Video> {
        val site = runCatchingCancellable { siteProvider(siteId) }.getOrNull()
            ?: return ProbeStep.Fail(reason = "数据源不可用", isRateLimited = false)
        val reference = Video(
            id = slug,
            title = "",
            category = "",
            detailPath = detailPath,
            siteId = siteId
        )
        return try {
            val detail = rateLimiter.pace { site.fetchVideoDetailMainOnly(reference) }
            val video = detail.video
            if (video == null) {
                ProbeStep.Fail(reason = "详情页解析为空", isRateLimited = false)
            } else {
                val normalized = video.copy(
                    siteId = video.siteId.ifBlank { siteId },
                    detailPath = video.detailPath.ifBlank { detailPath }
                )
                runCatchingCancellable { onDetailFetched?.invoke(detail.copy(video = normalized)) }
                ProbeStep.Hit(normalized, usedNetwork = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            if (e.code == 404 || e.code == 410) {
                ProbeStep.Miss
            } else {
                val rateLimited = e.code == 429 || e.code == 403 || e.code == 503
                val label = if (rateLimited) "请求受限 (HTTP ${e.code})" else "请求失败 (HTTP ${e.code})"
                ProbeStep.Fail(reason = label, isRateLimited = rateLimited)
            }
        } catch (e: Throwable) {
            ProbeStep.Fail(
                reason = e.message?.takeIf { it.isNotBlank() } ?: "网络异常",
                isRateLimited = false
            )
        }
    }

    private suspend fun searchSiteCards(
        siteId: String,
        normalizedCode: String,
        normSlug: String
    ): ProbeStep<List<Video>> {
        val site = runCatchingCancellable { siteProvider(siteId) }.getOrNull()
            ?: return ProbeStep.Fail(reason = "数据源不可用", isRateLimited = false)
        val page = try {
            rateLimiter.pace { site.search(normalizedCode, 1) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            if (e.code == 404 || e.code == 410) {
                return ProbeStep.Miss
            }
            val rateLimited = e.code == 429 || e.code == 403 || e.code == 503
            val label = if (rateLimited) "搜索受限 (HTTP ${e.code})" else "搜索失败 (HTTP ${e.code})"
            return ProbeStep.Fail(reason = label, isRateLimited = rateLimited)
        } catch (e: Throwable) {
            return ProbeStep.Fail(
                reason = e.message?.takeIf { it.isNotBlank() } ?: "搜索网络异常",
                isRateLimited = false
            )
        }

        val hits = page.videos
            .map { if (it.siteId.isBlank()) it.copy(siteId = siteId) else it }
            .filter { candidate ->
                VideoCodeNormalizer.normalizeSlug(candidate.id) == normSlug ||
                    VideoCodeNormalizer.normalizeSlug(candidate.code) == normSlug
            }
        if (hits.isNotEmpty()) {
            return ProbeStep.Hit(hits, usedNetwork = true)
        }
        if (!isRecognizableSearchPage(page)) {
            return ProbeStep.Fail(reason = "搜索页疑似验证或解析异常", isRateLimited = true)
        }
        return ProbeStep.Miss
    }

    private fun isRecognizableSearchPage(page: CategoryPage): Boolean =
        page.totalCount != null ||
            page.totalCountText != null ||
            page.pagination != null ||
            page.filters.isNotEmpty() ||
            page.isIndex ||
            page.entries.isNotEmpty()

    private fun candidate123Slugs(normSlug: String, target: ImportSourceOption): List<String> =
        when (target) {
            ImportSourceOption.AV123_UNCENSORED -> buildList {
                if (VideoCodeNormalizer.isFc2Code(normSlug)) {
                    add(normSlug)
                    normSlug.removePrefix("fc2-ppv-").takeIf { it != normSlug }?.let { add("fc2-$it") }
                } else {
                    add("$normSlug-uncensored-leaked")
                    add("$normSlug-uncensored")
                }
            }.distinct()
            ImportSourceOption.AV123_CENSORED -> listOf(normSlug)
            ImportSourceOption.LTX -> listOf(normSlug)
        }

    private fun siteIdOf(source: ImportSourceOption): String = when (source) {
        ImportSourceOption.LTX -> LTXJAV_SITE_ID
        ImportSourceOption.AV123_UNCENSORED, ImportSourceOption.AV123_CENSORED -> DEFAULT_SITE_ID
    }

    private fun buildDetailPath(siteId: String, slug: String): String {
        if (siteId == LTXJAV_SITE_ID) return "/video/$slug"
        val config = runCatching { siteRegistry.siteConfig(siteId) }.getOrNull()
            ?: return if (siteId == DEFAULT_SITE_ID) "/cn/v/$slug" else "/video/$slug"
        val localePrefix = config.localePath.trim('/').let { if (it.isBlank()) "" else "/$it" }
        val videoSeg = config.videoPathSegment.trim('/').ifBlank { "v" }
        return "$localePrefix/$videoSeg/$slug"
    }
}
