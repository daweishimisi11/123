package com.av123.video.ui.screens.channels

import androidx.compose.ui.graphics.Color
import com.av123.video.data.model.ActressProfile
import com.av123.video.data.source.isDefaultClusterSite
import com.av123.video.data.tpdb.TpdbProfileMapper
import com.av123.video.data.tpdb.astrologyToEmoji
import com.av123.video.data.tpdb.countryCodeToFlagEmoji
import java.util.Locale

/**
 * 演员详情页属性标签结构化条目：
 * - [displayText] 展示文案（含国旗 / 星座 Emoji / 标签前缀）
 * - [copyValue] 长按复制时的纯净值（去掉前缀与 Emoji，便于直接粘贴使用）
 * - [label] 独立表头前缀（仅发色/瞳色用于将色标放在表头与颜色词之间）
 * - [swatchColors] 颜色圆点色标（仅发色/瞳色；单色实心圆、双色渐变圆；未识别颜色为空列表）
 * - [unlimitedLines] 纹身/穿孔允许不限行数完整展示，其余标签保持紧凑
 */
internal data class ActressAttributeChip(
    val displayText: String,
    val copyValue: String,
    val label: String = "",
    val swatchColors: List<Color> = emptyList(),
    val unlimitedLines: Boolean = false
)

private val BIRTHDAY_REGEX = Regex("""^\d{4}-\d{2}-\d{2}$""")
private val AGE_REGEX = Regex("""^(\d{1,3})\s*岁$""")
private val HEIGHT_CM_REGEX = Regex("""(\d{2,3}(?:\.\d+)?)\s*cm""", RegexOption.IGNORE_CASE)
private val WEIGHT_KG_REGEX = Regex("""(\d{2,3}(?:\.\d+)?)\s*kg""", RegexOption.IGNORE_CASE)
private val CUP_TOKEN_REGEX = Regex("""^([A-Za-z]{1,2})\s*(?:罩杯|cup)?$""", RegexOption.IGNORE_CASE)
private val MEAS_3_REGEX = Regex("""B?(\d{2,3})\s*[-/·]\s*W?(\d{2,3})\s*[-/·]\s*H?(\d{2,3})""", RegexOption.IGNORE_CASE)

private val JAPAN_PREFECTURE_KEYWORDS = setOf(
    "hokkaido", "aomori", "iwate", "miyagi", "akita", "yamagata", "fukushima",
    "ibaraki", "tochigi", "gunma", "saitama", "chiba", "tokyo", "kanagawa",
    "niigata", "toyama", "ishikawa", "fukui", "yamanashi", "nagano", "gifu",
    "shizuoka", "aichi", "mie", "shiga", "kyoto", "osaka", "hyogo", "nara",
    "wakayama", "tottori", "shimane", "okayama", "hiroshima", "yamaguchi",
    "tokushima", "kagawa", "ehime", "kochi", "fukuoka", "saga", "nagasaki",
    "kumamoto", "oita", "miyazaki", "kagoshima", "okinawa", "japan",
    "东京", "東京", "大阪", "京都", "神奈川", "愛知", "爱知", "北海道", "福冈", "福岡", "千叶", "千葉", "埼玉", "日本"
)

/**
 * 将 123（中文）、LTX（英文带前缀）、Guru（原站国家）的原始 `profile.meta`
 * 与 TPDB 结构化字段统一解析、去重并按固定顺序输出：
 * 1. 生日  2. 年龄  3. 身高  4. 体重  5. 三围+罩杯（`86D-61-86`）
 * 6. 出生地（含国旗）  7. 国籍  8. 星座  9. 发色（色标）  10. 瞳色（色标）
 * 11. 纹身（全文）  12. 穿孔（全文）
 *
 * 已按用户要求舍去「血型」，并消除 `Birthplace: Kanagawa` / `Kanagawa` 与
 * Guru 原站 `country` 的重复展示。
 */
internal fun buildActressAttributeChips(profile: ActressProfile): List<ActressAttributeChip> {
    var birthday = ""
    var age = ""
    var height = ""
    var weight = profile.weight.trim()
    var bust = ""
    var waist = ""
    var hips = ""
    var cup = ""
    var rawBirthplace = ""
    var rawCountryFallback = ""

    val tokens = profile.meta.split('·', '・', '•')
        .map { it.trim() }
        .filter { it.isNotBlank() }

    for (token in tokens) {
        val colonIdx = token.indexOf(':')
        if (colonIdx > 0) {
            val label = token.substring(0, colonIdx).trim().lowercase(Locale.ROOT)
            val value = token.substring(colonIdx + 1).trim()
            if (value.isBlank()) continue
            when (label) {
                "blood type", "blood", "血型" -> continue // 已确认舍去血型
                "height", "身高" -> {
                    if (height.isBlank()) {
                        height = HEIGHT_CM_REGEX.find(value)?.let { "${it.groupValues[1]}cm" } ?: value
                    }
                }
                "weight", "体重" -> {
                    if (weight.isBlank()) {
                        weight = WEIGHT_KG_REGEX.find(value)?.let { "${it.groupValues[1]}kg" } ?: value
                    }
                }
                "cup size", "cup", "罩杯" -> {
                    if (cup.isBlank()) {
                        cup = CUP_TOKEN_REGEX.find(value)?.groupValues?.get(1)?.uppercase(Locale.ROOT).orEmpty()
                    }
                }
                "measurements", "three sizes", "三围" -> {
                    if (bust.isBlank()) {
                        MEAS_3_REGEX.find(value)?.let { m ->
                            bust = m.groupValues[1]
                            waist = m.groupValues[2]
                            hips = m.groupValues[3]
                        }
                    }
                }
                "birthplace", "出生地" -> {
                    if (rawBirthplace.isBlank()) rawBirthplace = value
                }
                "birthday", "生日" -> {
                    if (birthday.isBlank()) {
                        birthday = TpdbProfileMapper.normalizeBirthdayDate(value)
                    }
                }
                "age", "年龄" -> {
                    if (age.isBlank()) {
                        age = AGE_REGEX.find(value)?.let { "${it.groupValues[1]}岁" } ?: value
                    }
                }
                "country", "国家" -> {
                    if (rawCountryFallback.isBlank()) rawCountryFallback = value
                }
            }
            continue
        }

        // 无前缀 token（123 中文格式 / Guru 国家名 / mergeActressProfileWithOverride 拼入的 TPDB 项）
        when {
            BIRTHDAY_REGEX.matches(token) -> if (birthday.isBlank()) birthday = token
            AGE_REGEX.matches(token) -> if (age.isBlank()) {
                val n = AGE_REGEX.find(token)?.groupValues?.get(1).orEmpty()
                age = "${n}岁"
            }
            HEIGHT_CM_REGEX.matches(token) -> if (height.isBlank()) {
                height = HEIGHT_CM_REGEX.find(token)?.let { "${it.groupValues[1]}cm" }.orEmpty()
            }
            WEIGHT_KG_REGEX.matches(token) -> if (weight.isBlank()) {
                weight = WEIGHT_KG_REGEX.find(token)?.let { "${it.groupValues[1]}kg" }.orEmpty()
            }
            MEAS_3_REGEX.matches(token) -> if (bust.isBlank()) {
                MEAS_3_REGEX.find(token)?.let { m ->
                    bust = m.groupValues[1]
                    waist = m.groupValues[2]
                    hips = m.groupValues[3]
                }
            }
            token.endsWith("罩杯") || (token.length <= 2 && token.all { it in 'A'..'Z' }) -> {
                if (cup.isBlank()) {
                    cup = CUP_TOKEN_REGEX.find(token)?.groupValues?.get(1)?.uppercase(Locale.ROOT).orEmpty()
                }
            }
            token.endsWith("型") && token.length <= 4 -> continue // 舍去血型
            else -> {
                // Guru 原站 country 或未识别国家名作为出生地兜底
                if (rawCountryFallback.isBlank()) rawCountryFallback = token
            }
        }
    }

    val resolvedBirthplace = profile.birthplace.trim()
        .ifBlank { rawBirthplace }
        .ifBlank { rawCountryFallback }

    val resolvedCode = profile.birthplaceCode.trim().ifBlank {
        if (resolvedBirthplace.isNotBlank() && isLikelyJapanLocation(resolvedBirthplace, profile.siteId)) {
            "JP"
        } else {
            ""
        }
    }

    val nationality = profile.nationality.trim()
    val astrology = profile.astrology.trim()
    val hairColour = profile.hairColour.trim()
    val eyeColour = profile.eyeColour.trim()
    val tattoos = TpdbProfileMapper.sanitizeBodyModText(profile.tattoos)
    val piercings = TpdbProfileMapper.sanitizeBodyModText(profile.piercings)

    val mergedMeasurements = when {
        bust.isNotBlank() && waist.isNotBlank() && hips.isNotBlank() && cup.isNotBlank() ->
            "${bust}${cup}-${waist}-${hips}"
        bust.isNotBlank() && waist.isNotBlank() && hips.isNotBlank() ->
            "$bust-$waist-$hips"
        cup.isNotBlank() -> "${cup}罩杯"
        else -> ""
    }

    return buildList {
        if (birthday.isNotBlank()) add(ActressAttributeChip(birthday, birthday))
        if (age.isNotBlank()) add(ActressAttributeChip(age, age))
        if (height.isNotBlank()) add(ActressAttributeChip(height, height))
        if (weight.isNotBlank()) add(ActressAttributeChip(weight, weight))
        if (mergedMeasurements.isNotBlank()) {
            add(ActressAttributeChip(mergedMeasurements, mergedMeasurements))
        }
        if (resolvedBirthplace.isNotBlank()) {
            val flag = countryCodeToFlagEmoji(resolvedCode)
            val display = if (flag.isNotBlank()) "$flag $resolvedBirthplace" else resolvedBirthplace
            add(ActressAttributeChip(display, resolvedBirthplace))
        }
        if (nationality.isNotBlank() && !nationality.equals(resolvedBirthplace, ignoreCase = true)) {
            add(ActressAttributeChip("国籍 $nationality", nationality))
        }
        if (astrology.isNotBlank()) {
            val signEmoji = astrologyToEmoji(astrology)
            val display = if (signEmoji.isNotBlank()) "$signEmoji $astrology" else astrology
            add(ActressAttributeChip(display, astrology))
        }
        if (hairColour.isNotBlank()) {
            add(
                ActressAttributeChip(
                    displayText = "发色 $hairColour",
                    copyValue = hairColour,
                    label = "发色",
                    swatchColors = resolveHairColorSwatches(hairColour)
                )
            )
        }
        if (eyeColour.isNotBlank()) {
            add(
                ActressAttributeChip(
                    displayText = "瞳色 $eyeColour",
                    copyValue = eyeColour,
                    label = "瞳色",
                    swatchColors = resolveEyeColorSwatches(eyeColour)
                )
            )
        }
        if (tattoos.isNotBlank()) {
            add(
                ActressAttributeChip(
                    displayText = "纹身 $tattoos",
                    copyValue = tattoos,
                    unlimitedLines = true
                )
            )
        }
        if (piercings.isNotBlank()) {
            add(
                ActressAttributeChip(
                    displayText = "穿孔 $piercings",
                    copyValue = piercings,
                    unlimitedLines = true
                )
            )
        }
    }
}

private fun isLikelyJapanLocation(location: String, siteId: String): Boolean {
    val lower = location.lowercase(Locale.ROOT)
    if (JAPAN_PREFECTURE_KEYWORDS.any { lower.contains(it) }) return true
    return isDefaultClusterSite(siteId) && lower.contains("jp")
}

internal fun resolveHairColorSwatches(raw: String): List<Color> =
    resolveColorSwatches(raw, HAIR_COLOR_MAP)

internal fun resolveEyeColorSwatches(raw: String): List<Color> =
    resolveColorSwatches(raw, EYE_COLOR_MAP)

private fun resolveColorSwatches(raw: String, table: List<Pair<String, Color>>): List<Color> {
    val parts = raw.lowercase(Locale.ROOT)
        .split('/', ',', '&', '|')
        .map { it.trim() }
        .filter { it.isNotBlank() }
    val colors = LinkedHashSet<Color>()
    for (part in parts) {
        val hit = table.firstOrNull { (key, _) -> part.contains(key) }?.second
        if (hit != null) colors += hit
    }
    return colors.toList()
}

// 长词排在短词前，避免 "dark blonde" 被 "blonde" 抢先匹配
private val HAIR_COLOR_MAP: List<Pair<String, Color>> = listOf(
    "platinum blonde" to Color(0xFFF2E8CF),
    "platinum" to Color(0xFFECE6D8),
    "dirty blonde" to Color(0xFFC2A36B),
    "strawberry blonde" to Color(0xFFD88E5E),
    "light blonde" to Color(0xFFEED891),
    "dark blonde" to Color(0xFFA8894C),
    "blonde" to Color(0xFFE5C158),
    "blond" to Color(0xFFE5C158),
    "light brown" to Color(0xFF9C6F44),
    "dark brown" to Color(0xFF3E2723),
    "chestnut" to Color(0xFF7B3F2A),
    "brunette" to Color(0xFF5D3A24),
    "auburn" to Color(0xFF8C3B2B),
    "copper" to Color(0xFFB85D2F),
    "ginger" to Color(0xFFC86428),
    "brown" to Color(0xFF6B442A),
    "black" to Color(0xFF1F1F1F),
    "silver" to Color(0xFFC0C5CE),
    "grey" to Color(0xFF8E9299),
    "gray" to Color(0xFF8E9299),
    "white" to Color(0xFFF5F5F5),
    "pink" to Color(0xFFE57BA2),
    "purple" to Color(0xFF8B5FBF),
    "violet" to Color(0xFF7F5AF0),
    "blue" to Color(0xFF4A7FD1),
    "green" to Color(0xFF4FA169),
    "red" to Color(0xFFB83227)
)

private val EYE_COLOR_MAP: List<Pair<String, Color>> = listOf(
    "dark brown" to Color(0xFF3D2518),
    "light brown" to Color(0xFF8E5E36),
    "light blue" to Color(0xFF7CB4E8),
    "dark blue" to Color(0xFF28558F),
    "blue-green" to Color(0xFF3A9D8F),
    "hazel" to Color(0xFF9A7B3E),
    "amber" to Color(0xFFD08C2D),
    "honey" to Color(0xFFC99738),
    "brown" to Color(0xFF654321),
    "black" to Color(0xFF222222),
    "blue" to Color(0xFF3E82CF),
    "green" to Color(0xFF4A9960),
    "grey" to Color(0xFF8E99A2),
    "gray" to Color(0xFF8E99A2),
    "purple" to Color(0xFF8A65B8),
    "red" to Color(0xFFC04030)
)
