package com.av123.video.ui.screens.followed

import com.av123.video.data.repository.FollowedActress
import com.av123.video.data.source.isJapaneseScriptChar

private fun isCompactSpace(ch: Char): Boolean = ch == '\u3000' || ch.isWhitespace()
private fun isOpenParen(ch: Char): Boolean = ch == '(' || ch == '（'
private fun isCloseParen(ch: Char): Boolean = ch == ')' || ch == '）'
private fun isAliasDelimiter(ch: Char): Boolean =
    ch == ',' || ch == '，' || ch == '、' || ch == '､' || ch == '/' || ch == '|'

private fun isDuplicateCompactName(primary: String, candidate: String): Boolean {
    if (primary.isEmpty() || candidate.isEmpty()) return false
    return primary.equals(candidate, ignoreCase = true) ||
        primary.contains(candidate, ignoreCase = true)
}

/**
 * 单遍扫描提取括号外主体文本及首个括号位置（处理嵌套括号、全角空格及空白折叠）。
 */
private inline fun scanOutsideParens(
    raw: String,
    start: Int,
    end: Int,
    onResult: (outside: String, firstParenIdx: Int) -> Unit
) {
    var depth = 0
    var firstParenIdx = -1
    var pendingSpace = false
    val sb = StringBuilder(end - start)
    for (i in start until end) {
        val ch = raw[i]
        when {
            isOpenParen(ch) -> {
                if (firstParenIdx < 0) firstParenIdx = i
                if (depth == 0 && sb.isNotEmpty()) pendingSpace = true
                depth++
            }
            isCloseParen(ch) && depth > 0 -> {
                depth--
                if (depth == 0 && sb.isNotEmpty()) pendingSpace = true
            }
            depth == 0 -> {
                if (isCompactSpace(ch)) {
                    if (sb.isNotEmpty()) pendingSpace = true
                } else {
                    if (pendingSpace) {
                        sb.append(' ')
                        pendingSpace = false
                    }
                    sb.append(ch)
                }
            }
        }
    }
    onResult(sb.toString(), firstParenIdx)
}

/**
 * 从首个括号位置起单遍扫描，命中第一个非空括号别名后立即返回（不再重复与英文主名比对）。
 */
private fun extractFirstParenAlias(
    raw: String,
    firstParenIdx: Int,
    end: Int
): String {
    var depth = 0
    val token = StringBuilder()
    var pendingSpace = false
    for (i in firstParenIdx until end) {
        val ch = raw[i]
        when {
            isOpenParen(ch) -> {
                if (depth > 0 && token.isNotEmpty()) return token.toString()
                pendingSpace = false
                depth++
            }
            isCloseParen(ch) -> {
                if (depth > 0) {
                    if (token.isNotEmpty()) return token.toString()
                    pendingSpace = false
                    depth--
                }
            }
            depth > 0 -> {
                when {
                    isAliasDelimiter(ch) -> {
                        if (token.isNotEmpty()) return token.toString()
                        pendingSpace = false
                    }
                    isCompactSpace(ch) -> if (token.isNotEmpty()) pendingSpace = true
                    else -> {
                        if (pendingSpace) {
                            token.append(' ')
                            pendingSpace = false
                        }
                        token.append(ch)
                    }
                }
            }
        }
    }
    return token.toString()
}

private fun stripAllParenCharsAndCollapseSpaces(raw: String, start: Int, end: Int): String {
    val sb = StringBuilder(end - start)
    var pendingSpace = false
    for (i in start until end) {
        val ch = raw[i]
        if (isOpenParen(ch) || isCloseParen(ch) || isCompactSpace(ch)) {
            if (sb.isNotEmpty()) pendingSpace = true
        } else {
            if (pendingSpace) {
                sb.append(' ')
                pendingSpace = false
            }
            sb.append(ch)
        }
    }
    return sb.toString()
}

private fun trimmedBounds(raw: String, includeFullWidthSpace: Boolean): Pair<Int, Int> {
    var start = 0
    var end = raw.length
    while (start < end && (if (includeFullWidthSpace) isCompactSpace(raw[start]) else raw[start] <= ' ')) {
        start++
    }
    while (end > start && (if (includeFullWidthSpace) isCompactSpace(raw[end - 1]) else raw[end - 1] <= ' ')) {
        end--
    }
    return start to end
}

/**
 * 为关注页紧凑展示（胶囊 / 分段头）格式化名称：
 * 剥离 `(...)` / `（...）` 别名后缀；若整串均被括号包裹，则回退保留去括号后的非空文本。
 */
internal fun formatJapaneseNameForCompactDisplay(raw: String): String {
    val (start, end) = trimmedBounds(raw, includeFullWidthSpace = true)
    if (start >= end) return ""
    var result = ""
    scanOutsideParens(raw, start, end) { outside, firstParenIdx ->
        result = if (outside.isNotEmpty() || firstParenIdx < 0) {
            outside
        } else {
            stripAllParenCharsAndCollapseSpaces(raw, start, end)
        }
    }
    return result
}

private fun normalizeCompactPrimaryName(raw: String): String {
    val (start, end) = trimmedBounds(raw, includeFullWidthSpace = false)
    if (start >= end) return ""
    var hasParen = false
    var hasJapanese = false
    for (i in start until end) {
        val ch = raw[i]
        if ((ch in 'a'..'z') || (ch in 'A'..'Z')) {
            // 包含拉丁字母时不剥离括号，提前结束扫描
            return raw.substring(start, end)
        }
        if (!hasParen && (isOpenParen(ch) || isCloseParen(ch))) {
            hasParen = true
        } else if (!hasJapanese && isJapaneseScriptChar(ch)) {
            hasJapanese = true
        }
    }
    val trimmed = raw.substring(start, end)
    return if (hasParen && hasJapanese) formatJapaneseNameForCompactDisplay(trimmed) else trimmed
}

/**
 * 统一解析关注页内页展示用的 `(英文/主名, 次要名)`：
 * - 不限制次要名必须为日语（英文或其他语言均保留）；
 * - 优先取次要名括号外部分，若其为空或与英文主名重复，则从括号内直接取首个非空别名。
 */
private fun resolveActressCompactNames(actress: FollowedActress): Pair<String, String> {
    val cleanPrimary = normalizeCompactPrimaryName(actress.name)
    val (start, end) = trimmedBounds(actress.japaneseName, includeFullWidthSpace = true)
    if (start >= end) return cleanPrimary to ""

    var resolvedSecondary = ""
    scanOutsideParens(actress.japaneseName, start, end) { outside, firstParenIdx ->
        resolvedSecondary = if (outside.isNotEmpty() && !isDuplicateCompactName(cleanPrimary, outside)) {
            outside
        } else if (firstParenIdx >= 0) {
            extractFirstParenAlias(actress.japaneseName, firstParenIdx, end)
        } else {
            ""
        }
    }
    return cleanPrimary to resolvedSecondary
}

internal fun resolveCompactActressLines(actress: FollowedActress): Pair<String, String> {
    val (primaryName, secondaryName) = resolveActressCompactNames(actress)
    return if (primaryName.isNotEmpty()) primaryName to secondaryName else secondaryName to ""
}

internal fun resolveFeedSectionActressLines(actress: FollowedActress): Pair<String, String> {
    val (primaryName, secondaryName) = resolveActressCompactNames(actress)
    return if (secondaryName.isNotEmpty()) secondaryName to primaryName else primaryName to ""
}

/** 左侧竖栏显示名：优先日文/次要名（已去括号别名），缺失时回退英文/主名 */
internal fun resolveFollowedRailName(actress: FollowedActress): String {
    val (preferred, fallback) = resolveFeedSectionActressLines(actress)
    return preferred.ifBlank { fallback }
}
