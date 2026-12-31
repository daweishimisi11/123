package com.av123.video.data.tpdb

import com.av123.video.data.net.HttpClient
import com.av123.video.data.net.HttpRequestException
import com.av123.video.data.source.buildEnglishSearchFallbackQueries
import com.av123.video.data.source.extractActressNameVariants
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.normalizeEnglishRomajiToken
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.net.URLEncoder
import java.text.Normalizer

/**
 * ThePornDB (TPDB) REST API 客户端：
 * - 复用全局 [HttpClient.client]（不新建 OkHttpClient）；
 * - 仅在用户主动触发搜索/编号反查时携带个人 Bearer Token 请求，不后台静默扫盘或外泄 Token。
 */
class TpdbClient(
    private val baseUrl: String = DEFAULT_TPDB_BASE_URL
) {

    suspend fun searchPerformers(query: String, token: String): List<TpdbPerformerCandidate> =
        searchPerformersWithRateLimit(query, token).candidates

    /**
     * WESTERN 策略直查 `/performers?q={name}`（不做日文/罗马音多轮变体），
     * 并透出 `X-RateLimit-Remaining` 与 `Retry-After` 供自动补全器做并发降级与 429 退避。
     */
    suspend fun searchPerformersWestern(query: String, token: String): TpdbSearchResult =
        searchPerformersWithRateLimit(query, token)

    suspend fun searchPerformersWithRateLimit(query: String, token: String): TpdbSearchResult {
        val cleanQuery = query.trim()
        val cleanToken = token.trim()
        if (cleanQuery.isBlank() || cleanToken.isBlank()) {
            return TpdbSearchResult(candidates = emptyList())
        }
        val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
        val url = "${baseUrl.trimEnd('/')}/performers?q=$encoded"
        val response = executeAuthorizedGetResponse(url, cleanToken)
        return TpdbSearchResult(
            candidates = TpdbProfileMapper.parsePerformersListResponse(response.body),
            rateLimitRemaining = parseRateLimitRemaining(response.headers),
            retryAfterSeconds = parseRetryAfterSeconds(response.headers)
        )
    }

    suspend fun fetchPerformerDetail(idOrSlug: String, token: String): TpdbPerformerCandidate? {
        val cleanId = idOrSlug.trim()
        val cleanToken = token.trim()
        if (cleanId.isBlank() || cleanToken.isBlank()) return null
        val encoded = URLEncoder.encode(cleanId, "UTF-8")
        val url = "${baseUrl.trimEnd('/')}/performers/$encoded"
        val body = executeAuthorizedGet(url, cleanToken)
        return TpdbProfileMapper.parseSinglePerformerResponse(body)
    }

    /**
     * 按当前创作者名称自动生成多变体检索（原名、倒序名、常见外来语拼写等价词、日文名），
     * 汇总去重候选。遇到鉴权失败或限流立即上抛给 UI 提示。
     */
    suspend fun searchPerformersMultiVariant(
        name: String,
        japaneseName: String,
        token: String
    ): List<TpdbPerformerCandidate> {
        if (token.isBlank()) return emptyList()
        val queries = buildSearchVariants(name, japaneseName)
        if (queries.isEmpty()) return emptyList()
        val targetKeys = buildExactTargetKeys(name, japaneseName)
        val collected = mutableListOf<TpdbPerformerCandidate>()
        val seenIds = LinkedHashSet<String>()
        for ((index, q) in queries.take(MAX_VARIANT_REQUESTS).withIndex()) {
            val batch = searchPerformers(q, token)
            for (candidate in batch) {
                val key = candidate.id.ifBlank { candidate.slug }.ifBlank { normalizeExactName(candidate.name) }
                if (seenIds.add(key)) {
                    collected += candidate
                }
            }
            // OR 提前终止：任意一轮命中精确候选，或首轮已召回足量候选时才停止，避免 1 条模糊错配截断后续变体
            if (collected.any { isExactCandidate(it, targetKeys) }) break
            if (index == 0 && collected.size >= ENOUGH_FIRST_ROUND_CANDIDATES) break
            if (collected.size >= MAX_COLLECTED_CANDIDATES) break
        }
        return collected.sortedByDescending { isExactCandidate(it, targetKeys) }
    }

    /**
     * 编号反查兜底：先查 `/jav?q={code}`，无结果时回退 `/scenes?parse={code}`，
     * 提取参演创作者列表（并合并 `parent` 规范资料）。
     */
    suspend fun lookupPerformersByCode(code: String, token: String): List<TpdbPerformerCandidate> {
        val cleanCode = code.trim()
        val cleanToken = token.trim()
        if (cleanCode.isBlank() || cleanToken.isBlank()) return emptyList()
        val encoded = URLEncoder.encode(cleanCode, "UTF-8")
        val javUrl = "${baseUrl.trimEnd('/')}/jav?q=$encoded"
        val javBody = executeAuthorizedGet(javUrl, cleanToken)
        val fromJav = TpdbProfileMapper.parseJavScenePerformersResponse(javBody)
        if (fromJav.isNotEmpty()) return fromJav

        val scenesUrl = "${baseUrl.trimEnd('/')}/scenes?parse=$encoded"
        val scenesBody = executeAuthorizedGet(scenesUrl, cleanToken)
        return TpdbProfileMapper.parseJavScenePerformersResponse(scenesBody)
    }

    internal fun buildSearchVariants(name: String, japaneseName: String): List<String> {
        val variants = linkedSetOf<String>()
        val seenNormalized = hashSetOf<String>()
        fun addVariant(raw: String) {
            val clean = raw.replace('\u3000', ' ').trim().replace(COLLAPSE_WHITESPACE, " ")
            if (clean.isNotBlank() && seenNormalized.add(clean.lowercase())) {
                variants += clean
            }
        }

        val nameParts = extractActressNameVariants(name)
        val primaryEnglish = nameParts
            .firstOrNull { !hasJapaneseScript(it) }
            .orEmpty()
            .replace('\u3000', ' ')
            .trim()
            .replace(COLLAPSE_WHITESPACE, " ")
        if (primaryEnglish.isNotBlank()) {
            addVariant(primaryEnglish)
            val words = primaryEnglish.split(' ').filter { it.isNotBlank() }
            if (words.size == 2) {
                addVariant("${words[1]} ${words[0]}")
            }
        }
        val cleanJa = japaneseName.trim().ifBlank {
            nameParts.firstOrNull { hasJapaneseScript(it) }.orEmpty().trim()
        }
        if (cleanJa.isNotBlank() && hasJapaneseScript(cleanJa)) {
            addVariant(cleanJa)
        }
        if (primaryEnglish.isNotBlank()) {
            buildEnglishSearchFallbackQueries(primaryEnglish).forEach { fallback ->
                if (fallback.contains(' ')) addVariant(fallback)
            }
            val words = primaryEnglish.split(' ').filter { it.isNotBlank() }
            val foldedWords = words.map { word ->
                val norm = normalizeEnglishRomajiToken(word)
                when {
                    norm.equals(word, ignoreCase = true) -> word
                    word.firstOrNull()?.isUpperCase() == true -> norm.replaceFirstChar { it.uppercaseChar() }
                    else -> norm
                }
            }
            val foldedPhrase = foldedWords.joinToString(" ")
            if (foldedPhrase.isNotBlank() && !foldedPhrase.equals(primaryEnglish, ignoreCase = true)) {
                addVariant(foldedPhrase)
                if (foldedWords.size == 2) {
                    addVariant("${foldedWords[1]} ${foldedWords[0]}")
                }
            }
        }
        if (variants.isEmpty() && name.isNotBlank()) {
            addVariant(name)
        }
        return variants.toList()
    }

    internal fun buildExactTargetKeys(name: String, japaneseName: String): Set<String> {
        val keys = LinkedHashSet<String>()
        fun add(raw: String) {
            normalizeExactName(raw).takeIf { it.isNotBlank() }?.let { keys += it }
        }
        add(name)
        add(japaneseName)
        val allVariants = extractActressNameVariants(name) + extractActressNameVariants(japaneseName)
        allVariants.forEach { variant ->
            add(variant)
            if (!hasJapaneseScript(variant)) {
                val words = variant.trim().split(COLLAPSE_WHITESPACE).filter { it.isNotBlank() }
                if (words.size == 2) {
                    add("${words[1]} ${words[0]}")
                }
            }
        }
        return keys
    }

    internal fun isExactCandidate(
        candidate: TpdbPerformerCandidate,
        targetKeys: Set<String>
    ): Boolean {
        if (targetKeys.isEmpty()) return false
        fun matches(raw: String): Boolean {
            val norm = normalizeExactName(raw)
            return norm.isNotBlank() && norm in targetKeys
        }
        return matches(candidate.name) ||
            matches(candidate.japaneseName) ||
            candidate.aliases.any(::matches)
    }

    private fun normalizeExactName(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        return Normalizer.normalize(trimmed, Normalizer.Form.NFKC)
            .replace(COLLAPSE_WHITESPACE, " ")
            .trim()
            .lowercase()
    }

    private suspend fun executeAuthorizedGet(url: String, token: String): String =
        executeAuthorizedGetResponse(url, token).body

    private suspend fun executeAuthorizedGetResponse(
        url: String,
        token: String
    ): com.av123.video.data.net.HttpResponse {
        val response = try {
            HttpClient.execute(
                url = url,
                headers = mapOf(
                    "Authorization" to "Bearer $token",
                    "Accept" to "application/json"
                )
            )
        } catch (c: CancellationException) {
            throw c
        } catch (e: HttpRequestException) {
            throw TpdbApiException.NetworkError(e)
        } catch (e: IOException) {
            throw TpdbApiException.NetworkError(e)
        }

        return when (response.code) {
            in 200..299 -> response
            401, 403 -> throw TpdbApiException.Unauthorized(response.code)
            429, 503 -> throw TpdbApiException.RateLimited(
                code = response.code,
                retryAfterSeconds = parseRetryAfterSeconds(response.headers)
            )
            else -> throw TpdbApiException.HttpError(response.code)
        }
    }

    companion object {
        const val DEFAULT_TPDB_BASE_URL = "https://api.theporndb.net"
        private const val MAX_VARIANT_REQUESTS = 4
        private const val ENOUGH_FIRST_ROUND_CANDIDATES = 5
        private const val MAX_COLLECTED_CANDIDATES = 10
        private val COLLAPSE_WHITESPACE = Regex("""\s+""")

        internal fun parseRateLimitRemaining(headers: Map<String, String>): Int? =
            headerIgnoreCase(headers, "X-RateLimit-Remaining")?.trim()?.toIntOrNull()

        internal fun parseRetryAfterSeconds(headers: Map<String, String>): Long? {
            val raw = headerIgnoreCase(headers, "Retry-After")?.trim().orEmpty()
            if (raw.isEmpty()) return null
            return raw.toLongOrNull()?.takeIf { it > 0L }
        }

        private fun headerIgnoreCase(headers: Map<String, String>, name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    }
}
