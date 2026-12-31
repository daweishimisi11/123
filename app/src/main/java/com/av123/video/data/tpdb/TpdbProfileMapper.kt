package com.av123.video.data.tpdb

import com.av123.video.data.db.AppJson
import com.av123.video.data.model.isUsableAvatarUrl
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.normalizeJapaneseKana
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URLDecoder
import java.time.LocalDate
import java.time.Period
import java.util.Locale
import kotlin.math.roundToInt

/**
 * TPDB REST API 响应宽松解析与数据清洗：
 * - 兼容根对象、`data` 包装及 JSON:API `attributes` 结构，并支持 `/jav` / `/scenes` 场景内的 `parent` 合并；
 * - 头像按 `face` -> `thumbnail` -> `image` 优先提取；
 * - 身高与三围支持英制→公制自动识别与换算（1 inch = 2.54 cm），罩杯独立提取为 `X罩杯`。
 */
object TpdbProfileMapper {

    private val HEIGHT_CM_REGEX = Regex("""(\d{2,3}(?:\.\d+)?)\s*(?:cm)?$""", RegexOption.IGNORE_CASE)
    private val HEIGHT_FT_IN_REGEX = Regex(
        """(\d)\s*(?:'|ft|feet)\s*(\d{1,2}(?:\.\d+)?)?\s*(?:"|in|inch|inches)?""",
        RegexOption.IGNORE_CASE
    )
    private val MEASUREMENTS_REGEX = Regex(
        """(\d{2,3}(?:\.\d+)?)\s*([A-Za-z]{1,2})?\s*(?:["”]|in\b)?\s*[-/]\s*(\d{2,3}(?:\.\d+)?)\s*(?:["”]|in\b)?\s*[-/]\s*(\d{2,3}(?:\.\d+)?)\s*(?:["”]|in\b)?""",
        RegexOption.IGNORE_CASE
    )
    private val CUP_LETTER_REGEX = Regex("""([A-Za-z]{1,2})\s*$""")
    private val INCH_HINT_REGEX = Regex("""["”]|\bin\b|\binch(?:es)?\b""", RegexOption.IGNORE_CASE)
    private val BIRTHDAY_DATE_REGEX = Regex("""^(\d{4}-\d{2}-\d{2})""")
    private val YEAR_REGEX = Regex("""^(\d{4})""")
    private val WEIGHT_KG_REGEX = Regex("""(\d{2,3}(?:\.\d+)?)\s*(?:kg)?$""", RegexOption.IGNORE_CASE)
    private val WEIGHT_LB_REGEX = Regex("""(\d{2,3}(?:\.\d+)?)\s*(?:lbs?|pounds?)$""", RegexOption.IGNORE_CASE)
    private val EMPTY_BODY_MOD_VALUES = setOf(
        "no", "none", "none.", "null", "nil", "n/a", "n/a.", "na",
        "-", "--", "---", "—", "–", "―", "−", "unknown", "nothing",
        "not applicable", "no tattoo", "no tattoos", "no piercing",
        "no piercings", "none known", "无", "無", "暂无", "未知"
    )
    private val PUNCT_ONLY_BODY_MOD_REGEX = Regex("""^[\s\-–—―−_./\\:;,'"`~·•]+$""")
    private val JA_WIKI_REGEX = Regex("""^https?://ja\.wikipedia\.org/wiki/([^?#]+)""", RegexOption.IGNORE_CASE)
    private val WIKI_DISAMBIG_SUFFIX = Regex("""\s*[（(][^()（）]+[）)]$""")

    fun parsePerformersListResponse(
        jsonText: String,
        today: LocalDate = LocalDate.now()
    ): List<TpdbPerformerCandidate> {
        val root = runCatching { AppJson.parseToJsonElement(jsonText) }.getOrNull() ?: return emptyList()
        val items = when (root) {
            is JsonArray -> root
            is JsonObject -> when (val dataEl = root["data"]) {
                is JsonArray -> dataEl
                is JsonObject -> JsonArray(listOf(dataEl))
                else -> if (root.containsKey("name") || root.containsKey("attributes")) {
                    JsonArray(listOf(root))
                } else {
                    JsonArray(emptyList())
                }
            }
            else -> JsonArray(emptyList())
        }
        return deduplicateCandidates(
            items.mapNotNull { (it as? JsonObject)?.let { obj -> parsePerformerObject(obj, today) } }
        )
    }

    fun parseSinglePerformerResponse(
        jsonText: String,
        today: LocalDate = LocalDate.now()
    ): TpdbPerformerCandidate? {
        val root = runCatching { AppJson.parseToJsonElement(jsonText) }.getOrNull() ?: return null
        val target = when (root) {
            is JsonObject -> (root["data"] as? JsonObject) ?: root
            is JsonArray -> root.firstOrNull() as? JsonObject ?: return null
            else -> return null
        }
        return parsePerformerObject(target, today)
    }

    fun parseJavScenePerformersResponse(
        jsonText: String,
        today: LocalDate = LocalDate.now()
    ): List<TpdbPerformerCandidate> {
        val root = runCatching { AppJson.parseToJsonElement(jsonText) }.getOrNull() ?: return emptyList()
        val scenes = when (root) {
            is JsonArray -> root
            is JsonObject -> when (val dataEl = root["data"]) {
                is JsonArray -> dataEl
                is JsonObject -> JsonArray(listOf(dataEl))
                else -> JsonArray(listOf(root))
            }
            else -> return emptyList()
        }
        val collected = mutableListOf<TpdbPerformerCandidate>()
        for (sceneEl in scenes) {
            val sceneObj = unwrapAttributes(sceneEl as? JsonObject ?: continue)
            val performers = (sceneObj["performers"] as? JsonArray) ?: continue
            for (perfEl in performers) {
                val perfObj = perfEl as? JsonObject ?: continue
                parsePerformerObject(perfObj, today)?.let { collected += it }
            }
        }
        return deduplicateCandidates(collected)
    }

    internal fun parsePerformerObject(
        rawObj: JsonObject,
        today: LocalDate = LocalDate.now()
    ): TpdbPerformerCandidate? {
        val base = unwrapAttributes(rawObj)
        val parentObj = (base["parent"] as? JsonObject)?.let(::unwrapAttributes)
        val primary = parentObj ?: base
        val fallback = if (parentObj != null) base else null

        val name = firstNonBlankString(primary, fallback, "name", "full_name")
            .ifBlank { return null }
        val id = firstNonBlankString(primary, fallback, "id", "uuid", "_id", "slug")
            .ifBlank { name.lowercase() }
        val slug = firstNonBlankString(primary, fallback, "slug")

        val primaryExtras = extractExtras(primary)
        val fallbackExtras = fallback?.let(::extractExtras)

        val avatarUrl = pickAvatarUrl(primary, fallback)
        val imageUrls = collectImageUrls(primary, fallback, avatarUrl)

        val rawAliases = collectAliases(primary, fallback, primaryExtras, fallbackExtras)
        val japaneseFromAliases = rawAliases.firstOrNull { hasJapaneseScript(it) }
            ?.let(::normalizeJapaneseKana)
            .orEmpty()
        val japaneseFromWiki = if (japaneseFromAliases.isBlank()) {
            extractJapaneseNameFromLinks(primaryExtras, fallbackExtras)
        } else {
            ""
        }
        val japaneseName = japaneseFromAliases.ifBlank { japaneseFromWiki }

        val cleanedAliases = buildList {
            val seen = LinkedHashSet<String>()
            fun addAlias(raw: String) {
                val trimmed = raw.trim()
                if (trimmed.isBlank()) return
                if (trimmed.equals(name, ignoreCase = true)) return
                val normKey = if (hasJapaneseScript(trimmed)) normalizeJapaneseKana(trimmed) else trimmed
                if (seen.add(normKey.lowercase())) {
                    add(normKey)
                }
            }
            rawAliases.forEach(::addAlias)
        }

        val birthdayRaw = firstNonBlankString(
            primaryExtras,
            fallbackExtras,
            "birthday"
        ).ifBlank { firstNonBlankString(primary, fallback, "birthday") }
        val birthday = normalizeBirthdayDate(birthdayRaw)
        val age = calculateAgeFromBirthday(birthday, today)

        val heightRaw = firstNonBlankString(
            primaryExtras,
            fallbackExtras,
            "height"
        ).ifBlank { firstNonBlankString(primary, fallback, "height") }
        val height = normalizeTpdbHeight(heightRaw)

        val measurementsRaw = firstNonBlankString(
            primaryExtras,
            fallbackExtras,
            "measurements"
        ).ifBlank { firstNonBlankString(primary, fallback, "measurements") }
        val cupRaw = firstNonBlankString(
            primaryExtras,
            fallbackExtras,
            "cupsize",
            "cup_size",
            "cup"
        ).ifBlank { firstNonBlankString(primary, fallback, "cupsize", "cup_size", "cup") }
        val (measurements, cup) = parseTpdbMeasurements(measurementsRaw, cupRaw)

        val debutRaw = firstNonBlankString(
            primaryExtras,
            fallbackExtras,
            "career_start_year",
            "debut_year",
            "debut"
        ).ifBlank { firstNonBlankString(primary, fallback, "career_start_year", "debut_year") }
        val debut = normalizeDebutYear(debutRaw, today)
        val careerEndRaw = firstNonBlankString(
            primaryExtras,
            fallbackExtras,
            "career_end_year"
        ).ifBlank { firstNonBlankString(primary, fallback, "career_end_year") }
        val careerEndYear = normalizeDebutYear(careerEndRaw, today)

        val ratingRaw = firstNonBlankString(primary, fallback, "rating")
        val rating = normalizeRatingText(ratingRaw)

        val birthplace = firstNonBlankString(
            primaryExtras,
            fallbackExtras,
            "birthplace"
        ).ifBlank { firstNonBlankString(primary, fallback, "birthplace") }
        val birthplaceCode = firstNonBlankString(
            primaryExtras,
            fallbackExtras,
            "birthplace_code"
        ).ifBlank { firstNonBlankString(primary, fallback, "birthplace_code") }
            .uppercase(Locale.ROOT)
            .takeIf { it.length == 2 && it.all { ch -> ch in 'A'..'Z' } }
            .orEmpty()
        val nationality = firstNonBlankString(
            primaryExtras,
            fallbackExtras,
            "nationality"
        )
        val astrology = firstNonBlankString(primaryExtras, fallbackExtras, "astrology")
        val hairColour = firstNonBlankString(primaryExtras, fallbackExtras, "hair_colour", "haircolor")
        val eyeColour = firstNonBlankString(primaryExtras, fallbackExtras, "eye_colour", "eyecolor")
        val weightRaw = firstNonBlankString(primaryExtras, fallbackExtras, "weight")
        val weight = normalizeWeightText(weightRaw)
        val tattoos = sanitizeBodyModText(firstNonBlankString(primaryExtras, fallbackExtras, "tattoos"))
        val piercings = sanitizeBodyModText(firstNonBlankString(primaryExtras, fallbackExtras, "piercings"))
        val bio = firstNonBlankString(primary, fallback, "bio")
            .takeUnless { it.equals("null", ignoreCase = true) }
            .orEmpty()
        val gender = firstNonBlankString(primaryExtras, fallbackExtras, "gender", "sex")
            .ifBlank { firstNonBlankString(primary, fallback, "gender", "sex") }

        return TpdbPerformerCandidate(
            id = id,
            slug = slug,
            name = name,
            japaneseName = japaneseName,
            avatarUrl = avatarUrl,
            imageUrls = imageUrls,
            birthday = birthday,
            age = age,
            height = height,
            measurements = measurements,
            cup = cup,
            debut = debut,
            careerEndYear = careerEndYear,
            rating = rating,
            birthplace = birthplace,
            birthplaceCode = birthplaceCode,
            nationality = nationality,
            astrology = astrology,
            hairColour = hairColour,
            eyeColour = eyeColour,
            weight = weight,
            tattoos = tattoos,
            piercings = piercings,
            aliases = cleanedAliases,
            bio = bio,
            gender = gender
        )
    }

    internal fun normalizeTpdbHeight(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        HEIGHT_CM_REGEX.matchEntire(trimmed)?.let { m ->
            val cm = m.groupValues[1].toDoubleOrNull()?.roundToInt() ?: return ""
            return if (cm in 120..220) "${cm}cm" else ""
        }
        HEIGHT_FT_IN_REGEX.find(trimmed)?.let { m ->
            val feet = m.groupValues[1].toIntOrNull() ?: return ""
            val inches = m.groupValues[2].toDoubleOrNull() ?: 0.0
            if (feet !in 3..7 || inches < 0.0 || inches >= 12.0) return ""
            val cm = ((feet * 12.0 + inches) * 2.54).roundToInt()
            return if (cm in 120..220) "${cm}cm" else ""
        }
        return ""
    }

    internal fun parseTpdbMeasurements(
        measurementsRaw: String,
        cupSizeRaw: String = ""
    ): Pair<String, String> {
        val cleanMeas = measurementsRaw.trim()
        val match = if (cleanMeas.isNotBlank()) MEASUREMENTS_REGEX.find(cleanMeas) else null

        val cupFromMeas = match?.groupValues?.getOrNull(2)?.trim().orEmpty()
            .takeUnless { it.equals("in", ignoreCase = true) || it.equals("cm", ignoreCase = true) }
            .orEmpty()
        val cupFromField = extractCupLetters(cupSizeRaw)
        val cupLetters = cupFromMeas.ifBlank { cupFromField }.uppercase()
        val formattedCup = if (cupLetters.isNotBlank()) "${cupLetters}罩杯" else ""

        if (match == null) {
            return "" to formattedCup
        }

        val b = match.groupValues[1].toDoubleOrNull() ?: return "" to formattedCup
        val w = match.groupValues[3].toDoubleOrNull() ?: return "" to formattedCup
        val h = match.groupValues[4].toDoubleOrNull() ?: return "" to formattedCup

        val explicitInches = INCH_HINT_REGEX.containsMatchIn(cleanMeas)
        val inferredInches = b in 22.0..52.0 && w in 16.0..42.0 && h in 22.0..52.0
        val alreadyMetric = b >= 60.0 && w >= 40.0 && h >= 60.0

        val (cmB, cmW, cmH) = when {
            explicitInches || (!alreadyMetric && inferredInches) -> Triple(
                (b * 2.54).roundToInt(),
                (w * 2.54).roundToInt(),
                (h * 2.54).roundToInt()
            )
            alreadyMetric -> Triple(b.roundToInt(), w.roundToInt(), h.roundToInt())
            else -> return "" to formattedCup
        }

        val isSaneMetric = cmB in 55..150 && cmW in 40..120 && cmH in 55..150 && cmW < cmB && cmW < cmH
        val formattedMeas = if (isSaneMetric) "$cmB-$cmW-$cmH" else ""
        return formattedMeas to formattedCup
    }

    internal fun normalizeBirthdayDate(birthdayRaw: String): String {
        val dateStr = BIRTHDAY_DATE_REGEX.find(birthdayRaw.trim())?.groupValues?.get(1) ?: return ""
        return runCatching { LocalDate.parse(dateStr) }.getOrNull()?.toString().orEmpty()
    }

    internal fun calculateAgeFromBirthday(
        birthdayRaw: String,
        today: LocalDate = LocalDate.now()
    ): String {
        val dateStr = normalizeBirthdayDate(birthdayRaw).ifBlank { return "" }
        val birthDate = runCatching { LocalDate.parse(dateStr) }.getOrNull() ?: return ""
        val years = Period.between(birthDate, today).years
        return if (years in 18..99) "${years}岁" else ""
    }

    private fun extractCupLetters(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        val letters = CUP_LETTER_REGEX.find(trimmed)?.groupValues?.get(1).orEmpty()
        return if (letters.equals("cm", ignoreCase = true) || letters.equals("in", ignoreCase = true)) {
            ""
        } else {
            letters
        }
    }

    private fun normalizeDebutYear(raw: String, today: LocalDate): String {
        val yearStr = YEAR_REGEX.find(raw.trim())?.groupValues?.get(1) ?: return ""
        val year = yearStr.toIntOrNull() ?: return ""
        return if (year in 1950..(today.year + 1)) year.toString() else ""
    }

    internal fun normalizeRatingText(raw: String): String {
        val value = raw.trim().toDoubleOrNull() ?: return ""
        if (value <= 0.0 || value > 5.0) return ""
        return String.format(Locale.US, "%.2f", value)
    }

    internal fun normalizeWeightText(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank() || trimmed.equals("null", ignoreCase = true) || trimmed == "0") return ""
        WEIGHT_KG_REGEX.matchEntire(trimmed)?.let { m ->
            val kg = m.groupValues[1].toDoubleOrNull()?.roundToInt() ?: return ""
            return if (kg in 30..200) "${kg}kg" else ""
        }
        WEIGHT_LB_REGEX.matchEntire(trimmed)?.let { m ->
            val lb = m.groupValues[1].toDoubleOrNull() ?: return ""
            val kg = (lb * 0.45359237).roundToInt()
            return if (kg in 30..200) "${kg}kg" else ""
        }
        return ""
    }

    /** 清洗纹身/穿孔字段：过滤 `no`、`none`、`null`、`no tattoos`、`no piercings`、`-`、`—` 等无实质内容占位 */
    internal fun sanitizeBodyModText(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        if (PUNCT_ONLY_BODY_MOD_REGEX.matches(trimmed)) return ""
        val lower = trimmed.lowercase(Locale.ROOT)
        return if (lower in EMPTY_BODY_MOD_VALUES) "" else trimmed
    }

    /**
     * 对多个精确匹配的 TPDB 候选打分，优先选资料更完整的一条（例如同名或姓名倒置的重复条目）。
     * `birthday` 对演出时年龄最关键，赋予最高权重。
     */
    internal fun scoreCandidateRichness(candidate: TpdbPerformerCandidate): Int {
        var score = 0
        if (normalizeBirthdayDate(candidate.birthday).isNotBlank()) score += 10
        if (candidate.japaneseName.isNotBlank()) score += 3
        if (candidate.height.isNotBlank()) score += 2
        if (candidate.measurements.isNotBlank()) score += 2
        if (candidate.cup.isNotBlank()) score += 2
        if (candidate.weight.isNotBlank()) score += 1
        if (candidate.debut.isNotBlank()) score += 2
        if (candidate.careerEndYear.isNotBlank()) score += 1
        if (candidate.rating.isNotBlank()) score += 1
        if (candidate.birthplace.isNotBlank()) score += 2
        if (candidate.birthplaceCode.isNotBlank()) score += 1
        if (candidate.nationality.isNotBlank()) score += 1
        if (candidate.astrology.isNotBlank()) score += 1
        if (candidate.hairColour.isNotBlank()) score += 1
        if (candidate.eyeColour.isNotBlank()) score += 1
        if (sanitizeBodyModText(candidate.tattoos).isNotBlank()) score += 1
        if (sanitizeBodyModText(candidate.piercings).isNotBlank()) score += 1
        if (candidate.aliases.isNotEmpty()) score += 1
        if (candidate.bio.isNotBlank()) score += 2
        if (candidate.avatarUrl.isNotBlank()) score += 1
        if (candidate.gender.isNotBlank()) score += 1
        return score
    }

    private fun unwrapAttributes(obj: JsonObject): JsonObject {
        val attrs = obj["attributes"] as? JsonObject ?: return obj
        val merged = linkedMapOf<String, JsonElement>()
        obj.forEach { (k, v) -> if (k != "attributes") merged[k] = v }
        attrs.forEach { (k, v) -> merged[k] = v }
        return JsonObject(merged)
    }

    private fun extractExtras(obj: JsonObject): JsonObject? =
        (obj["extras"] as? JsonObject) ?: (obj["extra"] as? JsonObject)

    private fun isHttpImageUrl(raw: String?): Boolean {
        val url = raw?.trim().orEmpty()
        return url.isNotBlank() &&
            isUsableAvatarUrl(url) &&
            (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true))
    }

    private fun collectImageUrls(
        primary: JsonObject,
        fallback: JsonObject?,
        avatarUrl: String
    ): List<String> {
        val collected = LinkedHashSet<String>()
        fun addIfValid(raw: String?) {
            if (isHttpImageUrl(raw)) {
                collected += raw!!.trim()
            }
        }
        fun addFromElement(el: JsonElement?) {
            when (el) {
                is JsonPrimitive -> addIfValid(stringOrNull(el))
                is JsonObject -> {
                    listOf("url", "full", "large", "original", "image", "src").forEach { key ->
                        addIfValid(stringOrNull(el[key]))
                    }
                }
                is JsonArray -> el.forEach(::addFromElement)
                else -> Unit
            }
        }
        fun collectFrom(obj: JsonObject?) {
            if (obj == null) return
            addIfValid(stringOrNull(obj["face"]))
            addIfValid(stringOrNull(obj["image"]))
            addFromElement(obj["posters"])
            addFromElement(obj["poster"])
            addFromElement(obj["images"])
            addIfValid(stringOrNull(obj["full"]))
            addIfValid(stringOrNull(obj["avatar"]))
            addIfValid(stringOrNull(obj["thumbnail"]))
        }
        addIfValid(avatarUrl)
        collectFrom(primary)
        collectFrom(fallback)
        return collected.toList()
    }

    private fun pickAvatarUrl(primary: JsonObject, fallback: JsonObject?): String {
        val candidates = listOf(
            stringOrNull(primary["face"]),
            stringOrNull(primary["thumbnail"]),
            stringOrNull(primary["image"]),
            stringOrNull(fallback?.get("face")),
            stringOrNull(fallback?.get("thumbnail")),
            stringOrNull(fallback?.get("image"))
        )
        return candidates.firstOrNull(::isHttpImageUrl)?.trim().orEmpty()
    }

    private fun collectAliases(
        primary: JsonObject,
        fallback: JsonObject?,
        primaryExtras: JsonObject?,
        fallbackExtras: JsonObject?
    ): List<String> {
        val result = mutableListOf<String>()
        fun extractFromArray(el: JsonElement?) {
            val arr = el as? JsonArray ?: return
            arr.forEach { item ->
                when (item) {
                    is JsonPrimitive -> stringOrNull(item)?.let { result += it }
                    is JsonObject -> {
                        val candidate = stringOrNull(item["name"])
                            ?: stringOrNull(item["alias"])
                            ?: stringOrNull(item["value"])
                        if (!candidate.isNullOrBlank()) result += candidate
                    }
                    else -> Unit
                }
            }
        }
        fun extractFromObj(obj: JsonObject?) {
            if (obj == null) return
            extractFromArray(obj["aliases"])
            listOf("japanese_name", "native_name", "alias", "alias_name").forEach { key ->
                stringOrNull(obj[key])?.let { result += it }
            }
        }
        extractFromObj(primary)
        extractFromObj(primaryExtras)
        extractFromObj(fallback)
        extractFromObj(fallbackExtras)
        return result
    }

    private fun extractJapaneseNameFromLinks(
        primaryExtras: JsonObject?,
        fallbackExtras: JsonObject?
    ): String {
        for (extras in listOfNotNull(primaryExtras, fallbackExtras)) {
            val links = extras["links"] as? JsonObject ?: continue
            for ((_, urlEl) in links) {
                val url = stringOrNull(urlEl) ?: continue
                val rawSlug = JA_WIKI_REGEX.find(url)?.groupValues?.get(1) ?: continue
                val decoded = runCatching { URLDecoder.decode(rawSlug, "UTF-8") }.getOrDefault(rawSlug)
                    .replace('_', ' ')
                    .replace(WIKI_DISAMBIG_SUFFIX, "")
                    .trim()
                if (decoded.isNotBlank() && hasJapaneseScript(decoded)) {
                    return normalizeJapaneseKana(decoded)
                }
            }
        }
        return ""
    }

    private fun firstNonBlankString(
        primary: JsonObject?,
        fallback: JsonObject?,
        vararg keys: String
    ): String {
        for (key in keys) {
            stringOrNull(primary?.get(key))?.takeIf { it.isNotBlank() }?.let { return it.trim() }
        }
        for (key in keys) {
            stringOrNull(fallback?.get(key))?.takeIf { it.isNotBlank() }?.let { return it.trim() }
        }
        return ""
    }

    private fun stringOrNull(el: JsonElement?): String? {
        if (el == null || el is JsonNull) return null
        val prim = el as? JsonPrimitive ?: return null
        val content = prim.contentOrNull?.trim() ?: return null
        if (content.isBlank() || content.equals("null", ignoreCase = true)) return null
        return content
    }

    private fun deduplicateCandidates(list: List<TpdbPerformerCandidate>): List<TpdbPerformerCandidate> {
        val seen = LinkedHashSet<String>()
        val result = mutableListOf<TpdbPerformerCandidate>()
        for (item in list) {
            val key = item.id.ifBlank { item.slug }.ifBlank { item.name.lowercase() }
            if (seen.add(key)) {
                result += item
            }
        }
        return result
    }
}
