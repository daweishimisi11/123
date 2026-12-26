package com.av123.video.ui.screens.favorites

import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.repository.FavoriteGroup
import com.av123.video.ui.components.FloatingGlassHeader
import com.av123.video.ui.components.GlassButtonGroup
import com.av123.video.ui.components.GlassGroupIconButton
import com.av123.video.ui.components.GlassIconButton
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.util.rememberAppHaptics
import dev.chrisbanes.haze.HazeState

/**
 * 收藏页悬浮玻璃顶栏：
 * - 总览：标题「我的收藏(N)」，无操作图标（新建入口在总览的虚线卡）；
 * - 内容：圆形玻璃返回按钮 + 范围标题 + 融合玻璃操作组（搜索 / 布局切换 / 溢出操作）。
 */
@Composable
internal fun FavoritesTopBar(
    destination: FavoritesDestination,
    totalCount: Int,
    ungroupedCount: Int,
    onBack: (() -> Unit)?,
    onClear: () -> Unit,
    onClearUngrouped: () -> Unit,
    onGroupMenu: (FavoriteGroup) -> Unit,
    resolveGroup: (Long) -> FavoriteGroup?,
    onSearchClick: (() -> Unit)? = null,
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier
) {
    val haptics = rememberAppHaptics()
    val isTopLevelOverview = destination is FavoritesDestination.Overview && onBack == null
    val hasBack = destination !is FavoritesDestination.Overview || onBack != null
    FloatingGlassHeader(
        hazeState = hazeState,
        contentHorizontalPadding = if (hasBack) 12.dp else 16.dp,
        modifier = modifier,
        navigationIcon = if (hasBack) {
            {
                GlassIconButton(
                    onClick = {
                        haptics.tick()
                        onBack?.invoke()
                    },
                    hazeState = hazeState
                ) {
                    Icon(
                        AppIcons.ArrowBack,
                        contentDescription = stringResource(R.string.favorites_back)
                    )
                }
            }
        } else {
            null
        },
        title = {
            when (destination) {
                FavoritesDestination.Overview ->
                    com.av123.video.ui.components.FloatingHeaderTitle(
                        text = if (totalCount > 0) {
                            stringResource(R.string.favorites_title_count, totalCount)
                        } else {
                            stringResource(R.string.favorites_title)
                        }
                    )

                is FavoritesDestination.Content ->
                    when (val filter = destination.filter) {
                        FavoritesFilter.All ->
                            com.av123.video.ui.components.FloatingHeaderTitle(
                                text = stringResource(R.string.favorites_all_videos)
                            )
                        FavoritesFilter.Ungrouped ->
                            com.av123.video.ui.components.FloatingHeaderTitle(
                                text = stringResource(R.string.favorites_ungrouped_label)
                            )
                        is FavoritesFilter.Group ->
                            com.av123.video.ui.components.FloatingHeaderTitle(
                                text = resolveGroup(filter.groupId)?.name.orEmpty()
                            )
                    }
            }
        },
        actions = {
            if (destination is FavoritesDestination.Content) {
                val filter = destination.filter
                val showSearch = onSearchClick != null
                val showMenu = filter is FavoritesFilter.Group
                val showClear = (filter is FavoritesFilter.All && totalCount > 0) ||
                    (filter is FavoritesFilter.Ungrouped && ungroupedCount > 0)
                if (showSearch || showMenu || showClear) {
                    GlassButtonGroup(
                        hazeState = hazeState,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ) {
                        if (onSearchClick != null) {
                            GlassGroupIconButton(
                                onClick = {
                                    haptics.tick()
                                    onSearchClick()
                                }
                            ) {
                                Icon(
                                    AppIcons.Search,
                                    contentDescription = stringResource(R.string.favorites_search)
                                )
                            }
                        }
                        when (filter) {
                            is FavoritesFilter.Group -> GlassGroupIconButton(
                                onClick = {
                                    haptics.tick()
                                    resolveGroup(filter.groupId)?.let(onGroupMenu)
                                }
                            ) {
                                Icon(
                                    AppIcons.MoreVert,
                                    contentDescription = stringResource(R.string.favorites_folder_actions)
                                )
                            }

                            FavoritesFilter.All -> if (totalCount > 0) {
                                GlassGroupIconButton(
                                    onClick = {
                                        haptics.tick()
                                        onClear()
                                    }
                                ) {
                                    Icon(
                                        AppIcons.DeleteSweep,
                                        contentDescription = stringResource(R.string.favorites_clear)
                                    )
                                }
                            }

                            FavoritesFilter.Ungrouped -> if (ungroupedCount > 0) {
                                GlassGroupIconButton(
                                    onClick = {
                                        haptics.tick()
                                        onClearUngrouped()
                                    }
                                ) {
                                    Icon(
                                        AppIcons.DeleteSweep,
                                        contentDescription = stringResource(R.string.favorites_clear_ungrouped)
                                    )
                                }
                            }
                        }
                    }
                }
            } else if (onSearchClick != null) {
                GlassIconButton(
                    onClick = {
                        haptics.tick()
                        onSearchClick()
                    },
                    hazeState = hazeState,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                ) {
                    Icon(
                        AppIcons.Search,
                        contentDescription = stringResource(R.string.favorites_search)
                    )
                }
            }
        }
    )
}
