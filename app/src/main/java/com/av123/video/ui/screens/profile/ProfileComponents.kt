package com.av123.video.ui.screens.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.util.rememberAppHaptics

/** 区块标题 + 可选右侧文字入口（统一字重与留白节奏） */
@Composable
internal fun ProfileSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberAppHaptics()
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = scheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        if (actionLabel != null && onAction != null) {
            Row(
                modifier = Modifier
                    .clip(AppShapes.Pill)
                    .clickable {
                        haptics.tick()
                        onAction()
                    }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.primary
                )
                Icon(
                    imageVector = AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/** 一行 4 快捷入口：单色图标 + 中性 tonal 圆底，仅在下载有进行中/失败任务时展示状态角标 */
@Composable
internal fun ProfileQuickActions(
    downloadsBadge: DownloadsBadge,
    onOpenHistory: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenStats: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        QuickActionSlot(
            icon = AppIcons.HistoryOutline,
            label = stringResource(R.string.history_title),
            onClick = onOpenHistory,
            modifier = Modifier.weight(1f)
        )
        QuickActionSlot(
            icon = AppIcons.FavoriteBorder,
            label = stringResource(R.string.favorites_title),
            onClick = onOpenFavorites,
            modifier = Modifier.weight(1f)
        )
        QuickActionSlot(
            icon = AppIcons.FileDownload,
            label = stringResource(R.string.profile_quick_downloads),
            onClick = onOpenDownloads,
            badge = downloadsBadge,
            modifier = Modifier.weight(1f)
        )
        QuickActionSlot(
            icon = AppIcons.QueryStatsOutline,
            label = stringResource(R.string.profile_watch_stats),
            onClick = onOpenStats,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun QuickActionSlot(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: DownloadsBadge = DownloadsBadge(DownloadsBadgeKind.NONE, 0)
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberAppHaptics()
    val hasBadge = badge.isVisible
    val circleColor: Color = when (badge.kind) {
        DownloadsBadgeKind.FAILED -> scheme.errorContainer
        DownloadsBadgeKind.IN_PROGRESS -> scheme.primaryContainer
        DownloadsBadgeKind.NONE -> scheme.surfaceContainerHigh
    }
    val iconTint: Color = when (badge.kind) {
        DownloadsBadgeKind.FAILED -> scheme.onErrorContainer
        DownloadsBadgeKind.IN_PROGRESS -> scheme.onPrimaryContainer
        DownloadsBadgeKind.NONE -> scheme.primary
    }
    val badgeColor = if (badge.kind == DownloadsBadgeKind.FAILED) scheme.error else scheme.primary
    val onBadgeColor = if (badge.kind == DownloadsBadgeKind.FAILED) scheme.onError else scheme.onPrimary

    Column(
        modifier = modifier
            .clip(AppShapes.Large)
            .clickable {
                haptics.tick()
                onClick()
            }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(54.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(circleColor),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(22.dp)
                )
            }
            if (hasBadge) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 1.dp),
                    shape = AppShapes.Pill,
                    color = badgeColor,
                    contentColor = onBadgeColor,
                    shadowElevation = 1.dp
                ) {
                    Text(
                        text = formatQuickBadgeCount(badge.count),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        maxLines = 1
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = scheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
