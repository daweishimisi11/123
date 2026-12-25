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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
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
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.screens.settings.SettingsDivider
import com.av123.video.ui.screens.settings.SettingsItem
import com.av123.video.ui.screens.settings.SettingsSection
import com.av123.video.ui.util.ScrollToTopOnTickEffect
import com.av123.video.ui.util.rememberAppHaptics
import com.av123.video.ui.util.rememberResumeTick
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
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
    val haptics = rememberAppHaptics()
    val todayWatchMs by container.historyRepository.observeDayPlayMs()
        .collectAsStateWithLifecycle(initialValue = 0L)
    val historyCount by container.historyRepository.recordCount
        .collectAsStateWithLifecycle(initialValue = 0)
    val followedCount by container.followedActressRepository.actressCount
        .collectAsStateWithLifecycle(initialValue = 0)
    val favoritesFlow = remember(container.favoriteRepository, container.crossSiteCoverResolver) {
        combine(
            container.favoriteRepository.favorites,
            container.crossSiteCoverResolver.mappingRevision
        ) { rawRecords, _ -> rawRecords }
            .map { rawRecords ->
                if (rawRecords.isEmpty()) rawRecords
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
    val favoriteGroups by container.favoriteRepository.groups
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val favoriteGroupItems by container.favoriteRepository.groupItems
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val offlineTasks by container.offlineDownloadManager.tasks.collectAsStateWithLifecycle()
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

    var cacheSizeBytes by remember { mutableStateOf<Long?>(null) }
    var offlineCompletedCount by remember { mutableStateOf(0) }
    val resumeTick = rememberResumeTick()
    LaunchedEffect(resumeTick, offlineRevision) {
        if (cacheSizeBytes != null) {
            delay(300L)
        }
        cacheSizeBytes = runCatching { container.cacheManager.sizeBytes() }.getOrNull()
        offlineCompletedCount = runCatching {
            container.cacheManager.mediaVideos().count { it.isPinned || it.offlineBytes > 0L }
        }.getOrDefault(0)
    }
    val cacheSummary = cacheSizeBytes?.let { formatCacheSize(it) }

    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.surface.luminance() < 0.5f
    val iconBg = colorScheme.surfaceContainerHigh
    val iconTint = colorScheme.primary
    val listState = rememberLazyListState()
    val pageHazeState = rememberHazeState()
    val density = LocalDensity.current
    val topBarFadeRangePx = with(density) { 36.dp.toPx() }.coerceAtLeast(1f)
    val topBarGlassAlpha by remember(listState, topBarFadeRangePx) {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / topBarFadeRangePx).coerceIn(0f, 1f)
        }
    }
    val heroParallaxRangePx = with(density) { 180.dp.toPx() }.coerceAtLeast(1f)
    val heroParallaxProgress = remember(listState, heroParallaxRangePx) {
        {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / heroParallaxRangePx).coerceIn(0f, 1f)
        }
    }
    val topBarHazeStyle = remember(colorScheme.surface, isDark) {
        HazeBlurStyle {
            backgroundColor(colorScheme.surface)
            colorEffects(
                listOf(
                    HazeColorEffect.tint(
                        colorScheme.surface.copy(alpha = if (isDark) 0.66f else 0.72f)
                    )
                )
            )
            blurRadius(22.dp)
            noiseFactor(0.025f)
        }
    }

    ScrollToTopOnTickEffect(
        scrollToTopTick = scrollToTopTick,
        onScrollToTop = { listState.scrollToItem(0) }
    )

    Scaffold(
        topBar = {
            Box(modifier = Modifier.fillMaxWidth()) {
                // 随滚动淡入的毛玻璃底栏，静止时完全透明融入页面底色
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .graphicsLayer { alpha = topBarGlassAlpha }
                        .hazeBlur(
                            input = HazeInput.Sources(pageHazeState),
                            style = topBarHazeStyle
                        )
                ) {
                    HorizontalDivider(
                        modifier = Modifier.align(Alignment.BottomCenter),
                        thickness = 0.6.dp,
                        color = colorScheme.outlineVariant.copy(alpha = if (isDark) 0.28f else 0.36f)
                    )
                }
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.profile_title),
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Bold
                            ),
                            color = colorScheme.primary
                        )
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                haptics.tick()
                                onOpenSettings()
                            }
                        ) {
                            Icon(
                                imageVector = AppIcons.Settings,
                                contentDescription = stringResource(R.string.profile_settings),
                                tint = colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = Color.Transparent
                    ),
                    windowInsets = WindowInsets(0, 0, 0, 0)
                )
            }
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(state = pageHazeState, zIndex = 0f),
            contentPadding = PaddingValues(
                top = padding.calculateTopPadding() + 6.dp,
                bottom = 28.dp + LocalBottomBarInset.current
            ),
            verticalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            // 1. 空间概览融合卡片（B-3 弥散光晕 + 光学毛玻璃 + 滚动微视差）
            item {
                WorkspaceOverviewCard(
                    workspaceId = "default",
                    workspaceName = stringResource(R.string.workspace_default_name),
                    workspaceSubtitle = stringResource(R.string.workspace_default_subtitle),
                    siteBadges = listOf("123", "LTX"),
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
    }
}
