package com.av123.video.ui.screens.favorites

import com.av123.video.ui.icons.AppIcons

import com.av123.video.ui.theme.AppShapes

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.model.FavoriteRecord
import com.av123.video.ui.components.FloatingGlassHeader
import com.av123.video.ui.components.FloatingHeaderTitle
import com.av123.video.ui.components.GlassButtonGroup
import com.av123.video.ui.components.GlassGroupIconButton
import com.av123.video.ui.components.GlassIconButton
import com.av123.video.ui.components.SwipeRevealRow
import com.av123.video.ui.components.VideoGridCard
import com.av123.video.ui.components.VideoListRow
import com.av123.video.ui.util.rememberAppHaptics
import dev.chrisbanes.haze.HazeState

/** 多选模式下的悬浮玻璃操作栏：退出 + 已选数量 + 加入收藏夹 + 全选 + 删除 */
@Composable
internal fun SelectionTopBar(
    count: Int,
    allSelected: Boolean,
    onClose: () -> Unit,
    onToggleAll: () -> Unit,
    onDelete: () -> Unit,
    onManageGroups: () -> Unit,
    hazeState: HazeState? = null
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
                    contentDescription = stringResource(R.string.favorites_exit_selection)
                )
            }
        },
        title = {
            FloatingHeaderTitle(
                text = stringResource(R.string.favorites_selected_count, count)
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
                        onManageGroups()
                    },
                    enabled = count > 0
                ) {
                    Icon(
                        AppIcons.DriveFileMove,
                        contentDescription = stringResource(R.string.favorites_manage_groups)
                    )
                }
                GlassGroupIconButton(
                    onClick = {
                        haptics.tick()
                        onToggleAll()
                    }
                ) {
                    Icon(
                        if (allSelected) AppIcons.Deselect else AppIcons.SelectAll,
                        contentDescription = stringResource(
                            if (allSelected) R.string.favorites_deselect_all
                            else R.string.favorites_select_all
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
                        contentDescription = stringResource(R.string.favorites_delete_selected)
                    )
                }
            }
        }
    )
}

/**
 * 可左右滑动删除的收藏卡（与历史页同口径）：
 * 滑出阈值即触发 onDismiss，背景为 errorContainer + 删除图标；
 * 多选模式下禁用滑动手势，避免与批量管理冲突。
 */
@Composable
internal fun SwipeableFavoriteCard(
    record: FavoriteRecord,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    listLayout: Boolean = false,
    /** 只有单列（一行一条）才允许滑动删除；网格卡片关闭，避免吃掉长按多选 */
    swipeEnabled: Boolean = true
) {
    // 左滑停在露出态，点删除图标才真正删除（与历史页同一套交互）
    var revealed by remember { mutableStateOf(false) }
    val canSwipe = swipeEnabled && !selectionMode
    // 从单列切回网格或进入多选（滑动被关闭）时，把已经滑开的行收回去
    LaunchedEffect(canSwipe) {
        if (!canSwipe) revealed = false
    }
    SwipeRevealRow(
        revealed = revealed,
        onRevealedChange = { revealed = it },
        onDelete = {
            revealed = false
            onDismiss()
        },
        modifier = modifier,
        enabled = canSwipe,
        shape = if (listLayout) AppShapes.Compact else AppShapes.Large
    ) {
        SelectableFavoriteCard(
            record = record,
            selectionMode = selectionMode,
            selected = selected,
            onClick = onClick,
            onLongClick = onLongClick,
            listLayout = listLayout
        )
    }
}

/** 收藏网格卡片：复用 [VideoGridCard]，多选模式下叠加勾选标记与主题色描边 */
@Composable
internal fun SelectableFavoriteCard(
    record: FavoriteRecord,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    listLayout: Boolean = false
) {
    val colorScheme = MaterialTheme.colorScheme
    // 单列行用 10dp（PressableCard 默认），网格保持收藏页的 16dp
    val cardShape = if (listLayout) AppShapes.Compact else AppShapes.Large
    Box {
        if (listLayout) {
            VideoListRow(
                video = record.video,
                onClick = onClick,
                onLongClick = onLongClick
            )
        } else {
            VideoGridCard(
                video = record.video,
                onClick = onClick,
                onLongClick = onLongClick
            )
        }
        if (selectionMode) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clip(cardShape)
                        .background(colorScheme.primary.copy(alpha = 0.12f))
                        .border(1.5.dp, colorScheme.primary.copy(alpha = 0.7f), cardShape)
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .then(
                        if (selected) {
                            Modifier.background(colorScheme.primary)
                        } else {
                            Modifier.background(Color.White.copy(alpha = 0.25f))
                                .border(
                                    1.5.dp,
                                    Color.White.copy(alpha = 0.9f),
                                    CircleShape
                                )
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (selected) {
                    Icon(
                        AppIcons.Check,
                        contentDescription = null,
                        tint = colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}
