package com.av123.video.ui.screens.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.prefs.VideoLayout
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.appCardContainerColor

/**
 * 列表布局可视化选择器（自首页顶栏迁入）：
 * 用双列网格 / 单列列表微缩骨架卡片直观表达两种布局形态。
 */
@Composable
internal fun VideoLayoutPickerCard(
    current: VideoLayout,
    onSelect: (VideoLayout) -> Unit
) {
    Column {
        Text(
            text = stringResource(R.string.settings_layout_title),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 12.dp, bottom = 8.dp)
        )
        Card(
            shape = AppShapes.Large,
            colors = CardDefaults.cardColors(containerColor = appCardContainerColor()),
            border = BorderStroke(
                width = 0.6.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    LayoutOptionTile(
                        label = stringResource(R.string.settings_layout_grid),
                        selected = current == VideoLayout.GRID,
                        isGrid = true,
                        onClick = { onSelect(VideoLayout.GRID) },
                        modifier = Modifier.weight(1f)
                    )
                    LayoutOptionTile(
                        label = stringResource(R.string.settings_layout_list),
                        selected = current == VideoLayout.LIST,
                        isGrid = false,
                        onClick = { onSelect(VideoLayout.LIST) },
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.settings_layout_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun LayoutOptionTile(
    label: String,
    selected: Boolean,
    isGrid: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val container by animateColorAsState(
        targetValue = if (selected) scheme.primaryContainer.copy(alpha = 0.55f)
        else scheme.surfaceContainerHigh.copy(alpha = 0.65f),
        label = "layoutTileBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) scheme.primary.copy(alpha = 0.52f)
        else scheme.outlineVariant.copy(alpha = 0.20f),
        label = "layoutTileBorder"
    )
    val barColor = if (selected) scheme.primary.copy(alpha = 0.65f)
    else scheme.onSurfaceVariant.copy(alpha = 0.28f)
    val barMuted = if (selected) scheme.primary.copy(alpha = 0.28f)
    else scheme.onSurfaceVariant.copy(alpha = 0.14f)

    Column(
        modifier = modifier
            .clip(AppShapes.Medium)
            .background(container)
            .border(
                width = if (selected) 1.dp else 0.5.dp,
                color = borderColor,
                shape = AppShapes.Medium
            )
            .clickable(onClick = onClick)
            .padding(12.dp)
    ) {
        if (isGrid) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                repeat(2) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        repeat(2) {
                            Column(modifier = Modifier.weight(1f)) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(18.dp)
                                        .clip(AppShapes.Small)
                                        .background(barColor)
                                )
                                Spacer(Modifier.height(3.dp))
                                Box(
                                    Modifier
                                        .fillMaxWidth(0.7f)
                                        .height(4.dp)
                                        .clip(CircleShape)
                                        .background(barMuted)
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                repeat(2) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier
                                .width(36.dp)
                                .height(22.dp)
                                .clip(AppShapes.Small)
                                .background(barColor)
                        )
                        Spacer(Modifier.width(7.dp))
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(0.88f)
                                    .height(5.dp)
                                    .clip(CircleShape)
                                    .background(barColor)
                            )
                            Box(
                                Modifier
                                    .fillMaxWidth(0.55f)
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(barMuted)
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) scheme.onPrimaryContainer else scheme.onSurface
            )
            if (selected) {
                Icon(
                    imageVector = AppIcons.Check,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
