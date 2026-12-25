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
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.isLtxActressAvatarUrl
import com.av123.video.data.source.isPreferred123ActressAvatarUrl
import com.av123.video.data.source.normalizeJapaneseDisplayName
import com.av123.video.data.source.normalizeJapaneseKana
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.builtins.ListSerializer

private val VideosSerializer = ListSerializer(Video.serializer())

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

    /** 复用已共享的热 StateFlow 派生关注计数，避免新增 Room 失效监听 */
    val actressCount: Flow<Int> =
        actresses.map { it.size }.distinctUntilChanged()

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
                retiredPathsJson = encodeRetiredPaths(retired),
                lastUpdatedAt = existing?.lastUpdatedAt ?: actress.lastUpdatedAt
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
        name: String = "",
        updatedAtMs: Long = System.currentTimeMillis()
    ) {
        transactionRunner.run {
            val existing = findExisting(path, japaneseName, name) ?: return@run
            if (hasUpdate) {
                val nextUpdatedAt = maxOf(
                    updatedAtMs,
                    existing.lastUpdatedAt + 1L,
                    existing.followedAt + 1L
                )
                if (!existing.hasUnreadUpdate || existing.lastUpdatedAt != nextUpdatedAt) {
                    dao.upsert(
                        existing.copy(
                            hasUnreadUpdate = true,
                            lastUpdatedAt = nextUpdatedAt
                        )
                    )
                }
            } else if (existing.hasUnreadUpdate) {
                dao.updateUnreadFlag(existing.path, false)
            }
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

    suspend fun clearUnreadUpdates(targets: List<FollowedActress>) {
        val unreadTargets = targets.filter { it.hasUnreadUpdate }
        if (unreadTargets.isEmpty()) return
        transactionRunner.run {
            unreadTargets.forEach { target ->
                val existing = findExisting(target.path, target.japaneseName, target.name)
                if (existing != null && existing.hasUnreadUpdate) {
                    dao.updateUnreadFlag(existing.path, false)
                }
            }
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
