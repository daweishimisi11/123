package com.av123.video.data.repository

import com.av123.video.data.db.AppJson
import com.av123.video.data.db.FollowedActressEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.source.extractActressSlugFromPath
import com.av123.video.data.source.isLtxActressAvatarUrl
import com.av123.video.data.source.isPreferred123ActressAvatarUrl
import com.av123.video.data.source.matchesActressCrossSite
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

data class FollowedActressGroup(
    val id: Long,
    val name: String,
    val createdAt: Long,
    val sortOrder: Int = 0
)

data class FollowedActressGroupItem(
    val groupId: Long,
    val actressPath: String,
    val addedAt: Long
)

data class FollowedActressFeed(
    val actressPath: String,
    val siteId: String,
    val videos: List<Video>,
    val updatedAt: Long
)

const val MAX_FOLLOW_GROUPS = 100
const val MAX_FOLLOW_GROUP_NAME_LENGTH = 30

sealed interface FollowGroupEditResult {
    data class Success(val group: FollowedActressGroup) : FollowGroupEditResult
    data object DuplicateName : FollowGroupEditResult
    data object LimitReached : FollowGroupEditResult
}

/**
 * 本地关注的女演员（跨站统一实体）：
 * - [path] 为首次关注时的个人页路径（仅作不可变行主键）
 * - [primarySiteId] 为首次关注来源站
 * - [japaneseName] 为归一化日文原名，供跨站匹配判断关注状态
 * - [sitePaths] 记录各站点当前首选存活路径（如 `{"123av": "/cn/actresses/...", "ltxjav": "/idol/..."}`）
 * - [siteAliasPaths] 记录各站点全部已知存活路径有序列表
 * - [retiredPaths] 已由 404/410 清理或 301/302 重定向退役的路径墓碑集合
 */
data class FollowedActress(
    val path: String,
    val name: String,
    val avatarUrl: String = "",
    val meta: String = "",
    val followedAt: Long = 0L,
    val primarySiteId: String = DEFAULT_SITE_ID,
    val japaneseName: String = "",
    val sitePaths: Map<String, String> = emptyMap(),
    val hasUnreadUpdate: Boolean = false,
    val siteAliasPaths: Map<String, List<String>> = emptyMap(),
    val retiredPaths: Set<String> = emptySet(),
    val lastUpdatedAt: Long = 0L
) {
    private fun normalizedRetired(): Set<String> =
        retiredPaths.map(::normalizeActressSitePath).filter { it.isNotBlank() }.toSet()

    /** 某站全部存活路径：首选主路径在前 + 其余别名去重；仅当该站无任何记录且为主站时才回退未退役主键路径 */
    fun pathsForSite(siteId: String): List<String> {
        val retired = normalizedRetired()
        val result = LinkedHashSet<String>()
        val primary = normalizeActressSitePath(sitePaths[siteId].orEmpty())
        if (primary.isNotBlank() && primary !in retired) result += primary
        siteAliasPaths[siteId].orEmpty().forEach { raw ->
            val clean = normalizeActressSitePath(raw)
            if (clean.isNotBlank() && clean !in retired) result += clean
        }
        if (result.isEmpty() && primarySiteId == siteId) {
            val cleanPath = normalizeActressSitePath(path)
            if (cleanPath.isNotBlank() && cleanPath !in retired) result += cleanPath
        }
        return result.toList()
    }

    /** 全部站点存活路径集合（排除 retiredPaths，归一化去重） */
    fun allLivePaths(): Set<String> {
        val retired = normalizedRetired()
        val result = LinkedHashSet<String>()
        val sites = LinkedHashSet<String>().apply {
            addAll(sitePaths.keys)
            addAll(siteAliasPaths.keys)
        }
        sites.forEach { site ->
            pathsForSite(site).forEach { result += it }
        }
        val primarySite = primarySiteId.ifBlank { DEFAULT_SITE_ID }
        if (pathsForSite(primarySite).isEmpty()) {
            val cleanPath = normalizeActressSitePath(path)
            if (cleanPath.isNotBlank() && cleanPath !in retired) result += cleanPath
        }
        return result
    }

    fun pathForSite(siteId: String): String? = pathsForSite(siteId).firstOrNull()

    fun matches(
        targetPath: String,
        targetJapaneseName: String = "",
        targetName: String = ""
    ): Boolean {
        val cleanTarget = normalizeActressSitePath(targetPath)
        val retired = normalizedRetired()
        if (cleanTarget.isNotBlank() && cleanTarget in retired) return false
        if (cleanTarget.isNotBlank()) {
            val livePaths = allLivePaths()
            if (cleanTarget in livePaths) return true
            val targetSlug = extractActressSlugFromPath(cleanTarget)
            val targetIsLtx = cleanTarget.startsWith("/idol/", ignoreCase = true) ||
                cleanTarget.startsWith("/ja/idol/", ignoreCase = true)
            if (!targetSlug.isNullOrBlank() && !targetIsLtx) {
                val ownMatchesSlug = livePaths.any { livePath ->
                    !livePath.startsWith("/idol/", ignoreCase = true) &&
                        !livePath.startsWith("/ja/idol/", ignoreCase = true) &&
                        extractActressSlugFromPath(livePath)?.equals(targetSlug, ignoreCase = true) == true
                }
                if (ownMatchesSlug) return true
            }
        }
        return matchesActressCrossSite(
            sourceName = name,
            sourceJapaneseName = japaneseName,
            sourceSlug = extractActressSlugFromPath(path).orEmpty(),
            candidateName = targetName,
            candidateJapaneseName = targetJapaneseName,
            candidateSlug = extractActressSlugFromPath(cleanTarget).orEmpty(),
            singleCandidateInSearch = false
        )
    }
}

private val SitePathsSerializer = MapSerializer(String.serializer(), String.serializer())
private val SiteAliasPathsSerializer =
    MapSerializer(String.serializer(), ListSerializer(String.serializer()))
private val RetiredPathsSerializer = ListSerializer(String.serializer())

/** 统一路径归一化：剥离 ?query 与 #fragment，去除末尾多余 `/`，空白安全返回空串 */
internal fun normalizeActressSitePath(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val noFragment = trimmed.substringBefore('#')
    val noQuery = noFragment.substringBefore('?')
    val trimmedSlashes = noQuery.trimEnd('/')
    return if (trimmedSlashes.isEmpty() && noQuery.startsWith("/")) "/" else trimmedSlashes
}

internal fun normalizeActressSitePathList(paths: Iterable<String>): List<String> {
    val result = LinkedHashSet<String>()
    paths.forEach { raw ->
        val clean = normalizeActressSitePath(raw)
        if (clean.isNotBlank()) result += clean
    }
    return result.toList()
}

/** 规范化站点首选路径 Map（归一化值、去空值、保留站点键顺序） */
internal fun normalizeSitePathsMap(paths: Map<String, String>): Map<String, String> {
    val result = linkedMapOf<String, String>()
    paths.forEach { (site, raw) ->
        val clean = normalizeActressSitePath(raw)
        if (clean.isNotBlank()) result[site] = clean
    }
    return result
}

/**
 * 规范化别名映射：按站点合并去重并排除 retiredPaths；每个站点非空主路径始终纳入该站别名列表且排在首位。
 */
internal fun normalizeSiteAliasMap(
    aliases: Map<String, List<String>>,
    sitePaths: Map<String, String>,
    retired: Set<String>
): Map<String, List<String>> {
    val sites = LinkedHashSet<String>().apply {
        addAll(sitePaths.keys)
        addAll(aliases.keys)
    }
    val result = linkedMapOf<String, List<String>>()
    sites.forEach { site ->
        val bucket = LinkedHashSet<String>()
        val primary = normalizeActressSitePath(sitePaths[site].orEmpty())
        if (primary.isNotBlank() && primary !in retired) bucket += primary
        aliases[site].orEmpty().forEach { raw ->
            val clean = normalizeActressSitePath(raw)
            if (clean.isNotBlank() && clean !in retired) bucket += clean
        }
        if (bucket.isNotEmpty()) result[site] = bucket.toList()
    }
    return result
}

internal fun decodeSiteAliasPaths(raw: String): Map<String, List<String>> =
    if (raw.isBlank() || raw == "{}") emptyMap()
    else runCatching { AppJson.decodeFromString(SiteAliasPathsSerializer, raw) }
        .getOrDefault(emptyMap())

internal fun encodeSiteAliasPaths(paths: Map<String, List<String>>): String =
    AppJson.encodeToString(SiteAliasPathsSerializer, paths)

internal fun decodeRetiredPaths(raw: String): List<String> =
    if (raw.isBlank() || raw == "[]") emptyList()
    else runCatching { AppJson.decodeFromString(RetiredPathsSerializer, raw) }.getOrDefault(emptyList())

internal fun encodeRetiredPaths(paths: Collection<String>): String =
    AppJson.encodeToString(RetiredPathsSerializer, paths.toList())

/** 统一头像择优策略（本地裁剪 > 123 头像 > 其他，并触发旧 LTX 头像清理） */
internal fun selectPreferredActressAvatar(
    existingUrl: String,
    incomingUrl: String,
    ltxBaseUrl: String,
    onEvictLtxAvatar: (String) -> Unit = {}
): String {
    val incomingIsLocal = ActressAvatarStore.isLocalFileAvatarUrl(incomingUrl)
    val existingIsLocal = ActressAvatarStore.isLocalFileAvatarUrl(existingUrl)
    val incomingIs123 = isPreferred123ActressAvatarUrl(incomingUrl, ltxBaseUrl)
    val existingIs123 = isPreferred123ActressAvatarUrl(existingUrl, ltxBaseUrl)
    return when {
        incomingUrl.isBlank() -> existingUrl
        incomingIsLocal -> {
            if (existingUrl.isNotBlank() && existingUrl != incomingUrl) {
                onEvictLtxAvatar(existingUrl)
            }
            incomingUrl
        }
        existingIsLocal -> existingUrl
        incomingIs123 -> {
            if (existingUrl.isNotBlank() && existingUrl != incomingUrl &&
                isLtxActressAvatarUrl(existingUrl, ltxBaseUrl)
            ) {
                onEvictLtxAvatar(existingUrl)
            }
            incomingUrl
        }
        existingIs123 -> {
            if (incomingUrl != existingUrl && isLtxActressAvatarUrl(incomingUrl, ltxBaseUrl)) {
                onEvictLtxAvatar(incomingUrl)
            }
            existingUrl
        }
        else -> incomingUrl
    }
}

/** 显示名是否带括号别名（全角/半角都算），用于在跨站补全时择优保留信息更全的一侧 */
internal fun String.hasAliasSuffix(): Boolean =
    contains('（') || contains('(') || contains('【') || contains('[')

internal fun decodeSitePaths(raw: String): Map<String, String> =
    if (raw.isBlank() || raw == "{}") emptyMap()
    else runCatching { AppJson.decodeFromString(SitePathsSerializer, raw) }.getOrDefault(emptyMap())

internal fun encodeSitePaths(paths: Map<String, String>): String =
    AppJson.encodeToString(SitePathsSerializer, paths)

internal fun FollowedActressEntity.toModel(): FollowedActress {
    val primary = primarySiteId.ifBlank { DEFAULT_SITE_ID }
    val retiredList = normalizeActressSitePathList(decodeRetiredPaths(retiredPathsJson))
    val retiredSet = retiredList.toSet()
    val decodedPaths = normalizeSitePathsMap(decodeSitePaths(sitePathsJson))
        .filterValues { it !in retiredSet }
        .toMutableMap()
    val decodedAliases = decodeSiteAliasPaths(siteAliasPathsJson)
        .mapValues { (_, list) -> normalizeActressSitePathList(list).filter { it !in retiredSet } }
        .filterValues { it.isNotEmpty() }
    val cleanPrimaryPath = normalizeActressSitePath(path)
    if (cleanPrimaryPath.isNotBlank() &&
        cleanPrimaryPath !in retiredSet &&
        !decodedPaths.containsKey(primary) &&
        decodedAliases[primary].isNullOrEmpty()
    ) {
        decodedPaths[primary] = cleanPrimaryPath
    }
    val normalizedAliases = normalizeSiteAliasMap(decodedAliases, decodedPaths, retiredSet)
    return FollowedActress(
        path = path,
        name = name,
        avatarUrl = avatarUrl,
        meta = meta,
        followedAt = followedAt,
        primarySiteId = primary,
        japaneseName = japaneseName,
        sitePaths = decodedPaths,
        hasUnreadUpdate = hasUnreadUpdate,
        siteAliasPaths = normalizedAliases,
        retiredPaths = retiredSet,
        lastUpdatedAt = lastUpdatedAt
    )
}
