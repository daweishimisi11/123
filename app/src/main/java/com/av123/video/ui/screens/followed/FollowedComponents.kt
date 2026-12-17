package com.av123.video.ui.screens.followed

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.av123.video.R
import com.av123.video.data.playback.CoverUrlPolicy
import com.av123.video.data.repository.FollowedActress
import com.av123.video.ui.components.ActressAvatar
import com.av123.video.ui.components.VideoCompactCard
import com.av123.video.ui.components.shimmerPlaceholder
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.rememberAppHaptics

/** 胶囊名字区单行槽位高度与基线偏移：按 FirstBaseline 对齐，消除跨字体/跨语种度量差异 */
private val CHIP_NAME_ROW_HEIGHT = 15.sp
private val CHIP_NAME_BASELINE_OFFSET = 12.sp

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FollowedActressChip(
    actress: FollowedActress,
    dimmed: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (primaryName, secondaryJa) = remember(actress.name, actress.japaneseName) {
        resolveCompactActressLines(actress)
    }
    // 两行共用同一 TextStyle；按 FirstBaseline 对齐到固定基线槽位，避免英文与日文（汉字/假名）因系统字体回退度量差异导致上下错位
    val nameStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = 11.5.sp,
        lineHeight = TextUnit.Unspecified,
        fontWeight = FontWeight.Medium
    )
    val nameRowHeight = with(LocalDensity.current) { CHIP_NAME_ROW_HEIGHT.toDp() }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .width(74.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        ActressAvatar(
            url = actress.avatarUrl,
            modifier = Modifier.size(56.dp),
            iconSize = 24.dp,
            showUpdateBadge = actress.hasUnreadUpdate,
            badgeSize = 11.dp,
            avatarAlpha = if (dimmed) 0.42f else 1f
        )
        Spacer(Modifier.height(6.dp))
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.Top
        ) {
            // 第一行：英文/主名（按基线对齐；仅日文时占用第一行）
            ChipBaselineAlignedLine(
                text = primaryName,
                style = nameStyle,
                color = MaterialTheme.colorScheme.onSurface,
                rowHeight = nameRowHeight,
                baselineOffset = CHIP_NAME_BASELINE_OFFSET
            )
            // 第二行：日文/次要名（按基线对齐；缺失时占位留白，保持胶囊总高一致）
            ChipBaselineAlignedLine(
                text = secondaryJa,
                style = nameStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                rowHeight = nameRowHeight,
                baselineOffset = CHIP_NAME_BASELINE_OFFSET
            )
        }
    }
}

/**
 * 将单行文本按实际渲染的 [FirstBaseline] 固定对齐到 [baselineOffset]，
 * 不受拉丁字体与 CJK（汉字/平假名/片假名）回退字体 ascent/descent 差异影响，
 * 也不受 `lineHeight` 过紧触发的 `topPadding` 向下偏移影响。
 */
@Composable
private fun ChipBaselineAlignedLine(
    text: String,
    style: TextStyle,
    color: Color,
    rowHeight: Dp,
    baselineOffset: TextUnit,
    modifier: Modifier = Modifier
) {
    if (text.isBlank()) {
        Spacer(
            modifier = modifier
                .fillMaxWidth()
                .height(rowHeight)
        )
        return
    }
    Layout(
        content = {
            Text(
                text = text,
                style = style,
                color = color,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        modifier = modifier
            .fillMaxWidth()
            .height(rowHeight)
    ) { measurables, constraints ->
        val placeable = measurables.first().measure(
            constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity)
        )
        val baseline = placeable[FirstBaseline]
        val targetBaselinePx = baselineOffset.roundToPx()
        val y = if (baseline != AlignmentLine.Unspecified) {
            targetBaselinePx - baseline
        } else {
            ((constraints.maxHeight - placeable.height) / 2).coerceAtLeast(0)
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            val x = ((constraints.maxWidth - placeable.width) / 2).coerceAtLeast(0)
            placeable.placeRelative(x = x, y = y)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ActressFeedSection(
    actress: FollowedActress,
    feed: ActressFeedState?,
    onOpenChannel: () -> Unit,
    onManage: () -> Unit,
    onRetry: () -> Unit,
    onVideoClick: (siteId: String, videoId: String) -> Unit
) {
    val haptics = rememberAppHaptics()
    val (primaryName, secondaryName) = remember(actress.name, actress.japaneseName) {
        resolveFeedSectionActressLines(actress)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = onOpenChannel,
                    onLongClick = {
                        haptics.confirm()
                        onManage()
                    }
                )
                .padding(horizontal = 16.dp, vertical = 4.dp)
        ) {
            ActressAvatar(
                url = actress.avatarUrl,
                modifier = Modifier.size(34.dp),
                iconSize = 16.dp,
                showUpdateBadge = actress.hasUnreadUpdate,
                badgeSize = 9.dp
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = primaryName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (secondaryName.isNotBlank()) {
                    Text(
                        text = secondaryName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (!feed?.videos.isNullOrEmpty()) {
                Text(
                    text = "${feed.videos.size}+  ",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = stringResource(R.string.followed_view_all),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Icon(
                AppIcons.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
        }
        Spacer(Modifier.height(10.dp))
        when {
            !feed?.videos.isNullOrEmpty() ->
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(feed.videos, key = { "${it.siteId}_${it.id}" }) { video ->
                        VideoCompactCard(
                            video = video,
                            onClick = { onVideoClick(video.siteId, video.id) },
                            width = 168.dp
                        )
                    }
                }

            feed?.error == true -> FeedErrorRow(onRetry = onRetry)

            else -> FeedSkeletonRow()
        }
    }
}

@Composable
private fun FeedSkeletonRow() {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(3) { FeedCardSkeleton() }
    }
}

@Composable
private fun FeedCardSkeleton() {
    Column(
        modifier = Modifier
            .width(168.dp)
            .clip(AppShapes.Compact)
            .background(appCardContainerColor())
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(CoverUrlPolicy.STANDARD_COVER_ASPECT_RATIO)
                .shimmerPlaceholder()
        )
        Box(
            modifier = Modifier
                .padding(horizontal = 10.dp, vertical = 10.dp)
                .fillMaxWidth(0.72f)
                .height(12.dp)
                .clip(RoundedCornerShape(4.dp))
                .shimmerPlaceholder()
        )
    }
}

@Composable
private fun FeedErrorRow(onRetry: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(AppShapes.Small)
            .background(appCardContainerColor())
            .padding(start = 12.dp, end = 4.dp)
    ) {
        Text(
            text = stringResource(R.string.followed_section_failed),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        TextButton(
            onClick = onRetry,
            contentPadding = PaddingValues(horizontal = 12.dp)
        ) {
            Text(stringResource(R.string.common_retry))
        }
    }
}
