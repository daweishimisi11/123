package com.av123.video.data.source

import com.av123.video.data.model.FilterGroup
import com.av123.video.data.model.FilterOption
import com.av123.video.data.model.FilterSearchField
import com.av123.video.data.model.Pagination
import org.jsoup.nodes.Document

private val FILTER_COLS_REGEX = Regex("""--sel-cols\s*:\s*(\d+)""")

/** 从 Alpine 点击表达式 `$refs.input.value='xxx'` 中提取选项提交值 */
private val FILTER_OPTION_VALUE_REGEX = Regex("""\.value\s*=\s*'([^']*)'""")

/**
 * 解析视频流页顶部筛选表单（form.filters）：每个 .sel 下拉归一化为一个 [FilterGroup]。
 * - 参数名：隐藏 input 的 name（type/year/actress/sort）；form 内的 page 隐藏项不是 .sel，天然跳过
 * - 维度名：.sel__btn > .k 文案（如“类型:”，去掉结尾冒号）
 * - 选项：.sel__opt 按钮，显示文案取按钮文字，提交值从 @click/x-on:click
 *   的 value='...' 中提取（如 censored、2024、release_date）
 * - 选中态：带 is-on 的选项；没有则回退隐藏 input 的默认 value
 * - 菜单列数：.sel__menu--cols 的 --sel-cols 样式（年份=2），默认 1 列
 * 页面无 form.filters 时返回空列表。
 */
internal fun JsoupVideoDataSource.parseFilters(doc: Document): List<FilterGroup> {
    val form = doc.selectFirst(config.filterFormSelector) ?: return emptyList()
    return form.select(config.filterGroupSelector).mapNotNull { sel ->
        val hidden = sel.selectFirst("input[type=hidden]") ?: return@mapNotNull null
        val key = hidden.attr("name").trim()
        if (key.isBlank() || key == config.pageParam) return@mapNotNull null

        val rawLabel = sel.selectFirst(config.filterLabelSelector)?.text()?.trim().orEmpty()
        val label = rawLabel.trimEnd(':', '：')

        val menu = sel.selectFirst(config.filterMenuSelector)
        val columns = menu?.let { m ->
            val styleCols = FILTER_COLS_REGEX
                .find(m.attr("style"))?.groupValues?.get(1)?.toIntOrNull()
            styleCols ?: if (m.hasClass(config.filterMenuColsClass)) 2 else 1
        } ?: 1

        // 选项值写在 Alpine 事件里：$refs.input.value='2024'; ...；同时保留元素以识别 is-on
        val parsed = sel.select(config.filterOptionSelector).mapNotNull { btn ->
            val text = btn.text().trim()
            val click = btn.attr("@click").ifBlank { btn.attr("x-on:click") }
            val value = FILTER_OPTION_VALUE_REGEX.find(click)?.groupValues?.get(1)
            if (text.isBlank() || value == null) null else Triple(btn, value, text)
        }
        if (label.isBlank() || parsed.isEmpty()) return@mapNotNull null

        val onValue = parsed.firstOrNull { it.first.hasClass(config.filterOptionOnClass) }?.second
        val options = parsed.map { FilterOption(it.second, it.third) }
        val selected = onValue
            ?: hidden.attr("value").trim().takeIf { v -> options.any { it.value == v } }
            ?: options.first().value

        FilterGroup(
            key = key,
            label = label,
            options = options,
            selectedValue = selected,
            columns = columns.coerceAtLeast(1)
        )
    }
}

/**
 * 解析列表页页脚分页结构（BEM 风格 .pager）：
 * - 当前页：.pager__pages 内 .is-on 页码链接的文字；兜底跳转输入框 value
 * - 总页数：跳转输入框 max 属性（最可靠）→ .pager__total “/ 5000” 文案
 *   → rel=last 末页链接的 page 参数 → 页码链接中的最大页数
 * 站点无 .pager 结构或无法确定总页数时返回 null，UI 不显示换页组件。
 */
internal fun JsoupVideoDataSource.parsePagination(
    doc: Document,
    requestedPage: Int
): Pagination? {
    val pager = doc.selectFirst(config.pagerSelector) ?: return null

    fun positiveInt(raw: String?): Int? =
        raw?.let {
            JsoupVideoDataSource.POSITIVE_INT_REGEX.find(it)?.value?.replace(",", "")?.toIntOrNull()
        }?.takeIf { it > 0 }

    fun pageParam(href: String?): Int? =
        SiteUrls.queryParameter(href, config.pageParam)?.toIntOrNull()?.takeIf { it > 0 }

    val totalFromInput = positiveInt(
        pager.selectFirst("input[name=${config.pageParam}]")?.attr("max")
    )
    val totalFromText = positiveInt(pager.selectFirst(config.pagerTotal)?.text())
    val totalFromLast = pageParam(pager.selectFirst("a[rel=last]")?.absUrl("href"))
    val totalFromLinks = pager.select(
        "${config.pagerPages} a, ${config.pagerPages} ${config.pagerCurrent}, ${config.pagerPages} span"
    )
        .mapNotNull { el ->
            val fromHref = if (el.tagName().equals("a", ignoreCase = true)) {
                pageParam(el.absUrl("href"))
            } else {
                null
            }
            fromHref ?: el.text().trim().replace(",", "").toIntOrNull()?.takeIf { it > 0 }
        }
        .maxOrNull()
    // 部分频道模板会给 input[max] 写静态上限（如 5000），若文本总数或 rel="last" 明确给出更小页数，以实际更小上界为准
    val explicitTotal = listOfNotNull(totalFromText, totalFromLast).minOrNull()
    val total = when {
        explicitTotal != null && totalFromInput != null -> minOf(totalFromInput, explicitTotal)
        else -> totalFromInput ?: explicitTotal ?: totalFromLinks
    }?.coerceAtLeast(1) ?: return null

    val current = pager.selectFirst("${config.pagerPages} ${config.pagerCurrent}")
        ?.text()?.trim()?.replace(",", "")?.toIntOrNull()
        ?: positiveInt(pager.selectFirst("input[name=${config.pageParam}]")?.attr("value"))
        ?: requestedPage

    return Pagination(
        currentPage = current.coerceIn(1, total),
        totalPages = total
    )
}

/**
 * 解析页面头部结果总数 .pagehead__count（如“960个视频”/“1,234 个视频”）。
 * 取文案中第一段数字（兼容千分位逗号）；元素缺失或无数字时返回 null。
 */
internal fun JsoupVideoDataSource.parsePageheadCount(doc: Document): Int? =
    doc.selectFirst(config.pageheadCountSelector)?.text()
        ?.let {
            JsoupVideoDataSource.POSITIVE_INT_REGEX.find(it)?.value?.replace(",", "")?.toIntOrNull()
        }

/**
 * 解析页头 .pagehead__count 的完整原文（如“36,558位女演员”“361,346个视频”）。
 * 不同索引页单位不同（位女演员/个视频/个系列），原文直接展示最忠实；空文本归 null。
 */
internal fun JsoupVideoDataSource.parsePageheadCountText(doc: Document): String? =
    doc.selectFirst(config.pageheadCountSelector)?.text()?.trim()?.ifBlank { null }

/**
 * 解析筛选表单内的文本搜索框（女演员页 form.filters > .asearch input[type=text]）：
 * 参数名取 name（q），占位提示取 placeholder（搜索 女演员…）。
 * 表单无搜索输入框（视频流页/类别页）时返回 null。
 */
internal fun JsoupVideoDataSource.parseFilterSearchField(doc: Document): FilterSearchField? {
    val input = doc.selectFirst(
        "${config.filterFormSelector} ${config.filterSearchInputSelector}"
    ) ?: return null
    val key = input.attr("name").trim()
    if (key.isBlank() || key == config.pageParam) return null
    return FilterSearchField(key = key, hint = input.attr("placeholder").trim())
}
