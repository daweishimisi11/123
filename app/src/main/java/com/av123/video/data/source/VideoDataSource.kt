package com.av123.video.data.source

import com.av123.video.data.model.CategoryPage
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.HomeFeed
import com.av123.video.data.model.Video
import com.av123.video.data.repository.PlaybackSource

/**
 * 站点数据契约（P2 起仓库层只依赖此接口）。
 *
 * 本 App 没有官方 API，所有数据都需要从网页读取/解析后填充，
 * 当前由 [JsoupSiteAdapter] 包装 [JsoupVideoDataSource] 实现，以及 [LtxJavVideoDataSource]。
 */
interface VideoSite {

    /** 站点唯一标识（"123av" / "ltxjav"） */
    val siteId: String get() = DEFAULT_SITE_ID

    /** 当前站点配置标识，如 "123av@1"，诊断页展示用 */
    val configVersion: String get() = "unknown"

    /**
     * 可选直解播放地址契约：如 LtxJav 可通过 1 次轻量 HTTP GET /embed/{slug} 直接正则解出 .m3u8；
     * 返回 null 表示该站点或该片不支持直解，调用方回退至 [PlaybackResolver] 无头 WebView 嗅探。
     */
    suspend fun resolveDirectPlayback(video: Video, episodeIndex: Int = 0): PlaybackSource? = null

    /** 拉取首页聚合数据（分类 / 精选 / 热门 / 最新） */
    suspend fun fetchHomeFeed(): HomeFeed

    /**
     * 按分类拉取视频列表（分页）。
     * 返回该页视频列表 + 页脚分页信息（站点无 .pager 结构时 pagination 为 null）。
     */
    suspend fun fetchByCategory(category: String, page: Int): CategoryPage

    /**
     * 按首页分栏导航路径拉取视频列表（分页）。
     * [path] 为 nav 解析出的站点相对路径（含语言前缀），如 /cn/hot、/cn/all?sort=today、
     * /cn/11、/cn/genres；[label] 为该栏目的展示名，用作列表卡片的分类标记。
     * [params] 为顶部筛选表单提交的查询参数（type/year/actress/sort 等），
     * 与 path 自带查询串合并（同名以 [params] 为准），空值参数不下发。
     */
    suspend fun fetchByPath(
        path: String,
        label: String,
        page: Int,
        params: Map<String, String> = emptyMap()
    ): CategoryPage

    /**
     * 仅拉取主语种创作者/栏目页（不主动并发抓 `/ja/` 对照页），
     * 用于仅需单页资料（如头像、日文名补全）的场景，减少一次跨站并发请求。
     */
    suspend fun fetchByPathMainOnly(
        path: String,
        label: String,
        page: Int,
        params: Map<String, String> = emptyMap()
    ): CategoryPage = fetchByPath(path, label, page, params)

    /**
     * 拉取视频详情（标题、详情字段、剧集数、播放地址等，通常需要进入详情页二次解析）。
     * [reference] 为列表页得到的条目，提供详情页链接（sourcePageUrl / detailPath）；
     * 列表缓存未命中时只保证 id 有效。
     *
     * 同时返回同一份详情文档里**静态可见**的相关推荐卡片（非 `<template>` 原型卡）：
     * 命中时 UI 无需再创建无头 WebView 兜底；为空才由调用方走渲染兜底。
     */
    suspend fun fetchVideoDetail(reference: Video): VideoDetail

    /**
     * 仅拉取主语种详情页（不主动并发抓 `/ja/`），用于仓库层先查本地演员日文名缓存、
     * 仅在缺失新演员日文名或按需复制多语言标题时才额外发起 `/ja/` 或 `/en/` 请求。
     */
    suspend fun fetchVideoDetailMainOnly(reference: Video): VideoDetail = fetchVideoDetail(reference)

    /** 按需拉取指定语种（`"ja"` / `"en"`）的详情页解析结果（返回 null 表示不支持或不可用）。 */
    suspend fun fetchVideoDetailLocale(reference: Video, locale: String): VideoDetail? = null

    /**
     * 关键词搜索（分页）。
     * 返回该页视频列表 + 页脚分页信息（站点无 .pager 结构时 pagination 为 null）
     * + 页面头部声明的结果总数（如 .pagehead__count 的“960个视频”，无则为 null）。
     */
    suspend fun search(keyword: String, page: Int = 1): CategoryPage

    /**
     * 拉取关键词自动补全联想建议（不支持的站点默认返回空列表）。
     */
    suspend fun fetchSearchSuggestions(query: String): List<SearchSuggestion> = emptyList()

    /**
     * 拉取详情页远端分页相关推荐批次（不支持的站点默认返回空列表）。
     */
    suspend fun fetchRelatedVideosBatch(
        remoteVideoId: String,
        offset: Int,
        count: Int,
        selfVideoId: String
    ): List<Video> = emptyList()

    /**
     * 详情页“相关推荐”：无头 WebView 渲染详情页后回传页面 HTML，
     * 由此解析其中的视频卡片。纯本地解析、不发起网络请求；
     * 解析失败/无候选由调用方按空列表处理，不影响详情主流程。
     *
     * @param html WebView evaluateJavascript 回传的卡片 outerHTML 拼接/整页 HTML
     * @param baseUrlHint 详情页绝对地址，用于把相对 href/img 补全为绝对地址
     */
    suspend fun parseRelatedFromRenderedHtml(html: String, baseUrlHint: String): List<Video>
}

/**
 * 兼容层：P2.2 之前的部分 ViewModel/测试仍使用这个类型。
 * 新代码应优先依赖 [VideoSite]，后续阶段再逐步移除。
 */
interface VideoDataSource : VideoSite

/** 搜索自动补全单条建议（跨站点通用模型） */
data class SearchSuggestion(
    val value: String,
    /** 原站分组标识：`pornstars` / `categories` / `channels` / `networks` 等 */
    val group: String,
    /** 关联视频数量（无则为 0） */
    val count: Int = 0,
    /** 可直接导航的站内相对路径；不可导航时为 `null`（点击改为提交关键词搜索） */
    val path: String? = null
)

/** 详情页远端分页相关推荐元数据 */
data class RelatedPaginationMeta(
    val remoteVideoId: String,
    val offset: Int,
    val count: Int
)

/**
 * 详情页抓取结果：
 * @property video 详情主体（页面无有效内容时为 null）
 * @property relatedStatic 同一份详情文档中静态可见的相关推荐（未去重/未截断，
 *           由仓库层统一 dedupRelated）；站点推荐位多为 JS 动态渲染时为空
 * @property relatedPagination 可选的远端相关推荐分页参数（如 Guru `/get_related_videos.php`）
 */
data class VideoDetail(
    val video: Video?,
    val relatedStatic: List<Video> = emptyList(),
    val relatedPagination: RelatedPaginationMeta? = null
)
