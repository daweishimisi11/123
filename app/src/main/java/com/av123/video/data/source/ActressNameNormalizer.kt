package com.av123.video.data.source

import java.text.Normalizer

private val HALF_WIDTH_KANA_RUN = Regex("""[\uFF61-\uFF9F]+""")
private val COLLAPSE_WHITESPACE = Regex("""\s+""")
private val ACTRESS_DETAIL_PATH = Regex("""^(?:/[a-zA-Z]{2,5})?/(?:actresses|idol)/([^/]+)$""")
private val LEADING_LOCALE_SEGMENT = Regex("""^/[a-zA-Z]{2,5}(?=/|$)""")
private val ALIAS_PREFIX_REGEX = Regex("""^(?:also\s+known\s+as|別名|别名|aka)\s*[:：]\s*""", RegexOption.IGNORE_CASE)
private val ALIAS_SPLIT_REGEX = Regex("""[,，、/|]+""")
private val PAREN_SEGMENT_REGEX = Regex("""[（(]([^()（）]+)[）)]""")
private val MATCH_PUNCTUATION_REGEX = Regex("""[\s・･·‧\-－—_.,，。'"`()（）\[\]【】]""")

private val KANJI_VARIANT_MAP = mapOf(
    '澤' to '沢',
    '亞' to '亜',
    '櫻' to '桜',
    '濱' to '浜',
    '遙' to '遥',
    '眞' to '真',
    '惠' to '恵',
    '廣' to '広',
    '壽' to '寿',
    '實' to '実',
    '齋' to '斎',
    '齊' to '斉',
    '邊' to '辺',
    '邉' to '辺',
    '榮' to '栄',
    '國' to '国',
    '嶋' to '島',
    '髙' to '高',
    '﨑' to '崎',
    '萬' to '万',
    '龍' to '竜',
    '靜' to '静',
    '繪' to '絵',
    '藝' to '芸',
    '圓' to '円',
    '體' to '体',
    '學' to '学',
    '寶' to '宝',
    '彌' to '弥',
    '條' to '条',
    '劍' to '剣',
    '鐵' to '鉄'
)

/**
 * 演员搜索词解析结果：
 * - [serverQuery]：剥离 `=`/`＝` 前缀后提交给站点 `?q=` 的关键词；
 * - [exactName]：启用精准匹配时的目标姓名；普通搜索为 null。
 */
internal data class ActressSearchQuery(
    val serverQuery: String,
    val exactName: String?
)

/**
 * 解析演员搜索框输入：以半角 `=` 或全角 `＝` 开头时进入精准匹配模式，
 * 例如 `=葵` 会向站点请求 `q=葵`，并在本地仅保留名称精确等于“葵”的结果。
 */
internal fun parseActressSearchQuery(raw: String): ActressSearchQuery {
    val normalized = raw.replace('\u3000', ' ').trim()
    if (normalized.isEmpty()) return ActressSearchQuery(serverQuery = "", exactName = null)
    val first = normalized.first()
    if (first == '=' || first == '\uFF1D') {
        val target = normalized.drop(1).trim().replace(COLLAPSE_WHITESPACE, " ")
        return if (target.isEmpty()) {
            ActressSearchQuery(serverQuery = "", exactName = null)
        } else {
            ActressSearchQuery(serverQuery = target, exactName = target)
        }
    }
    return ActressSearchQuery(
        serverQuery = normalized.replace(COLLAPSE_WHITESPACE, " "),
        exactName = null
    )
}

/** 将输入规范化为可持久化/回显的搜索词（精准模式统一用半角 `=` 前缀） */
internal fun formatActressSearchInput(raw: String): String {
    val parsed = parseActressSearchQuery(raw)
    return if (parsed.exactName != null) "=${parsed.exactName}" else parsed.serverQuery
}

/** 输入是否带有精准匹配前缀（含刚输入 `=` 尚未键入关键词的状态） */
internal fun hasExactActressPrefix(raw: String): Boolean =
    raw.replace('\u3000', ' ').trimStart().let {
        it.startsWith('=') || it.startsWith('\uFF1D')
    }

/** 在普通搜索与 `=` 精准搜索之间切换输入文本 */
internal fun toggleExactActressQuery(raw: String): String {
    val parsed = parseActressSearchQuery(raw)
    return when {
        hasExactActressPrefix(raw) -> parsed.serverQuery
        parsed.serverQuery.isNotEmpty() -> "=${parsed.serverQuery}"
        else -> "="
    }
}

/** 规范化演员名称用于精准比对（全角/半角假名、全角空格、连续空白归一） */
private fun normalizeActressMatchText(text: String): String =
    normalizeJapaneseKana(text.replace('\u3000', ' '))

/** 判断候选名称是否与精准目标完全一致（忽略大小写与假名全半角差异） */
internal fun matchesExactActressName(candidateName: String, exactTarget: String): Boolean {
    val candidate = normalizeActressMatchText(candidateName)
    val target = normalizeActressMatchText(exactTarget)
    return candidate.isNotBlank() && candidate.equals(target, ignoreCase = true)
}

/**
 * 把半角片假名及半角日文标点（`\uFF61-\uFF9F`）规范化为全角片假名（含浊音/半浊音合成，
 * 如 `ﾐｳ` -> `ミウ`、`ｶﾞ` -> `ガ`、`ﾊﾟ` -> `パ`），并折叠多余空白。
 */
internal fun normalizeJapaneseKana(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return ""
    val halfWidthFixed = HALF_WIDTH_KANA_RUN.replace(trimmed) { match ->
        Normalizer.normalize(match.value, Normalizer.Form.NFKC)
    }
    return Normalizer.normalize(halfWidthFixed, Normalizer.Form.NFC)
        .replace(Regex("""\s+"""), " ")
        .trim()
}

/** 是否包含平假名、片假名或汉字，避免日文站回退展示纯英文时重复拼接 */
internal fun hasJapaneseScript(text: String): Boolean =
    text.any { ch ->
        val code = ch.code
        code in 0x3040..0x309F || // 平假名
            code in 0x30A0..0x30FF || // 片假名
            code in 0xFF66..0xFF9F || // 半角片假名
            code in 0x4E00..0x9FFF || // CJK 统一表意文字
            code in 0x3400..0x4DBF || // CJK 扩展 A
            code == 0x3005 // 々
    }

/** 若 [japaneseName] 为有效日文名且未重复，则返回 `英文名 (日文名)` */
internal fun formatActressBilingualName(englishName: String, japaneseName: String): String {
    val en = englishName.trim()
    val ja = normalizeJapaneseKana(japaneseName)
    if (en.isBlank()) return ja
    if (ja.isBlank() || ja.equals(en, ignoreCase = true) || !hasJapaneseScript(ja)) {
        return en
    }
    if (en.contains(ja)) return en
    return "$en ($ja)"
}

/** 从演员个人页或详情页演员链接提取演员 slug（纯 `/actresses` 索引页返回 null） */
internal fun extractActressSlugFromPath(path: String): String? {
    val clean = path.substringBefore('?').substringBefore('#').trimEnd('/')
    if (clean.isBlank()) return null
    return ACTRESS_DETAIL_PATH.find(clean)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
}

/** 把同站相对路径转换为日文语种路径（`/ja/...`），保留查询串 */
internal fun toJapaneseLocalePath(path: String, currentLocalePath: String = "/cn"): String? {
    val trimmed = path.trim()
    if (trimmed.isBlank()) return null
    val queryIndex = trimmed.indexOf('?')
    val rawPath = if (queryIndex >= 0) trimmed.substring(0, queryIndex) else trimmed
    val rawQuery = if (queryIndex >= 0) trimmed.substring(queryIndex) else ""

    val normalizedPath = if (rawPath.startsWith("/")) rawPath else "/$rawPath"
    val normalizedLocale = "/" + currentLocalePath.trim('/').lowercase()
    val jaPath = when {
        normalizedPath == "/ja" || normalizedPath.startsWith("/ja/") -> normalizedPath
        normalizedLocale.length > 1 &&
            (normalizedPath.equals(normalizedLocale, ignoreCase = true) ||
                normalizedPath.startsWith("$normalizedLocale/", ignoreCase = true)) -> {
            "/ja" + normalizedPath.substring(normalizedLocale.length)
        }
        LEADING_LOCALE_SEGMENT.containsMatchIn(normalizedPath) -> {
            LEADING_LOCALE_SEGMENT.replaceFirst(normalizedPath, "/ja")
        }
        else -> "/ja$normalizedPath"
    }
    return jaPath + rawQuery
}

/** 把同站完整 URL 或相对路径转换为对应的日文语种完整 URL */
internal fun toJapaneseLocaleUrl(
    url: String,
    baseUrl: String,
    currentLocalePath: String = "/cn"
): String? {
    val raw = url.trim()
    if (raw.isBlank()) return null
    val sitePath = if (raw.startsWith("http://", ignoreCase = true) ||
        raw.startsWith("https://", ignoreCase = true)
    ) {
        val siteHost = SiteUrls.host(baseUrl)
        val urlHost = SiteUrls.host(raw)
        if (!siteHost.isNullOrBlank() && !urlHost.equals(siteHost, ignoreCase = true)) {
            return null
        }
        SiteUrls.pathAndQuery(raw)
    } else {
        raw
    }
    val jaPath = toJapaneseLocalePath(sitePath, currentLocalePath) ?: return null
    return baseUrl.trimEnd('/') + "/" + jaPath.trimStart('/')
}

/**
 * 从 LtxJav `#aliasOf`（如 `"Also known as: 三上悠亜"` 或 `"別名: Yua Mikami (三上悠亜)"`）
 * 提取规范化后的日文原名；未包含日文字符时返回空串。
 */
internal fun extractLtxAliasJapaneseName(rawAliasText: String): String {
    val cleaned = rawAliasText.replace('\u3000', ' ').trim()
        .replace(ALIAS_PREFIX_REGEX, "")
        .trim()
    if (cleaned.isBlank()) return ""
    val segments = cleaned.split(ALIAS_SPLIT_REGEX)
    for (segment in segments) {
        val parenJa = PAREN_SEGMENT_REGEX.findAll(segment)
            .map { normalizeJapaneseKana(it.groupValues[1]) }
            .firstOrNull { it.isNotBlank() && hasJapaneseScript(it) }
        val outside = normalizeJapaneseKana(PAREN_SEGMENT_REGEX.replace(segment, " "))
        when {
            outside.isNotBlank() && hasJapaneseScript(outside) -> {
                // 若外部仅含日文或不含拉丁字母，直接取外部；若外部夹杂英文且括号内有日文则优先括号内日文名
                val hasLatin = outside.any { it in 'a'..'z' || it in 'A'..'Z' }
                return if (hasLatin && !parenJa.isNullOrBlank()) parenJa else outside
            }
            !parenJa.isNullOrBlank() -> return parenJa
        }
    }
    return ""
}

/** 将全角片假名（ァ-ヶ）折叠为平假名（ぁ-ゖ），用于跨站女优名匹配 */
internal fun foldKatakanaToHiragana(text: String): String = buildString(text.length) {
    text.forEach { ch ->
        if (ch in '\u30A1'..'\u30F6') {
            append((ch.code - 0x60).toChar())
        } else {
            append(ch)
        }
    }
}

/** 将平假名（ぁ-ゖ）折叠为全角片假名（ァ-ヶ），用于跨站检索兜底 */
internal fun foldHiraganaToKatakana(text: String): String = buildString(text.length) {
    text.forEach { ch ->
        if (ch in '\u3041'..'\u3096') {
            append((ch.code + 0x60).toChar())
        } else {
            append(ch)
        }
    }
}

/**
 * 生成跨站女优精确匹配的归一化 Key（平假名统一折叠 + 常见旧字体/异体字统一 + 去除空格与中点符号 + 小写英文保留）。
 */
internal fun normalizeActressMatchKey(name: String): String {
    val normalized = foldKatakanaToHiragana(normalizeJapaneseKana(name.replace('\u3000', ' ')))
        .replace(MATCH_PUNCTUATION_REGEX, "")
    val foldedKanji = buildString(normalized.length) {
        normalized.forEach { ch ->
            append(KANJI_VARIANT_MAP[ch] ?: ch)
        }
    }
    return foldedKanji.trim().lowercase()
}

/**
 * 判断演员头像 URL 是否属于 LTX 站点头像（如 `https://ltxjav.com/avatars/xxx.webp` 或 `/avatars/xxx.webp`）。
 */
internal fun isLtxActressAvatarUrl(url: String, ltxBaseUrl: String = ""): Boolean {
    val trimmed = url.trim()
    if (!com.av123.video.data.model.isUsableAvatarUrl(trimmed)) return false
    val lower = trimmed.lowercase()
    val ltxHost = ltxBaseUrl.takeIf { it.isNotBlank() }?.let(SiteUrls::host)?.lowercase().orEmpty()
    val urlHost = SiteUrls.host(trimmed)?.lowercase().orEmpty()
    if (ltxHost.isNotBlank() && urlHost == ltxHost) return true
    if (urlHost.contains("ltxjav")) return true
    return !trimmed.startsWith("http://", ignoreCase = true) &&
        !trimmed.startsWith("https://", ignoreCase = true) &&
        lower.startsWith("/avatars/")
}

/**
 * 判断演员头像 URL 是否为可用且非 LTX 的 123av 优先头像。
 */
internal fun isPreferred123ActressAvatarUrl(url: String, ltxBaseUrl: String = ""): Boolean =
    com.av123.video.data.model.isUsableAvatarUrl(url) && !isLtxActressAvatarUrl(url, ltxBaseUrl)
