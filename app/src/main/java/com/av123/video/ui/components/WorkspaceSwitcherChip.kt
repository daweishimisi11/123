package com.av123.video.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.av123.video.LocalAppContainer
import com.av123.video.R
import com.av123.video.data.prefs.LiquidGlassMode
import com.av123.video.data.source.GURU_WORKSPACE_ID
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.theme.GlassStyles
import com.av123.video.ui.theme.LocalLiquidGlassMode
import com.av123.video.ui.util.rememberAppHaptics
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.glass.SurfaceProfile
import dev.chrisbanes.haze.glass.hazeGlass

/**
 * 顶栏紧凑空间切换胶囊（供「关注」总览页与「我的」页复用）。
 * - 复用 [AppDropdownMenu]（与触发按钮同包在一个 [Box] 内，遵循应用锁弹窗规范）；
 * - 默认空间采用中性液态玻璃胶囊，独立空间（Guru）轻度着色便于快速识别当前库；
 * - 仅在存在多个可用空间时渲染。
 */
@Composable
fun WorkspaceSwitcherChip(
    activeWorkspaceId: String,
    hazeState: HazeState?,
    onSelectWorkspace: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val container = LocalAppContainer.current
    val workspaces = remember(container) {
        container.workspaceRegistry.allSpecs()
            .filter { spec ->
                container.workspaceRegistry.siteIdsInWorkspace(spec.workspaceId)
                    .any { container.siteRegistry.hasSite(it) }
            }
    }
    if (workspaces.size <= 1) return

    var expanded by remember { mutableStateOf(false) }
    val haptics = rememberAppHaptics()
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.surface.luminance() < 0.5f
    val glassMode = LocalLiquidGlassMode.current
    val isAlternateSpace = activeWorkspaceId == GURU_WORKSPACE_ID
    val useGlass = glassMode != LiquidGlassMode.NONE && hazeState != null
    val glassStyle = if (isAlternateSpace) {
        GlassStyles.tintedGlassStyle(
            containerColor = scheme.primaryContainer,
            accentColor = scheme.primary,
            mode = glassMode,
            surfaceProfile = SurfaceProfile.Circle,
            ultraDarkAlpha = 0.52f,
            ultraLightAlpha = 0.66f,
            standardDarkAlpha = 0.66f,
            standardLightAlpha = 0.78f
        )
    } else {
        GlassStyles.buttonStyle(mode = glassMode)
    }
    val contentColor = if (isAlternateSpace) scheme.onPrimaryContainer else scheme.onSurfaceVariant
    val shadowAlpha = if (isDark) 0.26f else 0.10f

    val chipLabel = if (isAlternateSpace) {
        stringResource(R.string.workspace_guru_short)
    } else {
        stringResource(R.string.workspace_default_short)
    }

    val chipBody: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .height(GLASS_GROUP_ITEM_SIZE)
                .clickable {
                    haptics.tick()
                    expanded = true
                }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = chipLabel,
                style = MaterialTheme.typography.labelMedium.copy(
                    shadow = appOverlayTextShadow()
                ),
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1
            )
            Icon(
                imageVector = AppIcons.KeyboardArrowDown,
                contentDescription = stringResource(R.string.workspace_switch_cd),
                tint = contentColor,
                modifier = Modifier.size(16.dp)
            )
        }
    }

    Box(modifier = modifier) {
        val containerModifier = Modifier
            .elasticPress()
            .shadow(
                elevation = if (isDark) 5.dp else 4.dp,
                shape = CircleShape,
                ambientColor = Color.Black.copy(alpha = shadowAlpha),
                spotColor = Color.Black.copy(alpha = shadowAlpha)
            )
            .clip(CircleShape)
        if (useGlass) {
            Box(
                modifier = containerModifier.hazeGlass(
                    input = HazeInput.Sources(hazeState),
                    style = glassStyle
                ),
                contentAlignment = Alignment.Center
            ) {
                chipBody()
            }
        } else {
            Surface(
                shape = CircleShape,
                color = if (isAlternateSpace) scheme.primaryContainer else scheme.surfaceContainerHigh,
                modifier = containerModifier
            ) {
                chipBody()
            }
        }
        AppDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            workspaces.forEach { spec ->
                val isSelected = spec.workspaceId == activeWorkspaceId
                val title = if (spec.workspaceId == GURU_WORKSPACE_ID) {
                    stringResource(R.string.workspace_guru_name)
                } else {
                    stringResource(R.string.workspace_default_name)
                }
                val badges = container.workspaceRegistry.siteIdsInWorkspace(spec.workspaceId)
                    .filter { container.siteRegistry.hasSite(it) }
                    .map { container.siteRegistry.shortBadge(it) }
                    .filter { it.isNotBlank() }
                    .joinToString(" / ")
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    shadow = appOverlayTextShadow(),
                                    fontWeight = if (isSelected) FontWeight.SemiBold else null
                                ),
                                color = if (isSelected) scheme.primary else scheme.onSurface
                            )
                            if (badges.isNotBlank()) {
                                Text(
                                    text = badges,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    trailingIcon = if (isSelected) {
                        {
                            Icon(
                                imageVector = AppIcons.Check,
                                contentDescription = null,
                                tint = scheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    } else {
                        null
                    },
                    onClick = {
                        expanded = false
                        if (!isSelected) {
                            haptics.confirm()
                            onSelectWorkspace(spec.workspaceId)
                        }
                    }
                )
            }
        }
    }
}
