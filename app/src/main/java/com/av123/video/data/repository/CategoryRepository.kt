package com.av123.video.data.repository

import androidx.compose.runtime.Immutable
import com.av123.video.data.crosssite.ActressPageLoader
import com.av123.video.data.crosssite.CrossSiteActressResolver
import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.db.FollowedActressDao
import com.av123.video.data.db.PageCacheEntity
import com.av123.video.data.diagnostics.DiagnosticsMetrics
import com.av123.video.data.model.ActressProfile
import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.FilterGroup
import com.av123.video.data.model.FilterSearchField
import com.av123.video.data.model.IndexEntry
import com.av123.video.data.model.Pagination
import com.av123.video.data.model.Video
import com.av123.video.data.net.AppError
import com.av123.video.data.net.ErrorReporter
import com.av123.video.data.net.HttpStatusException
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.VideoSite
import com.av123.video.data.source.extractActressSlugFromPath
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.isLtxActressAvatarUrl
import com.av123.video.data.source.isPreferred123ActressAvatarUrl
import com.av123.video.data.source.matchesExactActressName
import com.av123.video.data.source.normalizeJapaneseDisplayName
import com.av123.video.data.source.parseActressSearchQuery
import kotlinx.coroutines.CancellationException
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

/**
 * 某个分类列表页的当前状态：已加载视频、分页信息、加载中标记与错误信息。
 * 切换 tab 后保留，回到该 tab 时停留在原页码。
 */
@Immutable
data class CategoryPageState(
    val videos: List<Video> = emptyList(),
    /** 索引聚合页条目（类别/演员/发行/系列）；筛选 0 结果时可能为空，需结合 [isIndex] 判断 */
    val entries: List<IndexEntry> = emptyList(),
    val pagination: Pagination? = null,
    /** 页头声明的视频总数（.pagehead__count，如 361346）；非空时标题下显示副标题 */
    val totalCount: Int? = null,
    /** 页头 .pagehead__count 原文（如“36,558位女演员”），优先于数值格式化展示 */
    val totalCountText: String? = null,
    /** 当前路径是否为索引聚合页（类别/演员/发行/系列）；为 true 时 UI 渲染条目网格 */
    val isIndex: Boolean = false,
    /** 顶部筛选维度（类型/年份，或女演员页身高/罩杯/年龄/排序）；非空时 UI 显示筛选栏 */
    val filters: List<FilterGroup> = emptyList(),
    /** 筛选表单内的文本搜索框（女演员页 q 参数）；无则 null */
    val searchField: FilterSearchField? = null,
    /** 女演员个人页头部资料（.ahero）；仅 /cn/actresses/<slug> 或 /idol/<slug> 非空 */
    val actressProfile: ActressProfile? = null,
    val page: Int = 1,
    val isLoading: Boolean = false,
    /**
     * 本状态来自磁盘缓存的时间戳；0 表示本会话内已由网络加载过。
     * 冷启动先用磁盘内容即时渲染，超过 [CategoryRepository.LIST_STALE_MS]
     * 未刷新则在进入栏目时后台静默刷新。
     */
    val diskCachedAt: Long = 0L,
    /** 最近一次加载错误（归一化类型）；无内容时整屏展示，有内容时由全局 Snackbar 提示 */
    val error: AppError? = null
)

/**
 * 分类与分栏列表页职责：按 (siteId, 分类/路径) 隔离缓存页面状态，处理首屏加载、
 * 翻页、过期静默刷新、跨站封面增强与错误归一化；VideoRepository 只做兼容转发。
 */
class CategoryRepository(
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

    /** 按 siteId -> (category -> CategoryPageState) 隔离保存各站分类状态 */
    private val categoryPagesBySite = ConcurrentHashMap<String, MutableMap<String, CategoryPageState>>()

    private val _categoryPagesBySite =
        MutableStateFlow<Map<String, Map<String, CategoryPageState>>>(emptyMap())
    val categoryPagesBySiteFlow: StateFlow<Map<String, Map<String, CategoryPageState>>> =
        _categoryPagesBySite.asStateFlow()

    /** 当前激活站点的分类列表页状态 */
    private val _categoryPages = MutableStateFlow<Map<String, CategoryPageState>>(emptyMap())
    val categoryPages: StateFlow<Map<String, CategoryPageState>> = _categoryPages.asStateFlow()

    /** 全站点隔离的分栏状态表，key = [channelStateKey] (`siteId|path`) */
    private val _channelPagesBySite = MutableStateFlow<Map<String, CategoryPageState>>(emptyMap())
    val channelPagesBySite: StateFlow<Map<String, CategoryPageState>> = _channelPagesBySite.asStateFlow()

    /** 当前激活站点的分栏栏目列表页状态（单站/旧调用方兼容） */
    private val _channelPages = MutableStateFlow<Map<String, CategoryPageState>>(emptyMap())
    val channelPages: StateFlow<Map<String, CategoryPageState>> = _channelPages.asStateFlow()

    /** 在途加载任务去重 */
    private val inFlightLock = Any()
    private val inFlightCategories = ConcurrentHashMap<String, Pair<Int, Job>>()
    private val inFlightChannels =
        ConcurrentHashMap<String, Triple<Int, Map<String, String>, Job>>()
    private val coverEnrichJobs = ConcurrentHashMap<String, Job>()
    private val actressEnrichJobs = ConcurrentHashMap<String, Job>()

    /** 记录每个创作者分栏页的原始未叠加 override 的头像与基础资料，供用户清除覆盖/TPDB 时零网络瞬时还原 */
    private val rawChannelActressProfiles = ConcurrentHashMap<String, ActressProfile>()
    /** 记录索引页创作者条目的原始非本地头像，供恢复默认头像时还原 */
    private val rawEntryAvatars = ConcurrentHashMap<String, String>()

    /** 切换首页激活站点，立即切换分类页映射表 */
    fun switchSite(siteId: String) {
        val targetSite = normalizeSiteId(siteId)
        _activeSiteId.value = targetSite
        _categoryPages.value = categoryPagesBySite[targetSite]?.toMap().orEmpty()
        _channelPages.value = buildSiteChannelProjection(targetSite, _channelPagesBySite.value)
    }

    /** 从冷启动缓存条目恢复各站分类/栏目第一页到内存状态 */
    fun hydrate(entries: List<PageCacheEntity>) {
        val (decodedBySite, channelsByComposite) = decodeHydratedPages(entries)
        channelsByComposite.forEach { (key, state) ->
            state.actressProfile?.let { rawChannelActressProfiles.putIfAbsent(key, it) }
        }
        publishHydratedPages(decodedBySite, channelsByComposite)
    }

    /** 冷启动异步水合：先用本地 `cover_mappings` 零网络升级 LTX 缓存封面，再发布列表状态 */
    suspend fun hydrateWithLocalCovers(entries: List<PageCacheEntity>) {
        val (decodedBySite, channelsByComposite) = decodeHydratedPages(entries)
        val resolver = coverResolver
        if (resolver != null) {
            decodedBySite.forEach { (siteId, map) ->
                if (siteId == LTXJAV_SITE_ID) {
                    map.keys.toList().forEach { cat ->
                        val state = map[cat] ?: return@forEach
                        if (state.videos.isNotEmpty()) {
                            val upgraded = runCatchingCancellable {
                                resolver.applyCachedCovers(state.videos)
                            }.getOrDefault(state.videos)
                            if (upgraded != state.videos) {
                                map[cat] = state.copy(videos = upgraded)
                            }
                        }
                    }
                }
            }
            channelsByComposite.keys.toList().forEach { key ->
                if (key.startsWith("$LTXJAV_SITE_ID|")) {
                    val state = channelsByComposite[key] ?: return@forEach
                    if (state.videos.isNotEmpty()) {
                        val upgraded = runCatchingCancellable {
                            resolver.applyCachedCovers(state.videos)
                        }.getOrDefault(state.videos)
                        if (upgraded != state.videos) {
                            channelsByComposite[key] = state.copy(videos = upgraded)
                        }
                    }
                }
            }
        }
        val overrideRepo = actressOverrideRepository
        if (overrideRepo != null) {
            channelsByComposite.keys.toList().forEach { key ->
                val state = channelsByComposite[key] ?: return@forEach
                val siteId = key.substringBefore('|')
                val path = key.substringAfter('|')
                var nextState = state
                val profile = state.actressProfile
                if (profile != null) {
                    rawChannelActressProfiles.putIfAbsent(key, profile)
                    val merged = runCatchingCancellable {
                        overrideRepo.applyOverride(siteId, path, profile)
                    }.getOrNull()
                    if (merged != null && merged != profile) {
                        nextState = nextState.copy(actressProfile = merged)
                    }
                }
                if (state.entries.any { extractActressSlugFromPath(it.path) != null }) {
                    val upgradedEntries = applyEntryOverridesAndLocalNames(siteId, state.entries)
                    if (upgradedEntries != state.entries) {
                        nextState = nextState.copy(entries = upgradedEntries)
                    }
                }
                if (nextState != state) {
                    channelsByComposite[key] = nextState
                }
            }
        }
        publishHydratedPages(decodedBySite, channelsByComposite)
    }

    private fun decodeHydratedPages(
        entries: List<PageCacheEntity>
    ): Pair<MutableMap<String, MutableMap<String, CategoryPageState>>, MutableMap<String, CategoryPageState>> {
        val decodedBySite = mutableMapOf<String, MutableMap<String, CategoryPageState>>()
        val channelsByComposite = mutableMapOf<String, CategoryPageState>()

        entries.forEach { entity ->
            val rawKey = entity.cacheKey
            when {
                rawKey.startsWith(PageCacheStore.CAT_KEY_PREFIX) -> {
                    pageCacheStore.decodeList(entity.payloadJson)?.let { cached ->
                        val siteId = cached.page.siteId.ifBlank { DEFAULT_SITE_ID }
                        val cat = rawKey.removePrefix(PageCacheStore.CAT_KEY_PREFIX)
                        decodedBySite.getOrPut(siteId) { mutableMapOf() }[cat] =
                            cached.toState(entity.cachedAt)
                    }
                }
                rawKey.contains(":${PageCacheStore.CAT_KEY_PREFIX}") -> {
                    val siteId = rawKey.substringBefore(":${PageCacheStore.CAT_KEY_PREFIX}")
                        .ifBlank { DEFAULT_SITE_ID }
                    val cat = rawKey.substringAfter(":${PageCacheStore.CAT_KEY_PREFIX}")
                    pageCacheStore.decodeList(entity.payloadJson)?.let { cached ->
                        decodedBySite.getOrPut(siteId) { mutableMapOf() }[cat] =
                            cached.toState(entity.cachedAt)
                    }
                }
                rawKey.startsWith(PageCacheStore.CH_KEY_PREFIX) -> {
                    pageCacheStore.decodeList(entity.payloadJson)?.let { cached ->
                        val siteId = cached.page.siteId.ifBlank { DEFAULT_SITE_ID }
                        val path = rawKey.removePrefix(PageCacheStore.CH_KEY_PREFIX)
                        channelsByComposite[channelStateKey(siteId, path)] = cached.toState(entity.cachedAt)
                    }
                }
                rawKey.contains(":${PageCacheStore.CH_KEY_PREFIX}") -> {
                    val siteId = rawKey.substringBefore(":${PageCacheStore.CH_KEY_PREFIX}")
                        .ifBlank { DEFAULT_SITE_ID }
                    val path = rawKey.substringAfter(":${PageCacheStore.CH_KEY_PREFIX}")
                    pageCacheStore.decodeList(entity.payloadJson)?.let { cached ->
                        channelsByComposite[channelStateKey(siteId, path)] = cached.toState(entity.cachedAt)
                    }
                }
            }
        }
        return decodedBySite to channelsByComposite
    }

    private fun publishHydratedPages(
        decodedBySite: MutableMap<String, MutableMap<String, CategoryPageState>>,
        channelsByComposite: MutableMap<String, CategoryPageState>
    ) {

        decodedBySite.forEach { (siteId, map) ->
            val existing = categoryPagesBySite.getOrPut(siteId) { ConcurrentHashMap() }
            map.forEach { (k, v) -> existing.putIfAbsent(k, v) }
        }
        val activeSite = _activeSiteId.value
        _categoryPagesBySite.value = categoryPagesBySite.mapValues { (_, map) -> map.toMap() }
        _categoryPages.value = categoryPagesBySite[activeSite]?.toMap().orEmpty()

        if (channelsByComposite.isNotEmpty()) {
            _channelPagesBySite.update { existing -> channelsByComposite + existing }
            _channelPages.value = buildSiteChannelProjection(activeSite, _channelPagesBySite.value)
            val ltxKeys = channelsByComposite.keys.filter { it.startsWith("$LTXJAV_SITE_ID|") }
            if (ltxKeys.isNotEmpty() && (actressResolver != null || followedActressDao != null)) {
                scope.launch {
                    ltxKeys.forEach { key ->
                        val path = key.removePrefix("$LTXJAV_SITE_ID|")
                        val currentState = _channelPagesBySite.value[key] ?: return@forEach
                        if (!hasPendingLtxActressAvatars(currentState)) return@forEach
                        val snapshot = currentState.toCategoryPageSnapshot(LTXJAV_SITE_ID)
                        val upgraded = applyPreferred123ActressAvatars(LTXJAV_SITE_ID, path, snapshot)
                        if (upgraded != snapshot) {
                            updateChannelState(LTXJAV_SITE_ID, path) { prev ->
                                prev?.copy(
                                    entries = upgraded.entries,
                                    actressProfile = upgraded.actressProfile
                                )
                            }
                            if (currentState.page == 1) {
                                runCatchingCancellable {
                                    pageCacheStore.putList(
                                        PageCacheStore.channelKey(path, LTXJAV_SITE_ID),
                                        label = null,
                                        page = upgraded
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    fun ensureCategoryLoaded(
        category: String,
        siteId: String = _activeSiteId.value
    ) {
        val targetSite = normalizeSiteId(siteId)
        val state = categoryPagesBySite[targetSite]?.get(category)
        when {
            state == null || (state.videos.isEmpty() && state.error != null) ->
                loadCategoryPage(category, page = state?.page ?: 1, siteId = targetSite)

            state.diskCachedAt > 0L &&
                System.currentTimeMillis() - state.diskCachedAt > LIST_STALE_MS ->
                loadCategoryPage(category, page = 1, siteId = targetSite)

            state.videos.any { !it.isCoverResolvedFromPeer && !it.isManualCover } &&
                coverEnrichJobs["cat:$targetSite:$category"]?.isActive != true ->
                scheduleCategoryCoverEnrichment(
                    siteId = targetSite,
                    category = category,
                    page = state.page,
                    pageData = state.toCategoryPageSnapshot(targetSite),
                    persistToCache = state.page == 1
                )
        }
    }

    fun loadCategoryPage(
        category: String,
        page: Int,
        siteId: String = _activeSiteId.value
    ): Job = synchronized(inFlightLock) {
        val targetSite = normalizeSiteId(siteId)
        val flightKey = "$targetSite|$category"
        val current = inFlightCategories[flightKey]
        if (current != null && current.second.isActive) {
            if (current.first == page) return@synchronized current.second
            current.second.cancel()
        }
        val job = launchCategoryPage(targetSite, category, page)
        val entry = page to job
        inFlightCategories[flightKey] = entry
        job.invokeOnCompletion { inFlightCategories.remove(flightKey, entry) }
        job
    }

    private fun launchCategoryPage(siteId: String, category: String, page: Int): Job = scope.launch {
        updateCategoryState(siteId, category) { prev ->
            (prev ?: CategoryPageState()).copy(isLoading = true, error = null, page = page)
        }
        runCatchingCancellable { siteProvider(siteId).fetchByCategory(category, page) }
            .onSuccess { rawResult ->
                val baseResult = if (rawResult.siteId.isBlank()) rawResult.copy(siteId = siteId) else rawResult
                val preVideos = if (baseResult.videos.isNotEmpty()) {
                    coverResolver?.let { resolver ->
                        runCatchingCancellable { resolver.applyCachedCovers(baseResult.videos) }.getOrNull()
                    } ?: baseResult.videos
                } else {
                    baseResult.videos
                }
                val result = if (preVideos != baseResult.videos) baseResult.copy(videos = preVideos) else baseResult
                updateCategoryState(siteId, category) { prev ->
                    CategoryPageState(
                        videos = result.videos,
                        entries = result.entries,
                        pagination = result.pagination,
                        totalCount = result.totalCount ?: prev?.totalCount,
                        totalCountText = result.totalCountText ?: prev?.totalCountText,
                        isIndex = result.isIndex || prev?.isIndex == true,
                        filters = result.filters.ifEmpty { prev?.filters.orEmpty() },
                        searchField = result.searchField ?: prev?.searchField,
                        actressProfile = result.actressProfile ?: prev?.actressProfile,
                        page = page,
                        isLoading = false
                    )
                }
                if (page == 1) {
                    pageCacheStore.putList(
                        PageCacheStore.categoryKey(category, siteId),
                        label = null,
                        page = result
                    )
                }
                scheduleCategoryCoverEnrichment(siteId, category, page, result)
            }
            .onFailure { e ->
                val error = AppError.from(e)
                DiagnosticsMetrics.recordLoadFailure(error, siteId = siteId)
                var hadContent = false
                updateCategoryState(siteId, category) { prev ->
                    hadContent = prev?.videos?.isNotEmpty() == true
                    (prev ?: CategoryPageState()).copy(isLoading = false, error = error)
                }
                if (hadContent && siteId == _activeSiteId.value) errorReporter.report(error)
            }
    }

    fun ensureChannelLoaded(
        path: String,
        label: String,
        siteId: String = _activeSiteId.value,
        forceRefresh: Boolean = false
    ) {
        val targetSite = normalizeSiteId(siteId)
        val compositeKey = channelStateKey(targetSite, path)
        val state = _channelPagesBySite.value[compositeKey]
        when {
            forceRefresh ->
                loadChannelPage(path, label, page = 1, siteId = targetSite)

            state == null ||
                (state.videos.isEmpty() && state.entries.isEmpty()) ->
                loadChannelPage(path, label, page = state?.page ?: 1, siteId = targetSite)

            state.diskCachedAt > 0L &&
                System.currentTimeMillis() - state.diskCachedAt > LIST_STALE_MS ->
                loadChannelPage(path, label, page = 1, siteId = targetSite)

            state.videos.any { !it.isCoverResolvedFromPeer && !it.isManualCover } &&
                coverEnrichJobs["ch:$targetSite:$path"]?.isActive != true ->
                scheduleChannelCoverEnrichment(
                    siteId = targetSite,
                    path = path,
                    label = label,
                    page = state.page,
                    pageData = state.toCategoryPageSnapshot(targetSite),
                    persistToCache = state.page == 1
                )
        }
        val latest = _channelPagesBySite.value[compositeKey]
        if (latest != null &&
            targetSite == LTXJAV_SITE_ID &&
            !latest.isLoading &&
            hasPendingLtxActressAvatars(latest) &&
            actressEnrichJobs["actress:$targetSite:$path"]?.isActive != true
        ) {
            scheduleChannelActressAvatarEnrichment(
                siteId = targetSite,
                path = path,
                label = label,
                page = latest.page,
                pageData = latest.toCategoryPageSnapshot(targetSite),
                persistToCache = latest.page == 1
            )
        }
    }

    /** 进入首页“查看全部”等场景时自动刷新第 1 页（保留已有内容先显示） */
    fun refreshChannelOnEntry(
        path: String,
        label: String,
        siteId: String = _activeSiteId.value
    ): Job = loadChannelPage(path, label, page = 1, siteId = normalizeSiteId(siteId))

    /** 跨站命中 123av 女优头像后升级当前频道页缓存与状态 */
    suspend fun upgradeChannelActressAvatar(
        siteId: String,
        path: String,
        avatarUrl123: String
    ) {
        val targetSite = normalizeSiteId(siteId)
        val key = channelStateKey(targetSite, path)
        val ltxBaseUrl = actressResolver?.ltxBaseUrl().orEmpty()
        if (!isPreferred123ActressAvatarUrl(avatarUrl123, ltxBaseUrl)) return
        val currentState = _channelPagesBySite.value[key]
        val baseProfile = rawChannelActressProfiles[key] ?: currentState?.actressProfile ?: return
        if (baseProfile.avatarUrl == avatarUrl123) return
        if (isLtxActressAvatarUrl(baseProfile.avatarUrl, ltxBaseUrl)) {
            onEvictLtxAvatar(baseProfile.avatarUrl)
        }
        val nextRaw = baseProfile.copy(avatarUrl = avatarUrl123)
        rawChannelActressProfiles[key] = nextRaw
        reapplyChannelActressOverride(targetSite, path)
        val snapshot = _channelPagesBySite.value[key] ?: currentState ?: return
        if (snapshot.page == 1) {
            runCatchingCancellable {
                pageCacheStore.putList(
                    PageCacheStore.channelKey(path, targetSite),
                    label = null,
                    page = snapshot.toCategoryPageSnapshot(targetSite).copy(actressProfile = nextRaw)
                )
            }
        } else {
            val cachedPage1 = runCatchingCancellable {
                pageCacheStore.getList(PageCacheStore.channelKey(path, targetSite))
            }.getOrNull()?.first
            val p1Profile = cachedPage1?.page?.actressProfile
            if (cachedPage1 != null && p1Profile != null && p1Profile.avatarUrl != avatarUrl123) {
                runCatchingCancellable {
                    pageCacheStore.putList(
                        PageCacheStore.channelKey(path, targetSite),
                        label = cachedPage1.label,
                        page = cachedPage1.page.copy(
                            actressProfile = p1Profile.copy(avatarUrl = avatarUrl123)
                        )
                    )
                }
            }
        }
    }

    /** 当 123av 演员页本身缺失日文名但跨站从 LTX 拿到日文原名时，补全当前页资料与第 1 页缓存 */
    suspend fun upgradeChannelActressJapaneseName(
        siteId: String,
        path: String,
        japaneseName: String
    ) {
        val cleanJa = japaneseName.trim().takeIf {
            it.isNotBlank() && hasJapaneseScript(it)
        }?.let(::normalizeJapaneseDisplayName) ?: return
        val targetSite = normalizeSiteId(siteId)
        val key = channelStateKey(targetSite, path)
        val currentState = _channelPagesBySite.value[key]
        val baseProfile = rawChannelActressProfiles[key] ?: currentState?.actressProfile ?: return
        if (baseProfile.japaneseName.isNotBlank() && hasJapaneseScript(baseProfile.japaneseName)) {
            return
        }
        val nextRaw = baseProfile.copy(japaneseName = cleanJa)
        rawChannelActressProfiles[key] = nextRaw
        reapplyChannelActressOverride(targetSite, path)
        val snapshot = _channelPagesBySite.value[key] ?: currentState ?: return
        if (snapshot.page == 1) {
            runCatchingCancellable {
                pageCacheStore.putList(
                    PageCacheStore.channelKey(path, targetSite),
                    label = null,
                    page = snapshot.toCategoryPageSnapshot(targetSite).copy(actressProfile = nextRaw)
                )
            }
        } else {
            val cachedPage1 = runCatchingCancellable {
                pageCacheStore.getList(PageCacheStore.channelKey(path, targetSite))
            }.getOrNull()?.first
            val p1Profile = cachedPage1?.page?.actressProfile
            if (cachedPage1 != null && p1Profile != null &&
                (p1Profile.japaneseName.isBlank() || !hasJapaneseScript(p1Profile.japaneseName))
            ) {
                runCatchingCancellable {
                    pageCacheStore.putList(
                        PageCacheStore.channelKey(path, targetSite),
                        label = cachedPage1.label,
                        page = cachedPage1.page.copy(
                            actressProfile = p1Profile.copy(japaneseName = cleanJa)
                        )
                    )
                }
            }
        }
    }

    fun loadChannelPage(
        path: String,
        label: String,
        page: Int,
        queryParams: Map<String, String> = emptyMap(),
        siteId: String = _activeSiteId.value
    ): Job = synchronized(inFlightLock) {
        val targetSite = normalizeSiteId(siteId)
        val flightKey = channelStateKey(targetSite, path)
        val current = inFlightChannels[flightKey]
        if (current != null && current.third.isActive) {
            if (current.first == page && current.second == queryParams) return@synchronized current.third
            current.third.cancel()
        }
        val job = launchChannelPage(targetSite, path, label, page, queryParams)
        val entry = Triple(page, queryParams, job)
        inFlightChannels[flightKey] = entry
        job.invokeOnCompletion { inFlightChannels.remove(flightKey, entry) }
        job
    }

    private suspend fun fetchChannelPageWithEmptyTailFallback(
        siteId: String,
        path: String,
        label: String,
        requestedPage: Int,
        queryParams: Map<String, String>
    ): Pair<Int, CategoryPage> {
        val dataSource = siteProvider(siteId)
        val firstResult = try {
            dataSource.fetchByPath(path, label, requestedPage, queryParams)
        } catch (e: HttpStatusException) {
            if (requestedPage > 1 && e.code == 404) null else throw e
        }
        if (firstResult != null && (requestedPage <= 1 || firstResult.isIndex || firstResult.videos.isNotEmpty())) {
            return requestedPage to firstResult
        }

        suspend fun fetchSafe(p: Int): CategoryPage? = try {
            dataSource.fetchByPath(path, label, p, queryParams)
        } catch (c: CancellationException) {
            throw c
        } catch (e: HttpStatusException) {
            if (e.code == 404) null else throw e
        }

        fun normalizeAsLastPage(
            resolvedPage: Int,
            pageData: CategoryPage
        ): Pair<Int, CategoryPage> =
            resolvedPage to pageData.copy(
                pagination = Pagination(currentPage = resolvedPage, totalPages = resolvedPage)
            )

        val hintTotal = firstResult?.pagination?.totalPages
        if (hintTotal != null && hintTotal in 1 until requestedPage) {
            val hinted = fetchSafe(hintTotal)
            if (hinted != null && hinted.videos.isNotEmpty()) {
                return normalizeAsLastPage(hintTotal, hinted)
            }
        }

        val prevPage = requestedPage - 1
        val prevResult = fetchSafe(prevPage)
        if (prevResult != null && prevResult.videos.isNotEmpty()) {
            return normalizeAsLastPage(prevPage, prevResult)
        }

        var low = 1
        var high = prevPage - 1
        var bestPage: Int? = null
        var bestResult: CategoryPage? = null
        var probes = 0
        while (low <= high && probes < MAX_LAST_PAGE_PROBES) {
            probes++
            val mid = low + (high - low + 1) / 2
            val candidate = fetchSafe(mid)
            if (candidate != null && candidate.videos.isNotEmpty()) {
                bestPage = mid
                bestResult = candidate
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        if (bestPage != null && bestResult != null) {
            return normalizeAsLastPage(bestPage, bestResult)
        }

        return requestedPage to (firstResult ?: prevResult ?: CategoryPage(emptyList(), siteId = siteId))
    }

    private suspend fun resolveChannelPage(
        siteId: String,
        path: String,
        label: String,
        requestedPage: Int,
        queryParams: Map<String, String>
    ): Pair<Int, CategoryPage> {
        val compositeKey = channelStateKey(siteId, path)
        val searchKey = _channelPagesBySite.value[compositeKey]?.searchField?.key
            ?: DEFAULT_ACTRESS_SEARCH_KEY
        val rawQuery = queryParams[searchKey]
        val parsedQuery = rawQuery?.let(::parseActressSearchQuery)

        if (parsedQuery?.exactName != null) {
            return fetchExactMatchActresses(
                siteId = siteId,
                path = path,
                label = label,
                queryParams = queryParams + (searchKey to parsedQuery.serverQuery),
                exactName = parsedQuery.exactName
            )
        }

        val sanitizedParams = if (parsedQuery != null && parsedQuery.serverQuery.isEmpty()) {
            queryParams - searchKey
        } else {
            queryParams
        }
        return fetchChannelPageWithEmptyTailFallback(siteId, path, label, requestedPage, sanitizedParams)
    }

    private suspend fun fetchExactMatchActresses(
        siteId: String,
        path: String,
        label: String,
        queryParams: Map<String, String>,
        exactName: String
    ): Pair<Int, CategoryPage> {
        val dataSource = siteProvider(siteId)
        val firstResult = dataSource.fetchByPath(path, label, page = 1, params = queryParams)
        if (!firstResult.isIndex) {
            return 1 to firstResult
        }

        val matched = firstResult.entries
            .filter { matchesExactActressName(it.name, exactName) }
            .toMutableList()

        val totalPages = firstResult.pagination?.totalPages ?: 1
        if (totalPages > 1) {
            val scanLimit = minOf(totalPages, MAX_EXACT_MATCH_PAGES)
            for (batch in (2..scanLimit).chunked(EXACT_MATCH_CONCURRENCY)) {
                val batchResults = coroutineScope {
                    batch.map { candidatePage ->
                        async {
                            try {
                                candidatePage to dataSource.fetchByPath(
                                    path = path,
                                    label = label,
                                    page = candidatePage,
                                    params = queryParams
                                )
                            } catch (e: HttpStatusException) {
                                if (e.code == 404) candidatePage to null else throw e
                            }
                        }
                    }.awaitAll()
                }
                var hitEnd = false
                batchResults.sortedBy { it.first }.forEach { (_, pageData) ->
                    if (pageData == null || pageData.entries.isEmpty()) {
                        hitEnd = true
                    } else {
                        matched += pageData.entries.filter {
                            matchesExactActressName(it.name, exactName)
                        }
                    }
                }
                if (hitEnd) break
            }
        }

        val deduplicated = matched.distinctBy { it.path }
        return 1 to firstResult.copy(
            entries = deduplicated,
            pagination = null,
            totalCount = deduplicated.size,
            totalCountText = null
        )
    }

    private fun launchChannelPage(
        siteId: String,
        path: String,
        label: String,
        page: Int,
        queryParams: Map<String, String> = emptyMap()
    ): Job = scope.launch {
        updateChannelState(siteId, path) { prev ->
            (prev ?: CategoryPageState()).copy(isLoading = true, error = null, page = page)
        }
        runCatchingCancellable {
            resolveChannelPage(siteId, path, label, page, queryParams)
        }
            .onSuccess { (resolvedPage, rawResult) ->
                val baseResult = if (rawResult.siteId.isBlank()) rawResult.copy(siteId = siteId) else rawResult
                val preVideos = if (baseResult.videos.isNotEmpty()) {
                    coverResolver?.let { resolver ->
                        runCatchingCancellable { resolver.applyCachedCovers(baseResult.videos) }.getOrNull()
                    } ?: baseResult.videos
                } else {
                    baseResult.videos
                }
                val videoAdjusted = if (preVideos != baseResult.videos) baseResult.copy(videos = preVideos) else baseResult
                val result = applyPreferred123ActressAvatars(siteId, path, videoAdjusted)
                var persistedResult = result
                var mergedBaseProfileForCache: ActressProfile? = null
                val rawMergedProfile = run {
                    val prevRaw = rawChannelActressProfiles[channelStateKey(siteId, path)]
                        ?: _channelPagesBySite.value[channelStateKey(siteId, path)]?.actressProfile
                    mergeActressProfile(
                        incoming = result.actressProfile,
                        previous = prevRaw,
                        ltxBaseUrl = actressResolver?.ltxBaseUrl().orEmpty()
                    )
                }
                if (rawMergedProfile != null) {
                    rawChannelActressProfiles[channelStateKey(siteId, path)] = rawMergedProfile
                    mergedBaseProfileForCache = rawMergedProfile
                }
                val finalDisplayProfile = if (rawMergedProfile != null && actressOverrideRepository != null) {
                    runCatchingCancellable {
                        actressOverrideRepository.applyOverride(siteId, path, rawMergedProfile)
                    }.getOrNull() ?: rawMergedProfile
                } else {
                    rawMergedProfile
                }
                updateChannelState(siteId, path) { prev ->
                    if (mergedBaseProfileForCache != result.actressProfile) {
                        persistedResult = result.copy(actressProfile = mergedBaseProfileForCache)
                    }
                    CategoryPageState(
                        videos = result.videos,
                        entries = result.entries,
                        pagination = result.pagination,
                        totalCount = result.totalCount ?: prev?.totalCount,
                        totalCountText = when {
                            result.totalCountText != null -> result.totalCountText
                            result.totalCount != null -> null
                            else -> prev?.totalCountText
                        },
                        isIndex = result.isIndex || prev?.isIndex == true,
                        filters = result.filters.ifEmpty { prev?.filters.orEmpty() },
                        searchField = result.searchField ?: prev?.searchField,
                        actressProfile = finalDisplayProfile ?: prev?.actressProfile,
                        page = resolvedPage,
                        isLoading = false
                    )
                }
                val shouldPersist = resolvedPage == 1 && queryParams.isEmpty()
                if (shouldPersist) {
                    pageCacheStore.putList(
                        PageCacheStore.channelKey(path, siteId),
                        label = label,
                        page = persistedResult
                    )
                }
                scheduleChannelCoverEnrichment(
                    siteId = siteId,
                    path = path,
                    label = label,
                    page = resolvedPage,
                    pageData = persistedResult,
                    persistToCache = shouldPersist
                )
                scheduleChannelActressAvatarEnrichment(
                    siteId = siteId,
                    path = path,
                    label = label,
                    page = resolvedPage,
                    pageData = persistedResult,
                    persistToCache = shouldPersist
                )
            }
            .onFailure { e ->
                val error = AppError.from(e)
                DiagnosticsMetrics.recordLoadFailure(error, siteId = siteId)
                var hadContent = false
                updateChannelState(siteId, path) { prev ->
                    hadContent = prev?.let { it.videos.isNotEmpty() || it.entries.isNotEmpty() } == true
                    (prev ?: CategoryPageState()).copy(isLoading = false, error = error)
                }
                if (hadContent) errorReporter.report(error)
            }
    }

    private fun scheduleCategoryCoverEnrichment(
        siteId: String,
        category: String,
        page: Int,
        pageData: CategoryPage,
        persistToCache: Boolean = page == 1
    ) {
        val resolver = coverResolver ?: return
        if (pageData.videos.isEmpty()) return
        val jobKey = "cat:$siteId:$category"
        coverEnrichJobs[jobKey]?.cancel()
        val originalIds = pageData.videos.map { it.id }
        coverEnrichJobs[jobKey] = scope.launch {
            if (siteId == DEFAULT_SITE_ID) {
                resolver.cacheKnown123AvCovers(pageData.videos)
            }
            val resolved = resolver.resolveCoverBatchProgressive(
                videos = pageData.videos,
                maxCount = LIST_COVER_ENRICH_CAP,
                allowSearchFallback = true
            ) { partial ->
                updateCategoryState(siteId, category) { prev ->
                    if (prev == null || prev.page != page || prev.videos.map { it.id } != originalIds) prev
                    else prev.copy(videos = partial)
                }
            }
            if (resolved != pageData.videos && persistToCache) {
                pageCacheStore.putList(
                    PageCacheStore.categoryKey(category, siteId),
                    label = null,
                    page = pageData.copy(videos = resolved)
                )
            }
        }
    }

    private fun scheduleChannelCoverEnrichment(
        siteId: String,
        path: String,
        label: String,
        page: Int,
        pageData: CategoryPage,
        persistToCache: Boolean = page == 1
    ) {
        val resolver = coverResolver ?: return
        if (pageData.videos.isEmpty()) return
        val jobKey = "ch:$siteId:$path"
        coverEnrichJobs[jobKey]?.cancel()
        val originalIds = pageData.videos.map { it.id }
        coverEnrichJobs[jobKey] = scope.launch {
            if (siteId == DEFAULT_SITE_ID) {
                resolver.cacheKnown123AvCovers(pageData.videos)
            }
            val resolved = resolver.resolveCoverBatchProgressive(
                videos = pageData.videos,
                maxCount = LIST_COVER_ENRICH_CAP,
                allowSearchFallback = true
            ) { partial ->
                updateChannelState(siteId, path) { prev ->
                    if (prev == null || prev.page != page || prev.videos.map { it.id } != originalIds) prev
                    else prev.copy(videos = partial)
                }
            }
            if (resolved != pageData.videos && persistToCache) {
                pageCacheStore.putList(
                    PageCacheStore.channelKey(path, siteId),
                    label = label,
                    page = pageData.copy(videos = resolved)
                )
            }
        }
    }

    private fun hasPendingLtxActressAvatars(state: CategoryPageState): Boolean {
        val ltxBaseUrl = actressResolver?.ltxBaseUrl().orEmpty()
        val profilePending = state.actressProfile?.let { profile ->
            !isPreferred123ActressAvatarUrl(profile.avatarUrl, ltxBaseUrl)
        } == true
        if (profilePending) return true
        return state.entries.any { entry ->
            isLtxIdolPath(entry.path) && (
                !isPreferred123ActressAvatarUrl(entry.avatarUrl, ltxBaseUrl) ||
                    entry.videos.isBlank() ||
                    entry.views.isBlank()
                )
        }
    }

    private fun isLtxIdolPath(path: String): Boolean {
        val clean = path.substringBefore('?').trim().lowercase()
        return clean.startsWith("/idol/") || clean.startsWith("/ja/idol/")
    }

    private data class LtxEntryEnrichment(
        val avatarUrl: String? = null,
        val videos: String = "",
        val views: String = "",
        val japaneseName: String = ""
    )

    private fun scheduleChannelActressAvatarEnrichment(
        siteId: String,
        path: String,
        label: String,
        page: Int,
        pageData: CategoryPage,
        persistToCache: Boolean
    ) {
        if (siteId != LTXJAV_SITE_ID) return
        val resolver = actressResolver
        val ltxBaseUrl = resolver?.ltxBaseUrl().orEmpty()
        val pendingProfile = if (resolver != null) {
            pageData.actressProfile?.takeIf {
                !isPreferred123ActressAvatarUrl(it.avatarUrl, ltxBaseUrl)
            }
        } else {
            null
        }
        val pendingEntries = if (pageData.isIndex || pageData.entries.isNotEmpty()) {
            pageData.entries.filter { entry ->
                isLtxIdolPath(entry.path) && (
                    (resolver != null && !isPreferred123ActressAvatarUrl(entry.avatarUrl, ltxBaseUrl)) ||
                        entry.videos.isBlank() ||
                        entry.views.isBlank()
                    )
            }
        } else {
            emptyList()
        }
        if (pendingProfile == null && pendingEntries.isEmpty()) return

        val jobKey = "actress:$siteId:$path"
        actressEnrichJobs[jobKey]?.cancel()
        val originalEntryPaths = pageData.entries.map { it.path }
        actressEnrichJobs[jobKey] = scope.launch {
            var updatedPage = pageData
            var anyPersistedChange = false

            if (pendingProfile != null && resolver != null) {
                val cleanPath = path.substringBefore('?').trim()
                if (!resolver.hasActiveNegativeMapping(cleanPath, pendingProfile.japaneseName, pendingProfile.name)) {
                    val match = runCatchingCancellable {
                        resolver.resolvePeerActress(
                            sourceSiteId = LTXJAV_SITE_ID,
                            sourcePath = cleanPath,
                            actressName = pendingProfile.name,
                            japaneseName = pendingProfile.japaneseName,
                            sourceAvatarUrl = pendingProfile.avatarUrl
                        )
                    }.getOrNull()
                    val avatar123 = match?.avatarUrl.orEmpty()
                    if (isPreferred123ActressAvatarUrl(avatar123, ltxBaseUrl)) {
                        upgradeChannelActressAvatar(siteId, path, avatar123)
                        upgradeFollowedAvatarIf123(
                            targetPath = cleanPath,
                            name = pendingProfile.name,
                            jaName = pendingProfile.japaneseName.ifBlank { match?.japaneseName.orEmpty() },
                            avatarUrl123 = avatar123,
                            ltxBaseUrl = ltxBaseUrl,
                            peerSiteId = match?.siteId.orEmpty(),
                            peerPath = match?.path.orEmpty()
                        )
                        updatedPage = updatedPage.copy(
                            actressProfile = pendingProfile.copy(avatarUrl = avatar123)
                        )
                    }
                }
            }

            if (pendingEntries.isNotEmpty()) {
                val ltxSite = siteProvider(LTXJAV_SITE_ID)
                val semaphore = Semaphore(CHANNEL_ACTRESS_AVATAR_CONCURRENCY)
                val enrichedByPath = ConcurrentHashMap<String, LtxEntryEnrichment>()
                coroutineScope {
                    pendingEntries.map { entry ->
                        async {
                            semaphore.withPermit {
                                val cleanEntryPath = entry.path.substringBefore('?').trim()
                                val cachedIdolPage = runCatchingCancellable {
                                    pageCacheStore.getList(PageCacheStore.channelKey(cleanEntryPath, LTXJAV_SITE_ID))
                                }.getOrNull()?.first?.page
                                val cachedIdolProfile = cachedIdolPage?.actressProfile

                                var resolvedVideos = entry.videos.ifBlank { cachedIdolProfile?.videos.orEmpty() }
                                var resolvedViews = entry.views.ifBlank { cachedIdolProfile?.views.orEmpty() }
                                val existingMapping = resolver?.findCachedMapping(
                                    sitePath = cleanEntryPath,
                                    japaneseName = entry.japaneseName,
                                    name = entry.name
                                )
                                var resolvedName = existingMapping?.displayName?.ifBlank { entry.name } ?: entry.name
                                var jaName = entry.japaneseName.ifBlank {
                                    existingMapping?.let {
                                        it.japaneseDisplayName.ifBlank { it.normalizedJapaneseName }
                                    }.orEmpty()
                                }.ifBlank {
                                    cachedIdolProfile?.japaneseName.orEmpty()
                                }

                                val needsStatsFetch = cachedIdolPage == null &&
                                    (resolvedVideos.isBlank() || resolvedViews.isBlank())
                                val needsJaFetch = resolver != null &&
                                    !resolver.hasActiveNegativeMapping(cleanEntryPath, entry.japaneseName, entry.name) &&
                                    jaName.isBlank() &&
                                    existingMapping?.site123avPath.isNullOrBlank()
                                if (needsStatsFetch || needsJaFetch) {
                                    val fetchedPage = runCatchingCancellable {
                                        val loader = actressPageLoader
                                        if (loader != null) {
                                            loader.load(
                                                siteId = LTXJAV_SITE_ID,
                                                path = cleanEntryPath,
                                                label = entry.name,
                                                name = entry.name
                                            )
                                        } else {
                                            ltxSite.fetchByPath(cleanEntryPath, entry.name, page = 1)
                                        }
                                    }.getOrNull()
                                    val fetchedProfile = fetchedPage?.actressProfile
                                    if (fetchedProfile != null) {
                                        resolvedName = fetchedProfile.name.ifBlank { resolvedName }
                                        jaName = jaName.ifBlank { fetchedProfile.japaneseName }
                                        resolvedVideos = resolvedVideos.ifBlank { fetchedProfile.videos }
                                        resolvedViews = resolvedViews.ifBlank { fetchedProfile.views }
                                    }
                                    // 加载器已负责有意义页面的缓存写回；无加载器回退时保持原有写回逻辑
                                    if (actressPageLoader == null && fetchedPage != null &&
                                        (fetchedPage.actressProfile != null || fetchedPage.videos.isNotEmpty())
                                    ) {
                                        runCatchingCancellable {
                                            pageCacheStore.putList(
                                                PageCacheStore.channelKey(cleanEntryPath, LTXJAV_SITE_ID),
                                                label = entry.name,
                                                page = fetchedPage
                                            )
                                        }
                                    }
                                }

                                var resolvedFinalAvatar: String? = null
                                if (resolver != null &&
                                    !isPreferred123ActressAvatarUrl(entry.avatarUrl, ltxBaseUrl) &&
                                    !resolver.hasActiveNegativeMapping(cleanEntryPath, jaName, resolvedName)
                                ) {
                                    val match = runCatchingCancellable {
                                        resolver.resolvePeerActress(
                                            sourceSiteId = LTXJAV_SITE_ID,
                                            sourcePath = cleanEntryPath,
                                            actressName = resolvedName,
                                            japaneseName = jaName,
                                            sourceAvatarUrl = entry.avatarUrl
                                        )
                                    }.getOrNull()
                                    val avatar123 = match?.avatarUrl.orEmpty()
                                    if (isPreferred123ActressAvatarUrl(avatar123, ltxBaseUrl)) {
                                        if (isLtxActressAvatarUrl(entry.avatarUrl, ltxBaseUrl) && entry.avatarUrl != avatar123) {
                                            onEvictLtxAvatar(entry.avatarUrl)
                                        }
                                        jaName = jaName.ifBlank { match?.japaneseName.orEmpty() }
                                        upgradeFollowedAvatarIf123(
                                            targetPath = cleanEntryPath,
                                            name = resolvedName,
                                            jaName = jaName,
                                            avatarUrl123 = avatar123,
                                            ltxBaseUrl = ltxBaseUrl,
                                            peerSiteId = match?.siteId.orEmpty(),
                                            peerPath = match?.path.orEmpty()
                                        )
                                        rawEntryAvatars["$siteId|${entry.path}"] = avatar123
                                        resolvedFinalAvatar = actressOverrideRepository?.let { repo ->
                                            runCatchingCancellable {
                                                repo.resolvePreferredAvatar(
                                                    siteId = siteId,
                                                    sitePath = entry.path,
                                                    name = resolvedName,
                                                    japaneseName = jaName,
                                                    baseAvatarUrl = avatar123
                                                )
                                            }.getOrNull()
                                        } ?: avatar123
                                    }
                                }

                                val enrichment = LtxEntryEnrichment(
                                    avatarUrl = resolvedFinalAvatar,
                                    videos = resolvedVideos,
                                    views = resolvedViews,
                                    japaneseName = jaName
                                )
                                val hasAnyChange = (enrichment.avatarUrl != null && enrichment.avatarUrl != entry.avatarUrl) ||
                                    (enrichment.videos.isNotBlank() && enrichment.videos != entry.videos) ||
                                    (enrichment.views.isNotBlank() && enrichment.views != entry.views) ||
                                    (enrichment.japaneseName.isNotBlank() && enrichment.japaneseName != entry.japaneseName)
                                if (!hasAnyChange) return@withPermit

                                enrichedByPath[entry.path] = enrichment
                                anyPersistedChange = true
                                updateChannelState(siteId, path) { prev ->
                                    if (prev == null || prev.page != page || prev.entries.map { it.path } != originalEntryPaths) {
                                        prev
                                    } else {
                                        val nextEntries = applyEntryEnrichments(prev.entries, enrichedByPath)
                                        if (nextEntries == prev.entries) prev else prev.copy(entries = nextEntries)
                                    }
                                }
                            }
                        }
                    }.awaitAll()
                }
                if (enrichedByPath.isNotEmpty()) {
                    updatedPage = updatedPage.copy(
                        entries = applyEntryEnrichments(updatedPage.entries, enrichedByPath)
                    )
                }
            }

            if (anyPersistedChange && persistToCache) {
                val latestState = _channelPagesBySite.value[channelStateKey(siteId, path)]
                val toPersist = if (latestState != null && latestState.page == page) {
                    latestState.toCategoryPageSnapshot(siteId)
                } else {
                    updatedPage
                }
                runCatchingCancellable {
                    pageCacheStore.putList(
                        PageCacheStore.channelKey(path, siteId),
                        label = label,
                        page = toPersist
                    )
                }
            }
        }
    }

    private inline fun updateCategoryState(
        siteId: String,
        category: String,
        transform: (CategoryPageState?) -> CategoryPageState?
    ) {
        val siteMap = categoryPagesBySite.getOrPut(siteId) { ConcurrentHashMap() }
        val updated = transform(siteMap[category]) ?: return
        siteMap[category] = updated
        val snapshot = siteMap.toMap()
        _categoryPagesBySite.update { states -> states + (siteId to snapshot) }
        if (siteId == _activeSiteId.value) {
            _categoryPages.value = snapshot
        }
    }

    private inline fun updateChannelState(
        siteId: String,
        path: String,
        transform: (CategoryPageState?) -> CategoryPageState?
    ) {
        val key = channelStateKey(siteId, path)
        _channelPagesBySite.update { states ->
            val next = transform(states[key]) ?: return@update states
            states + (key to next)
        }
        if (siteId == _activeSiteId.value) {
            _channelPages.value = buildSiteChannelProjection(siteId, _channelPagesBySite.value)
        }
    }

    private fun buildSiteChannelProjection(
        siteId: String,
        all: Map<String, CategoryPageState>
    ): Map<String, CategoryPageState> {
        val prefix = "$siteId|"
        val result = linkedMapOf<String, CategoryPageState>()
        all.forEach { (k, v) ->
            if (k.startsWith(prefix)) {
                result[k.removePrefix(prefix)] = v
            }
        }
        return result
    }

    /** 分类/栏目列表中的条目，供详情页先用列表数据即时渲染 */
    fun cachedVideo(videoId: String, siteId: String? = null): Video? {
        if (!siteId.isNullOrBlank()) {
            val siteCats = categoryPagesBySite[siteId]?.values.orEmpty()
            siteCats.asSequence().flatMap { it.videos.asSequence() }
                .firstOrNull { it.id == videoId }
                ?.let { return it }
            val prefix = "$siteId|"
            _channelPagesBySite.value.entries.asSequence()
                .filter { it.key.startsWith(prefix) }
                .flatMap { it.value.videos.asSequence() }
                .firstOrNull { it.id == videoId }
                ?.let { return it }
            return null
        }

        return _categoryPages.value.values.asSequence().flatMap { it.videos.asSequence() }
            .firstOrNull { it.id == videoId }
            ?: _channelPagesBySite.value.values.asSequence().flatMap { it.videos.asSequence() }
                .firstOrNull { it.id == videoId }
    }

    private fun mergeActressProfile(
        incoming: ActressProfile?,
        previous: ActressProfile?,
        ltxBaseUrl: String
    ): ActressProfile? {
        if (incoming == null) return previous
        if (previous == null) return incoming
        val mergedJa = incoming.japaneseName.ifBlank { previous.japaneseName }
        val mergedAvatar = when {
            isPreferred123ActressAvatarUrl(incoming.avatarUrl, ltxBaseUrl) -> incoming.avatarUrl
            isPreferred123ActressAvatarUrl(previous.avatarUrl, ltxBaseUrl) -> {
                if (isLtxActressAvatarUrl(incoming.avatarUrl, ltxBaseUrl)) {
                    onEvictLtxAvatar(incoming.avatarUrl)
                }
                previous.avatarUrl
            }
            else -> incoming.avatarUrl.ifBlank { previous.avatarUrl }
        }
        return if (mergedJa == incoming.japaneseName && mergedAvatar == incoming.avatarUrl) {
            incoming
        } else {
            incoming.copy(japaneseName = mergedJa, avatarUrl = mergedAvatar)
        }
    }

    private suspend fun upgradeFollowedAvatarIf123(
        targetPath: String,
        name: String,
        jaName: String,
        avatarUrl123: String,
        ltxBaseUrl: String,
        peerSiteId: String = "",
        peerPath: String = ""
    ) {
        if (!isPreferred123ActressAvatarUrl(avatarUrl123, ltxBaseUrl)) return
        val dao = followedActressDao ?: return
        val followedList = runCatchingCancellable { dao.getAll() }.getOrDefault(emptyList())
        val cleanPath = targetPath.substringBefore('?').trim()
        val matched = followedList.firstOrNull { entity ->
            entity.toModel().matches(cleanPath, jaName, name)
        } ?: return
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

    private fun applyEntryEnrichments(
        entries: List<IndexEntry>,
        enrichments: Map<String, LtxEntryEnrichment>
    ): List<IndexEntry> {
        var changed = false
        val updated = entries.map { item ->
            val info = enrichments[item.path] ?: return@map item
            val nextAvatar = info.avatarUrl?.takeIf { it.isNotBlank() } ?: item.avatarUrl
            val nextVideos = item.videos.ifBlank { info.videos }
            val nextViews = item.views.ifBlank { info.views }
            val nextJa = item.japaneseName.ifBlank { info.japaneseName }
            if (nextAvatar != item.avatarUrl ||
                nextVideos != item.videos ||
                nextViews != item.views ||
                nextJa != item.japaneseName
            ) {
                changed = true
                item.copy(
                    avatarUrl = nextAvatar,
                    videos = nextVideos,
                    views = nextViews,
                    japaneseName = nextJa
                )
            } else {
                item
            }
        }
        return if (changed) updated else entries
    }

    private suspend fun applyEntryOverridesAndLocalNames(
        siteId: String,
        entries: List<IndexEntry>
    ): List<IndexEntry> {
        if (entries.isEmpty()) return entries
        val ltxBaseUrl = actressResolver?.ltxBaseUrl().orEmpty()
        val followedList = runCatchingCancellable {
            followedActressDao?.getAll().orEmpty()
        }.getOrDefault(emptyList())
        val overrideRepo = actressOverrideRepository
        var changed = false
        val updated = entries.map { entry ->
            if (extractActressSlugFromPath(entry.path) == null) return@map entry
            val rawKey = "$siteId|${entry.path}"
            if (!ActressAvatarStore.isLocalFileAvatarUrl(entry.avatarUrl) && entry.avatarUrl.isNotBlank()) {
                val prevRaw = rawEntryAvatars[rawKey].orEmpty()
                if (prevRaw.isBlank() ||
                    (isPreferred123ActressAvatarUrl(entry.avatarUrl, ltxBaseUrl) &&
                        !isPreferred123ActressAvatarUrl(prevRaw, ltxBaseUrl))
                ) {
                    rawEntryAvatars[rawKey] = entry.avatarUrl
                }
            }
            val baseAvatar = if (ActressAvatarStore.isLocalFileAvatarUrl(entry.avatarUrl)) {
                rawEntryAvatars[rawKey].orEmpty()
            } else {
                entry.avatarUrl
            }
            val cleanPath = entry.path.substringBefore('?').trim()
            val cachedIdolProfile = if (siteId == LTXJAV_SITE_ID &&
                (entry.videos.isBlank() || entry.views.isBlank() || entry.japaneseName.isBlank())
            ) {
                runCatchingCancellable {
                    pageCacheStore.getList(PageCacheStore.channelKey(cleanPath, LTXJAV_SITE_ID))
                }.getOrNull()?.first?.page?.actressProfile
            } else {
                null
            }
            val nextVideos = entry.videos.ifBlank { cachedIdolProfile?.videos.orEmpty() }
            val nextViews = entry.views.ifBlank { cachedIdolProfile?.views.orEmpty() }
            val followedMatch = followedList.firstOrNull { entity ->
                entity.toModel().matches(cleanPath, entry.japaneseName, entry.name)
            }
            val mappingMatch = if (entry.japaneseName.isBlank() ||
                !isPreferred123ActressAvatarUrl(baseAvatar, ltxBaseUrl)
            ) {
                actressResolver?.findCachedMapping(
                    sitePath = cleanPath,
                    japaneseName = entry.japaneseName,
                    name = entry.name
                )
            } else {
                null
            }
            val nextJa = entry.japaneseName.ifBlank {
                cachedIdolProfile?.japaneseName.orEmpty().ifBlank {
                    followedMatch?.japaneseName.orEmpty().ifBlank {
                        mappingMatch?.let {
                            it.japaneseDisplayName.ifBlank { it.normalizedJapaneseName }
                        }.orEmpty()
                    }
                }
            }
            val resolved123OrBase = if (isPreferred123ActressAvatarUrl(baseAvatar, ltxBaseUrl)) {
                baseAvatar
            } else {
                val mapped123 = mappingMatch?.avatarUrl?.takeIf {
                    isPreferred123ActressAvatarUrl(it, ltxBaseUrl)
                }.orEmpty().ifBlank {
                    followedMatch?.avatarUrl?.takeIf {
                        !ActressAvatarStore.isLocalFileAvatarUrl(it) &&
                            isPreferred123ActressAvatarUrl(it, ltxBaseUrl)
                    }.orEmpty()
                }
                mapped123.ifBlank { baseAvatar }
            }
            if (resolved123OrBase.isNotBlank() && !ActressAvatarStore.isLocalFileAvatarUrl(resolved123OrBase)) {
                rawEntryAvatars[rawKey] = resolved123OrBase
            }
            val finalAvatar = overrideRepo?.let { repo ->
                runCatchingCancellable {
                    repo.resolvePreferredAvatar(
                        siteId = siteId,
                        sitePath = entry.path,
                        name = entry.name,
                        japaneseName = nextJa,
                        baseAvatarUrl = resolved123OrBase
                    )
                }.getOrNull()
            } ?: resolved123OrBase
            if (finalAvatar != entry.avatarUrl ||
                nextJa != entry.japaneseName ||
                nextVideos != entry.videos ||
                nextViews != entry.views
            ) {
                changed = true
                entry.copy(
                    avatarUrl = finalAvatar,
                    japaneseName = nextJa,
                    videos = nextVideos,
                    views = nextViews
                )
            } else {
                entry
            }
        }
        return if (changed) updated else entries
    }

    private suspend fun applyPreferred123ActressAvatars(
        siteId: String,
        path: String,
        page: CategoryPage
    ): CategoryPage {
        val ltxBaseUrl = actressResolver?.ltxBaseUrl().orEmpty()
        val followedList = runCatchingCancellable {
            followedActressDao?.getAll().orEmpty()
        }.getOrDefault(emptyList())

        if (siteId == DEFAULT_SITE_ID) {
            page.actressProfile?.let { profile ->
                if (isPreferred123ActressAvatarUrl(profile.avatarUrl, ltxBaseUrl)) {
                    actressResolver?.upgradeKnownMappingAvatar(path, profile.japaneseName, profile.avatarUrl, profile.name)
                    upgradeFollowedAvatarIf123(path, profile.name, profile.japaneseName, profile.avatarUrl, ltxBaseUrl)
                }
            }
            if (page.isIndex && page.entries.isNotEmpty()) {
                page.entries.forEach { entry ->
                    if (isPreferred123ActressAvatarUrl(entry.avatarUrl, ltxBaseUrl)) {
                        actressResolver?.upgradeKnownMappingAvatar(entry.path, entry.japaneseName, entry.avatarUrl, entry.name)
                        upgradeFollowedAvatarIf123(entry.path, entry.name, entry.japaneseName, entry.avatarUrl, ltxBaseUrl)
                    }
                }
                val overriddenEntries = applyEntryOverridesAndLocalNames(siteId, page.entries)
                if (overriddenEntries != page.entries) {
                    return page.copy(entries = overriddenEntries)
                }
            }
            return page
        }

        if (siteId != LTXJAV_SITE_ID) return page

        fun findFollowed123Avatar(targetPath: String, name: String, jaName: String): String {
            val cleanPath = targetPath.substringBefore('?').trim()
            val hit = followedList.firstOrNull { entity ->
                isPreferred123ActressAvatarUrl(entity.avatarUrl, ltxBaseUrl) &&
                    !ActressAvatarStore.isLocalFileAvatarUrl(entity.avatarUrl) &&
                    entity.toModel().matches(cleanPath, jaName, name)
            }
            return hit?.avatarUrl.orEmpty()
        }

        suspend fun findCachedChannel123Avatar(targetPath: String): String {
            val cleanPath = targetPath.substringBefore('?').trim()
            if (cleanPath.isBlank()) return ""
            val cachedUrl = runCatchingCancellable {
                pageCacheStore.getList(PageCacheStore.channelKey(cleanPath, LTXJAV_SITE_ID))
            }.getOrNull()?.first?.page?.actressProfile?.avatarUrl.orEmpty()
            return cachedUrl.takeIf {
                isPreferred123ActressAvatarUrl(it, ltxBaseUrl) &&
                    !ActressAvatarStore.isLocalFileAvatarUrl(it)
            }.orEmpty()
        }

        var updatedProfile = page.actressProfile
        if (updatedProfile != null && !isPreferred123ActressAvatarUrl(updatedProfile.avatarUrl, ltxBaseUrl)) {
            val mapped123 = actressResolver?.findCached123Avatar(
                sitePath = path,
                name = updatedProfile.name,
                japaneseName = updatedProfile.japaneseName
            ).orEmpty().ifBlank {
                findFollowed123Avatar(path, updatedProfile.name, updatedProfile.japaneseName)
            }.ifBlank {
                findCachedChannel123Avatar(path)
            }
            if (isPreferred123ActressAvatarUrl(mapped123, ltxBaseUrl)) {
                if (isLtxActressAvatarUrl(updatedProfile.avatarUrl, ltxBaseUrl)) {
                    onEvictLtxAvatar(updatedProfile.avatarUrl)
                }
                updatedProfile = updatedProfile.copy(avatarUrl = mapped123)
            }
        }

        val updatedEntries = if (page.entries.isNotEmpty()) {
            val upgraded123 = page.entries.map { entry ->
                if (!isLtxIdolPath(entry.path) || isPreferred123ActressAvatarUrl(entry.avatarUrl, ltxBaseUrl)) {
                    entry
                } else {
                    val mapped123 = actressResolver?.findCached123Avatar(
                        sitePath = entry.path,
                        name = entry.name,
                        japaneseName = entry.japaneseName
                    ).orEmpty().ifBlank {
                        findFollowed123Avatar(entry.path, entry.name, entry.japaneseName)
                    }.ifBlank {
                        findCachedChannel123Avatar(entry.path)
                    }
                    if (isPreferred123ActressAvatarUrl(mapped123, ltxBaseUrl)) {
                        if (isLtxActressAvatarUrl(entry.avatarUrl, ltxBaseUrl)) {
                            onEvictLtxAvatar(entry.avatarUrl)
                        }
                        rawEntryAvatars["$siteId|${entry.path}"] = mapped123
                        entry.copy(avatarUrl = mapped123)
                    } else {
                        entry
                    }
                }
            }
            applyEntryOverridesAndLocalNames(siteId, upgraded123)
        } else {
            page.entries
        }

        return if (updatedProfile != page.actressProfile || updatedEntries != page.entries) {
            page.copy(actressProfile = updatedProfile, entries = updatedEntries)
        } else {
            page
        }
    }

    private fun normalizeSiteId(siteId: String): String =
        siteId.trim().ifBlank { DEFAULT_SITE_ID }

    /** 获取当前创作者分栏页的原始基础资料（不含自定义头像与 TPDB 覆盖），用于编辑/恢复 */
    fun rawChannelActressProfile(siteId: String, path: String): ActressProfile? {
        val key = channelStateKey(normalizeSiteId(siteId), path)
        return rawChannelActressProfiles[key] ?: _channelPagesBySite.value[key]?.actressProfile
    }

    /** 备份导入覆盖/头像后刷新内存中所有已加载的创作者资料与索引头像（无需重新联网或冷启动）。 */
    suspend fun reapplyAllLoadedActressOverrides() {
        val repo = actressOverrideRepository ?: return
        _channelPagesBySite.value.toList().forEach { (chKey, chState) ->
            val chSite = chKey.substringBefore('|')
            val chPath = chKey.substringAfter('|')
            val baseProfile = rawChannelActressProfiles[chKey] ?: chState.actressProfile
            val mergedProfile = if (baseProfile != null) {
                runCatchingCancellable { repo.applyOverride(chSite, chPath, baseProfile) }.getOrNull()
            } else {
                null
            }
            val refreshedEntries = if (chState.entries.any { extractActressSlugFromPath(it.path) != null }) {
                applyEntryOverridesAndLocalNames(chSite, chState.entries)
            } else {
                chState.entries
            }
            val profileChanged = mergedProfile != null && mergedProfile != chState.actressProfile
            val entriesChanged = refreshedEntries != chState.entries
            if (profileChanged || entriesChanged) {
                updateChannelState(chSite, chPath) { prev ->
                    prev?.copy(
                        actressProfile = if (profileChanged) mergedProfile else prev.actressProfile,
                        entries = refreshedEntries
                    )
                }
            }
        }
    }

    /** 重新将本地 ActressOverrideEntity 合并到指定频道页，并同步刷新已加载索引页的创作者头像 */
    suspend fun reapplyChannelActressOverride(siteId: String, path: String) {
        val targetSite = normalizeSiteId(siteId)
        val key = channelStateKey(targetSite, path)
        val baseProfile = rawChannelActressProfiles[key]
            ?: _channelPagesBySite.value[key]?.actressProfile
        if (baseProfile != null) {
            val merged = actressOverrideRepository?.let { repo ->
                runCatchingCancellable { repo.applyOverride(targetSite, path, baseProfile) }.getOrNull()
            } ?: baseProfile
            updateChannelState(targetSite, path) { prev ->
                prev?.copy(actressProfile = merged)
            }
        }
        if (actressOverrideRepository != null) {
            _channelPagesBySite.value.entries.toList().forEach { (chKey, chState) ->
                if (chState.entries.any { extractActressSlugFromPath(it.path) != null }) {
                    val chSite = chKey.substringBefore('|')
                    val chPath = chKey.substringAfter('|')
                    val refreshed = applyEntryOverridesAndLocalNames(chSite, chState.entries)
                    if (refreshed != chState.entries) {
                        updateChannelState(chSite, chPath) { prev ->
                            prev?.copy(entries = refreshed)
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val LIST_STALE_MS = 60L * 60_000L
        private const val MAX_LAST_PAGE_PROBES = 8
        private const val MAX_EXACT_MATCH_PAGES = 15
        private const val EXACT_MATCH_CONCURRENCY = 4
        private const val DEFAULT_ACTRESS_SEARCH_KEY = "q"
        private const val LIST_COVER_ENRICH_CAP = 32
        private const val CHANNEL_ACTRESS_AVATAR_CONCURRENCY = 2

        fun channelStateKey(siteId: String, path: String): String =
            "${siteId.trim().ifBlank { DEFAULT_SITE_ID }}|$path"
    }
}

private fun CategoryPageState.toCategoryPageSnapshot(siteId: String): CategoryPage = CategoryPage(
    videos = videos,
    pagination = pagination,
    totalCount = totalCount,
    totalCountText = totalCountText,
    entries = entries,
    isIndex = isIndex,
    filters = filters,
    searchField = searchField,
    actressProfile = actressProfile,
    siteId = siteId
)

private fun CachedListPage.toState(cachedAt: Long): CategoryPageState = CategoryPageState(
    videos = page.videos,
    entries = page.entries,
    pagination = page.pagination,
    totalCount = page.totalCount,
    totalCountText = page.totalCountText,
    isIndex = page.isIndex,
    filters = page.filters,
    searchField = page.searchField,
    actressProfile = page.actressProfile,
    page = 1,
    isLoading = false,
    diskCachedAt = cachedAt
)
