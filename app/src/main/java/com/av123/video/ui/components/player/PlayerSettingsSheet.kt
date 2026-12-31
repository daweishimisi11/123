package com.av123.video.ui.components.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.ui.icons.AppIcons
import com.av123.video.ui.screens.settings.HapticSwitch
import com.av123.video.ui.theme.AppTypeScale
import com.av123.video.ui.util.rememberAppHaptics

/** 全屏设置：右侧滑出面板，底栏按钮/倍速选项/视频缓冲均统一收纳至「我的 - 播放设置」 */
@Composable
internal fun SettingsSheet(
    uiConfig: PlayerUiConfig,
    uiCallbacks: PlayerUiCallbacks,
    onShowStats: () -> Unit,
    onDismiss: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(280.dp)
            .fillMaxHeight()
            .background(Color(0xFF171214))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.player_settings_title),
                color = Color.White,
                fontSize = AppTypeScale.BodyLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                Icon(
                    imageVector = AppIcons.Close,
                    contentDescription = stringResource(R.string.common_close),
                    tint = Color.White.copy(alpha = 0.8f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        SettingsSheetDivider()
        SettingsSheetSwitchRow(
            label = stringResource(R.string.profile_auto_next),
            checked = uiConfig.autoPlayNext,
            onCheckedChange = uiCallbacks.onAutoPlayNextChange
        )
        SettingsSheetDivider()
        SettingsSheetSwitchRow(
            label = stringResource(R.string.profile_flip_to_exit),
            checked = uiConfig.flipToExitEnabled,
            onCheckedChange = uiCallbacks.onFlipToExitChange
        )
        SettingsSheetDivider()
        SettingsSheetSwitchRow(
            label = stringResource(R.string.player_settings_buffer_health),
            checked = uiConfig.showBufferHealth,
            onCheckedChange = uiCallbacks.onShowBufferHealthChange
        )
        SettingsSheetDivider()
        SettingsSheetSwitchRow(
            label = stringResource(R.string.player_settings_network_speed),
            checked = uiConfig.showNetworkSpeed,
            onCheckedChange = uiCallbacks.onShowNetworkSpeedChange
        )
        SettingsSheetDivider()
        SettingsSheetSwitchRow(
            label = stringResource(R.string.player_settings_fullscreen_network_speed),
            checked = uiConfig.showFullscreenNetworkSpeed,
            onCheckedChange = uiCallbacks.onShowFullscreenNetworkSpeedChange
        )
        SettingsSheetDivider()
        SettingsSheetSwitchRow(
            label = stringResource(R.string.player_settings_progress_avatar),
            checked = uiConfig.progressBarActressAvatarEnabled,
            onCheckedChange = uiCallbacks.onProgressBarActressAvatarChange
        )
        SettingsSheetDivider()
        SettingsSheetSwitchRow(
            label = stringResource(R.string.player_settings_memory_only_cache),
            checked = uiConfig.memoryOnlySegmentCache,
            onCheckedChange = uiCallbacks.onMemoryOnlySegmentCacheChange
        )
        SettingsSheetDivider()
        SettingsSheetRow(
            label = stringResource(R.string.player_menu_stats),
            onClick = onShowStats
        )
    }
}

@Composable
private fun SettingsSheetSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val haptics = rememberAppHaptics()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clickable {
                haptics.tick()
                onCheckedChange(!checked)
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.88f),
            fontSize = AppTypeScale.Body,
            modifier = Modifier.weight(1f)
        )
        HapticSwitch(
            checked = checked,
            onCheckedChange = null,
            modifier = Modifier.scale(0.8f)
        )
    }
}

@Composable
private fun SettingsSheetRow(label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.88f),
            fontSize = AppTypeScale.Body,
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.4f),
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun SettingsSheetDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Color.White.copy(alpha = 0.06f))
    )
}
