package com.av123.video.data.repository

import androidx.compose.runtime.Immutable
import com.av123.video.data.crosssite.ActressPageLoader
import com.av123.video.data.crosssite.CrossSiteActressResolver
import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.db.AppJson
import com.av123.video.data.db.FollowedActressDao
import com.av123.video.data.db.PageCacheEntity
import com.av123.video.data.diagnostics.DiagnosticsMetrics
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.NavChannel
import com.av123.video.data.model.NavChannelGroup
import com.av123.video.data.model.Video
import com.av123.video.data.net.AppError
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.isDefaultClusterSite
import com.av123.video.data.source.VideoSite
import com.av123.video.data.source.extractActressSlugFromPath
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.isLtxActressAvatarUrl
import com.av123.video.data.source.isPreferred123ActressAvatarUrl
import com.av123.video.data.source.normalizeJapaneseDisplayName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

/** 单个站点的首页聚合状态快照（供多站横向滑页同步渲染各站内容） */
@Immutable
data class SiteFeedState(
    val feed: HomeFeed? = null,
    val isRefreshing: Boolean = false,
    val error: AppError? = null
)

/** 首页聚合数据职责：多站点 feed 状态、下拉刷新、跨站封面增强与整屏错误；VideoRepository 只做兼容转发。 */
class FeedRepository(
    private val siteProvider: (siteId: String) -> VideoSite,
    private val scope: CoroutineScope,
    private val errorReporter: ErrorReporter,
    private val pageCacheStore: PageCacheStore,
    private val coverResolver: CrossSiteCoverResolver? = null,
    initialSiteId: String = DEFAULT_SITE_ID,
    private val actressResolver: CrossSiteActressResolver? = null,
    private val followedActressDao: FollowedActressDao? = null,
    private val actressOverrideRepository: ActressOverrideRepository? = null,
    private val onEvictLtxAvatar: (String) -> Unit = {},
    private val actressPageLoader: ActressPageLoader? = null
) {
    constructor(
        dataSource: VideoSite,
        scope: CoroutineScope,
        errorReporter: ErrorReporter,
        pageCacheStore: PageCacheStore
    ) : this(
        siteProvider = { dataSource },
        scope = scope,
        errorReporter = errorReporter,
        pageCacheStore = pageCacheStore,
        coverResolver = null,
        initialSiteId = dataSource.siteId
    )

    private val _activeSiteId = MutableStateFlow(initialSiteId.ifBlank { DEFAULT_SITE_ID })
    val activeSiteId: StateFlow<String> = _activeSiteId.asStateFlow()

    private val _feed = MutableStateFlow<HomeFeed?>(null)
    val feed: StateFlow<HomeFeed?> = _feed.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _error = MutableStateFlow<AppError?>(null)
    val error: StateFlow<AppError?> = _error.asStateFlow()

    private val _siteStates = MutableStateFlow<Map<String, SiteFeedState>>(emptyMap())
    val siteStates: StateFlow<Map<String, SiteFeedState>> = _siteStates.asStateFlow()

    private val feedsBySite = ConcurrentHashMap<String, HomeFeed>()
    private val cachedAtBySite = ConcurrentHashMap<String, Long>()
    private val refreshJobs = ConcurrentHashMap<String, Job>()
    private val coverJobs = ConcurrentHashMap<String, Job>()
    private val idolAvatarJobs = ConcurrentHashMap<String, Job>()
    private val rawTopIdolAvatars = ConcurrentHashMap<String, String>()
    private val refreshingSites = ConcurrentHashMap<String, Boolean>()
    private val errorsBySite = ConcurrentHashMap<String, AppError?>()

    /** 从冷启动缓存条目恢复各站首页 feed，返回当前激活站点缓存落盘时间（无缓存返回 0） */
    fun hydrate(entries: List<PageCacheEntity>): Long {
        decodeHydratedEntries(entries)
        publishHydratedFeeds()
        return cachedAtBySite[_activeSiteId.value] ?: 0L
    }

    /** 冷启动异步水合：先用本地 `cover_mappings` 零网络替换已缓存的 123av 封面，再发布首帧状态 */
    suspend fun hydrateWithLocalCovers(entries: List<PageCacheEntity>): Long {
        decodeHydratedEntries(entries)
        val resolver = coverResolver
        if (resolver != null) {
            feedsBySite[LTXJAV_SITE_ID]?.let { ltxFeed ->
                if (ltxFeed.extraSections.isNotEmpty()) {
                    var changed = false
                    val updatedSections = ltxFeed.extraSections.map { sec ->
                        val resolved = runCatchingCancellable {
                            resolver.applyCachedCovers(sec.videos)
                        }.getOrDefault(sec.videos)
                        if (resolved != sec.videos) {
                            changed = true
                            sec.copy(videos = resolved)
                        } else {
                            sec
                        }
                    }
                    if (changed) {
                        val upgraded = ltxFeed.copy(extraSections = updatedSections)
                        feedsBySite[LTXJAV_SITE_ID] = upgraded
                        runCatchingCancellable { pageCacheStore.putFeed(upgraded) }
                    }
                }
            }
        }
        publishHydratedFeeds()
        return cachedAtBySite[_activeSiteId.value] ?: 0L
    }

    private fun decodeHydratedEntries(entries: List<PageCacheEntity>) {
        entries.forEach { entity ->
            if (!PageCacheStore.isFeedKey(entity.cacheKey)) return@forEach
            val decoded = runCatching {
                AppJson.decodeFromString(HomeFeed.serializer(), entity.payloadJson)
            }.getOrNull() ?: return@forEach
            val resolvedSiteId = decoded.siteId.ifBlank { DEFAULT_SITE_ID }
            val normalizedFeed = if (decoded.siteId.isBlank()) decoded.copy(siteId = resolvedSiteId) else decoded
            val sanitizedFeed = com.av123.video.data.source.GuruParsers.sanitizeHomeFeedNav(normalizedFeed)
            feedsBySite[resolvedSiteId] = sanitizedFeed
            cachedAtBySite[resolvedSiteId] = entity.cachedAt
        }
    }

    private fun publishHydratedFeeds() {
        val current = _activeSiteId.value
        feedsBySite.values.toList().forEach { siteFeed ->
            if (siteFeed.siteId == LTXJAV_SITE_ID || actressOverrideRepository != null) {
                scope.launch {
                    val upgraded = applyCached123TopIdolAvatars(siteFeed)
                    if (upgraded != siteFeed) {
                        applyTopIdolFeedUpdate(upgraded)
                    }
                }
            }
        }
        feedsBySite.keys.toList().forEach(::publishSiteState)
        feedsBySite[current]?.let { currentFeed ->
            _feed.value = currentFeed
            if (currentFeed.siteId == LTXJAV_SITE_ID) {
                if (currentFeed.extraSections.any { sec -> sec.videos.any { !it.isCoverResolvedFromPeer && !it.isManualCover } }) {
                    scheduleCoverEnrichmentIfNeeded(currentFeed)
                }
                scheduleTopIdolAvatarEnrichmentIfNeeded(currentFeed)
            } else if (currentFeed.siteId == DEFAULT_SITE_ID) {
                scheduleCoverEnrichmentIfNeeded(currentFeed)
            }
        }
    }

    /** 切换当前首页激活站点；立即切换内存已缓存 Feed，缺省或过期时按需拉取 */
    fun switchSite(siteId: String): Job? {
        val targetSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        if (_activeSiteId.value != targetSite) {
            _activeSiteId.value = targetSite
        }
        val cached = feedsBySite[targetSite]
        _feed.value = cached
        _error.value = errorsBySite[targetSite]
        if (cached == null) {
            _isRefreshing.value = refreshingSites[targetSite] == true || refreshJobs[targetSite]?.isActive != true
            publishSiteState(targetSite)
            return refresh(force = false, siteId = targetSite)
        }
        _isRefreshing.value = refreshingSites[targetSite] == true
        publishSiteState(targetSite)
        if (cached.siteId == LTXJAV_SITE_ID) {
            if (cached.extraSections.any { sec -> sec.videos.any { !it.isCoverResolvedFromPeer && !it.isManualCover } } &&
                coverJobs[targetSite]?.isActive != true
            ) {
                scheduleCoverEnrichmentIfNeeded(cached)
            }
            if (idolAvatarJobs[targetSite]?.isActive != true) {
                scheduleTopIdolAvatarEnrichmentIfNeeded(cached)
            }
        }
        val cachedAt = cachedAtBySite[targetSite] ?: 0L
        if (cachedAt > 0L && System.currentTimeMillis() - cachedAt > FEED_STALE_MS) {
            return scope.launch {
                refreshFeed(reportFailureSnackbar = false, siteId = targetSite)
            }.also { refreshJobs[targetSite] = it }
        }
        return null
    }

    fun feedForSite(siteId: String): HomeFeed? =
        feedsBySite[siteId.trim().ifBlank { DEFAULT_SITE_ID }]

    /**
     * 拉取首页数据；[force] 为 true 时强制刷新。
     * 返回加载任务，调用方可通过 join 等待其完成；已在刷新中或非强制且已有缓存时返回 null。
     */
    fun refresh(force: Boolean = false, siteId: String = _activeSiteId.value): Job? {
        val targetSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        if (refreshJobs[targetSite]?.isActive == true) return null
        if (refreshingSites[targetSite] == true) return null
        if (!force && feedsBySite[targetSite] != null) return null
        return scope.launch { refreshFeed(reportFailureSnackbar = true, siteId = targetSite) }
            .also { refreshJobs[targetSite] = it }
    }

    internal suspend fun refreshFeed(
        reportFailureSnackbar: Boolean,
        siteId: String = _activeSiteId.value
    ) {
        val targetSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        refreshingSites[targetSite] = true
        errorsBySite.remove(targetSite)
        if (_activeSiteId.value == targetSite) {
            _isRefreshing.value = true
            _error.value = null
        }
        publishSiteState(targetSite)

        runCatchingCancellable { siteProvider(targetSite).fetchHomeFeed() }
            .onSuccess { rawFeed ->
                val baseFeed = if (rawFeed.siteId.isBlank()) rawFeed.copy(siteId = targetSite) else rawFeed
                val resolver = coverResolver
                val feedWithCovers = if (resolver != null &&
                    baseFeed.siteId == LTXJAV_SITE_ID &&
                    baseFeed.extraSections.isNotEmpty()
                ) {
                    val preSections = baseFeed.extraSections.map { sec ->
                        val resolved = runCatchingCancellable {
                            resolver.applyCachedCovers(sec.videos)
                        }.getOrDefault(sec.videos)
                        if (resolved != sec.videos) sec.copy(videos = resolved) else sec
                    }
                    baseFeed.copy(extraSections = preSections)
                } else {
                    baseFeed
                }
                val feed = if (feedWithCovers.siteId == LTXJAV_SITE_ID ||
                    (isDefaultClusterSite(feedWithCovers.siteId) && actressOverrideRepository != null)
                ) {
                    applyCached123TopIdolAvatars(feedWithCovers)
                } else {
                    feedWithCovers
                }
                feedsBySite[targetSite] = feed
                cachedAtBySite[targetSite] = System.currentTimeMillis()
                if (_activeSiteId.value == targetSite) {
                    _feed.value = feed
                }
                pageCacheStore.putFeed(feed)
                scheduleCoverEnrichmentIfNeeded(feed)
                scheduleTopIdolAvatarEnrichmentIfNeeded(feed)
            }
            .onFailure { e ->
                val error = AppError.from(e)
                DiagnosticsMetrics.recordLoadFailure(error, siteId = targetSite)
                if (feedsBySite[targetSite] == null) {
                    errorsBySite[targetSite] = error
                    if (_activeSiteId.value == targetSite) {
                        _error.value = error
                    }
                } else if (reportFailureSnackbar && _activeSiteId.value == targetSite) {
                    errorReporter.report(error)
                }
            }

        refreshingSites[targetSite] = false
        if (_activeSiteId.value == targetSite) {
            _isRefreshing.value = false
        }
        publishSiteState(targetSite)
    }

    private fun scheduleCoverEnrichmentIfNeeded(feed: HomeFeed) {
        val resolver = coverResolver ?: return
        if (feed.siteId == DEFAULT_SITE_ID) {
            coverJobs[feed.siteId]?.cancel()
            coverJobs[feed.siteId] = scope.launch {
                resolver.cacheKnown123AvCovers(feed.allVideos)
            }
            return
        }
        if (feed.siteId != LTXJAV_SITE_ID || feed.extraSections.isEmpty()) return
        coverJobs[feed.siteId]?.cancel()
        coverJobs[feed.siteId] = scope.launch {
            var currentFeed = feed
            var anyChanged = false
            val updatedSections = currentFeed.extraSections.toMutableList()
            for (secIdx in updatedSections.indices) {
                val section = updatedSections[secIdx]
                val resolvedVideos = resolver.resolveCoverBatchProgressive(
                    videos = section.videos,
                    allowSearchFallback = true
                ) { partial ->
                    updatedSections[secIdx] = section.copy(videos = partial)
                    currentFeed = currentFeed.copy(extraSections = updatedSections.toList())
                    feedsBySite[currentFeed.siteId] = currentFeed
                    if (_activeSiteId.value == currentFeed.siteId) {
                        _feed.value = currentFeed
                    }
                    publishSiteState(currentFeed.siteId)
                }
                if (resolvedVideos != section.videos) {
                    anyChanged = true
                    updatedSections[secIdx] = section.copy(videos = resolvedVideos)
                }
            }
            if (anyChanged) {
                currentFeed = currentFeed.copy(extraSections = updatedSections.toList())
                feedsBySite[currentFeed.siteId] = currentFeed
                if (_activeSiteId.value == currentFeed.siteId) {
                    _feed.value = currentFeed
                }
                publishSiteState(currentFeed.siteId)
                pageCacheStore.putFeed(currentFeed)
            }
        }
    }

    /** 当本地头像覆盖变更（设置/恢复默认）时，立即同步刷新各站已加载首页 Top Idols 头像 */
    suspend fun reapplyTopIdolOverrides() {
        feedsBySite.values.toList().forEach { siteFeed ->
            val updated = applyCached123TopIdolAvatars(siteFeed)
            if (updated != siteFeed) {
                applyTopIdolFeedUpdate(updated)
            }
        }
    }

    private suspend fun applyCached123TopIdolAvatars(feed: HomeFeed): HomeFeed {
        val resolver = actressResolver
        val overrideRepo = actressOverrideRepository
        val ltxBaseUrl = resolver?.ltxBaseUrl().orEmpty()
        val hasCandidate = feed.navGroups.any { group ->
            group.channels.any { ch ->
                extractActressSlugFromPath(ch.path) != null &&
                    (overrideRepo != null || !isPreferred123ActressAvatarUrl(ch.avatarUrl, ltxBaseUrl))
            }
        }
        if (!hasCandidate) return feed

        val followedList = runCatchingCancellable {
            followedActressDao?.getAll().orEmpty().map { it.toModel() }
        }.getOrDefault(emptyList())

        var changed = false
        val updatedGroups = feed.navGroups.map { group ->
            if (!group.channels.any { extractActressSlugFromPath(it.path) != null }) {
                group
            } else {
                var groupChanged = false
                val updatedChannels = group.channels.map { channel ->
                    if (extractActressSlugFromPath(channel.path) == null) {
                        channel
                    } else {
                        val rawKey = "${feed.siteId}|${channel.path}"
                        val currentAvatar = channel.avatarUrl
                        if (!ActressAvatarStore.isLocalFileAvatarUrl(currentAvatar) &&
                            currentAvatar.isNotBlank() &&
                            (rawTopIdolAvatars[rawKey].isNullOrBlank() ||
                                (isPreferred123ActressAvatarUrl(currentAvatar, ltxBaseUrl) &&
                                    !isPreferred123ActressAvatarUrl(rawTopIdolAvatars[rawKey].orEmpty(), ltxBaseUrl)))
                        ) {
                            rawTopIdolAvatars[rawKey] = currentAvatar
                        }
                        val baseCandidate = if (ActressAvatarStore.isLocalFileAvatarUrl(currentAvatar)) {
                            rawTopIdolAvatars[rawKey].orEmpty()
                        } else {
                            currentAvatar
                        }
                        val mapped123 = if (isPreferred123ActressAvatarUrl(baseCandidate, ltxBaseUrl)) {
                            baseCandidate
                        } else {
                            resolver?.findCached123Avatar(
                                sitePath = channel.path,
                                name = channel.name
                            ).orEmpty().ifBlank {
                                followedList.firstOrNull { followed ->
                                    isPreferred123ActressAvatarUrl(followed.avatarUrl, ltxBaseUrl) &&
                                        !ActressAvatarStore.isLocalFileAvatarUrl(followed.avatarUrl) &&
                                        followed.matches(targetPath = channel.path, targetName = channel.name)
                                }?.avatarUrl.orEmpty()
                            }.ifBlank {
                                runCatchingCancellable {
                                    pageCacheStore.getList(PageCacheStore.channelKey(channel.path, feed.siteId))
                                }.getOrNull()?.first?.page?.actressProfile?.avatarUrl.orEmpty()
                                    .takeIf {
                                        isPreferred123ActressAvatarUrl(it, ltxBaseUrl) &&
                                            !ActressAvatarStore.isLocalFileAvatarUrl(it)
                                    }
                                    .orEmpty()
                            }.ifBlank { baseCandidate }
                        }
                        val finalAvatar = overrideRepo?.let { repo ->
                            runCatchingCancellable {
                                repo.resolvePreferredAvatar(
                                    siteId = feed.siteId,
                                    sitePath = channel.path,
                                    name = channel.name,
                                    baseAvatarUrl = mapped123
                                )
                            }.getOrNull()
                        } ?: mapped123
                        if (finalAvatar.isNotBlank() && finalAvatar != channel.avatarUrl) {
                            if (isLtxActressAvatarUrl(channel.avatarUrl, ltxBaseUrl)) {
                                onEvictLtxAvatar(channel.avatarUrl)
                            }
                            groupChanged = true
                            channel.copy(avatarUrl = finalAvatar)
                        } else {
                            channel
                        }
                    }
                }
                if (groupChanged) {
                    changed = true
                    group.copy(channels = updatedChannels)
                } else {
                    group
                }
            }
        }
        return if (changed) feed.copy(navGroups = updatedGroups) else feed
    }

    private fun scheduleTopIdolAvatarEnrichmentIfNeeded(feed: HomeFeed) {
        val resolver = actressResolver ?: return
        if (feed.siteId != LTXJAV_SITE_ID) return
        val ltxBaseUrl = resolver.ltxBaseUrl()
        val pendingIdols = feed.navGroups
            .asSequence()
            .flatMap { it.channels.asSequence() }
            .filter { ch ->
                ch.path.startsWith("/idol/", ignoreCase = true) &&
                    !isPreferred123ActressAvatarUrl(ch.avatarUrl, ltxBaseUrl)
            }
            .toList()
        if (pendingIdols.isEmpty()) return

        idolAvatarJobs[feed.siteId]?.cancel()
        idolAvatarJobs[feed.siteId] = scope.launch {
            val cachedUpdated = applyCached123TopIdolAvatars(feed)
            if (cachedUpdated != feed) {
                applyTopIdolFeedUpdate(cachedUpdated)
            }
            val stillPending = cachedUpdated.navGroups
                .asSequence()
                .flatMap { it.channels.asSequence() }
                .filter { ch ->
                    ch.path.startsWith("/idol/", ignoreCase = true) &&
                        !isPreferred123ActressAvatarUrl(ch.avatarUrl, ltxBaseUrl)
                }
                .toList()
            if (stillPending.isEmpty()) return@launch

            val ltxSite = siteProvider(LTXJAV_SITE_ID)
            val semaphore = Semaphore(TOP_IDOL_AVATAR_CONCURRENCY)
            val resolvedMap = coroutineScope {
                stillPending.map { ch ->
                    async {
                        semaphore.withPermit {
                            if (resolver.hasActiveNegativeMapping(ch.path, name = ch.name)) return@withPermit null
                            val existingMapping = resolver.findCachedMapping(ch.path, name = ch.name)
                            val cachedPage = runCatchingCancellable {
                                pageCacheStore.getList(PageCacheStore.channelKey(ch.path, LTXJAV_SITE_ID))
                            }.getOrNull()?.first?.page
                            var resolvedName = existingMapping?.displayName?.ifBlank { ch.name } ?: ch.name
                            var jaName = existingMapping?.let {
                                it.japaneseDisplayName.ifBlank { it.normalizedJapaneseName }
                            }.orEmpty().ifBlank {
                                cachedPage?.actressProfile?.japaneseName.orEmpty()
                            }
                            if (jaName.isBlank() && existingMapping?.site123avPath.isNullOrBlank()) {
                                val fetchedProfile = runCatchingCancellable {
                                    val loader = actressPageLoader
                                    if (loader != null) {
                                        loader.load(
                                            siteId = LTXJAV_SITE_ID,
                                            path = ch.path,
                                            label = ch.name,
                                            name = ch.name
                                        )
                                    } else {
                                        ltxSite.fetchByPath(ch.path, ch.name, page = 1)
                                    }
                                }.getOrNull()?.actressProfile
                                if (fetchedProfile != null) {
                                    resolvedName = fetchedProfile.name.ifBlank { resolvedName }
                                    jaName = fetchedProfile.japaneseName
                                }
                            }
                            val match = runCatchingCancellable {
                                resolver.resolvePeerActress(
                                    sourceSiteId = LTXJAV_SITE_ID,
                                    sourcePath = ch.path,
                                    actressName = resolvedName,
                                    japaneseName = jaName,
                                    sourceAvatarUrl = ch.avatarUrl
                                )
                            }.getOrNull()
                            val avatar123 = match?.avatarUrl.orEmpty()
                            if (isPreferred123ActressAvatarUrl(avatar123, ltxBaseUrl)) {
                                upgradeFollowedAvatarIf123(
                                    path = ch.path,
                                    name = resolvedName,
                                    jaName = jaName.ifBlank { match?.japaneseName.orEmpty() },
                                    avatarUrl123 = avatar123,
                                    ltxBaseUrl = ltxBaseUrl,
                                    peerSiteId = match?.siteId.orEmpty(),
                                    peerPath = match?.path.orEmpty()
                                )
                                val finalAvatar = actressOverrideRepository?.let { repo ->
                                    runCatchingCancellable {
                                        repo.resolvePreferredAvatar(
                                            siteId = LTXJAV_SITE_ID,
                                            sitePath = ch.path,
                                            name = resolvedName,
                                            japaneseName = jaName.ifBlank { match?.japaneseName.orEmpty() },
                                            baseAvatarUrl = avatar123
                                        )
                                    }.getOrNull()
                                } ?: avatar123
                                ch.path to finalAvatar
                            } else {
                                null
                            }
                        }
                    }
                }.awaitAll().filterNotNull().toMap()
            }
            if (resolvedMap.isEmpty()) return@launch

            val latestFeed = feedsBySite[feed.siteId] ?: cachedUpdated
            var anyUpdated = false
            val finalGroups = latestFeed.navGroups.map { group ->
                var gChanged = false
                val nextChannels = group.channels.map { ch ->
                    val nextAvatar = resolvedMap[ch.path]
                    if (nextAvatar != null && nextAvatar != ch.avatarUrl) {
                        if (isLtxActressAvatarUrl(ch.avatarUrl, ltxBaseUrl)) {
                            onEvictLtxAvatar(ch.avatarUrl)
                        }
                        gChanged = true
                        ch.copy(avatarUrl = nextAvatar)
                    } else {
                        ch
                    }
                }
                if (gChanged) {
                    anyUpdated = true
                    group.copy(channels = nextChannels)
                } else {
                    group
                }
            }
            if (anyUpdated) {
                val updatedFeed = latestFeed.copy(navGroups = finalGroups)
                applyTopIdolFeedUpdate(updatedFeed)
            }
        }
    }

    private suspend fun applyTopIdolFeedUpdate(updatedFeed: HomeFeed) {
        val current = feedsBySite[updatedFeed.siteId]
        val mergedFeed = if (current != null && current.extraSections != updatedFeed.extraSections) {
            current.copy(navGroups = updatedFeed.navGroups)
        } else {
            updatedFeed
        }
        feedsBySite[mergedFeed.siteId] = mergedFeed
        if (_activeSiteId.value == mergedFeed.siteId) {
            _feed.value = mergedFeed
        }
        publishSiteState(mergedFeed.siteId)
        runCatchingCancellable { pageCacheStore.putFeed(mergedFeed) }
    }

    private fun publishSiteState(siteId: String) {
        val snapshot = SiteFeedState(
            feed = feedsBySite[siteId],
            isRefreshing = refreshingSites[siteId] == true,
            error = errorsBySite[siteId]
        )
        _siteStates.update { current ->
            if (current[siteId] == snapshot) current else current + (siteId to snapshot)
        }
    }

    private suspend fun upgradeFollowedAvatarIf123(
        path: String,
        name: String,
        jaName: String,
        avatarUrl123: String,
        ltxBaseUrl: String,
        peerSiteId: String = "",
        peerPath: String = ""
    ) {
        val dao = followedActressDao ?: return
        if (!isPreferred123ActressAvatarUrl(avatarUrl123, ltxBaseUrl)) return
        val cleanPath = path.substringBefore('?').trim()
        val matched = runCatchingCancellable {
            dao.getAll().firstOrNull { entity ->
                entity.toModel().matches(cleanPath, jaName, name)
            }
        }.getOrNull() ?: return
        val nextJa = matched.japaneseName.ifBlank {
            jaName.trim().takeIf { it.isNotBlank() && hasJapaneseScript(it) }?.let(::normalizeJapaneseDisplayName).orEmpty()
        }
        val mergedPaths = decodeSitePaths(matched.sitePathsJson).toMutableMap()
        if (peerSiteId.isNotBlank() && peerPath.isNotBlank()) {
            mergedPaths[peerSiteId] = peerPath
        }
        val nextPathsJson = encodeSitePaths(mergedPaths)
        val shouldUpgradeAvatar = matched.avatarUrl != avatarUrl123 &&
            !isPreferred123ActressAvatarUrl(matched.avatarUrl, ltxBaseUrl)
        if (shouldUpgradeAvatar || matched.japaneseName != nextJa || matched.sitePathsJson != nextPathsJson) {
            if (shouldUpgradeAvatar && isLtxActressAvatarUrl(matched.avatarUrl, ltxBaseUrl)) {
                onEvictLtxAvatar(matched.avatarUrl)
            }
            val nextAvatar = if (shouldUpgradeAvatar) avatarUrl123 else matched.avatarUrl
            runCatchingCancellable {
                dao.upsert(
                    matched.copy(
                        avatarUrl = nextAvatar,
                        japaneseName = nextJa,
                        sitePathsJson = nextPathsJson
                    )
                )
            }
        }
    }

    /** 首页 feed 中的条目，供详情页先用列表数据即时渲染 */
    fun cachedVideo(videoId: String, siteId: String? = null): Video? {
        if (!siteId.isNullOrBlank()) {
            return feedsBySite[siteId]?.allVideos?.firstOrNull { it.id == videoId }
        }
        return _feed.value?.allVideos?.firstOrNull { it.id == videoId }
            ?: feedsBySite.values.asSequence()
                .flatMap { it.allVideos.asSequence() }
                .firstOrNull { it.id == videoId }
    }

    companion object {
        /** 首页磁盘缓存有效期（30 分钟）：超过后冷启动在展示缓存的同时后台静默刷新 */
        const val FEED_STALE_MS = 30L * 60_000L
        private const val TOP_IDOL_AVATAR_CONCURRENCY = 2
    }
}
