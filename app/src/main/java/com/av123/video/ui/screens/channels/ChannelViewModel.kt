package com.av123.video.ui.screens.channels

import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.av123.video.data.crosssite.CrossSiteActressMatch
import com.av123.video.data.crosssite.CrossSiteActressResolver
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.FilterGroup
import com.av123.video.data.model.Video
import com.av123.video.data.model.isUsableAvatarUrl
import com.av123.video.data.prefs.SettingsStore
import com.av123.video.data.repository.ActressAvatarStore
import com.av123.video.data.repository.ActressOverrideRepository
import com.av123.video.data.repository.CategoryPageState
import com.av123.video.data.repository.CategoryRepository
import com.av123.video.data.repository.FollowedActress
import com.av123.video.data.repository.FollowedActressMergeService
import com.av123.video.data.repository.FollowedActressRepository
import com.av123.video.data.repository.VideoRepository
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.TpdbProfile
import com.av123.video.data.source.isDefaultClusterSite
import com.av123.video.data.source.formatActressSearchInput
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.isPreferred123ActressAvatarUrl
import com.av123.video.data.tpdb.TpdbApiException
import com.av123.video.data.tpdb.TpdbClient
import com.av123.video.data.tpdb.TpdbPerformerCandidate
import com.av123.video.data.tpdb.WesternTpdbAutoEnricher
import java.io.File
import com.av123.video.ui.components.SnackbarTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 纯函数：计算“清除筛选”后的选中值映射。
 * 排序维度保留当前选择（清除筛选不应顺带改变排序，尤其“热门”等路径默认排序并非首项），
 * 其余筛选维度恢复为各菜单首项，并清空服务端搜索关键词。
 */
internal fun buildResetFilterSelections(
    filters: List<FilterGroup>,
    currentSelections: Map<String, String>,
    searchKey: String?
): Map<String, String> {
    val sortKey = filters.firstOrNull { it.key == "sort" || it.key == "sort_path" }?.key
        ?: filters.lastOrNull()?.takeIf { it.label == "排序" || it.label.equals("Sort", ignoreCase = true) }?.key
    return buildMap {
        filters.forEach { group ->
            if (group.key == sortKey) {
                put(group.key, currentSelections[group.key] ?: group.selectedValue)
            } else {
                put(group.key, group.options.firstOrNull()?.value ?: "")
            }
        }
        if (searchKey != null) put(searchKey, "")
    }
}

/**
 * 分栏栏目页：按首页 nav 解析出的路径（/cn/hot、/cn/all?sort=today、
 * /cn/11 等）拉取内容，支持页脚分页；按路径缓存，返回后停留在原页码。
 *
 * 页面有两种形态：
 * - 视频流页：直接渲染双列视频卡片网格；
 * - 索引聚合页（如集合下的类别/演员/发行/系列，/cn/genres 等）：
 *   页面只有 .gchip 条目网格，渲染条目卡片（名称 + 视频数量）并支持本地筛选，
 *   点击条目通过 [onEntryClick] 进入该条目 path 的视频流页。
 */
class ChannelViewModel(
    private val repository: VideoRepository,
    private val siteId: String,
    private val path: String,
    private val label: String,
    private val crossSiteActressResolver: CrossSiteActressResolver? = null,
    private val followedActressRepository: FollowedActressRepository? = null,
    private val followedActressMergeService: FollowedActressMergeService? = null,
    private val actressOverrideRepository: ActressOverrideRepository? = null,
    private val tpdbClient: TpdbClient? = null,
    private val tpdbProfile: TpdbProfile = TpdbProfile.JAV,
    private val avatarDir: File? = null,
    private val westernTpdbEnricher: WesternTpdbAutoEnricher? = null,
    private val settingsStore: SettingsStore? = null,
    private val tokenProvider: () -> String = { "" },
    autoRefresh: Boolean = false
) : ViewModel() {

    private val stateKey = CategoryRepository.channelStateKey(siteId, path)

    val state: StateFlow<CategoryPageState> = repository.channelPagesBySite
        .map { it[stateKey] ?: CategoryPageState(isLoading = true) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = CategoryPageState(isLoading = true)
        )

    private val _peerActress = MutableStateFlow<CrossSiteActressMatch?>(null)
    val peerActress: StateFlow<CrossSiteActressMatch?> = _peerActress.asStateFlow()

    /** 当前页创作者匹配到的已关注行（随关注列表与页面资料变化自动刷新） */
    private val _followedActress = MutableStateFlow<FollowedActress?>(null)
    internal val followedActress: StateFlow<FollowedActress?> = _followedActress.asStateFlow()

    // 各筛选维度当前选中值（key=type/year/actress/sort）。
    // 首次拿到带表单的列表后按服务端 is-on/默认值初始化一次，之后以用户选择为准，
    // 避免每次翻页后服务端回显与本地选择互相覆盖。
    private val _filterSelections = MutableStateFlow<Map<String, String>>(emptyMap())
    val filterSelections: StateFlow<Map<String, String>> = _filterSelections.asStateFlow()
    private var selectionsInitialized = false

    // 下拉刷新指示器状态（与翻页/筛选的 isLoading 区分，避免翻页时顶部指示器误亮）
    private val _isPullRefreshing = MutableStateFlow(false)
    val isPullRefreshing: StateFlow<Boolean> = _isPullRefreshing.asStateFlow()

    // 每次下拉刷新完成（成功或失败）自增一次，UI 据此播放瞬间淡入反馈
    private val _refreshFinishTick = MutableStateFlow(0L)
    val refreshFinishTick: StateFlow<Long> = _refreshFinishTick.asStateFlow()

    private val _tpdbSheetState = MutableStateFlow(TpdbMatchSheetState())
    internal val tpdbSheetState: StateFlow<TpdbMatchSheetState> = _tpdbSheetState.asStateFlow()

    internal data class TpdbImagePickerState(
        val isLoading: Boolean = false,
        val imageUrls: List<String> = emptyList(),
        val errorMessage: String? = null
    )

    private val _tpdbImagePickerState = MutableStateFlow(TpdbImagePickerState())
    internal val tpdbImagePickerState: StateFlow<TpdbImagePickerState> = _tpdbImagePickerState.asStateFlow()

    private val _manualBindSheetState = MutableStateFlow(ManualBindSheetState())
    internal val manualBindSheetState: StateFlow<ManualBindSheetState> = _manualBindSheetState.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<Pair<String, SnackbarTone>>(extraBufferCapacity = 8)
    val snackbarEvents: SharedFlow<Pair<String, SnackbarTone>> = _snackbarEvents.asSharedFlow()

    private var lastTpdbQueryKey = ""
    private var lastTpdbQueryTimeMs = 0L
    private var lastManualUnbindAtMs = 0L
    private var manualBindJob: Job? = null
    private var manualBindAvatarEnrichJob: Job? = null
    private var tpdbSearchJob: Job? = null
    private var tpdbImagePickerJob: Job? = null
    private var tpdbSearchGeneration = 0L

    init {
        if (autoRefresh) {
            repository.refreshChannelOnEntry(path, label, siteId)
        } else {
            repository.ensureChannelLoaded(path, label, siteId)
        }
        // 进入创作者详情页时立即重应用本地最新覆盖/TPDB 资料，避免在视频详情页自动补全后需手动下拉才显示
        if (actressOverrideRepository != null) {
            viewModelScope.launch {
                repository.reapplyChannelActressOverride(siteId, path)
            }
        }
        viewModelScope.launch {
            repository.channelPagesBySite
                .map { it[stateKey]?.filters }
                .first { !it.isNullOrEmpty() }
                ?.let { groups ->
                    if (!selectionsInitialized) {
                        selectionsInitialized = true
                        _filterSelections.value =
                            groups.associate { it.key to it.selectedValue }
                    }
                }
        }
        if (followedActressRepository != null) {
            viewModelScope.launch {
                combine(
                    followedActressRepository.actresses,
                    repository.channelPagesBySite.map { it[stateKey]?.actressProfile }
                ) { list, profile ->
                    matchFollowedActress(list, profile?.japaneseName.orEmpty(), profile?.name.orEmpty())
                }.collect { _followedActress.value = it }
            }
        }
        if (crossSiteActressResolver != null) {
            viewModelScope.launch {
                val cleanPath = path.substringBefore('?')
                repository.channelPagesBySite
                    .map { it[stateKey]?.actressProfile }
                    .filterNotNull()
                    .distinctUntilChangedBy {
                        listOf(
                            it.siteId,
                            it.name,
                            it.japaneseName,
                            isPreferred123ActressAvatarUrl(
                                it.avatarUrl,
                                crossSiteActressResolver.ltxBaseUrl()
                            ).toString()
                        )
                    }
                    .collectLatest { profile ->
                        val profileSite = profile.siteId.ifBlank { siteId }
                        followedActressRepository?.clearUnreadUpdate(
                            path = cleanPath,
                            japaneseName = profile.japaneseName,
                            name = profile.name
                        )
                        if (profileSite == DEFAULT_SITE_ID && profile.avatarUrl.isNotBlank()) {
                            crossSiteActressResolver.upgradeKnownMappingAvatar(
                                sitePath = cleanPath,
                                japaneseName = profile.japaneseName,
                                avatarUrl123 = profile.avatarUrl,
                                name = profile.name
                            )
                            followedActressRepository?.upgradeAvatarTo123(
                                path = cleanPath,
                                japaneseName = profile.japaneseName,
                                avatarUrl123 = profile.avatarUrl,
                                name = profile.name
                            )
                        }
                        val match = crossSiteActressResolver.resolvePeerActress(
                            sourceSiteId = profileSite,
                            sourcePath = cleanPath,
                            actressName = profile.name,
                            japaneseName = profile.japaneseName,
                            sourceAvatarUrl = profile.avatarUrl
                        )
                        if (match != null || System.currentTimeMillis() - lastManualUnbindAtMs > 1_000L) {
                            _peerActress.value = match
                        }
                        if (match != null) {
                            var resolvedJa = profile.japaneseName.trim().takeIf { hasJapaneseScript(it) }.orEmpty()
                            if (resolvedJa.isBlank()) {
                                val peerJa = match.japaneseName.trim().takeIf { hasJapaneseScript(it) }
                                    ?: crossSiteActressResolver.resolveMissingJapaneseNameFromPeer(
                                        sourceSiteId = profileSite,
                                        sourcePath = cleanPath,
                                        peerSiteId = match.siteId,
                                        peerPath = match.path,
                                        actressName = profile.name
                                    ).takeIf { hasJapaneseScript(it) }
                                    .orEmpty()
                                if (peerJa.isNotBlank()) {
                                    resolvedJa = peerJa
                                    repository.upgradeChannelActressJapaneseName(profileSite, path, peerJa)
                                }
                            }
                            followedActressRepository?.linkSitePath(
                                path = cleanPath,
                                japaneseName = resolvedJa.ifBlank { profile.japaneseName },
                                targetSiteId = match.siteId,
                                targetPath = match.path,
                                targetJapaneseName = resolvedJa.ifBlank { match.japaneseName },
                                name = profile.name
                            )
                            if (match.avatarUrl.isNotBlank()) {
                                if (profileSite == LTXJAV_SITE_ID) {
                                    repository.upgradeChannelActressAvatar(profileSite, path, match.avatarUrl)
                                }
                                followedActressRepository?.upgradeAvatarTo123(
                                    path = cleanPath,
                                    japaneseName = resolvedJa.ifBlank { match.japaneseName },
                                    avatarUrl123 = match.avatarUrl,
                                    name = profile.name
                                )
                            }
                        }
                    }
            }
        }
    }

    /** 选择某筛选维度的某个值：立即回到第 1 页重新加载（与网页 requestSubmit 行为一致） */
    fun applyFilter(key: String, value: String) {
        if (repository.channelPagesBySite.value[stateKey]?.isLoading == true) return
        _filterSelections.update { it + (key to value) }
        repository.loadChannelPage(path, label, page = 1, queryParams = activeParams(), siteId = siteId)
    }

    /**
     * 提交女演员索引页的关键词搜索（表单 .asearch 的 q 参数）：立即回到第 1 页。
     * 关键词与下拉筛选共存于同一个 selections，提交时一起带给服务端。
     */
    fun submitSearch(key: String, query: String) {
        if (repository.channelPagesBySite.value[stateKey]?.isLoading == true) return
        _filterSelections.update { it + (key to formatActressSearchInput(query)) }
        repository.loadChannelPage(path, label, page = 1, queryParams = activeParams(), siteId = siteId)
    }

    /** 清除筛选（保留当前排序）：全部筛选维度恢复默认（各菜单首项）并清空搜索关键词，回到第 1 页 */
    fun resetFilters() {
        if (repository.channelPagesBySite.value[stateKey]?.isLoading == true) return
        val current = repository.channelPagesBySite.value[stateKey]
        val searchKey = current?.searchField?.key
        _filterSelections.value = buildResetFilterSelections(
            filters = current?.filters.orEmpty(),
            currentSelections = _filterSelections.value,
            searchKey = searchKey
        )
        repository.loadChannelPage(path, label, page = 1, queryParams = activeParams(), siteId = siteId)
    }

    /** 实际下发的查询参数：空值（“全部”）不下发 */
    private fun activeParams(): Map<String, String> =
        _filterSelections.value.filterValues { it.isNotBlank() }

    fun loadPage(page: Int) {
        val total = repository.channelPagesBySite.value[stateKey]?.pagination?.totalPages ?: return
        // 翻页带上当前筛选条件
        if (page in 1..total) {
            repository.loadChannelPage(path, label, page, activeParams(), siteId)
        }
    }

    fun retry() {
        val page = repository.channelPagesBySite.value[stateKey]?.page ?: 1
        repository.loadChannelPage(path, label, page, activeParams(), siteId)
    }

    /**
     * 下拉刷新：带着当前筛选条件重载当前页，加载期间保留已有列表。
     * 指示器至少展示 [MIN_REFRESH_INDICATOR_MS]，避免请求过快结束时
     * PullToRefreshBox 指示器卡在阈值；结束后自增 tick 触发内容瞬间淡入。
     */
    fun refresh() {
        if (_isPullRefreshing.value) return
        val current = repository.channelPagesBySite.value[stateKey]
        if (current?.isLoading == true) return

        viewModelScope.launch {
            _isPullRefreshing.value = true
            val start = System.currentTimeMillis()
            try {
                // 直接 join 仓库任务等待完成，不依赖 isLoading 的瞬时 true 跳变：
                // 状态在 IO 线程毫秒级翻转时 StateFlow 合并会丢掉中间态，
                // 旧写法 first { isLoading == true } 可能永久挂起，指示器一直转。
                repository.loadChannelPage(
                    path, label, current?.page ?: 1, activeParams(), siteId
                ).join()
            } finally {
                val elapsed = System.currentTimeMillis() - start
                if (elapsed < MIN_REFRESH_INDICATOR_MS) {
                    delay(MIN_REFRESH_INDICATOR_MS - elapsed)
                }
                _isPullRefreshing.value = false
                _refreshFinishTick.update { it + 1 }
            }
        }
    }

    fun saveCustomAvatar(url: String) {
        val overrideRepo = actressOverrideRepository ?: return
        val baseProfile = repository.rawChannelActressProfile(siteId, path)
            ?: state.value.actressProfile
            ?: return
        viewModelScope.launch {
            runCatchingCancellable {
                overrideRepo.saveCustomAvatar(
                    siteId = siteId,
                    sitePath = path,
                    baseProfile = baseProfile,
                    peerMatch = _peerActress.value,
                    avatarUrl = url
                )
                repository.reapplyChannelActressOverride(siteId, path)
            }.onSuccess {
                _snackbarEvents.tryEmit("已更新自定义头像" to SnackbarTone.Success)
            }.onFailure { e ->
                _snackbarEvents.tryEmit((e.message ?: "保存头像失败") to SnackbarTone.Error)
            }
        }
    }

    fun saveCroppedAvatar(appContext: Context, bitmap: Bitmap) {
        val overrideRepo = actressOverrideRepository ?: return
        val baseProfile = repository.rawChannelActressProfile(siteId, path)
            ?: state.value.actressProfile
            ?: return
        val cleanPath = path.substringBefore('?').trim()
        val keyHint = "${baseProfile.japaneseName.ifBlank { baseProfile.name }}|$cleanPath"
        viewModelScope.launch {
            runCatchingCancellable {
                val localUri = withContext(Dispatchers.IO) {
                    ActressAvatarStore.saveCroppedAvatar(
                        context = appContext,
                        keyHint = keyHint,
                        bitmap = bitmap,
                        dirOverride = avatarDir
                    )
                }
                try {
                    overrideRepo.saveCustomAvatar(
                        siteId = siteId,
                        sitePath = path,
                        baseProfile = baseProfile,
                        peerMatch = _peerActress.value,
                        avatarUrl = localUri
                    )
                    repository.reapplyChannelActressOverride(siteId, path)
                } catch (t: Throwable) {
                    ActressAvatarStore.deleteLocalAvatarIfOwned(appContext, localUri, avatarDir)
                    throw t
                }
            }.onSuccess {
                _snackbarEvents.tryEmit("已截取并保存自定义头像" to SnackbarTone.Success)
            }.onFailure { e ->
                _snackbarEvents.tryEmit((e.message ?: "保存裁剪头像失败") to SnackbarTone.Error)
            }
        }
    }

    fun showMessage(message: String, tone: SnackbarTone = SnackbarTone.Neutral) {
        _snackbarEvents.tryEmit(message to tone)
    }

    /** 设为首选同站主页（返回是否发生变更） */
    suspend fun promotePreferredSitePath(
        actress: FollowedActress,
        siteId: String,
        preferredPath: String
    ): Boolean {
        val repo = followedActressRepository ?: return false
        val changed = runCatchingCancellable {
            repo.promotePreferredSitePath(actress.path, siteId, preferredPath)
        }.getOrDefault(false)
        refreshFollowedMatch()
        return changed
    }

    /** 移除非主别名主页（返回是否发生变更） */
    suspend fun removeAliasPath(
        actress: FollowedActress,
        siteId: String,
        aliasPath: String
    ): Boolean {
        val service = followedActressMergeService ?: return false
        val changed = runCatchingCancellable {
            service.removeAliasPath(actress.path, siteId, aliasPath)
        }.getOrDefault(false)
        refreshFollowedMatch()
        return changed
    }

    /** 把当前创作者合并到已有关注目标（返回是否合并成功） */
    suspend fun mergeFollowedActress(primaryPath: String, duplicatePath: String): Boolean {
        val service = followedActressMergeService ?: return false
        val merged = runCatchingCancellable {
            service.mergeFollowedActresses(primaryPath, duplicatePath)
        }.getOrDefault(false)
        if (merged) onFollowedActressMerged(primaryPath)
        return merged
    }

    /** 合并完成后刷新当前页面匹配到的关注创作者 */
    fun onFollowedActressMerged(primaryPath: String) {
        if (primaryPath.isBlank()) return
        refreshFollowedMatch()
    }

    private fun refreshFollowedMatch() {
        val list = followedActressRepository?.actresses?.value ?: return
        val profile = repository.channelPagesBySite.value[stateKey]?.actressProfile
        _followedActress.value = matchFollowedActress(
            list = list,
            japaneseName = profile?.japaneseName.orEmpty(),
            name = profile?.name.orEmpty()
        )
    }

    private fun matchFollowedActress(
        list: List<FollowedActress>,
        japaneseName: String,
        name: String
    ): FollowedActress? {
        val cleanPath = path.substringBefore('?').trim()
        return list.firstOrNull { it.matches(cleanPath, japaneseName, name) }
    }

    fun clearCustomAvatar() {
        val overrideRepo = actressOverrideRepository ?: return
        val baseProfile = repository.rawChannelActressProfile(siteId, path)
            ?: state.value.actressProfile
            ?: return
        viewModelScope.launch {
            runCatchingCancellable {
                overrideRepo.clearCustomAvatar(
                    siteId = siteId,
                    sitePath = path,
                    baseProfile = baseProfile,
                    peerMatch = _peerActress.value
                )
                repository.reapplyChannelActressOverride(siteId, path)
            }.onSuccess {
                _snackbarEvents.tryEmit("已恢复默认头像" to SnackbarTone.Neutral)
            }.onFailure { e ->
                _snackbarEvents.tryEmit((e.message ?: "恢复头像失败") to SnackbarTone.Error)
            }
        }
    }

    fun saveManualJapaneseName(japaneseName: String) {
        val overrideRepo = actressOverrideRepository ?: return
        val baseProfile = repository.rawChannelActressProfile(siteId, path)
            ?: state.value.actressProfile
            ?: return
        viewModelScope.launch {
            runCatchingCancellable {
                overrideRepo.saveManualJapaneseName(
                    siteId = siteId,
                    sitePath = path,
                    baseProfile = baseProfile,
                    peerMatch = _peerActress.value,
                    japaneseName = japaneseName
                )
                repository.reapplyChannelActressOverride(siteId, path)
            }.onSuccess {
                _snackbarEvents.tryEmit("已保存日文名" to SnackbarTone.Success)
            }.onFailure { e ->
                _snackbarEvents.tryEmit((e.message ?: "保存日文名失败") to SnackbarTone.Error)
            }
        }
    }

    fun clearManualJapaneseName() {
        val overrideRepo = actressOverrideRepository ?: return
        val baseProfile = repository.rawChannelActressProfile(siteId, path)
            ?: state.value.actressProfile
            ?: return
        viewModelScope.launch {
            runCatchingCancellable {
                overrideRepo.clearManualJapaneseName(
                    siteId = siteId,
                    sitePath = path,
                    baseProfile = baseProfile,
                    peerMatch = _peerActress.value
                )
                repository.reapplyChannelActressOverride(siteId, path)
            }.onSuccess {
                _snackbarEvents.tryEmit("已清除手动日文名" to SnackbarTone.Neutral)
            }.onFailure { e ->
                _snackbarEvents.tryEmit((e.message ?: "清除日文名失败") to SnackbarTone.Error)
            }
        }
    }

    fun openTpdbMatchSheet() {
        val profile = state.value.actressProfile ?: return
        cancelTpdbSearch()
        val initialQuery = profile.name.ifBlank { profile.japaneseName }
        _tpdbSheetState.value = TpdbMatchSheetState(
            query = initialQuery,
            isLoading = false
        )
        if (tokenProvider().isNotBlank()) {
            searchTpdbDefault(profile.name, profile.japaneseName)
        }
    }

    fun updateTpdbQuery(query: String) {
        _tpdbSheetState.update { it.copy(query = query) }
    }

    fun updateTpdbForceAvatar(force: Boolean) {
        _tpdbSheetState.update { it.copy(forceUseTpdbAvatar = force) }
    }

    fun selectTpdbCandidate(candidate: TpdbPerformerCandidate) {
        _tpdbSheetState.update { it.copy(selectedCandidateId = candidate.id) }
    }

    /**
     * 打开 TPDB 返图选择器：先展示候选自带的去重图片，
     * 再按 performerId 后台补拉完整详情以汇入 `posters` / `images` 等更多高清图。
     */
    fun openTpdbImagePickerForCandidate(candidate: TpdbPerformerCandidate) {
        tpdbImagePickerJob?.cancel()
        val initialUrls = buildList {
            addAll(candidate.imageUrls)
            if (candidate.avatarUrl.isNotBlank()) add(candidate.avatarUrl)
        }.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val token = tokenProvider().trim()
        val canFetchMore = tpdbClient != null && token.isNotBlank() && candidate.id.isNotBlank()
        _tpdbImagePickerState.value = TpdbImagePickerState(
            isLoading = canFetchMore,
            imageUrls = initialUrls,
            errorMessage = null
        )
        if (!canFetchMore) return
        tpdbImagePickerJob = viewModelScope.launch {
            runCatchingCancellable {
                tpdbClient.fetchPerformerDetail(candidate.id, token)
            }.onSuccess { detail ->
                val merged = buildList {
                    addAll(initialUrls)
                    if (detail != null) {
                        addAll(detail.imageUrls)
                        if (detail.avatarUrl.isNotBlank()) add(detail.avatarUrl)
                    }
                }.map { it.trim() }.filter { it.isNotBlank() }.distinct()
                _tpdbImagePickerState.value = TpdbImagePickerState(
                    isLoading = false,
                    imageUrls = merged,
                    errorMessage = null
                )
            }.onFailure { e ->
                _tpdbImagePickerState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = if (it.imageUrls.isEmpty()) mapTpdbErrorMessage(e) else null
                    )
                }
            }
        }
    }

    /**
     * 从创作者菜单直接打开 TPDB 返图选择器：
     * 若已有已绑定的 `tpdbPerformerId` 且有 Token 则拉取完整返图；否则返回 false 交由 UI 打开匹配弹窗。
     */
    fun tryOpenTpdbImagePickerFromSaved(onFallbackOpenMatch: () -> Unit) {
        val overrideRepo = actressOverrideRepository ?: run {
            onFallbackOpenMatch()
            return
        }
        val baseProfile = repository.rawChannelActressProfile(siteId, path)
            ?: state.value.actressProfile
            ?: run {
                onFallbackOpenMatch()
                return
            }
        val token = tokenProvider().trim()
        if (tpdbClient == null || token.isBlank()) {
            onFallbackOpenMatch()
            return
        }
        tpdbImagePickerJob?.cancel()
        _tpdbImagePickerState.value = TpdbImagePickerState(isLoading = true)
        viewModelScope.launch {
            val override = runCatchingCancellable {
                overrideRepo.findOverride(siteId, path, baseProfile.name, baseProfile.japaneseName)
            }.getOrNull()
            val performerId = override?.tpdbPerformerId?.trim().orEmpty()
            val savedAvatar = override?.tpdbAvatarUrl?.trim().orEmpty()
            if (performerId.isBlank()) {
                onFallbackOpenMatch()
                return@launch
            }
            val initialUrls = listOfNotNull(savedAvatar.takeIf { it.isNotBlank() })
            _tpdbImagePickerState.value = TpdbImagePickerState(
                isLoading = true,
                imageUrls = initialUrls,
                errorMessage = null
            )
            runCatchingCancellable {
                tpdbClient.fetchPerformerDetail(performerId, token)
            }.onSuccess { detail ->
                val merged = buildList {
                    if (detail != null) {
                        addAll(detail.imageUrls)
                        if (detail.avatarUrl.isNotBlank()) add(detail.avatarUrl)
                    }
                    addAll(initialUrls)
                }.map { it.trim() }.filter { it.isNotBlank() }.distinct()
                _tpdbImagePickerState.value = TpdbImagePickerState(
                    isLoading = false,
                    imageUrls = merged,
                    errorMessage = null
                )
            }.onFailure { e ->
                _tpdbImagePickerState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = if (it.imageUrls.isEmpty()) mapTpdbErrorMessage(e) else null
                    )
                }
            }
        }
    }

    fun dismissTpdbImagePicker() {
        tpdbImagePickerJob?.cancel()
    }

    fun saveTpdbTokenAndSearch(token: String) {
        val clean = token.trim()
        if (clean.isBlank()) return
        val store = settingsStore ?: return
        val profile = state.value.actressProfile ?: return
        viewModelScope.launch {
            store.setTpdbApiToken(clean)
            searchTpdbDefault(profile.name, profile.japaneseName, explicitToken = clean)
        }
    }

    private fun cancelTpdbSearch() {
        tpdbSearchGeneration++
        tpdbSearchJob?.cancel()
        tpdbSearchJob = null
    }

    /** 序列化 TPDB 搜索：新请求取消旧 Job，并仅允许当前代次写回状态 */
    private fun launchTpdbSearch(request: suspend () -> List<TpdbPerformerCandidate>) {
        tpdbSearchJob?.cancel()
        val generation = ++tpdbSearchGeneration
        tpdbSearchJob = viewModelScope.launch {
            if (generation != tpdbSearchGeneration) return@launch
            _tpdbSheetState.update {
                it.copy(isLoading = true, errorMessage = null, hasSearched = true)
            }
            runCatchingCancellable {
                request()
            }.onSuccess { list ->
                if (generation != tpdbSearchGeneration) return@onSuccess
                _tpdbSheetState.update {
                    it.copy(
                        isLoading = false,
                        candidates = list,
                        selectedCandidateId = list.firstOrNull()?.id,
                        errorMessage = null
                    )
                }
            }.onFailure { e ->
                if (generation != tpdbSearchGeneration) return@onFailure
                _tpdbSheetState.update {
                    it.copy(isLoading = false, errorMessage = mapTpdbErrorMessage(e))
                }
            }
        }
    }

    private fun searchTpdbDefault(
        name: String,
        japaneseName: String,
        explicitToken: String? = null
    ) {
        val client = tpdbClient ?: return
        val token = (explicitToken ?: tokenProvider()).trim()
        if (token.isBlank()) return
        launchTpdbSearch {
            if (tpdbProfile == TpdbProfile.WESTERN) {
                client.searchPerformersWestern(name.ifBlank { japaneseName }, token).candidates
            } else {
                client.searchPerformersMultiVariant(name, japaneseName, token)
            }
        }
    }

    fun searchTpdbByQuery(rawQuery: String) {
        val client = tpdbClient ?: return
        val token = tokenProvider().trim()
        val cleanQuery = rawQuery.trim()
        if (token.isBlank() || cleanQuery.isBlank()) return
        val now = System.currentTimeMillis()
        val cacheKey = "q:$cleanQuery"
        if (cacheKey == lastTpdbQueryKey && now - lastTpdbQueryTimeMs < TPDB_THROTTLE_MS &&
            _tpdbSheetState.value.candidates.isNotEmpty()
        ) {
            return
        }
        lastTpdbQueryKey = cacheKey
        lastTpdbQueryTimeMs = now

        launchTpdbSearch {
            if (tpdbProfile == TpdbProfile.WESTERN) {
                client.searchPerformersWestern(cleanQuery, token).candidates
            } else {
                client.searchPerformers(cleanQuery, token)
            }
        }
    }

    fun lookupTpdbByCode(code: String) {
        val client = tpdbClient ?: return
        val token = tokenProvider().trim()
        val cleanCode = code.trim()
        if (token.isBlank() || cleanCode.isBlank()) return
        val now = System.currentTimeMillis()
        val cacheKey = "code:$cleanCode"
        if (cacheKey == lastTpdbQueryKey && now - lastTpdbQueryTimeMs < TPDB_THROTTLE_MS &&
            _tpdbSheetState.value.candidates.isNotEmpty()
        ) {
            return
        }
        lastTpdbQueryKey = cacheKey
        lastTpdbQueryTimeMs = now

        launchTpdbSearch {
            client.lookupPerformersByCode(cleanCode, token)
        }
    }

    fun applyTpdbCandidate(candidate: TpdbPerformerCandidate, forceUseTpdbAvatar: Boolean) {
        val overrideRepo = actressOverrideRepository ?: return
        val baseProfile = repository.rawChannelActressProfile(siteId, path)
            ?: state.value.actressProfile
            ?: return
        viewModelScope.launch {
            runCatchingCancellable {
                val token = tokenProvider().trim()
                val enrichedCandidate = if (
                    token.isNotBlank() &&
                    tpdbClient != null &&
                    candidate.bio.isBlank() &&
                    candidate.aliases.isEmpty() &&
                    candidate.id.isNotBlank()
                ) {
                    runCatchingCancellable { tpdbClient.fetchPerformerDetail(candidate.id, token) }
                        .getOrNull() ?: candidate
                } else {
                    candidate
                }
                overrideRepo.applyTpdbCandidate(
                    siteId = siteId,
                    sitePath = path,
                    baseProfile = baseProfile,
                    peerMatch = _peerActress.value,
                    candidate = enrichedCandidate,
                    forceUseTpdbAvatar = forceUseTpdbAvatar
                )
                westernTpdbEnricher?.syncManualMatch(baseProfile.name, enrichedCandidate)
                repository.reapplyChannelActressOverride(siteId, path)
            }.onSuccess {
                _snackbarEvents.tryEmit("已应用 TPDB 资料" to SnackbarTone.Success)
            }.onFailure { e ->
                _snackbarEvents.tryEmit((e.message ?: "应用 TPDB 资料失败") to SnackbarTone.Error)
            }
        }
    }

    fun clearTpdbEnrichment() {
        val overrideRepo = actressOverrideRepository ?: return
        val baseProfile = repository.rawChannelActressProfile(siteId, path)
            ?: state.value.actressProfile
            ?: return
        viewModelScope.launch {
            runCatchingCancellable {
                overrideRepo.clearTpdbEnrichment(
                    siteId = siteId,
                    sitePath = path,
                    baseProfile = baseProfile,
                    peerMatch = _peerActress.value
                )
                westernTpdbEnricher?.clearManualMatch(baseProfile.name)
                repository.reapplyChannelActressOverride(siteId, path)
            }.onSuccess {
                _snackbarEvents.tryEmit("已清除 TPDB 资料" to SnackbarTone.Removal)
            }.onFailure { e ->
                _snackbarEvents.tryEmit((e.message ?: "清除 TPDB 资料失败") to SnackbarTone.Error)
            }
        }
    }

    fun openManualBindSheet(targetPeerSiteId: String) {
        if (crossSiteActressResolver == null) return
        manualBindJob?.cancel()
        manualBindAvatarEnrichJob?.cancel()
        val firstCodeVideo = extractDeduplicatedPageCodeVideos(state.value.videos).firstOrNull()
        if (firstCodeVideo == null) {
            _manualBindSheetState.value = ManualBindSheetState(
                query = "",
                selectedCode = null,
                isLoading = false,
                candidates = emptyList(),
                errorMessage = null,
                hasSearched = false
            )
            return
        }
        val (firstCode, firstVideo) = firstCodeVideo
        _manualBindSheetState.value = ManualBindSheetState(
            query = "",
            selectedCode = firstCode,
            isLoading = true,
            candidates = emptyList(),
            errorMessage = null,
            hasSearched = true
        )
        lookupManualBindByVideoInternal(targetPeerSiteId, firstCode, firstVideo)
    }

    fun dismissManualBindSheet() {
        manualBindJob?.cancel()
        manualBindAvatarEnrichJob?.cancel()
    }

    fun updateManualBindQuery(query: String) {
        _manualBindSheetState.update { it.copy(query = query) }
    }

    fun searchManualBindPeer(targetPeerSiteId: String, rawQuery: String) {
        val resolver = crossSiteActressResolver ?: return
        val cleanQuery = rawQuery.trim()
        if (cleanQuery.isBlank()) return
        manualBindJob?.cancel()
        manualBindAvatarEnrichJob?.cancel()
        manualBindJob = viewModelScope.launch {
            _manualBindSheetState.update {
                it.copy(
                    isLoading = true,
                    selectedCode = null,
                    errorMessage = null,
                    hasSearched = true
                )
            }
            runCatchingCancellable {
                val raw = resolver.searchPeerActressesManualOrCode(targetPeerSiteId, cleanQuery)
                enrichBindCandidatesFromLocalCache(raw)
            }.onSuccess { list ->
                _manualBindSheetState.update {
                    it.copy(isLoading = false, candidates = list, errorMessage = null)
                }
                scheduleManualBindAvatarEnrichment(list)
            }.onFailure { e ->
                _manualBindSheetState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "搜索失败")
                }
            }
        }
    }

    fun lookupManualBindByVideo(targetPeerSiteId: String, displayCode: String, video: Video) {
        if (crossSiteActressResolver == null) return
        manualBindJob?.cancel()
        manualBindAvatarEnrichJob?.cancel()
        _manualBindSheetState.update {
            it.copy(
                isLoading = true,
                selectedCode = displayCode,
                errorMessage = null,
                hasSearched = true
            )
        }
        lookupManualBindByVideoInternal(targetPeerSiteId, displayCode, video)
    }

    private fun lookupManualBindByVideoInternal(
        targetPeerSiteId: String,
        displayCode: String,
        video: Video
    ) {
        val resolver = crossSiteActressResolver ?: return
        manualBindJob = viewModelScope.launch {
            runCatchingCancellable {
                val raw = resolver.lookupPeerActressesByVideoCode(targetPeerSiteId, video)
                enrichBindCandidatesFromLocalCache(raw)
            }.onSuccess { list ->
                _manualBindSheetState.update {
                    it.copy(
                        isLoading = false,
                        selectedCode = displayCode,
                        candidates = list,
                        errorMessage = null
                    )
                }
                scheduleManualBindAvatarEnrichment(list)
            }.onFailure { e ->
                _manualBindSheetState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "编号反查失败")
                }
            }
        }
    }

    private suspend fun enrichBindCandidatesFromLocalCache(
        candidates: List<CrossSiteActressMatch>
    ): List<CrossSiteActressMatch> {
        if (candidates.isEmpty()) return candidates
        val resolver = crossSiteActressResolver
        val overrideRepo = actressOverrideRepository
        val allFollowed = followedActressRepository?.let { repo ->
            runCatchingCancellable { repo.actresses.first() }.getOrDefault(emptyList())
        }.orEmpty()
        val ltxBase = resolver?.ltxBaseUrl().orEmpty()

        return candidates.map { candidate ->
            val cleanPath = candidate.path.substringBefore('?').trim()
            val mapping = resolver?.let {
                runCatchingCancellable {
                    it.findCachedMapping(cleanPath, candidate.japaneseName, candidate.name)
                }.getOrNull()
            }
            val followedMatch = allFollowed.firstOrNull {
                it.matches(cleanPath, candidate.japaneseName, candidate.name)
            }
            val resolvedJa = candidate.japaneseName.ifBlank {
                followedMatch?.japaneseName?.takeIf { hasJapaneseScript(it) }.orEmpty()
                    .ifBlank {
                        mapping?.let {
                            it.japaneseDisplayName.ifBlank { it.normalizedJapaneseName }
                        }?.takeIf { hasJapaneseScript(it) }.orEmpty()
                    }
            }
            val baseAvatar = buildList {
                if (isUsableAvatarUrl(candidate.avatarUrl)) add(candidate.avatarUrl)
                mapping?.avatarUrl?.takeIf { isUsableAvatarUrl(it) }?.let(::add)
                followedMatch?.avatarUrl?.takeIf { isUsableAvatarUrl(it) }?.let(::add)
            }.let { pool ->
                pool.firstOrNull { isPreferred123ActressAvatarUrl(it, ltxBase) }
                    ?: pool.firstOrNull().orEmpty()
            }
            val finalAvatar = overrideRepo?.let { repo ->
                runCatchingCancellable {
                    repo.resolvePreferredAvatar(
                        siteId = candidate.siteId,
                        sitePath = cleanPath,
                        name = candidate.name,
                        japaneseName = resolvedJa,
                        baseAvatarUrl = baseAvatar
                    )
                }.getOrNull()
            } ?: baseAvatar

            if (finalAvatar == candidate.avatarUrl && resolvedJa == candidate.japaneseName) {
                candidate
            } else {
                candidate.copy(avatarUrl = finalAvatar, japaneseName = resolvedJa)
            }
        }
    }

    private fun scheduleManualBindAvatarEnrichment(candidates: List<CrossSiteActressMatch>) {
        val resolver = crossSiteActressResolver ?: return
        val pending = candidates.filter { !isUsableAvatarUrl(it.avatarUrl) }
        if (pending.isEmpty()) return
        val overrideRepo = actressOverrideRepository
        val ltxBase = resolver.ltxBaseUrl()
        manualBindAvatarEnrichJob = viewModelScope.launch {
            val allFollowed = followedActressRepository?.let { repo ->
                runCatchingCancellable { repo.actresses.first() }.getOrDefault(emptyList())
            }.orEmpty()
            val semaphore = Semaphore(2)
            coroutineScope {
                pending.map { candidate ->
                    async {
                        semaphore.withPermit {
                            val cleanPath = candidate.path.substringBefore('?').trim()
                            val profile = resolver.fetchPeerActressProfile(
                                siteId = candidate.siteId,
                                path = cleanPath,
                                fallbackName = candidate.name
                            ) ?: return@withPermit
                            val discoveredJa = candidate.japaneseName.ifBlank {
                                profile.japaneseName.takeIf { hasJapaneseScript(it) }.orEmpty()
                            }
                            val mapping = runCatchingCancellable {
                                resolver.findCachedMapping(cleanPath, discoveredJa, profile.name.ifBlank { candidate.name })
                            }.getOrNull()
                            val followedMatch = allFollowed.firstOrNull {
                                it.matches(cleanPath, discoveredJa, profile.name.ifBlank { candidate.name })
                            }
                            val basePool = buildList {
                                if (isUsableAvatarUrl(profile.avatarUrl)) add(profile.avatarUrl)
                                mapping?.avatarUrl?.takeIf { isUsableAvatarUrl(it) }?.let(::add)
                                followedMatch?.avatarUrl?.takeIf { isUsableAvatarUrl(it) }?.let(::add)
                            }
                            val bestBase = basePool.firstOrNull { isPreferred123ActressAvatarUrl(it, ltxBase) }
                                ?: basePool.firstOrNull().orEmpty()
                            val finalAvatar = overrideRepo?.let { repo ->
                                runCatchingCancellable {
                                    repo.resolvePreferredAvatar(
                                        siteId = candidate.siteId,
                                        sitePath = cleanPath,
                                        name = profile.name.ifBlank { candidate.name },
                                        japaneseName = discoveredJa,
                                        baseAvatarUrl = bestBase
                                    )
                                }.getOrNull()
                            } ?: bestBase

                            if (isUsableAvatarUrl(finalAvatar) || discoveredJa != candidate.japaneseName) {
                                _manualBindSheetState.update { state ->
                                    val updatedList = state.candidates.map { item ->
                                        if (item.siteId == candidate.siteId &&
                                            item.path.substringBefore('?').trim() == cleanPath
                                        ) {
                                            item.copy(
                                                avatarUrl = if (isUsableAvatarUrl(finalAvatar)) finalAvatar else item.avatarUrl,
                                                japaneseName = discoveredJa.ifBlank { item.japaneseName }
                                            )
                                        } else {
                                            item
                                        }
                                    }
                                    state.copy(candidates = updatedList)
                                }
                            }
                        }
                    }
                }.awaitAll()
            }
        }
    }

    fun bindManualPeerActress(
        candidate: CrossSiteActressMatch,
        targetPeerLabel: String
    ) {
        val resolver = crossSiteActressResolver ?: return
        val profile = state.value.actressProfile ?: return
        val cleanPath = path.substringBefore('?').trim()
        val sourceSite = profile.siteId.ifBlank { siteId }
        if (!isDefaultClusterSite(sourceSite)) return
        manualBindJob?.cancel()
        manualBindAvatarEnrichJob?.cancel()
        viewModelScope.launch {
            runCatchingCancellable {
                val bound = resolver.bindManualPeerActress(
                    sourceSiteId = sourceSite,
                    sourcePath = cleanPath,
                    sourceName = profile.name,
                    sourceJapaneseName = profile.japaneseName,
                    sourceAvatarUrl = profile.avatarUrl,
                    peerCandidate = candidate
                )
                val path123 = if (sourceSite == DEFAULT_SITE_ID) cleanPath else bound.path
                val pathLtx = if (sourceSite == LTXJAV_SITE_ID) cleanPath else bound.path
                var resolvedJa = profile.japaneseName.trim().takeIf { hasJapaneseScript(it) }.orEmpty()
                if (resolvedJa.isBlank()) {
                    resolvedJa = bound.japaneseName.trim().takeIf { hasJapaneseScript(it) }
                        ?: resolver.resolveMissingJapaneseNameFromPeer(
                            sourceSiteId = sourceSite,
                            sourcePath = cleanPath,
                            peerSiteId = bound.siteId,
                            peerPath = bound.path,
                            actressName = profile.name
                        ).takeIf { hasJapaneseScript(it) }.orEmpty()
                    if (resolvedJa.isNotBlank()) {
                        repository.upgradeChannelActressJapaneseName(sourceSite, path, resolvedJa)
                    }
                }
                actressOverrideRepository?.mergeOverridesForBinding(
                    path123av = path123,
                    pathLtx = pathLtx,
                    name = profile.name,
                    japaneseName = resolvedJa.ifBlank { bound.japaneseName }
                )
                repository.reapplyChannelActressOverride(sourceSite, path)
                val latestProfile = repository.channelPagesBySite.value[stateKey]?.actressProfile ?: profile
                actressOverrideRepository?.syncFollowedActressIfPresent(
                    siteId = sourceSite,
                    sitePath = cleanPath,
                    profile = latestProfile,
                    peerMatch = bound
                )
                followedActressRepository?.linkSitePath(
                    path = cleanPath,
                    japaneseName = latestProfile.japaneseName,
                    targetSiteId = bound.siteId,
                    targetPath = bound.path,
                    targetJapaneseName = resolvedJa.ifBlank { bound.japaneseName },
                    name = latestProfile.name
                )
                bound
            }.onSuccess { bound ->
                _peerActress.value = bound
                _snackbarEvents.tryEmit("已手动关联 $targetPeerLabel 主页" to SnackbarTone.Success)
            }.onFailure { e ->
                _snackbarEvents.tryEmit((e.message ?: "跨站绑定失败") to SnackbarTone.Error)
            }
        }
    }

    fun unbindManualPeerActress() {
        val resolver = crossSiteActressResolver ?: return
        val profile = state.value.actressProfile ?: return
        val cleanPath = path.substringBefore('?').trim()
        viewModelScope.launch {
            runCatchingCancellable {
                resolver.unbindManualPeerActress(cleanPath, profile.japaneseName, profile.name)
            }.onSuccess { removed ->
                if (removed) {
                    lastManualUnbindAtMs = System.currentTimeMillis()
                    _peerActress.value = null
                    _snackbarEvents.tryEmit("已解除手动跨站关联" to SnackbarTone.Removal)
                }
            }.onFailure { e ->
                _snackbarEvents.tryEmit((e.message ?: "解除关联失败") to SnackbarTone.Error)
            }
        }
    }

    private fun mapTpdbErrorMessage(e: Throwable): String = when (e) {
        is TpdbApiException.Unauthorized -> e.message
        is TpdbApiException.RateLimited -> e.message
        is TpdbApiException -> e.message
        else -> e.message ?: "TPDB 请求失败，请稍后再试"
    }

    private companion object {
        /** 下拉指示器最短展示时长：兼容手势动画落定 + 保证用户能看到反馈 */
        const val MIN_REFRESH_INDICATOR_MS = 600L
        const val TPDB_THROTTLE_MS = 1_200L
    }
}
