package com.av123.video.data.repository

import com.av123.video.data.db.ActressMappingDao
import com.av123.video.data.db.ActressOverrideDao
import com.av123.video.data.db.AppJson
import com.av123.video.data.db.DbTransactionRunner
import com.av123.video.data.db.FollowedActressDao
import com.av123.video.data.db.FollowedActressEntity
import com.av123.video.data.db.FollowedActressFeedDao
import com.av123.video.data.db.FollowedActressFeedEntity
import com.av123.video.data.db.FollowedActressGroupDao
import com.av123.video.data.db.FollowedActressGroupEntity
import com.av123.video.data.db.FollowedActressGroupItemEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.extractActressSlugFromPath
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.isLtxActressAvatarUrl
import com.av123.video.data.source.isPreferred123ActressAvatarUrl
import com.av123.video.data.source.matchesActressCrossSite
import com.av123.video.data.source.normalizeJapaneseDisplayName
import com.av123.video.data.source.normalizeJapaneseKana
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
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

const val MAX_FOLLOW_GROUPS = 20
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
    val retiredPaths: Set<String> = emptySet()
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
private val VideosSerializer = ListSerializer(Video.serializer())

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

/** 关注女演员仓库：双站统一关注列表、跨站关注态查询、关注/取关、分组管理与作品缓存 */
class FollowedActressRepository(
    private val dao: FollowedActressDao,
    private val groupDao: FollowedActressGroupDao? = null,
    private val feedDao: FollowedActressFeedDao? = null,
    private val ltxBaseUrlProvider: () -> String = { "" },
    private val onEvictLtxAvatar: (String) -> Unit = {},
    private val transactionRunner: DbTransactionRunner = DbTransactionRunner.Direct,
    private val actressMappingDao: ActressMappingDao? = null,
    private val actressOverrideDao: ActressOverrideDao? = null,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
) {

    /** 关注列表共享为单一 StateFlow：列表/详情卡片直接收集共享状态，避免每次重组新建 Flow 并重启收集 */
    val actresses: StateFlow<List<FollowedActress>> =
        dao.observeAll()
            .map { entities -> entities.map { it.toModel() } }
            .stateIn(
                scope = scope,
                started = SharingStarted.Eagerly,
                initialValue = emptyList()
            )

    val groups: Flow<List<FollowedActressGroup>> =
        groupDao?.observeGroups()?.map { entities ->
            entities.map {
                FollowedActressGroup(
                    id = it.groupId,
                    name = it.name,
                    createdAt = it.createdAt,
                    sortOrder = it.sortOrder
                )
            }
        } ?: flowOf(emptyList())

    val groupItems: Flow<List<FollowedActressGroupItem>> =
        groupDao?.observeItems()?.map { entities ->
            entities.map {
                FollowedActressGroupItem(
                    groupId = it.groupId,
                    actressPath = it.actressPath,
                    addedAt = it.addedAt
                )
            }
        } ?: flowOf(emptyList())

    val feeds: Flow<List<FollowedActressFeed>> =
        feedDao?.observeAll()?.map { entities ->
            entities.map { entity ->
                val decoded = runCatching {
                    AppJson.decodeFromString(VideosSerializer, entity.videosJson)
                }.getOrDefault(emptyList())
                FollowedActressFeed(
                    actressPath = entity.actressPath,
                    siteId = entity.siteId.ifBlank { DEFAULT_SITE_ID },
                    videos = decoded,
                    updatedAt = entity.updatedAt
                )
            }
        } ?: flowOf(emptyList())

    /** 指定演员是否已关注（同时匹配当前路径、日文原名与英文/罗马音归一化名），供两站女优页实时同步 */
    fun isFollowed(
        path: String,
        japaneseName: String = "",
        name: String = ""
    ): Flow<Boolean> =
        actresses.map { list -> list.any { it.matches(path, japaneseName, name) } }

    /** 关注（若同日文原名女优已在另一站关注，合并 sitePaths 保留统一实体；头像优先保留/升级 123 版本） */
    suspend fun follow(actress: FollowedActress) {
        upsertFollowInternal(actress)
    }

    /** 关注并同步设定所属分组（仅用于未分组或同时选定 0..n 个分组） */
    suspend fun followWithGroups(actress: FollowedActress, targetGroupIds: Set<Long>) {
        transactionRunner.run {
            val canonicalPath = upsertFollowInternal(actress)
            replaceActressGroupsInternal(canonicalPath, targetGroupIds)
        }
    }

    private suspend fun upsertFollowInternal(actress: FollowedActress): String {
        val normalizedJa = actress.japaneseName.trim().let { raw ->
            if (raw.isNotBlank() && hasJapaneseScript(raw)) normalizeJapaneseKana(raw) else raw
        }
        val displayJa = actress.japaneseName.trim().let { raw ->
            if (raw.isNotBlank() && hasJapaneseScript(raw)) normalizeJapaneseDisplayName(raw) else raw
        }
        val sourceSite = actress.primarySiteId.trim().ifBlank { DEFAULT_SITE_ID }
        val incomingPath = normalizeActressSitePath(actress.path)
        val incomingSitePaths = normalizeSitePathsMap(actress.sitePaths)
        val incomingAliases = actress.siteAliasPaths
            .mapValues { (_, list) -> normalizeActressSitePathList(list) }
            .filterValues { it.isNotEmpty() }
        val incomingRetired = normalizeActressSitePathList(actress.retiredPaths)
        var resultPath = incomingPath.ifBlank { actress.path }

        transactionRunner.run {
            val existing = findExisting(actress.path, normalizedJa, actress.name)
            val existingModel = existing?.toModel()
            val mergedSitePaths = linkedMapOf<String, String>()
            val mergedAliases = linkedMapOf<String, MutableList<String>>()
            existingModel?.let { model ->
                mergedSitePaths.putAll(model.sitePaths)
                model.siteAliasPaths.forEach { (site, list) ->
                    mergedAliases[site] = list.toMutableList()
                }
            }
            val retired = LinkedHashSet<String>().apply {
                addAll(existingModel?.retiredPaths.orEmpty())
                addAll(incomingRetired)
            }
            fun registerPath(site: String, path: String) {
                if (path.isBlank()) return
                retired.remove(path)
                val currentPrimary = normalizeActressSitePath(mergedSitePaths[site].orEmpty())
                if (currentPrimary.isBlank()) {
                    mergedSitePaths[site] = path
                }
                val bucket = mergedAliases.getOrPut(site) { mutableListOf() }
                if (path !in bucket) bucket += path
            }
            incomingSitePaths.forEach { (site, path) -> registerPath(site, path) }
            incomingAliases.forEach { (site, list) -> list.forEach { registerPath(site, it) } }
            if (incomingPath.isNotBlank()) {
                registerPath(sourceSite, incomingPath)
            }
            val normalizedSitePaths = normalizeSitePathsMap(mergedSitePaths)
            val normalizedAliases = normalizeSiteAliasMap(mergedAliases, normalizedSitePaths, retired)
            val targetPkPath = existing?.path?.takeIf { it.isNotBlank() }
                ?: incomingPath.ifBlank { actress.path }
            resultPath = targetPkPath
            val preferredAvatar = selectPreferredAvatar(
                existingUrl = existing?.avatarUrl.orEmpty(),
                incomingUrl = actress.avatarUrl.trim()
            )
            val candidate = FollowedActressEntity(
                path = targetPkPath,
                name = actress.name.ifBlank { existing?.name.orEmpty() },
                avatarUrl = preferredAvatar,
                meta = actress.meta.ifBlank { existing?.meta.orEmpty() },
                followedAt = existing?.followedAt ?: System.currentTimeMillis(),
                primarySiteId = existing?.primarySiteId?.ifBlank { sourceSite } ?: sourceSite,
                japaneseName = displayJa.ifBlank { existing?.japaneseName.orEmpty() },
                sitePathsJson = encodeSitePaths(normalizedSitePaths),
                hasUnreadUpdate = existing?.hasUnreadUpdate ?: actress.hasUnreadUpdate,
                siteAliasPathsJson = encodeSiteAliasPaths(normalizedAliases),
                retiredPathsJson = encodeRetiredPaths(retired)
            )
            if (candidate != existing) dao.upsert(candidate)
        }
        return resultPath
    }

    suspend fun unfollow(path: String, japaneseName: String = "", name: String = "") {
        transactionRunner.run {
            val existing = findExisting(path, japaneseName, name)
            val targetPath = existing?.path ?: path
            dao.delete(targetPath)
            groupDao?.deleteItemsForActress(targetPath)
            feedDao?.deleteByActress(targetPath)
        }
    }

    /** 跨站匹配成功后补充另一站的路径映射与缺失日文原名 */
    suspend fun linkSitePath(
        path: String,
        japaneseName: String,
        targetSiteId: String,
        targetPath: String,
        targetJapaneseName: String = "",
        name: String = ""
    ) {
        val cleanTargetPath = normalizeActressSitePath(targetPath)
        if (cleanTargetPath.isBlank()) return
        val cleanTargetSite = targetSiteId.trim().ifBlank { DEFAULT_SITE_ID }
        val cleanTargetJa = targetJapaneseName.trim().takeIf {
            it.isNotBlank() && hasJapaneseScript(it)
        }?.let(::normalizeJapaneseDisplayName).orEmpty()
        transactionRunner.run {
            val existing = findExisting(path, japaneseName, name) ?: return@run
            val model = existing.toModel()
            // 显示名择优：带括号/别名的一侧信息更全，不能被对端只给主名的结果覆盖掉。
            // （匹配用的归一化 key 早已拆开，这里的括号只影响界面展示。）
            val nextJa = when {
                cleanTargetJa.isBlank() -> existing.japaneseName
                cleanTargetJa.hasAliasSuffix() || !existing.japaneseName.hasAliasSuffix() -> cleanTargetJa
                else -> existing.japaneseName
            }
            val livePaths = model.pathsForSite(cleanTargetSite)
            if (cleanTargetPath in livePaths && existing.japaneseName == nextJa) return@run

            val nextSitePaths = normalizeSitePathsMap(model.sitePaths).toMutableMap()
            val nextAliases = model.siteAliasPaths
                .mapValues { (_, list) -> list.toMutableList() }
                .toMutableMap()
            val nextRetired = model.retiredPaths.toMutableSet()
            nextRetired.remove(cleanTargetPath)
            val currentPrimary = normalizeActressSitePath(nextSitePaths[cleanTargetSite].orEmpty())
            if (currentPrimary.isBlank() || currentPrimary in nextRetired) {
                nextSitePaths[cleanTargetSite] = cleanTargetPath
            }
            val bucket = nextAliases.getOrPut(cleanTargetSite) { mutableListOf() }
            if (cleanTargetPath !in bucket) bucket += cleanTargetPath
            val normalizedAliases = normalizeSiteAliasMap(nextAliases, nextSitePaths, nextRetired)
            val candidate = existing.copy(
                japaneseName = nextJa,
                sitePathsJson = encodeSitePaths(nextSitePaths),
                siteAliasPathsJson = encodeSiteAliasPaths(normalizedAliases),
                retiredPathsJson = encodeRetiredPaths(nextRetired)
            )
            if (candidate != existing) dao.upsert(candidate)
        }
    }

    /** 将已关注创作者的头像升级为 123 版本，并通知清理旧 LTX 头像缓存 */
    suspend fun upgradeAvatarTo123(
        path: String,
        japaneseName: String,
        avatarUrl123: String,
        name: String = ""
    ) {
        val cleanNew = avatarUrl123.trim()
        val ltxBase = ltxBaseUrlProvider()
        if (!isPreferred123ActressAvatarUrl(cleanNew, ltxBase)) return
        val existing = findExisting(path, japaneseName, name) ?: return
        val displayJa = japaneseName.trim().let { raw ->
            if (raw.isNotBlank() && hasJapaneseScript(raw)) normalizeJapaneseDisplayName(raw) else ""
        }
        val nextJa = when {
            displayJa.isBlank() -> existing.japaneseName
            existing.japaneseName.isBlank() -> displayJa
            displayJa.hasAliasSuffix() && !existing.japaneseName.hasAliasSuffix() -> displayJa
            else -> existing.japaneseName
        }
        val shouldUpgradeAvatar = existing.avatarUrl != cleanNew &&
            !isPreferred123ActressAvatarUrl(existing.avatarUrl, ltxBase)
        if (!shouldUpgradeAvatar && existing.japaneseName == nextJa) return
        if (shouldUpgradeAvatar && existing.avatarUrl.isNotBlank() &&
            isLtxActressAvatarUrl(existing.avatarUrl, ltxBase)
        ) {
            onEvictLtxAvatar(existing.avatarUrl)
        }
        val nextAvatar = if (shouldUpgradeAvatar) cleanNew else existing.avatarUrl
        dao.upsert(existing.copy(avatarUrl = nextAvatar, japaneseName = nextJa))
    }

    suspend fun createGroup(rawName: String): FollowGroupEditResult {
        val gDao = groupDao ?: return FollowGroupEditResult.DuplicateName
        val name = rawName.trim().take(MAX_FOLLOW_GROUP_NAME_LENGTH)
        if (name.isBlank()) return FollowGroupEditResult.DuplicateName
        if (gDao.count() >= MAX_FOLLOW_GROUPS) return FollowGroupEditResult.LimitReached
        if (gDao.findByName(name) != null) return FollowGroupEditResult.DuplicateName
        val id = gDao.insert(
            FollowedActressGroupEntity(
                name = name,
                createdAt = System.currentTimeMillis(),
                sortOrder = gDao.nextSortOrder()
            )
        )
        val entity = if (id >= 0) gDao.get(id) else gDao.findByName(name)
        return if (entity != null) {
            FollowGroupEditResult.Success(
                FollowedActressGroup(
                    id = entity.groupId,
                    name = entity.name,
                    createdAt = entity.createdAt,
                    sortOrder = entity.sortOrder
                )
            )
        } else {
            FollowGroupEditResult.DuplicateName
        }
    }

    suspend fun renameGroup(groupId: Long, rawName: String): FollowGroupEditResult {
        val gDao = groupDao ?: return FollowGroupEditResult.DuplicateName
        val name = rawName.trim().take(MAX_FOLLOW_GROUP_NAME_LENGTH)
        if (name.isBlank()) return FollowGroupEditResult.DuplicateName
        val existing = gDao.findByName(name)
        if (existing != null && existing.groupId != groupId) {
            return FollowGroupEditResult.DuplicateName
        }
        gDao.rename(groupId, name)
        val entity = gDao.get(groupId)
        return if (entity != null) {
            FollowGroupEditResult.Success(
                FollowedActressGroup(
                    id = entity.groupId,
                    name = entity.name,
                    createdAt = entity.createdAt,
                    sortOrder = entity.sortOrder
                )
            )
        } else {
            FollowGroupEditResult.DuplicateName
        }
    }

    /**
     * 按拖拽后的完整顺序写回分组显示位次。
     * [orderedGroupIds] 必须与现有分组集合完全一致（不重不漏），否则拒绝写入；
     * 位次统一写回 0..n-1 连续值，兼容历史重复/空洞值。顺序未变化时返回 false。
     */
    suspend fun reorderGroups(orderedGroupIds: List<Long>): Boolean {
        val gDao = groupDao ?: return false
        val existing = gDao.getAll()
        if (orderedGroupIds.size != existing.size) return false
        if (orderedGroupIds.toSet() != existing.map { it.groupId }.toSet()) return false
        if (orderedGroupIds == existing.map { it.groupId }) return false
        gDao.updateGroupOrder(
            groupIds = orderedGroupIds,
            sortOrders = orderedGroupIds.indices.toList()
        )
        return true
    }

    suspend fun deleteGroup(groupId: Long) {
        groupDao?.delete(groupId)
    }

    suspend fun groupIdsForActress(
        path: String,
        japaneseName: String = "",
        name: String = ""
    ): Set<Long> {
        val gDao = groupDao ?: return emptySet()
        val canonicalPath = findExisting(path, japaneseName, name)?.path ?: path
        return gDao.getAllItems()
            .asSequence()
            .filter { it.actressPath == canonicalPath }
            .map { it.groupId }
            .toSet()
    }

    suspend fun replaceActressGroups(
        actressPath: String,
        targetGroupIds: Set<Long>,
        japaneseName: String = "",
        name: String = ""
    ) {
        if (groupDao == null) return
        val canonicalPath = findExisting(actressPath, japaneseName, name)?.path ?: actressPath
        if (canonicalPath.isBlank()) return
        transactionRunner.run {
            replaceActressGroupsInternal(canonicalPath, targetGroupIds)
        }
    }

    private suspend fun replaceActressGroupsInternal(
        canonicalPath: String,
        targetGroupIds: Set<Long>
    ) {
        val gDao = groupDao ?: return
        if (canonicalPath.isBlank()) return
        val currentIds = gDao.getAllItems()
            .asSequence()
            .filter { it.actressPath == canonicalPath }
            .map { it.groupId }
            .toSet()
        val toRemove = currentIds - targetGroupIds
        val toAdd = targetGroupIds - currentIds
        toRemove.forEach { groupId ->
            gDao.removeItems(groupId, listOf(canonicalPath))
        }
        if (toAdd.isNotEmpty()) {
            val now = System.currentTimeMillis()
            gDao.upsertItems(
                toAdd.map { groupId ->
                    FollowedActressGroupItemEntity(
                        groupId = groupId,
                        actressPath = canonicalPath,
                        addedAt = now
                    )
                }
            )
        }
    }

    suspend fun getFeed(actressPath: String, siteId: String): FollowedActressFeed? {
        val fDao = feedDao ?: return null
        if (actressPath.isBlank()) return null
        val normalizedSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val entity = fDao.getByActressAndSite(actressPath, normalizedSite) ?: return null
        val decoded = runCatching {
            AppJson.decodeFromString(VideosSerializer, entity.videosJson)
        }.getOrDefault(emptyList())
        return FollowedActressFeed(
            actressPath = entity.actressPath,
            siteId = entity.siteId.ifBlank { DEFAULT_SITE_ID },
            videos = decoded,
            updatedAt = entity.updatedAt
        )
    }

    suspend fun markUnreadUpdate(
        path: String,
        hasUpdate: Boolean = true,
        japaneseName: String = "",
        name: String = ""
    ) {
        val existing = findExisting(path, japaneseName, name) ?: return
        if (existing.hasUnreadUpdate != hasUpdate) {
            dao.updateUnreadFlag(existing.path, hasUpdate)
        }
    }

    suspend fun clearUnreadUpdate(
        path: String,
        japaneseName: String = "",
        name: String = ""
    ) {
        val existing = findExisting(path, japaneseName, name) ?: return
        if (existing.hasUnreadUpdate) {
            dao.updateUnreadFlag(existing.path, false)
        }
    }

    suspend fun saveFeed(actressPath: String, siteId: String, videos: List<Video>) {
        val fDao = feedDao ?: return
        if (actressPath.isBlank()) return
        val normalizedSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        fDao.upsert(
            FollowedActressFeedEntity(
                actressPath = actressPath,
                siteId = normalizedSite,
                videosJson = AppJson.encodeToString(VideosSerializer, videos),
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    private suspend fun findExisting(
        path: String,
        japaneseName: String,
        name: String = ""
    ): FollowedActressEntity? {
        val normalizedJa = japaneseName.trim().let { raw ->
            if (raw.isNotBlank() && hasJapaneseScript(raw)) normalizeJapaneseKana(raw) else raw
        }
        val cleanPath = normalizeActressSitePath(path)
        val all = dao.getAll()
        return dao.get(path)
            ?: cleanPath.takeIf { it.isNotBlank() && it != path }?.let { dao.get(it) }
            ?: normalizedJa.takeIf { it.isNotBlank() }?.let { dao.getByJapaneseName(it) }
            ?: all.firstOrNull { it.toModel().matches(path, normalizedJa, name) }
            ?: all.firstOrNull { entity ->
                cleanPath.isNotBlank() && cleanPath in entity.toModel().retiredPaths
            }
    }

    /**
     * 自愈场景 A：某站 ≥2 条存活路径时移除 404/410 死链别名并写入墓碑；
     * 若死链恰好是当前首选主路径，则晋升同站剩余存活路径并同步 actress_mappings / actress_overrides；
     * 唯一/最后路径失效时保留原记录与原 sitePaths，不删除不置空。
     */
    suspend fun pruneDeadSitePath(
        actressPath: String,
        siteId: String,
        deadPath: String
    ): Boolean {
        val cleanSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val cleanDead = normalizeActressSitePath(deadPath)
        if (cleanDead.isBlank()) return false
        var changed = false
        transactionRunner.run {
            val entity = resolveEntityForSelfHeal(actressPath, cleanSite, cleanDead) ?: return@run
            val model = entity.toModel()
            val livePaths = model.pathsForSite(cleanSite)
            if (cleanDead !in livePaths || livePaths.size <= 1) return@run
            val nextSitePaths = normalizeSitePathsMap(model.sitePaths).toMutableMap()
            val nextAliases = model.siteAliasPaths
                .mapValues { (_, list) -> list.toMutableList() }
                .toMutableMap()
            val nextRetired = model.retiredPaths.toMutableSet()
            nextRetired += cleanDead
            val currentPrimary = normalizeActressSitePath(nextSitePaths[cleanSite].orEmpty())
            var promotedPath = ""
            if (currentPrimary == cleanDead) {
                promotedPath = livePaths.firstOrNull { it != cleanDead }.orEmpty()
                if (promotedPath.isNotBlank()) nextSitePaths[cleanSite] = promotedPath
            }
            nextAliases[cleanSite]?.removeAll { normalizeActressSitePath(it) == cleanDead }
            val normalizedAliases = normalizeSiteAliasMap(nextAliases, nextSitePaths, nextRetired)
            val candidate = entity.copy(
                sitePathsJson = encodeSitePaths(nextSitePaths),
                siteAliasPathsJson = encodeSiteAliasPaths(normalizedAliases),
                retiredPathsJson = encodeRetiredPaths(nextRetired)
            )
            if (candidate != entity) {
                dao.upsert(candidate)
                changed = true
                if (promotedPath.isNotBlank()) {
                    syncSitePathInMappingsAndOverrides(cleanSite, cleanDead, promotedPath)
                }
            }
        }
        return changed
    }

    /** 自愈场景 B：301/302 重定向后旧路径入墓碑，落地路径收敛为首选并同步映射/覆盖 */
    suspend fun convergeRedirectedSitePath(
        actressPath: String,
        siteId: String,
        requestedPath: String,
        finalPath: String
    ): Boolean {
        val cleanSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val cleanRequested = normalizeActressSitePath(requestedPath)
        val cleanFinal = normalizeActressSitePath(finalPath)
        if (cleanRequested.isBlank() || cleanFinal.isBlank() || cleanRequested == cleanFinal) return false
        var changed = false
        transactionRunner.run {
            val entity = resolveEntityForSelfHeal(actressPath, cleanSite, cleanRequested) ?: return@run
            val model = entity.toModel()
            val livePaths = model.pathsForSite(cleanSite)
            if (cleanRequested !in livePaths) return@run
            val nextSitePaths = normalizeSitePathsMap(model.sitePaths).toMutableMap()
            val nextAliases = model.siteAliasPaths
                .mapValues { (_, list) -> list.toMutableList() }
                .toMutableMap()
            val nextRetired = model.retiredPaths.toMutableSet()
            nextRetired.remove(cleanFinal)
            nextRetired += cleanRequested
            nextSitePaths[cleanSite] = cleanFinal
            val bucket = nextAliases.getOrPut(cleanSite) { mutableListOf() }
            bucket.removeAll { normalizeActressSitePath(it) == cleanRequested }
            if (cleanFinal !in bucket.map(::normalizeActressSitePath)) bucket += cleanFinal
            val normalizedAliases = normalizeSiteAliasMap(nextAliases, nextSitePaths, nextRetired)
            val candidate = entity.copy(
                sitePathsJson = encodeSitePaths(nextSitePaths),
                siteAliasPathsJson = encodeSiteAliasPaths(normalizedAliases),
                retiredPathsJson = encodeRetiredPaths(nextRetired)
            )
            if (candidate != entity) {
                dao.upsert(candidate)
                changed = true
                syncSitePathInMappingsAndOverrides(cleanSite, cleanRequested, cleanFinal)
            }
        }
        return changed
    }

    /** 自愈场景 C：将非空首选路径晋升为 sitePaths[siteId]，原首选保留为别名 */
    suspend fun promotePreferredSitePath(
        actressPath: String,
        siteId: String,
        preferredPath: String
    ): Boolean {
        val cleanSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        val cleanPreferred = normalizeActressSitePath(preferredPath)
        if (cleanPreferred.isBlank()) return false
        var changed = false
        transactionRunner.run {
            val entity = resolveEntityForSelfHeal(actressPath, cleanSite, cleanPreferred) ?: return@run
            val model = entity.toModel()
            val livePaths = model.pathsForSite(cleanSite)
            if (cleanPreferred !in livePaths) return@run
            val nextSitePaths = normalizeSitePathsMap(model.sitePaths).toMutableMap()
            val oldPrimary = normalizeActressSitePath(nextSitePaths[cleanSite].orEmpty())
            if (oldPrimary == cleanPreferred) return@run
            nextSitePaths[cleanSite] = cleanPreferred
            val nextAliases = model.siteAliasPaths
                .mapValues { (_, list) -> list.toMutableList() }
                .toMutableMap()
            val bucket = nextAliases.getOrPut(cleanSite) { mutableListOf() }
            if (oldPrimary.isNotBlank() && bucket.none { normalizeActressSitePath(it) == oldPrimary }) {
                bucket += oldPrimary
            }
            if (bucket.none { normalizeActressSitePath(it) == cleanPreferred }) bucket += cleanPreferred
            val normalizedAliases = normalizeSiteAliasMap(nextAliases, nextSitePaths, model.retiredPaths)
            val candidate = entity.copy(
                sitePathsJson = encodeSitePaths(nextSitePaths),
                siteAliasPathsJson = encodeSiteAliasPaths(normalizedAliases)
            )
            if (candidate != entity) {
                dao.upsert(candidate)
                changed = true
                if (oldPrimary.isNotBlank()) {
                    syncSitePathInMappingsAndOverrides(cleanSite, oldPrimary, cleanPreferred)
                }
            }
        }
        return changed
    }

    private suspend fun resolveEntityForSelfHeal(
        actressPath: String,
        siteId: String,
        pathHint: String
    ): FollowedActressEntity? {
        val cleanActressPath = normalizeActressSitePath(actressPath)
        return dao.get(actressPath)
            ?: cleanActressPath.takeIf { it.isNotBlank() && it != actressPath }?.let { dao.get(it) }
            ?: dao.getAll().firstOrNull { entity ->
                val model = entity.toModel()
                model.pathsForSite(siteId).contains(pathHint) ||
                    normalizeActressSitePath(entity.path) == cleanActressPath
            }
    }

    private suspend fun syncSitePathInMappingsAndOverrides(
        siteId: String,
        oldPath: String,
        newPath: String
    ) {
        if (oldPath.isBlank() || newPath.isBlank() || oldPath == newPath) return
        val cleanSite = siteId.trim().ifBlank { DEFAULT_SITE_ID }
        actressMappingDao?.findAllBySitePath(oldPath)?.forEach { entity ->
            val updated = entity.copy(
                site123avPath = if (cleanSite == DEFAULT_SITE_ID && entity.site123avPath == oldPath) newPath else entity.site123avPath,
                siteLtxPath = if (cleanSite == LTXJAV_SITE_ID && entity.siteLtxPath == oldPath) newPath else entity.siteLtxPath
            )
            if (updated != entity) actressMappingDao.upsert(updated)
        }
        actressOverrideDao?.findAllBySitePath(oldPath)?.forEach { entity ->
            val updated = entity.copy(
                site123avPath = if (cleanSite == DEFAULT_SITE_ID && entity.site123avPath == oldPath) newPath else entity.site123avPath,
                siteLtxPath = if (cleanSite == LTXJAV_SITE_ID && entity.siteLtxPath == oldPath) newPath else entity.siteLtxPath
            )
            if (updated != entity) actressOverrideDao.upsert(updated)
        }
    }

    private fun selectPreferredAvatar(existingUrl: String, incomingUrl: String): String =
        selectPreferredActressAvatar(
            existingUrl = existingUrl,
            incomingUrl = incomingUrl,
            ltxBaseUrl = ltxBaseUrlProvider(),
            onEvictLtxAvatar = onEvictLtxAvatar
        )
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
        retiredPaths = retiredSet
    )
}
