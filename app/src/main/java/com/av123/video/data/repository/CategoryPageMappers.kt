package com.av123.video.data.repository

import com.av123.video.data.model.CategoryPage

internal fun buildSiteChannelProjection(
    siteId: String,
    all: Map<String, CategoryPageState>
): Map<String, CategoryPageState> {
    val prefix = "$siteId|"
    val result = linkedMapOf<String, CategoryPageState>()
    all.forEach { (k, v) ->
        if (k.startsWith(prefix)) {
            result[k.removePrefix(prefix)] = v
        }
    }
    return result
}

internal fun CategoryPageState.toCategoryPageSnapshot(siteId: String): CategoryPage = CategoryPage(
    videos = videos,
    pagination = pagination,
    totalCount = totalCount,
    totalCountText = totalCountText,
    entries = entries,
    isIndex = isIndex,
    filters = filters,
    searchField = searchField,
    actressProfile = actressProfile,
    siteId = siteId
)

internal fun CachedListPage.toState(cachedAt: Long): CategoryPageState = CategoryPageState(
    videos = page.videos,
    entries = page.entries,
    pagination = page.pagination,
    totalCount = page.totalCount,
    totalCountText = page.totalCountText,
    isIndex = page.isIndex,
    filters = page.filters,
    searchField = page.searchField,
    actressProfile = page.actressProfile,
    page = 1,
    isLoading = false,
    diskCachedAt = cachedAt
)
