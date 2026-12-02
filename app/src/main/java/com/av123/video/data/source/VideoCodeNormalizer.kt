package com.av123.video.data.source

import com.av123.video.data.model.DEFAULT_SITE_ID
import java.util.Locale

/**
 * 跨站番号与片源版本归一化工具。
 */
object VideoCodeNormalizer {

    private val VERSION_SUFFIX_REGEX = Regex(
        """-(?:uncensored-leaked|uncensored-leak|uncensored|censored|leaked|leak|chinese-subtitle|ch-sub|cn-sub|eng-sub|sub)$""",
        RegexOption.IGNORE_CASE
    )
    private val FC2_SHORT_REGEX = Regex("""^fc2-(\d+)$""", RegexOption.IGNORE_CASE)
    private val FC2_PPV_REGEX = Regex("""^fc2-ppv-(\d+)$""", RegexOption.IGNORE_CASE)
    private val NON_ALNUM_SEP = Regex("""[\s_]+""")

    /**
     * 将任意番号/slug（如 `SNOS-461`、`ipx-589-uncensored-leaked`、`FC2_PPV_4025269`）
     * 归一为跨站比对用的小写标准 slug（如 `snos-461`、`ipx-589`、`fc2-ppv-4025269`）。
     */
    fun normalizeSlug(raw: String): String {
        var clean = raw.trim()
            .substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('/')
            .lowercase(Locale.ROOT)
            .replace(NON_ALNUM_SEP, "-")
            .trim('-')
        if (clean.isBlank()) return ""

        // 循环剥离可能叠加的版本后缀
        var stripped = clean
        while (true) {
            val next = VERSION_SUFFIX_REGEX.replace(stripped, "").trim('-')
            if (next.isBlank() || next == stripped) break
            stripped = next
        }
        clean = stripped

        FC2_SHORT_REGEX.matchEntire(clean)?.let { match ->
            clean = "fc2-ppv-${match.groupValues[1]}"
        }
        return clean
    }

    /** 归一化为大写标准番号（如 `SNOS-461`），空输入返回空串。 */
    fun normalizeCode(raw: String): String =
        normalizeSlug(raw).uppercase(Locale.ROOT)

    /** 判断是否属于 FC2 系列无码番号。 */
    fun isFc2Code(raw: String): Boolean {
        val norm = normalizeSlug(raw)
        return FC2_PPV_REGEX.matches(norm) || FC2_SHORT_REGEX.matches(norm) || norm.startsWith("fc2-")
    }

    /**
     * 生成用于对端站点探测的候选 slug 列表（按匹配优先级排序）。
     */
    fun candidatePeerSlugs(videoId: String, code: String = ""): List<String> {
        val rawId = videoId.trim().lowercase(Locale.ROOT)
        val normFromCode = normalizeSlug(code)
        val normFromId = normalizeSlug(videoId)
        return buildList {
            if (normFromId.isNotBlank()) add(normFromId)
            if (normFromCode.isNotBlank()) add(normFromCode)
            if (rawId.isNotBlank()) add(rawId)
            FC2_PPV_REGEX.matchEntire(normFromId)?.let { match ->
                add("fc2-${match.groupValues[1]}")
            }
        }.distinct()
    }

    /**
     * 为跨站版本切换生成统一语义化标签（不附加站源前缀）：
     * - `ltxjav` -> `"LTX"`
     * - `123av` -> 保留网页原有标签或按后缀/FC2 推断为 `"无码流出"` / `"无码版"` / `"有码版"`
     */
    fun inferVersionLabel(
        siteId: String,
        slug: String,
        code: String = "",
        existingLabel: String = ""
    ): String {
        if (siteId == LTXJAV_SITE_ID) return "LTX"
        val trimmedExisting = existingLabel.trim()
        if (trimmedExisting.isNotBlank()) return trimmedExisting
        val lowerSlug = slug.trim().lowercase(Locale.ROOT)
        return when {
            lowerSlug.contains("uncensored-leaked") || lowerSlug.contains("-leaked") || lowerSlug.contains("-leak") -> "无码流出"
            lowerSlug.contains("uncensored") || isFc2Code(lowerSlug) || isFc2Code(code) -> "无码版"
            siteId == DEFAULT_SITE_ID -> "有码版"
            else -> "有码版"
        }
    }
}
