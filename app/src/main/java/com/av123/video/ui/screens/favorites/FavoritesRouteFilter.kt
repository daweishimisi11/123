package com.av123.video.ui.screens.favorites

internal const val FAVORITES_ROUTE_FILTER_ALL = "all"
internal const val FAVORITES_ROUTE_FILTER_UNGROUPED = "ungrouped"
internal const val FAVORITES_ROUTE_FILTER_GROUP = "group"

/** 将收藏筛选条件编码为路由 query 参数值（null 表示文件夹总览，编码为空串） */
internal fun encodeFavoritesRouteFilter(filter: FavoritesFilter?): String = when (filter) {
    null -> ""
    FavoritesFilter.All -> FAVORITES_ROUTE_FILTER_ALL
    FavoritesFilter.Ungrouped -> FAVORITES_ROUTE_FILTER_UNGROUPED
    is FavoritesFilter.Group -> FAVORITES_ROUTE_FILTER_GROUP
}

/** 将收藏筛选条件中的 groupId 编码为路由参数（非指定收藏夹时返回空串） */
internal fun encodeFavoritesRouteGroupId(filter: FavoritesFilter?): String =
    (filter as? FavoritesFilter.Group)
        ?.groupId
        ?.takeIf { it > 0L }
        ?.toString()
        .orEmpty()

/**
 * 解析 Routes.FAVORITES 的 filter / groupId 参数：
 * - 空 filter：仅当 groupId 为正数时直达指定收藏夹，否则返回 null（进入总览）；
 * - all / ungrouped：对应全部收藏 / 未分组内容页；
 * - group：需搭配正数 groupId，非法或缺失 groupId 时安全回退 null；
 * - 未知 filter 值：回退 null，避免异常深链参数导致崩溃。
 */
internal fun parseFavoritesRouteFilter(filter: String?, groupId: Long?): FavoritesFilter? =
    when (filter?.trim()?.lowercase()) {
        null, "" -> groupId?.takeIf { it > 0L }?.let { FavoritesFilter.Group(it) }
        FAVORITES_ROUTE_FILTER_ALL -> FavoritesFilter.All
        FAVORITES_ROUTE_FILTER_UNGROUPED -> FavoritesFilter.Ungrouped
        FAVORITES_ROUTE_FILTER_GROUP ->
            groupId?.takeIf { it > 0L }?.let { FavoritesFilter.Group(it) }
        else -> null
    }

/** 由路由参数推导收藏页初始内部位置（有合法筛选直达内容页，否则进入总览） */
internal fun initialFavoritesDestination(
    filter: String?,
    groupId: Long?
): FavoritesDestination =
    parseFavoritesRouteFilter(filter, groupId)
        ?.let { FavoritesDestination.Content(it) }
        ?: FavoritesDestination.Overview
