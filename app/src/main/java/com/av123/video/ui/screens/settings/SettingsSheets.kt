package com.av123.video.ui.screens.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.prefs.AppLockTimeout
import com.av123.video.data.prefs.DarkMode
import com.av123.video.data.prefs.SeekGestureSensitivity
import com.av123.video.ui.components.AppModalBottomSheet
import com.av123.video.ui.util.LauncherIconStyle
import com.av123.video.ui.util.rememberAppHaptics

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
