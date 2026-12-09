package com.av123.video.ui.screens.profile

import com.av123.video.ui.icons.AppIcons

import com.av123.video.ui.theme.AppShapes

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.ui.components.AppModalBottomSheet
import com.av123.video.data.playback.SegmentCacheState
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.data.prefs.AppLockTimeout
import com.av123.video.data.prefs.AVAILABLE_PLAYBACK_SPEEDS
import com.av123.video.data.prefs.DEFAULT_PLAYBACK_SPEEDS
import com.av123.video.data.prefs.DEFAULT_PROGRESS_BAR_ACTRESS_AVATAR_DP
import com.av123.video.data.prefs.DEFAULT_PROGRESS_BAR_AVATAR_BORDER_DP
import com.av123.video.data.prefs.DarkMode
import com.av123.video.data.prefs.MAX_PROGRESS_BAR_ACTRESS_AVATAR_DP
import com.av123.video.data.prefs.MIN_PROGRESS_BAR_ACTRESS_AVATAR_DP
import com.av123.video.data.prefs.PROGRESS_BAR_AVATAR_BORDER_OPTIONS_DP
import com.av123.video.data.prefs.SeekGestureSensitivity
import com.av123.video.data.prefs.VideoBackBufferSize
import com.av123.video.data.prefs.VideoBufferSize
import com.av123.video.data.prefs.formatPlaybackSpeed
import com.av123.video.data.prefs.togglePlaybackSpeedOption
import com.av123.video.ui.components.player.PlaybackProgressState
import com.av123.video.ui.components.player.PlaybackTimeText
import com.av123.video.ui.components.player.PlayerProgressSlider
import com.av123.video.ui.components.player.resolvePortraitAvatarSizeDp
import com.av123.video.ui.components.videoBackBufferSizeDesc
import com.av123.video.ui.components.videoBackBufferSizeLabel
import com.av123.video.ui.components.videoBackBufferSizeTierLabel
import com.av123.video.ui.components.videoBufferSizeDesc
import com.av123.video.ui.components.videoBufferSizeLabel
import com.av123.video.ui.components.videoBufferSizeTierLabel
import com.av123.video.ui.util.LauncherIconStyle
import com.av123.video.ui.util.rememberAppHaptics

/** 头部用户卡片：头像 + 名称 + 数据统计（三格均可点） */
@Composable
internal fun ProfileHeader(
    historyCount: Int,
    favoriteCount: Int,
    followedCount: Int,
    onOpenHistory: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenFollowed: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = AppShapes.Hero,
        colors = CardDefaults.cardColors(containerColor = colorScheme.primaryContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(Modifier.padding(22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = AppIcons.Person,
                        contentDescription = null,
                        tint = colorScheme.onPrimary,
                        modifier = Modifier.size(40.dp)
                    )
                }
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.profile_user_name),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onPrimaryContainer
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.profile_user_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                    )
                }
            }
            Spacer(Modifier.height(22.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HeaderStat(
                    label = stringResource(R.string.profile_stats_history),
                    value = stringResource(R.string.profile_stats_history_value, historyCount),
                    modifier = Modifier.weight(1f),
                    onClick = onOpenHistory
                )
                HeaderStatDivider()
                HeaderStat(
                    label = stringResource(R.string.profile_stats_favorites),
                    value = stringResource(R.string.profile_stats_history_value, favoriteCount),
                    modifier = Modifier.weight(1f),
                    onClick = onOpenFavorites
                )
                HeaderStatDivider()
                HeaderStat(
                    label = stringResource(R.string.profile_stats_followed),
                    value = stringResource(R.string.profile_stats_followed_value, followedCount),
                    modifier = Modifier.weight(1f),
                    onClick = onOpenFollowed
                )
            }
        }
    }
}

@Composable
private fun HeaderStatDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(36.dp)
            .background(MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.18f))
    )
}

@Composable
internal fun HeaderStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val haptics = rememberAppHaptics()
    Column(
        modifier = modifier
            .then(
                if (onClick != null) {
                    Modifier
                        .clip(AppShapes.Medium)
                        .clickable {
                            haptics.tick()
                            onClick()
                        }
                } else {
                    Modifier
                }
            )
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimaryContainer
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
        )
    }
}

/** 设置分组：小标题 + 圆角卡片 */
@Composable
internal fun SettingsSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
        )
        ElevatedCard(
            shape = AppShapes.Large,
            colors = CardDefaults.elevatedCardColors(
                containerColor = appCardContainerColor()
            ),
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp)
        ) {
            Column(content = content)
        }
    }
}

/** 设置项：彩色圆角图标容器 + 标题/副标题 + 尾部控件 */
@Composable
internal fun SettingsItem(
    icon: ImageVector,
    iconContainerColor: Color,
    iconTint: Color,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: @Composable (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onClick != null && enabled) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(AppShapes.Medium)
                .background(iconContainerColor),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

/** 卡片内设置项之间的缩进分隔线 */
@Composable
internal fun SettingsDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 72.dp, end = 16.dp),
        thickness = 0.8.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    )
}

/** 深色模式选择底部弹窗 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DarkModeSheet(
    current: DarkMode,
    onDismiss: () -> Unit,
    onSelect: (DarkMode) -> Unit
) {
    val sheetState = rememberModalBottomSheetState()
    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Text(
            text = stringResource(R.string.profile_dark_mode),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp)
        )
        DarkMode.entries.forEach { mode ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(mode) }
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = current == mode,
                    onClick = { onSelect(mode) }
                )
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        text = darkModeLabel(mode),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = darkModeDesc(mode),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** 桌面图标风格选择底部弹窗（带渐变底板与 123 缩略预览） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LauncherIconSheet(
    current: LauncherIconStyle,
    onDismiss: () -> Unit,
    onSelect: (LauncherIconStyle) -> Unit
) {
    val sheetState = rememberModalBottomSheetState()
    val haptics = rememberAppHaptics()
    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Text(
            text = stringResource(R.string.profile_launcher_icon),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 4.dp)
        )
        Text(
            text = stringResource(R.string.profile_launcher_icon_sheet_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp)
        )
        LauncherIconStyle.entries.forEach { style ->
            val selected = current == style
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        haptics.tick()
                        onSelect(style)
                    }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = selected,
                    onClick = {
                        haptics.tick()
                        onSelect(style)
                    }
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(
                            Brush.linearGradient(
                                colors = listOf(style.bgStartColor, style.bgEndColor)
                            )
                        )
                        .border(
                            width = 0.8.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                            shape = RoundedCornerShape(11.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_launcher_foreground),
                        contentDescription = null,
                        modifier = Modifier
                            .size(44.dp)
                            .graphicsLayer {
                                scaleX = 1.45f
                                scaleY = 1.45f
                            }
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(style.labelRes),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(style.descRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
internal fun darkModeLabel(mode: DarkMode): String = when (mode) {
    DarkMode.SYSTEM -> stringResource(R.string.profile_dark_mode_system)
    DarkMode.LIGHT -> stringResource(R.string.profile_dark_mode_light)
    DarkMode.DARK -> stringResource(R.string.profile_dark_mode_dark)
}

@Composable
internal fun darkModeDesc(mode: DarkMode): String = when (mode) {
    DarkMode.SYSTEM -> stringResource(R.string.profile_dark_mode_system_desc)
    DarkMode.LIGHT -> stringResource(R.string.profile_dark_mode_light_desc)
    DarkMode.DARK -> stringResource(R.string.profile_dark_mode_dark_desc)
}

@Composable
internal fun appLockTimeoutLabel(timeout: AppLockTimeout): String = when (timeout) {
    AppLockTimeout.IMMEDIATE -> stringResource(R.string.app_lock_timeout_immediate)
    AppLockTimeout.THIRTY_SECONDS -> stringResource(R.string.app_lock_timeout_30s)
    AppLockTimeout.ONE_MINUTE -> stringResource(R.string.app_lock_timeout_1m)
    AppLockTimeout.FIVE_MINUTES -> stringResource(R.string.app_lock_timeout_5m)
}

/** 应用锁离开后重新验证的时长选择 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppLockTimeoutSheet(
    current: AppLockTimeout,
    onDismiss: () -> Unit,
    onSelect: (AppLockTimeout) -> Unit
) {
    val sheetState = rememberModalBottomSheetState()
    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Text(
            text = stringResource(R.string.profile_app_lock_relock),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp)
        )
        AppLockTimeout.entries.forEach { timeout ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(timeout) }
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = current == timeout,
                    onClick = { onSelect(timeout) }
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = appLockTimeoutLabel(timeout),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
internal fun seekGestureSensitivityLabel(sensitivity: SeekGestureSensitivity): String = when (sensitivity) {
    SeekGestureSensitivity.FINE -> stringResource(R.string.profile_seek_sensitivity_fine)
    SeekGestureSensitivity.STANDARD -> stringResource(R.string.profile_seek_sensitivity_standard)
    SeekGestureSensitivity.FAST -> stringResource(R.string.profile_seek_sensitivity_fast)
}

@Composable
internal fun seekGestureSensitivityDesc(sensitivity: SeekGestureSensitivity): String = when (sensitivity) {
    SeekGestureSensitivity.FINE -> stringResource(R.string.profile_seek_sensitivity_fine_desc)
    SeekGestureSensitivity.STANDARD -> stringResource(R.string.profile_seek_sensitivity_standard_desc)
    SeekGestureSensitivity.FAST -> stringResource(R.string.profile_seek_sensitivity_fast_desc)
}

/** 播放器横向滑动手势灵敏度选择底部弹窗 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SeekSensitivitySheet(
    current: SeekGestureSensitivity,
    onDismiss: () -> Unit,
    onSelect: (SeekGestureSensitivity) -> Unit
) {
    val sheetState = rememberModalBottomSheetState()
    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Text(
            text = stringResource(R.string.profile_seek_sensitivity),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp)
        )
        SeekGestureSensitivity.entries.forEach { sensitivity ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(sensitivity) }
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = current == sensitivity,
                    onClick = { onSelect(sensitivity) }
                )
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        text = seekGestureSensitivityLabel(sensitivity),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = seekGestureSensitivityDesc(sensitivity),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** 视频缓冲大小设置底部弹窗：配置 Wi-Fi / 数据流量向前预缓冲与内存回退缓冲 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VideoBufferSizeSheet(
    wifiBufferSize: VideoBufferSize,
    cellularBufferSize: VideoBufferSize,
    backBufferSize: VideoBackBufferSize,
    onWifiBufferSizeChange: (VideoBufferSize) -> Unit,
    onCellularBufferSizeChange: (VideoBufferSize) -> Unit,
    onBackBufferSizeChange: (VideoBackBufferSize) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = stringResource(R.string.profile_buffer_size),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.profile_buffer_size_sheet_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(18.dp))
            BufferNetworkSection(
                icon = AppIcons.Wifi,
                title = stringResource(R.string.profile_buffer_network_wifi),
                selected = wifiBufferSize,
                onSelect = onWifiBufferSizeChange
            )
            Spacer(Modifier.height(16.dp))
            HorizontalDivider(
                thickness = 0.8.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            )
            Spacer(Modifier.height(16.dp))
            BufferNetworkSection(
                icon = AppIcons.SignalCellularAlt,
                title = stringResource(R.string.profile_buffer_network_cellular),
                selected = cellularBufferSize,
                onSelect = onCellularBufferSizeChange
            )
            Spacer(Modifier.height(16.dp))
            HorizontalDivider(
                thickness = 0.8.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            )
            Spacer(Modifier.height(16.dp))
            BackBufferSection(
                selected = backBufferSize,
                onSelect = onBackBufferSizeChange
            )
        }
    }
}

@Composable
private fun BackBufferSection(
    selected: VideoBackBufferSize,
    onSelect: (VideoBackBufferSize) -> Unit
) {
    BufferTierSection(
        icon = AppIcons.Replay,
        title = stringResource(R.string.profile_back_buffer_title),
        options = VideoBackBufferSize.entries,
        selected = selected,
        labelOf = { videoBackBufferSizeLabel(it) },
        tierOf = { videoBackBufferSizeTierLabel(it) },
        descOf = { videoBackBufferSizeDesc(it) },
        onSelect = onSelect
    )
}

@Composable
private fun BufferNetworkSection(
    icon: ImageVector,
    title: String,
    selected: VideoBufferSize,
    onSelect: (VideoBufferSize) -> Unit
) {
    BufferTierSection(
        icon = icon,
        title = title,
        options = VideoBufferSize.entries,
        selected = selected,
        labelOf = { videoBufferSizeLabel(it) },
        tierOf = { videoBufferSizeTierLabel(it) },
        descOf = { videoBufferSizeDesc(it) },
        onSelect = onSelect
    )
}

@Composable
private fun <T> BufferTierSection(
    icon: ImageVector,
    title: String,
    options: List<T>,
    selected: T,
    labelOf: @Composable (T) -> String,
    tierOf: @Composable (T) -> String,
    descOf: @Composable (T) -> String,
    onSelect: (T) -> Unit
) {
    val haptics = rememberAppHaptics()
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${labelOf(selected)} · ${tierOf(selected)}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
        }
        Spacer(Modifier.height(10.dp))
        val rows = options.chunked(if (options.size <= 4) 4 else 3)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEach { rowOptions ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowOptions.forEach { option ->
                        val isSelected = option == selected
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(AppShapes.Medium)
                                .background(
                                    if (isSelected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                )
                                .then(
                                    if (isSelected) {
                                        Modifier.border(
                                            width = 1.dp,
                                            color = MaterialTheme.colorScheme.primary,
                                            shape = AppShapes.Medium
                                        )
                                    } else {
                                        Modifier
                                    }
                                )
                                .clickable {
                                    haptics.tick()
                                    onSelect(option)
                                }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = labelOf(option),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = tierOf(option),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = descOf(selected),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 播放器底栏控制按钮显示设置弹窗 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerButtonsSheet(
    showSpeedButton: Boolean,
    showEpisodeButton: Boolean,
    showTrackButton: Boolean,
    onShowSpeedButtonChange: (Boolean) -> Unit,
    onShowEpisodeButtonChange: (Boolean) -> Unit,
    onShowTrackButtonChange: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = stringResource(R.string.profile_player_buttons),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.profile_player_buttons_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(14.dp))
            PlayerButtonToggleRow(
                title = stringResource(R.string.player_button_speed),
                desc = stringResource(R.string.player_button_speed_desc),
                checked = showSpeedButton,
                onCheckedChange = onShowSpeedButtonChange
            )
            HorizontalDivider(
                thickness = 0.8.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
            PlayerButtonToggleRow(
                title = stringResource(R.string.player_button_episode),
                desc = stringResource(R.string.player_button_episode_desc),
                checked = showEpisodeButton,
                onCheckedChange = onShowEpisodeButtonChange
            )
            HorizontalDivider(
                thickness = 0.8.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
            PlayerButtonToggleRow(
                title = stringResource(R.string.player_button_track),
                desc = stringResource(R.string.player_button_track_desc),
                checked = showTrackButton,
                onCheckedChange = onShowTrackButtonChange
            )
        }
    }
}

@Composable
private fun PlayerButtonToggleRow(
    title: String,
    desc: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    val haptics = rememberAppHaptics()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled) {
                haptics.tick()
                onCheckedChange(!checked)
            }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = {
                haptics.tick()
                onCheckedChange(it)
            }
        )
    }
}

/** 播放器倍速菜单自定义选项弹窗 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SpeedOptionsSheet(
    selectedSpeeds: List<Float>,
    onSpeedsChange: (List<Float>) -> Unit,
    onDismiss: () -> Unit
) {
    val haptics = rememberAppHaptics()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.profile_speed_options),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
                if (selectedSpeeds != DEFAULT_PLAYBACK_SPEEDS) {
                    TextButton(
                        onClick = {
                            haptics.tick()
                            onSpeedsChange(DEFAULT_PLAYBACK_SPEEDS)
                        }
                    ) {
                        Text(stringResource(R.string.player_settings_reset_default))
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.profile_speed_options_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
            AVAILABLE_PLAYBACK_SPEEDS.chunked(3).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    row.forEach { speed ->
                        val isSelected = selectedSpeeds.any {
                            kotlin.math.abs(it - speed) < 0.001f
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(AppShapes.Medium)
                                .background(
                                    if (isSelected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                )
                                .then(
                                    if (isSelected) {
                                        Modifier.border(
                                            width = 1.dp,
                                            color = MaterialTheme.colorScheme.primary,
                                            shape = AppShapes.Medium
                                        )
                                    } else {
                                        Modifier
                                    }
                                )
                                .clickable {
                                    haptics.tick()
                                    onSpeedsChange(
                                        togglePlaybackSpeedOption(selectedSpeeds, speed)
                                    )
                                }
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${formatPlaybackSpeed(speed)}x",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

internal fun formatAvatarBorderDpLabel(borderDp: Float, noneLabel: String): String = when {
    borderDp <= 0f -> noneLabel
    borderDp % 1f == 0f -> "${borderDp.toInt()}dp"
    else -> "${borderDp}dp"
}

/** 进度条女优头像圆点设置弹窗：支持开关、1dp 步进大小调节（16–42dp）、外框白边粗细、拖动放大开关与可交互暗色播放器实时预览 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProgressBarAvatarSheet(
    enabled: Boolean,
    avatarSizeDp: Int,
    dragZoomEnabled: Boolean,
    avatarBorderDp: Float,
    onEnabledChange: (Boolean) -> Unit,
    onAvatarSizeDpChange: (Int) -> Unit,
    onDragZoomEnabledChange: (Boolean) -> Unit,
    onAvatarBorderDpChange: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    val haptics = rememberAppHaptics()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var localSizeDp by remember(avatarSizeDp) { mutableIntStateOf(avatarSizeDp) }
    LaunchedEffect(avatarSizeDp) {
        localSizeDp = avatarSizeDp
    }
    var previewPosMs by remember { mutableLongStateOf(1_134_000L) }
    val previewDurationMs = 2_700_000L
    val previewProgressState = remember {
        PlaybackProgressState(
            initialPositionMs = previewPosMs,
            initialDurationMs = previewDurationMs,
            initialBufferedPositionMs = 1_512_000L
        )
    }.apply {
        positionMs = previewPosMs
    }
    val previewCachedSlots = remember {
        List(24) { index ->
            if (index <= 13 || index in 17..20) SegmentCacheState.AUTO_CACHED
            else SegmentCacheState.UNCACHED
        }
    }
    val portraitSizeDp = resolvePortraitAvatarSizeDp(localSizeDp)
    val isDefault = enabled &&
        localSizeDp == DEFAULT_PROGRESS_BAR_ACTRESS_AVATAR_DP &&
        dragZoomEnabled &&
        kotlin.math.abs(avatarBorderDp - DEFAULT_PROGRESS_BAR_AVATAR_BORDER_DP) < 0.01f

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.profile_progress_avatar_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (!isDefault) {
                    TextButton(
                        onClick = {
                            haptics.tick()
                            localSizeDp = DEFAULT_PROGRESS_BAR_ACTRESS_AVATAR_DP
                            onEnabledChange(true)
                            onAvatarSizeDpChange(DEFAULT_PROGRESS_BAR_ACTRESS_AVATAR_DP)
                            onDragZoomEnabledChange(true)
                            onAvatarBorderDpChange(DEFAULT_PROGRESS_BAR_AVATAR_BORDER_DP)
                        }
                    ) {
                        Text(stringResource(R.string.player_settings_reset_default))
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.profile_progress_avatar_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(14.dp))

            // 模拟暗色全屏播放器底部条：可直接在弹窗里拖动圆点预览实际尺寸、白边与放大效果
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AppShapes.Large)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF231B1F), Color(0xFF141113))
                        )
                    )
                    .border(
                        width = 1.dp,
                        color = Color.White.copy(alpha = 0.12f),
                        shape = AppShapes.Large
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Text(
                    text = stringResource(R.string.profile_progress_avatar_preview_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.72f)
                )
                Spacer(Modifier.height(42.dp))
                PlayerProgressSlider(
                    progressState = previewProgressState,
                    onSeek = { targetMs -> previewPosMs = targetMs },
                    cachedSlots = previewCachedSlots,
                    useActressAvatar = enabled,
                    avatarSizeDp = localSizeDp,
                    avatarDragZoomEnabled = dragZoomEnabled,
                    avatarBorderWidthDp = avatarBorderDp,
                    previewAvatarContent = { modifier ->
                        Box(
                            modifier = modifier.background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        Color(0xFFFF8DAA),
                                        Color(0xFFD84374)
                                    )
                                )
                            ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = AppIcons.Person,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.fillMaxSize(0.76f)
                            )
                        }
                    }
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    PlaybackTimeText(progressState = previewProgressState)
                    Text(
                        text = if (enabled) {
                            stringResource(
                                R.string.profile_progress_avatar_preview_sizes,
                                localSizeDp,
                                portraitSizeDp
                            )
                        } else {
                            "14 dp"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.78f),
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            PlayerButtonToggleRow(
                title = stringResource(R.string.profile_progress_avatar_toggle),
                desc = stringResource(R.string.profile_progress_avatar_desc),
                checked = enabled,
                onCheckedChange = onEnabledChange
            )
            HorizontalDivider(
                thickness = 0.8.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (enabled) 1f else 0.45f)
                    .padding(top = 12.dp, bottom = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.profile_progress_avatar_size),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(
                            R.string.profile_progress_avatar_size_value,
                            localSizeDp
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Slider(
                    value = localSizeDp.toFloat(),
                    onValueChange = { value ->
                        val next = kotlin.math.round(value).toInt()
                        if (next != localSizeDp) {
                            haptics.tick()
                            localSizeDp = next
                        }
                    },
                    onValueChangeFinished = {
                        onAvatarSizeDpChange(localSizeDp)
                    },
                    enabled = enabled,
                    valueRange = MIN_PROGRESS_BAR_ACTRESS_AVATAR_DP.toFloat()..
                        MAX_PROGRESS_BAR_ACTRESS_AVATAR_DP.toFloat(),
                    steps = (MAX_PROGRESS_BAR_ACTRESS_AVATAR_DP -
                        MIN_PROGRESS_BAR_ACTRESS_AVATAR_DP) - 1
                )
                Text(
                    text = stringResource(
                        R.string.profile_progress_avatar_size_ratio_note,
                        portraitSizeDp
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            HorizontalDivider(
                thickness = 0.8.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
            val noneLabel = stringResource(R.string.profile_progress_avatar_border_none)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (enabled) 1f else 0.45f)
                    .padding(vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.profile_progress_avatar_border),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = formatAvatarBorderDpLabel(avatarBorderDp, noneLabel),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PROGRESS_BAR_AVATAR_BORDER_OPTIONS_DP.forEach { option ->
                        val isSelected = kotlin.math.abs(option - avatarBorderDp) < 0.01f
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(AppShapes.Medium)
                                .background(
                                    if (isSelected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                )
                                .then(
                                    if (isSelected) {
                                        Modifier.border(
                                            width = 1.dp,
                                            color = MaterialTheme.colorScheme.primary,
                                            shape = AppShapes.Medium
                                        )
                                    } else {
                                        Modifier
                                    }
                                )
                                .clickable(enabled = enabled) {
                                    haptics.tick()
                                    onAvatarBorderDpChange(option)
                                }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = formatAvatarBorderDpLabel(option, noneLabel),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
            HorizontalDivider(
                thickness = 0.8.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
            PlayerButtonToggleRow(
                title = stringResource(R.string.profile_progress_avatar_drag_zoom),
                desc = stringResource(R.string.profile_progress_avatar_drag_zoom_desc),
                checked = dragZoomEnabled,
                onCheckedChange = onDragZoomEnabledChange,
                enabled = enabled
            )
        }
    }
}

