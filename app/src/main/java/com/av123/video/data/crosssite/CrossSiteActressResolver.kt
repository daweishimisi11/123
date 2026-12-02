package com.av123.video.data.crosssite

import androidx.compose.runtime.Immutable
import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.net.HttpStatusException
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.LtxJavVideoDataSource
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.extractActressSlugFromPath
import com.av123.video.data.source.foldHiraganaToKatakana
import com.av123.video.data.source.foldKatakanaToHiragana
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.normalizeActressMatchKey
import com.av123.video.data.source.normalizeJapaneseKana

@Immutable
data class CrossSiteActressMatch(
    val siteId: String,
    val path: String,
    val name: String,
    val japaneseName: String,
    val avatarUrl: String = ""
)

/**
 * 跨站女优精准匹配器：
 * - 严禁直接按英文 slug 跨站拼接（长音与名姓序差异极大）
 * - 严格基于 `normalizeJapaneseKana` + 去空格后的日文原名精确匹配
 * - 若来源女优无日文原名（如 LtxJav 无 `#aliasOf`），静默降级返回 null
 */
class CrossSiteActressResolver(
    private val siteRegistry: SiteRegistry,
    private val actressMappingDao: ActressMappingDao,
    private val rateLimiter: CrossSiteRateLimiter = CrossSiteRateLimiter(),
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {

    suspend fun resolvePeerActress(
        sourceSiteId: String,
        sourcePath: String,
        actressName: String,
        japaneseName: String
    ): CrossSiteActressMatch? {
        val cleanSourceSite = siteRegistry.normalizeSiteId(sourceSiteId)
        val trimmedJa = japaneseName.trim()
        if (trimmedJa.isBlank() || !hasJapaneseScript(trimmedJa)) return null

        val normalizedJaDisplay = normalizeJapaneseKana(trimmedJa)
        val normKey = normalizeActressMatchKey(trimmedJa)
        if (normKey.isBlank()) return null

        val peerSiteId = if (cleanSourceSite == LTXJAV_SITE_ID) DEFAULT_SITE_ID else LTXJAV_SITE_ID
        if (!siteRegistry.hasSite(peerSiteId)) return null

        val now = clockMs()
        val existing = actressMappingDao.get(normKey)
        if (existing != null) {
            val cachedPeerPath = if (peerSiteId == LTXJAV_SITE_ID) existing.siteLtxPath else existing.site123avPath
            if (cachedPeerPath.isNotBlank()) {
                return CrossSiteActressMatch(
                    siteId = peerSiteId,
                    path = cachedPeerPath,
                    name = existing.displayName.ifBlank { actressName },
                    japaneseName = normalizedJaDisplay.ifBlank { existing.normalizedJapaneseName },
                    avatarUrl = existing.avatarUrl
                )
            }
            if (existing.isNegativeHit && existing.expiresAt > now) {
                return null
            }
        }

        return runCatchingCancellable {
            rateLimiter.dedup("actress:$cleanSourceSite:$peerSiteId:$normKey") {
                probeAndSave(
                    sourceSiteId = cleanSourceSite,
                    sourcePath = sourcePath,
                    actressName = actressName,
                    normalizedJaDisplay = normalizedJaDisplay,
                    normKey = normKey,
                    peerSiteId = peerSiteId
                )
            }
        }.getOrNull()
    }

    private suspend fun probeAndSave(
        sourceSiteId: String,
        sourcePath: String,
        actressName: String,
        normalizedJaDisplay: String,
        normKey: String,
        peerSiteId: String
    ): CrossSiteActressMatch? {
        val existing = actressMappingDao.get(normKey)
        var path123av = existing?.site123avPath.orEmpty()
        var pathLtx = existing?.siteLtxPath.orEmpty()
        if (sourcePath.isNotBlank()) {
            if (sourceSiteId == LTXJAV_SITE_ID) pathLtx = sourcePath else path123av = sourcePath
        }

        val cachedPeerPath = if (peerSiteId == LTXJAV_SITE_ID) pathLtx else path123av
        if (cachedPeerPath.isNotBlank()) {
            return CrossSiteActressMatch(
                siteId = peerSiteId,
                path = cachedPeerPath,
                name = existing?.displayName?.ifBlank { actressName } ?: actressName,
                japaneseName = normalizedJaDisplay,
                avatarUrl = existing?.avatarUrl.orEmpty()
            )
        }

        val matched = if (peerSiteId == LTXJAV_SITE_ID) {
            probeLtxIdol(normalizedJaDisplay, normKey)
        } else {
            probe123AvActress(normalizedJaDisplay, normKey)
        }

        val now = clockMs()
        if (matched != null) {
            if (peerSiteId == LTXJAV_SITE_ID) pathLtx = matched.path else path123av = matched.path
            actressMappingDao.upsert(
                ActressMappingEntity(
                    normalizedJapaneseName = normKey,
                    site123avPath = path123av,
                    siteLtxPath = pathLtx,
                    displayName = actressName.ifBlank { matched.name },
                    avatarUrl = matched.avatarUrl.ifBlank { existing?.avatarUrl.orEmpty() },
                    isNegativeHit = false,
                    expiresAt = now + POSITIVE_CACHE_TTL_MS,
                    updatedAt = now
                )
            )
            return matched
        }

        actressMappingDao.upsert(
            ActressMappingEntity(
                normalizedJapaneseName = normKey,
                site123avPath = path123av,
                siteLtxPath = pathLtx,
                displayName = actressName,
                avatarUrl = existing?.avatarUrl.orEmpty(),
                isNegativeHit = true,
                expiresAt = now + NEGATIVE_CACHE_TTL_MS,
                updatedAt = now
            )
        )
        return null
    }

    private suspend fun probeLtxIdol(
        normalizedJaDisplay: String,
        normKey: String
    ): CrossSiteActressMatch? {
        val ltxSite = siteRegistry.siteFor(LTXJAV_SITE_ID)
        val queries = listOf(
            normalizedJaDisplay,
            foldKatakanaToHiragana(normalizedJaDisplay),
            foldHiraganaToKatakana(normalizedJaDisplay)
        ).filter { it.isNotBlank() }.distinct()

        val seenCandidatePaths = LinkedHashSet<String>()
        var lastTransientError: Throwable? = null
        for (query in queries) {
            val candidates = try {
                if (ltxSite is LtxJavVideoDataSource) {
                    ltxSite.searchIdols(query)
                } else {
                    ltxSite.search(query, 1).entries
                }
            } catch (e: HttpStatusException) {
                if (e.code == 404 || e.code == 410) emptyList() else throw e
            }
            if (candidates.isEmpty()) continue

            candidates.firstOrNull { candidate ->
                candidate.japaneseName.isNotBlank() &&
                    normalizeActressMatchKey(candidate.japaneseName) == normKey
            }?.let { hit ->
                return CrossSiteActressMatch(
                    siteId = LTXJAV_SITE_ID,
                    path = hit.path,
                    name = hit.name,
                    japaneseName = normalizeJapaneseKana(hit.japaneseName).ifBlank { normalizedJaDisplay },
                    avatarUrl = hit.avatarUrl
                )
            }

            for (candidate in candidates.take(2)) {
                if (!seenCandidatePaths.add(candidate.path)) continue
                val detail = try {
                    ltxSite.fetchByPath(path = candidate.path, label = candidate.name, page = 1)
                } catch (e: HttpStatusException) {
                    if (e.code == 404 || e.code == 410) null else {
                        lastTransientError = e
                        null
                    }
                } catch (e: Throwable) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    lastTransientError = e
                    null
                } ?: continue
                val profile = detail.actressProfile ?: continue
                val profileJa = profile.japaneseName
                if (profileJa.isNotBlank() && normalizeActressMatchKey(profileJa) == normKey) {
                    return CrossSiteActressMatch(
                        siteId = LTXJAV_SITE_ID,
                        path = candidate.path,
                        name = profile.name.ifBlank { candidate.name },
                        japaneseName = normalizeJapaneseKana(profileJa),
                        avatarUrl = profile.avatarUrl.ifBlank { candidate.avatarUrl }
                    )
                }
            }
        }
        if (lastTransientError != null) throw lastTransientError
        return null
    }

    private suspend fun probe123AvActress(
        normalizedJaDisplay: String,
        normKey: String
    ): CrossSiteActressMatch? {
        val avConfig = siteRegistry.siteConfig(DEFAULT_SITE_ID)
        val avSite = siteRegistry.siteFor(DEFAULT_SITE_ID)
        val queries = listOf(
            normalizedJaDisplay,
            foldHiraganaToKatakana(normalizedJaDisplay),
            foldKatakanaToHiragana(normalizedJaDisplay)
        ).filter { it.isNotBlank() }.distinct()

        for (query in queries) {
            val page = try {
                avSite.fetchByPath(
                    path = "/ja/actresses",
                    label = "",
                    page = 1,
                    params = mapOf("q" to query)
                )
            } catch (e: HttpStatusException) {
                if (e.code == 404 || e.code == 410) null else throw e
            } ?: continue

            val hit = page.entries.firstOrNull { entry ->
                normalizeActressMatchKey(entry.name) == normKey ||
                    (entry.japaneseName.isNotBlank() && normalizeActressMatchKey(entry.japaneseName) == normKey)
            } ?: continue

            val slug = extractActressSlugFromPath(hit.path)
            val localePrefix = avConfig.localePath.trim('/').let { if (it.isBlank()) "" else "/$it" }
            val targetPath = if (!slug.isNullOrBlank()) {
                "$localePrefix/actresses/$slug"
            } else {
                hit.path
            }

            return CrossSiteActressMatch(
                siteId = DEFAULT_SITE_ID,
                path = targetPath,
                name = hit.name,
                japaneseName = normalizedJaDisplay,
                avatarUrl = hit.avatarUrl
            )
        }
        return null
    }

    companion object {
        const val NEGATIVE_CACHE_TTL_MS = 12L * 60L * 60L * 1000L
        const val POSITIVE_CACHE_TTL_MS = 30L * 24L * 60L * 60L * 1000L
    }
}
