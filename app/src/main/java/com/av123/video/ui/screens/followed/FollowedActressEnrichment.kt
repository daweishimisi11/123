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
import com.av123.video.data.source.isPreferred123ActressAvatarUrl
import com.av123.video.data.source.normalizeActressMatchKey
import com.av123.video.data.source.normalizeJapaneseDisplayName
import com.av123.video.data.source.normalizeJapaneseKana

internal fun hasNewVideos(previous: List<Video>, current: List<Video>): Boolean {
    if (current.isEmpty()) return false
    if (previous.isEmpty()) return true
    val prevIds = previous.mapTo(HashSet()) { it.id }
    val prevCodes = previous.mapNotNullTo(HashSet()) { video ->
        VideoCodeNormalizer.normalizeCode(video.code.ifBlank { video.id }).takeIf { it.isNotBlank() }
    }
    return current.any { video ->
        if (video.id in prevIds) return@any false
        val code = VideoCodeNormalizer.normalizeCode(video.code.ifBlank { video.id })
        code.isBlank() || code !in prevCodes
    }
}

internal fun enrichFollowedActressesFromLocalCache(
    list: List<FollowedActress>,
    overrides: List<ActressOverrideEntity>,
    mappings: List<ActressMappingEntity>,
    ltxBaseUrl: String
): List<FollowedActress> {
    if (list.isEmpty()) return list
    if (overrides.isEmpty() && mappings.isEmpty()) return list

    return list.map { actress ->
        val matchedOverride = findMatchingOverride(actress, overrides)
        val matchedMapping = findMatchingMapping(actress, mappings)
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
            ltxBaseUrl = ltxBaseUrl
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

private fun findMatchingOverride(
    actress: FollowedActress,
    overrides: List<ActressOverrideEntity>
): ActressOverrideEntity? {
    if (overrides.isEmpty()) return null
    val paths = collectActressPaths(actress)
    val slugs123 = collect123Slugs(paths)
    overrides.firstOrNull { ov ->
        (ov.site123avPath.isNotBlank() && ov.site123avPath in paths) ||
            (ov.siteLtxPath.isNotBlank() && ov.siteLtxPath in paths)
    }?.let { return it }

    if (slugs123.isNotEmpty()) {
        overrides.firstOrNull { ov ->
            extractActressSlugFromPath(ov.site123avPath)?.lowercase() in slugs123
        }?.let { return it }
    }

    val jaKeys = buildSet {
        addAll(extractJapaneseActressKeys(actress.japaneseName))
        addAll(extractJapaneseActressKeys(actress.name))
    }
    if (jaKeys.isNotEmpty()) {
        overrides.firstOrNull { it.normalizedJapaneseName in jaKeys }?.let { return it }
    }

    val enKeys = extractEnglishActressKeys(actress.name).filter { it.count { ch -> ch == ' ' } + 1 >= 2 }
    if (enKeys.isNotEmpty()) {
        overrides.firstOrNull { ov ->
            ov.normalizedEnglishKey in enKeys &&
                (jaKeys.isEmpty() || ov.normalizedJapaneseName.isBlank() || ov.normalizedJapaneseName in jaKeys)
        }?.let { return it }
    }
    return null
}

private fun findMatchingMapping(
    actress: FollowedActress,
    mappings: List<ActressMappingEntity>
): ActressMappingEntity? {
    if (mappings.isEmpty()) return null
    val validMappings = mappings.filter { !it.isNegativeHit || it.normalizedJapaneseName.isNotBlank() }
    if (validMappings.isEmpty()) return null

    val paths = collectActressPaths(actress)
    val slugs123 = collect123Slugs(paths)
    validMappings.firstOrNull { m ->
        (m.site123avPath.isNotBlank() && m.site123avPath in paths) ||
            (m.siteLtxPath.isNotBlank() && m.siteLtxPath in paths)
    }?.let { return it }

    if (slugs123.isNotEmpty()) {
        validMappings.firstOrNull { m ->
            extractActressSlugFromPath(m.site123avPath)?.lowercase() in slugs123
        }?.let { return it }
    }

    val jaKeys = buildSet {
        addAll(extractJapaneseActressKeys(actress.japaneseName))
        addAll(extractJapaneseActressKeys(actress.name))
    }
    if (jaKeys.isNotEmpty()) {
        validMappings.firstOrNull { it.normalizedJapaneseName in jaKeys }?.let { return it }
    }

    val enKeys = extractEnglishActressKeys(actress.name).filter { it.count { ch -> ch == ' ' } + 1 >= 2 }
    if (enKeys.isNotEmpty()) {
        validMappings.firstOrNull { m ->
            m.normalizedEnglishKey in enKeys &&
                (jaKeys.isEmpty() || m.normalizedJapaneseName.isBlank() || m.normalizedJapaneseName in jaKeys)
        }?.let { return it }
    }
    return null
}

private fun collectActressPaths(actress: FollowedActress): Set<String> = actress.allLivePaths()

private fun collect123Slugs(paths: Set<String>): Set<String> = buildSet {
    paths.forEach { p ->
        if (!p.startsWith("/idol/", ignoreCase = true) && !p.startsWith("/ja/idol/", ignoreCase = true)) {
            extractActressSlugFromPath(p)?.lowercase()?.let(::add)
        }
    }
}
