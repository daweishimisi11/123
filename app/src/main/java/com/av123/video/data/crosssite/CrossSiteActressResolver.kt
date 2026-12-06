package com.av123.video.data.crosssite

import androidx.compose.runtime.Immutable
import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.isUsableAvatarUrl
import com.av123.video.data.net.HttpStatusException
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.LtxJavVideoDataSource
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.extractActressSlugFromPath
import com.av123.video.data.source.foldHiraganaToKatakana
import com.av123.video.data.source.foldKatakanaToHiragana
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.isLtxActressAvatarUrl
import com.av123.video.data.source.isPreferred123ActressAvatarUrl
import com.av123.video.data.source.normalizeActressMatchKey
import com.av123.video.data.source.normalizeJapaneseKana
import kotlinx.coroutines.CancellationException
import java.util.concurrent.ConcurrentHashMap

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
 * - 严禁直接按英文 slug 无校验跨站拼接（长音与名姓序差异极大）
 * - 严格基于 `normalizeJapaneseKana` + 异体字/假名折叠后的日文原名精确校验匹配
 * - 若来源女优无日文原名，尝试回查已有路径映射，未命中时静默降级返回 null
 * - 头像存储始终优先 123av 版本；检测到 LTX 头像被 123av 替换时回调清理旧缓存
 */
class CrossSiteActressResolver(
    private val siteRegistry: SiteRegistry,
    private val actressMappingDao: ActressMappingDao,
    private val rateLimiter: CrossSiteRateLimiter = CrossSiteRateLimiter(),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val onEvictLtxAvatar: (String) -> Unit = {}
) {

    private val missing123AvatarPaths = ConcurrentHashMap<String, Long>()

    internal fun ltxBaseUrl(): String =
        if (siteRegistry.hasSite(LTXJAV_SITE_ID)) siteRegistry.siteConfig(LTXJAV_SITE_ID).baseUrl else ""

    internal fun is123Avatar(url: String): Boolean =
        isPreferred123ActressAvatarUrl(url, ltxBaseUrl())

    internal fun evictLtxAvatarIfReplaced(oldUrl: String, newUrl: String) {
        if (oldUrl.isNotBlank() && oldUrl != newUrl && isLtxActressAvatarUrl(oldUrl, ltxBaseUrl()) && is123Avatar(newUrl)) {
            onEvictLtxAvatar(oldUrl)
        }
    }

    suspend fun findCached123Avatar(
        sitePath: String,
        name: String = "",
        japaneseName: String = ""
    ): String {
        val cleanPath = sitePath.substringBefore('?').trim()
        val byPath = cleanPath.takeIf { it.isNotBlank() }?.let {
            runCatchingCancellable { actressMappingDao.findBySitePath(it) }.getOrNull()
        }
        if (byPath != null && is123Avatar(byPath.avatarUrl)) return byPath.avatarUrl

        if (japaneseName.isNotBlank()) {
            val byJa = runCatchingCancellable {
                actressMappingDao.get(normalizeActressMatchKey(japaneseName))
            }.getOrNull()
            if (byJa != null && is123Avatar(byJa.avatarUrl)) return byJa.avatarUrl
        }
        if (name.isNotBlank() && hasJapaneseScript(name)) {
            val byName = runCatchingCancellable {
                actressMappingDao.get(normalizeActressMatchKey(name))
            }.getOrNull()
            if (byName != null && is123Avatar(byName.avatarUrl)) return byName.avatarUrl
        }
        return ""
    }

    suspend fun findCachedMapping(
        sitePath: String,
        japaneseName: String = ""
    ): ActressMappingEntity? {
        val cleanPath = sitePath.substringBefore('?').trim()
        if (cleanPath.isNotBlank()) {
            runCatchingCancellable { actressMappingDao.findBySitePath(cleanPath) }
                .getOrNull()
                ?.let { return it }
        }
        val cleanJa = japaneseName.trim()
        if (cleanJa.isNotBlank() && hasJapaneseScript(cleanJa)) {
            val normKey = normalizeActressMatchKey(cleanJa)
            if (normKey.isNotBlank()) {
                return runCatchingCancellable { actressMappingDao.get(normKey) }.getOrNull()
            }
        }
        return null
    }

    suspend fun hasActiveNegativeMapping(
        sitePath: String,
        japaneseName: String = ""
    ): Boolean {
        val existing = findCachedMapping(sitePath, japaneseName) ?: return false
        return existing.isNegativeHit && existing.expiresAt > clockMs()
    }

    suspend fun upgradeKnownMappingAvatar(
        sitePath: String,
        japaneseName: String = "",
        avatarUrl123: String
    ) {
        if (!is123Avatar(avatarUrl123)) return
        val cleanPath = sitePath.substringBefore('?').trim()
        val slug = extractActressSlugFromPath(cleanPath)
        var existing = cleanPath.takeIf { it.isNotBlank() }?.let {
            runCatchingCancellable { actressMappingDao.findBySitePath(it) }.getOrNull()
        }
        if (existing == null && !slug.isNullOrBlank() && !cleanPath.startsWith("/idol/", ignoreCase = true)) {
            for (alt in listOf("/cn/actresses/$slug", "/ja/actresses/$slug", "/en/actresses/$slug", "/tw/actresses/$slug")) {
                if (alt == cleanPath) continue
                existing = runCatchingCancellable { actressMappingDao.findBySitePath(alt) }.getOrNull()
                if (existing != null) break
            }
        }
        if (existing == null && japaneseName.isNotBlank()) {
            existing = runCatchingCancellable {
                actressMappingDao.get(normalizeActressMatchKey(japaneseName))
            }.getOrNull()
        }
        existing ?: return
        missing123AvatarPaths.remove(existing.site123avPath)

        if (existing.avatarUrl != avatarUrl123) {
            evictLtxAvatarIfReplaced(existing.avatarUrl, avatarUrl123)
            runCatchingCancellable {
                actressMappingDao.upsert(
                    existing.copy(avatarUrl = avatarUrl123, updatedAt = clockMs())
                )
            }
        }
    }

    private suspend fun resolveMissing123AvatarFromKnownPeerPath(
        path123av: String,
        fallbackName: String
    ): String {
        val cleanPath = path123av.substringBefore('?').trim()
        if (cleanPath.isBlank()) return ""
        val now = clockMs()
        val suppressedUntil = missing123AvatarPaths[cleanPath]
        if (suppressedUntil != null && suppressedUntil > now) return ""
        return runCatchingCancellable {
            rateLimiter.dedup("actress-avatar:$DEFAULT_SITE_ID:$cleanPath") {
                val slug = extractActressSlugFromPath(cleanPath)
                val targetPath = if (!slug.isNullOrBlank()) "/ja/actresses/$slug" else cleanPath
                val avSite = siteRegistry.siteFor(DEFAULT_SITE_ID)
                val page = try {
                    avSite.fetchByPath(path = targetPath, label = fallbackName, page = 1)
                } catch (e: HttpStatusException) {
                    if (e.code == 404 || e.code == 410) null else throw e
                }
                val avatar = page?.actressProfile?.avatarUrl.orEmpty()
                if (is123Avatar(avatar)) {
                    missing123AvatarPaths.remove(cleanPath)
                    avatar
                } else {
                    missing123AvatarPaths[cleanPath] = clockMs() + NEGATIVE_CACHE_TTL_MS
                    ""
                }
            }
        }.getOrDefault("")
    }

    private fun pickPreferredAvatar(
        existingAvatar: String,
        sourceSiteId: String,
        sourceAvatarUrl: String,
        peerSiteId: String,
        matchedAvatarUrl: String
    ): String {
        val candidates = buildList {
            if (sourceSiteId == DEFAULT_SITE_ID && isUsableAvatarUrl(sourceAvatarUrl)) add(sourceAvatarUrl)
            if (peerSiteId == DEFAULT_SITE_ID && isUsableAvatarUrl(matchedAvatarUrl)) add(matchedAvatarUrl)
            if (is123Avatar(existingAvatar)) add(existingAvatar)
            if (is123Avatar(sourceAvatarUrl)) add(sourceAvatarUrl)
            if (is123Avatar(matchedAvatarUrl)) add(matchedAvatarUrl)
            if (isUsableAvatarUrl(existingAvatar)) add(existingAvatar)
            if (isUsableAvatarUrl(matchedAvatarUrl)) add(matchedAvatarUrl)
            if (isUsableAvatarUrl(sourceAvatarUrl)) add(sourceAvatarUrl)
        }
        return candidates.firstOrNull { is123Avatar(it) }
            ?: candidates.firstOrNull().orEmpty()
    }

    suspend fun resolvePeerActress(
        sourceSiteId: String,
        sourcePath: String,
        actressName: String,
        japaneseName: String,
        sourceAvatarUrl: String = ""
    ): CrossSiteActressMatch? {
        val cleanSourceSite = siteRegistry.normalizeSiteId(sourceSiteId)
        val cleanSourcePath = sourcePath.substringBefore('?').trim()
        val peerSiteId = if (cleanSourceSite == LTXJAV_SITE_ID) DEFAULT_SITE_ID else LTXJAV_SITE_ID
        if (!siteRegistry.hasSite(peerSiteId)) return null

        val trimmedJa = japaneseName.trim()
        if (trimmedJa.isBlank() || !hasJapaneseScript(trimmedJa)) {
            if (cleanSourcePath.isNotBlank()) {
                val byPath = runCatchingCancellable {
                    actressMappingDao.findBySitePath(cleanSourcePath)
                }.getOrNull()
                if (byPath != null) {
                    val cachedPeerPath = if (peerSiteId == LTXJAV_SITE_ID) byPath.siteLtxPath else byPath.site123avPath
                    if (cachedPeerPath.isNotBlank()) {
                        var resolvedAvatar = byPath.avatarUrl
                        if (peerSiteId == DEFAULT_SITE_ID && !is123Avatar(resolvedAvatar)) {
                            val fetched123 = resolveMissing123AvatarFromKnownPeerPath(
                                path123av = cachedPeerPath,
                                fallbackName = byPath.displayName.ifBlank { actressName }
                            )
                            if (is123Avatar(fetched123)) {
                                evictLtxAvatarIfReplaced(resolvedAvatar, fetched123)
                                evictLtxAvatarIfReplaced(sourceAvatarUrl, fetched123)
                                runCatchingCancellable {
                                    actressMappingDao.upsert(
                                        byPath.copy(avatarUrl = fetched123, updatedAt = clockMs())
                                    )
                                }
                                resolvedAvatar = fetched123
                            }
                        } else if (is123Avatar(resolvedAvatar)) {
                            evictLtxAvatarIfReplaced(sourceAvatarUrl, resolvedAvatar)
                        }
                        return CrossSiteActressMatch(
                            siteId = peerSiteId,
                            path = cachedPeerPath,
                            name = byPath.displayName.ifBlank { actressName },
                            japaneseName = byPath.normalizedJapaneseName,
                            avatarUrl = resolvedAvatar
                        )
                    }
                }
            }
            return null
        }

        val normalizedJaDisplay = normalizeJapaneseKana(trimmedJa)
        val normKey = normalizeActressMatchKey(trimmedJa)
        if (normKey.isBlank()) return null

        val now = clockMs()
        val existing = actressMappingDao.get(normKey)
            ?: cleanSourcePath.takeIf { it.isNotBlank() }?.let { actressMappingDao.findBySitePath(it) }
        if (existing != null) {
            val cachedPeerPath = if (peerSiteId == LTXJAV_SITE_ID) existing.siteLtxPath else existing.site123avPath
            if (cachedPeerPath.isNotBlank()) {
                var preferredAvatar = pickPreferredAvatar(
                    existingAvatar = existing.avatarUrl,
                    sourceSiteId = cleanSourceSite,
                    sourceAvatarUrl = sourceAvatarUrl,
                    peerSiteId = peerSiteId,
                    matchedAvatarUrl = ""
                )
                if (!is123Avatar(preferredAvatar) && peerSiteId == DEFAULT_SITE_ID) {
                    val fetched123 = resolveMissing123AvatarFromKnownPeerPath(
                        path123av = cachedPeerPath,
                        fallbackName = existing.displayName.ifBlank { actressName }
                    )
                    if (is123Avatar(fetched123)) {
                        preferredAvatar = fetched123
                    }
                }
                if (is123Avatar(preferredAvatar)) {
                    evictLtxAvatarIfReplaced(sourceAvatarUrl, preferredAvatar)
                }
                if (preferredAvatar.isNotBlank() && preferredAvatar != existing.avatarUrl) {
                    evictLtxAvatarIfReplaced(existing.avatarUrl, preferredAvatar)
                    actressMappingDao.upsert(
                        existing.copy(
                            avatarUrl = preferredAvatar,
                            updatedAt = now
                        )
                    )
                }
                return CrossSiteActressMatch(
                    siteId = peerSiteId,
                    path = cachedPeerPath,
                    name = existing.displayName.ifBlank { actressName },
                    japaneseName = normalizedJaDisplay.ifBlank { existing.normalizedJapaneseName },
                    avatarUrl = preferredAvatar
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
                    sourcePath = cleanSourcePath,
                    actressName = actressName,
                    sourceAvatarUrl = sourceAvatarUrl,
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
        sourceAvatarUrl: String,
        normalizedJaDisplay: String,
        normKey: String,
        peerSiteId: String
    ): CrossSiteActressMatch? {
        val existing = actressMappingDao.get(normKey)
            ?: sourcePath.takeIf { it.isNotBlank() }?.let { actressMappingDao.findBySitePath(it) }
        val storageKey = existing?.normalizedJapaneseName?.takeIf { it.isNotBlank() } ?: normKey
        var path123av = existing?.site123avPath.orEmpty()
        var pathLtx = existing?.siteLtxPath.orEmpty()
        if (sourcePath.isNotBlank()) {
            if (sourceSiteId == LTXJAV_SITE_ID) pathLtx = sourcePath else path123av = sourcePath
        }

        val cachedPeerPath = if (peerSiteId == LTXJAV_SITE_ID) pathLtx else path123av
        if (cachedPeerPath.isNotBlank()) {
            var preferredAvatar = pickPreferredAvatar(
                existingAvatar = existing?.avatarUrl.orEmpty(),
                sourceSiteId = sourceSiteId,
                sourceAvatarUrl = sourceAvatarUrl,
                peerSiteId = peerSiteId,
                matchedAvatarUrl = ""
            )
            if (!is123Avatar(preferredAvatar) && peerSiteId == DEFAULT_SITE_ID) {
                val fetched123 = resolveMissing123AvatarFromKnownPeerPath(
                    path123av = cachedPeerPath,
                    fallbackName = existing?.displayName?.ifBlank { actressName } ?: actressName
                )
                if (is123Avatar(fetched123)) {
                    preferredAvatar = fetched123
                }
            }
            if (is123Avatar(preferredAvatar)) {
                evictLtxAvatarIfReplaced(sourceAvatarUrl, preferredAvatar)
                if (existing != null && preferredAvatar != existing.avatarUrl) {
                    evictLtxAvatarIfReplaced(existing.avatarUrl, preferredAvatar)
                    actressMappingDao.upsert(existing.copy(avatarUrl = preferredAvatar, updatedAt = clockMs()))
                }
            }
            return CrossSiteActressMatch(
                siteId = peerSiteId,
                path = cachedPeerPath,
                name = existing?.displayName?.ifBlank { actressName } ?: actressName,
                japaneseName = normalizedJaDisplay,
                avatarUrl = preferredAvatar
            )
        }

        val matched = if (peerSiteId == LTXJAV_SITE_ID) {
            probeLtxIdol(normalizedJaDisplay, normKey)
        } else {
            probe123AvActress(
                normalizedJaDisplay = normalizedJaDisplay,
                normKey = normKey,
                actressName = actressName,
                sourcePath = sourcePath
            )
        }

        val now = clockMs()
        if (matched != null) {
            if (peerSiteId == LTXJAV_SITE_ID) pathLtx = matched.path else path123av = matched.path
            val previousAvatar = existing?.avatarUrl.orEmpty()
            val preferredAvatar = pickPreferredAvatar(
                existingAvatar = previousAvatar,
                sourceSiteId = sourceSiteId,
                sourceAvatarUrl = sourceAvatarUrl,
                peerSiteId = peerSiteId,
                matchedAvatarUrl = matched.avatarUrl
            )
            if (isLtxActressAvatarUrl(previousAvatar, ltxBaseUrl()) && is123Avatar(preferredAvatar)) {
                onEvictLtxAvatar(previousAvatar)
            }
            if (isLtxActressAvatarUrl(sourceAvatarUrl, ltxBaseUrl()) && is123Avatar(preferredAvatar)) {
                onEvictLtxAvatar(sourceAvatarUrl)
            }
            actressMappingDao.upsert(
                ActressMappingEntity(
                    normalizedJapaneseName = storageKey,
                    site123avPath = path123av,
                    siteLtxPath = pathLtx,
                    displayName = actressName.ifBlank { matched.name },
                    avatarUrl = preferredAvatar,
                    isNegativeHit = false,
                    expiresAt = now + POSITIVE_CACHE_TTL_MS,
                    updatedAt = now
                )
            )
            return matched.copy(avatarUrl = preferredAvatar)
        }

        val retainedAvatar = pickPreferredAvatar(
            existingAvatar = existing?.avatarUrl.orEmpty(),
            sourceSiteId = sourceSiteId,
            sourceAvatarUrl = sourceAvatarUrl,
            peerSiteId = peerSiteId,
            matchedAvatarUrl = ""
        )
        actressMappingDao.upsert(
            ActressMappingEntity(
                normalizedJapaneseName = storageKey,
                site123avPath = path123av,
                siteLtxPath = pathLtx,
                displayName = actressName,
                avatarUrl = retainedAvatar,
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
                    if (e is CancellationException) throw e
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
        normKey: String,
        actressName: String,
        sourcePath: String
    ): CrossSiteActressMatch? {
        val avConfig = siteRegistry.siteConfig(DEFAULT_SITE_ID)
        val avSite = siteRegistry.siteFor(DEFAULT_SITE_ID)
        val localePrefix = avConfig.localePath.trim('/').let { if (it.isBlank()) "" else "/$it" }

        fun targetPathFor(slug: String?, fallbackPath: String): String =
            if (!slug.isNullOrBlank()) "$localePrefix/actresses/$slug" else fallbackPath

        val jaQueries = listOf(
            normalizedJaDisplay,
            foldHiraganaToKatakana(normalizedJaDisplay),
            foldKatakanaToHiragana(normalizedJaDisplay)
        ).filter { it.isNotBlank() }.distinct()

        val seenCandidateSlugs = LinkedHashSet<String>()
        var lastTransientError: Throwable? = null

        suspend fun verifyCandidateProfile(
            slug: String,
            fallbackName: String,
            fallbackAvatar: String
        ): CrossSiteActressMatch? {
            if (slug.isBlank() || !seenCandidateSlugs.add(slug.lowercase())) return null
            val jaDetail = try {
                avSite.fetchByPath(path = "/ja/actresses/$slug", label = fallbackName, page = 1)
            } catch (e: HttpStatusException) {
                if (e.code == 404 || e.code == 410) null else {
                    lastTransientError = e
                    null
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                lastTransientError = e
                null
            } ?: return null

            val profile = jaDetail.actressProfile
            val profileJa = profile?.japaneseName.orEmpty()
            val profileName = profile?.name.orEmpty()
            val matchedByJa = (profileJa.isNotBlank() && normalizeActressMatchKey(profileJa) == normKey) ||
                (profileName.isNotBlank() && normalizeActressMatchKey(profileName) == normKey)
            if (!matchedByJa) return null

            return CrossSiteActressMatch(
                siteId = DEFAULT_SITE_ID,
                path = targetPathFor(slug, "/ja/actresses/$slug"),
                name = fallbackName.ifBlank { profileName.ifBlank { slug } },
                japaneseName = normalizeJapaneseKana(profileJa.ifBlank { normalizedJaDisplay }),
                avatarUrl = profile?.avatarUrl.orEmpty().ifBlank { fallbackAvatar }
            )
        }

        for (query in jaQueries) {
            val page = try {
                avSite.fetchByPath(
                    path = "/ja/actresses",
                    label = "",
                    page = 1,
                    params = mapOf("q" to query)
                )
            } catch (e: HttpStatusException) {
                if (e.code == 404 || e.code == 410) null else {
                    lastTransientError = e
                    null
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                lastTransientError = e
                null
            } ?: continue

            page.entries.firstOrNull { entry ->
                normalizeActressMatchKey(entry.name) == normKey ||
                    (entry.japaneseName.isNotBlank() && normalizeActressMatchKey(entry.japaneseName) == normKey)
            }?.let { hit ->
                val slug = extractActressSlugFromPath(hit.path)
                if (!is123Avatar(hit.avatarUrl) && !slug.isNullOrBlank()) {
                    verifyCandidateProfile(slug, hit.name, hit.avatarUrl)?.let { return it }
                }
                return CrossSiteActressMatch(
                    siteId = DEFAULT_SITE_ID,
                    path = targetPathFor(slug, hit.path),
                    name = hit.name,
                    japaneseName = normalizedJaDisplay,
                    avatarUrl = hit.avatarUrl
                )
            }

            // /ja/actresses?q= 返回候选但列表名未直接命中（如存在别名/中点差异）时，下探前 2 个详情页核验日文名
            for (entry in page.entries.take(2)) {
                val slug = extractActressSlugFromPath(entry.path) ?: continue
                verifyCandidateProfile(slug, entry.name, entry.avatarUrl)?.let { return it }
            }
        }

        // 兜底 1：部分站内搜索按罗马音/英文名更易召回，查询英文名后逐一打开 /ja/actresses/<slug> 严格核验日文原名
        val cleanEnglish = actressName.trim()
        val englishKey = normalizeActressMatchKey(cleanEnglish)
        if (cleanEnglish.isNotBlank() && englishKey != normKey) {
            val searchPaths = listOf("$localePrefix/actresses", "/ja/actresses")
                .map { it.replace("//", "/") }
                .filter { it.isNotBlank() }
                .distinct()
            val candidatePool = mutableListOf<com.av123.video.data.model.IndexEntry>()
            for (searchPath in searchPaths) {
                val page = try {
                    avSite.fetchByPath(
                        path = searchPath,
                        label = "",
                        page = 1,
                        params = mapOf("q" to cleanEnglish)
                    )
                } catch (e: HttpStatusException) {
                    if (e.code == 404 || e.code == 410) null else {
                        lastTransientError = e
                        null
                    }
                } catch (e: Throwable) {
                    if (e is CancellationException) throw e
                    lastTransientError = e
                    null
                }
                if (page != null && page.entries.isNotEmpty()) {
                    candidatePool += page.entries
                    break
                }
            }
            val orderedCandidates = candidatePool.sortedByDescending { entry ->
                if (normalizeActressMatchKey(entry.name) == englishKey) 1 else 0
            }
            for (entry in orderedCandidates.take(3)) {
                val slug = extractActressSlugFromPath(entry.path) ?: continue
                verifyCandidateProfile(slug, entry.name, entry.avatarUrl)?.let { return it }
            }
        }

        // 兜底 2：同 slug 直连核验（仅当 /ja/actresses/<slug> 返回的日文原名精确一致时才算命中）
        val sourceSlug = extractActressSlugFromPath(sourcePath)
        if (!sourceSlug.isNullOrBlank()) {
            verifyCandidateProfile(sourceSlug, cleanEnglish, "")?.let { return it }
        }

        if (lastTransientError != null) throw lastTransientError
        return null
    }

    companion object {
        const val NEGATIVE_CACHE_TTL_MS = 12L * 60L * 60L * 1000L
        const val POSITIVE_CACHE_TTL_MS = 30L * 24L * 60L * 60L * 1000L
    }
}
