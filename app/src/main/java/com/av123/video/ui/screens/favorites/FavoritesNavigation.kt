package com.av123.video.ui.screens.favorites

internal const val FAVORITES_FILTER_ARG_ALL = "all"
internal const val FAVORITES_FILTER_ARG_UNGROUPED = "ungrouped"
internal const val FAVORITES_FILTER_ARG_GROUP = "group"

/**
 * 解析收藏页路由可选参数为初始筛选范围：
 * - 无参数或无法识别：返回 null，进入收藏夹总览；
 * - `filter=all`：直接进入全部收藏内容页；
 * - `filter=ungrouped`：进入未分组内容页；
 * - `filter=group&groupId=<id>`：直达指定收藏夹内容页。
 */
internal fun resolveFavoritesFilterFromRoute(
    filter: String?,
    groupId: Long?
): FavoritesFilter? = when (filter?.trim()?.lowercase()) {
    FAVORITES_FILTER_ARG_ALL -> FavoritesFilter.All
    FAVORITES_FILTER_ARG_UNGROUPED -> FavoritesFilter.Ungrouped
    FAVORITES_FILTER_ARG_GROUP -> groupId
        ?.takeIf { it > 0L }
        ?.let { FavoritesFilter.Group(it) }
    else -> null
}
