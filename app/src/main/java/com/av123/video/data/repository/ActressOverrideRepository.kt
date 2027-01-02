package com.av123.video.data.repository

import com.av123.video.data.crosssite.CrossSiteActressMatch
import com.av123.video.data.crosssite.CrossSiteActressResolver
import com.av123.video.data.db.ActressOverrideDao
import com.av123.video.data.db.ActressOverrideEntity
import com.av123.video.data.db.AppJson
import com.av123.video.data.db.DbTransactionRunner
import com.av123.video.data.db.FollowedActressDao
import com.av123.video.data.model.ActressProfile
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.isUsableAvatarUrl
import com.av123.video.data.runCatchingCancellable
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.extractActressSlugFromPath
import com.av123.video.data.source.extractEnglishActressKeys
import com.av123.video.data.source.extractJapaneseActressKeys
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.isDefaultClusterSite
import com.av123.video.data.source.isLtxActressAvatarUrl
import com.av123.video.data.source.normalizeActressMatchKey
import com.av123.video.data.source.normalizeEnglishActressKey
import com.av123.video.data.source.normalizeJapaneseKana
import com.av123.video.data.tpdb.TpdbPerformerCandidate
import com.av123.video.data.tpdb.TpdbProfileMapper
import com.av123.video.data.tpdb.normalizeWesternCreatorKey
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import java.net.URI
import java.time.LocalDate

private val ALIASES_LIST_SERIALIZER = ListSerializer(String.serializer())
private val BIRTHDAY_TOKEN_REGEX = Regex("""\b\d{4}-\d{2}-\d{2}\b""")
private val AGE_TOKEN_REGEX = Regex("""\d+\s*[岁歳]|^(?:age|年龄)\s*:""", RegexOption.IGNORE_CASE)
private val HEIGHT_TOKEN_REGEX = Regex("""\d+\s*cm\b|^(?:height|身高)\s*:""", RegexOption.IGNORE_CASE)
private val MEAS_TOKEN_REGEX = Regex("""\d{2,3}\s*[-/]\s*\d{2,3}\s*[-/]\s*\d{2,3}|^(?:measurements|三围|bwh)\s*:""", RegexOption.IGNORE_CASE)
private val CUP_TOKEN_REGEX = Regex("""罩杯|\bcup\b|^(?:cup|罩杯)\s*:""", RegexOption.IGNORE_CASE)

/** 校验用户输入的自定义头像链接是否为合法的 HTTP/HTTPS URL */
internal fun isValidCustomAvatarUrl(raw: String): Boolean {
    val trimmed = raw.trim()
    if (trimmed.isBlank() || trimmed.any { it.isWhitespace() }) return false
    if (!trimmed.startsWith("http://", ignoreCase = true) &&
        !trimmed.startsWith("https://", ignoreCase = true)
    ) {
        return false
    }
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
    return !uri.host.isNullOrBlank()
}

/** 校验持久化保存的自定义头像地址（远程 HTTP/HTTPS URL 或本地裁剪 `file://` URI）。 */
internal fun isValidStoredCustomAvatarUrl(raw: String): Boolean =
    isValidCustomAvatarUrl(raw) || ActressAvatarStore.isLocalFileAvatarUrl(raw)

internal fun encodeTpdbAliases(aliases: List<String>): String {
    val cleaned = aliases.map { it.trim() }.filter { it.isNotBlank() }.distinct()
    return if (cleaned.isEmpty()) "" else AppJson.encodeToString(ALIASES_LIST_SERIALIZER, cleaned)
}

internal fun decodeTpdbAliases(rawJson: String): List<String> {
    if (rawJson.isBlank()) return emptyList()
    return runCatching { AppJson.decodeFromString(ALIASES_LIST_SERIALIZER, rawJson) }
        .getOrDefault(emptyList())
}

internal fun ActressOverrideEntity.hasTpdbData(): Boolean =
    tpdbPerformerId.isNotBlank() ||
        tpdbName.isNotBlank() ||
        tpdbJapaneseName.isNotBlank() ||
        tpdbAvatarUrl.isNotBlank() ||
        tpdbAge.isNotBlank() ||
        tpdbBirthday.isNotBlank() ||
        tpdbHeight.isNotBlank() ||
        tpdbMeasurements.isNotBlank() ||
        tpdbCup.isNotBlank() ||
        tpdbDebut.isNotBlank() ||
        tpdbCareerEndYear.isNotBlank() ||
        tpdbRating.isNotBlank() ||
        tpdbBirthplace.isNotBlank() ||
        tpdbBirthplaceCode.isNotBlank() ||
        tpdbNationality.isNotBlank() ||
        tpdbAstrology.isNotBlank() ||
        tpdbHairColour.isNotBlank() ||
        tpdbEyeColour.isNotBlank() ||
        tpdbWeight.isNotBlank() ||
        tpdbTattoos.isNotBlank() ||
        tpdbPiercings.isNotBlank() ||
        tpdbGender.isNotBlank() ||
        tpdbAliasesJson.isNotBlank() ||
        tpdbBio.isNotBlank()

internal fun ActressOverrideEntity.isEmptyOverride(): Boolean =
    customAvatarUrl.isBlank() && customJapaneseName.isBlank() && !hasTpdbData()

/**
 * 按统一优先级解析创作者最终展示头像：
 * - 默认集群（123av / LTX）：手动自定义头像（URL 或本地裁剪文件） > TPDB 头像（强制或原站缺失/LTX） > 原站头像（123av > LTX）；
 * - 独立/WESTERN 站点（如 Guru，[preferTpdbOverBase] = true）：手动自定义头像 > TPDB 头像 > 原站头像，
 *   确保视频详情页、演员页与关注页默认完全一致。
 */
fun resolveOverrideAvatarUrl(
    baseAvatarUrl: String,
    override: ActressOverrideEntity?,
    ltxBaseUrl: String = "",
    preferTpdbOverBase: Boolean = false
): String {
    if (override == null || override.isEmptyOverride()) return baseAvatarUrl
    val customAvatar = override.customAvatarUrl.trim().takeIf { isValidStoredCustomAvatarUrl(it) }.orEmpty()
    val tpdbAvatar = override.tpdbAvatarUrl.trim().takeIf { isUsableAvatarUrl(it) }.orEmpty()
    return when {
        customAvatar.isNotBlank() -> customAvatar
        tpdbAvatar.isNotBlank() && (
            preferTpdbOverBase ||
                override.forceUseTpdbAvatar ||
                !isUsableAvatarUrl(baseAvatarUrl) ||
                isLtxActressAvatarUrl(baseAvatarUrl, ltxBaseUrl)
            ) -> tpdbAvatar
        else -> baseAvatarUrl
    }
}

/**
 * 纯函数合并器：将本地 [ActressOverrideEntity]（自定义头像 + TPDB 补全）按优先级融入原站 [ActressProfile]。
 * 严格遵循「仅补非空缺失，空值不占位」。
 */
fun mergeActressProfileWithOverride(
    profile: ActressProfile,
    override: ActressOverrideEntity?,
    ltxBaseUrl: String = "",
    today: LocalDate = LocalDate.now()
): ActressProfile {
    if (override == null || override.isEmptyOverride()) return profile

    val customAvatar = override.customAvatarUrl.trim().takeIf { isValidStoredCustomAvatarUrl(it) }.orEmpty()
    val hasCustomAvatar = customAvatar.isNotBlank()
    val hasTpdb = override.hasTpdbData()
    val resolvedAvatar = resolveOverrideAvatarUrl(
        baseAvatarUrl = profile.avatarUrl,
        override = override,
        ltxBaseUrl = ltxBaseUrl,
        preferTpdbOverBase = profile.siteId.isNotBlank() && !isDefaultClusterSite(profile.siteId)
    )

    val resolvedJapaneseName = override.customJapaneseName.trim()
        .takeIf { it.isNotBlank() && hasJapaneseScript(it) }
        ?.let(::normalizeJapaneseKana)
        .orEmpty()
        .ifBlank {
            profile.japaneseName.ifBlank {
                override.tpdbJapaneseName.trim()
                    .takeIf { it.isNotBlank() && hasJapaneseScript(it) }
                    ?.let(::normalizeJapaneseKana)
                    .orEmpty()
            }
        }
    val hasCustomJapaneseName = override.customJapaneseName.trim().let {
        it.isNotBlank() && hasJapaneseScript(it)
    }

    val existingMetaTokens = profile.meta.split('·', '・', '•')
        .map { it.trim() }
        .filter { it.isNotBlank() }
    val hasBirthday = existingMetaTokens.any { BIRTHDAY_TOKEN_REGEX.containsMatchIn(it) }
    val hasAge = existingMetaTokens.any { AGE_TOKEN_REGEX.containsMatchIn(it) }
    val hasHeight = existingMetaTokens.any { HEIGHT_TOKEN_REGEX.containsMatchIn(it) }
    val hasMeasurements = existingMetaTokens.any { MEAS_TOKEN_REGEX.containsMatchIn(it) }
    val hasCup = existingMetaTokens.any { CUP_TOKEN_REGEX.containsMatchIn(it) }

    val normalizedBirthday = TpdbProfileMapper.normalizeBirthdayDate(override.tpdbBirthday)
    val computedAge = if (normalizedBirthday.isNotBlank()) {
        TpdbProfileMapper.calculateAgeFromBirthday(normalizedBirthday, today)
    } else {
        ""
    }
    val extraMetaTokens = buildList {
        if (!hasBirthday && normalizedBirthday.isNotBlank()) add(normalizedBirthday)
        val resolvedAge = computedAge.ifBlank { override.tpdbAge.trim() }
        if (!hasAge && resolvedAge.isNotBlank()) add(resolvedAge)
        if (!hasHeight && override.tpdbHeight.isNotBlank()) add(override.tpdbHeight.trim())
        if (!hasMeasurements && override.tpdbMeasurements.isNotBlank()) add(override.tpdbMeasurements.trim())
        if (!hasCup && override.tpdbCup.isNotBlank()) add(override.tpdbCup.trim())
    }
    val resolvedMeta = (existingMetaTokens + extraMetaTokens).joinToString(" · ")
    val resolvedDebut = profile.debut.ifBlank { override.tpdbDebut.trim() }

    val primaryNormKeys = buildSet {
        profile.name.trim().takeIf { it.isNotBlank() }?.let {
            add(it.lowercase())
            add(normalizeActressMatchKey(it))
        }
        resolvedJapaneseName.takeIf { it.isNotBlank() }?.let {
            add(it.lowercase())
            add(normalizeActressMatchKey(it))
        }
    }
    val resolvedAliases = buildList {
        val seen = LinkedHashSet<String>()
        decodeTpdbAliases(override.tpdbAliasesJson).forEach { rawAlias ->
            val trimmed = rawAlias.trim()
            if (trimmed.isBlank()) return@forEach
            val lower = trimmed.lowercase()
            val norm = normalizeActressMatchKey(trimmed)
            if (lower in primaryNormKeys || (norm.isNotBlank() && norm in primaryNormKeys)) {
                return@forEach
            }
            if (seen.add(norm.ifBlank { lower })) {
                add(trimmed)
            }
        }
    }
    val resolvedBio = override.tpdbBio.trim()

    return profile.copy(
        avatarUrl = resolvedAvatar,
        japaneseName = resolvedJapaneseName,
        meta = resolvedMeta,
        debut = resolvedDebut,
        careerEndYear = profile.careerEndYear.ifBlank { override.tpdbCareerEndYear.trim() },
        rating = profile.rating.ifBlank { override.tpdbRating.trim() },
        birthplace = profile.birthplace.ifBlank { override.tpdbBirthplace.trim() },
        birthplaceCode = profile.birthplaceCode.ifBlank { override.tpdbBirthplaceCode.trim() },
        nationality = profile.nationality.ifBlank { override.tpdbNationality.trim() },
        astrology = profile.astrology.ifBlank { override.tpdbAstrology.trim() },
        hairColour = profile.hairColour.ifBlank { override.tpdbHairColour.trim() },
        eyeColour = profile.eyeColour.ifBlank { override.tpdbEyeColour.trim() },
        weight = profile.weight.ifBlank { override.tpdbWeight.trim() },
        tattoos = profile.tattoos.ifBlank {
            com.av123.video.data.tpdb.TpdbProfileMapper.sanitizeBodyModText(override.tpdbTattoos)
        },
        piercings = profile.piercings.ifBlank {
            com.av123.video.data.tpdb.TpdbProfileMapper.sanitizeBodyModText(override.tpdbPiercings)
        },
        aliases = resolvedAliases,
        bio = resolvedBio,
        hasCustomAvatar = hasCustomAvatar,
        hasTpdbEnrichment = hasTpdb,
        hasCustomJapaneseName = hasCustomJapaneseName
    )
}

/**
 * 创作者本地覆盖仓库：
 * - 统一管理自定义头像链接与 TPDB 资料补全（Room 持久化、跨站共用、回填缺失路径）；
 * - 同步更新 `followed_actresses` 表中的头像、日文名、属性摘要与跨站路径；
 * - 在手动跨站绑定完成时合并两端的 override 记录为一条。
 */
class ActressOverrideRepository(
    private val overrideDao: ActressOverrideDao,
    private val followedActressDao: FollowedActressDao,
    private val crossSiteActressResolver: CrossSiteActressResolver? = null,
    private val ltxBaseUrlProvider: () -> String = { "" },
    private val onEvictReplacedAvatar: (String) -> Unit = {},
    private val onDeleteLocalAvatar: (String) -> Unit = {},
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val transactionRunner: DbTransactionRunner = DbTransactionRunner.Direct
) {

    suspend fun findOverride(
        siteId: String,
        sitePath: String,
        name: String = "",
        japaneseName: String = ""
    ): ActressOverrideEntity? {
        val cleanPath = sitePath.substringBefore('?').trim()
        val resolvedSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val isolatedSite = !isDefaultClusterSite(resolvedSite)

        if (isolatedSite) {
            if (cleanPath.isNotBlank()) {
                runCatchingCancellable { overrideDao.getByKey("path:$cleanPath") }
                    .getOrNull()
                    ?.let { return it }
            }
            val westernKey = normalizeWesternCreatorKey(name)
            if (westernKey.isNotBlank()) {
                runCatchingCancellable { overrideDao.getByKey("$resolvedSite:$westernKey") }
                    .getOrNull()
                    ?.let { return it }
                runCatchingCancellable { overrideDao.findByEnglishKey(westernKey) }
                    .getOrNull()
                    ?.let { return it }
            }
            return null
        }

        if (cleanPath.isNotBlank()) {
            runCatchingCancellable { overrideDao.findBySitePath(cleanPath) }
                .getOrNull()
                ?.let { return it }

            val slug = extractActressSlugFromPath(cleanPath)
            if (!slug.isNullOrBlank() && resolvedSite == DEFAULT_SITE_ID &&
                !cleanPath.startsWith("/idol/", ignoreCase = true) &&
                !cleanPath.startsWith("/ja/idol/", ignoreCase = true)
            ) {
                for (alt in listOf("/cn/actresses/$slug", "/ja/actresses/$slug", "/en/actresses/$slug", "/tw/actresses/$slug")) {
                    if (alt == cleanPath) continue
                    runCatchingCancellable { overrideDao.findBySitePath(alt) }
                        .getOrNull()
                        ?.let { found ->
                            return backfillPathIfNeeded(found, resolvedSite, cleanPath, name, japaneseName)
                        }
                }
            }
        }

        val mapping = crossSiteActressResolver?.findCachedMapping(
            sitePath = cleanPath,
            japaneseName = japaneseName,
            name = name
        )
        if (mapping != null) {
            val mappedHit = listOf(mapping.site123avPath, mapping.siteLtxPath)
                .filter { it.isNotBlank() }
                .firstNotNullOfOrNull { p ->
                    runCatchingCancellable { overrideDao.findBySitePath(p) }.getOrNull()
                }
            if (mappedHit != null) {
                return backfillPathIfNeeded(
                    entity = mappedHit,
                    siteId = resolvedSite,
                    cleanPath = cleanPath,
                    name = name,
                    japaneseName = japaneseName,
                    peer123Path = mapping.site123avPath,
                    peerLtxPath = mapping.siteLtxPath
                )
            }
        }

        val jaKeys = buildSet {
            addAll(extractJapaneseActressKeys(japaneseName))
            addAll(extractJapaneseActressKeys(name))
        }
        for (jaKey in jaKeys) {
            runCatchingCancellable { overrideDao.findByJapaneseName(jaKey) }
                .getOrNull()
                ?.let { found ->
                    return backfillPathIfNeeded(
                        entity = found,
                        siteId = resolvedSite,
                        cleanPath = cleanPath,
                        name = name,
                        japaneseName = japaneseName,
                        peer123Path = mapping?.site123avPath.orEmpty(),
                        peerLtxPath = mapping?.siteLtxPath.orEmpty()
                    )
                }
        }

        val enKeys = buildSet {
            addAll(extractEnglishActressKeys(name))
            addAll(extractEnglishActressKeys(japaneseName))
        }.filter { it.count { ch -> ch == ' ' } + 1 >= 2 }
        for (enKey in enKeys) {
            val byEn = runCatchingCancellable { overrideDao.findByEnglishKey(enKey) }.getOrNull() ?: continue
            if (jaKeys.isNotEmpty() && byEn.normalizedJapaneseName.isNotBlank() &&
                byEn.normalizedJapaneseName !in jaKeys
            ) {
                continue
            }
            return backfillPathIfNeeded(
                entity = byEn,
                siteId = resolvedSite,
                cleanPath = cleanPath,
                name = name,
                japaneseName = japaneseName,
                peer123Path = mapping?.site123avPath.orEmpty(),
                peerLtxPath = mapping?.siteLtxPath.orEmpty()
            )
        }

        return null
    }

    suspend fun applyOverride(
        siteId: String,
        sitePath: String,
        baseProfile: ActressProfile
    ): ActressProfile {
        val override = findOverride(
            siteId = siteId,
            sitePath = sitePath,
            name = baseProfile.name,
            japaneseName = baseProfile.japaneseName
        ) ?: return baseProfile
        return mergeActressProfileWithOverride(baseProfile, override, ltxBaseUrlProvider())
    }

    /** 按统一优先级解析某位创作者当前应展示的最高优头像（无覆盖返回空串或原头像） */
    suspend fun resolvePreferredAvatar(
        siteId: String,
        sitePath: String,
        name: String = "",
        japaneseName: String = "",
        baseAvatarUrl: String = ""
    ): String {
        val override = findOverride(
            siteId = siteId,
            sitePath = sitePath,
            name = name,
            japaneseName = japaneseName
        ) ?: return baseAvatarUrl
        return resolveOverrideAvatarUrl(
            baseAvatarUrl = baseAvatarUrl,
            override = override,
            ltxBaseUrl = ltxBaseUrlProvider(),
            preferTpdbOverBase = siteId.isNotBlank() && !isDefaultClusterSite(siteId)
        )
    }

    suspend fun saveCustomAvatar(
        siteId: String,
        sitePath: String,
        baseProfile: ActressProfile,
        peerMatch: CrossSiteActressMatch?,
        avatarUrl: String
    ): ActressProfile {
        val cleanUrl = avatarUrl.trim()
        require(isValidStoredCustomAvatarUrl(cleanUrl)) { "请输入有效的图片链接或本地裁剪文件" }

        val now = clockMs()
        val pendingEvictions = mutableListOf<String>()
        val pendingLocalDeletes = mutableListOf<String>()
        var resultProfile = baseProfile
        transactionRunner.run {
            val existing = findOverride(siteId, sitePath, baseProfile.name, baseProfile.japaneseName)
            val previousCustom = existing?.customAvatarUrl?.trim().orEmpty()
            val merged = buildBaseEntity(
                existing = existing,
                siteId = siteId,
                sitePath = sitePath,
                name = baseProfile.name,
                japaneseName = baseProfile.japaneseName,
                peerMatch = peerMatch,
                now = now
            ).copy(
                customAvatarUrl = cleanUrl,
                updatedAt = now
            )
            overrideDao.upsert(merged)
            if (previousCustom.isNotBlank() && previousCustom != cleanUrl) {
                pendingEvictions += previousCustom
                pendingLocalDeletes += previousCustom
            }
            collectEvictionIfReplaced(baseProfile.avatarUrl, cleanUrl, pendingEvictions)
            peerMatch?.avatarUrl?.takeIf { it.isNotBlank() }?.let { peerUrl ->
                collectEvictionIfReplaced(peerUrl, cleanUrl, pendingEvictions)
            }
            resultProfile = mergeActressProfileWithOverride(baseProfile, merged, ltxBaseUrlProvider())
            syncFollowedActressIfPresentInternal(
                siteId = siteId,
                sitePath = sitePath,
                profile = resultProfile,
                peerMatch = peerMatch,
                pendingEvictions = pendingEvictions
            )
        }
        pendingEvictions.forEach(onEvictReplacedAvatar)
        pendingLocalDeletes.forEach(onDeleteLocalAvatar)
        return resultProfile
    }

    suspend fun clearCustomAvatar(
        siteId: String,
        sitePath: String,
        baseProfile: ActressProfile,
        peerMatch: CrossSiteActressMatch?
    ): ActressProfile {
        val now = clockMs()
        val pendingEvictions = mutableListOf<String>()
        val pendingLocalDeletes = mutableListOf<String>()
        var resultProfile = baseProfile
        transactionRunner.run {
            val existing = findOverride(siteId, sitePath, baseProfile.name, baseProfile.japaneseName)
            if (existing != null) {
                val previousCustom = existing.customAvatarUrl.trim()
                val updated = existing.copy(customAvatarUrl = "", updatedAt = now)
                if (updated.isEmptyOverride()) {
                    overrideDao.deleteByKey(existing.overrideKey)
                } else {
                    overrideDao.upsert(updated)
                }
                if (previousCustom.isNotBlank()) {
                    pendingEvictions += previousCustom
                    pendingLocalDeletes += previousCustom
                }
                resultProfile = mergeActressProfileWithOverride(
                    baseProfile,
                    updated.takeUnless { it.isEmptyOverride() },
                    ltxBaseUrlProvider()
                )
                syncFollowedActressIfPresentInternal(
                    siteId = siteId,
                    sitePath = sitePath,
                    profile = resultProfile,
                    peerMatch = peerMatch,
                    pendingEvictions = pendingEvictions
                )
            }
        }
        pendingEvictions.forEach(onEvictReplacedAvatar)
        pendingLocalDeletes.forEach(onDeleteLocalAvatar)
        return resultProfile
    }

    suspend fun saveManualJapaneseName(
        siteId: String,
        sitePath: String,
        baseProfile: ActressProfile,
        peerMatch: CrossSiteActressMatch?,
        japaneseName: String
    ): ActressProfile {
        val cleanJa = normalizeJapaneseKana(japaneseName.trim())
        require(cleanJa.isNotBlank() && hasJapaneseScript(cleanJa)) { "请输入包含日文字符的名称" }
        val jaKey = extractJapaneseActressKeys(cleanJa).firstOrNull().orEmpty()
        val now = clockMs()
        val pendingEvictions = mutableListOf<String>()
        var resultProfile = baseProfile
        transactionRunner.run {
            val existing = findOverride(siteId, sitePath, baseProfile.name, baseProfile.japaneseName)
            val merged = buildBaseEntity(
                existing = existing,
                siteId = siteId,
                sitePath = sitePath,
                name = baseProfile.name,
                japaneseName = cleanJa,
                peerMatch = peerMatch,
                now = now
            ).copy(
                customJapaneseName = cleanJa,
                normalizedJapaneseName = jaKey.ifBlank { existing?.normalizedJapaneseName.orEmpty() },
                updatedAt = now
            )
            overrideDao.upsert(merged)
            runCatchingCancellable {
                crossSiteActressResolver?.upsertMappingJapaneseName(
                    siteId = siteId,
                    sitePath = sitePath,
                    name = baseProfile.name,
                    japaneseName = cleanJa,
                    peerSiteId = peerMatch?.siteId.orEmpty(),
                    peerPath = peerMatch?.path.orEmpty()
                )
            }
            resultProfile = mergeActressProfileWithOverride(baseProfile, merged, ltxBaseUrlProvider())
            syncFollowedActressIfPresentInternal(
                siteId = siteId,
                sitePath = sitePath,
                profile = resultProfile,
                peerMatch = peerMatch,
                pendingEvictions = pendingEvictions
            )
        }
        pendingEvictions.forEach(onEvictReplacedAvatar)
        return resultProfile
    }

    suspend fun clearManualJapaneseName(
        siteId: String,
        sitePath: String,
        baseProfile: ActressProfile,
        peerMatch: CrossSiteActressMatch?
    ): ActressProfile {
        val now = clockMs()
        val pendingEvictions = mutableListOf<String>()
        var resultProfile = baseProfile
        transactionRunner.run {
            val existing = findOverride(siteId, sitePath, baseProfile.name, baseProfile.japaneseName)
            if (existing != null) {
                val updated = existing.copy(customJapaneseName = "", updatedAt = now)
                if (updated.isEmptyOverride()) {
                    overrideDao.deleteByKey(existing.overrideKey)
                } else {
                    overrideDao.upsert(updated)
                }
                resultProfile = mergeActressProfileWithOverride(
                    baseProfile,
                    updated.takeUnless { it.isEmptyOverride() },
                    ltxBaseUrlProvider()
                )
                syncFollowedActressIfPresentInternal(
                    siteId = siteId,
                    sitePath = sitePath,
                    profile = resultProfile,
                    peerMatch = peerMatch,
                    pendingEvictions = pendingEvictions
                )
            }
        }
        pendingEvictions.forEach(onEvictReplacedAvatar)
        return resultProfile
    }

    suspend fun applyTpdbCandidate(
        siteId: String,
        sitePath: String,
        baseProfile: ActressProfile,
        peerMatch: CrossSiteActressMatch?,
        candidate: TpdbPerformerCandidate,
        forceUseTpdbAvatar: Boolean
    ): ActressProfile {
        val now = clockMs()
        val pendingEvictions = mutableListOf<String>()
        var resultProfile = baseProfile
        transactionRunner.run {
            val existing = findOverride(siteId, sitePath, baseProfile.name, baseProfile.japaneseName)
            val base = buildBaseEntity(
                existing = existing,
                siteId = siteId,
                sitePath = sitePath,
                name = baseProfile.name,
                japaneseName = baseProfile.japaneseName,
                peerMatch = peerMatch,
                now = now
            )
            val resolvedJaKey = base.normalizedJapaneseName.ifBlank {
                extractJapaneseActressKeys(candidate.japaneseName).firstOrNull().orEmpty()
            }
            val merged = base.copy(
                normalizedJapaneseName = resolvedJaKey,
                tpdbPerformerId = candidate.id,
                tpdbName = candidate.name,
                tpdbJapaneseName = candidate.japaneseName,
                tpdbAvatarUrl = candidate.avatarUrl,
                forceUseTpdbAvatar = forceUseTpdbAvatar,
                tpdbAge = candidate.age,
                tpdbBirthday = candidate.birthday,
                tpdbHeight = candidate.height,
                tpdbMeasurements = candidate.measurements,
                tpdbCup = candidate.cup,
                tpdbDebut = candidate.debut,
                tpdbCareerEndYear = candidate.careerEndYear,
                tpdbRating = candidate.rating,
                tpdbBirthplace = candidate.birthplace,
                tpdbBirthplaceCode = candidate.birthplaceCode,
                tpdbNationality = candidate.nationality,
                tpdbAstrology = candidate.astrology,
                tpdbHairColour = candidate.hairColour,
                tpdbEyeColour = candidate.eyeColour,
                tpdbWeight = candidate.weight,
                tpdbTattoos = candidate.tattoos,
                tpdbPiercings = candidate.piercings,
                tpdbGender = candidate.gender,
                tpdbAliasesJson = encodeTpdbAliases(candidate.aliases),
                tpdbBio = candidate.bio,
                updatedAt = now
            )
            overrideDao.upsert(merged)
            resultProfile = mergeActressProfileWithOverride(baseProfile, merged, ltxBaseUrlProvider())
            if (resultProfile.avatarUrl.isNotBlank() && resultProfile.avatarUrl != baseProfile.avatarUrl) {
                collectEvictionIfReplaced(baseProfile.avatarUrl, resultProfile.avatarUrl, pendingEvictions)
            }
            syncFollowedActressIfPresentInternal(
                siteId = siteId,
                sitePath = sitePath,
                profile = resultProfile,
                peerMatch = peerMatch,
                pendingEvictions = pendingEvictions
            )
        }
        pendingEvictions.forEach(onEvictReplacedAvatar)
        return resultProfile
    }

    suspend fun clearTpdbEnrichment(
        siteId: String,
        sitePath: String,
        baseProfile: ActressProfile,
        peerMatch: CrossSiteActressMatch?
    ): ActressProfile {
        val now = clockMs()
        val pendingEvictions = mutableListOf<String>()
        var resultProfile = baseProfile
        transactionRunner.run {
            val existing = findOverride(siteId, sitePath, baseProfile.name, baseProfile.japaneseName)
            if (existing != null) {
                val updated = existing.copy(
                    tpdbPerformerId = "",
                    tpdbName = "",
                    tpdbJapaneseName = "",
                    tpdbAvatarUrl = "",
                    forceUseTpdbAvatar = false,
                    tpdbAge = "",
                    tpdbBirthday = "",
                    tpdbHeight = "",
                    tpdbMeasurements = "",
                    tpdbCup = "",
                    tpdbDebut = "",
                    tpdbCareerEndYear = "",
                    tpdbRating = "",
                    tpdbBirthplace = "",
                    tpdbBirthplaceCode = "",
                    tpdbNationality = "",
                    tpdbAstrology = "",
                    tpdbHairColour = "",
                    tpdbEyeColour = "",
                    tpdbWeight = "",
                    tpdbTattoos = "",
                    tpdbPiercings = "",
                    tpdbGender = "",
                    tpdbAliasesJson = "",
                    tpdbBio = "",
                    updatedAt = now
                )
                if (updated.isEmptyOverride()) {
                    overrideDao.deleteByKey(existing.overrideKey)
                } else {
                    overrideDao.upsert(updated)
                }
                resultProfile = mergeActressProfileWithOverride(
                    baseProfile,
                    updated.takeUnless { it.isEmptyOverride() },
                    ltxBaseUrlProvider()
                )
                syncFollowedActressIfPresentInternal(
                    siteId = siteId,
                    sitePath = sitePath,
                    profile = resultProfile,
                    peerMatch = peerMatch,
                    pendingEvictions = pendingEvictions
                )
            }
        }
        pendingEvictions.forEach(onEvictReplacedAvatar)
        return resultProfile
    }

    /**
     * 手动跨站绑定完成时调用：把两端各自可能存在的 override 记录合并为同一条并补齐双方路径。
     */
    suspend fun mergeOverridesForBinding(
        path123av: String,
        pathLtx: String,
        name: String = "",
        japaneseName: String = ""
    ): ActressOverrideEntity? = mergeOverridesForPathsInternal(
        paths123av = listOf(path123av),
        pathsLtx = listOf(pathLtx),
        name = name,
        japaneseName = japaneseName,
        preferPaths = false
    )

    /**
     * 同人同站多路径合并时调用：涉及的全部旧 override 记录合并为同一条，并补齐存活路径（首选路径优先）。
     */
    suspend fun mergeOverridesForPaths(
        paths123av: List<String>,
        pathsLtx: List<String>,
        name: String = "",
        japaneseName: String = ""
    ): ActressOverrideEntity? = mergeOverridesForPathsInternal(
        paths123av = paths123av,
        pathsLtx = pathsLtx,
        name = name,
        japaneseName = japaneseName,
        preferPaths = true
    )

    private suspend fun mergeOverridesForPathsInternal(
        paths123av: List<String>,
        pathsLtx: List<String>,
        name: String,
        japaneseName: String,
        preferPaths: Boolean
    ): ActressOverrideEntity? {
        val clean123List = normalizeActressSitePathList(paths123av)
        val cleanLtxList = normalizeActressSitePathList(pathsLtx)
        val preferred123 = clean123List.firstOrNull().orEmpty()
        val preferredLtx = cleanLtxList.firstOrNull().orEmpty()
        val now = clockMs()

        var result: ActressOverrideEntity? = null
        transactionRunner.run {
            val candidates = buildList {
                clean123List.forEach { addAll(overrideDao.findAllBySitePath(it)) }
                cleanLtxList.forEach { addAll(overrideDao.findAllBySitePath(it)) }
                if (preferred123.isNotBlank()) findOverride(DEFAULT_SITE_ID, preferred123, name, japaneseName)?.let(::add)
                if (preferredLtx.isNotBlank()) findOverride(LTXJAV_SITE_ID, preferredLtx, name, japaneseName)?.let(::add)
            }.distinctBy { it.overrideKey }

            if (candidates.isEmpty()) {
                result = null
            } else if (candidates.size == 1) {
                val single = candidates.single()
                val updated = single.copy(
                    site123avPath = if (preferPaths && preferred123.isNotBlank()) preferred123
                    else single.site123avPath.ifBlank { preferred123 },
                    siteLtxPath = if (preferPaths && preferredLtx.isNotBlank()) preferredLtx
                    else single.siteLtxPath.ifBlank { preferredLtx },
                    updatedAt = now
                )
                if (updated != single) overrideDao.upsert(updated)
                result = updated
            } else {
                val sorted = candidates.sortedByDescending { it.updatedAt }
                val primary = sorted.first()
                var merged = primary.copy(
                    site123avPath = preferred123.ifBlank { sorted.firstNotNullOfOrNull { it.site123avPath.ifBlank { null } }.orEmpty() },
                    siteLtxPath = preferredLtx.ifBlank { sorted.firstNotNullOfOrNull { it.siteLtxPath.ifBlank { null } }.orEmpty() },
                    normalizedJapaneseName = sorted.firstNotNullOfOrNull { it.normalizedJapaneseName.ifBlank { null } }.orEmpty(),
                    normalizedEnglishKey = sorted.firstNotNullOfOrNull { it.normalizedEnglishKey.ifBlank { null } }.orEmpty(),
                    customAvatarUrl = sorted.firstNotNullOfOrNull { it.customAvatarUrl.ifBlank { null } }.orEmpty(),
                    customJapaneseName = sorted.firstNotNullOfOrNull { it.customJapaneseName.ifBlank { null } }.orEmpty(),
                    updatedAt = now
                )
                val tpdbDonor = sorted.firstOrNull { it.hasTpdbData() }
                if (tpdbDonor != null) {
                    merged = merged.copy(
                        tpdbPerformerId = tpdbDonor.tpdbPerformerId,
                        tpdbName = tpdbDonor.tpdbName,
                        tpdbJapaneseName = tpdbDonor.tpdbJapaneseName,
                        tpdbAvatarUrl = tpdbDonor.tpdbAvatarUrl,
                        forceUseTpdbAvatar = tpdbDonor.forceUseTpdbAvatar,
                        tpdbAge = tpdbDonor.tpdbAge,
                        tpdbBirthday = tpdbDonor.tpdbBirthday,
                        tpdbHeight = tpdbDonor.tpdbHeight,
                        tpdbMeasurements = tpdbDonor.tpdbMeasurements,
                        tpdbCup = tpdbDonor.tpdbCup,
                        tpdbDebut = tpdbDonor.tpdbDebut,
                        tpdbCareerEndYear = tpdbDonor.tpdbCareerEndYear,
                        tpdbRating = tpdbDonor.tpdbRating,
                        tpdbBirthplace = tpdbDonor.tpdbBirthplace,
                        tpdbBirthplaceCode = tpdbDonor.tpdbBirthplaceCode,
                        tpdbNationality = tpdbDonor.tpdbNationality,
                        tpdbAstrology = tpdbDonor.tpdbAstrology,
                        tpdbHairColour = tpdbDonor.tpdbHairColour,
                        tpdbEyeColour = tpdbDonor.tpdbEyeColour,
                        tpdbWeight = tpdbDonor.tpdbWeight,
                        tpdbTattoos = tpdbDonor.tpdbTattoos,
                        tpdbPiercings = tpdbDonor.tpdbPiercings,
                        tpdbGender = tpdbDonor.tpdbGender,
                        tpdbAliasesJson = tpdbDonor.tpdbAliasesJson,
                        tpdbBio = tpdbDonor.tpdbBio
                    )
                }
                overrideDao.upsert(merged)
                sorted.drop(1).forEach { dup -> overrideDao.deleteByKey(dup.overrideKey) }
                result = merged
            }
        }
        return result
    }

    suspend fun syncFollowedActressIfPresent(
        siteId: String,
        sitePath: String,
        profile: ActressProfile,
        peerMatch: CrossSiteActressMatch?
    ) {
        val pendingEvictions = mutableListOf<String>()
        transactionRunner.run {
            syncFollowedActressIfPresentInternal(siteId, sitePath, profile, peerMatch, pendingEvictions)
        }
        pendingEvictions.forEach(onEvictReplacedAvatar)
    }

    private suspend fun syncFollowedActressIfPresentInternal(
        siteId: String,
        sitePath: String,
        profile: ActressProfile,
        peerMatch: CrossSiteActressMatch?,
        pendingEvictions: MutableList<String>
    ) {
        val cleanPath = sitePath.substringBefore('?').trim()
        val resolvedSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val allFollowed = runCatchingCancellable { followedActressDao.getAll() }.getOrDefault(emptyList())
        val matched = allFollowed.firstOrNull { entity ->
            val model = entity.toModel()
            model.matches(cleanPath, profile.japaneseName, profile.name) ||
                (peerMatch != null && model.matches(peerMatch.path, peerMatch.japaneseName, peerMatch.name))
        } ?: return

        val nextPaths = decodeSitePaths(matched.sitePathsJson).toMutableMap()
        if (cleanPath.isNotBlank()) {
            nextPaths[resolvedSite] = cleanPath
        }
        if (peerMatch != null && peerMatch.path.isNotBlank()) {
            nextPaths[peerMatch.siteId] = peerMatch.path
        }
        val nextPathsJson = encodeSitePaths(nextPaths)

        val cleanJa = profile.japaneseName.trim().takeIf {
            it.isNotBlank() && hasJapaneseScript(it)
        }?.let(::normalizeJapaneseKana).orEmpty()

        val nextAvatar = profile.avatarUrl.trim().takeIf { isUsableAvatarUrl(it) }.orEmpty()
        val nextMeta = profile.meta.trim()

        if (nextAvatar != matched.avatarUrl ||
            cleanJa != matched.japaneseName ||
            nextMeta != matched.meta ||
            nextPathsJson != matched.sitePathsJson
        ) {
            if (matched.avatarUrl.isNotBlank() &&
                isUsableAvatarUrl(matched.avatarUrl) &&
                nextAvatar != matched.avatarUrl
            ) {
                pendingEvictions += matched.avatarUrl
            }
            runCatchingCancellable {
                followedActressDao.upsert(
                    matched.copy(
                        avatarUrl = nextAvatar,
                        japaneseName = cleanJa,
                        meta = nextMeta,
                        sitePathsJson = nextPathsJson
                    )
                )
            }
        }
    }

    private suspend fun backfillPathIfNeeded(
        entity: ActressOverrideEntity,
        siteId: String,
        cleanPath: String,
        name: String,
        japaneseName: String,
        peer123Path: String = "",
        peerLtxPath: String = ""
    ): ActressOverrideEntity {
        val next123 = entity.site123avPath.ifBlank {
            when {
                siteId == DEFAULT_SITE_ID && cleanPath.isNotBlank() -> cleanPath
                peer123Path.isNotBlank() -> peer123Path
                else -> ""
            }
        }
        val nextLtx = entity.siteLtxPath.ifBlank {
            when {
                siteId == LTXJAV_SITE_ID && cleanPath.isNotBlank() -> cleanPath
                peerLtxPath.isNotBlank() -> peerLtxPath
                else -> ""
            }
        }
        val nextJa = entity.normalizedJapaneseName.ifBlank {
            extractJapaneseActressKeys(japaneseName).firstOrNull()
                ?: extractJapaneseActressKeys(name).firstOrNull().orEmpty()
        }
        val nextEn = entity.normalizedEnglishKey.ifBlank {
            normalizeEnglishActressKey(name).ifBlank { normalizeEnglishActressKey(japaneseName) }
        }
        if (next123 == entity.site123avPath &&
            nextLtx == entity.siteLtxPath &&
            nextJa == entity.normalizedJapaneseName &&
            nextEn == entity.normalizedEnglishKey
        ) {
            return entity
        }
        val updated = entity.copy(
            site123avPath = next123,
            siteLtxPath = nextLtx,
            normalizedJapaneseName = nextJa,
            normalizedEnglishKey = nextEn
        )
        runCatchingCancellable { overrideDao.upsert(updated) }
        return updated
    }

    private fun buildBaseEntity(
        existing: ActressOverrideEntity?,
        siteId: String,
        sitePath: String,
        name: String,
        japaneseName: String,
        peerMatch: CrossSiteActressMatch?,
        now: Long
    ): ActressOverrideEntity {
        val cleanPath = sitePath.substringBefore('?').trim()
        val resolvedSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        if (!isDefaultClusterSite(resolvedSite)) {
            val westernKey = existing?.normalizedEnglishKey?.ifBlank { null }
                ?: normalizeWesternCreatorKey(name)
            val key = existing?.overrideKey?.ifBlank { null } ?: when {
                westernKey.isNotBlank() -> "$resolvedSite:$westernKey"
                else -> "path:$cleanPath"
            }
            return existing?.copy(
                normalizedEnglishKey = westernKey
            ) ?: ActressOverrideEntity(
                overrideKey = key,
                normalizedEnglishKey = westernKey,
                updatedAt = now
            )
        }
        val path123 = existing?.site123avPath?.ifBlank { null }
            ?: if (resolvedSite == DEFAULT_SITE_ID) cleanPath else peerMatch?.takeIf { it.siteId == DEFAULT_SITE_ID }?.path.orEmpty()
        val pathLtx = existing?.siteLtxPath?.ifBlank { null }
            ?: if (resolvedSite == LTXJAV_SITE_ID) cleanPath else peerMatch?.takeIf { it.siteId == LTXJAV_SITE_ID }?.path.orEmpty()

        val jaKey = existing?.normalizedJapaneseName?.ifBlank { null }
            ?: extractJapaneseActressKeys(japaneseName).firstOrNull()
            ?: extractJapaneseActressKeys(name).firstOrNull()
            ?: peerMatch?.let { extractJapaneseActressKeys(it.japaneseName).firstOrNull() }.orEmpty()
        val enKey = existing?.normalizedEnglishKey?.ifBlank { null }
            ?: normalizeEnglishActressKey(name)
                .ifBlank { normalizeEnglishActressKey(japaneseName) }
                .ifBlank { peerMatch?.let { normalizeEnglishActressKey(it.name) }.orEmpty() }

        val key = existing?.overrideKey?.ifBlank { null } ?: when {
            jaKey.isNotBlank() -> "ja:$jaKey"
            enKey.isNotBlank() && enKey.count { it == ' ' } + 1 >= 2 -> "en:$enKey"
            path123.isNotBlank() -> "path:$path123"
            pathLtx.isNotBlank() -> "path:$pathLtx"
            else -> "path:$cleanPath"
        }

        return existing?.copy(
            site123avPath = path123,
            siteLtxPath = pathLtx,
            normalizedJapaneseName = jaKey,
            normalizedEnglishKey = enKey
        ) ?: ActressOverrideEntity(
            overrideKey = key,
            site123avPath = path123,
            siteLtxPath = pathLtx,
            normalizedJapaneseName = jaKey,
            normalizedEnglishKey = enKey,
            updatedAt = now
        )
    }

    private fun collectEvictionIfReplaced(
        oldUrl: String,
        newUrl: String,
        pendingEvictions: MutableList<String>
    ) {
        val cleanOld = oldUrl.trim()
        val cleanNew = newUrl.trim()
        if (cleanOld.isNotBlank() && cleanOld != cleanNew && isUsableAvatarUrl(cleanOld)) {
            pendingEvictions += cleanOld
        }
    }
}
