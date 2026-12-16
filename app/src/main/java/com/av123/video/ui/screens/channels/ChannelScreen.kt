package com.av123.video.ui.screens.channels

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import com.av123.video.ui.icons.AppIcons

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.av123.video.LocalAppContainer
import com.av123.video.LocalPreviewOpen
import com.av123.video.R
import com.av123.video.data.crosssite.CrossSiteActressMatch
import com.av123.video.data.crosssite.CrossSiteActressResolver
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.model.isUsableAvatarUrl
import com.av123.video.data.prefs.SettingsStore
import com.av123.video.data.prefs.VideoLayout
import com.av123.video.data.repository.ActressAvatarStore
import com.av123.video.data.repository.ActressOverrideRepository
import com.av123.video.data.repository.CategoryPageState
import com.av123.video.data.repository.CategoryRepository
import com.av123.video.data.repository.FollowedActress
import com.av123.video.data.repository.FollowedActressRepository
import com.av123.video.data.repository.VideoRepository
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.SiteUrls
import com.av123.video.data.source.VideoCodeNormalizer
import com.av123.video.data.source.extractActressSlugFromPath
import com.av123.video.data.source.formatActressSearchInput
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.isPreferred123ActressAvatarUrl
import com.av123.video.data.source.parseActressSearchQuery
import com.av123.video.data.tpdb.TpdbApiException
import com.av123.video.data.tpdb.TpdbClient
import com.av123.video.data.tpdb.TpdbPerformerCandidate
import com.av123.video.ui.components.AppSnackbarHost
import com.av123.video.ui.components.EmptyState
import com.av123.video.ui.components.ErrorState
import com.av123.video.ui.components.LoadingState
import com.av123.video.ui.components.PaginationBar
import com.av123.video.ui.components.SnackbarTone
import com.av123.video.ui.components.VideoLayoutToggle
import com.av123.video.ui.components.VideoPreviewDialog
import com.av123.video.ui.components.appErrorText
import com.av123.video.ui.components.showAppSnackbar
import com.av123.video.ui.screens.detail.rememberDetailTextMetrics
import com.av123.video.ui.screens.followed.FollowGroupPickerSheet
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.rememberAppHaptics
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
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
    private val actressOverrideRepository: ActressOverrideRepository? = null,
    private val tpdbClient: TpdbClient? = null,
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
    private var tpdbSearchGeneration = 0L

    init {
        if (autoRefresh) {
            repository.refreshChannelOnEntry(path, label, siteId)
        } else {
            repository.ensureChannelLoaded(path, label, siteId)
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

    /** 全部维度恢复默认（各菜单首项）并清空搜索关键词，回到第 1 页 */
    fun resetFilters() {
        if (repository.channelPagesBySite.value[stateKey]?.isLoading == true) return
        val current = repository.channelPagesBySite.value[stateKey]
        val defaults = current?.filters
            ?.associate { it.key to (it.options.firstOrNull()?.value ?: "") }
            .orEmpty()
        // 搜索框参数（q）不在下拉维度里，重置时需显式清空
        val searchKey = current?.searchField?.key
        _filterSelections.value = buildMap {
            putAll(defaults)
            if (searchKey != null) put(searchKey, "")
        }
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
                    ActressAvatarStore.saveCroppedAvatar(appContext, keyHint, bitmap)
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
                    ActressAvatarStore.deleteLocalAvatarIfOwned(appContext, localUri)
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
            client.searchPerformersMultiVariant(name, japaneseName, token)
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
            client.searchPerformers(cleanQuery, token)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelScreen(
    title: String,
    path: String,
    siteId: String = DEFAULT_SITE_ID,
    autoRefresh: Boolean = false,
    onBack: () -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onEntryClick: (siteId: String, title: String, path: String) -> Unit,
    onSwitchActressSite: (targetSiteId: String, targetTitle: String, targetPath: String) -> Unit = { _, _, _ -> }
) {
    val container = LocalAppContainer.current
    val resolvedSiteId = container.siteRegistry.normalizeSiteId(siteId)
    val appSettings by container.appSettingsState.collectAsStateWithLifecycle()
    val followedActresses by container.followedActressRepository.actresses
        .collectAsStateWithLifecycle()
    val viewModel: ChannelViewModel = viewModel(key = "$resolvedSiteId|$path") {
        ChannelViewModel(
            repository = container.videoRepository,
            siteId = resolvedSiteId,
            path = path,
            label = title,
            crossSiteActressResolver = container.crossSiteActressResolver,
            followedActressRepository = container.followedActressRepository,
            actressOverrideRepository = container.actressOverrideRepository,
            tpdbClient = container.tpdbClient,
            settingsStore = container.settingsStore,
            tokenProvider = { container.appSettingsState.value.settings.tpdbApiToken },
            autoRefresh = autoRefresh
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val peerActress by viewModel.peerActress.collectAsStateWithLifecycle()
    val listLayout = appSettings.settings.videoLayout == VideoLayout.LIST
    val tpdbEnabled = appSettings.settings.tpdbEnrichmentEnabled
    val tpdbHasToken = appSettings.settings.tpdbApiToken.isNotBlank()
    val targetPeerSiteId = remember(resolvedSiteId) {
        if (resolvedSiteId == LTXJAV_SITE_ID) DEFAULT_SITE_ID else LTXJAV_SITE_ID
    }
    val targetPeerSiteLabel = remember(targetPeerSiteId) {
        if (container.siteRegistry.hasSite(targetPeerSiteId)) {
            container.siteRegistry.shortBadge(targetPeerSiteId)
        } else {
            ""
        }
    }
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) {
        viewModel.snackbarEvents.collect { (message, tone) ->
            snackbarHostState.showAppSnackbar(message = message, tone = tone)
        }
    }

    var showCustomAvatarDialog by remember { mutableStateOf(false) }
    var customAvatarDraftUrl by remember { mutableStateOf("") }
    var cropCustomImageUrl by remember { mutableStateOf<String?>(null) }
    var showManualJapaneseNameDialog by remember { mutableStateOf(false) }
    var showCoverPickerSheet by remember { mutableStateOf(false) }
    var cropTargetVideo by remember { mutableStateOf<Video?>(null) }
    var showTpdbMatchSheet by remember { mutableStateOf(false) }
    var showManualBindSheet by remember { mutableStateOf(false) }
    val followPickerScope = rememberCoroutineScope()
    val followPickerLoadJob = remember { arrayOfNulls<Job>(1) }
    var followPickerState by remember { mutableStateOf<FollowPickerState?>(null) }
    val context = LocalContext.current
    val resources = LocalResources.current
    val clipboard = remember(context) {
        context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    }
    val actressHomepageUrl = remember(resolvedSiteId, path) {
        val baseUrl = container.siteRegistry.siteConfig(resolvedSiteId).baseUrl
        SiteUrls.resolve(baseUrl, path)
    }
    val onOpenActressHomepage: (() -> Unit)? = remember(actressHomepageUrl, context, resources) {
        if (actressHomepageUrl.isBlank()) null
        else {
            {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(actressHomepageUrl))
                runCatching { context.startActivity(intent) }.onFailure {
                    viewModel.showMessage(
                        resources.getString(R.string.actress_open_homepage_failed),
                        SnackbarTone.Error
                    )
                }
            }
        }
    }
    val onCopyActressName: (String) -> Unit = { copied ->
        val clean = copied.trim()
        if (clean.isNotBlank()) {
            clipboard?.setPrimaryClip(ClipData.newPlainText(null, clean))
            viewModel.showMessage(
                resources.getString(R.string.actress_copy_name_copied, clean),
                SnackbarTone.Success
            )
        }
    }
    val tpdbSheetState by viewModel.tpdbSheetState.collectAsStateWithLifecycle()
    val manualBindSheetState by viewModel.manualBindSheetState.collectAsStateWithLifecycle()
    val pageCodeVideos = remember(state.videos) {
        extractDeduplicatedPageCodeVideos(state.videos)
    }
    val haptics = rememberAppHaptics()
    val filterSelections by viewModel.filterSelections.collectAsStateWithLifecycle()
    val isPullRefreshing by viewModel.isPullRefreshing.collectAsStateWithLifecycle()
    val refreshTick by viewModel.refreshFinishTick.collectAsStateWithLifecycle()

    // 下拉刷新完成后的瞬间反馈：内容快速压暗再淡入（约 380ms），
    // 即使网页数据没变化，用户也能明确感知“刷新过了”
    val refreshAlpha = remember { Animatable(1f) }
    LaunchedEffect(refreshTick) {
        if (refreshTick > 0L) {
            refreshAlpha.snapTo(Motion.REFRESH_DIM)
            refreshAlpha.animateTo(
                targetValue = 1f,
                animationSpec = Motion.Refresh
            )
        }
    }
    val refreshFlashModifier = Modifier.graphicsLayer { alpha = refreshAlpha.value }

    // 长按封面弹出的预览视频；null 表示弹窗关闭
    var previewVideo by remember { mutableStateOf<Video?>(null) }
    // 弹窗是独立窗口：把开关交给外壳，弹窗期间整体模糊页面内容，遮罩透出磨砂。
    // 在打开回调里同步置位，避免弹窗与模糊落在不同帧。
    val previewOpen = LocalPreviewOpen.current
    DisposableEffect(Unit) {
        onDispose { previewOpen.value = false }
    }

    // 女演员页顶栏搜索：false=显示搜索图标（首页同款），true=就地浮出全宽搜索框
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    // 搜索展开时系统返回键优先收起搜索框，而不是直接退出页面
    BackHandler(enabled = searchExpanded) { searchExpanded = false }
    val actressSearchField = state.searchField
    val actressSearchQuery = actressSearchField?.key?.let { filterSelections[it] }.orEmpty()
    val exactActressTarget = remember(actressSearchQuery) {
        parseActressSearchQuery(actressSearchQuery).exactName
    }
    val detailTextMetrics = rememberDetailTextMetrics()
    val isActressDetailPage = remember(path, state.actressProfile) {
        state.actressProfile != null || extractActressSlugFromPath(path) != null
    }
    val countSubtitle = state.totalCountText
        ?: state.totalCount?.let { count ->
            when {
                exactActressTarget != null ->
                    stringResource(R.string.channel_actress_exact_count, count)
                isActressesIndexPath(path) ->
                    stringResource(R.string.channel_actress_count, count)
                else ->
                    stringResource(R.string.channel_video_count, count)
            }
        }

    Scaffold(
        snackbarHost = { AppSnackbarHost(snackbarHostState) },
        topBar = {
            Crossfade(
                targetState = searchExpanded,
                animationSpec = Motion.Overlay,
                label = "channelTopBar"
            ) { expanded ->
                if (expanded && actressSearchField != null) {
                    // 浮出态：返回箭头收起 + 全宽搜索框（自动聚焦，回车提交 q）
                    TopAppBar(
                        title = {
                            ActressSearchExpandedField(
                                hint = actressSearchField.hint,
                                committedQuery = filterSelections[actressSearchField.key].orEmpty(),
                                onSubmit = { query ->
                                    viewModel.submitSearch(actressSearchField.key, query)
                                }
                            )
                        },
                        navigationIcon = {
                            IconButton(
                                onClick = {
                                    haptics.tick()
                                    searchExpanded = false
                                }
                            ) {
                                Icon(
                                    imageVector = AppIcons.ArrowBack,
                                    contentDescription = stringResource(R.string.channel_back)
                                )
                            }
                        },
                        windowInsets = WindowInsets(0, 0, 0, 0)
                    )
                } else {
                    TopAppBar(
                        expandedHeight = when {
                            !isActressDetailPage -> TopAppBarDefaults.TopAppBarExpandedHeight
                            countSubtitle == null -> detailTextMetrics.topBarHeightDp.dp
                            else -> maxOf(detailTextMetrics.topBarHeightDp, 60).dp
                        },
                        title = {
                            // 页头 .pagehead__count 作副标题：优先展示网页原文
                            // （视频页“361,346个视频”、女演员页“36,558位女演员”单位不同）；
                            // 只有数值没有原文时回退“N 个视频”格式
                            Column {
                                Text(
                                    text = title,
                                    style = if (isActressDetailPage) {
                                        MaterialTheme.typography.titleMedium.copy(
                                            fontSize = detailTextMetrics.headerCodeFontSp.sp,
                                            lineHeight = detailTextMetrics.headerCodeLineHeightSp.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    } else {
                                        LocalTextStyle.current
                                    },
                                    maxLines = if (isActressDetailPage) detailTextMetrics.headerMaxLines else 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                countSubtitle?.let { subtitle ->
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                            }
                        },
                        navigationIcon = {
                            IconButton(
                                onClick = {
                                    haptics.tick()
                                    onBack()
                                }
                            ) {
                                Icon(
                                    imageVector = AppIcons.ArrowBack,
                                    contentDescription = stringResource(R.string.channel_back)
                                )
                            }
                        },
                        actions = {
                            // 仅女演员索引页（带 .asearch 表单）显示搜索图标，首页同款
                            if (actressSearchField != null) {
                                IconButton(
                                    onClick = {
                                        haptics.tick()
                                        searchExpanded = true
                                    }
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Search,
                                        contentDescription = stringResource(R.string.home_search),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            // 网格 / 单列切换（首页、频道、收藏、搜索共用一个偏好）
                            VideoLayoutToggle()
                        },
                        windowInsets = WindowInsets(0, 0, 0, 0)
                    )
                }
            }
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { padding ->
        val modifier = Modifier
            .padding(padding)
            .fillMaxSize()
        val hasContent = state.videos.isNotEmpty() || state.entries.isNotEmpty()

        when {
            // 索引聚合页（类别/演员/制作商/系列）：条目网格。
            // 用 isIndex 而非 entries 非空判断：女演员页筛选 0 结果时条目为空，
            // 但搜索框/筛选栏必须保留，否则用户无法改回条件
            state.isIndex -> EntriesGrid(
                entries = state.entries,
                isLoading = state.isLoading,
                currentPage = state.page,
                totalPages = state.pagination?.totalPages,
                // “集合-类别”(/cn/genres) 条目多，保留本地过滤框（网页 x-show 纯前端过滤）
                showLocalFilter = isGenresIndexPath(path),
                // 女演员页（/cn/actresses）：整行卡片 + 服务端筛选（搜索入口在顶栏）
                actressLayout = isActressesIndexPath(path),
                exactSearchTarget = exactActressTarget,
                serverFilters = state.filters,
                filterSelections = filterSelections,
                filtersEnabled = !state.isLoading,
                onFilterSelect = viewModel::applyFilter,
                onFilterReset = viewModel::resetFilters,
                onPageSelected = viewModel::loadPage,
                onEntryClick = { entryTitle, entryPath ->
                    onEntryClick(resolvedSiteId, entryTitle, entryPath)
                },
                followedActresses = followedActresses,
                onRequestFollowPicker = { target ->
                    followPickerLoadJob[0]?.cancel()
                    followPickerLoadJob[0] = followPickerScope.launch {
                        val initialGroups = container.followedActressRepository
                            .groupIdsForActress(target.path, target.japaneseName, target.name)
                        followPickerState = FollowPickerState(
                            target = target,
                            initialGroupIds = initialGroups
                        )
                    }
                },
                modifier = modifier
            )
            state.filters.isNotEmpty() -> PullToRefreshBox(
                isRefreshing = isPullRefreshing,
                onRefresh = {
                    haptics.confirm()
                    viewModel.refresh()
                },
                modifier = modifier
            ) {
                Column(Modifier.fillMaxSize().then(refreshFlashModifier)) {
                    VideoFilterBar(
                        groups = state.filters,
                        selections = filterSelections,
                        enabled = !state.isLoading,
                        onSelect = viewModel::applyFilter,
                        onReset = viewModel::resetFilters
                    )
                    when {
                        state.isLoading && state.videos.isEmpty() ->
                            LoadingState(Modifier.fillMaxSize(), listLayout = listLayout)
                        state.error != null && state.videos.isEmpty() ->
                            ErrorState(
                                message = appErrorText(state.error!!),
                                onRetry = viewModel::retry,
                                modifier = Modifier.fillMaxSize(),
                                error = state.error
                            )
                        state.videos.isEmpty() -> ChannelEmptyWithPagination(
                            state = state,
                            onRetry = viewModel::retry,
                            onPageSelected = viewModel::loadPage,
                            modifier = Modifier.fillMaxSize()
                        )
                        else -> VideosGrid(
                            state = state,
                            onVideoClick = onVideoClick,
                            onPreview = {
                                previewOpen.value = true
                                previewVideo = it
                            },
                            onPageSelected = viewModel::loadPage,
                            modifier = Modifier.fillMaxSize(),
                            actressPath = path,
                            peerActress = peerActress,
                            onSwitchPeerSite = { match ->
                                onSwitchActressSite(match.siteId, match.name.ifBlank { title }, match.path)
                            },
                            listLayout = listLayout,
                            filterSelections = filterSelections,
                            tpdbEnabled = tpdbEnabled,
                            targetPeerSiteLabel = targetPeerSiteLabel,
                            onOpenCustomAvatar = {
                                val currentProfile = state.actressProfile
                                customAvatarDraftUrl = currentProfile?.takeIf {
                                    it.hasCustomAvatar && !ActressAvatarStore.isLocalFileAvatarUrl(it.avatarUrl)
                                }?.avatarUrl.orEmpty()
                                showCustomAvatarDialog = true
                            },
                            onOpenCoverCrop = { showCoverPickerSheet = true },
                            onRestoreDefaultAvatar = { viewModel.clearCustomAvatar() },
                            onOpenManualJapaneseName = { showManualJapaneseNameDialog = true },
                            onOpenInBrowser = onOpenActressHomepage,
                            onCopyName = onCopyActressName,
                            onOpenBindPeer = if (targetPeerSiteLabel.isNotBlank()) {
                                {
                                    viewModel.openManualBindSheet(targetPeerSiteId)
                                    showManualBindSheet = true
                                }
                            } else {
                                null
                            },
                            onUnbindPeer = { viewModel.unbindManualPeerActress() },
                            onOpenTpdbMatch = {
                                viewModel.openTpdbMatchSheet()
                                showTpdbMatchSheet = true
                            },
                            onClearTpdb = { viewModel.clearTpdbEnrichment() }
                        )
                    }
                }
            }
            state.isLoading && !hasContent -> LoadingState(modifier, listLayout = listLayout)
            state.error != null && !hasContent ->
                ErrorState(
                    message = appErrorText(state.error!!),
                    onRetry = viewModel::retry,
                    modifier = modifier,
                    error = state.error
                )
            !hasContent -> ChannelEmptyWithPagination(
                state = state,
                onRetry = viewModel::retry,
                onPageSelected = viewModel::loadPage,
                modifier = modifier
            )
            else -> PullToRefreshBox(
                isRefreshing = isPullRefreshing,
                onRefresh = {
                    haptics.confirm()
                    viewModel.refresh()
                },
                modifier = modifier
            ) {
                VideosGrid(
                    state = state,
                    onVideoClick = onVideoClick,
                    onPreview = {
                        previewOpen.value = true
                        previewVideo = it
                    },
                    onPageSelected = viewModel::loadPage,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(refreshFlashModifier),
                    actressPath = path,
                    peerActress = peerActress,
                    onSwitchPeerSite = { match ->
                        onSwitchActressSite(match.siteId, match.name.ifBlank { title }, match.path)
                    },
                    listLayout = listLayout,
                    filterSelections = filterSelections,
                    tpdbEnabled = tpdbEnabled,
                    targetPeerSiteLabel = targetPeerSiteLabel,
                    onOpenCustomAvatar = {
                        val currentProfile = state.actressProfile
                        customAvatarDraftUrl = currentProfile?.takeIf {
                            it.hasCustomAvatar && !ActressAvatarStore.isLocalFileAvatarUrl(it.avatarUrl)
                        }?.avatarUrl.orEmpty()
                        showCustomAvatarDialog = true
                    },
                    onOpenCoverCrop = { showCoverPickerSheet = true },
                    onRestoreDefaultAvatar = { viewModel.clearCustomAvatar() },
                    onOpenManualJapaneseName = { showManualJapaneseNameDialog = true },
                    onOpenInBrowser = onOpenActressHomepage,
                    onCopyName = onCopyActressName,
                    onOpenBindPeer = if (targetPeerSiteLabel.isNotBlank()) {
                        {
                            viewModel.openManualBindSheet(targetPeerSiteId)
                            showManualBindSheet = true
                        }
                    } else {
                        null
                    },
                    onUnbindPeer = { viewModel.unbindManualPeerActress() },
                    onOpenTpdbMatch = {
                        viewModel.openTpdbMatchSheet()
                        showTpdbMatchSheet = true
                    },
                    onClearTpdb = { viewModel.clearTpdbEnrichment() }
                )
            }
        }
    }

    previewVideo?.let { video ->
        VideoPreviewDialog(
            video = video,
            onDismiss = {
                previewVideo = null
                previewOpen.value = false
            },
            onVideoClick = {
                previewVideo = null
                previewOpen.value = false
                onVideoClick(it.siteId, it.id)
            }
        )
    }

    if (showCustomAvatarDialog) {
        val currentProfile = state.actressProfile
        CustomAvatarDialog(
            initialUrl = customAvatarDraftUrl,
            hasCustomAvatar = currentProfile?.hasCustomAvatar == true,
            onDismiss = { showCustomAvatarDialog = false },
            onConfirm = { newUrl ->
                showCustomAvatarDialog = false
                viewModel.saveCustomAvatar(newUrl)
            },
            onCropFromUrl = { urlToCrop ->
                customAvatarDraftUrl = urlToCrop
                showCustomAvatarDialog = false
                cropCustomImageUrl = urlToCrop
            },
            onRestoreDefault = {
                showCustomAvatarDialog = false
                viewModel.clearCustomAvatar()
            }
        )
    }

    if (showManualJapaneseNameDialog) {
        val currentProfile = state.actressProfile
        ManualJapaneseNameDialog(
            initialJapaneseName = if (currentProfile?.hasCustomJapaneseName == true) {
                currentProfile.japaneseName
            } else {
                ""
            },
            hasCustomJapaneseName = currentProfile?.hasCustomJapaneseName == true,
            onDismiss = { showManualJapaneseNameDialog = false },
            onConfirm = { jaName ->
                showManualJapaneseNameDialog = false
                viewModel.saveManualJapaneseName(jaName)
            },
            onClearCustom = {
                showManualJapaneseNameDialog = false
                viewModel.clearManualJapaneseName()
            }
        )
    }

    if (showCoverPickerSheet) {
        ActressCoverPickerSheet(
            videos = state.videos,
            onSelectVideo = { picked ->
                showCoverPickerSheet = false
                cropTargetVideo = picked
            },
            onDismiss = { showCoverPickerSheet = false }
        )
    }

    cropTargetVideo?.let { targetVideo ->
        ActressAvatarCropDialog(
            video = targetVideo,
            reselectLabel = stringResource(R.string.actress_cover_crop_reselect),
            onReselect = {
                cropTargetVideo = null
                showCoverPickerSheet = true
            },
            onDismiss = { cropTargetVideo = null },
            onConfirmBitmap = { cropped ->
                cropTargetVideo = null
                viewModel.saveCroppedAvatar(context.applicationContext, cropped)
            }
        )
    }

    cropCustomImageUrl?.let { targetUrl ->
        ActressAvatarCropDialog(
            imageUrl = targetUrl,
            reselectLabel = stringResource(R.string.actress_custom_avatar_reedit_url),
            onReselect = {
                customAvatarDraftUrl = targetUrl
                cropCustomImageUrl = null
                showCustomAvatarDialog = true
            },
            onDismiss = { cropCustomImageUrl = null },
            onConfirmBitmap = { cropped ->
                cropCustomImageUrl = null
                viewModel.saveCroppedAvatar(context.applicationContext, cropped)
            }
        )
    }

    if (showTpdbMatchSheet) {
        TpdbMatchSheet(
            state = tpdbSheetState,
            hasToken = tpdbHasToken,
            codeChips = pageCodeVideos.map { it.first },
            onSaveTokenAndSearch = { token -> viewModel.saveTpdbTokenAndSearch(token) },
            onQueryChange = viewModel::updateTpdbQuery,
            onSearch = { q -> viewModel.searchTpdbByQuery(q) },
            onLookupByCode = { code -> viewModel.lookupTpdbByCode(code) },
            onSelectCandidate = viewModel::selectTpdbCandidate,
            onForceAvatarChange = viewModel::updateTpdbForceAvatar,
            onConfirmApply = { candidate, force ->
                showTpdbMatchSheet = false
                viewModel.applyTpdbCandidate(candidate, force)
            },
            onDismiss = { showTpdbMatchSheet = false }
        )
    }

    if (showManualBindSheet && targetPeerSiteLabel.isNotBlank()) {
        ManualCrossSiteBindSheet(
            targetPeerLabel = targetPeerSiteLabel,
            state = manualBindSheetState,
            codeVideos = pageCodeVideos,
            onQueryChange = viewModel::updateManualBindQuery,
            onSearch = { q -> viewModel.searchManualBindPeer(targetPeerSiteId, q) },
            onLookupByVideo = { code, video ->
                viewModel.lookupManualBindByVideo(targetPeerSiteId, code, video)
            },
            onSelectCandidate = { candidate ->
                viewModel.dismissManualBindSheet()
                showManualBindSheet = false
                viewModel.bindManualPeerActress(candidate, targetPeerSiteLabel)
            },
            onDismiss = {
                viewModel.dismissManualBindSheet()
                showManualBindSheet = false
            }
        )
    }

    followPickerState?.let { pickerState ->
        val target = pickerState.target
        val targetSiteId = target.siteId.ifBlank { resolvedSiteId }
        val groups by container.followedActressRepository.groups
            .collectAsStateWithLifecycle(initialValue = emptyList())
        val isTargetFollowed = remember(followedActresses, target.path, target.japaneseName, target.name) {
            followedActresses.any {
                it.matches(target.path, target.japaneseName, target.name)
            }
        }
        key(targetSiteId, target.path) {
            FollowGroupPickerSheet(
                groups = groups,
                initialGroupIds = pickerState.initialGroupIds,
                isFollowed = isTargetFollowed,
                createGroup = { name -> container.followedActressRepository.createGroup(name) },
                onConfirm = { targetGroupIds ->
                    followPickerScope.launch {
                        container.followedActressRepository.followWithGroups(
                            actress = FollowedActress(
                                path = target.path,
                                name = target.name,
                                avatarUrl = target.avatarUrl,
                                meta = target.meta,
                                primarySiteId = targetSiteId,
                                japaneseName = target.japaneseName,
                                sitePaths = mapOf(targetSiteId to target.path)
                            ),
                            targetGroupIds = targetGroupIds
                        )
                    }
                },
                onUnfollow = {
                    followPickerScope.launch {
                        container.followedActressRepository.unfollow(
                            target.path,
                            target.japaneseName,
                            target.name
                        )
                    }
                },
                onDismiss = {
                    followPickerLoadJob[0]?.cancel()
                    followPickerState = null
                }
            )
        }
    }
}

private data class FollowPickerState(
    val target: ActressFollowPickerTarget,
    val initialGroupIds: Set<Long>
)

private fun extractDeduplicatedPageCodeVideos(videos: List<Video>): List<Pair<String, Video>> {
    val seen = LinkedHashSet<String>()
    return videos.mapNotNull { video ->
        val code = VideoCodeNormalizer.normalizeCode(video.code.ifBlank { video.id })
        if (code.isBlank() || !seen.add(code)) null else code to video
    }.take(6)
}

/** 列表空态时仍保留底部分页条（如多页筛选或末页空态），避免用户无法翻回上一页或首页 */
@Composable
private fun ChannelEmptyWithPagination(
    state: CategoryPageState,
    onRetry: () -> Unit,
    onPageSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        EmptyState(
            icon = AppIcons.VideoLibraryOutline,
            title = stringResource(R.string.channel_empty_title),
            subtitle = stringResource(R.string.channel_empty_subtitle),
            actionText = stringResource(R.string.common_retry),
            onAction = onRetry,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        )
        state.pagination?.takeIf { it.totalPages > 1 }?.let { pager ->
            PaginationBar(
                currentPage = state.page.coerceIn(1, pager.totalPages),
                totalPages = pager.totalPages,
                enabled = !state.isLoading,
                onPageSelected = onPageSelected,
                modifier = Modifier.padding(bottom = 16.dp)
            )
        }
    }
}
