package com.av123.video.data.tpdb

import com.av123.video.data.model.Video
import com.av123.video.data.source.isDateInfoRow
import java.time.LocalDate
import java.time.Period
import java.time.YearMonth

/**
 * 演出时年龄纯逻辑计算器（不缓存派生年龄，仅缓存演员 `tpdbBirthday`，实时计算）。
 *
 * 支持精度：
 * - 完整日期（`yyyy-MM-dd` / `yyyy/MM/dd` / ISO 日期时间 `yyyy-MM-ddTHH:mm:ss...`）
 * - 年月（`yyyy-MM` / `yyyy/MM`）
 * - 年份（`yyyy`）
 *
 * 规则：
 * - 双方均精确到日 → `Period.between(birth, release).years`
 * - 双方均至少精确到月 → `Period.between(birthYm.atDay(1), releaseYm.atDay(1)).years`
 * - 任一方仅精确到年 → `releaseYear - birthYear`
 * - 无论精度如何均直接返回 `"${years}岁"`（不加 `≈`）；缺失或不在 `18..99` 范围内返回空串。
 */
internal object PerformanceAgeCalculator {

    private val FULL_DATE_REGEX = Regex("""(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})""")
    private val YEAR_MONTH_REGEX = Regex("""(\d{4})[-/.](\d{1,2})(?!\d)""")
    private val YEAR_ONLY_REGEX = Regex("""\b((?:19|20)\d{2})\b""")

    private sealed interface ParsedDate {
        val year: Int

        data class Full(val date: LocalDate) : ParsedDate {
            override val year: Int get() = date.year
        }

        data class Month(val ym: YearMonth) : ParsedDate {
            override val year: Int get() = ym.year
        }

        data class Year(override val year: Int) : ParsedDate
    }

    /** 从视频 `infoRows` 提取发行/上传日期原文（兼容旧缓存「发布日期」/「發布日期」表头） */
    fun extractVideoDateRaw(video: Video): String =
        video.infoRows.firstOrNull(::isDateInfoRow)?.value?.trim().orEmpty()

    /** 计算演出时年龄展示文案（如 `"26岁"`）；无法计算或超出 `18..99` 返回空串 */
    fun computeAgeLabel(birthdayRaw: String, releaseDateRaw: String): String {
        val birth = parseFlexibleDate(birthdayRaw) ?: return ""
        val release = parseFlexibleDate(releaseDateRaw) ?: return ""
        val years = when {
            birth is ParsedDate.Full && release is ParsedDate.Full ->
                Period.between(birth.date, release.date).years
            birth is ParsedDate.Full && release is ParsedDate.Month ->
                Period.between(YearMonth.from(birth.date).atDay(1), release.ym.atDay(1)).years
            birth is ParsedDate.Month && release is ParsedDate.Full ->
                Period.between(birth.ym.atDay(1), YearMonth.from(release.date).atDay(1)).years
            birth is ParsedDate.Month && release is ParsedDate.Month ->
                Period.between(birth.ym.atDay(1), release.ym.atDay(1)).years
            else -> release.year - birth.year
        }
        return if (years in 18..99) "${years}岁" else ""
    }

    private fun parseFlexibleDate(raw: String): ParsedDate? {
        val text = raw.trim()
        if (text.isBlank()) return null

        FULL_DATE_REGEX.find(text)?.let { match ->
            val y = match.groupValues[1].toIntOrNull()
            val m = match.groupValues[2].toIntOrNull()
            val d = match.groupValues[3].toIntOrNull()
            if (y != null && m != null && d != null) {
                runCatching { LocalDate.of(y, m, d) }.getOrNull()?.let {
                    return ParsedDate.Full(it)
                }
            }
        }

        YEAR_MONTH_REGEX.find(text)?.let { match ->
            val y = match.groupValues[1].toIntOrNull()
            val m = match.groupValues[2].toIntOrNull()
            if (y != null && m != null && m in 1..12) {
                runCatching { YearMonth.of(y, m) }.getOrNull()?.let {
                    return ParsedDate.Month(it)
                }
            }
        }

        YEAR_ONLY_REGEX.find(text)?.let { match ->
            val y = match.groupValues[1].toIntOrNull()
            if (y != null) return ParsedDate.Year(y)
        }
        return null
    }
}
