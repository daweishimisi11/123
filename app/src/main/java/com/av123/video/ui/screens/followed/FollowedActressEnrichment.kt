package com.av123.video.ui.screens.followed

import com.av123.video.data.db.ActressMappingEntity
import com.av123.video.data.db.ActressOverrideEntity
import com.av123.video.data.model.DEFAULT_SITE_ID
import com.av123.video.data.model.Video
import com.av123.video.data.model.isUsableAvatarUrl
import com.av123.video.data.repository.FollowedActress
import com.av123.video.data.repository.normalizeActressSitePath
import com.av123.video.data.repository.resolveOverrideAvatarUrl
import com.av123.video.data.source.LTXJAV_SITE_ID
import com.av123.video.data.source.VideoCodeNormalizer
import com.av123.video.data.source.extractActressSlugFromPath
import com.av123.video.data.source.extractEnglishActressKeys
import com.av123.video.data.source.extractJapaneseActressKeys
import com.av123.video.data.source.hasJapaneseScript
import com.av123.video.data.source.isDefaultClusterSite
import com.av123.video.data.source.isPreferred123ActressAvatarUrl
import com.av123.video.data.source.normalizeActressMatchKey
import com.av123.video.data.source.normalizeJapaneseDisplayName
import com.av123.video.data.source.normalizeJapaneseKana

internal fun extractNewVideos(previous: List<Video>, current: List<Video>): List<Video> {
    if (current.isEmpty()) return emptyList()
    if (previous.isEmpty()) return current
    val prevIds = previous.mapTo(HashSet()) { it.id }
    val prevCodes = previous.mapNotNullTo(HashSet()) { video ->
        VideoCodeNormalizer.normalizeCode(video.code.ifBlank { video.id }).takeIf { it.isNotBlank() }
    }
    return current.filter { video ->
        if (video.id in prevIds) return@filter false
        val code = VideoCodeNormalizer.normalizeCode(video.code.ifBlank { video.id })
        code.isBlank() || code !in prevCodes
    }
}

internal fun hasNewVideos(previous: List<Video>, current: List<Video>): Boolean =
    extractNewVideos(previous, current).isNotEmpty()

internal fun enrichFollowedActressesFromLocalCache(
    list: List<FollowedActress>,
    overrides: List<ActressOverrideEntity>,
    mappings: List<ActressMappingEntity>,
    ltxBaseUrl: String
): List<FollowedActress> {
    if (list.isEmpty()) return list
    if (overrides.isEmpty() && mappings.isEmpty()) return list

    val overrideIndex = OverrideLookupIndex.build(overrides)
    val mappingIndex = MappingLookupIndex.build(mappings)

    return list.map { actress ->
        val matchedOverride = overrideIndex.findMatch(actress)
        val matchedMapping = mappingIndex.findMatch(actress)
        if (matchedOverride == null && matchedMapping == null) return@map actress

        val customJa = matchedOverride?.customJapaneseName?.trim()
            ?.takeIf { hasJapaneseScript(it) }
            ?.let(::normalizeJapaneseKana)
            .orEmpty()
        val existingJa = actress.japaneseName.trim()
            .takeIf { hasJapaneseScript(it) }
            ?.let(::normalizeJapaneseKana)
            .orEmpty()
        val tpdbJa = matchedOverride?.tpdbJapaneseName?.trim()
            ?.takeIf { hasJapaneseScript(it) }
            ?.let(::normalizeJapaneseKana)
            .orEmpty()
        val mappingJa = matchedMapping?.let { mapping ->
            val jaDisplay = mapping.japaneseDisplayName.trim()
            if (jaDisplay.isNotBlank() && hasJapaneseScript(jaDisplay)) {
                normalizeJapaneseDisplayName(jaDisplay)
            } else {
                val display = mapping.displayName.trim()
                val normJa = mapping.normalizedJapaneseName.trim()
                when {
                    display.isNotBlank() && hasJapaneseScript(display) &&
                        (normJa.isBlank() || normalizeActressMatchKey(display) == normJa) ->
                        normalizeJapaneseDisplayName(display)
                    // 不再把匹配 key 当显示名：宁可留空，退化为英文单行
                    else -> ""
                }
            }
        }.orEmpty()

        val resolvedJa = customJa
            .ifBlank { existingJa }
            .ifBlank { tpdbJa }
            .ifBlank { mappingJa }

        val nextPaths = actress.sitePaths.toMutableMap()
        val nextAliases = actress.siteAliasPaths
            .mapValues { (_, paths) -> paths.toMutableList() }
            .toMutableMap()
        val retired = actress.retiredPaths.mapTo(HashSet()) { normalizeActressSitePath(it) }

        fun mergePath(siteId: String, rawPath: String?) {
            val clean = normalizeActressSitePath(rawPath.orEmpty())
            if (clean.isBlank() || clean in retired) return
            val currentPrimary = normalizeActressSitePath(nextPaths[siteId].orEmpty())
            if (currentPrimary.isBlank()) {
                nextPaths[siteId] = clean
            }
            val bucket = nextAliases.getOrPut(siteId) { mutableListOf() }
            if (bucket.none { normalizeActressSitePath(it) == clean }) {
                bucket += clean
            }
        }

        mergePath(DEFAULT_SITE_ID, matchedOverride?.site123avPath)
        mergePath(LTXJAV_SITE_ID, matchedOverride?.siteLtxPath)
        if (matchedMapping != null && !matchedMapping.isNegativeHit) {
            mergePath(DEFAULT_SITE_ID, matchedMapping.site123avPath)
            mergePath(LTXJAV_SITE_ID, matchedMapping.siteLtxPath)
        }
        val normalizedAliases = nextAliases
            .filterValues { it.isNotEmpty() }
            .mapValues { (_, paths) -> paths.toList() }

        val resolvedAvatar = resolveOverrideAvatarUrl(
            baseAvatarUrl = actress.avatarUrl,
            override = matchedOverride,
            ltxBaseUrl = ltxBaseUrl,
            preferTpdbOverBase = actress.primarySiteId.isNotBlank() &&
                !isDefaultClusterSite(actress.primarySiteId)
        ).let { afterOverride ->
            val mappingAvatar = matchedMapping?.avatarUrl.orEmpty()
            if (!isPreferred123ActressAvatarUrl(afterOverride, ltxBaseUrl) &&
                isUsableAvatarUrl(mappingAvatar) &&
                isPreferred123ActressAvatarUrl(mappingAvatar, ltxBaseUrl) &&
                matchedOverride?.customAvatarUrl.isNullOrBlank()
            ) {
                mappingAvatar
            } else {
                afterOverride
            }
        }

        if (resolvedJa == actress.japaneseName &&
            nextPaths == actress.sitePaths &&
            normalizedAliases == actress.siteAliasPaths &&
            resolvedAvatar == actress.avatarUrl
        ) {
            actress
        } else {
            actress.copy(
                japaneseName = resolvedJa,
                sitePaths = nextPaths,
                siteAliasPaths = normalizedAliases,
                avatarUrl = resolvedAvatar
            )
        }
    }
}

private class OverrideLookupIndex private constructor(
    private val byPath: Map<String, ActressOverrideEntity>,
    private val bySlug123: Map<String, ActressOverrideEntity>,
    private val byJaKey: Map<String, ActressOverrideEntity>,
    private val byEnKey: Map<String, List<ActressOverrideEntity>>
) {
    fun findMatch(actress: FollowedActress): ActressOverrideEntity? {
        if (byPath.isEmpty() && bySlug123.isEmpty() && byJaKey.isEmpty() && byEnKey.isEmpty()) return null
        val paths = collectActressPaths(actress)
        val slugs123 = collect123Slugs(paths)
        paths.firstNotNullOfOrNull { byPath[it] }?.let { return it }
        if (slugs123.isNotEmpty()) {
            slugs123.firstNotNullOfOrNull { bySlug123[it] }?.let { return it }
        }
        val jaKeys = buildSet {
            addAll(extractJapaneseActressKeys(actress.japaneseName))
            addAll(extractJapaneseActressKeys(actress.name))
        }
        if (jaKeys.isNotEmpty()) {
            jaKeys.firstNotNullOfOrNull { byJaKey[it] }?.let { return it }
        }
        val enKeys = extractEnglishActressKeys(actress.name).filter { it.count { ch -> ch == ' ' } + 1 >= 2 }
        if (enKeys.isNotEmpty()) {
            for (enKey in enKeys) {
                val candidates = byEnKey[enKey] ?: continue
                candidates.firstOrNull { ov ->
                    jaKeys.isEmpty() || ov.normalizedJapaneseName.isBlank() || ov.normalizedJapaneseName in jaKeys
                }?.let { return it }
            }
        }
        return null
    }

    companion object {
        fun build(overrides: List<ActressOverrideEntity>): OverrideLookupIndex {
            if (overrides.isEmpty()) {
                return OverrideLookupIndex(emptyMap(), emptyMap(), emptyMap(), emptyMap())
            }
            val byPath = HashMap<String, ActressOverrideEntity>(overrides.size * 2)
            val bySlug123 = HashMap<String, ActressOverrideEntity>(overrides.size)
            val byJaKey = HashMap<String, ActressOverrideEntity>(overrides.size)
            val byEnKey = HashMap<String, MutableList<ActressOverrideEntity>>(overrides.size)
            for (ov in overrides) {
                if (ov.site123avPath.isNotBlank()) {
                    byPath.putIfAbsent(ov.site123avPath, ov)
                    extractActressSlugFromPath(ov.site123avPath)?.lowercase()?.let { slug ->
                        bySlug123.putIfAbsent(slug, ov)
                    }
                }
                if (ov.siteLtxPath.isNotBlank()) {
                    byPath.putIfAbsent(ov.siteLtxPath, ov)
                }
                if (ov.normalizedJapaneseName.isNotBlank()) {
                    byJaKey.putIfAbsent(ov.normalizedJapaneseName, ov)
                }
                if (ov.normalizedEnglishKey.isNotBlank()) {
                    byEnKey.getOrPut(ov.normalizedEnglishKey) { mutableListOf() }.add(ov)
                }
            }
            return OverrideLookupIndex(byPath, bySlug123, byJaKey, byEnKey)
        }
    }
}

private class MappingLookupIndex private constructor(
    private val byPath: Map<String, ActressMappingEntity>,
    private val bySlug123: Map<String, ActressMappingEntity>,
    private val byJaKey: Map<String, ActressMappingEntity>,
    private val byEnKey: Map<String, List<ActressMappingEntity>>
) {
    fun findMatch(actress: FollowedActress): ActressMappingEntity? {
        if (byPath.isEmpty() && bySlug123.isEmpty() && byJaKey.isEmpty() && byEnKey.isEmpty()) return null
        val paths = collectActressPaths(actress)
        val slugs123 = collect123Slugs(paths)
        paths.firstNotNullOfOrNull { byPath[it] }?.let { return it }
        if (slugs123.isNotEmpty()) {
            slugs123.firstNotNullOfOrNull { bySlug123[it] }?.let { return it }
        }
        val jaKeys = buildSet {
            addAll(extractJapaneseActressKeys(actress.japaneseName))
            addAll(extractJapaneseActressKeys(actress.name))
        }
        if (jaKeys.isNotEmpty()) {
            jaKeys.firstNotNullOfOrNull { byJaKey[it] }?.let { return it }
        }
        val enKeys = extractEnglishActressKeys(actress.name).filter { it.count { ch -> ch == ' ' } + 1 >= 2 }
        if (enKeys.isNotEmpty()) {
            for (enKey in enKeys) {
                val candidates = byEnKey[enKey] ?: continue
                candidates.firstOrNull { m ->
                    jaKeys.isEmpty() || m.normalizedJapaneseName.isBlank() || m.normalizedJapaneseName in jaKeys
                }?.let { return it }
            }
        }
        return null
    }

    companion object {
        fun build(mappings: List<ActressMappingEntity>): MappingLookupIndex {
            if (mappings.isEmpty()) {
                return MappingLookupIndex(emptyMap(), emptyMap(), emptyMap(), emptyMap())
            }
            val byPath = HashMap<String, ActressMappingEntity>(mappings.size * 2)
            val bySlug123 = HashMap<String, ActressMappingEntity>(mappings.size)
            val byJaKey = HashMap<String, ActressMappingEntity>(mappings.size)
            val byEnKey = HashMap<String, MutableList<ActressMappingEntity>>(mappings.size)
            for (m in mappings) {
                if (m.isNegativeHit && m.normalizedJapaneseName.isBlank()) continue
                if (m.site123avPath.isNotBlank()) {
                    byPath.putIfAbsent(m.site123avPath, m)
                    extractActressSlugFromPath(m.site123avPath)?.lowercase()?.let { slug ->
                        bySlug123.putIfAbsent(slug, m)
                    }
                }
                if (m.siteLtxPath.isNotBlank()) {
                    byPath.putIfAbsent(m.siteLtxPath, m)
                }
                if (m.normalizedJapaneseName.isNotBlank()) {
                    byJaKey.putIfAbsent(m.normalizedJapaneseName, m)
                }
                if (m.normalizedEnglishKey.isNotBlank()) {
                    byEnKey.getOrPut(m.normalizedEnglishKey) { mutableListOf() }.add(m)
                }
            }
            return MappingLookupIndex(byPath, bySlug123, byJaKey, byEnKey)
        }
    }
}

private fun collectActressPaths(actress: FollowedActress): Set<String> = actress.allLivePaths()

private fun collect123Slugs(paths: Set<String>): Set<String> = buildSet {
    paths.forEach { p ->
        if (!p.startsWith("/idol/", ignoreCase = true) && !p.startsWith("/ja/idol/", ignoreCase = true)) {
            extractActressSlugFromPath(p)?.lowercase()?.let(::add)
        }
    }
}
