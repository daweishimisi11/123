package com.av123.video.data.source

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.model.VideoInfoRow
import java.util.Locale

/** 详情页信息行统一两字表头 */
internal const val DETAIL_LABEL_DATE = "日期"
internal const val DETAIL_LABEL_STUDIO = "片商"
internal const val DETAIL_LABEL_CATEGORY = "类别"
internal const val DETAIL_LABEL_TAG = "标签"

private val RESTORED_ENGINE_LABELS = setOf("修复引擎", "restored with")
private val CATEGORY_VALUE_SPLIT_REGEX = Regex("""[,，、]""")

/**
 * 把各站点/语种/旧缓存中的详情表头统一为两字中文表头。
 * 仅做已知表头映射，未知表头去除末尾冒号后原样保留。
 * LTX 站点的 `Tag` / `标签` 语义等同于 123 与 Guru 的 `类别`，按站点统一映射为「类别」。
 */
internal fun normalizeDetailInfoRowLabel(
    rawLabel: String,
    siteId: String = DEFAULT_SITE_ID
): String {
    val trimmed = rawLabel.trim().removeSuffix(":").removeSuffix("：").trim()
    return when (trimmed.lowercase(Locale.ROOT)) {
        "日期", "发布日期", "發布日期", "发行日期", "發行日期", "发售日期", "發售日期",
        "上映日期", "上映日", "発売日", "發售日", "release date", "released",
        "upload date", "posted date", "date" -> DETAIL_LABEL_DATE

        "片商", "制作商", "製作商", "制造商", "製造商", "发行商", "發行商",
        "メーカー", "studio", "maker", "manufacturer", "channel", "site" -> DETAIL_LABEL_STUDIO

        "厂牌", "廠牌", "レーベル", "label", "network" -> "厂牌"
        "导演", "導演", "監督", "director" -> "导演"
        "演员", "演員", "俳優", "女優", "女优", "actress", "actresses", "performer", "performers",
        "pornstar", "pornstars", "model", "models", "cast" -> "演员"

        "类型", "類型", "ジャンル", "type", "genre", "genres" -> "类型"
        "类别", "類別", "カテゴリ", "カテゴリー", "category", "categories" -> DETAIL_LABEL_CATEGORY
        "系列", "シリーズ", "series" -> "系列"
        "标签", "標籤", "タグ", "tag", "tags" ->
            if (siteId == LTXJAV_SITE_ID) DETAIL_LABEL_CATEGORY else DETAIL_LABEL_TAG
        "版本", "version" -> "版本"
        "code", "コード" -> "番号"

        else -> trimmed
    }
}

/** 修复引擎行在各站点内容一致，无展示价值，解析与缓存均不保留 */
internal fun isRestoredEngineInfoRow(row: VideoInfoRow): Boolean =
    row.label.trim().lowercase(Locale.ROOT) in RESTORED_ENGINE_LABELS

/** 兼容旧缓存里的「发布日期」/「發布日期」表头 */
internal fun isDateInfoRow(row: VideoInfoRow): Boolean {
    val label = row.label.trim()
    return row.value.isNotBlank() &&
        (label == DETAIL_LABEL_DATE || label == "发布日期" || label == "發布日期")
}

/** 归一化详情信息行：剔除修复引擎行并统一表头，无变化时返回原列表实例 */
internal fun normalizeDetailInfoRows(
    rows: List<VideoInfoRow>,
    siteId: String = DEFAULT_SITE_ID
): List<VideoInfoRow> {
    if (rows.isEmpty()) return rows
    var changed = false
    val normalized = ArrayList<VideoInfoRow>(rows.size)
    rows.forEach { row ->
        if (isRestoredEngineInfoRow(row)) {
            changed = true
            return@forEach
        }
        val label = normalizeDetailInfoRowLabel(row.label, siteId)
        if (label != row.label) changed = true
        val mapped = if (label == row.label) row else row.copy(label = label)
        // LTX 将「标签」归并到「类别」后，若已存在「类别」行则去重合并，避免出现重复表头
        if (siteId == LTXJAV_SITE_ID && label == DETAIL_LABEL_CATEGORY) {
            val existingIndex = normalized.indexOfFirst { it.label == DETAIL_LABEL_CATEGORY }
            if (existingIndex >= 0) {
                changed = true
                val existing = normalized[existingIndex]
                val mergedChips = (existing.chips + mapped.chips).distinctBy {
                    it.path.lowercase(Locale.ROOT).ifBlank { it.text.lowercase(Locale.ROOT) }
                }
                val mergedValue = if (mergedChips.isNotEmpty()) {
                    mergedChips.joinToString(", ") { it.text }
                } else {
                    (splitCategoryValue(existing.value) + splitCategoryValue(mapped.value))
                        .distinctBy { it.lowercase(Locale.ROOT) }
                        .joinToString(", ")
                }
                normalized[existingIndex] = existing.copy(value = mergedValue, chips = mergedChips)
                return@forEach
            }
        }
        normalized += mapped
    }
    return if (changed) normalized else rows
}

private fun splitCategoryValue(value: String): List<String> =
    value.split(CATEGORY_VALUE_SPLIT_REGEX)
        .map { it.trim() }
        .filter { it.isNotEmpty() }

/**
 * 从影片详情信息行提取「类别」列表（跨站统一口径，单部影片内按大小写不敏感去重）。
 * 不回退到 `video.category`（123 为「类型」、LTX 为「LTX Restored」、列表兜底为栏目名）。
 */
internal fun extractVideoCategories(video: Video): List<String> {
    if (video.infoRows.isEmpty()) return emptyList()
    val seen = HashSet<String>()
    val result = ArrayList<String>()
    for (row in video.infoRows) {
        if (normalizeDetailInfoRowLabel(row.label, video.siteId) != DETAIL_LABEL_CATEGORY) continue
        val items = if (row.chips.isNotEmpty()) {
            row.chips.map { it.text.trim() }.filter { it.isNotEmpty() }
        } else {
            splitCategoryValue(row.value)
        }
        for (item in items) {
            if (seen.add(item.lowercase(Locale.ROOT))) {
                result += item
            }
        }
    }
    return result
}
