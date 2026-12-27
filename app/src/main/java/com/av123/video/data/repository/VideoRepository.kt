package com.av123.video.data.repository

import com.av123.video.data.crosssite.ActressPageLoader
import com.av123.video.data.crosssite.CrossSiteActressResolver
import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.crosssite.CrossSiteRateLimiter
import com.av123.video.data.crosssite.CrossSiteVersionResolver
import com.av123.video.data.crosssite.PeerDetailFetchCoordinator
import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.FollowedActressDao
import com.av123.video.data.db.PeerVideoHintDao
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import com.av123.video.data.net.AppError
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoSite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * 视频仓库 facade：统一协调多站点首页、分类/分栏列表、搜索、详情与跨站增强。
 */
class VideoRepository(
    private val siteRegistry: SiteRegistry,
    private val scope: CoroutineScope,
    private val errorReporter: ErrorReporter,
    private val pageCacheStore: PageCacheStore,
    initialSiteId: String = DEFAULT_SITE_ID,
    coverResolver: CrossSiteCoverResolver? = null,
    versionResolver: CrossSiteVersionResolver? = null,
    followedActressDao: FollowedActressDao? = null,
    actressMappingDao: ActressMappingDao? = null,
    actressResolver: CrossSiteActressResolver? = null,
    actressOverrideRepository: ActressOverrideRepository? = null,
    actressOverrideRepositoryProvider: (siteId: String) -> ActressOverrideRepository? = { actressOverrideRepository },
    crossSiteRateLimiter: CrossSiteRateLimiter? = null,
    onEvictLtxAvatar: (String) -> Unit = {},
    playbackCacheFile: java.io.File? = null,
    peerVideoHintDao: PeerVideoHintDao? = null,
    peerDetailCoordinator: PeerDetailFetchCoordinator? = null,
    actressPageLoader: ActressPageLoader? = null
) {
    /** 单站点构造兼容重载（既有单元测试与早期调用方使用） */
    constructor(
        dataSource: VideoSite,
        scope: CoroutineScope,
        errorReporter: ErrorReporter,
        pageCacheStore: PageCacheStore
    ) : this(
        siteRegistry = SiteRegistry(
            bundleProvider = { SiteConfigBundle() },
            customSiteFactory = { dataSource }
        ),
        scope = scope,
        errorReporter = errorReporter,
        pageCacheStore = pageCacheStore,
        initialSiteId = dataSource.siteId
    )

    private val resolvedInitialSite = siteRegistry.normalizeSiteId(initialSiteId)

    private val feedRepository = FeedRepository(
        siteProvider = { siteRegistry.siteFor(it) },
        scope = scope,
        errorReporter = errorReporter,
        pageCacheStore = pageCacheStore,
        coverResolver = coverResolver,
        initialSiteId = resolvedInitialSite,
        actressResolver = actressResolver,
        followedActressDao = followedActressDao,
        actressOverrideRepository = actressOverrideRepository,
        onEvictLtxAvatar = onEvictLtxAvatar,
        actressPageLoader = actressPageLoader
    )

    private val categoryRepository = CategoryRepository(
        siteProvider = { siteRegistry.siteFor(it) },
        scope = scope,
        errorReporter = errorReporter,
        pageCacheStore = pageCacheStore,
        coverResolver = coverResolver,
        initialSiteId = resolvedInitialSite,
        actressResolver = actressResolver,
        followedActressDao = followedActressDao,
        actressOverrideRepository = actressOverrideRepository,
        actressOverrideRepositoryProvider = actressOverrideRepositoryProvider,
        onEvictLtxAvatar = onEvictLtxAvatar,
        actressPageLoader = actressPageLoader
    )

    private val searchRepository = SearchRepository(
        siteProvider = { siteRegistry.siteFor(it) },
        scope = scope,
        errorReporter = errorReporter,
        coverResolver = coverResolver,
        initialSiteId = resolvedInitialSite
    )

    private val detailRepository = DetailRepository(
        siteProvider = { siteRegistry.siteFor(it) },
        pageCacheStore = pageCacheStore,
        errorReporter = errorReporter,
        cachedVideoProvider = { siteId, videoId -> findCachedVideo(videoId, siteId) },
        coverResolver = coverResolver,
        versionResolver = versionResolver,
        siteRegistry = siteRegistry,
        followedActressDao = followedActressDao,
        actressMappingDao = actressMappingDao,
        actressResolver = actressResolver,
        actressOverrideRepository = actressOverrideRepository,
        crossSiteRateLimiter = crossSiteRateLimiter,
        onEvictLtxAvatar = onEvictLtxAvatar,
        peerVideoHintDao = peerVideoHintDao,
        peerDetailCoordinator = peerDetailCoordinator,
        actressPageLoader = actressPageLoader
    )

    private val playbackCache = PlaybackCache(persistFile = playbackCacheFile)

    val activeSiteId: StateFlow<String> = feedRepository.activeSiteId
    val feed: StateFlow<HomeFeed?> = feedRepository.feed
    val isRefreshing: StateFlow<Boolean> = feedRepository.isRefreshing
    val error: StateFlow<AppError?> = feedRepository.error
    val siteFeedStates: StateFlow<Map<String, SiteFeedState>> = feedRepository.siteStates
    val categoryPages: StateFlow<Map<String, CategoryPageState>> = categoryRepository.categoryPages
    val categoryPagesBySite: StateFlow<Map<String, Map<String, CategoryPageState>>> =
        categoryRepository.categoryPagesBySiteFlow
    val channelPages: StateFlow<Map<String, CategoryPageState>> = categoryRepository.channelPages
    val channelPagesBySite: StateFlow<Map<String, CategoryPageState>> =
        categoryRepository.channelPagesBySite
    val searchState: StateFlow<SearchState> = searchRepository.state

    init {
        scope.launch {
            playbackCache.warmUp()
            val cached = pageCacheStore.getForHydration()
            val feedCachedAt = feedRepository.hydrateWithLocalCovers(cached)
            categoryRepository.hydrateWithLocalCovers(cached)
            pageCacheStore.pruneToLimit()
            val cachedFeed = feedRepository.feed.value
            val stale = cachedFeed == null ||
                System.currentTimeMillis() - feedCachedAt > FeedRepository.FEED_STALE_MS
            if (stale) {
                feedRepository.refreshFeed(
                    reportFailureSnackbar = cachedFeed != null,
                    siteId = activeSiteId.value
                )
            }
        }
    }

    /** 切换当前激活站点，同步更新首页、分类列表与搜索仓状态 */
    fun switchActiveSite(siteId: String) {
        val targetSite = siteRegistry.normalizeSiteId(siteId)
        feedRepository.switchSite(targetSite)
        categoryRepository.switchSite(targetSite)
        searchRepository.switchSite(targetSite)
    }

    fun feedForSite(siteId: String): HomeFeed? =
        feedRepository.feedForSite(siteRegistry.normalizeSiteId(siteId))

    fun ltxBaseUrl(): String =
        if (siteRegistry.hasSite(LTXJAV_SITE_ID)) siteRegistry.siteConfig(LTXJAV_SITE_ID).baseUrl else ""

    fun refresh(force: Boolean = false, siteId: String = activeSiteId.value): Job? =
        feedRepository.refresh(force, siteId)

    fun ensureCategoryLoaded(category: String, siteId: String = activeSiteId.value) =
        categoryRepository.ensureCategoryLoaded(category, siteId)

    fun loadCategoryPage(
        category: String,
        page: Int,
        siteId: String = activeSiteId.value
    ): Job = categoryRepository.loadCategoryPage(category, page, siteId)

    fun ensureChannelLoaded(
        path: String,
        label: String,
        siteId: String = activeSiteId.value,
        forceRefresh: Boolean = false
    ) = categoryRepository.ensureChannelLoaded(path, label, siteId, forceRefresh)

    fun refreshChannelOnEntry(
        path: String,
        label: String,
        siteId: String = activeSiteId.value
    ): Job = categoryRepository.refreshChannelOnEntry(path, label, siteId)

    suspend fun upgradeChannelActressAvatar(
        siteId: String,
        path: String,
        avatarUrl123: String
    ) = categoryRepository.upgradeChannelActressAvatar(siteId, path, avatarUrl123)

    suspend fun upgradeChannelActressJapaneseName(
        siteId: String,
        path: String,
        japaneseName: String
    ) = categoryRepository.upgradeChannelActressJapaneseName(siteId, path, japaneseName)

    fun rawChannelActressProfile(siteId: String, path: String) =
        categoryRepository.rawChannelActressProfile(siteId, path)

    suspend fun reapplyChannelActressOverride(siteId: String, path: String) {
        categoryRepository.reapplyChannelActressOverride(siteId, path)
        feedRepository.reapplyTopIdolOverrides()
    }

    suspend fun reapplyAllActressOverridesAfterImport() {
        categoryRepository.reapplyAllLoadedActressOverrides()
        feedRepository.reapplyTopIdolOverrides()
    }

    fun loadChannelPage(
        path: String,
        label: String,
        page: Int,
        queryParams: Map<String, String> = emptyMap(),
        siteId: String = activeSiteId.value
    ): Job = categoryRepository.loadChannelPage(path, label, page, queryParams, siteId)

    fun search(
        keyword: String,
        page: Int = 1,
        siteId: String = searchState.value.siteId
    ) {
        searchRepository.search(keyword, page, siteId)
    }

    fun switchSearchSite(siteId: String, autoSearch: Boolean = true) {
        searchRepository.switchSite(siteRegistry.normalizeSiteId(siteId), autoSearch = autoSearch)
    }

    fun clearSearch() {
        searchRepository.clear()
    }

    suspend fun fetchSearchSuggestions(
        query: String,
        siteId: String = searchState.value.siteId
    ): List<com.av123.video.data.source.SearchSuggestion> =
        searchRepository.fetchSearchSuggestions(query, siteId)

    suspend fun fetchRelatedVideosBatch(
        siteId: String,
        remoteVideoId: String,
        offset: Int,
        count: Int,
        selfVideoId: String
    ): List<Video> = detailRepository.fetchRelatedVideosBatch(
        siteId = siteId,
        remoteVideoId = remoteVideoId,
        offset = offset,
        count = count,
        selfVideoId = selfVideoId
    )

    private fun findCachedVideo(videoId: String, siteId: String? = null): Video? =
        feedRepository.cachedVideo(videoId, siteId)
            ?: searchRepository.cachedVideo(videoId, siteId)
            ?: categoryRepository.cachedVideo(videoId, siteId)

    fun getCachedVideo(videoId: String, siteId: String? = null): Video? =
        findCachedVideo(videoId, siteId)

    fun getCachedPlayback(
        videoId: String,
        episodeIndex: Int = 0,
        siteId: String = DEFAULT_SITE_ID
    ): PlaybackSource? = playbackCache.get(videoId, episodeIndex, siteId)

    fun savePlayback(
        videoId: String,
        episodeIndex: Int,
        playback: PlaybackSource,
        siteId: String = DEFAULT_SITE_ID
    ) {
        playbackCache.put(videoId, episodeIndex, playback, siteId)
    }

    fun invalidatePlayback(
        videoId: String,
        episodeIndex: Int = 0,
        siteId: String = DEFAULT_SITE_ID
    ) {
        playbackCache.invalidate(videoId, episodeIndex, siteId)
    }

    fun rememberDetailPath(
        videoId: String,
        path: String,
        siteId: String = DEFAULT_SITE_ID
    ) {
        detailRepository.rememberDetailPath(videoId, path, siteId)
    }

    suspend fun resolveDirectPlayback(video: Video, episodeIndex: Int = 0): PlaybackSource? =
        detailRepository.resolveDirectPlayback(video, episodeIndex)

    suspend fun resolveDirectPlaybackOrThrow(video: Video, episodeIndex: Int = 0): PlaybackSource? =
        detailRepository.resolveDirectPlaybackOrThrow(video, episodeIndex)

    fun capabilitiesFor(siteId: String?): com.av123.video.data.source.SiteCapabilities =
        siteRegistry.capabilitiesFor(siteId)

    suspend fun getVideo(
        videoId: String,
        siteId: String = DEFAULT_SITE_ID
    ): DetailResult = detailRepository.getVideo(videoId, siteId)

    suspend fun refreshDetail(
        videoId: String,
        reportFailureSnackbar: Boolean = true,
        siteId: String = DEFAULT_SITE_ID
    ): DetailResult = detailRepository.refreshDetail(videoId, reportFailureSnackbar, siteId)

    suspend fun fetchLocaleTitle(video: Video, locale: String): Video? =
        detailRepository.fetchLocaleTitle(video, locale)

    suspend fun enrichCrossSite(video: Video, related: List<Video> = emptyList()): Video =
        detailRepository.enrichCrossSite(video, related)

    suspend fun enrichActressAvatars(
        video: Video,
        related: List<Video> = emptyList(),
        onProgress: suspend (Video) -> Unit = {}
    ): Video = detailRepository.enrichActressAvatars(video, related, onProgress)

    suspend fun enrichRelatedCovers(
        related: List<Video>,
        maxCount: Int = Int.MAX_VALUE,
        onProgress: suspend (List<Video>) -> Unit = {}
    ): List<Video> = detailRepository.enrichRelatedCovers(related, maxCount, onProgress)

    suspend fun saveDetailRelatedCache(video: Video, related: List<Video>) =
        detailRepository.saveDetailRelatedCache(video, related)

    suspend fun parseRelated(
        html: String,
        baseUrlHint: String,
        currentVideoId: String,
        siteId: String = DEFAULT_SITE_ID
    ): List<Video> = detailRepository.parseRelated(html, baseUrlHint, currentVideoId, siteId)
}
