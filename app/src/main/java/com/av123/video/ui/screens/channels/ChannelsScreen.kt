package com.av123.video.ui.screens.channels

import com.av123.video.ui.icons.AppIcons

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.av123.video.LocalAppContainer
import com.av123.video.LocalBottomBarInset
import com.av123.video.R
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.NavChannel
import com.av123.video.data.model.NavChannelGroup
import com.av123.video.data.model.isUsableAvatarUrl
import com.av123.video.data.source.GURU_SITE_ID
import com.av123.video.data.net.AppError
import com.av123.video.data.repository.SiteFeedState
import com.av123.video.data.repository.VideoRepository
import com.av123.video.ui.components.EmptyState
import com.av123.video.ui.components.ErrorState
import com.av123.video.ui.components.LoadingState
import com.av123.video.ui.components.SiteHorizontalPager
import com.av123.video.ui.components.FloatingGlassHeader
import com.av123.video.ui.components.floatingHeaderTopInset
import com.av123.video.ui.components.GlassIconButton
import com.av123.video.ui.components.SiteSwitcherPill
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import com.av123.video.ui.components.appErrorText
import com.av123.video.ui.components.rememberSitePagerState
import com.av123.video.ui.components.sitePagerSelectionFraction
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.ScrollToTopOnTickEffect
import com.av123.video.ui.util.rememberAppHaptics
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

@Immutable
data class ChannelsUiState(
    val activeSiteId: String = DEFAULT_SITE_ID,
    val isLoading: Boolean = false,
    val error: AppError? = null,
    val groups: List<NavChannelGroup> = emptyList()
)

class ChannelsViewModel(
    private val repository: VideoRepository
) : ViewModel() {

    val activeSiteId: StateFlow<String> = repository.activeSiteId

    val siteUiStates: StateFlow<Map<String, ChannelsUiState>> = combine(
        repository.activeSiteId,
        repository.siteFeedStates
    ) { activeSite, feedStates ->
        val allSiteIds = (feedStates.keys + activeSite)
        allSiteIds.associateWith { siteId ->
            buildSiteUiState(siteId = siteId, feedState = feedStates[siteId])
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = mapOf(
            repository.activeSiteId.value to buildSiteUiState(
                siteId = repository.activeSiteId.value,
                feedState = repository.siteFeedStates.value[repository.activeSiteId.value]
                    ?: SiteFeedState(
                        feed = repository.feed.value,
                        isRefreshing = repository.isRefreshing.value,
                        error = repository.error.value
                    )
            )
        )
    )

    val uiState: StateFlow<ChannelsUiState> = combine(
        repository.activeSiteId,
        siteUiStates
    ) { activeSite, states ->
        states[activeSite] ?: ChannelsUiState(activeSiteId = activeSite, isLoading = true)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = siteUiStates.value[repository.activeSiteId.value]
            ?: ChannelsUiState(activeSiteId = repository.activeSiteId.value, isLoading = true)
    )

    fun refresh(siteId: String = repository.activeSiteId.value) {
        repository.refresh(force = true, siteId = siteId)
    }

    private fun buildSiteUiState(
        siteId: String,
        feedState: SiteFeedState?
    ): ChannelsUiState {
        val feed = feedState?.feed
        val rawGroups = feed?.navGroups.orEmpty()
        val groups = if (siteId == GURU_SITE_ID && rawGroups.isNotEmpty()) {
            ensureGuruQuickEntries(rawGroups)
        } else {
            rawGroups
        }
        return ChannelsUiState(
            activeSiteId = siteId,
            isLoading = feed == null && feedState?.error == null,
            error = feedState?.error,
            groups = groups
        )
    }

    /** Guru 首页侧栏未暴露 `/tags/` 等可用索引入口时，在分栏页快捷区补充 */
    private fun ensureGuruQuickEntries(groups: List<NavChannelGroup>): List<NavChannelGroup> {
        val existingPaths = groups.flatMap { it.channels }.map { it.path.trimEnd('/') }.toSet()
        val extras = buildList {
            if ("/categories" !in existingPaths) add(NavChannel(name = "Categories", path = "/categories/"))
            if ("/models" !in existingPaths) add(NavChannel(name = "Models", path = "/models/"))
            if ("/sites" !in existingPaths) add(NavChannel(name = "Sites", path = "/sites/"))
            if ("/tags" !in existingPaths) add(NavChannel(name = "Tags", path = "/tags/"))
        }
        if (extras.isEmpty()) return groups
        val first = groups.first()
        return listOf(first.copy(channels = first.channels + extras)) + groups.drop(1)
    }
}

private enum class ChannelsSurface { Loading, Error, Empty, Content }

/**
 * “分栏”页：展示首页顶部导航解析出的全部栏目。
 * 支持顶栏双站切换 `[123 | LTX]` 及非边缘区域左右平滑滑动切站，点击栏目跳转对应站点的视频流/索引页。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChannelsScreen(
    onChannelClick: (siteId: String, title: String, path: String) -> Unit,
    onBack: (() -> Unit)? = null,
    scrollToTopTick: Int = 0
) {
    val container = LocalAppContainer.current
    val viewModel: ChannelsViewModel = viewModel { ChannelsViewModel(container.videoRepository) }
    val activeSiteId by viewModel.activeSiteId.collectAsStateWithLifecycle()
    val siteUiStates by viewModel.siteUiStates.collectAsStateWithLifecycle()
    val sites = container.siteRegistry.allConfigs()
    val pagerState = rememberSitePagerState(sites = sites, activeSiteId = activeSiteId)
    val haptics = rememberAppHaptics()

    val pageHazeState = rememberHazeState()
    Box(modifier = Modifier.fillMaxSize()) {
        SiteHorizontalPager(
            sites = sites,
            activeSiteId = activeSiteId,
            onSwitchSite = container::switchActiveSite,
            pagerState = pagerState,
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(state = pageHazeState, zIndex = 0f)
        ) { site, _ ->
            val pageUi = siteUiStates[site.id]
                ?: ChannelsUiState(activeSiteId = site.id, isLoading = true)
            val surface = when {
                pageUi.isLoading -> ChannelsSurface.Loading
                pageUi.groups.isEmpty() && pageUi.error != null -> ChannelsSurface.Error
                pageUi.groups.isEmpty() -> ChannelsSurface.Empty
                else -> ChannelsSurface.Content
            }
            Crossfade(
                targetState = surface,
                animationSpec = Motion.FadeThrough,
                label = "channelsSurface_${site.id}"
            ) { state ->
                when (state) {
                    ChannelsSurface.Loading -> LoadingState(
                        Modifier
                            .fillMaxSize()
                            .padding(top = floatingHeaderTopInset()),
                        coverAspectRatio = com.av123.video.data.playback.CoverUrlPolicy.aspectRatioForSite(site.id)
                    )
                    ChannelsSurface.Error ->
                        ErrorState(
                            message = pageUi.error?.let { appErrorText(it) }.orEmpty(),
                            onRetry = { viewModel.refresh(site.id) },
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = floatingHeaderTopInset()),
                            error = pageUi.error
                        )
                    ChannelsSurface.Empty -> EmptyState(
                        icon = AppIcons.CategoryOutline,
                        title = stringResource(R.string.channels_empty_title),
                        subtitle = stringResource(R.string.channels_empty_subtitle),
                        actionText = stringResource(R.string.common_retry),
                        onAction = { viewModel.refresh(site.id) },
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = floatingHeaderTopInset())
                    )
                    ChannelsSurface.Content -> {
                        val listState = rememberLazyListState()
                        // 重复点击底部 Tab：回到顶部（仅当前激活站点且 tick 递增时触发）
                        ScrollToTopOnTickEffect(
                            scrollToTopTick = scrollToTopTick,
                            enabled = site.id == activeSiteId,
                            onScrollToTop = { listState.scrollToItem(0) }
                        )
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = floatingHeaderTopInset() + 12.dp,
                                bottom = 16.dp + LocalBottomBarInset.current
                            ),
                            verticalArrangement = Arrangement.spacedBy(20.dp)
                        ) {
                            // 组名可能重复（多个无标题下拉都会兜底为“更多”），键必须带下标避免 LazyColumn 崩溃
                            itemsIndexed(
                                items = pageUi.groups,
                                key = { index, group ->
                                    "${site.id}_${index}_${group.title ?: "__quick__"}"
                                }
                            ) { _, group ->
                                ChannelGroupSection(
                                    group = group,
                                    onChannelClick = { title, path ->
                                        onChannelClick(site.id, title, path)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        FloatingGlassHeader(
            hazeState = pageHazeState,
            contentHorizontalPadding = if (onBack != null) 12.dp else 16.dp,
            modifier = Modifier.align(Alignment.TopCenter),
            navigationIcon = if (onBack != null) {
                {
                    GlassIconButton(
                        onClick = {
                            haptics.tick()
                            onBack()
                        },
                        hazeState = pageHazeState
                    ) {
                        Icon(
                            AppIcons.ArrowBack,
                            contentDescription = stringResource(R.string.common_back)
                        )
                    }
                }
            } else {
                null
            },
            title = {
                com.av123.video.ui.components.FloatingHeaderTitle(
                    text = stringResource(R.string.channels_title)
                )
            },
            actions = {
                SiteSwitcherPill(
                    sites = sites,
                    activeSiteId = activeSiteId,
                    onSelectSite = container::switchActiveSite,
                    hazeState = pageHazeState,
                    selectionFractionProvider = { sitePagerSelectionFraction(pagerState, sites.size) }
                )
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChannelGroupSection(
    group: NavChannelGroup,
    onChannelClick: (title: String, path: String) -> Unit
) {
    // title 为 null 是顶部直链组（快捷入口），用强调色块区别于普通下拉组
    val quick = group.title == null
    val hasAvatars = group.channels.any { isUsableAvatarUrl(it.avatarUrl) } ||
        group.title.equals("Top Idols", ignoreCase = true)
    Column {
        Text(
            text = group.title ?: stringResource(R.string.channels_quick),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(bottom = 10.dp)
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            maxItemsInEachRow = if (hasAvatars) Int.MAX_VALUE else 4
        ) {
            group.channels.forEach { channel ->
                ChannelChip(
                    text = channel.name,
                    avatarUrl = channel.avatarUrl,
                    showAvatarSlot = isUsableAvatarUrl(channel.avatarUrl),
                    emphasized = quick,
                    onClick = { onChannelClick(channel.name, channel.path) }
                )
            }
        }
    }
}

@Composable
private fun ChannelChip(
    text: String,
    avatarUrl: String = "",
    showAvatarSlot: Boolean = false,
    emphasized: Boolean,
    onClick: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    var avatarFailed by remember(avatarUrl) { mutableStateOf(false) }
    val renderAvatar = showAvatarSlot && !avatarFailed && isUsableAvatarUrl(avatarUrl)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .height(38.dp)
            .clip(CircleShape)
            .background(
                if (emphasized) colorScheme.primaryContainer
                else colorScheme.surfaceContainerHigh
            )
            .clickable(onClick = onClick)
            .padding(
                start = if (renderAvatar) 2.dp else 14.dp,
                end = if (renderAvatar) 12.dp else 14.dp,
                top = if (renderAvatar) 2.dp else 0.dp,
                bottom = if (renderAvatar) 2.dp else 0.dp
            )
    ) {
        if (renderAvatar) {
            AsyncImage(
                model = avatarUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onError = { avatarFailed = true },
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(colorScheme.surfaceContainerHighest)
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = if (emphasized) colorScheme.onPrimaryContainer
            else colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
