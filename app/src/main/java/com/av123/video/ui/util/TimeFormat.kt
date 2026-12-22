package com.av123.video.ui.util

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import com.av123.video.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 今天 / 昨天显示「今天 HH:mm」/「昨天 HH:mm」，更早显示 `MM-dd HH:mm`（历史页与诊断页共用） */
@Composable
fun formatRelativeDayTimestamp(
    ms: Long,
    today: LocalDate = LocalDate.now()
): String {
    val locale = LocalLocale.current.platformLocale
    val clockFormat = DateTimeFormatter.ofPattern("HH:mm", locale)
    val earlierDateTimeFormat = DateTimeFormatter.ofPattern("MM-dd HH:mm", locale)
    val instant = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    val date = instant.toLocalDate()
    val clock = instant.format(clockFormat)
    return when {
        date >= today -> stringResource(R.string.history_time_today, clock)
        date == today.minusDays(1) -> stringResource(R.string.history_time_yesterday, clock)
        else -> instant.format(earlierDateTimeFormat)
    }
}

/** 相对时间：刚刚 / x分钟前 / x小时前 / x天前 */
fun relativeTime(timestamp: Long): String {
    val diff = System.currentTimeMillis() - timestamp
    if (diff < 0) return "刚刚"
    val minutes = diff / 60_000L
    return when {
        minutes < 1L -> "刚刚"
        minutes < 60L -> "${minutes}分钟前"
        minutes < 24L * 60 -> "${minutes / 60L}小时前"
        else -> "${minutes / (24L * 60)}天前"
    }
}

/**
 * 观看墙钟时长（ms）口语化格式化：0 显示"0分钟"；
 * 不足 1 分钟四舍五入到 1 分钟；满 1 小时为"x小时y分钟"（余 0 分钟省略分钟部分）。
 * 与统计页"今日观看/近 7 天"等中文统计语境配套，故直接返回中文。
 */
fun formatWatchDurationMs(ms: Long): String {
    if (ms <= 0L) return "0分钟"
    val minutes = (ms + 30_000L) / 60_000L
    return when {
        minutes < 1L -> "1分钟"
        minutes < 60L -> "${minutes}分钟"
        else -> {
            val hours = minutes / 60L
            val remain = minutes % 60L
            if (remain == 0L) "${hours}小时" else "${hours}小时${remain}分钟"
        }
    }
}

/** 毫秒时长格式化为 m:ss 或 h:mm:ss */
fun formatDuration(positionMs: Long): String {
    if (positionMs <= 0L) return "00:00"
    val totalSeconds = positionMs / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
    }
}
