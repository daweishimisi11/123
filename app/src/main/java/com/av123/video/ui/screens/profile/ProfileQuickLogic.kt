package com.av123.video.ui.screens.profile

import com.av123.video.data.playback.OfflineDownloadStatus

/** 「离线下载」快捷入口状态角标类型：无进行中/失败任务时不展示 */
enum class DownloadsBadgeKind {
    NONE,
    IN_PROGRESS,
    FAILED
}

data class DownloadsBadge(
    val kind: DownloadsBadgeKind,
    val count: Int = 0
) {
    val isVisible: Boolean
        get() = kind != DownloadsBadgeKind.NONE && count > 0
}

/**
 * 克制地下发状态提示：
 * - 有 DOWNLOADING 任务时优先展示进行中数量（IN_PROGRESS）；
 * - 无下载中但存在 FAILED 时展示失败数量（FAILED）；
 * - 仅 PAUSED / COMPLETED / CANCELLED 或无任务时返回 NONE，不露出角标。
 */
fun resolveDownloadsBadge(statuses: Collection<OfflineDownloadStatus>): DownloadsBadge {
    val downloading = statuses.count { it == OfflineDownloadStatus.DOWNLOADING }
    if (downloading > 0) return DownloadsBadge(DownloadsBadgeKind.IN_PROGRESS, downloading)
    val failed = statuses.count { it == OfflineDownloadStatus.FAILED }
    if (failed > 0) return DownloadsBadge(DownloadsBadgeKind.FAILED, failed)
    return DownloadsBadge(DownloadsBadgeKind.NONE, 0)
}

/** 角标数字格式化：超过上限显示「上限+」，非正数返回空串 */
fun formatQuickBadgeCount(count: Int, maxCount: Int = 99): String = when {
    count <= 0 -> ""
    count > maxCount -> "$maxCount+"
    else -> count.toString()
}
