package com.av123.video.ui.screens.search

import com.av123.video.ui.icons.AppIcons

import com.av123.video.ui.theme.AppShapes

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import com.av123.video.data.source.SearchSuggestion
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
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
import com.av123.video.LocalBottomBarInset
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
import com.av123.video.ui.components.rememberSystemMotionEnabled
import com.av123.video.ui.lock.LocalAppLockState
import com.av123.video.ui.components.GlassButtonGroup
import com.av123.video.ui.components.GlassGroupIconButton
import com.av123.video.ui.components.GlassIconButton
import com.av123.video.ui.components.LocalPreviewAnchorState
import com.av123.video.ui.components.PaginationBar
import com.av123.video.ui.components.PreviewAnchorState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import com.av123.video.ui.components.SiteSwitcherPill
import com.av123.video.ui.components.appErrorText
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.components.VideoGridCard
import com.av123.video.ui.components.VideoListRow
import com.av123.video.ui.components.VideoPreviewDialog
import com.av123.video.ui.components.AppGlassPill
import com.av123.video.ui.theme.GlassStyles
import com.av123.video.ui.components.GlassSurfacePresets
import com.av123.video.ui.theme.LocalLiquidGlassMode
import com.av123.video.ui.components.appGlassSurface
import com.av123.video.ui.util.ScrollToTopOnChangeEffect
import com.av123.video.ui.util.rememberAppHaptics
import com.av123.video.data.prefs.LiquidGlassMode
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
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
 * 计算搜索页当前允许展示的站点列表：
 * 搜索前与搜索结果页均保留全部已启用站点（如 `[123 | LTX | Guru]`），
 * 切换胶囊仅切换目标站点，不自动重新发起搜索，需用户点击搜索按钮确认。
 */
internal fun resolveVisibleSearchSites(
    allSites: List<JsoupSiteConfig>,
    @Suppress("UNUSED_PARAMETER") activeSiteId: String,
    @Suppress("UNUSED_PARAMETER") hasActiveQuery: Boolean
): List<JsoupSiteConfig> = allSites

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    onBack: () -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onEntryClick: (siteId: String, title: String, path: String) -> Unit = { _, _, _ -> }
) {
    val container = LocalAppContainer.current
    val allSites = container.siteRegistry.allConfigs()
    // 搜索历史统一使用单一列表（主库 videohub.db，三站共享，最多 100 条）
    val viewModel: SearchViewModel = viewModel {
        SearchViewModel(
            repository = container.videoRepository,
            searchHistoryRepository = container.searchHistoryRepository
        )
    }
    val ui by viewModel.uiState.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val suggestions by viewModel.suggestions.collectAsStateWithLifecycle()
    val suggestionsLoading by viewModel.suggestionsLoading.collectAsStateWithLifecycle()
    val visibleSites = remember(allSites, ui.siteId, ui.keyword) {
        resolveVisibleSearchSites(
            allSites = allSites,
            activeSiteId = ui.siteId,
            hasActiveQuery = ui.keyword.isNotBlank()
        )
    }
    val switchSearchSite: (String) -> Unit = { targetSite ->
        container.switchActiveSite(targetSite)
        viewModel.switchSite(targetSite, autoSearch = false)
    }
    val switchAndSearchSite: (String) -> Unit = { targetSite ->
        container.switchActiveSite(targetSite)
        viewModel.switchSite(targetSite, autoSearch = true)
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
    val previewAnchorState = remember { PreviewAnchorState() }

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
    val resultsGridState = rememberLazyGridState()
    val glassMode = LocalLiquidGlassMode.current
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val inputGlassStyle = GlassStyles.buttonStyle(mode = glassMode)
    val currentSurface = when {
        ui.isLoading && ui.videos.isEmpty() -> SearchSurface.Loading
        ui.error != null && ui.videos.isEmpty() -> SearchSurface.Error
        ui.keyword.isBlank() -> SearchSurface.Idle
        ui.videos.isEmpty() -> SearchSurface.Empty
        else -> SearchSurface.Results
    }
    val hasSwitcherPill = visibleSites.size > 1
    val motionEnabled = rememberSystemMotionEnabled()
    val isLockedOrPending = LocalAppLockState.current?.isLockedOrPendingRelock() == true
    val animateOverlays = motionEnabled && !isLockedOrPending
    val suggestionsEnter = remember(animateOverlays) {
        if (animateOverlays) {
            fadeIn(
                animationSpec = tween(
                    durationMillis = Motion.FADE_THROUGH_MS,
                    easing = Motion.EmphasizedDecelerateEasing
                )
            ) + slideInVertically(
                animationSpec = tween(
                    durationMillis = Motion.FADE_THROUGH_MS,
                    easing = Motion.EmphasizedDecelerateEasing
                ),
                initialOffsetY = { -it / 8 }
            )
        } else {
            EnterTransition.None
        }
    }
    val suggestionsExit = remember(animateOverlays) {
        if (animateOverlays) {
            fadeOut(
                animationSpec = tween(
                    durationMillis = Motion.OVERLAY_MS,
                    easing = Motion.EmphasizedAccelerateEasing
                )
            ) + slideOutVertically(
                animationSpec = tween(
                    durationMillis = Motion.OVERLAY_MS,
                    easing = Motion.EmphasizedAccelerateEasing
                ),
                targetOffsetY = { -it / 8 }
            ) + scaleOut(
                animationSpec = tween(
                    durationMillis = Motion.OVERLAY_MS,
                    easing = Motion.EmphasizedAccelerateEasing
                ),
                targetScale = 0.965f,
                transformOrigin = TransformOrigin(0.5f, 0f)
            )
        } else {
            ExitTransition.None
        }
    }
    val idleQuery = input.trim()
    val showIdleSuggestions = !isLockedOrPending &&
        currentSurface == SearchSurface.Idle &&
        activeSupportsSuggestions &&
        idleQuery.isNotEmpty() &&
        (suggestions.isNotEmpty() || suggestionsLoading)
    val idleSuggestionsSnapshot = remember { mutableStateOf<List<SearchSuggestion>>(emptyList()) }
    val idleLoadingSnapshot = remember { mutableStateOf(false) }
    LaunchedEffect(showIdleSuggestions, suggestions, suggestionsLoading) {
        if (showIdleSuggestions) {
            idleSuggestionsSnapshot.value = suggestions
            idleLoadingSnapshot.value = suggestionsLoading
        }
    }
    // 已有搜索结果时重新键入新关键词：计算是否显示悬浮联想面板
    val showFloatingSuggestions = !isLockedOrPending &&
        activeSupportsSuggestions &&
        ui.keyword.isNotBlank() &&
        idleQuery.isNotEmpty() &&
        idleQuery != ui.keyword &&
        (suggestions.isNotEmpty() || suggestionsLoading)
    val showFloatingSuggestionsPanel = showFloatingSuggestions && suggestions.isNotEmpty()
    val floatingSuggestionsSnapshot = remember { mutableStateOf<List<SearchSuggestion>>(emptyList()) }
    val floatingLoadingSnapshot = remember { mutableStateOf(false) }
    LaunchedEffect(showFloatingSuggestions, suggestions, suggestionsLoading) {
        if (showFloatingSuggestions) {
            floatingSuggestionsSnapshot.value = suggestions
            floatingLoadingSnapshot.value = suggestionsLoading
        }
    }
    val showResultsPill by remember(
        currentSurface,
        hasSwitcherPill,
        resultsGridState,
        showFloatingSuggestionsPanel
    ) {
        derivedStateOf {
            currentSurface == SearchSurface.Results &&
                hasSwitcherPill &&
                !showFloatingSuggestionsPanel &&
                resultsGridState.firstVisibleItemIndex == 0
        }
    }
    CompositionLocalProvider(LocalPreviewAnchorState provides previewAnchorState) {
        Box(modifier = Modifier.fillMaxSize()) {
        // 移除整页横滑切换：仅保留 SiteSwitcherPill 按钮自身滑动动画，
        // 同时保持单一 Crossfade 树，彻底消除 LTX ↔ Guru 切换时搜索历史闪现/重挂载。
        // 玻璃切站胶囊与联想面板均移至本 hazeSource 的兄弟层，杜绝源内自采样。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(state = pageHazeState, zIndex = 0f)
        ) {
            Crossfade(
                targetState = currentSurface,
                animationSpec = Motion.FadeThrough,
                label = "searchSurface"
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

                    // 尚未发起搜索：下方展示统一搜索历史或空态（顶部胶囊与联想面板在源外兄弟层绘制）
                    SearchSurface.Idle -> {
                        SearchIdlePageContent(
                            query = input.trim(),
                            history = history,
                            hasSwitcherPill = hasSwitcherPill,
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
                                    switchAndSearchSite(peerSiteId)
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

                    // 结果网格（切站胶囊位于源外兄弟层并随第 0 项同步平移；联想面板展开时隐藏标题文字防止重影）
                    SearchSurface.Results -> SearchResults(
                        ui = ui,
                        sites = visibleSites,
                        gridState = resultsGridState,
                        listLayout = listLayout,
                        hideHeaderForSuggestions = showFloatingSuggestionsPanel,
                        animateHeaderFade = animateOverlays,
                        onPreview = { previewVideo = it },
                        onVideoClick = onVideoClick,
                        onPageSelected = { page -> viewModel.search(ui.keyword, page) }
                    )
                }
            }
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
                val capsuleModifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 8.dp)
                    .height(42.dp)
                    .appGlassSurface(
                        hazeState = pageHazeState,
                        style = inputGlassStyle,
                        shape = AppShapes.Pill,
                        elevation = GlassSurfacePresets.FilterChip,
                        fallbackColor = MaterialTheme.colorScheme.surfaceVariant,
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

        // 以下源外兄弟浮层均置于 FloatingGlassHeader 之后，避免被顶栏 overflowHeight 渐进模糊遮罩覆盖。
        // 搜索前：切站胶囊
        if (currentSurface == SearchSurface.Idle && hasSwitcherPill) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(top = floatingHeaderTopInset() + 6.dp)
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SiteSwitcherPill(
                    sites = visibleSites,
                    activeSiteId = ui.siteId,
                    onSelectSite = switchSearchSite,
                    selectionFraction = null,
                    hazeState = pageHazeState
                )
            }
        }

        // 搜索前：联想面板（独立置于 Idle 条件之外，提交搜索/清空输入时保留快照柔和退场且禁用点击）
        AnimatedVisibility(
            visible = showIdleSuggestions,
            enter = suggestionsEnter,
            exit = suggestionsExit,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(
                    top = floatingHeaderTopInset() + 6.dp + if (hasSwitcherPill) 46.dp else 0.dp,
                    start = 16.dp,
                    end = 16.dp
                ),
            label = "searchIdleSuggestions"
        ) {
            val isInteractive = transition.targetState == EnterExitState.Visible && !isLockedOrPending
            val displaySuggestions = if (isInteractive) suggestions else idleSuggestionsSnapshot.value
            val displayLoading = if (isInteractive) {
                suggestionsLoading
            } else {
                idleLoadingSnapshot.value && displaySuggestions.isEmpty()
            }
            SearchSuggestionsPanel(
                suggestions = displaySuggestions,
                isLoading = displayLoading,
                interactive = isInteractive,
                hazeState = pageHazeState,
                onSuggestionClick = handleSuggestionClick,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }

        // 搜索结果态：切站胶囊随第 0 项平移；外层 clipToBounds 贴合顶栏底边，向上滚入顶栏下方时干净裁剪不压搜索框
        if (showResultsPill) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(top = floatingHeaderTopInset())
                    .clipToBounds()
            ) {
                SiteSwitcherPill(
                    sites = visibleSites,
                    activeSiteId = ui.siteId,
                    onSelectSite = switchSearchSite,
                    selectionFraction = null,
                    hazeState = pageHazeState,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 8.dp, end = 16.dp, bottom = 8.dp)
                        .graphicsLayer {
                            translationY = -resultsGridState.firstVisibleItemScrollOffset.toFloat()
                        }
                )
            }
        }

        // 已有搜索结果时重新键入新关键词：在玻璃顶栏下方悬浮展示联想面板（首行不被顶栏渐进模糊遮盖）
        AnimatedVisibility(
            visible = showFloatingSuggestions,
            enter = suggestionsEnter,
            exit = suggestionsExit,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(
                    top = floatingHeaderTopInset() + 6.dp,
                    start = 16.dp,
                    end = 16.dp
                ),
            label = "searchFloatingSuggestions"
        ) {
            val isInteractive = transition.targetState == EnterExitState.Visible && !isLockedOrPending
            val displaySuggestions = if (isInteractive) suggestions else floatingSuggestionsSnapshot.value
            val displayLoading = if (isInteractive) {
                suggestionsLoading
            } else {
                floatingLoadingSnapshot.value && displaySuggestions.isEmpty()
            }
            SearchSuggestionsPanel(
                suggestions = displaySuggestions,
                isLoading = displayLoading,
                interactive = isInteractive,
                hazeState = pageHazeState,
                onSuggestionClick = handleSuggestionClick
            )
        }

        // 已有结果时再次搜索：顶部细进度条，置于顶栏之上避免被模糊遮罩淡化
        if (ui.isLoading && ui.videos.isNotEmpty()) {
            LinearProgressIndicator(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(top = floatingHeaderTopInset())
            )
        }
        }
    }

    previewVideo?.let { video ->
        VideoPreviewDialog(
            video = video,
            sourceBounds = previewAnchorState.boundsInRoot,
            onDismiss = {
                previewVideo = null
                previewAnchorState.clear()
            },
            onVideoClick = {
                previewVideo = null
                previewAnchorState.clear()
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
 * 搜索前页面内容：展示统一搜索历史或引导空态。
 * 顶部切站胶囊与联想面板已移至 hazeSource 兄弟层，此处仅预留胶囊高度间距。
 */
@Composable
private fun SearchIdlePageContent(
    query: String,
    history: List<String>,
    hasSwitcherPill: Boolean,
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
            .padding(top = floatingHeaderTopInset() + 6.dp + if (hasSwitcherPill) 46.dp else 0.dp)
    ) {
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
    "channels" -> "片商"
    "networks" -> "网络"
    else -> group
}

/**
 * 液态玻璃搜索联想建议面板（支持直接跳转演员/类别/片商/网络实体页，无路由的条目退回关键词搜索）。
 * 进度条与玻璃背景分离在兄弟节点，玻璃层统一使用 [GlassStyles.menuStyle]。
 */
@Composable
private fun SearchSuggestionsPanel(
    suggestions: List<SearchSuggestion>,
    isLoading: Boolean,
    interactive: Boolean,
    hazeState: dev.chrisbanes.haze.HazeState?,
    onSuggestionClick: (SearchSuggestion) -> Unit,
    modifier: Modifier = Modifier
) {
    val glassMode = LocalLiquidGlassMode.current
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val panelShape = AppShapes.Large
    val baseMenuStyle = GlassStyles.menuStyle(mode = glassMode)
    // 联想面板叠在结果列表与亮色封面图之上时，在不削弱全局 ULTRA 光学参数、且不叠加外层底色的前提下，
    // 仅在本面板派生样式内适度提高玻璃内部染色与压低深色白点，确保文字清晰且保留通透毛玻璃质感。
    val panelStyle = remember(
        baseMenuStyle,
        glassMode,
        isDark,
        scheme.surfaceContainer,
        scheme.surfaceContainerLowest
    ) {
        if (glassMode == LiquidGlassMode.NONE) {
            baseMenuStyle
        } else if (isDark) {
            val darkSurface = lerp(scheme.surfaceContainer, Color.Black, 0.45f)
            baseMenuStyle.then {
                backgroundColor(darkSurface.copy(alpha = if (glassMode == LiquidGlassMode.ULTRA) 0.90f else 0.94f))
                tint(darkSurface.copy(alpha = if (glassMode == LiquidGlassMode.ULTRA) 0.70f else 0.62f))
                whitePoint(-0.16f)
                contrast(0.06f)
            }
        } else {
            val lightSurface = scheme.surfaceContainerLowest
            baseMenuStyle.then {
                backgroundColor(lightSurface.copy(alpha = if (glassMode == LiquidGlassMode.ULTRA) 0.88f else 0.92f))
                tint(lightSurface.copy(alpha = if (glassMode == LiquidGlassMode.ULTRA) 0.56f else 0.52f))
            }
        }
    }
    Column(modifier = modifier.fillMaxWidth()) {
        if (isLoading) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp)
                    .clip(AppShapes.Pill)
            )
            if (suggestions.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
            }
        }
        if (suggestions.isNotEmpty()) {
            AppGlassPill(
                hazeState = hazeState,
                style = panelStyle,
                shape = panelShape,
                elevation = GlassSurfacePresets.SuggestionPanel,
                fallbackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentAlignment = Alignment.TopStart,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState(), enabled = interactive)
                ) {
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
                                .clickable(enabled = interactive) { onSuggestionClick(item) }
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
    // 维护退场中的关键词，删除单项时原地柔和淡出后再释放占位
    val displayedKeywords = remember { mutableStateListOf<String>().apply { addAll(keywords) } }
    val exitingKeywords = remember { mutableStateMapOf<String, Boolean>() }

    LaunchedEffect(keywords) {
        val targetSet = keywords.toSet()
        keywords.forEach { exitingKeywords.remove(it) }
        val removed = displayedKeywords.filter { it !in targetSet }
        removed.forEach { exitingKeywords[it] = true }
        if (removed.isEmpty()) {
            displayedKeywords.clear()
            displayedKeywords.addAll(keywords)
        } else {
            val next = displayedKeywords
                .filter { it in targetSet || exitingKeywords.containsKey(it) }
                .toMutableList()
            keywords.forEachIndexed { index, keyword ->
                if (keyword !in next) {
                    next.add(index.coerceIn(0, next.size), keyword)
                }
            }
            displayedKeywords.clear()
            displayedKeywords.addAll(next)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = 4.dp,
                bottom = 24.dp + LocalBottomBarInset.current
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
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(animationSpec = Motion.layoutSpring()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            displayedKeywords.forEach { keyword ->
                key(keyword) {
                    val isExiting = exitingKeywords[keyword] == true
                    val alpha = remember { Animatable(1f) }
                    LaunchedEffect(isExiting) {
                        if (isExiting) {
                            alpha.animateTo(0f, animationSpec = Motion.Overlay)
                            exitingKeywords.remove(keyword)
                            displayedKeywords.remove(keyword)
                        } else if (alpha.value < 1f) {
                            alpha.animateTo(1f, animationSpec = Motion.Overlay)
                        }
                    }
                    AssistChip(
                        modifier = Modifier.graphicsLayer {
                            val progress = alpha.value
                            this.alpha = progress
                            val scale = 0.92f + 0.08f * progress
                            scaleX = scale
                            scaleY = scale
                        },
                        onClick = {
                            if (!isExiting) {
                                haptics.confirm()
                                onKeywordClick(keyword)
                            }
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
                                    .clickable(enabled = !isExiting) {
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
}

@Composable
private fun SearchResults(
    ui: SearchState,
    sites: List<com.av123.video.data.source.JsoupSiteConfig>,
    gridState: LazyGridState,
    listLayout: Boolean,
    hideHeaderForSuggestions: Boolean,
    animateHeaderFade: Boolean,
    onPreview: (Video) -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    onPageSelected: (Int) -> Unit
) {
    val headerAlpha = animateFloatAsState(
        targetValue = if (hideHeaderForSuggestions) 0f else 1f,
        animationSpec = if (!animateHeaderFade) {
            snap()
        } else if (hideHeaderForSuggestions) {
            tween(
                durationMillis = Motion.OVERLAY_MS,
                easing = Motion.EmphasizedAccelerateEasing
            )
        } else {
            tween(
                durationMillis = Motion.FADE_THROUGH_MS,
                easing = Motion.EmphasizedDecelerateEasing
            )
        },
        label = "searchResultHeaderAlpha"
    )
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
            bottom = 24.dp + LocalBottomBarInset.current
        ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(if (listLayout) 8.dp else 12.dp)
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            val count = ui.totalCount ?: ui.videos.size
            val pillPlaceholderWidth = if (sites.size > 1) {
                (43.dp * sites.size) + 6.dp + 8.dp
            } else {
                0.dp
            }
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
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer { alpha = headerAlpha.value },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (sites.size > 1) {
                    Spacer(
                        modifier = Modifier
                            .width(pillPlaceholderWidth)
                            .height(38.dp)
                    )
                }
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
