package com.av123.video.ui.screens.favorites

import com.av123.video.data.model.FavoriteRecord
import com.av123.video.ui.screens.detail.detailCodeFromInfoRows
import java.text.Collator
import java.util.Locale

/** 收藏内容排序：最近收藏（默认，与原顺序一致）/ 标题 */
enum class FavoritesSort { RECENT, TITLE }

private val chinaCollator = object : ThreadLocal<Collator>() {
    override fun initialValue(): Collator = Collator.getInstance(Locale.CHINA)
}

/**
 * 排序纯函数，便于单测。
 * 标题用中文 Collator（拼音序），避免按 Unicode 码点把「阿」排在「白」后面。
 * [recentTimestampOf] 用于区分「全部/未分组（按收藏时间 favoritedAt）」与「收藏夹内（按加入时间 addedAt）」。
 */
fun sortFavorites(
    records: List<FavoriteRecord>,
    sort: FavoritesSort,
    recentTimestampOf: (FavoriteRecord) -> Long = { it.favoritedAt }
): List<FavoriteRecord> =
    when (sort) {
        FavoritesSort.RECENT -> records.sortedByDescending { recentTimestampOf(it) }
        FavoritesSort.TITLE -> {
            val collator = chinaCollator.get() ?: Collator.getInstance(Locale.CHINA)
            records.sortedWith { a, b -> collator.compare(a.video.title, b.video.title) }
        }
    }

/** 当前范围内的本地搜索：按标题、番号 code 或信息行代码包含匹配，空查询原样返回 */
fun searchFavorites(records: List<FavoriteRecord>, query: String): List<FavoriteRecord> {
    val keyword = query.trim()
    if (keyword.isEmpty()) return records
    return records.filter { record ->
        val video = record.video
        video.title.contains(keyword, ignoreCase = true) ||
            video.code.contains(keyword, ignoreCase = true) ||
            video.detailCodeFromInfoRows().contains(keyword, ignoreCase = true)
    }
}
