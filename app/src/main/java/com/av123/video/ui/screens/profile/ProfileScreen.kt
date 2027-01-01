package com.av123.video.ui.screens.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.av123.video.LocalAppContainer
import com.av123.video.LocalBottomBarInset
import com.av123.video.R
import com.av123.video.data.playback.MediaStorageKeys
import com.av123.video.data.playback.OfflineDownloadStatus
import com.av123.video.data.repository.formatCacheSize
import com.av123.video.data.runCatchingCancellable
import com.av123.video.ui.components.floatingHeaderTopInset
import com.av123.video.ui.components.FloatingGlassHeader
import com.av123.video.ui.components.FloatingHeaderTitle
import com.av123.video.ui.components.GlassIconButton
import com.av123.video.ui.components.WorkspaceSwitcherChip
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.screens.settings.SettingsDivider
import com.av123.video.ui.screens.settings.SettingsItem
import com.av123.video.ui.screens.settings.SettingsSection
import com.av123.video.ui.util.ScrollToTopOnTickEffect
import com.av123.video.ui.util.rememberAppHaptics
import com.av123.video.ui.util.rememberResumeTick
import com.av123.video.ui.util.workspaceDisplayName
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * 「我的」页（精简分层版）：
 * - 顶栏右上角仅保留设置图标（无深色模式快捷按钮、无社区元素）；
 * - 空间概览融合卡片（B-3 弥散光晕 + 光学毛玻璃 + 滚动微视差） → 我的收藏夹横向封面区 → 数据与状态轻量分组；
 * - 顶栏与收藏夹封面角标同步接入轻毛玻璃效果，滚动时顶栏平滑淡入。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    onOpenSettings: () -> Unit,
    onOpenFollowed: () -> Unit,
    onOpenFavorites: (filter: String?, groupId: Long?) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenStorage: () -> Unit,
    scrollToTopTick: Int = 0
) {
    val container = LocalAppContainer.current
    val activeWorkspaceId by container.activeWorkspaceId.collectAsStateWithLifecycle()
    val activeWorkspace = remember(activeWorkspaceId) {
        container.workspaceManager.containerForWorkspace(activeWorkspaceId)
    }
    val haptics = rememberAppHaptics()
    val todayWatchMs by activeWorkspace.historyRepository.observeDayPlayMs()
        .collectAsStateWithLifecycle(initialValue = 0L)
    val historyCount by activeWorkspace.historyRepository.recordCount
        .collectAsStateWithLifecycle(initialValue = 0)
    val followedCount by activeWorkspace.followedActressRepository.actressCount
        .collectAsStateWithLifecycle(initialValue = 0)
    val favoritesFlow = remember(
        activeWorkspace.favoriteRepository,
        activeWorkspace.supportsCrossSite,
        container.crossSiteCoverResolver
    ) {
        val coverRevision = if (activeWorkspace.supportsCrossSite) {
            container.crossSiteCoverResolver.mappingRevision
        } else {
            kotlinx.coroutines.flow.flowOf(0L)
        }
        combine(
            activeWorkspace.favoriteRepository.favorites,
            coverRevision
        ) { rawRecords, _ -> rawRecords }
            .map { rawRecords ->
                if (rawRecords.isEmpty() || !activeWorkspace.supportsCrossSite) rawRecords
                else {
                    val upgraded = runCatchingCancellable {
                        container.crossSiteCoverResolver.applyCachedCovers(rawRecords.map { it.video })
                    }.getOrNull()
                    if (upgraded == null) rawRecords
                    else rawRecords.mapIndexed { idx, record ->
                        val nextVideo = upgraded.getOrElse(idx) { record.video }
                        if (nextVideo == record.video) record else record.copy(video = nextVideo)
                    }
                }
            }
            .flowOn(Dispatchers.Default)
            .distinctUntilChanged()
    }
    val favorites by favoritesFlow
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val favoriteGroups by activeWorkspace.favoriteRepository.groups
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val favoriteGroupItems by activeWorkspace.favoriteRepository.groupItems
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val hlsOfflineTasks by container.offlineDownloadManager.tasks.collectAsStateWithLifecycle()
    val mp4OfflineTasks by container.mp4DownloadManager.tasks.collectAsStateWithLifecycle()
    val offlineTasks = remember(hlsOfflineTasks, mp4OfflineTasks) {
        hlsOfflineTasks + mp4OfflineTasks
    }
    val offlineRevision by container.offlineDownloadManager.revision.collectAsStateWithLifecycle()

    val memberships = remember(favoriteGroupItems) {
        favoriteGroupItems
            .groupBy { MediaStorageKeys.storageKey(it.siteId, it.videoId) }
            .mapValues { (_, list) -> list.map { it.groupId }.toSet() }
    }
    val ungroupedRecords = remember(favorites, memberships) {
        favorites.filter { record ->
            val key = MediaStorageKeys.storageKey(record.video.siteId, record.video.id)
            memberships[key].isNullOrEmpty()
        }
    }
    val recordsByKey = remember(favorites) {
        favorites.associateBy { MediaStorageKeys.storageKey(it.video.siteId, it.video.id) }
    }
    val groupRecordsById = remember(recordsByKey, favoriteGroupItems) {
        favoriteGroupItems
            .groupBy { it.groupId }
            .mapValues { (_, items) ->
                items.mapNotNull { item ->
                    val key = MediaStorageKeys.storageKey(item.siteId, item.videoId)
                    recordsByKey[key]?.let { record -> record to item.addedAt }
                }
                    .sortedWith(
                        compareByDescending<Pair<com.av123.video.data.model.FavoriteRecord, Long>> { it.second }
                            .thenByDescending { it.first.favoritedAt }
                    )
                    .map { it.first }
            }
    }
    val groupCounts = remember(groupRecordsById, favoriteGroups) {
        favoriteGroups.associate { group ->
            group.id to (groupRecordsById[group.id]?.size ?: 0)
        }
    }
    val groupPreviews = remember(groupRecordsById, favoriteGroups) {
        favoriteGroups.associate { group ->
            group.id to groupRecordsById[group.id].orEmpty().take(4)
        }
    }

    val activeDownloadCount = remember(offlineTasks) {
        offlineTasks.values.count {
            it.status == OfflineDownloadStatus.DOWNLOADING ||
                it.status == OfflineDownloadStatus.PAUSED
        }
    }
    val failedDownloadCount = remember(offlineTasks) {
        offlineTasks.values.count { it.status == OfflineDownloadStatus.FAILED }
    }

    val activeTaskCacheKeys = remember(offlineTasks) {
        offlineTasks.values
            .filter {
                it.status == OfflineDownloadStatus.DOWNLOADING ||
                    it.status == OfflineDownloadStatus.PAUSED ||
                    it.status == OfflineDownloadStatus.FAILED
            }
            .map { "${it.videoId}#${it.episodeIndex}" }
            .toSet()
    }
    var cacheSizeBytes by remember { mutableStateOf<Long?>(null) }
    var offlineCompletedCount by remember { mutableStateOf(0) }
    val resumeTick = rememberResumeTick()
    LaunchedEffect(resumeTick, offlineRevision, activeTaskCacheKeys) {
        if (cacheSizeBytes != null) {
            delay(300L)
        }
        // 磁盘统计/缓存索引读取放到 IO 线程，避免切到「我的」首帧阻塞主线程
        val (sizeBytes, completedCount) = kotlinx.coroutines.withContext(Dispatchers.IO) {
            val size = runCatching { container.cacheManager.sizeBytes() }.getOrNull()
            // 与「离线与下载 → 已离线」口径保持一致：仅统计已完成的离线下载，排除进行中任务
            val count = runCatching { container.cacheManager.manualDownloadVideos() }
                .getOrDefault(emptyList())
                .filter { it.offlineBytes > 0L && it.cacheItemKey !in activeTaskCacheKeys }
                .distinctBy { it.cacheItemKey }
                .size
            size to count
        }
        cacheSizeBytes = sizeBytes
        offlineCompletedCount = completedCount
    }
    val cacheSummary = cacheSizeBytes?.let { formatCacheSize(it) }

    val colorScheme = MaterialTheme.colorScheme
    val iconBg = colorScheme.surfaceContainerHigh
    val iconTint = colorScheme.primary
    val listState = rememberLazyListState()
    val pageHazeState = rememberHazeState()
    val density = LocalDensity.current
    val heroParallaxRangePx = with(density) { 180.dp.toPx() }.coerceAtLeast(1f)
    // 经 derivedStateOf 钳位后，滑过 180dp 区间恒定为 1f，避免继续滚动时重复重绘光晕 Canvas 与重录 cardHazeState
    val heroParallaxState = remember(listState, heroParallaxRangePx) {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / heroParallaxRangePx).coerceIn(0f, 1f)
        }
    }
    val heroParallaxProgress: () -> Float = remember(heroParallaxState) {
        { heroParallaxState.value }
    }

    ScrollToTopOnTickEffect(
        scrollToTopTick = scrollToTopTick,
        onScrollToTop = { listState.scrollToItem(0) }
    )

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(state = pageHazeState, zIndex = 0f),
            contentPadding = PaddingValues(
                top = floatingHeaderTopInset() + 6.dp,
                bottom = 28.dp + LocalBottomBarInset.current
            ),
            verticalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            // 1. 空间概览融合卡片（B-3 弥散光晕 + 光学毛玻璃 + 滚动微视差）
            item {
                val workspaceName = workspaceDisplayName(activeWorkspaceId)
                val workspaceBadges = remember(activeWorkspaceId) {
                    container.workspaceRegistry.siteIdsInWorkspace(activeWorkspaceId)
                        .map { container.siteRegistry.shortBadge(it) }
                        .filter { it.isNotBlank() }
                        .ifEmpty { listOf("123", "LTX") }
                }
                WorkspaceOverviewCard(
                    workspaceId = activeWorkspaceId,
                    workspaceName = workspaceName,
                    workspaceSubtitle = stringResource(R.string.workspace_default_subtitle),
                    siteBadges = workspaceBadges,
                    todayWatchMs = todayWatchMs,
                    historyCount = historyCount,
                    followedCount = followedCount,
                    favoriteCount = favorites.size,
                    offlineCount = offlineCompletedCount,
                    activeDownloadCount = activeDownloadCount,
                    failedDownloadCount = failedDownloadCount,
                    onOpenStats = onOpenStats,
                    onOpenHistory = onOpenHistory,
                    onOpenFollowed = onOpenFollowed,
                    onOpenFavorites = { onOpenFavorites(null, null) },
                    onOpenDownloads = onOpenDownloads,
                    scrollProgressProvider = heroParallaxProgress,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            // 3. 「我的收藏夹」横向封面区
            item {
                ProfileFavoritesShelf(
                    records = favorites,
                    groups = favoriteGroups,
                    memberships = memberships,
                    groupCountOf = { id -> groupCounts[id] ?: 0 },
                    groupPreviewOf = { id, limit -> groupPreviews[id].orEmpty().take(limit) },
                    ungroupedCount = ungroupedRecords.size,
                    ungroupedPreviews = ungroupedRecords.take(4),
                    onOpenOverview = { onOpenFavorites(null, null) },
                    onOpenAll = { onOpenFavorites("all", null) },
                    onOpenUngrouped = { onOpenFavorites("ungrouped", null) },
                    onOpenGroup = { groupId -> onOpenFavorites("group", groupId) }
                )
            }

            // 4. 轻量「数据与状态」区
            item {
                SettingsSection(
                    title = stringResource(R.string.profile_section_data_status),
                    modifier = Modifier.padding(horizontal = 16.dp)
                ) {
                    SettingsItem(
                        icon = AppIcons.CleaningServices,
                        iconContainerColor = iconBg,
                        iconTint = iconTint,
                        title = stringResource(R.string.storage_title),
                        subtitle = if (cacheSummary != null) {
                            stringResource(R.string.profile_cache_size, cacheSummary)
                        } else {
                            stringResource(R.string.profile_cache_computing)
                        },
                        trailing = {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = {
                            haptics.tick()
                            onOpenStorage()
                        }
                    )
                    SettingsDivider()
                    SettingsItem(
                        icon = AppIcons.Cloud,
                        iconContainerColor = iconBg,
                        iconTint = iconTint,
                        title = stringResource(R.string.profile_data_status_diagnostics),
                        subtitle = stringResource(R.string.profile_data_source_value),
                        trailing = {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = colorScheme.onSurfaceVariant
                            )
                        },
                        onClick = {
                            haptics.tick()
                            onOpenDiagnostics()
                        }
                    )
                }
            }
        }

        FloatingGlassHeader(
            hazeState = pageHazeState,
            contentHorizontalPadding = 16.dp,
            modifier = Modifier.align(Alignment.TopCenter),
            title = {
                FloatingHeaderTitle(text = stringResource(R.string.profile_title))
            },
            actions = {
                WorkspaceSwitcherChip(
                    activeWorkspaceId = activeWorkspaceId,
                    hazeState = pageHazeState,
                    onSelectWorkspace = container::switchActiveWorkspace
                )
                GlassIconButton(
                    onClick = {
                        haptics.tick()
                        onOpenSettings()
                    },
                    hazeState = pageHazeState,
                    contentColor = colorScheme.onSurface
                ) {
                    Icon(
                        imageVector = AppIcons.Settings,
                        contentDescription = stringResource(R.string.profile_settings)
                    )
                }
            }
        )
    }
}
