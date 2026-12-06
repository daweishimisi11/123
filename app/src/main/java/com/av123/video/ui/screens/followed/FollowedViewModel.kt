package com.av123.video.ui.screens.followed

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.av123.video.data.crosssite.CrossSiteCoverResolver
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.repository.FollowedActress
import com.av123.video.data.repository.FollowedActressRepository
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.SiteConfigBundle
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoDataSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** 单个关注演员“新片”分区状态：拉取其个人页第一页视频 */
@Immutable
data class ActressFeedState(
    val videos: List<Video> = emptyList(),
    val loading: Boolean = false,
    val error: Boolean = false
)

/**
 * “我的关注”页 ViewModel：
 * 关注列表来自本地 Room；每位演员的新片在进入页面时并发拉取个人页第一页
 * （[MAX_CONCURRENCY] 路并发，避免关注很多时打爆站点），单个演员失败只在该分区
 * 显示重试，不影响其他演员。
 */
class FollowedViewModel(
    private val followedActressRepository: FollowedActressRepository,
    private val siteRegistry: SiteRegistry,
    private val preferredSiteId: String = DEFAULT_SITE_ID,
    private val coverResolver: CrossSiteCoverResolver? = null
) : ViewModel() {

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
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList()
        )

    private val _feeds = MutableStateFlow<Map<String, ActressFeedState>>(emptyMap())
    val feeds: StateFlow<Map<String, ActressFeedState>> = _feeds.asStateFlow()

    /** 已自动加载过的演员 path，避免重组/回页面时重复拉取 */
    private val loaded = mutableSetOf<String>()
    private val fetchLock = Semaphore(MAX_CONCURRENCY)
    private val coverEnrichJobs = mutableMapOf<String, Job>()

    init {
        // 首次订阅时为已有关注加载；之后关注列表变化（去关注页关注新演员后返回）自动补拉
        viewModelScope.launch {
            actresses.collect { list ->
                list.forEach { actress ->
                    if (loaded.add(actress.path)) loadActress(actress)
                }
            }
        }
    }

    /** 手动刷新：全部演员重新拉取 */
    fun refresh() {
        coverEnrichJobs.values.forEach { it.cancel() }
        coverEnrichJobs.clear()
        val current = actresses.value
        loaded.clear()
        loaded.addAll(current.map { it.path })
        current.forEach { loadActress(it) }
    }

    /** 单个分区失败重试 */
    fun retry(path: String) {
        actresses.value.firstOrNull { it.path == path }?.let { loadActress(it) }
    }

    fun unfollow(path: String, japaneseName: String = "") {
        coverEnrichJobs.remove(path)?.cancel()
        loaded.remove(path)
        _feeds.update { it - path }
        viewModelScope.launch {
            followedActressRepository.unfollow(path, japaneseName)
        }
    }

    /** 撤销取消关注，恢复记录 */
    fun follow(actress: FollowedActress) {
        viewModelScope.launch {
            followedActressRepository.follow(actress)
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

    private fun loadActress(actress: FollowedActress) {
        _feeds.update { current ->
            current + (actress.path to (current[actress.path] ?: ActressFeedState())
                .copy(loading = true, error = false))
        }
        val (targetSiteId, targetPath) = preferredSiteAndPath(actress)
        coverEnrichJobs.remove(actress.path)?.cancel()
        viewModelScope.launch {
            val result = fetchLock.withPermit {
                runCatchingCancellable {
                    siteRegistry.siteFor(targetSiteId).fetchByPath(targetPath, actress.name, page = 1)
                }
            }
            if (actress.path !in loaded) return@launch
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
            if (actress.path !in loaded) return@launch
            _feeds.update { current ->
                if (actress.path !in loaded) return@update current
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
            val resolver = coverResolver
            if (resolver != null && !preResolvedVideos.isNullOrEmpty()) {
                scheduleCoverEnrichment(actress.path, preResolvedVideos, resolver)
            }
        }
    }

    private fun scheduleCoverEnrichment(
        actressPath: String,
        videos: List<Video>,
        resolver: CrossSiteCoverResolver
    ) {
        coverEnrichJobs.remove(actressPath)?.cancel()
        val originalIds = videos.map { it.id }
        coverEnrichJobs[actressPath] = viewModelScope.launch {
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
            }
        }
    }

    private fun updateActressFeedVideos(
        actressPath: String,
        expectedIds: List<String>,
        updatedVideos: List<Video>
    ) {
        if (actressPath !in loaded) return
        _feeds.update { current ->
            val existing = current[actressPath] ?: return@update current
            if (existing.videos.map { it.id } != expectedIds) return@update current
            current + (actressPath to existing.copy(videos = updatedVideos))
        }
    }

    private companion object {
        /** 同时进行的演员新片请求上限 */
        const val MAX_CONCURRENCY = 4
        const val COVER_ENRICH_CAP = 24
    }
}
