package com.av123.video.data.crosssite

import androidx.compose.runtime.Immutable
import com.av123.video.data.db.ActressAvatarNegativeDao
import com.av123.video.data.db.ActressAvatarNegativeEntity
import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.db.PeerVideoHintDao
import com.av123.video.data.model.ActressProfile
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.IndexEntry
import com.av123.video.data.model.Video
import com.av123.video.data.model.isUsableAvatarUrl
import com.av123.video.data.net.HttpStatusException
import com.av123.video.data.repository.PageCacheStore
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.defaultClusterPeerSiteId
import com.av123.video.data.source.LtxJavVideoDataSource
import com.av123.video.data.source.SiteRegistry
import com.av123.video.data.source.VideoCodeNormalizer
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
import com.av123.video.data.source.normalizeEnglishRomajiToken
import com.av123.video.data.source.normalizeJapaneseDisplayName
import com.av123.video.data.source.normalizeJapaneseKana
import kotlinx.coroutines.CancellationException
import java.util.concurrent.ConcurrentHashMap

private val WHITESPACE_SPLIT_REGEX = Regex("""\s+""")

@Immutable
data class CrossSiteActressMatch(
    val siteId: String,
    val path: String,
    val name: String,
    val japaneseName: String,
    val avatarUrl: String = "",
    val isManualBinding: Boolean = false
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
    private val onEvictLtxAvatar: (String) -> Unit = {},
    private val actressPageLoader: ActressPageLoader? = null,
    private val avatarNegativeDao: ActressAvatarNegativeDao? = null,
    private val pageCacheStore: PageCacheStore? = null,
    private val peerVideoHintDao: PeerVideoHintDao? = null,
    private val peerDetailCoordinator: PeerDetailFetchCoordinator? = null
) {

    private val missing123AvatarPaths = ConcurrentHashMap<String, Long>()

    internal fun ltxBaseUrl(): String =
        if (siteRegistry.hasSite(LTXJAV_SITE_ID)) siteRegistry.siteConfig(LTXJAV_SITE_ID).baseUrl else ""

    internal fun is123Avatar(url: String): Boolean =
        isPreferred123ActressAvatarUrl(url, ltxBaseUrl())

    private fun isLtxActressPath(path: String): Boolean =
        path.startsWith("/idol/", ignoreCase = true) || path.startsWith("/ja/idol/", ignoreCase = true)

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
            if (!slug.isNullOrBlank()) {
                // 同一演员在不同语种/站点路径下可能只存了其中一种路径（如 123 侧关联时写入
                // `/idol/<slug>`，但从 LTX 日文页 `/ja/idol/<slug>` 进入）。两侧 alternates
                // 都要尝试，否则已关联演员在另一侧找不到缓存、按钮无法出现。
                val alternates = if (isLtxActressPath(cleanPath)) {
                    listOf("/idol/$slug", "/ja/idol/$slug")
                } else {
                    listOf("/cn/actresses/$slug", "/ja/actresses/$slug", "/en/actresses/$slug", "/tw/actresses/$slug")
                }
                for (alt in alternates) {
                    if (alt.equals(cleanPath, ignoreCase = true)) continue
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
            val sourceSlug = extractActressSlugFromPath(cleanPath)
            // 单词艺名必须用 slug 兜底；比较时优先同站点路径，再退回对端路径。
            // 旧逻辑只取 123 路径的 slug，导致 LTX 侧已关联的单名演员（如 Aoi）被误判为未命中。
            val primaryPath = if (isLtxActressPath(cleanPath)) byEn.siteLtxPath else byEn.site123avPath
            val secondaryPath = if (isLtxActressPath(cleanPath)) byEn.site123avPath else byEn.siteLtxPath
            val slugHit = sourceSlug?.let { slug ->
                listOf(primaryPath, secondaryPath).any { path ->
                    extractActressSlugFromPath(path)?.equals(slug, ignoreCase = true) == true
                }
            } == true
            if (enKey.count { it == ' ' } + 1 >= 2 || slugHit) {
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
        if (existing.isManualBinding) return false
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
        val cleanExistingPath = existing.site123avPath.substringBefore('?').trim()
        if (cleanExistingPath.isNotBlank()) {
            clearAvatarNegativeCache(cleanExistingPath)
        }

        if (existing.avatarUrl != avatarUrl123) {
            evictLtxAvatarIfReplaced(existing.avatarUrl, avatarUrl123)
            runCatchingCancellable {
                actressMappingDao.upsert(
                    existing.copy(avatarUrl = avatarUrl123, updatedAt = clockMs())
                )
            }
        }
    }

    /** 成功绑定/探测到 123 头像后清理对应路径（及同 slug 语种路径）的内存与持久化头像负缓存 */
    private suspend fun clearAvatarNegativeCache(path123av: String) {
        val cleanPath = path123av.substringBefore('?').trim()
        if (cleanPath.isBlank()) return
        val keys = buildSet {
            add(cleanPath)
            val slug = extractActressSlugFromPath(cleanPath)
            if (!slug.isNullOrBlank()) {
                add("/ja/actresses/$slug")
                add("/cn/actresses/$slug")
                add("/en/actresses/$slug")
                add("/tw/actresses/$slug")
            }
        }
        keys.forEach { missing123AvatarPaths.remove(it) }
        avatarNegativeDao?.let { dao ->
            keys.forEach { key ->
                runCatchingCancellable { dao.delete(key) }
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
        val negativeDao = avatarNegativeDao
        if (negativeDao != null) {
            val persisted = runCatchingCancellable { negativeDao.get(cleanPath) }.getOrNull()
            if (persisted != null && persisted.expiresAt > now) {
                missing123AvatarPaths[cleanPath] = persisted.expiresAt
                return ""
            }
        }
        return runCatchingCancellable {
            rateLimiter.singleFlight("actress-avatar:$DEFAULT_SITE_ID:$cleanPath") {
                // 二次检查：并发等待方拿到执行权时，其他任务可能已写入内存/持久化负缓存
                val recheckNow = clockMs()
                val recheckMem = missing123AvatarPaths[cleanPath]
                if (recheckMem != null && recheckMem > recheckNow) return@singleFlight ""
                if (negativeDao != null) {
                    val persisted = runCatchingCancellable { negativeDao.get(cleanPath) }.getOrNull()
                    if (persisted != null && persisted.expiresAt > recheckNow) {
                        missing123AvatarPaths[cleanPath] = persisted.expiresAt
                        return@singleFlight ""
                    }
                }
                val slug = extractActressSlugFromPath(cleanPath)
                val targetPath = if (!slug.isNullOrBlank()) "/ja/actresses/$slug" else cleanPath
                val avSite = siteRegistry.siteFor(DEFAULT_SITE_ID)
                val page = try {
                    val loader = actressPageLoader
                    if (loader != null) {
                        loader.load(
                            siteId = DEFAULT_SITE_ID,
                            path = targetPath,
                            label = fallbackName,
                            name = fallbackName,
                            mainOnly = true
                        )
                    } else {
                        rateLimiter.pace {
                            avSite.fetchByPathMainOnly(path = targetPath, label = fallbackName, page = 1)
                        }
                    }
                } catch (e: HttpStatusException) {
                    if (e.code == 404 || e.code == 410) null else throw e
                }
                val avatar = page?.actressProfile?.avatarUrl.orEmpty()
                if (is123Avatar(avatar)) {
                    clearAvatarNegativeCache(cleanPath)
                    avatar
                } else {
                    // 负缓存只增不删会在长会话里缓慢膨胀：超过上限先清掉已过期项
                    if (missing123AvatarPaths.size >= MISSING_AVATAR_CACHE_MAX) {
                        val nowMs = clockMs()
                        missing123AvatarPaths.entries.removeAll { it.value <= nowMs }
                    }
                    val expiresAt = clockMs() + NEGATIVE_CACHE_TTL_MS
                    missing123AvatarPaths[cleanPath] = expiresAt
                    if (negativeDao != null) {
                        runCatchingCancellable {
                            val writeNow = clockMs()
                            negativeDao.upsert(
                                ActressAvatarNegativeEntity(
                                    path = cleanPath,
                                    expiresAt = expiresAt,
                                    updatedAt = writeNow
                                )
                            )
                        }
                    }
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
        val peerSiteId = defaultClusterPeerSiteId(cleanSourceSite) ?: return null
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
                val upgradedJaDisplay = normalizeJapaneseDisplayName(jaSourceRaw)
                    .ifBlank { existing.japaneseDisplayName }
                val upgradedEn = existing.normalizedEnglishKey.ifBlank { enNormKey }
                val needsUpdate = (preferredAvatar.isNotBlank() && preferredAvatar != existing.avatarUrl) ||
                    upgradedJa != existing.normalizedJapaneseName ||
                    upgradedJaDisplay != existing.japaneseDisplayName ||
                    upgradedEn != existing.normalizedEnglishKey
                if (needsUpdate) {
                    evictLtxAvatarIfReplaced(existing.avatarUrl, preferredAvatar)
                    actressMappingDao.upsert(
                        existing.copy(
                            normalizedJapaneseName = upgradedJa,
                            japaneseDisplayName = upgradedJaDisplay,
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
                    japaneseName = normalizedJaDisplay.ifBlank { resolveCachedDisplayJapaneseName(existing) },
                    avatarUrl = preferredAvatar,
                    isManualBinding = existing.isManualBinding
                )
            }
            if (!existing.isManualBinding && existing.isNegativeHit && existing.expiresAt > now) {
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
            rateLimiter.singleFlight("actress:$cleanSourceSite:$peerSiteId:$dedupIdentity") {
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
            when (sourceSiteId) {
                LTXJAV_SITE_ID -> pathLtx = sourcePath
                DEFAULT_SITE_ID -> path123av = sourcePath
                else -> return null
            }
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
                if (peerSiteId == DEFAULT_SITE_ID && cachedPeerPath.isNotBlank()) {
                    clearAvatarNegativeCache(cachedPeerPath)
                }
                if (existing != null && preferredAvatar != existing.avatarUrl) {
                    evictLtxAvatarIfReplaced(existing.avatarUrl, preferredAvatar)
                    actressMappingDao.upsert(existing.copy(avatarUrl = preferredAvatar, updatedAt = clockMs()))
                }
            }
            return CrossSiteActressMatch(
                siteId = peerSiteId,
                path = cachedPeerPath,
                name = existing?.displayName?.ifBlank { actressName } ?: actressName,
                japaneseName = normalizedJaDisplay.ifBlank {
                    existing?.let(::resolveCachedDisplayJapaneseName).orEmpty()
                },
                avatarUrl = preferredAvatar,
                isManualBinding = existing?.isManualBinding == true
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
            if (path123av.isNotBlank() && is123Avatar(preferredAvatar)) {
                clearAvatarNegativeCache(path123av)
            }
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
                    japaneseDisplayName = normalizeJapaneseDisplayName(
                        normalizedJaDisplay.ifBlank { matched.japaneseName }
                    ).ifBlank { existing?.japaneseDisplayName.orEmpty() },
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

        if (existing?.isManualBinding == true) {
            return null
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
        // 一次关联的总请求预算（按实际 HTTP 请求数扣减）：多查询 × 多索引 × 多候选详情，最坏会放大到二十几次请求。
        // 预算耗尽后按"未找到"返回，由上层走负缓存，避免详情页打开时流量与耗时失控。
        var requestBudget = ACTRESS_PROBE_REQUEST_BUDGET

        fun tryConsumeBudget(httpCount: Int): Boolean {
            if (httpCount <= 0) return true
            if (requestBudget < httpCount) return false
            requestBudget -= httpCount
            return true
        }

        suspend fun verifyLtxCandidateDetail(
            candidatePath: String,
            fallbackName: String,
            fallbackAvatar: String,
            singleCandidateInSearch: Boolean
        ): CrossSiteActressMatch? {
            if (candidatePath.isBlank() || !seenCandidatePaths.add(candidatePath)) return null
            val loader = actressPageLoader
            if (loader == null) {
                val httpCount = estimateHttpRequestCount(LTXJAV_SITE_ID, candidatePath, mainOnly = false)
                if (!tryConsumeBudget(httpCount)) return null
            }
            val detail = try {
                if (loader != null) {
                    loader.load(
                        siteId = LTXJAV_SITE_ID,
                        path = candidatePath,
                        label = fallbackName,
                        name = fallbackName,
                        consumeBudget = { count -> tryConsumeBudget(count) }
                    )
                } else {
                    rateLimiter.pace { ltxSite.fetchByPath(path = candidatePath, label = fallbackName, page = 1) }
                }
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
            if (requestBudget <= 0) break
            // 搜索索引请求固定按 1 次实际 HTTP 请求记账
            if (!tryConsumeBudget(1)) break
            val candidates = try {
                if (ltxSite is LtxJavVideoDataSource) {
                    rateLimiter.pace { ltxSite.searchIdols(query) }
                } else {
                    rateLimiter.pace { ltxSite.search(query, 1).entries }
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

            // 列表中未直接命中（如 /search/list JSON 未带日文别名）时，下探前 3 个候选详情页核验
            for (candidate in candidates.take(3)) {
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
        // 与 LTX 侧同源的总请求预算（按实际 HTTP 请求数扣减），防止"日文名 2 索引 + 多组英文查询 × 2 索引 + 候选详情"叠加放大
        var requestBudget = ACTRESS_PROBE_REQUEST_BUDGET

        fun tryConsumeBudget(httpCount: Int): Boolean {
            if (httpCount <= 0) return true
            if (requestBudget < httpCount) return false
            requestBudget -= httpCount
            return true
        }

        suspend fun verifyCandidateProfile(
            slug: String,
            fallbackName: String,
            fallbackAvatar: String,
            singleCandidateInSearch: Boolean = false
        ): CrossSiteActressMatch? {
            if (slug.isBlank() || !seenCandidateSlugs.add(slug.lowercase())) return null
            val loader = actressPageLoader
            val targetPath = "/ja/actresses/$slug"
            if (loader == null) {
                val httpCount = estimateHttpRequestCount(DEFAULT_SITE_ID, targetPath, mainOnly = false)
                if (!tryConsumeBudget(httpCount)) return null
            }
            val jaDetail = try {
                if (loader != null) {
                    loader.load(
                        siteId = DEFAULT_SITE_ID,
                        path = targetPath,
                        label = fallbackName,
                        name = fallbackName,
                        consumeBudget = { count -> tryConsumeBudget(count) }
                    )
                } else {
                    rateLimiter.pace {
                        avSite.fetchByPathMainOnly(path = targetPath, label = fallbackName, page = 1)
                    }
                }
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
            if (requestBudget <= 0) return emptyList()
            // 索引搜索只抓主页面（单 HTTP），预算按 1 扣减；避免 fetchByPath 在 /ja 索引或非 /ja 路径内部并发双抓
            val httpCount = estimateHttpRequestCount(DEFAULT_SITE_ID, searchPath, mainOnly = true)
            if (!tryConsumeBudget(httpCount)) return emptyList()
            val page = try {
                rateLimiter.pace {
                    avSite.fetchByPathMainOnly(
                        path = searchPath,
                        label = "",
                        page = 1,
                        params = mapOf("q" to query)
                    )
                }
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

        val localeSearchPath = if (localePrefix.isNotBlank() && localePrefix != "/ja") {
            "$localePrefix/actresses"
        } else {
            null
        }
        val jaSearchPath = "/ja/actresses"

        /** 对一次索引查询的结果做直出命中 + 前几个候选详情核验 */
        suspend fun matchSearchResults(
            entries: List<IndexEntry>,
            displayJapaneseName: String
        ): CrossSiteActressMatch? {
            if (entries.isEmpty()) return null
            findDirectListHit(entries)?.let { hit ->
                val slug = extractActressSlugFromPath(hit.path)
                // 列表已按日文/英文规则命中且带可用 123av 头像时，直接采用
                if (is123Avatar(hit.avatarUrl) || slug.isNullOrBlank()) {
                    return CrossSiteActressMatch(
                        siteId = DEFAULT_SITE_ID,
                        path = targetPathFor(slug, hit.path),
                        name = hit.name,
                        japaneseName = displayJapaneseName.ifBlank { normalizeJapaneseKana(hit.japaneseName) },
                        avatarUrl = hit.avatarUrl
                    )
                }
                verifyCandidateProfile(slug, hit.name, hit.avatarUrl, entries.size == 1)?.let { return it }
            }
            // 列表未直接命中（如 /cn/ 返回中文名、日文名需 /ja 核验）时下探详情
            val englishKey = normalizeEnglishActressKey(actressName)
            val orderedCandidates = entries.sortedByDescending { entry ->
                if (englishKey.isNotBlank() && englishKey in extractEnglishActressKeys(entry.name)) 1 else 0
            }
            for (entry in orderedCandidates.take(3)) {
                val slug = extractActressSlugFromPath(entry.path) ?: continue
                verifyCandidateProfile(slug, entry.name, entry.avatarUrl, entries.size == 1)?.let { return it }
            }
            return null
        }

        // 1. 日文名查询：不能只搜 /ja 索引。123 各语种索引收录的名字形态并不统一
        //    （同一人可能只在 /cn 用日文名、在 /ja 用英文名），未命中时补搜当前语种页。
        if (normalizedJaDisplay.isNotBlank()) {
            matchSearchResults(
                fetchActressSearch(jaSearchPath, normalizedJaDisplay),
                normalizedJaDisplay
            )?.let { return it }
            if (localeSearchPath != null && localeSearchPath != jaSearchPath) {
                matchSearchResults(
                    fetchActressSearch(localeSearchPath, normalizedJaDisplay),
                    normalizedJaDisplay
                )?.let { return it }
            }
        }

        // 2. 英文/罗马音查询：同样逐词尝试两个索引页。原逻辑仅在主索引返回空列表时才
        //    回退次索引；主索引返回了“不相关结果”时会直接放弃，导致 LTX→123 大量漏匹配。
        val primaryEnglish = extractActressNameVariants(actressName)
            .firstOrNull { !hasJapaneseScript(it) }
            .orEmpty()
            .trim()
        val englishQueries = buildList {
            if (primaryEnglish.isNotBlank()) add(primaryEnglish)
            addAll(buildEnglishSearchFallbackQueries(actressName))
        }.distinct()

        val primarySearchPath = if (normalizedJaDisplay.isNotBlank() || localePrefix.isBlank()) {
            jaSearchPath
        } else {
            localeSearchPath ?: jaSearchPath
        }
        val secondarySearchPath = if (primarySearchPath != jaSearchPath) {
            jaSearchPath
        } else {
            localeSearchPath
        }

        for (query in englishQueries) {
            val paths = buildList {
                add(primarySearchPath)
                secondarySearchPath?.takeIf { it != primarySearchPath }?.let(::add)
            }
            for (path in paths) {
                matchSearchResults(
                    fetchActressSearch(path, query),
                    normalizedJaDisplay
                )?.let { return it }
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

    /**
     * 手动跨站绑定：永久优先于自动探测与负缓存（`isManualBinding = true`, `expiresAt = Long.MAX_VALUE`）。
     * 写入前会清理旧路径冲突的自动/负缓存行，避免被历史记录阻断。
     */
    suspend fun bindManualPeerActress(
        sourceSiteId: String,
        sourcePath: String,
        sourceName: String,
        sourceJapaneseName: String,
        sourceAvatarUrl: String,
        peerCandidate: CrossSiteActressMatch
    ): CrossSiteActressMatch {
        val cleanSourceSite = siteRegistry.normalizeSiteId(sourceSiteId)
        val cleanSourcePath = sourcePath.substringBefore('?').trim()
        val cleanPeerSite = siteRegistry.normalizeSiteId(peerCandidate.siteId)
        require(
            cleanSourceSite in setOf(DEFAULT_SITE_ID, LTXJAV_SITE_ID) &&
                cleanPeerSite in setOf(DEFAULT_SITE_ID, LTXJAV_SITE_ID) &&
                cleanSourceSite != cleanPeerSite
        ) { "仅支持 default 跨站聚类内的站点手动绑定: $cleanSourceSite <-> $cleanPeerSite" }
        val cleanPeerPath = peerCandidate.path.substringBefore('?').trim()

        val path123av = if (cleanSourceSite == DEFAULT_SITE_ID) cleanSourcePath else cleanPeerPath
        val pathLtx = if (cleanSourceSite == LTXJAV_SITE_ID) cleanSourcePath else cleanPeerPath

        val sourceJaKeys = extractJapaneseActressKeys(sourceJapaneseName) + extractJapaneseActressKeys(sourceName)
        val peerJaKeys = extractJapaneseActressKeys(peerCandidate.japaneseName) + extractJapaneseActressKeys(peerCandidate.name)
        val commonJaKey = sourceJaKeys.firstOrNull { it in peerJaKeys }.orEmpty()

        val sourceEnKeys = extractEnglishActressKeys(sourceName) + extractEnglishActressKeys(sourceJapaneseName)
        val peerEnKeys = extractEnglishActressKeys(peerCandidate.name) + extractEnglishActressKeys(peerCandidate.japaneseName)
        val commonEnKey = sourceEnKeys.firstOrNull { it in peerEnKeys }.orEmpty()

        val slug123 = extractActressSlugFromPath(path123av).orEmpty().ifBlank { path123av }
        val slugLtx = extractActressSlugFromPath(pathLtx).orEmpty().ifBlank { pathLtx }
        val matchKey = when {
            commonJaKey.isNotBlank() -> "ja:$commonJaKey"
            commonEnKey.isNotBlank() -> "en:$commonEnKey"
            else -> "manual:$slug123|$slugLtx"
        }

        val resolvedJa = commonJaKey.ifBlank {
            sourceJaKeys.firstOrNull() ?: peerJaKeys.firstOrNull().orEmpty()
        }
        val resolvedEn = commonEnKey.ifBlank {
            sourceEnKeys.firstOrNull() ?: peerEnKeys.firstOrNull().orEmpty()
        }

        val preferredAvatar = pickPreferredAvatar(
            existingAvatar = "",
            sourceSiteId = cleanSourceSite,
            sourceAvatarUrl = sourceAvatarUrl,
            peerSiteId = cleanPeerSite,
            matchedAvatarUrl = peerCandidate.avatarUrl
        )

        val toDeleteKeys = LinkedHashSet<String>()
        if (path123av.isNotBlank()) {
            actressMappingDao.findAllBySitePath(path123av).forEach { toDeleteKeys += it.matchKey }
        }
        if (pathLtx.isNotBlank()) {
            actressMappingDao.findAllBySitePath(pathLtx).forEach { toDeleteKeys += it.matchKey }
        }
        toDeleteKeys.remove(matchKey)
        toDeleteKeys.forEach { oldKey ->
            runCatchingCancellable { actressMappingDao.deleteByMatchKey(oldKey) }
        }

        val entity = ActressMappingEntity(
            matchKey = matchKey,
            normalizedJapaneseName = resolvedJa,
            japaneseDisplayName = normalizeJapaneseDisplayName(
                sourceJapaneseName.ifBlank { peerCandidate.japaneseName }
            ),
            normalizedEnglishKey = resolvedEn,
            site123avPath = path123av,
            siteLtxPath = pathLtx,
            displayName = sourceName.ifBlank { peerCandidate.name },
            avatarUrl = preferredAvatar,
            isNegativeHit = false,
            expiresAt = Long.MAX_VALUE,
            updatedAt = clockMs(),
            isManualBinding = true
        )
        actressMappingDao.upsert(entity)
        if (path123av.isNotBlank()) clearAvatarNegativeCache(path123av)
        return peerCandidate.copy(
            siteId = cleanPeerSite,
            path = cleanPeerPath,
            avatarUrl = preferredAvatar.ifBlank { peerCandidate.avatarUrl },
            isManualBinding = true
        )
    }

    /** 解除当前创作者的手动跨站绑定，仅删除 `isManualBinding == true` 的行 */
    suspend fun unbindManualPeerActress(
        sitePath: String,
        japaneseName: String = "",
        name: String = ""
    ): Boolean {
        val cleanPath = sitePath.substringBefore('?').trim()
        val targets = buildList {
            if (cleanPath.isNotBlank()) addAll(actressMappingDao.findAllBySitePath(cleanPath))
            findCachedMapping(cleanPath, japaneseName, name)?.let(::add)
        }.filter { it.isManualBinding }.distinctBy { it.matchKey }

        if (targets.isEmpty()) return false
        targets.forEach { actressMappingDao.deleteByMatchKey(it.matchKey) }
        return true
    }

    /** 为手动跨站绑定 Sheet 生成默认候选搜索词（日文名 / 原英文名 / 倒序 / 音译等价词 / 拆分词） */
    fun buildDefaultPeerSearchQueries(
        actressName: String,
        japaneseName: String
    ): List<String> {
        val queries = linkedSetOf<String>()
        val cleanJa = japaneseName.trim()
        if (cleanJa.isNotBlank() && hasJapaneseScript(cleanJa)) {
            queries += cleanJa
        }
        val primaryEnglish = extractActressNameVariants(actressName)
            .firstOrNull { !hasJapaneseScript(it) }
            .orEmpty()
            .trim()
        if (primaryEnglish.isNotBlank()) {
            queries += primaryEnglish
            val words = primaryEnglish.split(WHITESPACE_SPLIT_REGEX).filter { it.isNotBlank() }
            if (words.size == 2) {
                queries += "${words[1]} ${words[0]}"
            }
            val foldedWords = words.map { w ->
                val norm = normalizeEnglishRomajiToken(w)
                if (norm.equals(w, ignoreCase = true)) w else norm
            }
            val foldedPhrase = foldedWords.joinToString(" ")
            if (foldedPhrase.isNotBlank() && !foldedPhrase.equals(primaryEnglish, ignoreCase = true)) {
                queries += foldedPhrase
            }
            words.filter { it.length >= 3 }.forEach { w ->
                queries += w
                val norm = normalizeEnglishRomajiToken(w)
                if (!norm.equals(w, ignoreCase = true)) queries += norm
            }
        }
        if (queries.isEmpty() && actressName.isNotBlank()) {
            queries += actressName.trim()
        }
        return queries.toList()
    }

    private fun resolveCachedDisplayJapaneseName(entity: ActressMappingEntity): String {
        // ① 显示名字段优先：保留括号与别名分隔符，绝不使用匹配 key 冒充显示名
        entity.japaneseDisplayName.trim().takeIf { it.isNotBlank() }?.let {
            return normalizeJapaneseDisplayName(it)
        }
        // ② 兼容旧缓存：displayName 本身含日文且与归一化 key 一致
        val display = entity.displayName.trim()
        val normJa = entity.normalizedJapaneseName.trim()
        if (display.isNotBlank() && hasJapaneseScript(display)) {
            val folded = normalizeActressMatchKey(display)
            if (normJa.isBlank() || folded == normJa) {
                return normalizeJapaneseDisplayName(display)
            }
        }
        // ③ 宁可返回空（上层退化为英文单行），也不把粘连的匹配 key 当显示名
        return ""
    }

    /** 拉取指定站点演员详情页资料（123av 优先尝试 `/ja/actresses/<slug>` 以同步拿头像与日文原名）。 */
    suspend fun fetchPeerActressProfile(
        siteId: String,
        path: String,
        fallbackName: String = ""
    ): ActressProfile? {
        val cleanSiteId = siteRegistry.normalizeSiteId(siteId)
        val cleanPath = path.substringBefore('?').trim()
        if (cleanPath.isBlank() || !siteRegistry.hasSite(cleanSiteId)) return null
        val site = siteRegistry.siteFor(cleanSiteId)
        val slug = extractActressSlugFromPath(cleanPath)
        val candidatePaths = if (cleanSiteId == DEFAULT_SITE_ID && !slug.isNullOrBlank()) {
            listOf("/ja/actresses/$slug", cleanPath).distinct()
        } else {
            listOf(cleanPath)
        }
        for (target in candidatePaths) {
            // 仅 123 的 cleanPath 回退（可能缺少日文合并资料的降级页）用 mainOnly；
            // 123 的 /ja/actresses/<slug> 与 LTX 路径需要完整 fetchByPath 以合并日文名
            val useMainOnly = cleanSiteId == DEFAULT_SITE_ID &&
                target.equals(cleanPath, ignoreCase = true) &&
                !target.startsWith("/ja/", ignoreCase = true)
            val page = runCatchingCancellable {
                try {
                    val loader = actressPageLoader
                    if (loader != null) {
                        loader.load(
                            siteId = cleanSiteId,
                            path = target,
                            label = fallbackName,
                            name = fallbackName,
                            mainOnly = useMainOnly
                        )
                    } else {
                        rateLimiter.pace {
                            if (useMainOnly) {
                                site.fetchByPathMainOnly(path = target, label = fallbackName, page = 1)
                            } else {
                                site.fetchByPath(path = target, label = fallbackName, page = 1)
                            }
                        }
                    }
                } catch (e: HttpStatusException) {
                    if (e.code == 404 || e.code == 410) null else throw e
                }
            }.getOrNull()
            val profile = page?.actressProfile
            if (profile != null) return profile
        }
        return null
    }

    /**
     * 当一侧缺失日文名而已知对端站点演员路径时，拉取对端演员详情页补齐日文原名并写回映射缓存。
     */
    suspend fun resolveMissingJapaneseNameFromPeer(
        sourceSiteId: String,
        sourcePath: String,
        peerSiteId: String,
        peerPath: String,
        actressName: String = ""
    ): String {
        val cleanPeerSite = siteRegistry.normalizeSiteId(peerSiteId)
        val cleanPeerPath = peerPath.substringBefore('?').trim()
        if (cleanPeerPath.isBlank()) return ""
        val profile = fetchPeerActressProfile(
            siteId = cleanPeerSite,
            path = cleanPeerPath,
            fallbackName = actressName
        ) ?: return ""
        val candidateJa = profile.japaneseName.trim().takeIf { hasJapaneseScript(it) }
            ?: if (cleanPeerSite == DEFAULT_SITE_ID) {
                profile.name.trim().takeIf { hasJapaneseScript(it) }
            } else {
                null
            }
        val cleanJa = candidateJa?.let(::normalizeJapaneseKana)?.takeIf { hasJapaneseScript(it) }.orEmpty()
        if (cleanJa.isBlank()) return ""
        upsertMappingJapaneseName(
            siteId = sourceSiteId,
            sitePath = sourcePath,
            name = actressName.ifBlank { profile.name },
            japaneseName = cleanJa,
            peerSiteId = cleanPeerSite,
            peerPath = cleanPeerPath
        )
        return cleanJa
    }

    /** 将已知或手动输入的日文原名同步写入 `actress_mappings`（若原为自动负缓存则解除以便重匹配）。 */
    suspend fun upsertMappingJapaneseName(
        siteId: String,
        sitePath: String,
        name: String,
        japaneseName: String,
        peerSiteId: String = "",
        peerPath: String = ""
    ) {
        val cleanJa = normalizeJapaneseKana(japaneseName.trim())
        if (!hasJapaneseScript(cleanJa)) return
        val jaKey = extractJapaneseActressKeys(cleanJa).firstOrNull().orEmpty()
        if (jaKey.isBlank()) return

        val cleanSourceSite = siteRegistry.normalizeSiteId(siteId)
        val cleanSourcePath = sitePath.substringBefore('?').trim()
        val cleanPeerSite = peerSiteId.trim()
        val cleanPeerPath = peerPath.substringBefore('?').trim()

        val existing = findCachedMapping(sitePath = cleanSourcePath, japaneseName = cleanJa, name = name)
            ?: cleanPeerPath.takeIf { it.isNotBlank() }?.let {
                findCachedMapping(sitePath = it, japaneseName = cleanJa, name = name)
            }
        val now = clockMs()
        if (existing != null) {
            val next123 = existing.site123avPath.ifBlank {
                when {
                    cleanSourceSite == DEFAULT_SITE_ID && cleanSourcePath.isNotBlank() -> cleanSourcePath
                    cleanPeerSite == DEFAULT_SITE_ID && cleanPeerPath.isNotBlank() -> cleanPeerPath
                    else -> ""
                }
            }
            val nextLtx = existing.siteLtxPath.ifBlank {
                when {
                    cleanSourceSite == LTXJAV_SITE_ID && cleanSourcePath.isNotBlank() -> cleanSourcePath
                    cleanPeerSite == LTXJAV_SITE_ID && cleanPeerPath.isNotBlank() -> cleanPeerPath
                    else -> ""
                }
            }
            val resetNegative = !existing.isManualBinding && existing.isNegativeHit
            actressMappingDao.upsert(
                existing.copy(
                    normalizedJapaneseName = jaKey,
                    japaneseDisplayName = normalizeJapaneseDisplayName(cleanJa),
                    site123avPath = next123,
                    siteLtxPath = nextLtx,
                    displayName = existing.displayName.ifBlank { name.ifBlank { cleanJa } },
                    isNegativeHit = if (resetNegative) false else existing.isNegativeHit,
                    expiresAt = if (resetNegative) 0L else existing.expiresAt,
                    updatedAt = now
                )
            )
            return
        }

        val path123 = when {
            cleanSourceSite == DEFAULT_SITE_ID -> cleanSourcePath
            cleanPeerSite == DEFAULT_SITE_ID -> cleanPeerPath
            else -> ""
        }
        val pathLtx = when {
            cleanSourceSite == LTXJAV_SITE_ID -> cleanSourcePath
            cleanPeerSite == LTXJAV_SITE_ID -> cleanPeerPath
            else -> ""
        }
        val enKey = normalizeEnglishActressKey(name)
        actressMappingDao.upsert(
            ActressMappingEntity(
                matchKey = "ja:$jaKey",
                normalizedJapaneseName = jaKey,
                japaneseDisplayName = normalizeJapaneseDisplayName(cleanJa),
                normalizedEnglishKey = enKey,
                site123avPath = path123,
                siteLtxPath = pathLtx,
                displayName = name.ifBlank { cleanJa },
                avatarUrl = "",
                isNegativeHit = false,
                expiresAt = 0L,
                updatedAt = now,
                isManualBinding = false
            )
        )
    }

    /** 兼容编号与名称输入的手动检索：识别为番号时优先反查对端同片参演创作者，无结果再退回姓名搜索。 */
    suspend fun searchPeerActressesManualOrCode(
        peerSiteId: String,
        rawQuery: String
    ): List<CrossSiteActressMatch> {
        val cleanQuery = rawQuery.trim()
        if (cleanQuery.isBlank()) return emptyList()
        if (looksLikeVideoCodeQuery(cleanQuery)) {
            val compactMatch = COMPACT_VIDEO_CODE_REGEX.matchEntire(cleanQuery)
            val normalizedCode = if (compactMatch != null) {
                "${compactMatch.groupValues[1].uppercase()}-${compactMatch.groupValues[2]}"
            } else {
                VideoCodeNormalizer.normalizeCode(cleanQuery)
            }
            if (normalizedCode.isNotBlank()) {
                val slug = VideoCodeNormalizer.normalizeSlug(normalizedCode)
                    .ifBlank { cleanQuery.lowercase() }
                val syntheticVideo = Video(
                    id = slug,
                    title = normalizedCode,
                    category = "",
                    code = normalizedCode,
                    siteId = peerSiteId
                )
                val byCode = runCatchingCancellable {
                    lookupPeerActressesByVideoCode(peerSiteId, syntheticVideo)
                }.getOrDefault(emptyList())
                if (byCode.isNotEmpty()) return byCode
            }
        }
        return searchPeerActressesManual(peerSiteId, cleanQuery)
    }

    private fun looksLikeVideoCodeQuery(query: String): Boolean {
        if (!query.any { it.isDigit() }) return false
        return VIDEO_CODE_QUERY_REGEX.matches(query.trim())
    }

    /** 手动在对方站点检索创作者候选（不自动落库，供用户点选确认） */
    suspend fun searchPeerActressesManual(
        peerSiteId: String,
        query: String
    ): List<CrossSiteActressMatch> {
        val cleanPeerSite = siteRegistry.normalizeSiteId(peerSiteId)
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank() || !siteRegistry.hasSite(cleanPeerSite)) return emptyList()
        val peerSite = siteRegistry.siteFor(cleanPeerSite)

        return if (cleanPeerSite == LTXJAV_SITE_ID) {
            val entries = if (peerSite is LtxJavVideoDataSource) {
                rateLimiter.pace { peerSite.searchIdols(cleanQuery) }
            } else {
                rateLimiter.pace { peerSite.search(cleanQuery, 1).entries }
            }
            entries.map { entry ->
                CrossSiteActressMatch(
                    siteId = LTXJAV_SITE_ID,
                    path = entry.path,
                    name = entry.name,
                    japaneseName = normalizeJapaneseKana(entry.japaneseName),
                    avatarUrl = entry.avatarUrl
                )
            }
        } else {
            val cfg = siteRegistry.siteConfig(DEFAULT_SITE_ID)
            val localePrefix = cfg.localePath.trim('/').let { if (it.isBlank()) "" else "/$it" }
            val primarySearchPath = if (localePrefix.isBlank()) "/actresses" else "$localePrefix/actresses"
            // 索引搜索只抓主页面（单 HTTP），统一 mainOnly 避免 fetchByPath 内部并发抓 /ja 页
            var entries = runCatchingCancellable {
                rateLimiter.pace {
                    peerSite.fetchByPathMainOnly(
                        primarySearchPath,
                        "",
                        page = 1,
                        params = mapOf("q" to cleanQuery)
                    ).entries
                }
            }.getOrDefault(emptyList())
            if (entries.isEmpty() && primarySearchPath != "/ja/actresses") {
                entries = runCatchingCancellable {
                    rateLimiter.pace {
                        peerSite.fetchByPathMainOnly(
                            "/ja/actresses",
                            "",
                            page = 1,
                            params = mapOf("q" to cleanQuery)
                        ).entries
                    }
                }.getOrDefault(emptyList())
            }
            entries.map { entry ->
                CrossSiteActressMatch(
                    siteId = DEFAULT_SITE_ID,
                    path = entry.path,
                    name = entry.name,
                    japaneseName = normalizeJapaneseKana(entry.japaneseName),
                    avatarUrl = entry.avatarUrl
                )
            }
        }
    }

    /**
     * 按当前页作品编号反查对方站点的同片详情页，提取参演创作者主页链接作为高置信候选。
     */
    suspend fun lookupPeerActressesByVideoCode(
        peerSiteId: String,
        video: Video
    ): List<CrossSiteActressMatch> {
        val cleanPeerSite = siteRegistry.normalizeSiteId(peerSiteId)
        if (!siteRegistry.hasSite(cleanPeerSite)) return emptyList()
        val peerSite = siteRegistry.siteFor(cleanPeerSite)
        val normalizedCode = VideoCodeNormalizer.normalizeCode(video.code.ifBlank { video.id })
        if (normalizedCode.isBlank()) return emptyList()

        val candidateSlugs = VideoCodeNormalizer.candidatePeerSlugs(video.id, normalizedCode)

        fun extractChips(resolvedVideo: Video?): List<CrossSiteActressMatch> {
            val resolved = resolvedVideo ?: return emptyList()
            val chips = resolved.infoRows
                .flatMap { it.chips }
                .filter { chip -> extractActressSlugFromPath(chip.path) != null }
                .distinctBy { it.path.substringBefore('?') }
            return chips.map { chip ->
                CrossSiteActressMatch(
                    siteId = cleanPeerSite,
                    path = chip.path,
                    name = chip.text,
                    japaneseName = normalizeJapaneseKana(chip.japaneseName),
                    avatarUrl = chip.avatarUrl
                )
            }
        }

        suspend fun readCachedDetailVideo(videoId: String): Video? {
            val id = videoId.trim()
            if (id.isBlank()) return null
            return runCatchingCancellable {
                pageCacheStore?.getDetail(id, cleanPeerSite)?.first?.video
            }.getOrNull()
        }

        // 1. 先查提示与本地详情缓存：命中可直接提取创作者 chips 时零网络返回
        val hint = peerVideoHintDao?.let { dao ->
            runCatchingCancellable { dao.get(normalizedCode, cleanPeerSite)?.toModel() }.getOrNull()
        }?.takeIf { !it.isExpired(clockMs()) }
        val cacheCandidateIds = buildList {
            if (hint != null && hint.peerVideoId.isNotBlank()) add(hint.peerVideoId.trim())
            addAll(candidateSlugs.take(2))
        }.distinct()
        for (id in cacheCandidateIds) {
            val cached = readCachedDetailVideo(id) ?: continue
            val cachedChips = extractChips(cached)
            if (cachedChips.isNotEmpty()) return cachedChips
        }
        if (hint?.isMiss == true) return emptyList()

        // 2. 未命中：单飞（并发同编号只抓一轮），注入协调器时走统一主页面抓取 + 提示落盘
        val resolvedVideo = runCatchingCancellable {
            rateLimiter.singleFlight("actress-code:$cleanPeerSite:$normalizedCode") {
                for (id in cacheCandidateIds) {
                    val cached = readCachedDetailVideo(id) ?: continue
                    if (extractChips(cached).isNotEmpty()) return@singleFlight cached
                }
                val coordinator = peerDetailCoordinator
                if (coordinator != null) {
                    val outcome = coordinator.fetchPeerDetail(
                        sourceVideo = video,
                        peerSiteId = cleanPeerSite,
                        normalizedCode = normalizedCode,
                        candidates = candidateSlugs,
                        preferredDetailPath = hint?.takeIf { it.isHit }?.peerDetailPath?.takeIf { it.isNotBlank() }
                    )
                    outcome.detail?.video?.let { return@singleFlight it }
                    val hitHint = outcome.hint?.takeIf { it.isHit }
                    if (hitHint != null) {
                        val cached = readCachedDetailVideo(hitHint.peerVideoId)
                        if (cached != null && extractChips(cached).isNotEmpty()) {
                            return@singleFlight cached
                        }
                        // 搜索兜底命中仅写部分提示：同一单飞块内顺序经协调器按已知唯一路径补抓一次
                        // （只抓该路径、不搜索；内部写完整提示、触发单次 persist 回调并逐请求 pace）
                        val detailPath = hitHint.peerDetailPath.trim()
                        if (detailPath.isNotBlank()) {
                            val upgraded = coordinator.fetchPeerDetail(
                                sourceVideo = video,
                                peerSiteId = cleanPeerSite,
                                normalizedCode = normalizedCode,
                                candidates = candidateSlugs,
                                preferredDetailPath = detailPath
                            )
                            upgraded.detail?.video?.let { return@singleFlight it }
                        }
                    }
                    null
                } else {
                    // 回退路径（未注入协调器）：逐候选主页面单抓 + 搜索兜底，每次请求均经 pace
                    val peerConfig = siteRegistry.siteConfig(cleanPeerSite)
                    val localePrefix = peerConfig.localePath.trim('/').let { if (it.isBlank()) "" else "/$it" }
                    var detailVideo: Video? = null
                    for (slug in candidateSlugs.take(2)) {
                        val detailPath = if (cleanPeerSite == LTXJAV_SITE_ID) {
                            "/video/$slug"
                        } else {
                            "$localePrefix/${peerConfig.videoPathSegment}/$slug"
                        }
                        val ref = Video(
                            id = slug,
                            title = normalizedCode,
                            category = "",
                            code = normalizedCode,
                            detailPath = detailPath,
                            siteId = cleanPeerSite
                        )
                        val fetched = try {
                            rateLimiter.pace { peerSite.fetchVideoDetailMainOnly(ref).video }
                        } catch (e: HttpStatusException) {
                            if (e.code == 404 || e.code == 410) null else throw e
                        }
                        if (fetched != null) {
                            detailVideo = fetched
                            break
                        }
                    }
                    if (detailVideo == null) {
                        val searchPage = runCatchingCancellable {
                            rateLimiter.pace { peerSite.search(normalizedCode, 1) }
                        }.getOrNull()
                        val matchedHit = searchPage?.videos?.firstOrNull { cand ->
                            VideoCodeNormalizer.normalizeCode(cand.code.ifBlank { cand.id }) == normalizedCode
                        } ?: searchPage?.videos?.firstOrNull()
                        if (matchedHit != null) {
                            detailVideo = runCatchingCancellable {
                                rateLimiter.pace { peerSite.fetchVideoDetailMainOnly(matchedHit).video }
                            }.getOrNull() ?: matchedHit
                        }
                    }
                    detailVideo
                }
            }
        }.getOrNull()

        return extractChips(resolvedVideo)
    }

    companion object {
        const val NEGATIVE_CACHE_TTL_MS = 12L * 60L * 60L * 1000L

        /** 头像负缓存条目上限，超过后清理已过期项 */
        const val MISSING_AVATAR_CACHE_MAX = 512

        /** 单次演员跨站关联的网络请求总预算（含搜索与候选详情） */
        const val ACTRESS_PROBE_REQUEST_BUDGET = 12
        const val POSITIVE_CACHE_TTL_MS = 30L * 24L * 60L * 60L * 1000L
        private val COMPACT_VIDEO_CODE_REGEX = Regex("""^([A-Za-z]{2,10})(\d{2,7})$""")
        private val VIDEO_CODE_QUERY_REGEX = Regex(
            """^(?:[A-Za-z0-9]+[-_ ])+[A-Za-z0-9]+$|^[A-Za-z]{2,10}\d{2,7}(?:-[A-Za-z]+)?$|^\d{4,8}[-_]\d{2,6}$"""
        )
    }
}
