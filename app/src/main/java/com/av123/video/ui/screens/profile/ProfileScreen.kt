package com.av123.video.ui.screens.profile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.av123.video.LocalAppContainer
import com.av123.video.LocalBottomBarInset
import com.av123.video.R
import com.av123.video.data.prefs.formatMediaCacheLimitGb
import com.av123.video.data.repository.formatCacheSize
import com.av123.video.data.workspace.DEFAULT_WORKSPACE_ID
import com.av123.video.data.workspace.Workspace
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.screens.favorites.FavoritesViewModel
import com.av123.video.ui.screens.settings.SettingsDivider
import com.av123.video.ui.screens.settings.SettingsItem
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.util.ScrollToTopOnTickEffect
import com.av123.video.ui.util.rememberAppHaptics
import com.av123.video.ui.util.rememberResumeTick

/**
 * 「我的」一级 Tab：本地无账号定位，仅保留右上角设置入口。
 * 自上而下依次为：空间概览 → 4 快捷入口 → 横向收藏夹区 → 数据与状态。
 * 全部具体设置项迁入二级「设置」总览页与各分类子页。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    onOpenSettings: () -> Unit,
    onOpenFavoritesOverview: () -> Unit,
    onOpenFavoritesAll: () -> Unit,
    onOpenFavoriteGroup: (Long) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenStorage: () -> Unit,
    scrollToTopTick: Int = 0
) {
    val container = LocalAppContainer.current
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberAppHaptics()
    val listState = rememberLazyListState()
    val resumeTick = rememberResumeTick()

    val todayWatchMs by container.historyRepository
        .observeDayPlayMs()
        .collectAsStateWithLifecycle(initialValue = 0L)
    val offlineTasks by container.offlineDownloadManager.tasks
        .collectAsStateWithLifecycle()
    val appSettingsState by container.appSettingsState.collectAsStateWithLifecycle()
    val settings = appSettingsState.settings

    var cacheSizeBytes by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(resumeTick) {
        cacheSizeBytes = runCatching { container.cacheManager.sizeBytes() }.getOrNull()
    }

    val favoritesViewModel: FavoritesViewModel = viewModel {
        FavoritesViewModel(
            favoriteRepository = container.favoriteRepository,
            coverResolver = container.crossSiteCoverResolver
        )
    }
    val favoritesState by favoritesViewModel.uiState.collectAsStateWithLifecycle()

    val siteBadges = remember(container.siteRegistry) {
        container.siteRegistry.allConfigs().map { it.shortBadge }.filter { it.isNotBlank() }.distinct()
    }
    val defaultWorkspaceName = stringResource(R.string.profile_workspace_default_name)
    val workspace = remember(siteBadges, defaultWorkspaceName) {
        Workspace(
            workspaceId = DEFAULT_WORKSPACE_ID,
            name = defaultWorkspaceName,
            siteBadges = siteBadges
        )
    }

    val downloadsBadge = remember(offlineTasks) {
        resolveDownloadsBadge(offlineTasks.values.map { it.status })
    }

    ScrollToTopOnTickEffect(scrollToTopTick = scrollToTopTick) {
        listState.scrollToItem(0)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.profile_title),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = scheme.onSurface
                    )
                },
                actions = {
                    // 仅保留右上角设置入口：不放深色模式快捷按钮或社区元素
                    IconButton(
                        onClick = {
                            haptics.tick()
                            onOpenSettings()
                        },
                        modifier = Modifier.padding(end = 4.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Settings,
                            contentDescription = stringResource(R.string.settings_title),
                            tint = scheme.onSurfaceVariant
                        )
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0)
            )
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(
                top = 4.dp,
                bottom = 32.dp + LocalBottomBarInset.current
            ),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            item(key = "workspace_overview") {
                WorkspaceOverviewCard(
                    workspace = workspace,
                    todayWatchMs = todayWatchMs,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            item(key = "quick_actions") {
                ProfileQuickActions(
                    downloadsBadge = downloadsBadge,
                    onOpenHistory = onOpenHistory,
                    onOpenFavorites = onOpenFavoritesAll,
                    onOpenDownloads = onOpenDownloads,
                    onOpenStats = onOpenStats
                )
            }

            item(key = "favorites_carousel") {
                ProfileFavoritesSection(
                    state = favoritesState,
                    onOpenOverview = onOpenFavoritesOverview,
                    onOpenAll = onOpenFavoritesAll,
                    onOpenGroup = onOpenFavoriteGroup
                )
            }

            item(key = "data_and_status") {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    ProfileSectionHeader(title = stringResource(R.string.profile_section_data_status))
                    Surface(
                        modifier = Modifier
                            .padding(top = 12.dp)
                            .fillMaxWidth()
                            .clip(AppShapes.ExtraLarge),
                        shape = AppShapes.ExtraLarge,
                        color = scheme.surfaceContainerLow,
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.35f))
                    ) {
                        Column {
                            val cacheSummary = cacheSizeBytes
                            SettingsItem(
                                icon = AppIcons.CleaningServices,
                                iconContainerColor = scheme.primary.copy(alpha = 0.10f),
                                iconTint = scheme.primary,
                                title = stringResource(R.string.storage_title),
                                subtitle = buildString {
                                    append(
                                        if (cacheSummary != null) {
                                            stringResource(
                                                R.string.profile_cache_size,
                                                formatCacheSize(cacheSummary)
                                            )
                                        } else {
                                            stringResource(R.string.profile_cache_computing)
                                        }
                                    )
                                    append(" · ")
                                    append(
                                        stringResource(
                                            R.string.profile_storage_limit_inline,
                                            formatMediaCacheLimitGb(settings.mediaCacheLimitBytes)
                                        )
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
                                iconContainerColor = scheme.primary.copy(alpha = 0.10f),
                                iconTint = scheme.primary,
                                title = stringResource(R.string.profile_diagnostics_title),
                                subtitle = stringResource(R.string.profile_diagnostics_subtitle),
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
    }
}
