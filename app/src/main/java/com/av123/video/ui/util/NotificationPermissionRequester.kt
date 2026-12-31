package com.av123.video.ui.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

private const val NOTIFICATION_PERMISSION_PREFS = "notification_permission_prefs"
private const val KEY_DOWNLOAD_PERMISSION_PROMPTED = "download_notification_prompted"

/**
 * 首次发起或继续下载时请求一次 `POST_NOTIFICATIONS` 权限（minSdk 33+）：
 * - 已授权或曾经弹过一次时不再打扰；
 * - 即使用户拒绝，前台服务 `startForeground()` 仍会正常保活后台下载。
 */
@Composable
fun rememberDownloadNotificationPermissionRequester(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { /* 无论是否授权，后台下载保活都照常工作 */ }
    )
    return remember(context, launcher) {
        {
            if (ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                val prefs = context.applicationContext.getSharedPreferences(
                    NOTIFICATION_PERMISSION_PREFS,
                    Context.MODE_PRIVATE
                )
                if (!prefs.getBoolean(KEY_DOWNLOAD_PERMISSION_PROMPTED, false)) {
                    prefs.edit().putBoolean(KEY_DOWNLOAD_PERMISSION_PROMPTED, true).apply()
                    launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }
}
