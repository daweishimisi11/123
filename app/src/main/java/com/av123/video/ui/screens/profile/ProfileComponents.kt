package com.av123.video.ui.screens.profile

import com.av123.video.ui.icons.AppIcons

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.ui.screens.settings.SettingsDivider
import com.av123.video.ui.screens.settings.SettingsItem
import com.av123.video.ui.screens.settings.SettingsSection
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.formatWatchDurationMs
import com.av123.video.ui.util.rememberAppHaptics

/**
 * 空间概览区：展示当前空间信息与今日观看时长。
 * 本轮仅呈现默认空间，不露出空按钮或占位提示；[onWorkspaceSwitch] 预留未来多空间切换挂点，
 * 为 null 时整卡不可点击且不显示尾部箭头。
 */
@Composable
internal fun WorkspaceOverviewCard(
    workspaceName: String,
    siteBadges: List<String>,
    todayWatchMs: Long,
    modifier: Modifier = Modifier,
    onWorkspaceSwitch: (() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberAppHaptics()
    val clickModifier = if (onWorkspaceSwitch != null) {
        Modifier.clickable {
            haptics.tick()
            onWorkspaceSwitch()
        }
    } else {
        Modifier
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(AppShapes.Hero)
            .background(appCardContainerColor())
            .then(clickModifier)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(scheme.primary.copy(alpha = 0.11f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = AppIcons.Person,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(24.dp)
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.profile_workspace_overline),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = workspaceName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (siteBadges.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        siteBadges.forEach { badge ->
                            Box(
                                modifier = Modifier
                                    .clip(AppShapes.Small)
                                    .background(scheme.surfaceContainerHigh.copy(alpha = 0.85f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = badge,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = scheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = stringResource(R.string.profile_workspace_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier
                .clip(AppShapes.Medium)
                .background(scheme.surfaceContainerHigh.copy(alpha = 0.7f))
                .padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalAlignment = Alignment.End
        ) {
            Text(
                text = stringResource(R.string.profile_today_watch),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = formatWatchDurationMs(todayWatchMs),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                maxLines = 1
            )
        }
        if (onWorkspaceSwitch != null) {
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = AppIcons.ChevronRight,
                contentDescription = null,
                tint = scheme.onSurfaceVariant
            )
        }
    }
}

/** 下载状态提示：仅在存在进行中/失败任务时呈现克制角标 */
internal data class ProfileDownloadBadge(
    val activeCount: Int = 0,
    val failedCount: Int = 0
) {
    val total: Int get() = activeCount + failedCount
    val hasBadge: Boolean get() = total > 0
    val hasFailure: Boolean get() = failedCount > 0
}

/** 一行 4 快捷入口：观看历史 / 我的收藏 / 离线下载 / 观看统计 */
@Composable
internal fun ProfileQuickEntries(
    downloadBadge: ProfileDownloadBadge,
    onOpenHistory: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenStats: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(AppShapes.Large)
            .background(appCardContainerColor())
            .padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        QuickEntryItem(
            icon = AppIcons.History,
            label = stringResource(R.string.history_title),
            onClick = onOpenHistory,
            modifier = Modifier.weight(1f)
        )
        QuickEntryItem(
            icon = AppIcons.Favorite,
            label = stringResource(R.string.profile_my_favorites),
            onClick = onOpenFavorites,
            modifier = Modifier.weight(1f)
        )
        QuickEntryItem(
            icon = AppIcons.FileDownload,
            label = stringResource(R.string.profile_quick_downloads),
            badge = downloadBadge,
            onClick = onOpenDownloads,
            modifier = Modifier.weight(1f)
        )
        QuickEntryItem(
            icon = AppIcons.QueryStats,
            label = stringResource(R.string.profile_watch_stats),
            onClick = onOpenStats,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun QuickEntryItem(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: ProfileDownloadBadge? = null
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberAppHaptics()
    Column(
        modifier = modifier
            .clip(AppShapes.Medium)
            .clickable {
                haptics.tick()
                onClick()
            }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(scheme.primary.copy(alpha = 0.09f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }
            if (badge != null && badge.hasBadge) {
                val badgeColor = if (badge.hasFailure) scheme.error else scheme.primary
                val badgeContent = if (badge.hasFailure) scheme.onError else scheme.onPrimary
                Box(
                    modifier = Modifier
                        .offset(x = 3.dp, y = (-3).dp)
                        .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                        .clip(CircleShape)
                        .background(badgeColor)
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (badge.total > 9) "9+" else badge.total.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = badgeContent,
                        maxLines = 1
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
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

/** 轻量「数据与状态」区：存储空间（内含缓存上限设置）与数据源诊断 */
@Composable
internal fun ProfileDataStatusSection(
    cacheSummary: String?,
    onOpenStorage: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    SettingsSection(
        title = stringResource(R.string.profile_group_data_status),
        modifier = modifier
    ) {
        SettingsItem(
            icon = AppIcons.CleaningServices,
            iconContainerColor = scheme.tertiaryContainer,
            iconTint = scheme.onTertiaryContainer,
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
                    tint = scheme.onSurfaceVariant
                )
            },
            onClick = onOpenStorage
        )
        SettingsDivider()
        SettingsItem(
            icon = AppIcons.Cloud,
            iconContainerColor = scheme.secondaryContainer,
            iconTint = scheme.onSecondaryContainer,
            title = stringResource(R.string.profile_diagnostics_title),
            subtitle = stringResource(R.string.profile_diagnostics_subtitle),
            trailing = {
                Icon(
                    AppIcons.ChevronRight,
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant
                )
            },
            onClick = onOpenDiagnostics
        )
    }
}
