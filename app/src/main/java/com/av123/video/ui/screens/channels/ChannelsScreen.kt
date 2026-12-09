package com.av123.video.ui.screens.channels

import com.av123.video.ui.icons.AppIcons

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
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
import com.av123.video.data.model.NavChannelGroup
import com.av123.video.data.model.isUsableAvatarUrl
import com.av123.video.data.net.AppError
import com.av123.video.data.repository.VideoRepository
import com.av123.video.ui.components.EmptyState
import com.av123.video.ui.components.ErrorState
import com.av123.video.ui.components.LoadingState
import com.av123.video.ui.components.SiteSwitcherPill
import com.av123.video.ui.components.appErrorText
import com.av123.video.ui.components.siteHorizontalSwipe
import com.av123.video.ui.util.ScrollToTopOnTickEffect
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

    val uiState: StateFlow<ChannelsUiState> = combine(
        repository.activeSiteId,
        repository.feed,
        repository.isRefreshing,
        repository.error
    ) { siteId, feed, refreshing, error ->
        ChannelsUiState(
            activeSiteId = siteId,
            isLoading = refreshing && feed == null,
            error = error,
            groups = feed?.navGroups.orEmpty()
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ChannelsUiState(
            activeSiteId = repository.activeSiteId.value,
            isLoading = repository.feed.value == null,
            groups = repository.feed.value?.navGroups.orEmpty()
        )
    )

    fun refresh() {
        repository.refresh(force = true, siteId = repository.activeSiteId.value)
    }
}

/**
 * “分栏”页：展示首页顶部导航解析出的全部栏目。
 * 支持顶栏双站切换 `[123 | LTX]` 及非边缘区域左右划动切站，点击栏目跳转对应站点的视频流/索引页。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChannelsScreen(
    onChannelClick: (siteId: String, title: String, path: String) -> Unit,
    scrollToTopTick: Int = 0
) {
    val container = LocalAppContainer.current
    val viewModel: ChannelsViewModel = viewModel { ChannelsViewModel(container.videoRepository) }
    val ui by viewModel.uiState.collectAsStateWithLifecycle()
    val sites = container.siteRegistry.allConfigs()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.channels_title),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                },
                actions = {
                    SiteSwitcherPill(
                        sites = sites,
                        activeSiteId = ui.activeSiteId,
                        onSelectSite = container::switchActiveSite,
                        modifier = Modifier.padding(end = 12.dp)
                    )
                },
                windowInsets = WindowInsets(0, 0, 0, 0)
            )
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { padding ->
        val modifier = Modifier
            .padding(padding)
            .fillMaxSize()
            .siteHorizontalSwipe(
                sites = sites,
                activeSiteId = ui.activeSiteId,
                onSwitchSite = container::switchActiveSite
            )

        Box(modifier = modifier) {
            when {
                ui.isLoading -> LoadingState(Modifier.fillMaxSize())
                ui.groups.isEmpty() && ui.error != null ->
                    ErrorState(
                        message = appErrorText(ui.error!!),
                        onRetry = viewModel::refresh,
                        modifier = Modifier.fillMaxSize(),
                        error = ui.error
                    )
                ui.groups.isEmpty() -> EmptyState(
                    icon = AppIcons.CategoryOutline,
                    title = stringResource(R.string.channels_empty_title),
                    subtitle = stringResource(R.string.channels_empty_subtitle),
                    actionText = stringResource(R.string.common_retry),
                    onAction = viewModel::refresh,
                    modifier = Modifier.fillMaxSize()
                )
                else -> {
                    val listState = rememberLazyListState()
                    // 重复点击底部 Tab：回到顶部
                    ScrollToTopOnTickEffect(
                        scrollToTopTick = scrollToTopTick,
                        onScrollToTop = { listState.scrollToItem(0) }
                    )
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 16.dp,
                            bottom = 16.dp + LocalBottomBarInset.current
                        ),
                        verticalArrangement = Arrangement.spacedBy(20.dp)
                    ) {
                        items(ui.groups, key = { "${ui.activeSiteId}_${it.title ?: "__quick__"}" }) { group ->
                            ChannelGroupSection(
                                group = group,
                                onChannelClick = { title, path ->
                                    onChannelClick(ui.activeSiteId, title, path)
                                }
                            )
                        }
                    }
                }
            }
        }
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
