package com.av123.video.data.importing

import com.av123.video.data.source.VideoCodeNormalizer

/**
 * 收藏列表导入文本解析器（纯函数，JVM 可直接单测）：
 * - 兼容逐行编号、逗号/空格/分号分隔、带序号列表、带标题混杂行、网页链接、`[LTX CODE]` 前缀；
 * - 统一剥离 `-U` / `-L` / `-uncensored-leaked` 等版本后缀并归一化为大写标准编号；
 * - 去重并严格保持首次出现顺序；
 * - 跳过注释行（`#` / `//` 开头）与空行，记录无法识别的非空行供预览检查。
 */
object FavoriteImportCodeParser {

    // 优先匹配 FC2 系列（允许 FC2-PPV-1234567、FC2_PPV_1234567、FC2-1234567、FC2 1234567）
    private val FC2_REGEX = Regex(
        """(?<![A-Za-z0-9])FC2(?:[\s_-]+PPV)?[\s_-]+(\d{5,8})(?![0-9])""",
        RegexOption.IGNORE_CASE
    )

    // 提取 URL 中 `/v/<slug>` 或 `/video/<slug>` 路径段
    private val URL_VIDEO_SEGMENT_REGEX = Regex(
        """https?://\S+?/(?:v|video)/([A-Za-z0-9][A-Za-z0-9_-]*)(?:[/?#]\S*)?""",
        RegexOption.IGNORE_CASE
    )

    // 匹配主流编号（如 SSIS-123、T28-555、3DSVR-1234、HEYZO-1234、SNOS-461-uncensored-leaked、ABC-123-L）
    private val STANDARD_CODE_REGEX = Regex(
        """(?<![A-Za-z0-9])((?:[0-9]{1,2})?[A-Za-z]{2,8}|T28|S2M|S2MBD|G2|M2|C2|N1|P1|R18)[_-](\d{2,6})(?:-(?:uncensored-leaked|uncensored-leak|uncensored|censored|leaked|leak|chinese-subtitle|ch-sub|cn-sub|eng-sub|sub|[ul]))?(?![A-Za-z0-9])""",
        RegexOption.IGNORE_CASE
    )

    // 过滤明显像日期（如 2024-01）或纯数字串的误匹配
    private val VERSION_OR_DATE_PREFIX = setOf(
        "http", "https", "www", "ver", "vol", "part", "ep", "ch", "page", "id", "v"
    )

    private val LEADING_BULLET_REGEX = Regex("""^\s*(?:\d+[.)、]\s*|[-*•]\s+)""")

    private val LTX_BRACKET_REGEX = Regex(
        """[\[\u300C]LTX\s+([^\]\u300D]+)[\]\u300D]""",
        RegexOption.IGNORE_CASE
    )

    fun parse(rawText: String): FavoriteImportParseResult {
        if (rawText.isBlank()) {
            return FavoriteImportParseResult(
                codes = emptyList(),
                duplicateCount = 0,
                ignoredLines = emptyList()
            )
        }
        val orderedCodes = LinkedHashSet<String>()
        var duplicateCount = 0
        val ignoredLines = mutableListOf<String>()

        fun recordCode(raw: String): Boolean {
            val normalized = VideoCodeNormalizer.normalizeCode(raw)
            if (normalized.isBlank() || !normalized.contains('-')) return false
            if (!orderedCodes.add(normalized)) {
                duplicateCount++
            }
            return true
        }

        val lines = rawText.lineSequence()
        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.startsWith("#") || trimmed.startsWith("//")) continue

            val cleaned = LEADING_BULLET_REGEX.replace(trimmed, "")
            val lineHits = extractCodesFromLine(cleaned)
            if (lineHits.isEmpty()) {
                ignoredLines += trimmed
            } else {
                lineHits.forEach(::recordCode)
            }
        }

        return FavoriteImportParseResult(
            codes = orderedCodes.toList(),
            duplicateCount = duplicateCount,
            ignoredLines = ignoredLines
        )
    }

    private fun extractCodesFromLine(line: String): List<String> {
        val hits = mutableListOf<Pair<Int, String>>()

        // 1. 先提取 URL 路径段中的编号
        var sanitized = URL_VIDEO_SEGMENT_REGEX.replace(line) { match ->
            val slug = match.groupValues[1]
            val norm = VideoCodeNormalizer.normalizeCode(slug)
            if (norm.contains('-')) {
                hits += match.range.first to norm
            }
            " ".repeat(match.value.length)
        }

        // 2. `[LTX abc-123]` 前缀
        sanitized = LTX_BRACKET_REGEX.replace(sanitized) { match ->
            val inner = match.groupValues[1].trim()
            val norm = VideoCodeNormalizer.normalizeCode(inner)
            if (norm.contains('-')) {
                hits += match.range.first to norm
            }
            " ".repeat(match.value.length)
        }

        // 3. FC2 系列
        sanitized = FC2_REGEX.replace(sanitized) { match ->
            val number = match.groupValues[1]
            hits += match.range.first to "FC2-PPV-$number"
            " ".repeat(match.value.length)
        }

        // 4. 其余常规编号
        STANDARD_CODE_REGEX.findAll(sanitized).forEach { match ->
            val prefix = match.groupValues[1].lowercase()
            if (prefix in VERSION_OR_DATE_PREFIX) return@forEach
            val norm = VideoCodeNormalizer.normalizeCode(match.value)
            if (norm.contains('-')) {
                hits += match.range.first to norm
            }
        }

        return hits
            .sortedBy { it.first }
            .map { it.second }
    }
}
