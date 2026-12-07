package com.av123.video.ui.screens.followed

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.av123.video.data.crosssite.CrossSiteActressResolver
import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.repository.FollowGroupEditResult
import com.av123.video.data.repository.FollowedActress
import com.av123.video.data.repository.FollowedActressFeed
import com.av123.video.data.repository.FollowedActressGroup
import com.av123.video.data.repository.FollowedActressGroupItem
import com.av123.video.data.repository.FollowedActressRepository
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoDataSource
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.isPreferred123ActressAvatarUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** “我的关注”二级页面筛选范围：全部 / 未分组 / 指定分组 */
sealed interface FollowedFilter {
    data object All : FollowedFilter
    data object Ungrouped : FollowedFilter
    data class Group(val groupId: Long) : FollowedFilter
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
 * - 进入页面优先展示本地持久化缓存，不自动对已有缓存发网络请求；仅尚未缓存过的新关注演员首次自动拉取一次；
 * - 支持全量或按当前分组手动刷新（右上角按钮 / 下拉刷新），刷新完成后回写本地缓存。
 */
class FollowedViewModel(
    private val followedActressRepository: FollowedActressRepository,
    private val siteRegistry: SiteRegistry,
    private val preferredSiteId: String = DEFAULT_SITE_ID,
    private val coverResolver: CrossSiteCoverResolver? = null,
    injectedScope: CoroutineScope? = null,
    private val crossSiteActressResolver: CrossSiteActressResolver? = null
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

    val actresses: StateFlow<List<FollowedActress>> =
        followedActressRepository.actresses.stateIn(
            scope = vmScope,
            started = SharingStarted.WhileSubscribed(5_000L),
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

    private val _feeds = MutableStateFlow<Map<String, ActressFeedState>>(emptyMap())
    val feeds: StateFlow<Map<String, ActressFeedState>> = _feeds.asStateFlow()

    private val _isPullRefreshing = MutableStateFlow(false)
    val isPullRefreshing: StateFlow<Boolean> = _isPullRefreshing.asStateFlow()

    private val _refreshFinishTick = MutableStateFlow(0L)
    val refreshFinishTick: StateFlow<Long> = _refreshFinishTick.asStateFlow()

    /** 已经完成过首次补拉（或已存在本地缓存）的演员 path，避免进入页面重复请求 */
    private val initialSyncHandled = mutableSetOf<String>()
    private val avatarUpgradeAttempted = mutableSetOf<String>()
    private val activeFetchJobs = mutableMapOf<String, Job>()
    private val fetchLock = Semaphore(MAX_CONCURRENCY)
    private val coverEnrichJobs = mutableMapOf<String, Job>()
    private var pullRefreshJob: Job? = null

    init {
        vmScope.launch {
            combine(
                followedActressRepository.actresses,
                followedActressRepository.feeds
            ) { list, cachedFeeds -> list to cachedFeeds }
                .collect { (list, cachedFeeds) ->
                    val currentPaths = list.mapTo(HashSet()) { it.path }
                    initialSyncHandled.retainAll(currentPaths)
                    avatarUpgradeAttempted.removeAll { key -> key.substringBefore('|') !in currentPaths }

                    val cachedByPath = buildMap<String, FollowedActressFeed> {
                        cachedFeeds.groupBy { it.actressPath }.forEach { (path, entries) ->
                            val actress = list.firstOrNull { it.path == path }
                            val targetSite = actress?.let { preferredSiteAndPath(it).first }
                            val preferred = entries.firstOrNull { it.siteId == targetSite }
                                ?: entries.maxByOrNull { it.updatedAt }
                            if (preferred != null) {
                                val upgradedVideos = coverResolver?.let { resolver ->
                                    runCatchingCancellable { resolver.applyCachedCovers(preferred.videos) }.getOrNull()
                                } ?: preferred.videos
                                put(path, if (upgradedVideos == preferred.videos) preferred else preferred.copy(videos = upgradedVideos))
                            }
                        }
                    }

                    _feeds.update { prev ->
                        buildMap {
                            list.forEach { actress ->
                                val existing = prev[actress.path]
                                val cached = cachedByPath[actress.path]
                                when {
                                    existing?.loading == true -> put(actress.path, existing)
                                    cached != null && (existing == null || existing.videos.isEmpty()) ->
                                        put(
                                            actress.path,
                                            ActressFeedState(
                                                videos = cached.videos,
                                                loading = false,
                                                error = false
                                            )
                                        )
                                    existing != null -> put(actress.path, existing)
                                }
                            }
                        }
                    }

                    list.forEach { actress ->
                        if (initialSyncHandled.add(actress.path)) {
                            if (!cachedByPath.containsKey(actress.path)) {
                                loadActress(actress)
                            }
                        }
                        scheduleAvatarUpgradeIfNeeded(actress)
                    }
                }
        }
    }

    /** 按筛选范围过滤关注创作者列表 */
    fun filterActresses(
        filter: FollowedFilter,
        list: List<FollowedActress> = actresses.value,
        memberMap: Map<String, Set<Long>> = memberships.value
    ): List<FollowedActress> = when (filter) {
        FollowedFilter.All -> list
        FollowedFilter.Ungrouped -> list.filter { memberMap[it.path].isNullOrEmpty() }
        is FollowedFilter.Group -> list.filter { filter.groupId in memberMap[it.path].orEmpty() }
    }

    /** 手动刷新：默认刷新全部，可传入当前分组内的创作者做局部刷新 */
    fun refresh(targets: List<FollowedActress> = actresses.value) {
        if (targets.isEmpty()) return
        pullRefreshJob?.cancel()
        _isPullRefreshing.value = true
        val startMs = System.currentTimeMillis()
        val jobs = targets.map { actress ->
            initialSyncHandled.add(actress.path)
            coverEnrichJobs.remove(actress.path)?.cancel()
            loadActress(actress)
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
        refresh(filterActresses(filter))
    }

    /** 单个分区失败重试 */
    fun retry(path: String) {
        actresses.value.firstOrNull { it.path == path }?.let { loadActress(it) }
    }

    fun unfollow(path: String, japaneseName: String = "") {
        activeFetchJobs.remove(path)?.cancel()
        coverEnrichJobs.remove(path)?.cancel()
        initialSyncHandled.remove(path)
        avatarUpgradeAttempted.removeAll { it.substringBefore('|') == path }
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
        vmScope.launch {
            followedActressRepository.deleteGroup(groupId)
        }
    }

    fun replaceActressGroups(actressPath: String, targetGroupIds: Set<Long>, japaneseName: String = "") {
        vmScope.launch {
            followedActressRepository.replaceActressGroups(actressPath, targetGroupIds, japaneseName)
        }
    }

    fun preferredSiteAndPath(actress: FollowedActress): Pair<String, String> {
        val altPath = actress.pathForSite(preferredSiteId)
        return if (!altPath.isNullOrBlank()) {
            preferredSiteId to altPath
        } else {
            actress.primarySiteId.ifBlank { DEFAULT_SITE_ID } to actress.path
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
                existingMapping?.normalizedJapaneseName.orEmpty()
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

    private fun loadActress(actress: FollowedActress): Job {
        activeFetchJobs.remove(actress.path)?.cancel()
        coverEnrichJobs.remove(actress.path)?.cancel()
        _feeds.update { current ->
            current + (actress.path to (current[actress.path] ?: ActressFeedState())
                .copy(loading = true, error = false))
        }
        val (targetSiteId, targetPath) = preferredSiteAndPath(actress)
        val job = vmScope.launch {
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
            _feeds.update { current ->
                val previous = current[actress.path]
                current + (actress.path to result.fold(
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
                ))
            }
            if (result.isSuccess) {
                runCatchingCancellable {
                    followedActressRepository.saveFeed(
                        actressPath = actress.path,
                        siteId = targetSiteId,
                        videos = preResolvedVideos.orEmpty()
                    )
                }
            }
            val resolver = coverResolver
            if (resolver != null && !preResolvedVideos.isNullOrEmpty()) {
                scheduleCoverEnrichment(actress.path, targetSiteId, preResolvedVideos, resolver)
            }
        }
        activeFetchJobs[actress.path] = job
        return job
    }

    private fun scheduleCoverEnrichment(
        actressPath: String,
        targetSiteId: String,
        videos: List<Video>,
        resolver: CrossSiteCoverResolver
    ) {
        coverEnrichJobs.remove(actressPath)?.cancel()
        val originalIds = videos.map { it.id }
        coverEnrichJobs[actressPath] = vmScope.launch {
            val resolved = runCatchingCancellable {
                resolver.resolveCoverBatchProgressive(
                    videos = videos,
                    maxCount = COVER_ENRICH_CAP,
                    allowSearchFallback = true
                ) { partial ->
                    updateActressFeedVideos(actressPath, originalIds, partial)
                }
            }.getOrNull()
            if (resolved != null && resolved != videos) {
                updateActressFeedVideos(actressPath, originalIds, resolved)
                runCatchingCancellable {
                    followedActressRepository.saveFeed(actressPath, targetSiteId, resolved)
                }
            }
        }
    }

    private fun updateActressFeedVideos(
        actressPath: String,
        expectedIds: List<String>,
        updatedVideos: List<Video>
    ) {
        _feeds.update { current ->
            val existing = current[actressPath] ?: return@update current
            if (existing.videos.map { it.id } != expectedIds) return@update current
            current + (actressPath to existing.copy(videos = updatedVideos))
        }
    }

    private companion object {
        const val MAX_CONCURRENCY = 4
        const val COVER_ENRICH_CAP = 24
        const val MIN_REFRESH_INDICATOR_MS = 600L
    }
}
