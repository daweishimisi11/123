package com.av123.video.ui.screens.followed

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.av123.video.data.crosssite.CrossSiteActressResolver
import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.db.ActressOverrideDao
import com.av123.video.data.db.ActressOverrideEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.model.isUsableAvatarUrl
import com.av123.video.data.prefs.FollowedSitePreference
import com.av123.video.data.repository.FollowGroupEditResult
import com.av123.video.data.repository.FollowedActress
import com.av123.video.data.repository.FollowedActressFeed
import com.av123.video.data.repository.FollowedActressGroup
import com.av123.video.data.repository.FollowedActressGroupItem
import com.av123.video.data.repository.FollowedActressRepository
import com.av123.video.data.repository.resolveOverrideAvatarUrl
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoCodeNormalizer
import com.av123.video.data.source.VideoDataSource
import com.av123.video.data.source.extractActressSlugFromPath
import com.av123.video.data.source.extractEnglishActressKeys
import com.av123.video.data.source.extractJapaneseActressKeys
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.isPreferred123ActressAvatarUrl
import com.av123.video.data.source.normalizeActressMatchKey
import com.av123.video.data.source.normalizeJapaneseDisplayName
import com.av123.video.data.source.normalizeJapaneseKana
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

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

/** 单个关注演员“新片”分区状态：拉取或读取其个人页第一页视频 */
@Immutable
data class ActressFeedState(
    val videos: List<Video> = emptyList(),
    val loading: Boolean = false,
    val error: Boolean = false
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
    private val activeSiteIdFlow: StateFlow<String>? = null
) : ViewModel() {

    private val vmScope: CoroutineScope = injectedScope ?: viewModelScope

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
    }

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
    private val fetchLock = Semaphore(MAX_CONCURRENCY)
    private val coverEnrichJobs = mutableMapOf<String, Job>()
    private var pullRefreshJob: Job? = null

    init {
        vmScope.launch {
            combine(
                actresses,
                followedActressRepository.feeds,
                _currentFilter,
                sitePreferencesFlow,
                activeSiteIdFlow ?: flowOf(preferredSiteId)
            ) { list, cachedFeeds, activeFilter, prefs, activeSiteId ->
                Combined(
                    list = list,
                    cachedFeeds = cachedFeeds,
                    activeFilter = activeFilter,
                    prefs = prefs,
                    activeSiteId = activeSiteId
                )
            }.collect { (list, cachedFeeds, activeFilter, prefs, activeSiteId) ->
                val currentPaths = list.mapTo(HashSet()) { it.path }
                initialSyncHandled.removeAll { key -> key.substringBefore('|') !in currentPaths }
                avatarUpgradeAttempted.removeAll { key -> key.substringBefore('|') !in currentPaths }

                val cachedByCompositeKey = buildMap<String, FollowedActressFeed> {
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

                // 若某演员在本地还没有目标站点的缓存条目，则在展示层兜底复用已缓存的最新站源数据
                val fallbackCachedByPath = cachedByCompositeKey.values
                    .groupBy { it.actressPath }
                    .mapValues { (_, entries) -> entries.maxByOrNull { it.updatedAt } }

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
                            if (existing?.loading != true && (existing == null || existing.videos.isEmpty())) {
                                put(
                                    key,
                                    ActressFeedState(
                                        videos = cached.videos,
                                        loading = false,
                                        error = false
                                    )
                                )
                            }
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
                                        error = false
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
        sitePreferencesFlow.value[followedFilterViewKey(filter)] ?: FollowedSitePreference.FOLLOW_CURRENT

    fun setSitePreference(filter: FollowedFilter, preference: FollowedSitePreference) {
        onSaveSitePreference(followedFilterViewKey(filter), preference)
    }

    /** 按筛选范围过滤并排序关注创作者：有更新置顶；「未分组」按最早关注正序，其余按最新关注倒序 */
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
        val baseOrdered = when (filter) {
            FollowedFilter.Ungrouped -> filtered.sortedBy { it.followedAt }
            FollowedFilter.All, is FollowedFilter.Group -> filtered.sortedByDescending { it.followedAt }
        }
        val (updated, normal) = baseOrdered.partition { it.hasUnreadUpdate }
        return updated + normal
    }

    /** 手动刷新：默认刷新全部，可传入当前分组内的创作者做局部刷新，对比新片后持久化标记红点 */
    fun refresh(
        targets: List<FollowedActress> = actresses.value,
        filter: FollowedFilter = _currentFilter.value
    ) {
        if (targets.isEmpty()) return
        pullRefreshJob?.cancel()
        _isPullRefreshing.value = true
        val startMs = System.currentTimeMillis()
        val jobs = targets.map { actress ->
            val (targetSite, _) = preferredSiteAndPath(actress, filter)
            val feedKey = feedCompositeKey(actress.path, targetSite)
            initialSyncHandled.add(feedKey)
            coverEnrichJobs.remove(feedKey)?.cancel()
            loadActress(actress, filter = filter, isManualRefresh = true)
        }
        pullRefreshJob = vmScope.launch {
            jobs.forEach { it.join() }
            val elapsed = System.currentTimeMillis() - startMs
            if (elapsed < MIN_REFRESH_INDICATOR_MS) {
                delay(MIN_REFRESH_INDICATOR_MS - elapsed)
            }
            _isPullRefreshing.value = false
            _refreshFinishTick.value += 1L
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

    /** 点击进入演员详情页后消除小红点并恢复常规排序 */
    fun clearUnreadUpdate(actress: FollowedActress) {
        if (!actress.hasUnreadUpdate) return
        vmScope.launch {
            followedActressRepository.clearUnreadUpdate(
                path = actress.path,
                japaneseName = actress.japaneseName,
                name = actress.name
            )
        }
    }

    fun unfollow(path: String, japaneseName: String = "") {
        activeFetchJobs.entries.filter { it.key.startsWith("$path|") }.forEach {
            it.value.cancel()
            activeFetchJobs.remove(it.key)
        }
        coverEnrichJobs.entries.filter { it.key.startsWith("$path|") }.forEach {
            it.value.cancel()
            coverEnrichJobs.remove(it.key)
        }
        initialSyncHandled.removeAll { it.startsWith("$path|") }
        avatarUpgradeAttempted.removeAll { it.substringBefore('|') == path }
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

    suspend fun createGroup(rawName: String): FollowGroupEditResult =
        followedActressRepository.createGroup(rawName)

    suspend fun renameGroup(groupId: Long, rawName: String): FollowGroupEditResult =
        followedActressRepository.renameGroup(groupId, rawName)

    fun deleteGroup(groupId: Long) {
        onSaveSitePreference(followedFilterViewKey(FollowedFilter.Group(groupId)), FollowedSitePreference.FOLLOW_CURRENT)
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
        val pref = filter?.let { prefs[followedFilterViewKey(it)] } ?: FollowedSitePreference.FOLLOW_CURRENT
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
                    siteRegistry.siteFor(LTXJAV_SITE_ID).fetchByPath(ltxPath, actress.name, page = 1)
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
        isManualRefresh: Boolean = false
    ): Job {
        val (targetSiteId, targetPath) = preferredSiteAndPath(actress, filter)
        val feedKey = feedCompositeKey(actress.path, targetSiteId)
        activeFetchJobs.remove(feedKey)?.cancel()
        coverEnrichJobs.remove(feedKey)?.cancel()
        updateFeedState(actress.path, targetSiteId) { existing ->
            (existing ?: ActressFeedState()).copy(loading = true, error = false)
        }
        val job = vmScope.launch {
            val previousSnapshot = if (isManualRefresh) {
                runCatchingCancellable {
                    followedActressRepository.getFeed(actress.path, targetSiteId)
                }.getOrNull()
            } else {
                null
            }
            val result = fetchLock.withPermit {
                runCatchingCancellable {
                    siteRegistry.siteFor(targetSiteId).fetchByPath(targetPath, actress.name, page = 1)
                }
            }
            val preResolvedVideos = result.getOrNull()?.videos?.let { rawVideos ->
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
                result.fold(
                    onSuccess = {
                        ActressFeedState(
                            videos = preResolvedVideos.orEmpty(),
                            loading = false,
                            error = false
                        )
                    },
                    onFailure = {
                        // 保留已加载内容（手动刷新失败时不清空）
                        ActressFeedState(
                            videos = previous?.videos.orEmpty(),
                            loading = false,
                            error = previous?.videos.isNullOrEmpty()
                        )
                    }
                )
            }
            if (result.isSuccess) {
                val fetchedVideos = preResolvedVideos.orEmpty()
                if (isManualRefresh && previousSnapshot != null &&
                    hasNewVideos(previousSnapshot.videos, fetchedVideos)
                ) {
                    runCatchingCancellable {
                        followedActressRepository.markUnreadUpdate(
                            path = actress.path,
                            hasUpdate = true,
                            japaneseName = actress.japaneseName,
                            name = actress.name
                        )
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
            val resolver = coverResolver
            if (resolver != null && !preResolvedVideos.isNullOrEmpty()) {
                scheduleCoverEnrichment(actress.path, targetSiteId, preResolvedVideos, resolver)
            }
        }
        activeFetchJobs[feedKey] = job
        return job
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
            if (existing == null || existing.videos.map { it.id } != expectedIds) existing
            else existing.copy(videos = updatedVideos)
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

internal fun hasNewVideos(previous: List<Video>, current: List<Video>): Boolean {
    if (current.isEmpty()) return false
    if (previous.isEmpty()) return true
    val prevIds = previous.mapTo(HashSet()) { it.id }
    val prevCodes = previous.mapNotNullTo(HashSet()) { video ->
        VideoCodeNormalizer.normalizeCode(video.code.ifBlank { video.id }).takeIf { it.isNotBlank() }
    }
    return current.any { video ->
        if (video.id in prevIds) return@any false
        val code = VideoCodeNormalizer.normalizeCode(video.code.ifBlank { video.id })
        code.isBlank() || code !in prevCodes
    }
}

private fun enrichFollowedActressesFromLocalCache(
    list: List<FollowedActress>,
    overrides: List<ActressOverrideEntity>,
    mappings: List<ActressMappingEntity>,
    ltxBaseUrl: String
): List<FollowedActress> {
    if (list.isEmpty()) return list
    if (overrides.isEmpty() && mappings.isEmpty()) return list

    return list.map { actress ->
        val matchedOverride = findMatchingOverride(actress, overrides)
        val matchedMapping = findMatchingMapping(actress, mappings)
        if (matchedOverride == null && matchedMapping == null) return@map actress

        val customJa = matchedOverride?.customJapaneseName?.trim()
            ?.takeIf { hasJapaneseScript(it) }
            ?.let(::normalizeJapaneseKana)
            .orEmpty()
        val existingJa = actress.japaneseName.trim()
            .takeIf { hasJapaneseScript(it) }
            ?.let(::normalizeJapaneseKana)
            .orEmpty()
        val tpdbJa = matchedOverride?.tpdbJapaneseName?.trim()
            ?.takeIf { hasJapaneseScript(it) }
            ?.let(::normalizeJapaneseKana)
            .orEmpty()
        val mappingJa = matchedMapping?.let { mapping ->
            val jaDisplay = mapping.japaneseDisplayName.trim()
            if (jaDisplay.isNotBlank() && hasJapaneseScript(jaDisplay)) {
                normalizeJapaneseDisplayName(jaDisplay)
            } else {
                val display = mapping.displayName.trim()
                val normJa = mapping.normalizedJapaneseName.trim()
                when {
                    display.isNotBlank() && hasJapaneseScript(display) &&
                        (normJa.isBlank() || normalizeActressMatchKey(display) == normJa) ->
                        normalizeJapaneseDisplayName(display)
                    // 不再把匹配 key 当显示名：宁可留空，退化为英文单行
                    else -> ""
                }
            }
        }.orEmpty()

        val resolvedJa = customJa
            .ifBlank { existingJa }
            .ifBlank { tpdbJa }
            .ifBlank { mappingJa }

        val nextPaths = actress.sitePaths.toMutableMap()
        matchedOverride?.site123avPath?.takeIf { it.isNotBlank() }?.let { p ->
            nextPaths.putIfAbsent(DEFAULT_SITE_ID, p)
        }
        matchedOverride?.siteLtxPath?.takeIf { it.isNotBlank() }?.let { p ->
            nextPaths.putIfAbsent(LTXJAV_SITE_ID, p)
        }
        if (matchedMapping != null && !matchedMapping.isNegativeHit) {
            matchedMapping.site123avPath.takeIf { it.isNotBlank() }?.let { p ->
                nextPaths.putIfAbsent(DEFAULT_SITE_ID, p)
            }
            matchedMapping.siteLtxPath.takeIf { it.isNotBlank() }?.let { p ->
                nextPaths.putIfAbsent(LTXJAV_SITE_ID, p)
            }
        }

        val resolvedAvatar = resolveOverrideAvatarUrl(
            baseAvatarUrl = actress.avatarUrl,
            override = matchedOverride,
            ltxBaseUrl = ltxBaseUrl
        ).let { afterOverride ->
            val mappingAvatar = matchedMapping?.avatarUrl.orEmpty()
            if (!isPreferred123ActressAvatarUrl(afterOverride, ltxBaseUrl) &&
                isUsableAvatarUrl(mappingAvatar) &&
                isPreferred123ActressAvatarUrl(mappingAvatar, ltxBaseUrl) &&
                matchedOverride?.customAvatarUrl.isNullOrBlank()
            ) {
                mappingAvatar
            } else {
                afterOverride
            }
        }

        if (resolvedJa == actress.japaneseName &&
            nextPaths == actress.sitePaths &&
            resolvedAvatar == actress.avatarUrl
        ) {
            actress
        } else {
            actress.copy(
                japaneseName = resolvedJa,
                sitePaths = nextPaths,
                avatarUrl = resolvedAvatar
            )
        }
    }
}

private fun findMatchingOverride(
    actress: FollowedActress,
    overrides: List<ActressOverrideEntity>
): ActressOverrideEntity? {
    if (overrides.isEmpty()) return null
    val paths = collectActressPaths(actress)
    val slugs123 = collect123Slugs(paths)
    overrides.firstOrNull { ov ->
        (ov.site123avPath.isNotBlank() && ov.site123avPath in paths) ||
            (ov.siteLtxPath.isNotBlank() && ov.siteLtxPath in paths)
    }?.let { return it }

    if (slugs123.isNotEmpty()) {
        overrides.firstOrNull { ov ->
            extractActressSlugFromPath(ov.site123avPath)?.lowercase() in slugs123
        }?.let { return it }
    }

    val jaKeys = buildSet {
        addAll(extractJapaneseActressKeys(actress.japaneseName))
        addAll(extractJapaneseActressKeys(actress.name))
    }
    if (jaKeys.isNotEmpty()) {
        overrides.firstOrNull { it.normalizedJapaneseName in jaKeys }?.let { return it }
    }

    val enKeys = extractEnglishActressKeys(actress.name).filter { it.count { ch -> ch == ' ' } + 1 >= 2 }
    if (enKeys.isNotEmpty()) {
        overrides.firstOrNull { ov ->
            ov.normalizedEnglishKey in enKeys &&
                (jaKeys.isEmpty() || ov.normalizedJapaneseName.isBlank() || ov.normalizedJapaneseName in jaKeys)
        }?.let { return it }
    }
    return null
}

private fun findMatchingMapping(
    actress: FollowedActress,
    mappings: List<ActressMappingEntity>
): ActressMappingEntity? {
    if (mappings.isEmpty()) return null
    val validMappings = mappings.filter { !it.isNegativeHit || it.normalizedJapaneseName.isNotBlank() }
    if (validMappings.isEmpty()) return null

    val paths = collectActressPaths(actress)
    val slugs123 = collect123Slugs(paths)
    validMappings.firstOrNull { m ->
        (m.site123avPath.isNotBlank() && m.site123avPath in paths) ||
            (m.siteLtxPath.isNotBlank() && m.siteLtxPath in paths)
    }?.let { return it }

    if (slugs123.isNotEmpty()) {
        validMappings.firstOrNull { m ->
            extractActressSlugFromPath(m.site123avPath)?.lowercase() in slugs123
        }?.let { return it }
    }

    val jaKeys = buildSet {
        addAll(extractJapaneseActressKeys(actress.japaneseName))
        addAll(extractJapaneseActressKeys(actress.name))
    }
    if (jaKeys.isNotEmpty()) {
        validMappings.firstOrNull { it.normalizedJapaneseName in jaKeys }?.let { return it }
    }

    val enKeys = extractEnglishActressKeys(actress.name).filter { it.count { ch -> ch == ' ' } + 1 >= 2 }
    if (enKeys.isNotEmpty()) {
        validMappings.firstOrNull { m ->
            m.normalizedEnglishKey in enKeys &&
                (jaKeys.isEmpty() || m.normalizedJapaneseName.isBlank() || m.normalizedJapaneseName in jaKeys)
        }?.let { return it }
    }
    return null
}

private fun collectActressPaths(actress: FollowedActress): Set<String> = buildSet {
    actress.path.substringBefore('?').trim().takeIf { it.isNotBlank() }?.let(::add)
    actress.sitePaths.values.forEach { raw ->
        raw.substringBefore('?').trim().takeIf { it.isNotBlank() }?.let(::add)
    }
}

private fun collect123Slugs(paths: Set<String>): Set<String> = buildSet {
    paths.forEach { p ->
        if (!p.startsWith("/idol/", ignoreCase = true) && !p.startsWith("/ja/idol/", ignoreCase = true)) {
            extractActressSlugFromPath(p)?.lowercase()?.let(::add)
        }
    }
}
