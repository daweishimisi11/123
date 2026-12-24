package com.av123.video.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.av123.video.R
import com.av123.video.data.prefs.AppLockTimeout
import com.av123.video.ui.components.AppModalBottomSheet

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
