package com.av123.video.data.repository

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
 * - [path] 为主站路径（兼作 Room 主键）
 * - [primarySiteId] 为首次关注来源站
 * - [japaneseName] 为归一化日文原名，供跨站匹配判断关注状态
 * - [sitePaths] 记录各站点已映射的个人页路径（如 `{"123av": "/cn/actresses/...", "ltxjav": "/idol/..."}`）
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
    val hasUnreadUpdate: Boolean = false
) {
    fun pathForSite(siteId: String): String? =
        sitePaths[siteId]?.takeIf { it.isNotBlank() }
            ?: if (primarySiteId == siteId && path.isNotBlank()) path else null

    fun matches(
        targetPath: String,
        targetJapaneseName: String = "",
        targetName: String = ""
    ): Boolean {
        if (targetPath.isNotBlank()) {
            if (path == targetPath || sitePaths.values.any { it == targetPath }) return true
            val targetSlug = extractActressSlugFromPath(targetPath)
            val targetIsLtx = targetPath.startsWith("/idol/", ignoreCase = true) ||
                targetPath.startsWith("/ja/idol/", ignoreCase = true)
            if (!targetSlug.isNullOrBlank() && !targetIsLtx) {
                val ownMatchesSlug = !path.startsWith("/idol/", ignoreCase = true) &&
                    extractActressSlugFromPath(path)?.equals(targetSlug, ignoreCase = true) == true
                val siteMatchesSlug = sitePaths.entries.any { (site, sitePath) ->
                    site != "ltxjav" &&
                        extractActressSlugFromPath(sitePath)?.equals(targetSlug, ignoreCase = true) == true
                }
                if (ownMatchesSlug || siteMatchesSlug) return true
            }
        }
        return matchesActressCrossSite(
            sourceName = name,
            sourceJapaneseName = japaneseName,
            sourceSlug = extractActressSlugFromPath(path).orEmpty(),
            candidateName = targetName,
            candidateJapaneseName = targetJapaneseName,
            candidateSlug = extractActressSlugFromPath(targetPath).orEmpty(),
            singleCandidateInSearch = false
        )
    }
}

private val SitePathsSerializer = MapSerializer(String.serializer(), String.serializer())
private val VideosSerializer = ListSerializer(Video.serializer())

/** 关注女演员仓库：双站统一关注列表、跨站关注态查询、关注/取关、分组管理与作品缓存 */
class FollowedActressRepository(
    private val dao: FollowedActressDao,
    private val groupDao: FollowedActressGroupDao? = null,
    private val feedDao: FollowedActressFeedDao? = null,
    private val ltxBaseUrlProvider: () -> String = { "" },
    private val onEvictLtxAvatar: (String) -> Unit = {},
    private val transactionRunner: DbTransactionRunner = DbTransactionRunner.Direct,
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
        val existing = findExisting(actress.path, normalizedJa, actress.name)

        val mergedPaths = linkedMapOf<String, String>()
        existing?.let { mergedPaths.putAll(decodeSitePaths(it.sitePathsJson)) }
        mergedPaths.putAll(actress.sitePaths)
        if (actress.path.isNotBlank()) {
            mergedPaths[sourceSite] = actress.path
        }

        val targetPkPath = existing?.path?.takeIf { it.isNotBlank() } ?: actress.path
        val preferredAvatar = selectPreferredAvatar(
            existingUrl = existing?.avatarUrl.orEmpty(),
            incomingUrl = actress.avatarUrl.trim()
        )
        dao.upsert(
            FollowedActressEntity(
                path = targetPkPath,
                name = actress.name.ifBlank { existing?.name.orEmpty() },
                avatarUrl = preferredAvatar,
                meta = actress.meta.ifBlank { existing?.meta.orEmpty() },
                followedAt = existing?.followedAt ?: System.currentTimeMillis(),
                primarySiteId = existing?.primarySiteId?.ifBlank { sourceSite } ?: sourceSite,
                japaneseName = displayJa.ifBlank { existing?.japaneseName.orEmpty() },
                sitePathsJson = encodeSitePaths(mergedPaths),
                hasUnreadUpdate = existing?.hasUnreadUpdate ?: actress.hasUnreadUpdate
            )
        )
        return targetPkPath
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
        if (targetPath.isBlank()) return
        val existing = findExisting(path, japaneseName, name) ?: return
        val paths = decodeSitePaths(existing.sitePathsJson).toMutableMap()
        val cleanTargetJa = targetJapaneseName.trim().takeIf {
            it.isNotBlank() && hasJapaneseScript(it)
        }?.let(::normalizeJapaneseDisplayName).orEmpty()
        // 显示名择优：带括号/别名的一侧信息更全，不能被对端只给主名的结果覆盖掉。
        // （匹配用的归一化 key 早已拆开，这里的括号只影响界面展示。）
        val nextJa = when {
            cleanTargetJa.isBlank() -> existing.japaneseName
            cleanTargetJa.hasAliasSuffix() || !existing.japaneseName.hasAliasSuffix() -> cleanTargetJa
            else -> existing.japaneseName
        }
        if (paths[targetSiteId] == targetPath && existing.japaneseName == nextJa) return
        paths[targetSiteId] = targetPath
        dao.upsert(
            existing.copy(
                japaneseName = nextJa,
                sitePathsJson = encodeSitePaths(paths)
            )
        )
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
        return dao.get(path)
            ?: normalizedJa.takeIf { it.isNotBlank() }?.let { dao.getByJapaneseName(it) }
            ?: dao.getAll().firstOrNull { it.toModel().matches(path, normalizedJa, name) }
    }

    private fun selectPreferredAvatar(existingUrl: String, incomingUrl: String): String {
        val ltxBase = ltxBaseUrlProvider()
        val incomingIsLocal = ActressAvatarStore.isLocalFileAvatarUrl(incomingUrl)
        val existingIsLocal = ActressAvatarStore.isLocalFileAvatarUrl(existingUrl)
        val incomingIs123 = isPreferred123ActressAvatarUrl(incomingUrl, ltxBase)
        val existingIs123 = isPreferred123ActressAvatarUrl(existingUrl, ltxBase)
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
                    isLtxActressAvatarUrl(existingUrl, ltxBase)
                ) {
                    onEvictLtxAvatar(existingUrl)
                }
                incomingUrl
            }
            existingIs123 -> {
                if (incomingUrl != existingUrl && isLtxActressAvatarUrl(incomingUrl, ltxBase)) {
                    onEvictLtxAvatar(incomingUrl)
                }
                existingUrl
            }
            else -> incomingUrl
        }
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
    val decodedPaths = decodeSitePaths(sitePathsJson).toMutableMap()
    val primary = primarySiteId.ifBlank { DEFAULT_SITE_ID }
    if (path.isNotBlank() && !decodedPaths.containsKey(primary)) {
        decodedPaths[primary] = path
    }
    return FollowedActress(
        path = path,
        name = name,
        avatarUrl = avatarUrl,
        meta = meta,
        followedAt = followedAt,
        primarySiteId = primary,
        japaneseName = japaneseName,
        sitePaths = decodedPaths,
        hasUnreadUpdate = hasUnreadUpdate
    )
}
