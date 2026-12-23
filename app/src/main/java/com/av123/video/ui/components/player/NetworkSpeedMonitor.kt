package com.av123.video.ui.components.player

import android.net.TrafficStats
import android.os.Process
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import java.util.Locale

private const val SPEED_SAMPLE_INTERVAL_MS = 1_000L
private const val BYTES_PER_KB = 1_024L
private const val BYTES_PER_MB = 1_024L * 1_024L
private const val BYTES_PER_GB = 1_024L * 1_024L * 1_024L

/** 根据前后两次采样字节数与耗时计算每秒字节数；不支持或计数回退时返回 null。 */
internal fun computeBytesPerSecond(
    prevBytes: Long,
    currBytes: Long,
    elapsedMs: Long
): Long? {
    if (prevBytes < 0L || currBytes < 0L || elapsedMs <= 0L || currBytes < prevBytes) {
        return null
    }
    return ((currBytes - prevBytes) * 1_000L) / elapsedMs
}

/** 格式化下行网速文本（固定紧凑单位，配合等宽数字使用）。 */
internal fun formatNetworkSpeed(bytesPerSec: Long): String {
    val safeBytes = bytesPerSec.coerceAtLeast(0L)
    return when {
        safeBytes < BYTES_PER_KB -> "0 KB/s"
        safeBytes < BYTES_PER_MB -> "${safeBytes / BYTES_PER_KB} KB/s"
        safeBytes < BYTES_PER_GB ->
            String.format(Locale.US, "%.1f MB/s", safeBytes.toDouble() / BYTES_PER_MB)
        else ->
            String.format(Locale.US, "%.1f GB/s", safeBytes.toDouble() / BYTES_PER_GB)
    }
}

/**
 * 采样当前应用 UID 的实时下行网速（方案 A：[TrafficStats.getUidRxBytes]）。
 * - 仅在 [enabled] 为 true 时启动 1s 周期采样协程，关闭或离开组合自动停止；
 * - 若设备返回 [TrafficStats.UNSUPPORTED]，返回 null 并退出采样。
 */
@Composable
internal fun rememberNetworkSpeedText(enabled: Boolean): String? {
    var speedText by remember(enabled) { mutableStateOf<String?>(null) }

    LaunchedEffect(enabled) {
        if (!enabled) {
            speedText = null
            return@LaunchedEffect
        }
        val uid = Process.myUid()
        var prevBytes = TrafficStats.getUidRxBytes(uid)
        if (prevBytes == TrafficStats.UNSUPPORTED.toLong() || prevBytes < 0L) {
            speedText = null
            return@LaunchedEffect
        }
        var prevTimeMs = SystemClock.elapsedRealtime()
        speedText = formatNetworkSpeed(0L)

        while (true) {
            delay(SPEED_SAMPLE_INTERVAL_MS)
            val currBytes = TrafficStats.getUidRxBytes(uid)
            val currTimeMs = SystemClock.elapsedRealtime()
            if (currBytes == TrafficStats.UNSUPPORTED.toLong() || currBytes < 0L) {
                speedText = null
                return@LaunchedEffect
            }
            val bps = computeBytesPerSecond(prevBytes, currBytes, currTimeMs - prevTimeMs)
            if (bps != null) {
                speedText = formatNetworkSpeed(bps)
            }
            prevBytes = currBytes
            prevTimeMs = currTimeMs
        }
    }

    return speedText
}
