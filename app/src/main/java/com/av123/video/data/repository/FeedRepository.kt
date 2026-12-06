package com.av123.video.data.repository

import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.db.AppJson
import com.av123.video.data.db.PageCacheEntity
import com.av123.video.data.diagnostics.DiagnosticsMetrics
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import com.av123.video.data.net.AppError
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.VideoSite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** 首页聚合数据职责：多站点 feed 状态、下拉刷新、跨站封面增强与整屏错误；VideoRepository 只做兼容转发。 */
class FeedRepository(
    private val siteProvider: (siteId: String) -> VideoSite,
    private val scope: CoroutineScope,
    private val errorReporter: ErrorReporter,
    private val pageCacheStore: PageCacheStore,
    private val coverResolver: CrossSiteCoverResolver? = null,
    initialSiteId: String = DEFAULT_SITE_ID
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

    private val feedsBySite = ConcurrentHashMap<String, HomeFeed>()
    private val cachedAtBySite = ConcurrentHashMap<String, Long>()
    private val refreshJobs = ConcurrentHashMap<String, Job>()
    private val coverJobs = ConcurrentHashMap<String, Job>()
    private val refreshingSites = ConcurrentHashMap<String, Boolean>()
    private val errorsBySite = ConcurrentHashMap<String, AppError?>()

    /** 从冷启动缓存条目恢复各站首页 feed，返回当前激活站点缓存落盘时间（无缓存返回 0） */
    fun hydrate(entries: List<PageCacheEntity>): Long {
        entries.forEach { entity ->
            if (!PageCacheStore.isFeedKey(entity.cacheKey)) return@forEach
            val decoded = runCatching {
                AppJson.decodeFromString(HomeFeed.serializer(), entity.payloadJson)
            }.getOrNull() ?: return@forEach
            val resolvedSiteId = decoded.siteId.ifBlank { DEFAULT_SITE_ID }
            val normalizedFeed = if (decoded.siteId.isBlank()) decoded.copy(siteId = resolvedSiteId) else decoded
            feedsBySite[resolvedSiteId] = normalizedFeed
            cachedAtBySite[resolvedSiteId] = entity.cachedAt
        }
        val current = _activeSiteId.value
        feedsBySite[current]?.let { currentFeed ->
            _feed.value = currentFeed
            if (currentFeed.siteId == LTXJAV_SITE_ID &&
                currentFeed.extraSections.any { sec -> sec.videos.any { !it.isCoverResolvedFromPeer } }
            ) {
                scheduleCoverEnrichmentIfNeeded(currentFeed)
            }
        }
        return cachedAtBySite[current] ?: 0L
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
            return refresh(force = false, siteId = targetSite)
        }
        _isRefreshing.value = refreshingSites[targetSite] == true
        if (cached.siteId == LTXJAV_SITE_ID &&
            cached.extraSections.any { sec -> sec.videos.any { !it.isCoverResolvedFromPeer } } &&
            coverJobs[targetSite]?.isActive != true
        ) {
            scheduleCoverEnrichmentIfNeeded(cached)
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

        runCatchingCancellable { siteProvider(targetSite).fetchHomeFeed() }
            .onSuccess { rawFeed ->
                val baseFeed = if (rawFeed.siteId.isBlank()) rawFeed.copy(siteId = targetSite) else rawFeed
                val resolver = coverResolver
                val feed = if (resolver != null &&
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
                feedsBySite[targetSite] = feed
                cachedAtBySite[targetSite] = System.currentTimeMillis()
                if (_activeSiteId.value == targetSite) {
                    _feed.value = feed
                }
                pageCacheStore.putFeed(feed)
                scheduleCoverEnrichmentIfNeeded(feed)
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
                pageCacheStore.putFeed(currentFeed)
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
    }
}
