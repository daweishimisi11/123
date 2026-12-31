package com.av123.video.data.source

import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import java.util.Locale

/**
 * 跨站番号与片源版本归一化工具。
 */
object VideoCodeNormalizer {

    private val VERSION_SUFFIX_REGEX = Regex(
        """(?:-(?:uncensored-leaked|uncensored-leak|uncensored|censored|leaked|leak|chinese-subtitle|ch-sub|cn-sub|eng-sub|sub)|(?<=\d)-[ul])$""",
        RegexOption.IGNORE_CASE
    )
    private val FC2_SHORT_REGEX = Regex("""^fc2-(\d+)$""", RegexOption.IGNORE_CASE)
    private val FC2_PPV_REGEX = Regex("""^fc2-ppv-(\d+)$""", RegexOption.IGNORE_CASE)
    private val NON_ALNUM_SEP = Regex("""[\s_]+""")
    private val LTX_RESTORED_PREFIX_REGEX = Regex(
        """^[\[\u300C]LTX\s+([^\]\u300D]+)[\]\u300D]""",
        RegexOption.IGNORE_CASE
    )
    private val LTX_NORMALIZED_CODE_PREFIX_REGEX = Regex(
        """^[A-Za-z0-9]+(?:-[A-Za-z0-9]+)*-L(?:\s|$)""",
        RegexOption.IGNORE_CASE
    )
    private val DISPLAY_UNCENSORED_SUFFIX_REGEX = Regex(
        """([A-Za-z0-9]+(?:-[A-Za-z0-9]+)*)-(?:uncensored-leaked|uncensored-leak|uncensored)(?![A-Za-z0-9-])""",
        RegexOption.IGNORE_CASE
    )
    private val VIDEO_UNCENSORED_ID_REGEX = Regex(
        """-(?:uncensored-leaked|uncensored-leak|uncensored)$""",
        RegexOption.IGNORE_CASE
    )
    private val CODE_UNCENSORED_TAIL_REGEX = Regex(
        """-(?:uncensored-leaked|uncensored-leak|uncensored)$""",
        RegexOption.IGNORE_CASE
    )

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
     * 为跨站版本切换生成统一语义化标签：
     * - `ltxjav` -> `"LTX"`
     * - `123av` -> 统一为 `"123无码"` / `"123有码"`
     */
    fun inferVersionLabel(
        siteId: String,
        slug: String,
        code: String = "",
        existingLabel: String = ""
    ): String {
        if (siteId == LTXJAV_SITE_ID) return "LTX"
        if (siteId != DEFAULT_SITE_ID) return existingLabel.trim().ifBlank { siteId.uppercase(Locale.ROOT) }
        val lowerExisting = existingLabel.trim().lowercase(Locale.ROOT)
        val lowerSlug = slug.trim().lowercase(Locale.ROOT)
        return when {
            lowerExisting == "ltx" -> "LTX"
            lowerExisting.contains("无码") ||
                lowerExisting.contains("無碼") ||
                lowerExisting.contains("uncensored") ||
                lowerExisting.contains("leaked") ||
                lowerExisting.contains("leak") ||
                lowerSlug.contains("uncensored-leaked") ||
                lowerSlug.contains("-leaked") ||
                lowerSlug.contains("-leak") ||
                lowerSlug.contains("uncensored") ||
                lowerSlug.endsWith("-u") ||
                isFc2Code(lowerSlug) ||
                isFc2Code(code) -> "123无码"
            else -> "123有码"
        }
    }

    /** 判断 LTX 影片是否带有 `[LTX CODE]` 修复标记（含已归一为 `-L` 的幂等态）。 */
    fun isLtxRestoredPresentation(video: Video): Boolean {
        if (video.siteId != LTXJAV_SITE_ID) return false
        val trimmedTitle = video.title.trim()
        return LTX_RESTORED_PREFIX_REGEX.containsMatchIn(trimmedTitle) ||
            video.code.trim().endsWith("-L", ignoreCase = true) ||
            LTX_NORMALIZED_CODE_PREFIX_REGEX.containsMatchIn(trimmedTitle)
    }

    /** 从 `[LTX CODE]` 前缀中提取原始番号，未命中返回空串。 */
    fun extractLtxRestoredCode(rawTitle: String): String =
        LTX_RESTORED_PREFIX_REGEX.find(rawTitle.trim())
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()
            .orEmpty()

    /**
     * 归一化用于界面展示的番号文本：
     * - LTX 修复版（[isLtxRestored] = true）统一为 `CODE-L`，非修复版保持原样；
     * - 123av `-Uncensored-Leaked` / `-Uncensored-Leak` / `-Uncensored` 统一简写为 `CODE-U`；
     * - 幂等：重复调用结果不变。
     */
    fun normalizeDisplayCode(
        rawCode: String,
        isLtxRestored: Boolean = false,
        siteId: String = DEFAULT_SITE_ID,
        videoId: String = ""
    ): String {
        val trimmed = rawCode.trim()
        if (trimmed.isBlank()) return ""
        var upper = CODE_UNCENSORED_TAIL_REGEX.replace(trimmed, "-U")
            .uppercase(Locale.ROOT)
        if (isLtxRestored) {
            upper = upper.removeSuffix("-L").trimEnd('-')
            if (upper.isNotBlank()) upper = "$upper-L"
        } else if (siteId == DEFAULT_SITE_ID &&
            VIDEO_UNCENSORED_ID_REGEX.containsMatchIn(videoId.trim()) &&
            !upper.endsWith("-U") &&
            !upper.endsWith("-L")
        ) {
            upper = "$upper-U"
        }
        return upper
    }

    /**
     * 归一化用于界面展示的标题文本：
     * - `[LTX abc-123] ...` -> `ABC-123-L ...`（无该字样保持原样不加 `-L`）；
     * - `CODE-Uncensored-Leaked ...` -> `CODE-U ...`；
     * - 幂等：重复调用结果不变。
     */
    fun normalizeDisplayTitle(rawTitle: String, siteId: String = DEFAULT_SITE_ID): String {
        val trimmed = rawTitle.trim()
        if (trimmed.isBlank()) return ""
        LTX_RESTORED_PREFIX_REGEX.find(trimmed)?.let { match ->
            val innerCode = match.groupValues[1].trim()
            val normalizedCode = normalizeDisplayCode(
                rawCode = innerCode,
                isLtxRestored = true,
                siteId = LTXJAV_SITE_ID
            )
            val rest = trimmed.substring(match.range.last + 1).trimStart()
            return if (rest.isBlank()) normalizedCode else "$normalizedCode $rest"
        }
        if (siteId == LTXJAV_SITE_ID && !trimmed.contains("uncensored", ignoreCase = true)) {
            return trimmed
        }
        return DISPLAY_UNCENSORED_SUFFIX_REGEX.replace(trimmed) { match ->
            "${match.groupValues[1].uppercase(Locale.ROOT)}-U"
        }
    }

    /**
     * 幂等归一化 [Video] 的标题、番号与详情信息行番号展示字段，不改动 `id` / `siteId` 等主键。
     */
    fun normalizeVideoPresentation(video: Video): Video {
        val isLtxRestored = isLtxRestoredPresentation(video)
        val normalizedTitle = normalizeDisplayTitle(video.title, video.siteId)
        val normalizedEnTitle = if (video.englishTitle.isBlank()) "" else normalizeDisplayTitle(video.englishTitle, video.siteId)
        val normalizedJaTitle = if (video.japaneseTitle.isBlank()) "" else normalizeDisplayTitle(video.japaneseTitle, video.siteId)
        val rawCode = video.code.ifBlank { extractLtxRestoredCode(video.title) }
        val normalizedCode = normalizeDisplayCode(
            rawCode = rawCode,
            isLtxRestored = isLtxRestored,
            siteId = video.siteId,
            videoId = video.id
        )
        val normalizedRows = if (video.infoRows.isEmpty()) {
            video.infoRows
        } else {
            // 统一两字表头并剔除修复引擎行（兼容旧缓存/收藏/历史记录中的旧数据）
            val normalizedLabels = normalizeDetailInfoRows(video.infoRows, video.siteId)
            var rowsChanged = normalizedLabels !== video.infoRows
            val updated = normalizedLabels.map { row ->
                val isCodeRow = row.label.contains("代码", ignoreCase = true) ||
                    row.label.contains("代碼", ignoreCase = true) ||
                    row.label.contains("code", ignoreCase = true) ||
                    row.label == "番号"
                if (!isCodeRow || row.value.isBlank()) {
                    row
                } else {
                    val normVal = normalizeDisplayCode(
                        rawCode = row.value,
                        isLtxRestored = isLtxRestored,
                        siteId = video.siteId,
                        videoId = video.id
                    )
                    if (normVal == row.value) row
                    else {
                        rowsChanged = true
                        row.copy(value = normVal)
                    }
                }
            }
            if (rowsChanged) updated else video.infoRows
        }
        val normalizedVersions = if (video.alternateVersions.isEmpty()) {
            video.alternateVersions
        } else {
            var versionsChanged = false
            val updated = video.alternateVersions.map { link ->
                val targetSite = link.siteId.ifBlank { video.siteId }
                val normLabel = inferVersionLabel(
                    siteId = targetSite,
                    slug = link.videoId,
                    code = video.code,
                    existingLabel = link.label
                )
                if (normLabel == link.label) link
                else {
                    versionsChanged = true
                    link.copy(label = normLabel)
                }
            }
            if (versionsChanged) updated else video.alternateVersions
        }
        if (normalizedTitle == video.title &&
            normalizedEnTitle == video.englishTitle &&
            normalizedJaTitle == video.japaneseTitle &&
            normalizedCode == video.code &&
            normalizedRows === video.infoRows &&
            normalizedVersions === video.alternateVersions
        ) {
            return video
        }
        return video.copy(
            title = normalizedTitle,
            englishTitle = normalizedEnTitle,
            japaneseTitle = normalizedJaTitle,
            code = normalizedCode,
            infoRows = normalizedRows,
            alternateVersions = normalizedVersions
        )
    }
}
