package com.av123.video.ui.screens.history

import com.av123.video.ui.icons.AppIcons

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.av123.video.LocalAppContainer
import com.av123.video.LocalBottomBarInset
import com.av123.video.R
import com.av123.video.ui.components.AppAlertDialog
import com.av123.video.data.model.WatchRecord
import com.av123.video.data.playback.CoverCacheManager
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.playback.MediaStorageKeys
import com.av123.video.ui.components.DurationBadge
import com.av123.video.ui.components.EmptyState
import com.av123.video.ui.components.floatingHeaderTopInset
import com.av123.video.ui.components.FloatingGlassHeader
import com.av123.video.ui.components.FloatingHeaderTitle
import com.av123.video.ui.components.GlassButtonGroup
import com.av123.video.ui.components.GlassGroupIconButton
import com.av123.video.ui.components.GlassIconButton
import com.av123.video.ui.components.SwipeRevealRow
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import com.av123.video.ui.components.shimmerPlaceholder
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.Motion
import com.av123.video.ui.util.ScrollToTopOnTickEffect
import com.av123.video.ui.util.rememberAppHaptics
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.formatDuration
import com.av123.video.ui.util.formatRelativeDayTimestamp
import coil.compose.AsyncImage
import java.time.LocalDate

private val HistoryCardShape = AppShapes.Large

/**
 * 观看历史：日期分组 + 全部/未看完/已看完筛选 + 封面内进度与时长。
 * 不做继续观看大卡，最近一条直接排在「今天」第一条。
 * 长按多选、滑动删除 + 撤销、清空确认都沿用原交互。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HistoryScreen(
    onVideoClick: (siteId: String, videoId: String) -> Unit,
    scrollToTopTick: Int = 0,
    onBack: (() -> Unit)? = null
) {
    val container = LocalAppContainer.current
    val activeWorkspaceId by container.activeWorkspaceId.collectAsStateWithLifecycle()
    val activeWorkspace = remember(activeWorkspaceId) {
        container.workspaceManager.containerForWorkspace(activeWorkspaceId)
    }
    val viewModel: HistoryViewModel = viewModel(key = "history_$activeWorkspaceId") {
        HistoryViewModel(
            historyRepository = activeWorkspace.historyRepository,
            cacheManager = container.cacheManager,
            onCacheChanged = container.offlineDownloadManager::notifyCacheChanged,
            coverResolver = if (activeWorkspace.supportsCrossSite) container.crossSiteCoverResolver else null
        )
    }
    val records by viewModel.records.collectAsStateWithLifecycle()
    val totalPlayMs by viewModel.totalPlayMs.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val haptics = rememberAppHaptics()
    val pageHazeState = rememberHazeState()

    var showClearDialog by remember { mutableStateOf(false) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }
    var filter by remember { mutableStateOf(HistoryFilter.ALL) }
    // 同一时刻只允许一行停在「露出删除」状态
    var openRowId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(selectionMode) {
        if (selectionMode) openRowId = null
    }

    val today = LocalDate.now()
    val filtered = remember(records, filter) { filterHistory(records, filter) }
    // 多选与全选严格限定在当前筛选视图内，避免筛选状态下全选误删其他分类记录
    val visible = filtered
    val sections = remember(visible, today) { groupHistory(visible, today) }
    val allSelected = visible.isNotEmpty() && selectedIds.size == visible.size

    fun exitSelection() {
        selectionMode = false
        selectedIds = emptySet()
    }

    LaunchedEffect(selectionMode, filtered) {
        if (selectionMode && filtered.isEmpty()) exitSelection()
    }
    // 筛选切换、批量删除或外部同步导致当前展开行离开视图时，及时清理 openRowId 避免状态残留
    LaunchedEffect(openRowId, visible) {
        val activeKey = openRowId ?: return@LaunchedEffect
        val stillVisible = visible.any {
            MediaStorageKeys.storageKey(it.video.siteId, it.video.id) == activeKey
        }
        if (!stillVisible) {
            openRowId = null
        }
    }

    BackHandler(enabled = selectionMode) { exitSelection() }

    // 重复点击底部 Tab：回到顶部（同时退出多选态）
    ScrollToTopOnTickEffect(scrollToTopTick = scrollToTopTick) {
        exitSelection()
        listState.scrollToItem(0)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (records.isEmpty()) {
            EmptyState(
                icon = AppIcons.HistoryOutline,
                title = stringResource(R.string.history_empty_title),
                subtitle = stringResource(R.string.history_empty_subtitle),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = floatingHeaderTopInset())
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(state = pageHazeState, zIndex = 0f),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = floatingHeaderTopInset() + 8.dp,
                    bottom = 16.dp + LocalBottomBarInset.current
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!selectionMode) {
                    item(key = "summary") {
                        HistorySummary(count = records.size, totalPlayMs = totalPlayMs)
                    }
                    item(key = "filters") {
                        HistoryFilterRow(
                            current = filter,
                            onSelect = { filter = it }
                        )
                    }
                }

                if (visible.isEmpty()) {
                    item(key = "filter-empty") {
                        HistoryFilterEmpty(onShowAll = { filter = HistoryFilter.ALL })
                    }
                } else {
                    sections.forEach { section ->
                        stickyHeader(key = "header-${section.group.name}") {
                            HistoryGroupHeader(
                                group = section.group,
                                count = section.records.size
                            )
                        }
                        items(
                            section.records,
                            key = { MediaStorageKeys.storageKey(it.video.siteId, it.video.id) }
                        ) { record ->
                            val rowKey = MediaStorageKeys.storageKey(record.video.siteId, record.video.id)
                            SwipeableHistoryItem(
                                record = record,
                                today = today,
                                selectionMode = selectionMode,
                                selected = rowKey in selectedIds,
                                swipeEnabled = !selectionMode,
                                revealed = openRowId == rowKey,
                                onRevealedChange = { open ->
                                    if (open) {
                                        openRowId = rowKey
                                    } else if (openRowId == rowKey) {
                                        openRowId = null
                                    }
                                },
                                onClick = {
                                    if (selectionMode) {
                                        selectedIds = if (rowKey in selectedIds) {
                                            selectedIds - rowKey
                                        } else {
                                            selectedIds + rowKey
                                        }
                                    } else {
                                        onVideoClick(record.video.siteId, record.video.id)
                                    }
                                },
                                onLongClick = {
                                    selectionMode = true
                                    selectedIds = setOf(rowKey)
                                },
                                onDelete = {
                                    openRowId = null
                                    viewModel.delete(rowKey)
                                },
                                modifier = Modifier.animateItem(
                                    fadeInSpec = Motion.FadeThrough,
                                    placementSpec = Motion.layoutSpring(),
                                    fadeOutSpec = Motion.Overlay
                                )
                            )
                        }
                    }
                }
            }
        }

        Crossfade(
            targetState = selectionMode,
            animationSpec = Motion.FadeThrough,
            modifier = Modifier.align(Alignment.TopCenter),
            label = "historyTopBar"
        ) { selecting ->
            if (selecting) {
                SelectionTopBar(
                    count = selectedIds.size,
                    allSelected = allSelected,
                    onClose = { exitSelection() },
                    onToggleAll = {
                        selectedIds = if (allSelected) {
                            emptySet()
                        } else {
                            visible.map { MediaStorageKeys.storageKey(it.video.siteId, it.video.id) }.toSet()
                        }
                    },
                    onDelete = {
                        viewModel.delete(selectedIds)
                        exitSelection()
                    },
                    hazeState = pageHazeState
                )
            } else {
                FloatingGlassHeader(
                    hazeState = pageHazeState,
                    contentHorizontalPadding = if (onBack != null) 12.dp else 16.dp,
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
                            text = stringResource(R.string.history_title)
                        )
                    },
                    actions = {
                        if (records.isNotEmpty()) {
                            GlassIconButton(
                                onClick = {
                                    haptics.tick()
                                    showClearDialog = true
                                },
                                hazeState = pageHazeState,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            ) {
                                Icon(
                                    AppIcons.DeleteSweep,
                                    contentDescription = stringResource(R.string.history_clear)
                                )
                            }
                        }
                    }
                )
            }
        }
    }

    if (showClearDialog) {
        AppAlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text(stringResource(R.string.history_clear)) },
            text = { Text(stringResource(R.string.history_clear_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        haptics.confirm()
                        viewModel.clear()
                        showClearDialog = false
                        exitSelection()
                        filter = HistoryFilter.ALL
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) { Text(stringResource(R.string.history_clear_confirm_yes)) }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text(stringResource(R.string.history_clear_confirm_no))
                }
            }
        )
    }
}

@Composable
private fun HistorySummary(count: Int, totalPlayMs: Long) {
    Text(
        text = historySummaryText(count = count, totalPlayMs = totalPlayMs),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp)
    )
}

/** 「共 N 部 · 观看 X」：X 取全部日期累计，不按周截断 */
@Composable
private fun historySummaryText(count: Int, totalPlayMs: Long): String {
    val totalMinutes = (totalPlayMs / 60_000L).toInt()
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    val duration = when {
        hours > 0 -> stringResource(R.string.history_total_hours_minutes, hours, minutes)
        totalMinutes > 0 -> stringResource(R.string.history_total_minutes, totalMinutes)
        totalPlayMs > 0L -> stringResource(R.string.history_total_less_than_minute)
        else -> null
    }
    return if (duration == null) {
        stringResource(R.string.history_summary_short, count)
    } else {
        stringResource(R.string.history_summary, count, duration)
    }
}

@Composable
private fun HistoryFilterRow(current: HistoryFilter, onSelect: (HistoryFilter) -> Unit) {
    val haptics = rememberAppHaptics()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        HistoryFilter.entries.forEach { item ->
            val selected = item == current
            val background by animateColorAsState(
                targetValue = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                },
                animationSpec = tween(180),
                label = "historyFilterBg"
            )
            val foreground by animateColorAsState(
                targetValue = if (selected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                animationSpec = tween(180),
                label = "historyFilterFg"
            )
            Box(
                modifier = Modifier
                    .height(32.dp)
                    .clip(CircleShape)
                    .background(background)
                    .clickable {
                        haptics.tick()
                        onSelect(item)
                    }
                    .padding(horizontal = 13.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = item.label(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = foreground
                )
            }
        }
    }
}

@Composable
private fun HistoryGroupHeader(group: HistoryGroup, count: Int) {
    Text(
        text = stringResource(R.string.history_group_count, group.label(), count),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(start = 4.dp, top = 12.dp, bottom = 6.dp)
    )
}

@Composable
private fun HistoryFilterEmpty(onShowAll: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 52.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = stringResource(R.string.history_filter_empty_title),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        TextButton(onClick = onShowAll) {
            Text(stringResource(R.string.history_filter_empty_action))
        }
    }
}

@Composable
private fun HistoryFilter.label(): String = when (this) {
    HistoryFilter.ALL -> stringResource(R.string.history_filter_all)
    HistoryFilter.UNFINISHED -> stringResource(R.string.history_filter_unfinished)
    HistoryFilter.FINISHED -> stringResource(R.string.history_filter_finished)
}

@Composable
private fun HistoryGroup.label(): String = when (this) {
    HistoryGroup.TODAY -> stringResource(R.string.history_group_today)
    HistoryGroup.YESTERDAY -> stringResource(R.string.history_group_yesterday)
    HistoryGroup.EARLIER -> stringResource(R.string.history_group_earlier)
}

/** 多选模式下的悬浮玻璃操作栏：退出 + 已选数量 + 全选 + 删除 */
@Composable
private fun SelectionTopBar(
    count: Int,
    allSelected: Boolean,
    onClose: () -> Unit,
    onToggleAll: () -> Unit,
    onDelete: () -> Unit,
    hazeState: dev.chrisbanes.haze.HazeState? = null
) {
    val haptics = rememberAppHaptics()
    FloatingGlassHeader(
        hazeState = hazeState,
        navigationIcon = {
            GlassIconButton(
                onClick = {
                    haptics.tick()
                    onClose()
                },
                hazeState = hazeState
            ) {
                Icon(
                    AppIcons.Close,
                    contentDescription = stringResource(R.string.history_exit_selection)
                )
            }
        },
        title = {
            FloatingHeaderTitle(
                text = stringResource(R.string.history_selected_count, count)
            )
        },
        actions = {
            GlassButtonGroup(
                hazeState = hazeState,
                contentColor = MaterialTheme.colorScheme.onSurface
            ) {
                GlassGroupIconButton(
                    onClick = {
                        haptics.tick()
                        onToggleAll()
                    }
                ) {
                    Icon(
                        if (allSelected) AppIcons.Deselect else AppIcons.SelectAll,
                        contentDescription = stringResource(
                            if (allSelected) R.string.history_deselect_all
                            else R.string.history_select_all
                        )
                    )
                }
                GlassGroupIconButton(
                    onClick = {
                        haptics.confirm()
                        onDelete()
                    },
                    enabled = count > 0
                ) {
                    Icon(
                        AppIcons.Delete,
                        contentDescription = stringResource(R.string.history_delete_selected)
                    )
                }
            }
        }
    )
}

/** 包裹左滑露出删除图标的历史条目；点图标才真正删除 */
@Composable
private fun SwipeableHistoryItem(
    record: WatchRecord,
    today: LocalDate,
    selectionMode: Boolean,
    selected: Boolean,
    swipeEnabled: Boolean,
    revealed: Boolean,
    onRevealedChange: (Boolean) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    SwipeRevealRow(
        revealed = revealed,
        onRevealedChange = onRevealedChange,
        onDelete = onDelete,
        modifier = modifier,
        enabled = swipeEnabled,
        shape = HistoryCardShape
    ) {
        HistoryItem(
            record = record,
            today = today,
            selectionMode = selectionMode,
            selected = selected,
            onClick = onClick,
            onLongClick = onLongClick
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryItem(
    record: WatchRecord,
    today: LocalDate,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val haptics = rememberAppHaptics()
    val colorScheme = MaterialTheme.colorScheme
    val finished = record.isFinished()
    val durationText = when {
        record.durationMs > 0L -> formatDuration(record.durationMs)
        record.video.durationText.isNotBlank() -> record.video.durationText
        else -> ""
    }
    val isProgressiveMp4 = com.av123.video.data.source.SiteCapabilities
        .defaultFor(record.video.siteId).streamProtocol ==
        com.av123.video.data.source.StreamProtocol.PROGRESSIVE_MP4
    val episodeText = when {
        record.video.episodeCount <= 1 -> ""
        isProgressiveMp4 -> record.video.episodes.getOrNull(record.episodeIndex)?.name?.trim().orEmpty()
        else -> stringResource(R.string.history_episode_badge, record.episodeIndex + 1)
    }
    val timeText = formatRelativeDayTimestamp(record.watchedAt, today)
    val metaText = if (record.video.category.isBlank()) {
        timeText
    } else {
        "${record.video.category} · $timeText"
    }
    val watchedText = when {
        finished -> stringResource(R.string.history_finished)
        record.positionMs > 0L -> stringResource(
            R.string.history_watched_at,
            formatDuration(record.positionMs)
        )
        else -> stringResource(R.string.history_not_started)
    }
    val showProgress = record.positionMs > 0L && record.durationMs > 0L && !finished

    ElevatedCard(
        modifier = Modifier
            .then(
                if (selected) {
                    Modifier.border(1.5.dp, colorScheme.primary.copy(alpha = 0.7f), HistoryCardShape)
                } else {
                    Modifier
                }
            )
            .clip(HistoryCardShape)
            .combinedClickable(
                onClick = onClick,
                // 长按进入多选：属有后果的状态切换，给一次确认反馈
                onLongClick = {
                    haptics.confirm()
                    onLongClick()
                }
            ),
        shape = HistoryCardShape,
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (selected) {
                colorScheme.primaryContainer
            } else {
                appCardContainerColor()
            }
        ),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier.padding(9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val context = LocalContext.current
            var useFallbackCover by remember(record.video.coverUrl, record.video.fallbackCoverUrl) {
                mutableStateOf(false)
            }
            val activeCoverUrl = when {
                useFallbackCover && record.video.fallbackCoverUrl.isNotBlank() ->
                    record.video.fallbackCoverUrl
                record.video.coverUrl.isNotBlank() -> record.video.coverUrl
                else -> record.video.fallbackCoverUrl
            }
            var imageLoaded by remember(activeCoverUrl) { mutableStateOf(false) }
            var imageFailed by remember(activeCoverUrl) { mutableStateOf(activeCoverUrl.isBlank()) }
            val placeholderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
            Box(
                modifier = Modifier
                    .width(124.dp)
                    .aspectRatio(CoverUrlPolicy.aspectRatioForSite(record.video.siteId))
                    .clip(AppShapes.Compact)
                    .then(
                        when {
                            imageLoaded || imageFailed -> Modifier.background(placeholderColor)
                            else -> Modifier.shimmerPlaceholder()
                        }
                    )
            ) {
                if (activeCoverUrl.isNotBlank()) {
                    val model = remember(
                        activeCoverUrl,
                        record.video.fallbackCoverUrl,
                        record.video.code,
                        record.video.id,
                        record.video.siteId,
                        record.video.isCoverResolvedFromPeer,
                        record.video.isManualCover,
                        useFallbackCover
                    ) {
                        CoverCacheManager.buildCardImageRequest(
                            context = context,
                            rawCoverUrl = activeCoverUrl,
                            fallbackCoverUrl = if (useFallbackCover) "" else record.video.fallbackCoverUrl,
                            codeOrId = record.video.code.ifBlank { record.video.id },
                            isStandard123 = CoverCacheManager.isStandard123Cover(record.video) && !useFallbackCover,
                            isManualCover = record.video.isManualCover
                        )
                    }
                    AsyncImage(
                        model = model,
                        contentDescription = record.video.title,
                        contentScale = ContentScale.Fit,
                        onSuccess = { imageLoaded = true },
                        onError = {
                            if (!useFallbackCover &&
                                record.video.fallbackCoverUrl.isNotBlank() &&
                                record.video.fallbackCoverUrl != activeCoverUrl
                            ) {
                                useFallbackCover = true
                            } else {
                                imageFailed = true
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
                if (episodeText.isNotEmpty()) {
                    Text(
                        text = episodeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(5.dp)
                            .clip(AppShapes.Small)
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
                if (durationText.isNotEmpty()) {
                    DurationBadge(
                        text = durationText,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(5.dp)
                    )
                }
                if (showProgress) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(3.dp)
                            .background(Color.Black.copy(alpha = 0.45f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(record.progress.coerceIn(0f, 1f))
                                .fillMaxHeight()
                                .background(colorScheme.primary)
                        )
                    }
                }
                if (selectionMode) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(
                                if (selected) colorScheme.primary
                                else Color.Black.copy(alpha = 0.22f)
                            )
                            .border(
                                1.5.dp,
                                if (selected) colorScheme.primary else Color.White.copy(alpha = 0.9f),
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (selected) {
                            Icon(
                                AppIcons.Check,
                                contentDescription = null,
                                tint = colorScheme.onPrimary,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = record.video.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = metaText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = watchedText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = AppIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
