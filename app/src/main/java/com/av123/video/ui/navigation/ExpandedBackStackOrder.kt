package com.av123.video.ui.navigation

internal enum class ExpandedPane {
    LIST,
    DETAIL
}

internal data class PaneBackEntry(
    val pane: ExpandedPane,
    val entryId: String
)

/**
 * 同步双栏模式下左右两个独立 NavHost 的返回顺序：
 * - [activeEntryId] 为 null 时表示该栏已回到顶层或空态，清空该栏在联合顺序中的全部记录；
 * - 若 [activeEntryId] 已存在于记录中，说明该栏刚执行过返回，移除其后方同栏旧条目；
 * - 否则说明该栏刚压入新页面，追加到联合顺序末尾，使系统返回键始终按“从哪进来回哪里”逐层弹出。
 */
internal fun syncExpandedPaneEntry(
    currentOrder: List<PaneBackEntry>,
    pane: ExpandedPane,
    activeEntryId: String?
): List<PaneBackEntry> {
    if (activeEntryId == null) {
        return currentOrder.filterNot { it.pane == pane }
    }
    val existingIndex = currentOrder.indexOfFirst {
        it.pane == pane && it.entryId == activeEntryId
    }
    if (existingIndex >= 0) {
        return currentOrder.filterIndexed { index, entry ->
            entry.pane != pane || index <= existingIndex
        }
    }
    return currentOrder + PaneBackEntry(pane, activeEntryId)
}

/**
 * 判断右栏某条详情是否直接位于空态占位之上：
 * 只有紧挨着 [Routes.PANE_EMPTY] 的首层详情才显示“关闭(X)”，从其上再下钻或切版本的详情显示“返回(<-)”。
 */
internal fun shouldShowPaneCloseButton(previousRoute: String?): Boolean =
    previousRoute == Routes.PANE_EMPTY
