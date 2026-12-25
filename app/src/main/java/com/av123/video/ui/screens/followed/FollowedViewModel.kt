package com.av123.video.ui.screens.followed

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.av123.video.data.crosssite.ActressPageLoader
import com.av123.video.data.crosssite.CrossSiteActressResolver
import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressOverrideDao
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.net.HttpStatusException
import com.av123.video.data.prefs.DEFAULT_FOLLOWED_SITE_PREFERENCE
import com.av123.video.data.prefs.FollowedSitePreference
import com.av123.video.data.repository.FollowGroupEditResult
import com.av123.video.data.repository.FollowedActress
import com.av123.video.data.repository.FollowedActressFeed
import com.av123.video.data.repository.FollowedActressGroup
import com.av123.video.data.repository.FollowedActressGroupItem
import com.av123.video.data.repository.FollowedActressMergeService
import com.av123.video.data.repository.FollowedActressRepository
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoDataSource
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.isPreferred123ActressAvatarUrl
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** “我的关注”二级页面筛选范围：全部 / 未分组 / 指定分组 */
sealed interface FollowedFilter {
    data object All : FollowedFilter
    data object Ungrouped : FollowedFilter
    data class Group(val groupId: Long) : FollowedFilter
}

/** 生成持久化的筛选视图偏好键（"all" / "ungrouped" / "group:<id>"） */
fun followedFilterViewKey(filter: FollowedFilter): String = when (filter) {
    FollowedFilter.All -> "all"
    FollowedFilter.Ungrouped -> "ungrouped"
    is FollowedFilter.Group -> "group:${filter.groupId}"
}

/** 单个关注演员“新片”分区状态：拉取或读取其个人页视频并支持分页 */
@Immutable
data class ActressFeedState(
    val videos: List<Video> = emptyList(),
    val loading: Boolean = false,
    val error: Boolean = false,
    val currentPage: Int = 1,
    val hasMore: Boolean = false,
    val loadingMore: Boolean = false,
    val loadMoreError: Boolean = false,
    val page1FetchedLive: Boolean = false
)

/**
 * “我的关注”页 ViewModel：
 * - 关注列表、分组与作品缓存均来自本地 Room；
 * - 演员日文名优先零网络读取 `followed_actresses`、`actress_overrides` 与 `actress_mappings` 本地缓存；
 * - 支持按视图独立持久化「优先显示站源」，手动更新发现新片时置顶并标红点，点击进入详情后自动消除。
 */
class FollowedViewModel(
    private val followedActressRepository: FollowedActressRepository,
    private val siteRegistry: SiteRegistry,
    private val preferredSiteId: String = DEFAULT_SITE_ID,
    private val coverResolver: CrossSiteCoverResolver? = null,
    injectedScope: CoroutineScope? = null,
    private val crossSiteActressResolver: CrossSiteActressResolver? = null,
    private val actressOverrideDao: ActressOverrideDao? = null,
    private val actressMappingDao: ActressMappingDao? = null,
    private val sitePreferencesFlow: StateFlow<Map<String, FollowedSitePreference>> = MutableStateFlow(emptyMap()),
    private val onSaveSitePreference: (viewKey: String, FollowedSitePreference) -> Unit = { _, _ -> },
    private val activeSiteIdFlow: StateFlow<String>? = null,
    private val followedActressMergeService: FollowedActressMergeService? = null,
    private val actressPageLoader: ActressPageLoader? = null
) : ViewModel() {

    private val vmScope: CoroutineScope = injectedScope ?: viewModelScope

    // 生产环境默认切到 Default 后台线程计算；单测传入 injectedScope 时复用其调度器以保持时序确定
    private val computeDispatcher: CoroutineDispatcher =
        (injectedScope?.coroutineContext?.get(ContinuationInterceptor) as? CoroutineDispatcher)
            ?: Dispatchers.Default

    constructor(
        followedActressRepository: FollowedActressRepository,
        dataSource: VideoDataSource
    ) : this(
        followedActressRepository = followedActressRepository,
        siteRegistry = SiteRegistry(
            bundleProvider = { SiteConfigBundle() },
            customSiteFactory = { dataSource }
        ),
        preferredSiteId = dataSource.siteId,
        coverResolver = null
    )

    private val enrichedActressesFlow = combine(
        followedActressRepository.actresses,
        actressOverrideDao?.observeAll() ?: flowOf(emptyList()),
        actressMappingDao?.observeAll() ?: flowOf(emptyList())
    ) { list, overrides, mappings ->
        enrichFollowedActressesFromLocalCache(
            list = list,
            overrides = overrides,
            mappings = mappings,
            ltxBaseUrl = ltxBaseUrl()
        )
    }.flowOn(computeDispatcher)

    private val enrichedCachedFeedsFlow = combine(
        followedActressRepository.feeds,
        coverResolver?.mappingRevision ?: flowOf(0L)
    ) { cachedFeeds, _ ->
        buildMap<String, FollowedActressFeed> {
            cachedFeeds.forEach { entry ->
                val upgradedVideos = coverResolver?.let { resolver ->
                    runCatchingCancellable { resolver.applyCachedCovers(entry.videos) }.getOrNull()
                } ?: entry.videos
                val resolvedEntry = if (upgradedVideos == entry.videos) {
                    entry
                } else {
                    entry.copy(videos = upgradedVideos)
                }
                put(feedCompositeKey(entry.actressPath, entry.siteId), resolvedEntry)
            }
        }
    }.flowOn(computeDispatcher)

    val actresses: StateFlow<List<FollowedActress>> =
        enrichedActressesFlow.stateIn(
            scope = vmScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList()
        )

    val groups: StateFlow<List<FollowedActressGroup>> =
        followedActressRepository.groups.stateIn(
            scope = vmScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList()
        )

    val groupItems: StateFlow<List<FollowedActressGroupItem>> =
        followedActressRepository.groupItems.stateIn(
            scope = vmScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList()
        )

    val memberships: StateFlow<Map<String, Set<Long>>> =
        groupItems.map { items ->
            items.groupBy { it.actressPath }.mapValues { (_, list) ->
                list.map { it.groupId }.toSet()
            }
        }.stateIn(
            scope = vmScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyMap()
        )

    val viewSitePreferences: StateFlow<Map<String, FollowedSitePreference>> = sitePreferencesFlow

    private val _currentFilter = MutableStateFlow<FollowedFilter>(FollowedFilter.All)
    private val _feedsByKey = MutableStateFlow<Map<String, ActressFeedState>>(emptyMap())
    private val _feeds = MutableStateFlow<Map<String, ActressFeedState>>(emptyMap())
    val feeds: StateFlow<Map<String, ActressFeedState>> = _feeds.asStateFlow()

    /** 本次会话手动刷新识别出的新增视频（key = actressPath|siteId） */
    private val _newVideosByKey = MutableStateFlow<Map<String, List<Video>>>(emptyMap())
    private val _newVideosByPath = MutableStateFlow<Map<String, List<Video>>>(emptyMap())
    val newVideosByPath: StateFlow<Map<String, List<Video>>> = _newVideosByPath.asStateFlow()

    /** 最近一次手动批量刷新检测到新片时递增 */
    private val _refreshNewFoundTick = MutableStateFlow(0L)
    val refreshNewFoundTick: StateFlow<Long> = _refreshNewFoundTick.asStateFlow()

    /**
     * 「全部关注」卡片的展开态：默认收起（3 行），展开/收起状态不随离开页面重置。
     * 状态放在 ViewModel（绑定 FOLLOWED 的 NavBackStackEntry）而非 rememberSaveable，
     * 这样 push 频道页/演员页再返回时实例存活，天然满足"不重置"。
     */
    private val _allActressesExpanded = MutableStateFlow(false)
    val allActressesExpanded: StateFlow<Boolean> = _allActressesExpanded.asStateFlow()

    private val _isPullRefreshing = MutableStateFlow(false)
    val isPullRefreshing: StateFlow<Boolean> = _isPullRefreshing.asStateFlow()

    private val _refreshFinishTick = MutableStateFlow(0L)
    val refreshFinishTick: StateFlow<Long> = _refreshFinishTick.asStateFlow()

    /** 已经完成过首次补拉（或已存在本地缓存）的 `(actressPath|siteId)`，避免进入页面重复请求 */
    private val initialSyncHandled = mutableSetOf<String>()
    private val avatarUpgradeAttempted = mutableSetOf<String>()
    private val activeFetchJobs = mutableMapOf<String, Job>()
    private val loadMoreJobs = mutableMapOf<String, Job>()
    private val fetchLock = Semaphore(MAX_CONCURRENCY)
    private val coverEnrichJobs = mutableMapOf<String, Job>()
    private var pullRefreshJob: Job? = null

    init {
        vmScope.launch {
            combine(
                actresses,
                enrichedCachedFeedsFlow,
                _currentFilter,
                sitePreferencesFlow,
                activeSiteIdFlow ?: flowOf(preferredSiteId)
            ) { list, cachedByCompositeKey, activeFilter, prefs, activeSiteId ->
                Combined(
                    list = list,
                    cachedFeeds = cachedByCompositeKey,
                    activeFilter = activeFilter,
                    prefs = prefs,
                    activeSiteId = activeSiteId
                )
            }.collect { (list, cachedByCompositeKey, activeFilter, prefs, activeSiteId) ->
                val currentPaths = list.mapTo(HashSet()) { it.path }
                initialSyncHandled.removeAll { key -> key.substringBefore('|') !in currentPaths }
                avatarUpgradeAttempted.removeAll { key -> key.substringBefore('|') !in currentPaths }
                val prunedNewByKey = _newVideosByKey.updateAndGet { prev ->
                    prev.filterKeys { key -> key.substringBefore('|') in currentPaths }
                }

                // 若某演员在本地还没有目标站点的缓存条目，则在展示层兜底复用已缓存的最新站源数据
                val fallbackCachedByPath = withContext(computeDispatcher) {
                    cachedByCompositeKey.values
                        .groupBy { it.actressPath }
                        .mapValues { (_, entries) -> entries.maxByOrNull { it.updatedAt } }
                }

                val nextFeedsByKey = _feedsByKey.updateAndGet { prev ->
                    buildMap {
                        prev.forEach { (key, state) ->
                            val actressPath = key.substringBefore('|')
                            if (actressPath in currentPaths) {
                                put(key, state)
                            }
                        }
                        cachedByCompositeKey.forEach { (key, cached) ->
                            val existing = prev[key]
                            if (existing?.loading != true &&
                                existing?.page1FetchedLive != true &&
                                (existing?.currentPage ?: 1) <= 1 &&
                                (existing == null || existing.videos.isEmpty())
                            ) {
                                put(
                                    key,
                                    ActressFeedState(
                                        videos = cached.videos,
                                        loading = false,
                                        error = false,
                                        hasMore = cached.videos.isNotEmpty()
                                    )
                                )
                            }
                        }
                    }
                }

                _newVideosByPath.value = buildMap {
                    list.forEach { actress ->
                        if (!actress.hasUnreadUpdate) return@forEach
                        val (targetSite, _) = resolvePreferredSiteAndPath(
                            actress,
                            activeFilter,
                            prefs,
                            activeSiteId
                        )
                        val key = feedCompositeKey(actress.path, targetSite)
                        val exact = prunedNewByKey[key]
                        if (!exact.isNullOrEmpty()) {
                            put(actress.path, exact)
                        }
                    }
                }

                _feeds.value = buildMap {
                    list.forEach { actress ->
                        val (targetSite, _) = resolvePreferredSiteAndPath(
                            actress,
                            activeFilter,
                            prefs,
                            activeSiteId
                        )
                        val key = feedCompositeKey(actress.path, targetSite)
                        val exact = nextFeedsByKey[key]
                        if (exact != null) {
                            put(actress.path, exact)
                        } else {
                            fallbackCachedByPath[actress.path]?.let { fallback ->
                                put(
                                    actress.path,
                                    ActressFeedState(
                                        videos = fallback.videos,
                                        loading = false,
                                        error = false,
                                        hasMore = fallback.videos.isNotEmpty()
                                    )
                                )
                            }
                        }
                    }
                }

                list.forEach { actress ->
                    val (targetSite, _) = resolvePreferredSiteAndPath(
                        actress,
                        activeFilter,
                        prefs,
                        activeSiteId
                    )
                    val feedKey = feedCompositeKey(actress.path, targetSite)
                    if (initialSyncHandled.add(feedKey)) {
                        val hasSiteCache = cachedByCompositeKey.containsKey(feedKey)
                        if (!hasSiteCache) {
                            loadActress(actress, filter = activeFilter, isManualRefresh = false)
                        }
                    }
                    scheduleAvatarUpgradeIfNeeded(actress)
                }
            }
        }
    }

    private data class Combined<A, B, C, D, E>(
        val list: A,
        val cachedFeeds: B,
        val activeFilter: C,
        val prefs: D,
        val activeSiteId: E
    )

    private fun ltxBaseUrl(): String =
        if (siteRegistry.hasSite(LTXJAV_SITE_ID)) siteRegistry.siteConfig(LTXJAV_SITE_ID).baseUrl else ""

    fun setActiveFilter(filter: FollowedFilter) {
        _currentFilter.value = filter
    }

    /** 展开/收起「全部关注」卡片，状态随 ViewModel 存活 */
    fun setAllActressesExpanded(expanded: Boolean) {
        _allActressesExpanded.value = expanded
    }

    /** 按拖拽后的完整顺序持久化分组显示位次 */
    fun reorderGroups(orderedGroupIds: List<Long>) {
        vmScope.launch {
            followedActressRepository.reorderGroups(orderedGroupIds)
        }
    }

    fun sitePreferenceFor(filter: FollowedFilter): FollowedSitePreference =
        sitePreferencesFlow.value[followedFilterViewKey(filter)] ?: DEFAULT_FOLLOWED_SITE_PREFERENCE

    fun setSitePreference(filter: FollowedFilter, preference: FollowedSitePreference) {
        onSaveSitePreference(followedFilterViewKey(filter), preference)
    }

    /** 按筛选范围过滤并排序关注创作者：全部、未分组与分组统一按最近更新/关注时间倒序排列（消红点不退回） */
    fun filterActresses(
        filter: FollowedFilter,
        list: List<FollowedActress> = actresses.value,
        memberMap: Map<String, Set<Long>> = memberships.value
    ): List<FollowedActress> {
        val filtered = when (filter) {
            FollowedFilter.All -> list
            FollowedFilter.Ungrouped -> list.filter { memberMap[it.path].isNullOrEmpty() }
            is FollowedFilter.Group -> list.filter { filter.groupId in memberMap[it.path].orEmpty() }
        }
        return filtered.sortedWith(
            compareByDescending<FollowedActress> { maxOf(it.lastUpdatedAt, it.followedAt) }
                .thenByDescending { it.followedAt }
                .thenBy { it.path }
        )
    }

    /** 手动刷新：默认刷新全部，可传入当前分组或单个创作者做局部刷新，对比新片后持久化标记红点与更新时间 */
    fun refresh(
        targets: List<FollowedActress> = actresses.value,
        filter: FollowedFilter = _currentFilter.value,
        notifyNewFound: Boolean = targets.size > 1
    ) {
        if (targets.isEmpty()) return
        pullRefreshJob?.cancel()
        _isPullRefreshing.value = true
        val startMs = System.currentTimeMillis()
        val foundNewFlag = java.util.concurrent.atomic.AtomicBoolean(false)
        val jobs = targets.map { actress ->
            val (targetSite, _) = preferredSiteAndPath(actress, filter)
            val feedKey = feedCompositeKey(actress.path, targetSite)
            initialSyncHandled.add(feedKey)
            coverEnrichJobs.remove(feedKey)?.cancel()
            loadActress(
                actress = actress,
                filter = filter,
                isManualRefresh = true,
                refreshTimestampMs = startMs,
                onNewVideosFound = { foundNewFlag.set(true) }
            )
        }
        pullRefreshJob = vmScope.launch {
            jobs.forEach { it.join() }
            val elapsed = System.currentTimeMillis() - startMs
            if (elapsed < MIN_REFRESH_INDICATOR_MS) {
                delay(MIN_REFRESH_INDICATOR_MS - elapsed)
            }
            _isPullRefreshing.value = false
            _refreshFinishTick.value += 1L
            if (notifyNewFound && foundNewFlag.get()) {
                _refreshNewFoundTick.value += 1L
            }
        }
    }

    /** 加载指定创作者下一页视频（仅追加到内存状态，不覆盖 Room 第 1 页快照） */
    fun loadMore(actress: FollowedActress, filter: FollowedFilter = _currentFilter.value) {
        val (targetSiteId, targetPath) = preferredSiteAndPath(actress, filter)
        val feedKey = feedCompositeKey(actress.path, targetSiteId)
        val current = _feedsByKey.value[feedKey] ?: _feeds.value[actress.path] ?: return
        if (current.loading || current.loadingMore || !current.hasMore) return
        val nextPage = current.currentPage + 1
        loadMoreJobs.remove(feedKey)?.cancel()
        updateFeedState(actress.path, targetSiteId) { existing ->
            (existing ?: current).copy(loadingMore = true, loadMoreError = false)
        }
        loadMoreJobs[feedKey] = vmScope.launch {
            val site = siteRegistry.siteFor(targetSiteId)
            val paths = actress.pathsForSite(targetSiteId).ifEmpty { listOf(targetPath) }
            val result = aggregateSiteFeeds(paths, targetPath) { path ->
                fetchLock.withPermit {
                    runCatchingCancellable {
                        site.fetchByPath(path, actress.name, page = nextPage)
                    }
                }.fold(
                    onSuccess = { page ->
                        AliasPathFetchOutcome.Success(
                            videos = page.videos,
                            finalRelativePath = page.finalRelativePath,
                            pagination = page.pagination
                        )
                    },
                    onFailure = { error ->
                        val status = error as? HttpStatusException
                        if (status != null && (status.code == 404 || status.code == 410)) {
                            AliasPathFetchOutcome.NotFound
                        } else {
                            AliasPathFetchOutcome.TransientError
                        }
                    }
                )
            }
            if (!result.succeeded) {
                updateFeedState(actress.path, targetSiteId) { existing ->
                    existing?.copy(loadingMore = false, loadMoreError = true)
                }
                return@launch
            }
            val rawVideos = result.videos
            val resolver = coverResolver
            val preResolvedVideos = if (resolver == null || rawVideos.isEmpty()) {
                rawVideos
            } else {
                if (targetSiteId == DEFAULT_SITE_ID) {
                    runCatchingCancellable { resolver.cacheKnown123AvCovers(rawVideos) }
                }
                runCatchingCancellable { resolver.applyCachedCovers(rawVideos) }.getOrDefault(rawVideos)
            }
            var addedCount = 0
            updateFeedState(actress.path, targetSiteId) { existing ->
                val base = existing ?: current
                val merged = mergeUniqueVideos(base.videos, preResolvedVideos)
                addedCount = merged.size - base.videos.size
                val nextHasMore = addedCount > 0 && if (result.hasAnyPagination) {
                    result.hasMore
                } else {
                    preResolvedVideos.isNotEmpty()
                }
                base.copy(
                    videos = merged,
                    currentPage = nextPage,
                    hasMore = nextHasMore,
                    loadingMore = false,
                    loadMoreError = false
                )
            }
            if (resolver != null && preResolvedVideos.isNotEmpty() && addedCount > 0) {
                vmScope.launch {
                    val enriched = runCatchingCancellable {
                        resolver.resolveCoverBatchProgressive(
                            videos = preResolvedVideos,
                            maxCount = COVER_ENRICH_CAP,
                            allowSearchFallback = true
                        ) { partial ->
                            mergeEnrichedCoversIntoState(actress.path, targetSiteId, partial)
                        }
                    }.getOrNull()
                    if (enriched != null && enriched != preResolvedVideos) {
                        mergeEnrichedCoversIntoState(actress.path, targetSiteId, enriched)
                    }
                }
            }
        }
    }

    /** 按筛选条件刷新指定分组 */
    fun refreshFilter(filter: FollowedFilter) {
        refresh(filterActresses(filter), filter = filter)
    }

    /** 单个分区失败重试 */
    fun retry(path: String, filter: FollowedFilter = _currentFilter.value) {
        actresses.value.firstOrNull { it.path == path }?.let {
            loadActress(it, filter = filter, isManualRefresh = false)
        }
    }

    /** 合并/别名变更后清理同步标记并局部刷新该创作者，避免本地缓存命中跳过刷新 */
    fun onActressMerged(primaryPath: String) {
        val path = primaryPath.trim()
        if (path.isBlank()) return
        initialSyncHandled.removeAll { it.startsWith("$path|") }
        refreshActressByPath(path)
    }

    /** 局部刷新指定创作者（忽略本地缓存命中） */
    fun refreshActressByPath(actressPath: String) {
        val path = actressPath.trim()
        val actress = actresses.value.firstOrNull { it.path == path }
            ?: followedActressRepository.actresses.value.firstOrNull { it.path == path }
            ?: return
        val (targetSite, _) = preferredSiteAndPath(actress, _currentFilter.value)
        val feedKey = feedCompositeKey(actress.path, targetSite)
        initialSyncHandled.add(feedKey)
        coverEnrichJobs.remove(feedKey)?.cancel()
        loadActress(actress, filter = _currentFilter.value, isManualRefresh = false)
    }

    /** 点击进入演员详情页或切换选中该演员后消除小红点，不改变当前排序位置 */
    fun clearUnreadUpdate(actress: FollowedActress) {
        clearNewVideosCache(setOf(actress.path))
        if (!actress.hasUnreadUpdate) return
        vmScope.launch {
            followedActressRepository.clearUnreadUpdate(
                path = actress.path,
                japaneseName = actress.japaneseName,
                name = actress.name
            )
        }
    }

    /** 批量清除指定范围内所有未读更新红点（用于「全部更新」页的「清除更新」） */
    fun clearAllUnreadUpdates(targets: List<FollowedActress>) {
        val unreadTargets = targets.filter { it.hasUnreadUpdate }
        clearNewVideosCache(targets.mapTo(HashSet()) { it.path })
        if (unreadTargets.isEmpty()) return
        vmScope.launch {
            followedActressRepository.clearUnreadUpdates(unreadTargets)
        }
    }

    private fun clearNewVideosCache(paths: Set<String>) {
        if (paths.isEmpty()) return
        _newVideosByKey.update { map -> map.filterKeys { it.substringBefore('|') !in paths } }
        _newVideosByPath.update { map -> map.filterKeys { it !in paths } }
    }

    fun unfollow(path: String, japaneseName: String = "") {
        activeFetchJobs.entries.filter { it.key.startsWith("$path|") }.forEach {
            it.value.cancel()
            activeFetchJobs.remove(it.key)
        }
        loadMoreJobs.entries.filter { it.key.startsWith("$path|") }.forEach {
            it.value.cancel()
            loadMoreJobs.remove(it.key)
        }
        coverEnrichJobs.entries.filter { it.key.startsWith("$path|") }.forEach {
            it.value.cancel()
            coverEnrichJobs.remove(it.key)
        }
        initialSyncHandled.removeAll { it.startsWith("$path|") }
        avatarUpgradeAttempted.removeAll { it.substringBefore('|') == path }
        clearNewVideosCache(setOf(path))
        _feedsByKey.update { map -> map.filterKeys { !it.startsWith("$path|") } }
        _feeds.update { it - path }
        vmScope.launch {
            followedActressRepository.unfollow(path, japaneseName)
        }
    }

    /** 撤销取消关注，恢复记录 */
    fun follow(actress: FollowedActress) {
        vmScope.launch {
            followedActressRepository.follow(actress)
        }
    }

    fun followWithGroups(actress: FollowedActress, targetGroupIds: Set<Long>) {
        vmScope.launch {
            followedActressRepository.followWithGroups(actress, targetGroupIds)
        }
    }

    suspend fun createGroup(rawName: String): FollowGroupEditResult {
        val result = followedActressRepository.createGroup(rawName)
        if (result is FollowGroupEditResult.Success) {
            onSaveSitePreference(
                followedFilterViewKey(FollowedFilter.Group(result.group.id)),
                DEFAULT_FOLLOWED_SITE_PREFERENCE
            )
        }
        return result
    }

    suspend fun renameGroup(groupId: Long, rawName: String): FollowGroupEditResult =
        followedActressRepository.renameGroup(groupId, rawName)

    fun deleteGroup(groupId: Long) {
        onSaveSitePreference(
            followedFilterViewKey(FollowedFilter.Group(groupId)),
            DEFAULT_FOLLOWED_SITE_PREFERENCE
        )
        vmScope.launch {
            followedActressRepository.deleteGroup(groupId)
        }
    }

    fun replaceActressGroups(actressPath: String, targetGroupIds: Set<Long>, japaneseName: String = "") {
        vmScope.launch {
            followedActressRepository.replaceActressGroups(actressPath, targetGroupIds, japaneseName)
        }
    }

    fun preferredSiteAndPath(
        actress: FollowedActress,
        filter: FollowedFilter? = null
    ): Pair<String, String> = resolvePreferredSiteAndPath(
        actress = actress,
        filter = filter,
        prefs = sitePreferencesFlow.value,
        activeSiteId = currentSiteId()
    )

    private fun currentSiteId(): String =
        (activeSiteIdFlow?.value ?: preferredSiteId).trim().ifBlank { DEFAULT_SITE_ID }

    private fun resolvePreferredSiteAndPath(
        actress: FollowedActress,
        filter: FollowedFilter?,
        prefs: Map<String, FollowedSitePreference>,
        activeSiteId: String
    ): Pair<String, String> {
        val pref = filter?.let { prefs[followedFilterViewKey(it)] } ?: DEFAULT_FOLLOWED_SITE_PREFERENCE
        val desiredSiteId = when (pref) {
            FollowedSitePreference.FOLLOW_CURRENT -> activeSiteId.trim().ifBlank { DEFAULT_SITE_ID }
            FollowedSitePreference.PREFER_123 -> DEFAULT_SITE_ID
            FollowedSitePreference.PREFER_LTX -> LTXJAV_SITE_ID
        }
        val altPath = actress.pathForSite(desiredSiteId)
        return if (!altPath.isNullOrBlank() && siteRegistry.hasSite(desiredSiteId)) {
            desiredSiteId to altPath
        } else {
            val fallbackSite = actress.primarySiteId.ifBlank { DEFAULT_SITE_ID }
            val fallbackPath = actress.pathForSite(fallbackSite) ?: actress.path
            fallbackSite to fallbackPath
        }
    }

    private fun scheduleAvatarUpgradeIfNeeded(actress: FollowedActress) {
        val resolver = crossSiteActressResolver ?: return
        val ltxBaseUrl = resolver.ltxBaseUrl()
        if (isPreferred123ActressAvatarUrl(actress.avatarUrl, ltxBaseUrl)) return
        val attemptKey = "${actress.path}|${actress.japaneseName}"
        if (!avatarUpgradeAttempted.add(attemptKey)) return

        vmScope.launch {
            val local123 = resolver.findCached123Avatar(
                sitePath = actress.path,
                name = actress.name,
                japaneseName = actress.japaneseName
            )
            if (isPreferred123ActressAvatarUrl(local123, ltxBaseUrl)) {
                followedActressRepository.upgradeAvatarTo123(
                    path = actress.path,
                    japaneseName = actress.japaneseName,
                    avatarUrl123 = local123,
                    name = actress.name
                )
                return@launch
            }

            val ltxPath = actress.pathForSite(LTXJAV_SITE_ID) ?: actress.path
            if (resolver.hasActiveNegativeMapping(ltxPath, actress.japaneseName, actress.name)) return@launch
            val existingMapping = resolver.findCachedMapping(ltxPath, actress.japaneseName, actress.name)
            var resolvedName = existingMapping?.displayName?.ifBlank { actress.name } ?: actress.name
            var jaName = actress.japaneseName.ifBlank {
                existingMapping?.japaneseDisplayName.orEmpty()
            }
            if ((jaName.isBlank() || !hasJapaneseScript(jaName)) &&
                existingMapping?.site123avPath.isNullOrBlank() &&
                siteRegistry.hasSite(LTXJAV_SITE_ID)
            ) {
                val fetchedProfile = runCatchingCancellable {
                    val loader = actressPageLoader
                    if (loader != null) {
                        loader.load(
                            siteId = LTXJAV_SITE_ID,
                            path = ltxPath,
                            label = actress.name,
                            name = actress.name
                        )
                    } else {
                        siteRegistry.siteFor(LTXJAV_SITE_ID).fetchByPath(ltxPath, actress.name, page = 1)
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
                    sourcePath = ltxPath,
                    actressName = resolvedName,
                    japaneseName = jaName,
                    sourceAvatarUrl = actress.avatarUrl
                )
            }.getOrNull()
            if (match != null) {
                followedActressRepository.linkSitePath(
                    path = actress.path,
                    japaneseName = actress.japaneseName,
                    targetSiteId = match.siteId,
                    targetPath = match.path,
                    targetJapaneseName = match.japaneseName,
                    name = resolvedName
                )
            }
            val avatar123 = match?.avatarUrl.orEmpty()
            if (isPreferred123ActressAvatarUrl(avatar123, ltxBaseUrl)) {
                followedActressRepository.upgradeAvatarTo123(
                    path = actress.path,
                    japaneseName = jaName.ifBlank { match?.japaneseName.orEmpty() },
                    avatarUrl123 = avatar123,
                    name = resolvedName
                )
            }
        }
    }

    private fun loadActress(
        actress: FollowedActress,
        filter: FollowedFilter = _currentFilter.value,
        isManualRefresh: Boolean = false,
        refreshTimestampMs: Long = System.currentTimeMillis(),
        onNewVideosFound: (() -> Unit)? = null
    ): Job {
        val (targetSiteId, targetPath) = preferredSiteAndPath(actress, filter)
        val feedKey = feedCompositeKey(actress.path, targetSiteId)
        activeFetchJobs.remove(feedKey)?.cancel()
        loadMoreJobs.remove(feedKey)?.cancel()
        coverEnrichJobs.remove(feedKey)?.cancel()
        updateFeedState(actress.path, targetSiteId) { existing ->
            (existing ?: ActressFeedState()).copy(loading = true, error = false, loadMoreError = false)
        }
        val job = vmScope.launch {
            val previousSnapshot = if (isManualRefresh) {
                runCatchingCancellable {
                    followedActressRepository.getFeed(actress.path, targetSiteId)
                }.getOrNull()
            } else {
                null
            }
            val site = siteRegistry.siteFor(targetSiteId)
            val paths = actress.pathsForSite(targetSiteId).ifEmpty { listOf(targetPath) }
            // permit 下沉到单路径请求，避免多别名创作者嵌套持锁死锁
            val result = aggregateSiteFeeds(paths, targetPath) { path ->
                fetchLock.withPermit {
                    runCatchingCancellable {
                        site.fetchByPath(path, actress.name, page = 1)
                    }
                }.fold(
                    onSuccess = { page ->
                        AliasPathFetchOutcome.Success(
                            videos = page.videos,
                            finalRelativePath = page.finalRelativePath,
                            pagination = page.pagination
                        )
                    },
                    onFailure = { error ->
                        val status = error as? HttpStatusException
                        if (status != null && (status.code == 404 || status.code == 410)) {
                            AliasPathFetchOutcome.NotFound
                        } else {
                            AliasPathFetchOutcome.TransientError
                        }
                    }
                )
            }
            val preResolvedVideos = if (!result.succeeded) {
                null
            } else {
                val rawVideos = result.videos
                val resolver = coverResolver
                if (resolver == null || rawVideos.isEmpty()) {
                    rawVideos
                } else {
                    if (targetSiteId == DEFAULT_SITE_ID) {
                        runCatchingCancellable { resolver.cacheKnown123AvCovers(rawVideos) }
                    }
                    runCatchingCancellable { resolver.applyCachedCovers(rawVideos) }.getOrDefault(rawVideos)
                }
            }
            updateFeedState(actress.path, targetSiteId) { previous ->
                if (result.succeeded) {
                    ActressFeedState(
                        videos = preResolvedVideos.orEmpty(),
                        loading = false,
                        error = false,
                        currentPage = 1,
                        hasMore = result.hasMore,
                        loadingMore = false,
                        loadMoreError = false,
                        page1FetchedLive = true
                    )
                } else {
                    // 保留已加载内容（手动刷新失败时不清空）
                    (previous ?: ActressFeedState()).copy(
                        loading = false,
                        error = previous?.videos.isNullOrEmpty()
                    )
                }
            }
            if (result.succeeded) {
                val fetchedVideos = preResolvedVideos.orEmpty()
                if (isManualRefresh && previousSnapshot != null) {
                    val addedVideos = extractNewVideos(previousSnapshot.videos, fetchedVideos)
                    if (addedVideos.isNotEmpty()) {
                        runCatchingCancellable {
                            followedActressRepository.markUnreadUpdate(
                                path = actress.path,
                                hasUpdate = true,
                                japaneseName = actress.japaneseName,
                                name = actress.name,
                                updatedAtMs = refreshTimestampMs
                            )
                        }
                        _newVideosByKey.update { it + (feedKey to addedVideos) }
                        if (preferredSiteAndPath(actress, _currentFilter.value).first == targetSiteId) {
                            _newVideosByPath.update { it + (actress.path to addedVideos) }
                        }
                        onNewVideosFound?.invoke()
                    }
                }
                runCatchingCancellable {
                    followedActressRepository.saveFeed(
                        actressPath = actress.path,
                        siteId = targetSiteId,
                        videos = fetchedVideos
                    )
                }
            }
            applyFeedSelfHealIfNeeded(actress, targetSiteId, feedKey, paths.size, result)
            val resolver = coverResolver
            if (resolver != null && !preResolvedVideos.isNullOrEmpty()) {
                scheduleCoverEnrichment(actress.path, targetSiteId, preResolvedVideos, resolver)
            }
        }
        activeFetchJobs[feedKey] = job
        return job
    }

    /** 404/410（≥2 存活路径）、301/302 收敛与空壳晋升写回；成功后清理同步标记便于后续按需重载 */
    private suspend fun applyFeedSelfHealIfNeeded(
        actress: FollowedActress,
        siteId: String,
        feedKey: String,
        pathCount: Int,
        result: AggregatedFeedResult
    ) {
        val service = followedActressMergeService ?: return
        val deadPaths = if (pathCount >= 2) result.deadPaths else emptyList()
        val redirects = result.redirectedPaths
        val promote = result.nonEmptyPreferredCandidate
        if (deadPaths.isEmpty() && redirects.isEmpty() && promote == null) return
        runCatchingCancellable {
            service.applyFeedSelfHeal(
                actressPath = actress.path,
                deadPathsBySite = if (deadPaths.isNotEmpty()) mapOf(siteId to deadPaths) else emptyMap(),
                redirectedPathsBySite = if (redirects.isNotEmpty()) mapOf(siteId to redirects) else emptyMap(),
                preferredPathBySite = if (promote != null) mapOf(siteId to promote) else emptyMap()
            )
        }.onSuccess {
            initialSyncHandled.remove(feedKey)
        }
    }

    private fun scheduleCoverEnrichment(
        actressPath: String,
        targetSiteId: String,
        videos: List<Video>,
        resolver: CrossSiteCoverResolver
    ) {
        val feedKey = feedCompositeKey(actressPath, targetSiteId)
        coverEnrichJobs.remove(feedKey)?.cancel()
        val originalIds = videos.map { it.id }
        coverEnrichJobs[feedKey] = vmScope.launch {
            val resolved = runCatchingCancellable {
                resolver.resolveCoverBatchProgressive(
                    videos = videos,
                    maxCount = COVER_ENRICH_CAP,
                    allowSearchFallback = true
                ) { partial ->
                    updateActressFeedVideos(actressPath, targetSiteId, originalIds, partial)
                }
            }.getOrNull()
            if (resolved != null && resolved != videos) {
                updateActressFeedVideos(actressPath, targetSiteId, originalIds, resolved)
                runCatchingCancellable {
                    followedActressRepository.saveFeed(actressPath, targetSiteId, resolved)
                }
            }
        }
    }

    private fun updateActressFeedVideos(
        actressPath: String,
        targetSiteId: String,
        expectedIds: List<String>,
        updatedVideos: List<Video>
    ) {
        updateFeedState(actressPath, targetSiteId) { existing ->
            if (existing == null || existing.videos.take(expectedIds.size).map { it.id } != expectedIds) {
                existing
            } else if (existing.videos.size == expectedIds.size) {
                existing.copy(videos = updatedVideos)
            } else {
                existing.copy(videos = updatedVideos + existing.videos.drop(expectedIds.size))
            }
        }
    }

    private fun mergeEnrichedCoversIntoState(
        actressPath: String,
        targetSiteId: String,
        enrichedVideos: List<Video>
    ) {
        val byId = enrichedVideos.associateBy { it.id }
        updateFeedState(actressPath, targetSiteId) { existing ->
            existing?.copy(videos = existing.videos.map { video -> byId[video.id] ?: video })
        }
    }

    private fun updateFeedState(
        actressPath: String,
        targetSiteId: String,
        transform: (ActressFeedState?) -> ActressFeedState?
    ) {
        // 已取消关注的演员不再回写，避免在途请求或异步封面回调复活已移除的条目
        val actress = actresses.value.firstOrNull { it.path == actressPath } ?: return
        val key = feedCompositeKey(actressPath, targetSiteId)
        val updatedMap = _feedsByKey.updateAndGet { current ->
            val next = transform(current[key]) ?: return@updateAndGet current
            current + (key to next)
        }
        val activeTargetSite = preferredSiteAndPath(actress, _currentFilter.value).first
        if (activeTargetSite == targetSiteId || !_feeds.value.containsKey(actressPath)) {
            updatedMap[key]?.let { state ->
                _feeds.update { it + (actressPath to state) }
            }
        }
    }

    private fun feedCompositeKey(actressPath: String, siteId: String): String =
        "$actressPath|${siteId.trim().ifBlank { DEFAULT_SITE_ID }}"

    private companion object {
        const val MAX_CONCURRENCY = 4
        const val COVER_ENRICH_CAP = 24
        const val MIN_REFRESH_INDICATOR_MS = 600L
    }
}

