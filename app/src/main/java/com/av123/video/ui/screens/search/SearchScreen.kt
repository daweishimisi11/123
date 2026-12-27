package com.av123.video.ui.screens.search

import com.av123.video.ui.icons.AppIcons

import com.av123.video.ui.theme.AppShapes

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import com.av123.video.data.source.SearchSuggestion
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.prefs.VideoLayout
import com.av123.video.data.repository.SearchState
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.JsoupSiteConfig
import com.av123.video.data.source.defaultClusterPeerSiteId
import com.av123.video.data.source.isDefaultClusterSite
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.ui.components.EmptyState
import com.av123.video.ui.components.ErrorState
import com.av123.video.ui.components.FloatingGlassHeader
import com.av123.video.ui.components.floatingHeaderTopInset
import com.av123.video.ui.components.GlassButtonGroup
import com.av123.video.ui.components.GlassGroupIconButton
import com.av123.video.ui.components.GlassIconButton
import com.av123.video.ui.components.PaginationBar
import com.av123.video.ui.components.SiteHorizontalPager
import com.av123.video.ui.components.rememberSitePagerState
import com.av123.video.ui.components.sitePagerSelectionFraction
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import com.av123.video.ui.components.SiteSwitcherPill
import com.av123.video.ui.components.appErrorText
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.components.VideoGridCard
import com.av123.video.ui.components.VideoListRow
import com.av123.video.ui.components.VideoPreviewDialog
import com.av123.video.ui.theme.GlassStyles
import com.av123.video.ui.theme.LocalLiquidGlassMode
import com.av123.video.ui.util.ScrollToTopOnChangeEffect
import com.av123.video.ui.util.rememberAppHaptics
import com.av123.video.data.prefs.LiquidGlassMode
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.glass.hazeGlass
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * 搜索页：顶部为返回键 + 搜索输入框（回车/搜索按钮提交），
 * 下方两列网格展示结果，交互与首页分类列表一致。
 *
 * 搜索请求地址：{baseUrl}/cn/search?keyword=<关键词>
 */

/** 搜索关键词最大字数（按码点计，避免切断 emoji 等代理对） */
private const val SEARCH_MAX_LENGTH = 15

/** 连续空白归一，与搜索历史的规范化口径一致 */
private val SEARCH_WHITESPACE = Regex("\\s+")

/**
 * 输入阶段清洗：去掉控制字符（粘贴带来的换行/制表符）、全角空格转半角，
 * 并按码点截断到上限。首尾空白留到提交时处理，避免输入过程中光标跳动。
 */
private fun sanitizeSearchInput(text: String): String {
    val cleaned = buildString(text.length) {
        text.forEach { ch ->
            when {
                ch.isISOControl() -> Unit
                ch == '\u3000' -> append(' ')
                else -> append(ch)
            }
        }
    }
    if (cleaned.codePointCount(0, cleaned.length) <= SEARCH_MAX_LENGTH) return cleaned
    return cleaned.substring(0, cleaned.offsetByCodePoints(0, SEARCH_MAX_LENGTH))
}

/**
 * 计算搜索页当前允许展示和横滑切换的站点列表：
 * - 搜索前（未提交关键词）：保留全部站点（如 `[123 | LTX | Guru]`），方便选定搜索目标；
 * - 搜索后（已有关键词）：
 *   - 若当前属于默认聚类（123 / LTX），仅保留聚类内部互切；
 *   - 若当前属于独立站点（Guru），仅保留当前站，禁止跨无重合数据的站点互切。
 */
internal fun resolveVisibleSearchSites(
    allSites: List<JsoupSiteConfig>,
    activeSiteId: String,
    hasActiveQuery: Boolean
): List<JsoupSiteConfig> {
    if (!hasActiveQuery || allSites.size <= 1) return allSites
    return if (isDefaultClusterSite(activeSiteId)) {
        allSites.filter { isDefaultClusterSite(it.id) }.ifEmpty { allSites }
    } else {
        allSites.filter { it.id == activeSiteId }.ifEmpty { listOfNotNull(allSites.firstOrNull()) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    onBack: () -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onEntryClick: (siteId: String, title: String, path: String) -> Unit = { _, _, _ -> }
) {
    val container = LocalAppContainer.current
    val allSites = container.siteRegistry.allConfigs()
    val workspaceIds = remember(allSites) {
        allSites.map { container.workspaceRegistry.workspaceIdForSite(it.id) }.distinct()
    }
    val viewModel: SearchViewModel = viewModel {
        SearchViewModel(
            repository = container.videoRepository,
            searchHistoryProvider = { wsId ->
                container.workspaceManager.containerForWorkspace(wsId).searchHistoryRepository
            },
            activeWorkspaceIdFlow = container.activeWorkspaceId,
            workspaceIds = workspaceIds
        )
    }
    val ui by viewModel.uiState.collectAsStateWithLifecycle()
    val historyByWorkspace by viewModel.historyByWorkspace.collectAsStateWithLifecycle()
    val suggestions by viewModel.suggestions.collectAsStateWithLifecycle()
    val suggestionsLoading by viewModel.suggestionsLoading.collectAsStateWithLifecycle()
    val visibleSites = remember(allSites, ui.siteId, ui.keyword) {
        resolveVisibleSearchSites(
            allSites = allSites,
            activeSiteId = ui.siteId,
            hasActiveQuery = ui.keyword.isNotBlank()
        )
    }
    val visibleSiteKey = remember(visibleSites) { visibleSites.joinToString("|") { it.id } }
    val switchSearchSite: (String) -> Unit = { targetSite ->
        container.switchActiveSite(targetSite)
        viewModel.switchSite(targetSite)
    }
    val appSettings by container.appSettingsState.collectAsStateWithLifecycle()
    val listLayout = appSettings.settings.videoLayout == VideoLayout.LIST
    val haptics = rememberAppHaptics()

    // 输入框内容用 rememberSaveable：进入详情页再返回时保留已输入关键词
    var input by rememberSaveable { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    // “清空搜索历史”确认弹窗
    var showClearHistoryDialog by rememberSaveable { mutableStateOf(false) }
    // 长按封面预览（123 等提供 previewUrl 的视频；LTX 无 previewUrl 不触发）
    var previewVideo by remember { mutableStateOf<Video?>(null) }

    // 进入页面自动聚焦并唤起键盘
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    val activeSupportsSuggestions = remember(ui.siteId) {
        container.siteRegistry.capabilitiesFor(ui.siteId).supportsSearchSuggestions
    }
    LaunchedEffect(input, ui.siteId, ui.keyword, activeSupportsSuggestions) {
        val trimmed = input.trim()
        if (!activeSupportsSuggestions || trimmed.isEmpty() || trimmed == ui.keyword) {
            viewModel.clearSuggestions()
        } else {
            viewModel.onQueryInputChanged(trimmed, ui.siteId)
        }
    }

    fun submitSearch(keyword: String = input) {
        // 提交时统一去首尾空白并把连续空白压成单个空格，避免同一关键词的多种写法
        val kw = keyword.trim().replace(SEARCH_WHITESPACE, " ")
        if (kw.isEmpty() || ui.isLoading) return
        if (input != kw) input = kw
        keyboardController?.hide()
        viewModel.search(kw)
    }

    val handleSuggestionClick: (SearchSuggestion) -> Unit = { suggestion ->
        haptics.tick()
        keyboardController?.hide()
        viewModel.clearSuggestions()
        val targetPath = suggestion.path
        if (!targetPath.isNullOrBlank()) {
            onEntryClick(ui.siteId, suggestion.value, targetPath)
        } else {
            input = suggestion.value
            submitSearch(suggestion.value)
        }
    }

    val pageHazeState = rememberHazeState()
    val glassMode = LocalLiquidGlassMode.current
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val inputGlassStyle = GlassStyles.buttonStyle(mode = glassMode)
    Box(modifier = Modifier.fillMaxSize()) {
        androidx.compose.runtime.key(visibleSiteKey) {
            val pagerState = rememberSitePagerState(sites = visibleSites, activeSiteId = ui.siteId)
            SiteHorizontalPager(
                sites = visibleSites,
                activeSiteId = ui.siteId,
                onSwitchSite = switchSearchSite,
                pagerState = pagerState,
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(state = pageHazeState, zIndex = 0f)
            ) { pageSite, _ ->
            val isActivePage = pageSite.id == ui.siteId
            val pageWorkspaceId = container.workspaceRegistry.workspaceIdForSite(pageSite.id)
            val pageHistory = historyByWorkspace[pageWorkspaceId].orEmpty()
            val selectionFraction = sitePagerSelectionFraction(pagerState, visibleSites.size)
            if (!isActivePage) {
                if (ui.keyword.isBlank()) {
                    // 未搜索态：每一页直接渲染自己空间的搜索历史，避免横滑切换时历史突然跳出或消失
                    SearchIdlePageContent(
                        query = input.trim(),
                        history = pageHistory,
                        sites = visibleSites,
                        activeSiteId = ui.siteId,
                        selectionFraction = selectionFraction,
                        hazeState = pageHazeState,
                        onSelectSite = switchSearchSite,
                        onKeywordClick = { keyword ->
                            input = keyword
                            submitSearch(keyword)
                        },
                        onDeleteKeyword = { keyword -> viewModel.deleteHistory(keyword) },
                        onClearAll = { showClearHistoryDialog = true }
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = floatingHeaderTopInset()),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
            } else {
                Crossfade(
                    targetState = when {
                        ui.isLoading && ui.videos.isEmpty() -> SearchSurface.Loading
                        ui.error != null && ui.videos.isEmpty() -> SearchSurface.Error
                        ui.keyword.isBlank() -> SearchSurface.Idle
                        ui.videos.isEmpty() -> SearchSurface.Empty
                        else -> SearchSurface.Results
                    },
                    animationSpec = Motion.FadeThrough,
                    label = "searchSurface_${pageSite.id}"
                ) { surface ->
                    when (surface) {
                        // 首次搜索：居中加载
                        SearchSurface.Loading ->
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .padding(top = floatingHeaderTopInset()),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }

                        // 搜索失败且无内容可展示。
                        // Crossfade 淡出期间 error 可能已清空，这里不能强解包
                        SearchSurface.Error ->
                            ErrorState(
                                message = ui.error?.let { appErrorText(it) }.orEmpty(),
                                onRetry = { viewModel.search(ui.keyword, ui.page) },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(top = floatingHeaderTopInset()),
                                error = ui.error
                            )

                        // 尚未发起搜索：顶部提供全部站点切换胶囊；下方展示搜索联想与本空间搜索历史
                        SearchSurface.Idle -> {
                            SearchIdlePageContent(
                                query = input.trim(),
                                history = pageHistory,
                                suggestions = if (activeSupportsSuggestions) suggestions else emptyList(),
                                suggestionsLoading = activeSupportsSuggestions && suggestionsLoading,
                                onSuggestionClick = handleSuggestionClick,
                                sites = visibleSites,
                                activeSiteId = ui.siteId,
                                selectionFraction = selectionFraction,
                                hazeState = pageHazeState,
                                onSelectSite = switchSearchSite,
                                onKeywordClick = { keyword ->
                                    input = keyword
                                    submitSearch(keyword)
                                },
                                onDeleteKeyword = { keyword -> viewModel.deleteHistory(keyword) },
                                onClearAll = { showClearHistoryDialog = true }
                            )
                        }

                        // 搜索完成但无结果
                        SearchSurface.Empty -> {
                            val peerSiteId = defaultClusterPeerSiteId(ui.siteId)
                            val canSwitchPeer = peerSiteId != null && container.siteRegistry.hasSite(peerSiteId)
                            val peerBadge = if (canSwitchPeer) container.siteRegistry.shortBadge(peerSiteId) else ""
                            EmptyState(
                                icon = AppIcons.SearchOffOutline,
                                title = stringResource(R.string.search_empty_title),
                                subtitle = stringResource(R.string.search_empty_subtitle, ui.keyword),
                                actionText = if (canSwitchPeer) {
                                    "在 $peerBadge 搜索"
                                } else {
                                    stringResource(R.string.action_clear_search)
                                },
                                onAction = {
                                    if (canSwitchPeer) {
                                        switchSearchSite(peerSiteId)
                                    } else {
                                        input = ""
                                        viewModel.clear()
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(top = floatingHeaderTopInset())
                            )
                        }

                        // 结果网格
                        SearchSurface.Results -> SearchResults(
                            ui = ui,
                            sites = visibleSites,
                            onSwitchSite = switchSearchSite,
                            selectionFraction = selectionFraction,
                            listLayout = listLayout,
                            hazeState = pageHazeState,
                            onPreview = { previewVideo = it },
                            onVideoClick = onVideoClick,
                            onPageSelected = { page -> viewModel.search(ui.keyword, page) }
                        )
                    }
                }
            }
            }
        }

        // 已有搜索结果时重新键入新关键词：在玻璃顶栏下方悬浮展示联想面板（不抢输入焦点）
        val showFloatingSuggestions = activeSupportsSuggestions &&
            ui.keyword.isNotBlank() &&
            input.trim().isNotEmpty() &&
            input.trim() != ui.keyword &&
            (suggestions.isNotEmpty() || suggestionsLoading)
        if (showFloatingSuggestions) {
            SearchSuggestionsPanel(
                suggestions = suggestions,
                isLoading = suggestionsLoading,
                hazeState = pageHazeState,
                onSuggestionClick = handleSuggestionClick,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(
                        top = floatingHeaderTopInset() + 6.dp,
                        start = 16.dp,
                        end = 16.dp
                    )
            )
        }

        // 已有结果时再次搜索：顶部细进度条，避免整屏闪烁
        if (ui.isLoading && ui.videos.isNotEmpty()) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = floatingHeaderTopInset())
            )
        }

        FloatingGlassHeader(
            hazeState = pageHazeState,
            modifier = Modifier.align(Alignment.TopCenter),
            navigationIcon = {
                GlassIconButton(
                    onClick = {
                        haptics.tick()
                        onBack()
                    },
                    hazeState = pageHazeState
                ) {
                    Icon(
                        imageVector = AppIcons.ArrowBack,
                        contentDescription = stringResource(R.string.search_back)
                    )
                }
            },
            title = {
                val capsuleShape = AppShapes.Pill
                val capsuleModifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 8.dp)
                    .height(42.dp)
                    .shadow(
                        elevation = if (isDark) 4.dp else 3.dp,
                        shape = capsuleShape,
                        ambientColor = Color.Black.copy(alpha = if (isDark) 0.24f else 0.10f),
                        spotColor = Color.Black.copy(alpha = if (isDark) 0.24f else 0.10f)
                    )
                    .clip(capsuleShape)
                    .then(
                        if (glassMode != LiquidGlassMode.NONE) {
                            Modifier.hazeGlass(
                                input = HazeInput.Sources(pageHazeState),
                                style = inputGlassStyle
                            )
                        } else {
                            Modifier.background(MaterialTheme.colorScheme.surfaceVariant)
                        }
                    )
                    .padding(start = 14.dp, end = 6.dp)
                Row(
                    modifier = capsuleModifier,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BasicTextField(
                        value = input,
                        onValueChange = { newText ->
                            input = sanitizeSearchInput(newText)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focusRequester),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(
                            imeAction = ImeAction.Search,
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false
                        ),
                        keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
                        decorationBox = { innerTextField ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (input.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.search_hint),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                innerTextField()
                            }
                        }
                    )
                    if (input.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable {
                                    haptics.tick()
                                    input = ""
                                    viewModel.clear()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = AppIcons.Close,
                                contentDescription = stringResource(R.string.search_clear),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            },
            actions = {
                GlassButtonGroup(
                    hazeState = pageHazeState,
                    contentColor = MaterialTheme.colorScheme.primary
                ) {
                    GlassGroupIconButton(
                        onClick = {
                            haptics.confirm()
                            submitSearch()
                        },
                        enabled = !ui.isLoading && input.isNotBlank()
                    ) {
                        Icon(
                            imageVector = AppIcons.Search,
                            contentDescription = stringResource(R.string.search_action)
                        )
                    }
                }
            }
        )
    }

    previewVideo?.let { video ->
        VideoPreviewDialog(
            video = video,
            onDismiss = { previewVideo = null },
            onVideoClick = {
                previewVideo = null
                onVideoClick(it.siteId, it.id)
            }
        )
    }

    // 清空搜索历史确认弹窗（与收藏页清空同一套交互）
    if (showClearHistoryDialog) {
        AppAlertDialog(
            onDismissRequest = { showClearHistoryDialog = false },
            title = { Text(stringResource(R.string.search_history_clear_all)) },
            text = { Text(stringResource(R.string.search_history_clear_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    haptics.confirm()
                    viewModel.clearHistory()
                    showClearHistoryDialog = false
                }) { Text(stringResource(R.string.search_history_clear_yes)) }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryDialog = false }) {
                    Text(stringResource(R.string.search_history_clear_no))
                }
            }
        )
    }
}

/**
 * 搜索前页面内容：顶部固定放置站点切换胶囊（搜索前可切换全部站点），
 * 下方根据当前页对应空间的搜索历史展示历史面板或引导空态。
 */
@Composable
private fun SearchIdlePageContent(
    query: String,
    history: List<String>,
    suggestions: List<SearchSuggestion> = emptyList(),
    suggestionsLoading: Boolean = false,
    onSuggestionClick: (SearchSuggestion) -> Unit = {},
    sites: List<JsoupSiteConfig>,
    activeSiteId: String,
    selectionFraction: Float?,
    hazeState: dev.chrisbanes.haze.HazeState?,
    onSelectSite: (String) -> Unit,
    onKeywordClick: (String) -> Unit,
    onDeleteKeyword: (String) -> Unit,
    onClearAll: () -> Unit
) {
    val visibleHistory = remember(history, query) {
        if (query.isEmpty()) history
        else history.filter { it.contains(query, ignoreCase = true) }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = floatingHeaderTopInset() + 6.dp)
    ) {
        if (sites.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SiteSwitcherPill(
                    sites = sites,
                    activeSiteId = activeSiteId,
                    onSelectSite = onSelectSite,
                    selectionFraction = selectionFraction,
                    hazeState = hazeState
                )
            }
        }
        if (query.isNotEmpty() && (suggestions.isNotEmpty() || suggestionsLoading)) {
            SearchSuggestionsPanel(
                suggestions = suggestions,
                isLoading = suggestionsLoading,
                hazeState = hazeState,
                onSuggestionClick = onSuggestionClick,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }
        when {
            visibleHistory.isNotEmpty() ->
                SearchHistoryPanel(
                    keywords = visibleHistory,
                    onKeywordClick = onKeywordClick,
                    onDeleteKeyword = onDeleteKeyword,
                    onClearAll = onClearAll
                )

            query.isEmpty() ->
                EmptyState(
                    icon = AppIcons.Search,
                    title = stringResource(R.string.search_initial_title),
                    subtitle = stringResource(R.string.search_initial_subtitle),
                    modifier = Modifier.fillMaxSize()
                )
        }
    }
}

private fun suggestionGroupLabel(group: String): String = when (group.lowercase()) {
    "pornstars" -> "演员"
    "categories" -> "类别"
    "channels" -> "厂牌"
    "networks" -> "网络"
    else -> group
}

/**
 * 液态玻璃搜索联想建议面板（支持直接跳转实体页，不可导航的 `channels` 组点击提交关键词搜索）。
 */
@Composable
private fun SearchSuggestionsPanel(
    suggestions: List<SearchSuggestion>,
    isLoading: Boolean,
    hazeState: dev.chrisbanes.haze.HazeState?,
    onSuggestionClick: (SearchSuggestion) -> Unit,
    modifier: Modifier = Modifier
) {
    val glassMode = LocalLiquidGlassMode.current
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val panelShape = AppShapes.Large
    val useGlass = glassMode != LiquidGlassMode.NONE && hazeState != null
    val panelStyle = GlassStyles.buttonStyle(mode = glassMode)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = if (isDark) 8.dp else 6.dp,
                shape = panelShape,
                ambientColor = Color.Black.copy(alpha = if (isDark) 0.30f else 0.12f),
                spotColor = Color.Black.copy(alpha = if (isDark) 0.30f else 0.12f)
            )
            .clip(panelShape)
            .then(
                if (useGlass) {
                    Modifier
                        .hazeGlass(
                            input = HazeInput.Sources(hazeState),
                            style = panelStyle
                        )
                        .background(
                            MaterialTheme.colorScheme.surfaceContainerHigh.copy(
                                alpha = if (isDark) 0.72f else 0.82f
                            )
                        )
                } else {
                    Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)
                }
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState())
        ) {
            if (isLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            suggestions.forEachIndexed { index, item ->
                if (index > 0) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                        modifier = Modifier.padding(horizontal = 14.dp)
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSuggestionClick(item) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = AppShapes.Small,
                        color = if (item.path != null) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        }
                    ) {
                        Text(
                            text = suggestionGroupLabel(item.group),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = if (item.path != null) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = item.value,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (item.count > 0) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = item.count.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        imageVector = if (item.path != null) AppIcons.ChevronRight else AppIcons.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

/**
 * 搜索历史面板：标题行（“搜索历史” + 清空按钮）+ 自动换行的历史词 chips。
 * 点击 chip 直接以该词发起搜索；chip 尾部 X 仅删除单条历史。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchHistoryPanel(
    keywords: List<String>,
    onKeywordClick: (String) -> Unit,
    onDeleteKeyword: (String) -> Unit,
    onClearAll: () -> Unit
) {
    val haptics = rememberAppHaptics()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = 4.dp,
                bottom = 12.dp
            )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.search_history_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            IconButton(
                onClick = {
                    haptics.tick()
                    onClearAll()
                }
            ) {
                Icon(
                    imageVector = AppIcons.DeleteSweep,
                    contentDescription = stringResource(R.string.search_history_clear_all),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            keywords.forEach { keyword ->
                AssistChip(
                    onClick = {
                        haptics.confirm()
                        onKeywordClick(keyword)
                    },
                    label = {
                        Text(
                            text = keyword,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = AppIcons.HistoryOutline,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    trailingIcon = {
                        Icon(
                            imageVector = AppIcons.Close,
                            contentDescription = stringResource(
                                R.string.search_history_delete,
                                keyword
                            ),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .clickable {
                                    haptics.tick()
                                    onDeleteKeyword(keyword)
                                }
                                .padding(5.dp)
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun SearchResults(
    ui: SearchState,
    sites: List<com.av123.video.data.source.JsoupSiteConfig>,
    onSwitchSite: (String) -> Unit,
    selectionFraction: Float? = null,
    listLayout: Boolean,
    hazeState: dev.chrisbanes.haze.HazeState?,
    onPreview: (Video) -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onPageSelected: (Int) -> Unit
) {
    val gridState = rememberLazyGridState()
    ScrollToTopOnChangeEffect(
        stateKey = "${ui.siteId}|${ui.keyword}|${ui.page}",
        onScrollToTop = { gridState.scrollToItem(0) }
    )
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(if (listLayout) 1 else 2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = floatingHeaderTopInset() + 4.dp,
            bottom = 24.dp
        ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(if (listLayout) 8.dp else 12.dp)
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            val count = ui.totalCount ?: ui.videos.size
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.search_result_count, ui.keyword, count),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                SiteSwitcherPill(
                    sites = sites,
                    activeSiteId = ui.siteId,
                    onSelectSite = onSwitchSite,
                    selectionFraction = selectionFraction,
                    hazeState = hazeState
                )
            }
        }
        items(ui.videos, key = { "${it.siteId}_${it.id}" }) { video ->
            val onLongClick: (() -> Unit)? = if (video.previewUrl.isNotBlank()) {
                { onPreview(video) }
            } else {
                null
            }
            if (listLayout) {
                VideoListRow(
                    video = video,
                    onClick = { onVideoClick(video.siteId, video.id) },
                    onLongClick = onLongClick
                )
            } else {
                VideoGridCard(
                    video = video,
                    onClick = { onVideoClick(video.siteId, video.id) },
                    onLongClick = onLongClick
                )
            }
        }
        // 仅当网页页脚解析到 .pager 结构（检测到多页）时显示换页组件
        ui.pagination?.let { pager ->
            item(span = { GridItemSpan(maxLineSpan) }) {
                PaginationBar(
                    currentPage = pager.currentPage,
                    totalPages = pager.totalPages,
                    enabled = !ui.isLoading,
                    onPageSelected = onPageSelected
                )
            }
        }
    }
}

/** 搜索页内容形态：作为 Crossfade 的 targetState，避免加载/空态/结果硬切 */
private enum class SearchSurface { Loading, Error, Idle, Empty, Results }
