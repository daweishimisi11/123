package com.av123.video.data.source

import com.av123.video.data.model.Video
import java.io.IOException

/** Guru 响应的 404 细分类型（先判 HTTP 状态码，再判 DOM 特征） */
enum class GuruNotFoundKind {
    NONE,
    /** 坏 slug / 越界分页返回的精简硬 404（含 JS 跳 `/404.php`，无视频卡） */
    HARD_404,
    /** 未匹配顶层路由直接返回的软 404（含 `div.thumb-404` + 14 张真视频卡） */
    SOFT_404,
    /** `/embed/{invalid-id}/` 专属 404（`404 / Page not found`） */
    EMBED_404
}

/** 裸域 CDN 在 IP 轮换/不匹配网络下返回 `403` 且正文为 `'Wrong IP'`（重刷 cookie 无效，需熔断） */
class GuruWrongIpException(
    val url: String = "",
    message: String = "当前清晰度源校验失败（Wrong IP），请切换清晰度或网络"
) : IOException(message)

/** Guru 详情页或 embed `<source>` 清晰度条目 */
data class GuruVideoQualitySource(
    /** 原站 label 属性原文（如 `2160p` / `720p` / `480p` / `4K`） */
    val label: String,
    /** 经 [SiteCapabilities.GURU] 映射后的 UI 展示标签（如 `2160p` -> `1080p`） */
    val displayLabel: String,
    /** 原始 `/get_file/...` URL（原样透传，绝不拆解/重写参数） */
    val url: String,
    /** 原站是否标记 `selected`（通常为 `720p`） */
    val selected: Boolean = false,
    /** 原站是否标记 `data-redirect="1"`（常见于 embed 伪多档） */
    val isRedirect: Boolean = false,
    /** 原站标为 `2160p`/`4K` 的伪 4K 档位标记 */
    val isPseudo4k: Boolean = false
)

/** Guru 详情页内联 JSON-LD (`VideoObject`) 解析结果 */
data class GuruJsonLd(
    val name: String = "",
    val description: String = "",
    val thumbnailUrl: String = "",
    /** 绝对发布日期 `YYYY-MM-DD`；缺失或无效为空串 */
    val uploadDate: String = "",
    /** `embedUrl`（无尾斜杠，仅用于提取数字 ID，不作为播放兜底） */
    val embedUrl: String = "",
    /** `WatchAction` 计数（可能与 DOM 显示不一致，仅作兜底参考） */
    val views: Long = 0L,
    /** `LikeAction` 计数 */
    val likes: Long = 0L
)

/** 详情页 `#load-related` 锚点携带的相关推荐分页元数据 */
data class GuruRelatedLoadMeta(
    val videoId: String,
    val count: Int = 15,
    val offset: Int = 15
)

/** Guru 详情页完整解析结果 */
data class GuruDetailParseResult(
    val video: Video?,
    val relatedStatic: List<Video> = emptyList(),
    val jsonLd: GuruJsonLd? = null,
    val qualitySources: List<GuruVideoQualitySource> = emptyList(),
    val relatedLoadMeta: GuruRelatedLoadMeta? = null,
    val numericVideoId: String = "",
    val notFoundKind: GuruNotFoundKind = GuruNotFoundKind.NONE
)

/** `/search_suggestion.php` 单条联想建议 */
data class GuruSearchSuggestionItem(
    val value: String,
    /** 原站分组：`pornstars` / `categories` / `channels` / `networks` */
    val content: String,
    val dir: String,
    val quantity: Int = 0,
    /**
     * 可直接导航的站点相对路径；
     * `channels` 因 `/channels/{dir}/` 线上返回 404 且不能保证与 `/sites/` 等价，统一置为 `null`。
     */
    val path: String? = null
)

/** `/search_suggestion.php` 响应结构 */
data class GuruSearchSuggestionsResponse(
    val query: String,
    val suggestions: List<GuruSearchSuggestionItem>
) {
    val pornstars: List<GuruSearchSuggestionItem>
        get() = suggestions.filter { it.content == "pornstars" }
    val categories: List<GuruSearchSuggestionItem>
        get() = suggestions.filter { it.content == "categories" }
    val channels: List<GuruSearchSuggestionItem>
        get() = suggestions.filter { it.content == "channels" }
    val networks: List<GuruSearchSuggestionItem>
        get() = suggestions.filter { it.content == "networks" }
}

/** 索引页单个筛选/排序选项 */
data class GuruIndexFilterOption(
    val value: String,
    val label: String,
    val path: String
)

/** `/models/` 创作者索引页筛选控件解析结果（已剔除坏排序路由 `/models/top-rated/`） */
data class GuruModelIndexFilters(
    val countries: List<GuruIndexFilterOption> = emptyList(),
    val sorts: List<GuruIndexFilterOption> = emptyList(),
    val sections: List<GuruIndexFilterOption> = emptyList(),
    val genders: List<GuruIndexFilterOption> = emptyList()
)

/** `/sites/` 站点索引页排序选项（已剔除坏路由 `/sites/top-rated/` 与 `/sites/most-popular/`） */
data class GuruSiteSortOption(
    val sortKey: String,
    val label: String,
    val path: String
)

/** `/rss/` 单条 RSS 2.0 记录 */
data class GuruRssItem(
    val title: String,
    val link: String,
    val slug: String,
    val coverUrl: String,
    val pubDate: String,
    val guid: String
)

/** `/sitemap.xml` 子图索引项 */
data class GuruSitemapEntry(
    val loc: String,
    val lastmod: String
)
