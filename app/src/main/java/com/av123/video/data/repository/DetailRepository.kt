package com.av123.video.data.repository

import com.av123.video.data.crosssite.CrossSiteActressResolver
import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.crosssite.CrossSiteRateLimiter
import com.av123.video.data.crosssite.CrossSiteVersionResolver
import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.FollowedActressDao
import com.av123.video.data.diagnostics.DiagnosticsMetrics
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.InfoChip
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import com.av123.video.data.model.isUsableAvatarUrl
import com.av123.video.data.net.AppError
import com.av123.video.data.net.AppErrorKind
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.SiteUrls
import com.av123.video.data.source.VideoCodeNormalizer
import com.av123.video.data.source.VideoSite
import com.av123.video.data.source.extractActressSlugFromPath
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.normalizeActressMatchKey
import com.av123.video.data.source.toJapaneseLocalePath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 详情加载结果：网络失败时仍可能带回列表缓存条目（cached），
 * UI 据 [error] 决定显示错误重试态还是在缓存内容上轻提示。
 */
sealed interface DetailResult {
    data class Success(
        val video: Video,
        val relatedStatic: List<Video> = emptyList(),
        val staleFromDisk: Boolean = false
    ) : DetailResult

    data class Failure(val error: AppError, val cached: Video?) : DetailResult
}

/**
 * 详情页职责：多站点磁盘缓存 SWR、网络拉取与列表条目合并、直解播放源、跨站封面与版本聚合。
 */
class DetailRepository(
    private val siteProvider: (siteId: String) -> VideoSite,
    private val pageCacheStore: PageCacheStore,
    private val errorReporter: ErrorReporter,
    private val cachedVideoProvider: (siteId: String, videoId: String) -> Video?,
    private val coverResolver: CrossSiteCoverResolver? = null,
    private val versionResolver: CrossSiteVersionResolver? = null,
    private val siteRegistry: SiteRegistry? = null,
    private val followedActressDao: FollowedActressDao? = null,
    private val actressMappingDao: ActressMappingDao? = null,
    private val actressResolver: CrossSiteActressResolver? = null,
    private val crossSiteRateLimiter: CrossSiteRateLimiter? = null
) {
    constructor(
        dataSource: VideoSite,
        pageCacheStore: PageCacheStore,
        errorReporter: ErrorReporter,
        cachedVideoProvider: (String) -> Video?
    ) : this(
        siteProvider = { dataSource },
        pageCacheStore = pageCacheStore,
        errorReporter = errorReporter,
        cachedVideoProvider = { _, id -> cachedVideoProvider(id) },
        coverResolver = null,
        versionResolver = null
    )

    /** 同片切换版本时暂存目标站内相对路径（key = "siteId|videoId"） */
    private val pendingDetailPaths = ConcurrentHashMap<String, String>()

    fun rememberDetailPath(
        videoId: String,
        path: String,
        siteId: String = DEFAULT_SITE_ID
    ) {
        if (videoId.isNotBlank() && path.isNotBlank()) {
            pendingDetailPaths[pendingKey(siteId, videoId)] = path
        }
    }

    suspend fun resolveDirectPlayback(video: Video, episodeIndex: Int = 0): PlaybackSource? =
        runCatchingCancellable {
            siteProvider(normalizeSiteId(video.siteId)).resolveDirectPlayback(video, episodeIndex)
        }.getOrNull()

    suspend fun getVideo(
        videoId: String,
        siteId: String = DEFAULT_SITE_ID
    ): DetailResult {
        val targetSite = normalizeSiteId(siteId)
        pageCacheStore.getDetail(videoId, targetSite)?.let { (cachedDetail, cachedAt) ->
            pendingDetailPaths.remove(pendingKey(targetSite, videoId))
            val stale = System.currentTimeMillis() - cachedAt > DETAIL_STALE_MS
            val video = if (cachedDetail.video.siteId.isBlank()) {
                cachedDetail.video.copy(siteId = targetSite)
            } else {
                cachedDetail.video
            }
            return DetailResult.Success(
                video = video,
                relatedStatic = cachedDetail.related,
                staleFromDisk = stale
            )
        }
        return fetchDetailFromNetwork(videoId, targetSite, reportFailureSnackbar = true)
    }

    suspend fun refreshDetail(
        videoId: String,
        reportFailureSnackbar: Boolean = true,
        siteId: String = DEFAULT_SITE_ID
    ): DetailResult = fetchDetailFromNetwork(videoId, normalizeSiteId(siteId), reportFailureSnackbar)

    /**
     * 异步跨站增强：
     * - LtxJav 尝试升级为同番号 123av 高清封面（详情页允许 search 兜底）
     * - LtxJav 简介为空时按候选 slug 顺序读取/拉取同番号 123av 简介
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
            versionResolver?.let {
                runCatchingCancellable { it.resolveVersions(normalized) }.getOrNull()
            }
        }
        val synopsisDeferred = async {
            if (normalized.siteId == LTXJAV_SITE_ID && normalized.synopsis.isBlank()) {
                runCatchingCancellable { resolvePeerSynopsisForLtx(normalized) }.getOrNull()
            } else {
                null
            }
        }

        val withCover = coverDeferred.await()
        val resolvedVersions = versionsDeferred.await()
        val resolvedSynopsis = synopsisDeferred.await()
        val enriched = withCover.copy(
            alternateVersions = resolvedVersions ?: withCover.alternateVersions,
            synopsis = withCover.synopsis.ifBlank { resolvedSynopsis.orEmpty() }
        )
        if (enriched != normalized) {
            runCatchingCancellable {
                val latestCached = pageCacheStore.getDetail(enriched.id, enriched.siteId)?.first?.video
                val toPersist = if (latestCached != null) {
                    mergeChipAvatars(enriched, latestCached)
                } else {
                    enriched
                }
                pageCacheStore.putDetail(
                    videoId = toPersist.id,
                    video = toPersist,
                    related = related,
                    siteId = toPersist.siteId
                )
            }
        }
        enriched
    }

    /**
     * 123av 详情页演员小头像后台异步补全：
     * 1) 零网络优先匹配本地缓存（已关注演员表、`actress_mappings`、页面缓存），命中即刻回调刷新 UI；
     * 2) 未命中项在并发上限内异步请求对应演员页或跨站匹配补全头像，回写缓存并再次回调更新 UI。
     */
    suspend fun enrichActressAvatars(
        video: Video,
        related: List<Video> = emptyList(),
        onProgress: suspend (Video) -> Unit = {}
    ): Video {
        val normalizedSite = normalizeSiteId(video.siteId)
        val normalized = if (video.siteId.isBlank()) video.copy(siteId = normalizedSite) else video
        if (normalizedSite != DEFAULT_SITE_ID) return normalized

        val missingChips = collectMissingActressChips(normalized)
        if (missingChips.isEmpty()) return normalized

        val localePrefix = resolve123AvLocalePrefix()
        val localResult = resolveActressAvatarsFromLocalCache(missingChips, localePrefix)

        var currentVideo = normalized
        if (localResult.resolvedAvatars.isNotEmpty()) {
            val localUpdated = applyActressAvatars(currentVideo, localResult.resolvedAvatars)
            if (localUpdated != currentVideo) {
                currentVideo = localUpdated
                persistAvatarEnrichment(currentVideo, related)
                onProgress(currentVideo)
            }
        }

        val remainingChips = missingChips.filterNot { localResult.resolvedAvatars.containsKey(it.path) }
        if (remainingChips.isEmpty()) return currentVideo

        val semaphore = Semaphore(ACTRESS_AVATAR_CONCURRENCY)
        val networkResolved = coroutineScope {
            remainingChips.map { chip ->
                async {
                    semaphore.withPermit {
                        val avatar = resolveMissingActressAvatarFromNetwork(
                            chip = chip,
                            skip123PageFetch = chip.path in localResult.freshEmptyProfilePaths
                        )
                        if (isUsableAvatarUrl(avatar)) chip.path to avatar else null
                    }
                }
            }.awaitAll().filterNotNull().toMap()
        }

        if (networkResolved.isNotEmpty()) {
            val networkUpdated = applyActressAvatars(currentVideo, networkResolved)
            if (networkUpdated != currentVideo) {
                currentVideo = networkUpdated
                persistAvatarEnrichment(currentVideo, related)
                onProgress(currentVideo)
            }
        }
        return currentVideo
    }

    private data class LocalAvatarLookupResult(
        val resolvedAvatars: Map<String, String>,
        val freshEmptyProfilePaths: Set<String>
    )

    private fun collectMissingActressChips(video: Video): List<InfoChip> =
        video.infoRows.asSequence()
            .flatMap { it.chips.asSequence() }
            .filter { chip ->
                chip.path.isNotBlank() &&
                    extractActressSlugFromPath(chip.path) != null &&
                    !isUsableAvatarUrl(chip.avatarUrl)
            }
            .distinctBy { it.path }
            .toList()

    private suspend fun resolveActressAvatarsFromLocalCache(
        chips: List<InfoChip>,
        localePrefix: String
    ): LocalAvatarLookupResult {
        val resolved = linkedMapOf<String, String>()
        val freshEmptyProfiles = hashSetOf<String>()
        val followedList = runCatchingCancellable {
            followedActressDao?.getAll().orEmpty().map { it.toModel() }
        }.getOrDefault(emptyList())

        var indexEntriesLoaded = false
        var indexAvatarByPath: Map<String, String> = emptyMap()
        var indexAvatarBySlug: Map<String, String> = emptyMap()
        suspend fun ensureIndexAvatarsLoaded() {
            if (indexEntriesLoaded) return
            indexEntriesLoaded = true
            val indexPaths = listOf("$localePrefix/actresses", "/cn/actresses", "/ja/actresses")
                .map { it.replace("//", "/") }
                .filter { it.isNotBlank() }
                .distinct()
            val byPath = hashMapOf<String, String>()
            val bySlug = hashMapOf<String, String>()
            for (indexPath in indexPaths) {
                val cached = runCatchingCancellable {
                    pageCacheStore.getList(PageCacheStore.channelKey(indexPath, DEFAULT_SITE_ID))
                }.getOrNull()?.first?.page ?: continue
                cached.entries.forEach { entry ->
                    if (isUsableAvatarUrl(entry.avatarUrl)) {
                        byPath.putIfAbsent(entry.path, entry.avatarUrl)
                        extractActressSlugFromPath(entry.path)
                            ?.lowercase(Locale.ROOT)
                            ?.let { slug -> bySlug.putIfAbsent(slug, entry.avatarUrl) }
                    }
                }
            }
            indexAvatarByPath = byPath
            indexAvatarBySlug = bySlug
        }

        val now = System.currentTimeMillis()
        for (chip in chips) {
            val slug = extractActressSlugFromPath(chip.path)?.lowercase(Locale.ROOT)

            // 1. 已关注演员表
            val followedMatch = followedList.firstOrNull { followed ->
                matchesFollowedActress(followed, chip, slug) && isUsableAvatarUrl(followed.avatarUrl)
            }
            if (followedMatch != null) {
                resolved[chip.path] = followedMatch.avatarUrl
                continue
            }

            // 2. actress_mappings 表
            val mappingAvatar = findAvatarInActressMappings(chip, slug)
            if (isUsableAvatarUrl(mappingAvatar)) {
                resolved[chip.path] = mappingAvatar
                continue
            }

            // 3. 页面缓存（个人页 -> 日文个人页 -> 女演员索引页）
            val cachedChannel = runCatchingCancellable {
                pageCacheStore.getList(PageCacheStore.channelKey(chip.path, DEFAULT_SITE_ID))
            }.getOrNull()
            val profileAvatar = cachedChannel?.first?.page?.actressProfile?.avatarUrl.orEmpty()
            if (isUsableAvatarUrl(profileAvatar)) {
                resolved[chip.path] = profileAvatar
                continue
            }
            if (cachedChannel != null &&
                cachedChannel.first.page.actressProfile != null &&
                now - cachedChannel.second <= CategoryRepository.LIST_STALE_MS
            ) {
                freshEmptyProfiles += chip.path
            }

            val jaPath = toJapaneseLocalePath(chip.path, localePrefix.ifBlank { "/cn" })
            if (!jaPath.isNullOrBlank() && jaPath != chip.path) {
                val jaProfileAvatar = runCatchingCancellable {
                    pageCacheStore.getList(PageCacheStore.channelKey(jaPath, DEFAULT_SITE_ID))
                }.getOrNull()?.first?.page?.actressProfile?.avatarUrl.orEmpty()
                if (isUsableAvatarUrl(jaProfileAvatar)) {
                    resolved[chip.path] = jaProfileAvatar
                    continue
                }
            }

            ensureIndexAvatarsLoaded()
            val indexAvatar = indexAvatarByPath[chip.path]
                ?: slug?.let(indexAvatarBySlug::get)
                ?: ""
            if (isUsableAvatarUrl(indexAvatar)) {
                resolved[chip.path] = indexAvatar
            }
        }
        return LocalAvatarLookupResult(resolved, freshEmptyProfiles)
    }

    private fun matchesFollowedActress(
        followed: FollowedActress,
        chip: InfoChip,
        slug: String?
    ): Boolean {
        if (followed.matches(chip.path, chip.japaneseName)) return true
        if (!slug.isNullOrBlank()) {
            if (extractActressSlugFromPath(followed.path)?.equals(slug, ignoreCase = true) == true) {
                return true
            }
            if (followed.sitePaths.values.any {
                    extractActressSlugFromPath(it)?.equals(slug, ignoreCase = true) == true
                }
            ) {
                return true
            }
        }
        val chipKey = normalizeActressMatchKey(chip.text)
        val followedKey = normalizeActressMatchKey(followed.name)
        return chipKey.isNotBlank() && chipKey == followedKey
    }

    private suspend fun findAvatarInActressMappings(chip: InfoChip, slug: String?): String {
        val dao = actressMappingDao ?: return ""
        val byExactPath = runCatchingCancellable { dao.findBySitePath(chip.path) }.getOrNull()
        if (byExactPath != null && isUsableAvatarUrl(byExactPath.avatarUrl)) {
            return byExactPath.avatarUrl
        }
        if (chip.japaneseName.isNotBlank()) {
            val byJa = runCatchingCancellable {
                dao.get(normalizeActressMatchKey(chip.japaneseName))
            }.getOrNull()
            if (byJa != null && isUsableAvatarUrl(byJa.avatarUrl)) return byJa.avatarUrl
        }
        if (chip.text.isNotBlank() && hasJapaneseScript(chip.text)) {
            val byTextJa = runCatchingCancellable {
                dao.get(normalizeActressMatchKey(chip.text))
            }.getOrNull()
            if (byTextJa != null && isUsableAvatarUrl(byTextJa.avatarUrl)) return byTextJa.avatarUrl
        }
        if (!slug.isNullOrBlank()) {
            val altPaths = listOf(
                "/cn/actresses/$slug",
                "/ja/actresses/$slug",
                "/en/actresses/$slug",
                "/tw/actresses/$slug",
                "/idol/$slug"
            ).filter { it != chip.path }
            for (altPath in altPaths) {
                val hit = runCatchingCancellable { dao.findBySitePath(altPath) }.getOrNull()
                if (hit != null && isUsableAvatarUrl(hit.avatarUrl)) return hit.avatarUrl
            }
        }
        return ""
    }

    private suspend fun resolveMissingActressAvatarFromNetwork(
        chip: InfoChip,
        skip123PageFetch: Boolean
    ): String {
        var fetchedPage: CategoryPage? = null
        if (!skip123PageFetch) {
            fetchedPage = runCatchingCancellable {
                val fetchAction: suspend () -> CategoryPage = {
                    siteProvider(DEFAULT_SITE_ID).fetchByPath(
                        path = chip.path,
                        label = chip.text,
                        page = 1,
                        params = emptyMap()
                    )
                }
                crossSiteRateLimiter?.dedup("actress-page:$DEFAULT_SITE_ID:${chip.path}", fetchAction)
                    ?: fetchAction()
            }.getOrNull()

            if (fetchedPage != null && (fetchedPage.videos.isNotEmpty() || fetchedPage.actressProfile != null)) {
                runCatchingCancellable {
                    pageCacheStore.putList(
                        cacheKey = PageCacheStore.channelKey(chip.path, DEFAULT_SITE_ID),
                        label = chip.text,
                        page = fetchedPage
                    )
                }
            }

            val profileAvatar = fetchedPage?.actressProfile?.avatarUrl.orEmpty()
            if (isUsableAvatarUrl(profileAvatar)) {
                writeBackResolvedActressAvatar(chip, profileAvatar, fetchedPage?.actressProfile?.japaneseName.orEmpty())
                return profileAvatar
            }
        }

        val resolver = actressResolver ?: return ""
        val jaName = fetchedPage?.actressProfile?.japaneseName?.ifBlank { chip.japaneseName }
            ?: chip.japaneseName.ifBlank {
                if (hasJapaneseScript(chip.text)) chip.text else ""
            }
        if (jaName.isBlank() || !hasJapaneseScript(jaName)) return ""

        val match = runCatchingCancellable {
            resolver.resolvePeerActress(
                sourceSiteId = DEFAULT_SITE_ID,
                sourcePath = chip.path,
                actressName = chip.text,
                japaneseName = jaName
            )
        }.getOrNull()
        val peerAvatar = match?.avatarUrl.orEmpty()
        if (isUsableAvatarUrl(peerAvatar)) {
            updateFollowedActressAvatarIfMissing(chip, peerAvatar)
            return peerAvatar
        }
        return ""
    }

    private suspend fun writeBackResolvedActressAvatar(
        chip: InfoChip,
        avatarUrl: String,
        resolvedJaName: String
    ) {
        updateFollowedActressAvatarIfMissing(chip, avatarUrl)
        val dao = actressMappingDao ?: return
        val existing = runCatchingCancellable {
            dao.findBySitePath(chip.path)
                ?: resolvedJaName.takeIf { it.isNotBlank() }?.let { dao.get(normalizeActressMatchKey(it)) }
                ?: chip.japaneseName.takeIf { it.isNotBlank() }?.let { dao.get(normalizeActressMatchKey(it)) }
        }.getOrNull() ?: return
        if (!isUsableAvatarUrl(existing.avatarUrl)) {
            runCatchingCancellable {
                dao.upsert(existing.copy(avatarUrl = avatarUrl, updatedAt = System.currentTimeMillis()))
            }
        }
    }

    private suspend fun updateFollowedActressAvatarIfMissing(chip: InfoChip, avatarUrl: String) {
        val dao = followedActressDao ?: return
        val slug = extractActressSlugFromPath(chip.path)?.lowercase(Locale.ROOT)
        val matched = runCatchingCancellable {
            dao.getAll().firstOrNull { entity ->
                matchesFollowedActress(entity.toModel(), chip, slug)
            }
        }.getOrNull() ?: return
        if (!isUsableAvatarUrl(matched.avatarUrl)) {
            runCatchingCancellable {
                dao.upsert(matched.copy(avatarUrl = avatarUrl))
            }
        }
    }

    private suspend fun persistAvatarEnrichment(video: Video, related: List<Video>) {
        runCatchingCancellable {
            val latestCached = pageCacheStore.getDetail(video.id, video.siteId)?.first
            val toPersist = if (latestCached != null) {
                mergeChipAvatars(latestCached.video, video)
            } else {
                video
            }
            pageCacheStore.putDetail(
                videoId = toPersist.id,
                video = toPersist,
                related = latestCached?.related?.ifEmpty { related } ?: related,
                siteId = toPersist.siteId
            )
        }
    }

    private fun applyActressAvatars(video: Video, avatarsByPath: Map<String, String>): Video {
        if (avatarsByPath.isEmpty() || video.infoRows.isEmpty()) return video
        var changed = false
        val updatedRows = video.infoRows.map { row ->
            if (row.chips.isEmpty()) {
                row
            } else {
                var rowChanged = false
                val updatedChips = row.chips.map { chip ->
                    val resolved = avatarsByPath[chip.path]
                    if (resolved != null && !isUsableAvatarUrl(chip.avatarUrl)) {
                        rowChanged = true
                        chip.copy(avatarUrl = resolved)
                    } else {
                        chip
                    }
                }
                if (rowChanged) {
                    changed = true
                    row.copy(chips = updatedChips)
                } else {
                    row
                }
            }
        }
        return if (changed) video.copy(infoRows = updatedRows) else video
    }

    private fun mergeChipAvatars(target: Video, avatarSource: Video): Video {
        val avatarsByPath = avatarSource.infoRows
            .asSequence()
            .flatMap { it.chips.asSequence() }
            .filter { isUsableAvatarUrl(it.avatarUrl) }
            .associate { it.path to it.avatarUrl }
        return applyActressAvatars(target, avatarsByPath)
    }

    private fun resolve123AvLocalePrefix(): String {
        val config = siteRegistry?.siteConfig(DEFAULT_SITE_ID)
        return config?.localePath?.trim('/')?.let { if (it.isBlank()) "" else "/$it" } ?: "/cn"
    }

    private suspend fun resolvePeerSynopsisForLtx(video: Video): String? {
        if (video.siteId != LTXJAV_SITE_ID || video.synopsis.isNotBlank()) return null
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
                val cachedSynopsis = cached.synopsis.trim()
                if (cachedSynopsis.isNotBlank()) return cachedSynopsis
                continue
            }

            val detailPath = "$localePrefix/$videoSeg/$candidateSlug"
            val fetched = runCatchingCancellable {
                val fetchAction: suspend () -> Video? = {
                    peerSite.fetchVideoDetail(
                        Video(
                            id = candidateSlug,
                            title = "",
                            category = "",
                            detailPath = detailPath,
                            siteId = DEFAULT_SITE_ID
                        )
                    ).video
                }
                crossSiteRateLimiter?.dedup("synopsis:$DEFAULT_SITE_ID:$detailPath", fetchAction)
                    ?: fetchAction()
            }.getOrNull()

            val fetchedSynopsis = fetched?.synopsis?.trim().orEmpty()
            if (fetchedSynopsis.isNotBlank()) {
                return fetchedSynopsis
            }
        }
        return null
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

    /** 批量解析相关推荐条目的跨站 123av 高清封面（零网络命中缓存先行回调，再并发补全） */
    suspend fun enrichRelatedCovers(
        related: List<Video>,
        onProgress: suspend (List<Video>) -> Unit = {}
    ): List<Video> {
        if (related.isEmpty()) return related
        val resolver = coverResolver ?: return related
        return runCatchingCancellable {
            resolver.resolveCoverBatchProgressive(
                videos = related,
                allowSearchFallback = true,
                onProgress = onProgress
            )
        }.getOrElse { related }
    }

    /** 回写更新后的详情与相关推荐池至磁盘缓存 */
    suspend fun saveDetailRelatedCache(video: Video, related: List<Video>) {
        if (video.id.isBlank()) return
        runCatchingCancellable {
            pageCacheStore.putDetail(
                videoId = video.id,
                video = video,
                related = related,
                siteId = video.siteId
            )
        }
    }

    suspend fun parseRelated(
        html: String,
        baseUrlHint: String,
        currentVideoId: String,
        siteId: String = DEFAULT_SITE_ID
    ): List<Video> {
        val parsed = runCatchingCancellable {
            siteProvider(normalizeSiteId(siteId)).parseRelatedFromRenderedHtml(html, baseUrlHint)
        }
            .getOrDefault(emptyList())
            .let { dedupRelated(it, currentVideoId, RELATED_MAX_POOL) }
        return coverResolver?.let { resolver ->
            runCatchingCancellable { resolver.applyCachedCovers(parsed) }.getOrNull()
        } ?: parsed
    }

    private suspend fun fetchDetailFromNetwork(
        videoId: String,
        siteId: String,
        reportFailureSnackbar: Boolean
    ): DetailResult {
        val cached = cachedVideoProvider(siteId, videoId)
        val pendingKey = pendingKey(siteId, videoId)
        val pendingPath = pendingDetailPaths[pendingKey].orEmpty()
        val dataSource = siteProvider(siteId)
        val detail = try {
            dataSource.fetchVideoDetail(
                cached ?: Video(
                    id = videoId,
                    title = videoId,
                    category = "",
                    detailPath = pendingPath,
                    siteId = siteId
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val error = AppError.from(e)
            DiagnosticsMetrics.recordLoadFailure(error, siteId = siteId, videoId = videoId)
            if (cached != null && reportFailureSnackbar) errorReporter.report(error)
            return DetailResult.Failure(error, cached)
        }
        val detailVideo = detail.video?.let { v ->
            if (v.siteId.isBlank()) v.copy(siteId = siteId) else v
        }
        val merged = when {
            detailVideo != null && cached != null -> mergeVideo(cached, detailVideo, siteId)
            detailVideo != null -> detailVideo
            else -> cached
        }
        return if (merged != null) {
            if (pendingPath.isNotEmpty()) {
                pendingDetailPaths.remove(pendingKey, pendingPath)
            }
            val rawRelated = dedupRelated(detail.relatedStatic, merged.id, RELATED_MAX_POOL)
            val related = coverResolver?.let { resolver ->
                runCatchingCancellable { resolver.applyCachedCovers(rawRelated) }.getOrNull()
            } ?: rawRelated
            pageCacheStore.putDetail(merged.id, merged, related, merged.siteId)
            DetailResult.Success(merged, related)
        } else {
            val error = AppError(AppErrorKind.PARSE, detailMessage = "详情页面结构未匹配到视频信息")
            DiagnosticsMetrics.recordLoadFailure(error, siteId = siteId, videoId = videoId)
            DetailResult.Failure(error, null)
        }
    }

    private fun mergeVideo(base: Video, detail: Video, siteId: String): Video {
        val preferDetailCover = detail.coverUrl.isNotBlank() && !base.isCoverResolvedFromPeer
        return base.copy(
            title = detail.title.ifBlank { base.title },
            code = detail.code.ifBlank { base.code },
            category = detail.category.ifBlank { base.category },
            coverUrl = if (preferDetailCover) detail.coverUrl else base.coverUrl.ifBlank { detail.coverUrl },
            fallbackCoverUrl = detail.fallbackCoverUrl.ifBlank {
                if (base.isCoverResolvedFromPeer) detail.coverUrl.ifBlank { base.fallbackCoverUrl }
                else base.fallbackCoverUrl
            },
            isCoverResolvedFromPeer = base.isCoverResolvedFromPeer || detail.isCoverResolvedFromPeer,
            embedUrl = detail.embedUrl.ifBlank { base.embedUrl },
            synopsis = detail.synopsis.ifBlank { base.synopsis },
            infoRows = detail.infoRows.ifEmpty { base.infoRows },
            year = if (detail.year > 0) detail.year else base.year,
            episodeCount = maxOf(detail.episodeCount, base.episodeCount),
            episodes = detail.episodes.ifEmpty { base.episodes },
            durationText = detail.durationText.ifBlank { base.durationText },
            viewsText = detail.viewsText.ifBlank { base.viewsText },
            views = if (detail.views > 0) detail.views else base.views,
            publishedAgo = detail.publishedAgo.ifBlank { base.publishedAgo },
            sourcePageUrl = detail.sourcePageUrl.ifBlank { base.sourcePageUrl },
            detailPath = detail.detailPath.ifBlank { base.detailPath },
            alternateVersions = detail.alternateVersions,
            siteId = detail.siteId.ifBlank { base.siteId.ifBlank { siteId } }
        )
    }

    private fun normalizeSiteId(siteId: String): String =
        siteId.trim().ifBlank { DEFAULT_SITE_ID }

    private fun pendingKey(siteId: String, videoId: String): String =
        "${normalizeSiteId(siteId)}|$videoId"

    companion object {
        const val RELATED_PAGE_SIZE = 6
        const val RELATED_MAX_POOL = 30
        const val DETAIL_STALE_MS = 24L * 60 * 60_000L
        const val ACTRESS_AVATAR_CONCURRENCY = 2
    }
}

fun dedupRelated(videos: List<Video>, currentVideoId: String, limit: Int = 6): List<Video> {
    val seen = LinkedHashSet<String>()
    val result = ArrayList<Video>()
    for (video in videos) {
        if (video.id.isBlank() || video.id == currentVideoId) continue
        if (seen.add(video.id)) result.add(video)
        if (result.size >= limit) break
    }
    return result
}
