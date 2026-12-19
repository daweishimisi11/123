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
import com.av123.video.data.model.VideoVersionLink
import com.av123.video.data.model.isUsableAvatarUrl
import com.av123.video.data.net.AppError
import com.av123.video.data.net.AppErrorKind
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.SiteUrls
import com.av123.video.data.source.VideoCodeNormalizer
import com.av123.video.data.source.VideoDetail
import com.av123.video.data.source.VideoSite
import com.av123.video.data.source.extractActressSlugFromPath
import com.av123.video.data.source.extractEnglishActressKeys
import com.av123.video.data.source.extractJapaneseActressKeys
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.isLtxActressAvatarUrl
import com.av123.video.data.source.isPreferred123ActressAvatarUrl
import com.av123.video.data.source.matchesActressCrossSite
import com.av123.video.data.source.normalizeActressMatchKey
import com.av123.video.data.source.toJapaneseLocalePath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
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
    private val actressOverrideRepository: ActressOverrideRepository? = null,
    private val crossSiteRateLimiter: CrossSiteRateLimiter? = null,
    private val onEvictLtxAvatar: (String) -> Unit = {}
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
    private val peerDetailPersistMutex = Mutex()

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
            val baseVideo = if (cachedDetail.video.siteId.isBlank()) {
                cachedDetail.video.copy(siteId = targetSite)
            } else {
                cachedDetail.video
            }
            val avatarUpgraded = applyLocalCachedActressAvatars(baseVideo)
            val video = applyLocalCachedCover(avatarUpgraded)
            val related = coverResolver?.let { resolver ->
                runCatchingCancellable { resolver.applyCachedCovers(cachedDetail.related) }.getOrNull()
            } ?: cachedDetail.related
            if (video != baseVideo || related != cachedDetail.related) {
                runCatchingCancellable {
                    pageCacheStore.putDetail(
                        videoId = video.id,
                        video = video,
                        related = related,
                        siteId = targetSite
                    )
                }
            }
            return DetailResult.Success(
                video = video,
                relatedStatic = related,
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
        val rawRelated = dedupRelated(peerDetail.relatedStatic, preparedPeer.id, RELATED_MAX_POOL)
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
     * 123av 与 LTX 详情页演员小头像后台异步补全与 123av 优选替换：
     * 1) 零网络优先匹配本地缓存中的 123av 头像（已关注演员表、`actress_mappings`、123av 页面缓存），命中即刻回调刷新 UI 并清理旧 LTX 缓存；
     * 2) 未命中项在并发上限内异步请求 123av 演员页或跨站匹配补全 123av 头像，回写缓存并再次回调更新 UI。
     */
    suspend fun enrichActressAvatars(
        video: Video,
        related: List<Video> = emptyList(),
        onProgress: suspend (Video) -> Unit = {}
    ): Video {
        val normalizedSite = normalizeSiteId(video.siteId)
        val normalized = if (video.siteId.isBlank()) video.copy(siteId = normalizedSite) else video
        if (normalizedSite != DEFAULT_SITE_ID && normalizedSite != LTXJAV_SITE_ID) return normalized

        val ltxBaseUrl = resolveLtxBaseUrl()
        val allActressChips = collectAllActressChips(normalized)
        if (allActressChips.isEmpty()) return normalized

        val localePrefix = resolve123AvLocalePrefix()
        val localResult = resolveActressAvatarsFromLocalCache(normalizedSite, allActressChips, localePrefix, ltxBaseUrl)

        var currentVideo = normalized
        if (localResult.resolvedAvatars.isNotEmpty() || localResult.forceReplacePaths.isNotEmpty()) {
            val localUpdated = applyActressAvatars(
                video = currentVideo,
                avatarsByPath = localResult.resolvedAvatars,
                ltxBaseUrl = ltxBaseUrl,
                forceReplacePaths = localResult.forceReplacePaths
            )
            if (localUpdated != currentVideo) {
                currentVideo = localUpdated
                persistAvatarEnrichment(currentVideo, related)
                onProgress(currentVideo)
            }
        }

        val remainingChips = collectMissingActressChips(currentVideo, ltxBaseUrl)
            .filterNot { it.path in localResult.forceReplacePaths }
        if (remainingChips.isEmpty()) return currentVideo

        val semaphore = Semaphore(ACTRESS_AVATAR_CONCURRENCY)
        val networkResolved = coroutineScope {
            remainingChips.map { chip ->
                async {
                    semaphore.withPermit {
                        val avatar = resolveMissingActressAvatarFromNetwork(
                            sourceSiteId = normalizedSite,
                            chip = chip,
                            skip123PageFetch = chip.path in localResult.freshEmptyProfilePaths,
                            ltxBaseUrl = ltxBaseUrl
                        )
                        val override = actressOverrideRepository?.let { repo ->
                            runCatchingCancellable {
                                repo.findOverride(normalizedSite, chip.path, chip.text, chip.japaneseName)
                            }.getOrNull()
                        }
                        val finalAvatar = resolveOverrideAvatarUrl(avatar, override, ltxBaseUrl)
                        if (isUsableAvatarUrl(finalAvatar)) chip.path to finalAvatar else null
                    }
                }
            }.awaitAll().filterNotNull().toMap()
        }

        if (networkResolved.isNotEmpty()) {
            val networkUpdated = applyActressAvatars(currentVideo, networkResolved, ltxBaseUrl)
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
        val freshEmptyProfilePaths: Set<String>,
        val forceReplacePaths: Set<String> = emptySet()
    )

    private fun resolveLtxBaseUrl(): String =
        if (siteRegistry?.hasSite(LTXJAV_SITE_ID) == true) siteRegistry.siteConfig(LTXJAV_SITE_ID).baseUrl else ""

    private fun isPreferred123Avatar(url: String, ltxBaseUrl: String): Boolean =
        isPreferred123ActressAvatarUrl(url, ltxBaseUrl)

    private fun collectAllActressChips(video: Video): List<InfoChip> =
        video.infoRows.asSequence()
            .flatMap { it.chips.asSequence() }
            .filter { chip ->
                chip.path.isNotBlank() && extractActressSlugFromPath(chip.path) != null
            }
            .distinctBy { it.path }
            .toList()

    private fun collectMissingActressChips(video: Video, ltxBaseUrl: String): List<InfoChip> =
        video.infoRows.asSequence()
            .flatMap { it.chips.asSequence() }
            .filter { chip ->
                chip.path.isNotBlank() &&
                    extractActressSlugFromPath(chip.path) != null &&
                    (!isPreferred123Avatar(chip.avatarUrl, ltxBaseUrl) ||
                        (ActressAvatarStore.isLocalFileAvatarUrl(chip.avatarUrl) &&
                            !ActressAvatarStore.avatarFileExists(chip.avatarUrl)))
            }
            .distinctBy { it.path }
            .toList()

    private suspend fun applyLocalCachedActressAvatars(video: Video): Video {
        val normalizedSite = normalizeSiteId(video.siteId)
        val normalized = if (video.siteId.isBlank()) video.copy(siteId = normalizedSite) else video
        if (normalizedSite != DEFAULT_SITE_ID && normalizedSite != LTXJAV_SITE_ID) return normalized
        val ltxBaseUrl = resolveLtxBaseUrl()
        val allChips = collectAllActressChips(normalized)
        if (allChips.isEmpty()) return normalized
        val localResult = resolveActressAvatarsFromLocalCache(
            siteId = normalizedSite,
            chips = allChips,
            localePrefix = resolve123AvLocalePrefix(),
            ltxBaseUrl = ltxBaseUrl
        )
        if (localResult.resolvedAvatars.isEmpty() && localResult.forceReplacePaths.isEmpty()) return normalized
        return applyActressAvatars(
            video = normalized,
            avatarsByPath = localResult.resolvedAvatars,
            ltxBaseUrl = ltxBaseUrl,
            forceReplacePaths = localResult.forceReplacePaths
        )
    }

    private suspend fun resolveActressAvatarsFromLocalCache(
        siteId: String,
        chips: List<InfoChip>,
        localePrefix: String,
        ltxBaseUrl: String
    ): LocalAvatarLookupResult {
        val resolved = linkedMapOf<String, String>()
        val freshEmptyProfiles = hashSetOf<String>()
        val forceReplacePaths = hashSetOf<String>()
        val followedList = runCatchingCancellable {
            followedActressDao?.getAll().orEmpty().map { it.toModel() }
        }.getOrDefault(emptyList())

        var indexEntriesLoaded = false
        var indexAvatarByPath: Map<String, String> = emptyMap()
        var indexAvatarBySlug: Map<String, String> = emptyMap()
        var indexAvatarByName: Map<String, String> = emptyMap()
        suspend fun ensureIndexAvatarsLoaded() {
            if (indexEntriesLoaded) return
            indexEntriesLoaded = true
            val indexPaths = listOf("$localePrefix/actresses", "/cn/actresses", "/ja/actresses")
                .map { it.replace("//", "/") }
                .filter { it.isNotBlank() }
                .distinct()
            val byPath = hashMapOf<String, String>()
            val bySlug = hashMapOf<String, String>()
            val byName = hashMapOf<String, String>()
            for (indexPath in indexPaths) {
                val cached = runCatchingCancellable {
                    pageCacheStore.getList(PageCacheStore.channelKey(indexPath, DEFAULT_SITE_ID))
                }.getOrNull()?.first?.page ?: continue
                cached.entries.forEach { entry ->
                    if (isPreferred123Avatar(entry.avatarUrl, ltxBaseUrl) &&
                        !ActressAvatarStore.isLocalFileAvatarUrl(entry.avatarUrl)
                    ) {
                        byPath.putIfAbsent(entry.path, entry.avatarUrl)
                        extractActressSlugFromPath(entry.path)
                            ?.lowercase(Locale.ROOT)
                            ?.let { slug -> bySlug.putIfAbsent(slug, entry.avatarUrl) }
                        val key = normalizeActressMatchKey(entry.name)
                        if (key.isNotBlank()) byName.putIfAbsent(key, entry.avatarUrl)
                    }
                }
            }
            indexAvatarByPath = byPath
            indexAvatarBySlug = bySlug
            indexAvatarByName = byName
        }

        val now = System.currentTimeMillis()
        for (chip in chips) {
            val slug = extractActressSlugFromPath(chip.path)?.lowercase(Locale.ROOT)
            val override = actressOverrideRepository?.let { repo ->
                runCatchingCancellable {
                    repo.findOverride(siteId, chip.path, chip.text, chip.japaneseName)
                }.getOrNull()
            }
            val customAvatar = override?.customAvatarUrl?.trim()
                ?.takeIf {
                    isValidStoredCustomAvatarUrl(it) &&
                        (!ActressAvatarStore.isLocalFileAvatarUrl(it) || ActressAvatarStore.avatarFileExists(it))
                }
                .orEmpty()
            if (customAvatar.isNotBlank()) {
                if (chip.avatarUrl != customAvatar) {
                    resolved[chip.path] = customAvatar
                    forceReplacePaths += chip.path
                }
                continue
            }

            // 缓存里曾写入过本地裁剪文件，但目前已恢复默认或文件失效时强制回退
            val chipHasStaleLocalFile = ActressAvatarStore.isLocalFileAvatarUrl(chip.avatarUrl)
            var baseAvatar = if (chipHasStaleLocalFile) "" else chip.avatarUrl

            if (!isPreferred123Avatar(baseAvatar, ltxBaseUrl)) {
                // 1. 已关注演员表（仅当已存为 123av 远程头像时复用）
                val followedMatch = followedList.firstOrNull { followed ->
                    matchesFollowedActress(followed, chip, slug) &&
                        isPreferred123Avatar(followed.avatarUrl, ltxBaseUrl) &&
                        !ActressAvatarStore.isLocalFileAvatarUrl(followed.avatarUrl)
                }
                if (followedMatch != null) {
                    baseAvatar = followedMatch.avatarUrl
                } else {
                    // 2. actress_mappings 表
                    val mappingAvatar = findAvatarInActressMappings(chip, slug, ltxBaseUrl)
                    if (isPreferred123Avatar(mappingAvatar, ltxBaseUrl)) {
                        baseAvatar = mappingAvatar
                    } else {
                        // 3. 页面缓存（LTX 已升级个人页 -> 123av 个人页 -> 日文个人页 -> 女演员索引页）
                        if (chip.path.startsWith("/idol/", ignoreCase = true) ||
                            chip.path.startsWith("/ja/idol/", ignoreCase = true)
                        ) {
                            val cachedLtxAvatar = runCatchingCancellable {
                                pageCacheStore.getList(PageCacheStore.channelKey(chip.path, LTXJAV_SITE_ID))
                            }.getOrNull()?.first?.page?.actressProfile?.avatarUrl.orEmpty()
                            if (isPreferred123Avatar(cachedLtxAvatar, ltxBaseUrl) &&
                                !ActressAvatarStore.isLocalFileAvatarUrl(cachedLtxAvatar)
                            ) {
                                baseAvatar = cachedLtxAvatar
                            }
                        }
                        if (!isPreferred123Avatar(baseAvatar, ltxBaseUrl)) {
                            val cached123Path = if (chip.path.startsWith("/idol/", ignoreCase = true) && !slug.isNullOrBlank()) {
                                "$localePrefix/actresses/$slug".replace("//", "/")
                            } else {
                                chip.path
                            }
                            val cachedChannel = runCatchingCancellable {
                                pageCacheStore.getList(PageCacheStore.channelKey(cached123Path, DEFAULT_SITE_ID))
                            }.getOrNull()
                            val cachedProfile = cachedChannel?.first?.page?.actressProfile
                            val profileAvatar = cachedProfile?.avatarUrl.orEmpty()
                            val profileJaMatches = if (chip.path.startsWith("/idol/", ignoreCase = true) && cachedProfile != null) {
                                matchesActressCrossSite(
                                    sourceName = chip.text,
                                    sourceJapaneseName = chip.japaneseName,
                                    sourceSlug = slug.orEmpty(),
                                    candidateName = cachedProfile.name,
                                    candidateJapaneseName = cachedProfile.japaneseName,
                                    candidateSlug = slug.orEmpty(),
                                    singleCandidateInSearch = true
                                )
                            } else {
                                true
                            }
                            if (profileJaMatches && isPreferred123Avatar(profileAvatar, ltxBaseUrl) &&
                                !ActressAvatarStore.isLocalFileAvatarUrl(profileAvatar)
                            ) {
                                baseAvatar = profileAvatar
                            } else {
                                if (!chip.path.startsWith("/idol/", ignoreCase = true) &&
                                    cachedChannel != null &&
                                    cachedChannel.first.page.actressProfile != null &&
                                    now - cachedChannel.second <= CategoryRepository.LIST_STALE_MS
                                ) {
                                    freshEmptyProfiles += chip.path
                                }

                                val jaPath = toJapaneseLocalePath(cached123Path, localePrefix.ifBlank { "/cn" })
                                if (!jaPath.isNullOrBlank() && jaPath != cached123Path) {
                                    val jaProfile = runCatchingCancellable {
                                        pageCacheStore.getList(PageCacheStore.channelKey(jaPath, DEFAULT_SITE_ID))
                                    }.getOrNull()?.first?.page?.actressProfile
                                    val jaProfileAvatar = jaProfile?.avatarUrl.orEmpty()
                                    val jaMatches = if (chip.path.startsWith("/idol/", ignoreCase = true) && jaProfile != null) {
                                        matchesActressCrossSite(
                                            sourceName = chip.text,
                                            sourceJapaneseName = chip.japaneseName,
                                            sourceSlug = slug.orEmpty(),
                                            candidateName = jaProfile.name,
                                            candidateJapaneseName = jaProfile.japaneseName,
                                            candidateSlug = slug.orEmpty(),
                                            singleCandidateInSearch = true
                                        )
                                    } else {
                                        true
                                    }
                                    if (jaMatches && isPreferred123Avatar(jaProfileAvatar, ltxBaseUrl) &&
                                        !ActressAvatarStore.isLocalFileAvatarUrl(jaProfileAvatar)
                                    ) {
                                        baseAvatar = jaProfileAvatar
                                    }
                                }
                                if (!isPreferred123Avatar(baseAvatar, ltxBaseUrl)) {
                                    ensureIndexAvatarsLoaded()
                                    val indexAvatar = indexAvatarByPath[chip.path]
                                        ?: (if (!chip.path.startsWith("/idol/", ignoreCase = true)) slug?.let(indexAvatarBySlug::get) else null)
                                        ?: chip.japaneseName.takeIf { it.isNotBlank() }?.let { indexAvatarByName[normalizeActressMatchKey(it)] }
                                        ?: chip.text.takeIf { it.isNotBlank() }?.let { indexAvatarByName[normalizeActressMatchKey(it)] }
                                        ?: ""
                                    if (isPreferred123Avatar(indexAvatar, ltxBaseUrl)) {
                                        baseAvatar = indexAvatar
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val finalAvatar = resolveOverrideAvatarUrl(baseAvatar, override, ltxBaseUrl)
            if (chipHasStaleLocalFile) {
                resolved[chip.path] = finalAvatar
                forceReplacePaths += chip.path
            } else if (finalAvatar.isNotBlank() && finalAvatar != chip.avatarUrl) {
                resolved[chip.path] = finalAvatar
                if (override?.forceUseTpdbAvatar == true && finalAvatar == override.tpdbAvatarUrl.trim()) {
                    forceReplacePaths += chip.path
                }
            }
        }
        return LocalAvatarLookupResult(resolved, freshEmptyProfiles, forceReplacePaths)
    }

    private fun matchesFollowedActress(
        followed: FollowedActress,
        chip: InfoChip,
        slug: String?
    ): Boolean {
        if (followed.matches(chip.path, chip.japaneseName, chip.text)) return true
        if (!slug.isNullOrBlank() && !chip.path.startsWith("/idol/", ignoreCase = true)) {
            if (followed.allLivePaths().any { livePath ->
                    !livePath.startsWith("/idol/", ignoreCase = true) &&
                        !livePath.startsWith("/ja/idol/", ignoreCase = true) &&
                        extractActressSlugFromPath(livePath)?.equals(slug, ignoreCase = true) == true
                }
            ) {
                return true
            }
        }
        return false
    }

    private suspend fun findAvatarInActressMappings(
        chip: InfoChip,
        slug: String?,
        ltxBaseUrl: String
    ): String {
        val dao = actressMappingDao ?: return ""
        val byExactPath = runCatchingCancellable { dao.findBySitePath(chip.path) }.getOrNull()
        if (byExactPath != null && isPreferred123Avatar(byExactPath.avatarUrl, ltxBaseUrl)) {
            return byExactPath.avatarUrl
        }
        for (jaKey in extractJapaneseActressKeys(chip.japaneseName) + extractJapaneseActressKeys(chip.text)) {
            val byJa = runCatchingCancellable { dao.get(jaKey) }.getOrNull()
            if (byJa != null && isPreferred123Avatar(byJa.avatarUrl, ltxBaseUrl)) return byJa.avatarUrl
        }
        for (enKey in extractEnglishActressKeys(chip.text) + extractEnglishActressKeys(chip.japaneseName)) {
            val byEn = runCatchingCancellable { dao.findByEnglishKey(enKey) }.getOrNull() ?: continue
            if (isPreferred123Avatar(byEn.avatarUrl, ltxBaseUrl)) {
                val wordCount = enKey.count { it == ' ' } + 1
                val sameSlug = !slug.isNullOrBlank() && (
                    extractActressSlugFromPath(byEn.site123avPath)?.equals(slug, ignoreCase = true) == true ||
                        extractActressSlugFromPath(byEn.siteLtxPath)?.equals(slug, ignoreCase = true) == true
                    )
                if (wordCount >= 2 || sameSlug) return byEn.avatarUrl
            }
        }
        if (!slug.isNullOrBlank() && !chip.path.startsWith("/idol/", ignoreCase = true)) {
            val altPaths = listOf(
                "/cn/actresses/$slug",
                "/ja/actresses/$slug",
                "/en/actresses/$slug",
                "/tw/actresses/$slug"
            ).filter { it != chip.path }
            for (altPath in altPaths) {
                val hit = runCatchingCancellable { dao.findBySitePath(altPath) }.getOrNull()
                if (hit != null && isPreferred123Avatar(hit.avatarUrl, ltxBaseUrl)) return hit.avatarUrl
            }
        }
        return ""
    }

    private suspend fun resolveMissingActressAvatarFromNetwork(
        sourceSiteId: String,
        chip: InfoChip,
        skip123PageFetch: Boolean,
        ltxBaseUrl: String
    ): String {
        val isLtxChip = sourceSiteId == LTXJAV_SITE_ID || chip.path.startsWith("/idol/", ignoreCase = true)
        if (isLtxChip) {
            val resolver = actressResolver ?: return ""
            if (resolver.hasActiveNegativeMapping(chip.path, chip.japaneseName, chip.text)) return ""
            val existingMapping = resolver.findCachedMapping(chip.path, chip.japaneseName, chip.text)
            var resolvedName = existingMapping?.displayName?.ifBlank { chip.text } ?: chip.text
            var jaName = chip.japaneseName.ifBlank {
                if (hasJapaneseScript(chip.text)) chip.text else ""
            }.ifBlank {
                existingMapping?.let {
                    it.japaneseDisplayName.ifBlank { it.normalizedJapaneseName }
                }.orEmpty()
            }.ifBlank {
                runCatchingCancellable {
                    pageCacheStore.getList(PageCacheStore.channelKey(chip.path, LTXJAV_SITE_ID))
                }.getOrNull()?.first?.page?.actressProfile?.japaneseName.orEmpty()
            }
            if ((jaName.isBlank() || !hasJapaneseScript(jaName)) && existingMapping?.site123avPath.isNullOrBlank()) {
                val fetchIdolAction: suspend () -> CategoryPage? = {
                    siteProvider(LTXJAV_SITE_ID).fetchByPath(
                        path = chip.path,
                        label = chip.text,
                        page = 1,
                        params = emptyMap()
                    )
                }
                val fetchedIdol = runCatchingCancellable {
                    crossSiteRateLimiter?.dedup("actress-page:$LTXJAV_SITE_ID:${chip.path}") {
                        fetchIdolAction()
                    } ?: fetchIdolAction()
                }.getOrNull()
                val idolProfile = fetchedIdol?.actressProfile
                if (idolProfile != null) {
                    resolvedName = idolProfile.name.ifBlank { resolvedName }
                    jaName = idolProfile.japaneseName
                }
            }
            val match = runCatchingCancellable {
                resolver.resolvePeerActress(
                    sourceSiteId = LTXJAV_SITE_ID,
                    sourcePath = chip.path,
                    actressName = resolvedName,
                    japaneseName = jaName,
                    sourceAvatarUrl = chip.avatarUrl
                )
            }.getOrNull()
            val peerAvatar = match?.avatarUrl.orEmpty()
            if (isPreferred123Avatar(peerAvatar, ltxBaseUrl)) {
                updateFollowedActressAvatarIfNeeded(chip, peerAvatar, ltxBaseUrl)
                return peerAvatar
            }
            return ""
        }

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
                writeBackResolvedActressAvatar(
                    chip = chip,
                    avatarUrl = profileAvatar,
                    resolvedJaName = fetchedPage?.actressProfile?.japaneseName.orEmpty(),
                    ltxBaseUrl = ltxBaseUrl
                )
                return profileAvatar
            }
        }

        val resolver = actressResolver ?: return ""
        val jaName = fetchedPage?.actressProfile?.japaneseName?.ifBlank { chip.japaneseName }
            ?: chip.japaneseName.ifBlank {
                if (hasJapaneseScript(chip.text)) chip.text else ""
            }
        val match = runCatchingCancellable {
            resolver.resolvePeerActress(
                sourceSiteId = DEFAULT_SITE_ID,
                sourcePath = chip.path,
                actressName = fetchedPage?.actressProfile?.name?.ifBlank { chip.text } ?: chip.text,
                japaneseName = jaName
            )
        }.getOrNull()
        val peerAvatar = match?.avatarUrl.orEmpty()
        if (isUsableAvatarUrl(peerAvatar)) {
            updateFollowedActressAvatarIfNeeded(chip, peerAvatar, ltxBaseUrl)
            return peerAvatar
        }
        return ""
    }

    private suspend fun writeBackResolvedActressAvatar(
        chip: InfoChip,
        avatarUrl: String,
        resolvedJaName: String,
        ltxBaseUrl: String
    ) {
        updateFollowedActressAvatarIfNeeded(chip, avatarUrl, ltxBaseUrl)
        val resolver = actressResolver
        if (resolver != null) {
            resolver.upgradeKnownMappingAvatar(
                sitePath = chip.path,
                japaneseName = resolvedJaName.ifBlank { chip.japaneseName },
                avatarUrl123 = avatarUrl,
                name = chip.text
            )
            return
        }
        val dao = actressMappingDao ?: return
        val existing = runCatchingCancellable {
            dao.findBySitePath(chip.path)
                ?: resolvedJaName.takeIf { it.isNotBlank() }?.let { dao.get(normalizeActressMatchKey(it)) }
                ?: chip.japaneseName.takeIf { it.isNotBlank() }?.let { dao.get(normalizeActressMatchKey(it)) }
        }.getOrNull() ?: return
        val shouldReplace = !isUsableAvatarUrl(existing.avatarUrl) ||
            (isLtxActressAvatarUrl(existing.avatarUrl, ltxBaseUrl) && isPreferred123Avatar(avatarUrl, ltxBaseUrl))
        if (shouldReplace && existing.avatarUrl != avatarUrl) {
            if (isLtxActressAvatarUrl(existing.avatarUrl, ltxBaseUrl) && isPreferred123Avatar(avatarUrl, ltxBaseUrl)) {
                onEvictLtxAvatar(existing.avatarUrl)
            }
            runCatchingCancellable {
                dao.upsert(existing.copy(avatarUrl = avatarUrl, updatedAt = System.currentTimeMillis()))
            }
        }
    }

    private suspend fun updateFollowedActressAvatarIfNeeded(
        chip: InfoChip,
        avatarUrl: String,
        ltxBaseUrl: String
    ) {
        val dao = followedActressDao ?: return
        val slug = extractActressSlugFromPath(chip.path)?.lowercase(Locale.ROOT)
        val matched = runCatchingCancellable {
            dao.getAll().firstOrNull { entity ->
                matchesFollowedActress(entity.toModel(), chip, slug)
            }
        }.getOrNull() ?: return
        val shouldReplace = !isUsableAvatarUrl(matched.avatarUrl) ||
            (isLtxActressAvatarUrl(matched.avatarUrl, ltxBaseUrl) && isPreferred123Avatar(avatarUrl, ltxBaseUrl))
        if (shouldReplace && matched.avatarUrl != avatarUrl) {
            if (isLtxActressAvatarUrl(matched.avatarUrl, ltxBaseUrl) && isPreferred123Avatar(avatarUrl, ltxBaseUrl)) {
                onEvictLtxAvatar(matched.avatarUrl)
            }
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

    private fun applyActressAvatars(
        video: Video,
        avatarsByPath: Map<String, String>,
        ltxBaseUrl: String,
        forceReplacePaths: Set<String> = emptySet()
    ): Video {
        if ((avatarsByPath.isEmpty() && forceReplacePaths.isEmpty()) || video.infoRows.isEmpty()) return video
        var changed = false
        val updatedRows = video.infoRows.map { row ->
            if (row.chips.isEmpty()) {
                row
            } else {
                var rowChanged = false
                val updatedChips = row.chips.map { chip ->
                    val resolved = avatarsByPath[chip.path] ?: return@map chip
                    val forced = chip.path in forceReplacePaths
                    val canReplace = resolved != chip.avatarUrl && (
                        forced ||
                            !isUsableAvatarUrl(chip.avatarUrl) ||
                            (isLtxActressAvatarUrl(chip.avatarUrl, ltxBaseUrl) && isPreferred123Avatar(resolved, ltxBaseUrl))
                        )
                    if (canReplace) {
                        if (isLtxActressAvatarUrl(chip.avatarUrl, ltxBaseUrl) && isPreferred123Avatar(resolved, ltxBaseUrl)) {
                            onEvictLtxAvatar(chip.avatarUrl)
                        }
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
        val ltxBaseUrl = resolveLtxBaseUrl()
        val avatarsByPath = avatarSource.infoRows
            .asSequence()
            .flatMap { it.chips.asSequence() }
            .filter { isUsableAvatarUrl(it.avatarUrl) }
            .associate { it.path to it.avatarUrl }
        return applyActressAvatars(target, avatarsByPath, ltxBaseUrl)
    }

    private fun resolve123AvLocalePrefix(): String {
        val config = siteRegistry?.siteConfig(DEFAULT_SITE_ID)
        return config?.localePath?.trim('/')?.let { if (it.isBlank()) "" else "/$it" } ?: "/cn"
    }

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

    private suspend fun applyLocalCachedCover(video: Video): Video {
        val resolver = coverResolver ?: return video
        return runCatchingCancellable {
            resolver.applyCachedCovers(listOf(video)).firstOrNull()
        }.getOrNull() ?: video
    }

    private suspend fun fetchDetailFromNetwork(
        videoId: String,
        siteId: String,
        reportFailureSnackbar: Boolean
    ): DetailResult {
        val memoryCached = cachedVideoProvider(siteId, videoId)
        val diskCached = runCatchingCancellable {
            pageCacheStore.getDetail(videoId, siteId)?.first?.video
        }.getOrNull()
        val cached = when {
            memoryCached != null && diskCached != null ->
                CoverUrlPolicy.mergePreferBetterCover(diskCached, memoryCached)
            else -> memoryCached ?: diskCached
        }
        val pendingKey = pendingKey(siteId, videoId)
        val pendingPath = pendingDetailPaths[pendingKey].orEmpty()
        val reference = when {
            pendingPath.isNotEmpty() -> (cached ?: Video(
                id = videoId,
                title = videoId,
                category = "",
                siteId = siteId
            )).copy(detailPath = pendingPath)
            cached != null -> cached
            else -> Video(
                id = videoId,
                title = videoId,
                category = "",
                detailPath = pendingPath,
                siteId = siteId
            )
        }
        val dataSource = siteProvider(siteId)
        val detail = try {
            dataSource.fetchVideoDetailMainOnly(reference)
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
        var merged = when {
            detailVideo != null && cached != null -> mergeVideo(cached, detailVideo, siteId)
            detailVideo != null -> detailVideo
            else -> cached
        }
        if (merged != null) {
            merged = applyLocalCachedActressJapaneseNames(merged)
            val hasMissingActressJa = collectAllActressChips(merged).any { chip ->
                chip.japaneseName.isBlank() && !hasJapaneseScript(chip.text)
            }
            if (hasMissingActressJa && merged.japaneseTitle.isBlank()) {
                val jaDetail = runCatchingCancellable {
                    dataSource.fetchVideoDetailLocale(reference, "ja")?.video
                }.getOrNull()
                if (jaDetail != null) {
                    merged = mergeLocalizedDetail(merged, jaDetail, locale = "ja")
                }
            }
        }
        return if (merged != null) {
            if (pendingPath.isNotEmpty()) {
                pendingDetailPaths.remove(pendingKey, pendingPath)
            }
            val avatarUpgraded = applyLocalCachedActressAvatars(merged)
            val coverUpgraded = applyLocalCachedCover(avatarUpgraded)
            val rawRelated = dedupRelated(detail.relatedStatic, coverUpgraded.id, RELATED_MAX_POOL)
            val related = coverResolver?.let { resolver ->
                runCatchingCancellable { resolver.applyCachedCovers(rawRelated) }.getOrNull()
            } ?: rawRelated
            pageCacheStore.putDetail(coverUpgraded.id, coverUpgraded, related, coverUpgraded.siteId)
            DetailResult.Success(coverUpgraded, related)
        } else {
            val error = AppError(AppErrorKind.PARSE, detailMessage = "详情页面结构未匹配到视频信息")
            DiagnosticsMetrics.recordLoadFailure(error, siteId = siteId, videoId = videoId)
            DetailResult.Failure(error, null)
        }
    }

    /** 按需拉取并缓存指定语种（`"en"` / `"ja"`）的视频标题（已缓存时零请求直出） */
    suspend fun fetchLocaleTitle(video: Video, locale: String): Video? {
        val normLocale = locale.trim().lowercase(Locale.ROOT)
        if (normLocale != "en" && normLocale != "ja") return null
        val alreadyHas = when (normLocale) {
            "en" -> video.englishTitle.isNotBlank()
            "ja" -> video.japaneseTitle.isNotBlank()
            else -> false
        }
        if (alreadyHas) return video

        val targetSite = normalizeSiteId(video.siteId)
        val localeVideo = runCatchingCancellable {
            siteProvider(targetSite).fetchVideoDetailLocale(video, normLocale)?.video
        }.getOrNull() ?: return null

        val latestCached = runCatchingCancellable {
            pageCacheStore.getDetail(video.id, targetSite)?.first
        }.getOrNull()
        val baseVideo = latestCached?.video ?: video
        val updated = mergeLocalizedDetail(baseVideo, localeVideo, normLocale)
        if (updated != baseVideo) {
            runCatchingCancellable {
                pageCacheStore.putDetail(
                    videoId = updated.id,
                    video = updated,
                    related = latestCached?.related.orEmpty(),
                    siteId = updated.siteId.ifBlank { targetSite }
                )
            }
        }
        return updated
    }

    private suspend fun applyLocalCachedActressJapaneseNames(video: Video): Video {
        val actressChips = collectAllActressChips(video)
        if (actressChips.isEmpty()) return video
        val needJa = actressChips.filter { it.japaneseName.isBlank() && !hasJapaneseScript(it.text) }
        if (needJa.isEmpty()) return video

        val normalizedSite = normalizeSiteId(video.siteId)
        val localePrefix = resolve123AvLocalePrefix()
        val followedList = runCatchingCancellable {
            followedActressDao?.getAll().orEmpty().map { it.toModel() }
        }.getOrDefault(emptyList())

        val jaByPath = hashMapOf<String, String>()
        for (chip in needJa) {
            val slug = extractActressSlugFromPath(chip.path)?.lowercase(Locale.ROOT)
            val fromOverride = actressOverrideRepository?.let { repo ->
                runCatchingCancellable {
                    repo.findOverride(normalizedSite, chip.path, chip.text, chip.japaneseName)
                }.getOrNull()?.tpdbJapaneseName?.takeIf { hasJapaneseScript(it) }
            }
            val fromFollowed = fromOverride ?: followedList.firstOrNull { followed ->
                matchesFollowedActress(followed, chip, slug) &&
                    followed.japaneseName.isNotBlank() &&
                    hasJapaneseScript(followed.japaneseName)
            }?.japaneseName
            val fromMapping = fromFollowed ?: actressResolver?.let { resolver ->
                runCatchingCancellable {
                    resolver.findCachedMapping(chip.path, chip.japaneseName, chip.text)
                }.getOrNull()?.let { mapping ->
                    mapping.japaneseDisplayName.ifBlank { mapping.normalizedJapaneseName }
                }?.takeIf { hasJapaneseScript(it) }
            }
            val fromPageCache = fromMapping ?: run {
                val cachedChannelJa = runCatchingCancellable {
                    pageCacheStore.getList(PageCacheStore.channelKey(chip.path, normalizedSite))
                }.getOrNull()?.first?.page?.actressProfile?.japaneseName?.takeIf { hasJapaneseScript(it) }
                if (!cachedChannelJa.isNullOrBlank()) {
                    cachedChannelJa
                } else if (!slug.isNullOrBlank()) {
                    val altPath = if (chip.path.startsWith("/idol/", ignoreCase = true)) {
                        "$localePrefix/actresses/$slug".replace("//", "/")
                    } else {
                        "/idol/$slug"
                    }
                    val altSite = if (chip.path.startsWith("/idol/", ignoreCase = true)) DEFAULT_SITE_ID else LTXJAV_SITE_ID
                    runCatchingCancellable {
                        pageCacheStore.getList(PageCacheStore.channelKey(altPath, altSite))
                    }.getOrNull()?.first?.page?.actressProfile?.japaneseName?.takeIf { hasJapaneseScript(it) }
                } else {
                    null
                }
            }
            val resolvedJa = fromPageCache?.trim().orEmpty()
            if (resolvedJa.isNotBlank() && hasJapaneseScript(resolvedJa)) {
                jaByPath[chip.path] = resolvedJa
            }
        }
        if (jaByPath.isEmpty()) return video
        return applyActressJapaneseNames(video, jaByPath)
    }

    private fun mergeLocalizedDetail(base: Video, localeVideo: Video, locale: String): Video {
        var result = base
        if (locale == "ja") {
            val jaTitle = localeVideo.japaneseTitle.ifBlank { localeVideo.title }.trim()
            if (jaTitle.isNotBlank() && result.japaneseTitle.isBlank()) {
                result = result.copy(japaneseTitle = jaTitle)
            }
            val jaBySlugOrPath = buildMap {
                localeVideo.infoRows.asSequence()
                    .flatMap { it.chips.asSequence() }
                    .forEach { chip ->
                        val ja = chip.japaneseName.ifBlank {
                            if (hasJapaneseScript(chip.text)) chip.text else ""
                        }.trim()
                        if (ja.isNotBlank() && hasJapaneseScript(ja)) {
                            put(chip.path, ja)
                            extractActressSlugFromPath(chip.path)?.lowercase(Locale.ROOT)?.let { slug ->
                                put("slug:$slug", ja)
                            }
                        }
                    }
            }
            if (jaBySlugOrPath.isNotEmpty()) {
                result = applyActressJapaneseNames(result, jaBySlugOrPath)
            }
        } else if (locale == "en") {
            val enTitle = localeVideo.englishTitle.ifBlank { localeVideo.title }.trim()
            if (enTitle.isNotBlank() && result.englishTitle.isBlank()) {
                result = result.copy(englishTitle = enTitle)
            }
        }
        return result
    }

    private fun applyActressJapaneseNames(video: Video, jaLookup: Map<String, String>): Video {
        if (jaLookup.isEmpty() || video.infoRows.isEmpty()) return video
        var changed = false
        val updatedRows = video.infoRows.map { row ->
            if (row.chips.isEmpty()) row
            else {
                var rowChanged = false
                val updatedChips = row.chips.map { chip ->
                    if (chip.japaneseName.isNotBlank()) return@map chip
                    val slug = extractActressSlugFromPath(chip.path)?.lowercase(Locale.ROOT)
                    val ja = jaLookup[chip.path] ?: slug?.let { jaLookup["slug:$it"] }
                    if (!ja.isNullOrBlank() && hasJapaneseScript(ja) && !ja.equals(chip.text, ignoreCase = true)) {
                        rowChanged = true
                        chip.copy(japaneseName = ja)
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

    private fun mergeVideo(base: Video, detail: Video, siteId: String): Video {
        val resolvedSite = detail.siteId.ifBlank { base.siteId.ifBlank { siteId } }
        val normalizedDetail = if (detail.siteId == resolvedSite) detail else detail.copy(siteId = resolvedSite)
        val coverMerged = CoverUrlPolicy.mergePreferBetterCover(normalizedDetail, base)
        return base.copy(
            title = detail.title.ifBlank { base.title },
            englishTitle = detail.englishTitle.ifBlank { base.englishTitle },
            japaneseTitle = detail.japaneseTitle.ifBlank { base.japaneseTitle },
            code = detail.code.ifBlank { base.code },
            category = detail.category.ifBlank { base.category },
            coverUrl = coverMerged.coverUrl,
            fallbackCoverUrl = coverMerged.fallbackCoverUrl,
            isCoverResolvedFromPeer = coverMerged.isCoverResolvedFromPeer,
            isManualCover = coverMerged.isManualCover,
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
            alternateVersions = detail.alternateVersions.ifEmpty { base.alternateVersions },
            siteId = resolvedSite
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

/** 详情信息行中的「发布日期」行 */
internal fun isReleaseDateInfoRow(row: VideoInfoRow): Boolean =
    row.value.isNotBlank() && row.label.trim() == "发布日期"

/**
 * 把 123 的「发布日期」行补进 LTX 信息区：
 * - 本站已有日期行时不动，避免出现两行日期；
 * - 插到「番号/代码」行之后，与网页信息区顺序一致。
 */
internal fun mergePeerReleaseDateRow(
    current: List<VideoInfoRow>,
    peerRows: List<VideoInfoRow>
): List<VideoInfoRow> {
    if (peerRows.isEmpty() || current.any(::isReleaseDateInfoRow)) return current
    val peerRow = peerRows.firstOrNull(::isReleaseDateInfoRow) ?: return current
    val codeIndex = current.indexOfFirst { it.label.trim() == "番号" || it.label.trim() == "代码" }
    val insertAt = if (codeIndex >= 0) codeIndex + 1 else current.size
    return current.toMutableList().apply { add(insertAt, peerRow) }
}
