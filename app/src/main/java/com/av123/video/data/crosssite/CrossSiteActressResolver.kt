package com.av123.video.data.crosssite

import androidx.compose.runtime.Immutable
import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.IndexEntry
import com.av123.video.data.model.isUsableAvatarUrl
import com.av123.video.data.net.HttpStatusException
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.LtxJavVideoDataSource
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.buildEnglishSearchFallbackQueries
import com.av123.video.data.source.extractActressNameVariants
import com.av123.video.data.source.extractActressSlugFromPath
import com.av123.video.data.source.extractEnglishActressKeys
import com.av123.video.data.source.extractJapaneseActressKeys
import com.av123.video.data.source.foldHiraganaToKatakana
import com.av123.video.data.source.foldKatakanaToHiragana
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.isLtxActressAvatarUrl
import com.av123.video.data.source.isPreferred123ActressAvatarUrl
import com.av123.video.data.source.matchesActressCrossSite
import com.av123.video.data.source.normalizeActressMatchKey
import com.av123.video.data.source.normalizeEnglishActressKey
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
 * - 优先使用归一化日文原名精确匹配（含括号多别名拆分、半全角假名与异体字折叠）；
 * - 任一侧缺少日文名（如 123av `/ja` 页同样只显示英文名）时，降级到词序无关+长音折叠的英文/罗马音匹配
 *   （双词及以上直接匹配；单词艺名仅允许同 slug 或唯一候选命中）；
 * - 头像存储始终优先 123av 版本；检测到 LTX 头像被 123av 替换时回调清理旧缓存。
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
        val hit = findCachedMapping(sitePath = sitePath, japaneseName = japaneseName, name = name)
            ?: return ""
        return if (is123Avatar(hit.avatarUrl)) hit.avatarUrl else ""
    }

    suspend fun findCachedMapping(
        sitePath: String,
        japaneseName: String = "",
        name: String = ""
    ): ActressMappingEntity? {
        val cleanPath = sitePath.substringBefore('?').trim()
        if (cleanPath.isNotBlank()) {
            runCatchingCancellable { actressMappingDao.findBySitePath(cleanPath) }
                .getOrNull()
                ?.let { return it }
            val slug = extractActressSlugFromPath(cleanPath)
            if (!slug.isNullOrBlank() && !cleanPath.startsWith("/idol/", ignoreCase = true) &&
                !cleanPath.startsWith("/ja/idol/", ignoreCase = true)
            ) {
                for (alt in listOf("/cn/actresses/$slug", "/ja/actresses/$slug", "/en/actresses/$slug", "/tw/actresses/$slug")) {
                    if (alt == cleanPath) continue
                    runCatchingCancellable { actressMappingDao.findBySitePath(alt) }
                        .getOrNull()
                        ?.let { return it }
                }
            }
        }
        val jaKeys = buildSet {
            addAll(extractJapaneseActressKeys(japaneseName))
            addAll(extractJapaneseActressKeys(name))
        }
        for (jaKey in jaKeys) {
            runCatchingCancellable { actressMappingDao.get(jaKey) }
                .getOrNull()
                ?.let { return it }
        }
        val enKeys = buildSet {
            addAll(extractEnglishActressKeys(name))
            addAll(extractEnglishActressKeys(japaneseName))
        }
        for (enKey in enKeys) {
            val byEn = runCatchingCancellable { actressMappingDao.findByEnglishKey(enKey) }.getOrNull() ?: continue
            // 若查询方带日文名而缓存记录也有日文名且不一致，绝不通过英文键误命中
            if (jaKeys.isNotEmpty() && byEn.normalizedJapaneseName.isNotBlank() &&
                byEn.normalizedJapaneseName !in jaKeys
            ) {
                continue
            }
            if (enKey.count { it == ' ' } + 1 >= 2 ||
                extractActressSlugFromPath(cleanPath)?.equals(
                    extractActressSlugFromPath(byEn.site123avPath).orEmpty()
                        .ifBlank { extractActressSlugFromPath(byEn.siteLtxPath).orEmpty() },
                    ignoreCase = true
                ) == true
            ) {
                return byEn
            }
        }
        return null
    }

    suspend fun hasActiveNegativeMapping(
        sitePath: String,
        japaneseName: String = "",
        name: String = ""
    ): Boolean {
        val existing = findCachedMapping(sitePath, japaneseName, name) ?: return false
        return existing.isNegativeHit && existing.expiresAt > clockMs()
    }

    suspend fun upgradeKnownMappingAvatar(
        sitePath: String,
        japaneseName: String = "",
        avatarUrl123: String,
        name: String = ""
    ) {
        if (!is123Avatar(avatarUrl123)) return
        val existing = findCachedMapping(sitePath = sitePath, japaneseName = japaneseName, name = name)
            ?: return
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
        val jaSourceRaw = when {
            trimmedJa.isNotBlank() && hasJapaneseScript(trimmedJa) -> trimmedJa
            actressName.isNotBlank() && hasJapaneseScript(actressName) -> {
                extractActressNameVariants(actressName).firstOrNull { hasJapaneseScript(it) }.orEmpty()
            }
            else -> ""
        }
        val normalizedJaDisplay = if (jaSourceRaw.isNotBlank()) normalizeJapaneseKana(jaSourceRaw) else ""
        val jaNormKey = if (jaSourceRaw.isNotBlank()) normalizeActressMatchKey(jaSourceRaw) else ""
        val enNormKey = normalizeEnglishActressKey(actressName)
            .ifBlank { normalizeEnglishActressKey(japaneseName) }

        if (jaNormKey.isBlank() && enNormKey.isBlank() && cleanSourcePath.isBlank()) {
            return null
        }

        val now = clockMs()
        val existing = findCachedMapping(
            sitePath = cleanSourcePath,
            japaneseName = jaSourceRaw,
            name = actressName
        )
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
                val upgradedJa = existing.normalizedJapaneseName.ifBlank { jaNormKey }
                val upgradedEn = existing.normalizedEnglishKey.ifBlank { enNormKey }
                val needsUpdate = (preferredAvatar.isNotBlank() && preferredAvatar != existing.avatarUrl) ||
                    upgradedJa != existing.normalizedJapaneseName ||
                    upgradedEn != existing.normalizedEnglishKey
                if (needsUpdate) {
                    evictLtxAvatarIfReplaced(existing.avatarUrl, preferredAvatar)
                    actressMappingDao.upsert(
                        existing.copy(
                            normalizedJapaneseName = upgradedJa,
                            normalizedEnglishKey = upgradedEn,
                            avatarUrl = preferredAvatar.ifBlank { existing.avatarUrl },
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

        if (jaNormKey.isBlank() && enNormKey.isBlank()) {
            return null
        }

        val dedupIdentity = when {
            jaNormKey.isNotBlank() -> "ja:$jaNormKey"
            enNormKey.isNotBlank() -> "en:$enNormKey"
            else -> cleanSourcePath
        }

        return runCatchingCancellable {
            rateLimiter.dedup("actress:$cleanSourceSite:$peerSiteId:$dedupIdentity") {
                probeAndSave(
                    sourceSiteId = cleanSourceSite,
                    sourcePath = cleanSourcePath,
                    actressName = actressName,
                    sourceAvatarUrl = sourceAvatarUrl,
                    normalizedJaDisplay = normalizedJaDisplay,
                    jaNormKey = jaNormKey,
                    enNormKey = enNormKey,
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
        jaNormKey: String,
        enNormKey: String,
        peerSiteId: String
    ): CrossSiteActressMatch? {
        val existing = findCachedMapping(
            sitePath = sourcePath,
            japaneseName = normalizedJaDisplay,
            name = actressName
        )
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
                japaneseName = normalizedJaDisplay.ifBlank { existing?.normalizedJapaneseName.orEmpty() },
                avatarUrl = preferredAvatar
            )
        }

        val matched = if (peerSiteId == LTXJAV_SITE_ID) {
            probeLtxIdol(
                normalizedJaDisplay = normalizedJaDisplay,
                jaNormKey = jaNormKey,
                actressName = actressName,
                sourcePath = sourcePath
            )
        } else {
            probe123AvActress(
                normalizedJaDisplay = normalizedJaDisplay,
                jaNormKey = jaNormKey,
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

            val resolvedJaKey = buildList {
                addAll(extractJapaneseActressKeys(normalizedJaDisplay))
                addAll(extractJapaneseActressKeys(matched.japaneseName))
                addAll(extractJapaneseActressKeys(matched.name))
                existing?.normalizedJapaneseName?.takeIf { it.isNotBlank() }?.let(::add)
            }.firstOrNull().orEmpty().ifBlank { jaNormKey }

            val resolvedEnKey = buildList {
                if (enNormKey.isNotBlank()) add(enNormKey)
                addAll(extractEnglishActressKeys(matched.name))
                existing?.normalizedEnglishKey?.takeIf { it.isNotBlank() }?.let(::add)
            }.firstOrNull().orEmpty()

            val storageMatchKey = buildStorageMatchKey(
                jaNormKey = resolvedJaKey,
                enNormKey = resolvedEnKey,
                fallbackPath = path123av.ifBlank { pathLtx }
            )
            if (existing != null && existing.matchKey != storageMatchKey) {
                runCatchingCancellable { actressMappingDao.deleteByMatchKey(existing.matchKey) }
            }

            actressMappingDao.upsert(
                ActressMappingEntity(
                    matchKey = storageMatchKey,
                    normalizedJapaneseName = resolvedJaKey,
                    normalizedEnglishKey = resolvedEnKey,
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
        val negativeMatchKey = existing?.matchKey?.takeIf { it.isNotBlank() }
            ?: buildStorageMatchKey(jaNormKey = jaNormKey, enNormKey = enNormKey, fallbackPath = sourcePath)
        actressMappingDao.upsert(
            ActressMappingEntity(
                matchKey = negativeMatchKey,
                normalizedJapaneseName = existing?.normalizedJapaneseName?.ifBlank { jaNormKey } ?: jaNormKey,
                normalizedEnglishKey = existing?.normalizedEnglishKey?.ifBlank { enNormKey } ?: enNormKey,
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

    private fun buildStorageMatchKey(
        jaNormKey: String,
        enNormKey: String,
        fallbackPath: String
    ): String = when {
        jaNormKey.isNotBlank() -> "ja:$jaNormKey"
        enNormKey.isNotBlank() -> "en:$enNormKey"
        else -> "path:${fallbackPath.trim()}"
    }

    private suspend fun probeLtxIdol(
        normalizedJaDisplay: String,
        jaNormKey: String,
        actressName: String,
        sourcePath: String
    ): CrossSiteActressMatch? {
        val ltxSite = siteRegistry.siteFor(LTXJAV_SITE_ID)
        val sourceSlug = extractActressSlugFromPath(sourcePath).orEmpty()
        val jaQueries = if (normalizedJaDisplay.isNotBlank()) {
            listOf(
                normalizedJaDisplay,
                foldKatakanaToHiragana(normalizedJaDisplay),
                foldHiraganaToKatakana(normalizedJaDisplay)
            ).filter { it.isNotBlank() }.distinct()
        } else {
            emptyList()
        }
        val primaryEnglish = extractActressNameVariants(actressName)
            .firstOrNull { !hasJapaneseScript(it) }
            .orEmpty()
            .trim()
        val enQueries = buildList {
            if (primaryEnglish.isNotBlank()) add(primaryEnglish)
            addAll(buildEnglishSearchFallbackQueries(actressName))
        }.distinct()
        val queries = (jaQueries + enQueries).distinct()

        val seenCandidatePaths = LinkedHashSet<String>()
        var lastTransientError: Throwable? = null

        suspend fun verifyLtxCandidateDetail(
            candidatePath: String,
            fallbackName: String,
            fallbackAvatar: String,
            singleCandidateInSearch: Boolean
        ): CrossSiteActressMatch? {
            if (candidatePath.isBlank() || !seenCandidatePaths.add(candidatePath)) return null
            val detail = try {
                ltxSite.fetchByPath(path = candidatePath, label = fallbackName, page = 1)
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
            val profile = detail.actressProfile ?: return null
            val candSlug = extractActressSlugFromPath(candidatePath).orEmpty()
            val matched = matchesActressCrossSite(
                sourceName = actressName,
                sourceJapaneseName = normalizedJaDisplay,
                sourceSlug = sourceSlug,
                candidateName = profile.name.ifBlank { fallbackName },
                candidateJapaneseName = profile.japaneseName,
                candidateSlug = candSlug,
                singleCandidateInSearch = singleCandidateInSearch
            )
            if (!matched) return null
            return CrossSiteActressMatch(
                siteId = LTXJAV_SITE_ID,
                path = candidatePath,
                name = profile.name.ifBlank { fallbackName },
                japaneseName = normalizeJapaneseKana(profile.japaneseName),
                avatarUrl = profile.avatarUrl.ifBlank { fallbackAvatar }
            )
        }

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

            val isSingle = candidates.size == 1
            // 列表直出命中（含日文原名直出，或无日文名时的英文/罗马音规则直接命中）
            candidates.firstOrNull { candidate ->
                val candSlug = extractActressSlugFromPath(candidate.path).orEmpty()
                val hasDirectJaMatch = jaNormKey.isNotBlank() &&
                    candidate.japaneseName.isNotBlank() &&
                    normalizeActressMatchKey(candidate.japaneseName) == jaNormKey
                val hasDirectEnMatch = jaNormKey.isBlank() && matchesActressCrossSite(
                    sourceName = actressName,
                    sourceJapaneseName = normalizedJaDisplay,
                    sourceSlug = sourceSlug,
                    candidateName = candidate.name,
                    candidateJapaneseName = candidate.japaneseName,
                    candidateSlug = candSlug,
                    singleCandidateInSearch = isSingle
                )
                hasDirectJaMatch || hasDirectEnMatch
            }?.let { hit ->
                // 若来源侧无日文名，顺手查一次 LTX 个人页看是否能补全日文原名；若已有或请求失败则直接复用列表条目
                if (jaNormKey.isBlank() && hit.japaneseName.isBlank()) {
                    verifyLtxCandidateDetail(hit.path, hit.name, hit.avatarUrl, isSingle)?.let { return it }
                }
                return CrossSiteActressMatch(
                    siteId = LTXJAV_SITE_ID,
                    path = hit.path,
                    name = hit.name,
                    japaneseName = normalizeJapaneseKana(hit.japaneseName).ifBlank { normalizedJaDisplay },
                    avatarUrl = hit.avatarUrl
                )
            }

            // 列表中未直接命中（如 /search/list JSON 未带日文别名）时，下探前 2 个候选详情页核验
            for (candidate in candidates.take(2)) {
                verifyLtxCandidateDetail(
                    candidatePath = candidate.path,
                    fallbackName = candidate.name,
                    fallbackAvatar = candidate.avatarUrl,
                    singleCandidateInSearch = isSingle
                )?.let { return it }
            }
        }

        // 同 slug 直连兜底：应对如 Aika 等 /search/list 未召回但 /idol/aika 存在的站点条目
        if (sourceSlug.isNotBlank()) {
            verifyLtxCandidateDetail(
                candidatePath = "/idol/$sourceSlug",
                fallbackName = actressName,
                fallbackAvatar = "",
                singleCandidateInSearch = true
            )?.let { return it }
        }

        if (lastTransientError != null) throw lastTransientError
        return null
    }

    private suspend fun probe123AvActress(
        normalizedJaDisplay: String,
        jaNormKey: String,
        actressName: String,
        sourcePath: String
    ): CrossSiteActressMatch? {
        val avConfig = siteRegistry.siteConfig(DEFAULT_SITE_ID)
        val avSite = siteRegistry.siteFor(DEFAULT_SITE_ID)
        val localePrefix = avConfig.localePath.trim('/').let { if (it.isBlank()) "" else "/$it" }
        val sourceSlug = extractActressSlugFromPath(sourcePath).orEmpty()

        fun targetPathFor(slug: String?, fallbackPath: String): String =
            if (!slug.isNullOrBlank()) "$localePrefix/actresses/$slug" else fallbackPath

        val seenCandidateSlugs = LinkedHashSet<String>()
        var lastTransientError: Throwable? = null

        suspend fun verifyCandidateProfile(
            slug: String,
            fallbackName: String,
            fallbackAvatar: String,
            singleCandidateInSearch: Boolean = false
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

            val profile = jaDetail.actressProfile ?: return null
            val profileJa = profile.japaneseName
            val profileName = profile.name
            val matched = matchesActressCrossSite(
                sourceName = actressName,
                sourceJapaneseName = normalizedJaDisplay,
                sourceSlug = sourceSlug,
                candidateName = profileName.ifBlank { fallbackName },
                candidateJapaneseName = profileJa,
                candidateSlug = slug,
                singleCandidateInSearch = singleCandidateInSearch
            )
            if (!matched) return null

            val resolvedJa = normalizeJapaneseKana(profileJa.ifBlank { normalizedJaDisplay })
            return CrossSiteActressMatch(
                siteId = DEFAULT_SITE_ID,
                path = targetPathFor(slug, "/ja/actresses/$slug"),
                name = fallbackName.ifBlank { profileName.ifBlank { slug } },
                japaneseName = if (hasJapaneseScript(resolvedJa)) resolvedJa else "",
                avatarUrl = profile.avatarUrl.ifBlank { fallbackAvatar }
            )
        }

        suspend fun fetchActressSearch(searchPath: String, query: String): List<IndexEntry> {
            val page = try {
                avSite.fetchByPath(
                    path = searchPath,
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
            }
            return page?.entries.orEmpty()
        }

        fun findDirectListHit(entries: List<IndexEntry>): IndexEntry? {
            val isSingle = entries.size == 1
            return entries.firstOrNull { entry ->
                val candSlug = extractActressSlugFromPath(entry.path).orEmpty()
                matchesActressCrossSite(
                    sourceName = actressName,
                    sourceJapaneseName = normalizedJaDisplay,
                    sourceSlug = sourceSlug,
                    candidateName = entry.name,
                    candidateJapaneseName = entry.japaneseName,
                    candidateSlug = candSlug,
                    singleCandidateInSearch = isSingle
                )
            }
        }

        // 1. 若有日文名，先发 1 次 /ja/actresses?q=（不再盲发 3 轮假名变体；真实站点通常英文索引更易命中）
        if (normalizedJaDisplay.isNotBlank()) {
            val entries = fetchActressSearch("/ja/actresses", normalizedJaDisplay)
            if (entries.isNotEmpty()) {
                findDirectListHit(entries)?.let { hit ->
                    val slug = extractActressSlugFromPath(hit.path)
                    if (is123Avatar(hit.avatarUrl) || slug.isNullOrBlank()) {
                        return CrossSiteActressMatch(
                            siteId = DEFAULT_SITE_ID,
                            path = targetPathFor(slug, hit.path),
                            name = hit.name,
                            japaneseName = normalizedJaDisplay,
                            avatarUrl = hit.avatarUrl
                        )
                    }
                    verifyCandidateProfile(slug, hit.name, hit.avatarUrl, entries.size == 1)?.let { return it }
                }
                for (entry in entries.take(2)) {
                    val slug = extractActressSlugFromPath(entry.path) ?: continue
                    verifyCandidateProfile(slug, entry.name, entry.avatarUrl, entries.size == 1)?.let { return it }
                }
            }
        }

        // 2. 英文/罗马音查询：
        //    - 来源自带日文名时优先搜 /ja/actresses?q=（列表直接带半全角日文名或英文回退名 + 123 头像，1 次请求核验）；
        //    - 来源无日文名时优先搜当前语种页（如 /cn/actresses?q=，列表直接返回英文名 + 123 头像，避免 /ja/ 只返回日文导致无法与来源英文名比对）。
        val primaryEnglish = extractActressNameVariants(actressName)
            .firstOrNull { !hasJapaneseScript(it) }
            .orEmpty()
            .trim()
        val englishQueries = buildList {
            if (primaryEnglish.isNotBlank()) add(primaryEnglish)
            addAll(buildEnglishSearchFallbackQueries(actressName))
        }.distinct()

        val primarySearchPath = if (normalizedJaDisplay.isNotBlank() || localePrefix.isBlank()) {
            "/ja/actresses"
        } else {
            "$localePrefix/actresses"
        }
        val secondarySearchPath = if (primarySearchPath != "/ja/actresses") {
            "/ja/actresses"
        } else if (localePrefix.isNotBlank() && localePrefix != "/ja") {
            "$localePrefix/actresses"
        } else {
            null
        }

        for ((idx, query) in englishQueries.withIndex()) {
            var entries = fetchActressSearch(primarySearchPath, query)
            if (entries.isEmpty() && idx == 0 && secondarySearchPath != null) {
                entries = fetchActressSearch(secondarySearchPath, query)
            }
            if (entries.isEmpty()) continue

            findDirectListHit(entries)?.let { hit ->
                val slug = extractActressSlugFromPath(hit.path)
                // 搜索列表已按英文/罗马音或日文规则命中且带可用 123av 头像时，直接采用，不再额外拉取 /ja 个人页
                if (is123Avatar(hit.avatarUrl) || slug.isNullOrBlank()) {
                    return CrossSiteActressMatch(
                        siteId = DEFAULT_SITE_ID,
                        path = targetPathFor(slug, hit.path),
                        name = hit.name,
                        japaneseName = normalizedJaDisplay.ifBlank { normalizeJapaneseKana(hit.japaneseName) },
                        avatarUrl = hit.avatarUrl
                    )
                }
                verifyCandidateProfile(slug, hit.name, hit.avatarUrl, entries.size == 1)?.let { return it }
            }

            // 列表返回条目未直接匹配（如 /cn/ 返回中文名，或括号别名/罗马音仍需打开 /ja 核验）时，下探前 2 个详情页
            val englishKey = normalizeEnglishActressKey(actressName)
            val orderedCandidates = entries.sortedByDescending { entry ->
                if (englishKey.isNotBlank() && englishKey in extractEnglishActressKeys(entry.name)) 1 else 0
            }
            for (entry in orderedCandidates.take(2)) {
                val slug = extractActressSlugFromPath(entry.path) ?: continue
                verifyCandidateProfile(slug, entry.name, entry.avatarUrl, entries.size == 1)?.let { return it }
            }
        }

        // 3. 同 slug 直连兜底（如 Aika / Julia 或同 slug 页面）
        if (sourceSlug.isNotBlank()) {
            verifyCandidateProfile(
                slug = sourceSlug,
                fallbackName = primaryEnglish.ifBlank { actressName },
                fallbackAvatar = "",
                singleCandidateInSearch = true
            )?.let { return it }
        }

        if (lastTransientError != null) throw lastTransientError
        return null
    }

    companion object {
        const val NEGATIVE_CACHE_TTL_MS = 12L * 60L * 60L * 1000L
        const val POSITIVE_CACHE_TTL_MS = 30L * 24L * 60L * 60L * 1000L
    }
}
