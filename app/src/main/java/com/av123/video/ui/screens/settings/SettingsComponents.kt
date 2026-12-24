package com.av123.video.ui.screens.settings

import com.av123.video.ui.icons.AppIcons

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.prefs.AppLockTimeout
import com.av123.video.data.prefs.DarkMode
import com.av123.video.data.prefs.SeekGestureSensitivity
import com.av123.video.ui.theme.AppShapes
import com.av123.video.ui.theme.appCardContainerColor
import com.av123.video.ui.util.rememberAppHaptics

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

/**
 * 设置开关统一带一次轻反馈：开关属于会改变行为的操作。
 *
 * [forceFeedback] 只给「触感反馈」开关自身用：关闭的那一刻仍要给出一次确认，
 * 开启的那一刻设置还没生效也要有反馈。其余开关必须走 `tick()` 尊重全局开关，
 * 否则用户关掉触感后，改任何设置都还在震。
 */
@Composable
internal fun HapticSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    enabled: Boolean = true,
    forceFeedback: Boolean = false
) {
    val haptics = rememberAppHaptics()
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange?.let { callback ->
            { value ->
                if (forceFeedback) haptics.tickForced() else haptics.tick()
                callback(value)
            }
        },
        enabled = enabled
    )
}

@Composable
internal fun PlayerButtonToggleRow(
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

internal fun formatAvatarBorderDpLabel(borderDp: Float, noneLabel: String): String = when {
    borderDp <= 0f -> noneLabel
    borderDp % 1f == 0f -> "${borderDp.toInt()}dp"
    else -> "${borderDp}dp"
}

internal fun maskTpdbToken(token: String): String {
    val trimmed = token.trim()
    if (trimmed.isBlank()) return ""
    if (trimmed.length <= 8) return "•".repeat(trimmed.length)
    return "${trimmed.take(4)}••••${trimmed.takeLast(4)}"
}
