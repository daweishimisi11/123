package com.av123.video.data.source

import com.av123.video.data.model.VideoInfoRow
import java.util.Locale

/** 详情页信息行统一两字表头 */
internal const val DETAIL_LABEL_DATE = "日期"
internal const val DETAIL_LABEL_STUDIO = "片商"

private val RESTORED_ENGINE_LABELS = setOf("修复引擎", "restored with")

/**
 * 把各站点/语种/旧缓存中的详情表头统一为两字中文表头。
 * 仅做已知表头映射，未知表头去除末尾冒号后原样保留。
 */
internal fun normalizeDetailInfoRowLabel(rawLabel: String): String {
    val trimmed = rawLabel.trim().removeSuffix(":").removeSuffix("：").trim()
    return when (trimmed.lowercase(Locale.ROOT)) {
        "日期", "发布日期", "發布日期", "发行日期", "發行日期", "发售日期", "發售日期",
        "上映日期", "上映日", "発売日", "發售日", "release date", "released",
        "upload date", "posted date", "date" -> DETAIL_LABEL_DATE

        "片商", "制作商", "製作商", "制造商", "製造商", "发行商", "發行商",
        "メーカー", "studio", "maker", "manufacturer", "channel", "site" -> DETAIL_LABEL_STUDIO

        "厂牌", "廠牌", "レーベル", "label", "network" -> "厂牌"
        "导演", "導演", "監督", "director" -> "导演"
        "女優", "女优" -> "女优"
        "演员", "演員", "俳優", "actress", "actresses", "performer", "performers",
        "pornstar", "pornstars", "model", "models", "cast" -> "演员"

        "类型", "類型", "ジャンル", "type", "genre", "genres" -> "类型"
        "类别", "類別", "カテゴリ", "カテゴリー", "category", "categories" -> "类别"
        "系列", "シリーズ", "series" -> "系列"
        "标签", "標籤", "タグ", "tag", "tags" -> "标签"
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
internal fun normalizeDetailInfoRows(rows: List<VideoInfoRow>): List<VideoInfoRow> {
    if (rows.isEmpty()) return rows
    var changed = false
    val normalized = ArrayList<VideoInfoRow>(rows.size)
    rows.forEach { row ->
        if (isRestoredEngineInfoRow(row)) {
            changed = true
            return@forEach
        }
        val label = normalizeDetailInfoRowLabel(row.label)
        if (label != row.label) changed = true
        normalized += if (label == row.label) row else row.copy(label = label)
    }
    return if (changed) normalized else rows
}
