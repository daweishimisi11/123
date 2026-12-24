package com.av123.video.ui.screens.profile

import com.av123.video.ui.icons.AppIcons

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.av123.video.LocalAppContainer
import com.av123.video.LocalBottomBarInset
import com.av123.video.R
import com.av123.video.data.playback.OfflineDownloadStatus
import com.av123.video.data.repository.formatCacheSize
import com.av123.video.data.workspace.DefaultWorkspace
import com.av123.video.ui.screens.favorites.FavoritesViewModel
import com.av123.video.ui.util.ScrollToTopOnTickEffect
import com.av123.video.ui.util.rememberAppHaptics
import com.av123.video.ui.util.rememberResumeTick
import kotlinx.coroutines.delay

/**
 * 「我的」一级 Tab：
 * - 顶栏仅保留右上角设置入口（无深色模式快捷按钮、无社区元素）；
 * - 空间概览区（当前空间信息 + 今日观看时长，预留未来多空间切换挂点）；
 * - 一行 4 快捷入口：观看历史 / 我的收藏 / 离线下载 / 观看统计；
 * - 我的收藏夹横向封面区（0 / 1 / 多个自适应布局）；
 * - 轻量数据与状态区：存储空间（内含缓存上限设置）与数据源诊断。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    onOpenSettings: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenFavoritesAll: () -> Unit,
    onOpenFavoritesGroup: (Long) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenStorage: () -> Unit,
    scrollToTopTick: Int = 0
) {
    val container = LocalAppContainer.current
    val favoritesViewModel: FavoritesViewModel = viewModel {
        FavoritesViewModel(
            favoriteRepository = container.favoriteRepository,
            coverResolver = container.crossSiteCoverResolver
        )
    }
    val favoritesState by favoritesViewModel.uiState.collectAsStateWithLifecycle()
    // 今日观看墙钟时长：空间概览实时刷新（Room Flow）
    val todayWatchMs by container.historyRepository.observeDayPlayMs()
        .collectAsStateWithLifecycle(initialValue = 0L)
    val offlineTasks by container.offlineDownloadManager.tasks.collectAsStateWithLifecycle()
    val offlineRevision by container.offlineDownloadManager.revision.collectAsStateWithLifecycle()
    val haptics = rememberAppHaptics()

    val downloadBadge = remember(offlineTasks) {
        var active = 0
        var failed = 0
        offlineTasks.values.forEach { task ->
            when (task.status) {
                OfflineDownloadStatus.DOWNLOADING,
                OfflineDownloadStatus.PAUSED -> active++
                OfflineDownloadStatus.FAILED -> failed++
                OfflineDownloadStatus.COMPLETED,
                OfflineDownloadStatus.CANCELLED -> Unit
            }
        }
        ProfileDownloadBadge(activeCount = active, failedCount = failed)
    }

    var cacheSizeBytes by remember { mutableStateOf<Long?>(null) }
    // 从存储空间页清完缓存退回时，副标题的体积要跟着更新
    val resumeTick = rememberResumeTick()
    LaunchedEffect(resumeTick, offlineRevision) {
        // 首次加载立即执行；下载进度/批量清理触发的连续刷新合并防抖 300ms
        if (cacheSizeBytes != null) {
            delay(300L)
        }
        cacheSizeBytes = runCatching { container.cacheManager.sizeBytes() }.getOrNull()
    }
    val cacheSummary = cacheSizeBytes?.let { formatCacheSize(it) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.profile_title),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.primary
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
                            contentDescription = stringResource(R.string.settings_title),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0)
            )
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { padding ->
        val listState = rememberLazyListState()
        // 重复点击底部 Tab：回到顶部
        ScrollToTopOnTickEffect(
            scrollToTopTick = scrollToTopTick,
            onScrollToTop = { listState.scrollToItem(0) }
        )
        LazyColumn(
            state = listState,
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = PaddingValues(
                top = 8.dp,
                bottom = 32.dp + LocalBottomBarInset.current
            ),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item(key = "workspace") {
                WorkspaceOverviewCard(
                    workspaceName = stringResource(R.string.profile_workspace_name),
                    siteBadges = DefaultWorkspace.siteBadges,
                    todayWatchMs = todayWatchMs,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            item(key = "quick_entries") {
                ProfileQuickEntries(
                    downloadBadge = downloadBadge,
                    onOpenHistory = onOpenHistory,
                    onOpenFavorites = onOpenFavorites,
                    onOpenDownloads = onOpenDownloads,
                    onOpenStats = onOpenStats,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            item(key = "favorites_strip") {
                ProfileFavoritesSection(
                    state = favoritesState,
                    onOpenOverview = onOpenFavorites,
                    onOpenAll = onOpenFavoritesAll,
                    onOpenGroup = onOpenFavoritesGroup
                )
            }

            item(key = "data_status") {
                ProfileDataStatusSection(
                    cacheSummary = cacheSummary,
                    onOpenStorage = onOpenStorage,
                    onOpenDiagnostics = onOpenDiagnostics,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
        }
    }
}
