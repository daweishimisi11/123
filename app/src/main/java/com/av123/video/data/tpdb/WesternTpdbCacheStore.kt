package com.av123.video.data.tpdb

import com.av123.video.data.db.AppJson
import kotlinx.serialization.Serializable
import java.io.File
import java.text.Normalizer
import java.util.Locale

@Serializable
data class WesternTpdbPositiveEntry(
    val id: String = "",
    val slug: String = "",
    val name: String = "",
    val avatarUrl: String = "",
    val gender: String = "",
    val age: String = "",
    val height: String = "",
    val measurements: String = "",
    val cup: String = "",
    val debut: String = "",
    val nationality: String = "",
    val aliases: List<String> = emptyList(),
    val bio: String = "",
    val cachedAtMs: Long = 0L
) {
    fun toCandidate(): TpdbPerformerCandidate = TpdbPerformerCandidate(
        id = id,
        slug = slug,
        name = name,
        avatarUrl = avatarUrl,
        age = age,
        height = height,
        measurements = measurements,
        cup = cup,
        debut = debut,
        nationality = nationality,
        aliases = aliases,
        bio = bio,
        gender = gender
    )

    val genderClass: TpdbGender
        get() = classifyTpdbGender(gender)
}

@Serializable
private data class WesternTpdbNegativeEntry(
    val expiresAtMs: Long
)

@Serializable
private data class WesternTpdbCacheSnapshot(
    val positives: Map<String, WesternTpdbPositiveEntry> = emptyMap(),
    val negatives: Map<String, WesternTpdbNegativeEntry> = emptyMap()
)

sealed interface WesternTpdbCacheLookup {
    data class Hit(val entry: WesternTpdbPositiveEntry) : WesternTpdbCacheLookup
    data object NegativeHit : WesternTpdbCacheLookup
    data object Miss : WesternTpdbCacheLookup
}

/**
 * 独立空间 WESTERN 模式 TPDB 缓存：
 * - 正缓存永久保留（含头像与性别分类）；
 * - 负缓存默认 21 天冷却（符合 14–30 天窗口），避免重复请求无结果创作者；
 * - 独立 JSON 文件落盘，零 Room 表结构改动，完全不与 `videohub.db` 串扰。
 */
class WesternTpdbCacheStore(
    private val persistFile: File? = null,
    private val negativeTtlMs: Long = DEFAULT_NEGATIVE_TTL_MS,
    private val clockMs: () -> Long = System::currentTimeMillis
) {
    private val positives = LinkedHashMap<String, WesternTpdbPositiveEntry>()
    private val negatives = LinkedHashMap<String, WesternTpdbNegativeEntry>()
    /** 内存中维护的规范名/别名 -> 正缓存主键索引，避免同一创作者以别名出现时重复联网查询 */
    private val aliasIndex = HashMap<String, String>()
    private var loaded = persistFile == null

    @Synchronized
    fun lookup(rawName: String): WesternTpdbCacheLookup {
        ensureLoadedLocked()
        val key = normalizeWesternCreatorKey(rawName)
        if (key.isBlank()) return WesternTpdbCacheLookup.Miss
        positives[key]?.let { return WesternTpdbCacheLookup.Hit(it) }
        aliasIndex[key]?.let { primaryKey ->
            positives[primaryKey]?.let { return WesternTpdbCacheLookup.Hit(it) }
        }
        val neg = negatives[key]
        if (neg != null) {
            if (clockMs() < neg.expiresAtMs) {
                return WesternTpdbCacheLookup.NegativeHit
            }
            negatives.remove(key)
            persistLocked()
        }
        return WesternTpdbCacheLookup.Miss
    }

    @Synchronized
    fun putPositive(rawName: String, candidate: TpdbPerformerCandidate) {
        ensureLoadedLocked()
        val key = normalizeWesternCreatorKey(rawName)
        if (key.isBlank()) return
        val entry = WesternTpdbPositiveEntry(
            id = candidate.id,
            slug = candidate.slug,
            name = candidate.name,
            avatarUrl = candidate.avatarUrl,
            gender = candidate.gender,
            age = candidate.age,
            height = candidate.height,
            measurements = candidate.measurements,
            cup = candidate.cup,
            debut = candidate.debut,
            nationality = candidate.nationality,
            aliases = candidate.aliases,
            bio = candidate.bio,
            cachedAtMs = clockMs()
        )
        positives[key] = entry
        negatives.remove(key)
        rebuildAliasIndexLocked()
        persistLocked()
    }

    @Synchronized
    fun putNegative(rawName: String, ttlMs: Long = negativeTtlMs) {
        ensureLoadedLocked()
        val key = normalizeWesternCreatorKey(rawName)
        if (key.isBlank()) return
        if (positives.containsKey(key) || aliasIndex.containsKey(key)) return
        val safeTtl = ttlMs.coerceIn(MIN_NEGATIVE_TTL_MS, MAX_NEGATIVE_TTL_MS)
        negatives[key] = WesternTpdbNegativeEntry(expiresAtMs = clockMs() + safeTtl)
        persistLocked()
    }

    @Synchronized
    fun remove(rawName: String) {
        ensureLoadedLocked()
        val key = normalizeWesternCreatorKey(rawName)
        if (key.isBlank()) return
        val resolvedPrimary = aliasIndex[key]
        val removedPos = positives.remove(key) != null ||
            (resolvedPrimary != null && positives.remove(resolvedPrimary) != null)
        val removedNeg = negatives.remove(key) != null
        if (removedPos) {
            rebuildAliasIndexLocked()
        }
        if (removedPos || removedNeg) {
            persistLocked()
        }
    }

    @Synchronized
    fun clear() {
        loaded = true
        positives.clear()
        negatives.clear()
        aliasIndex.clear()
        persistFile?.let { file ->
            runCatching { if (file.exists()) file.delete() }
        }
    }

    private fun rebuildAliasIndexLocked() {
        aliasIndex.clear()
        positives.forEach { (primaryKey, entry) ->
            val canonical = normalizeWesternCreatorKey(entry.name)
            if (canonical.isNotBlank() && canonical != primaryKey) {
                aliasIndex.putIfAbsent(canonical, primaryKey)
            }
            entry.aliases.forEach { alias ->
                val aliasKey = normalizeWesternCreatorKey(alias)
                if (aliasKey.isNotBlank() && aliasKey != primaryKey) {
                    aliasIndex.putIfAbsent(aliasKey, primaryKey)
                }
            }
        }
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        val file = persistFile ?: return
        if (!file.isFile || file.length() <= 0L) return
        val snapshot = runCatching {
            AppJson.decodeFromString(WesternTpdbCacheSnapshot.serializer(), file.readText())
        }.getOrNull() ?: return
        positives.clear()
        positives.putAll(snapshot.positives)
        rebuildAliasIndexLocked()
        negatives.clear()
        val now = clockMs()
        snapshot.negatives.forEach { (key, entry) ->
            if (now < entry.expiresAtMs) negatives[key] = entry
        }
    }

    private fun persistLocked() {
        val target = persistFile ?: return
        runCatching {
            target.parentFile?.let { parent -> if (!parent.exists()) parent.mkdirs() }
            val json = AppJson.encodeToString(
                WesternTpdbCacheSnapshot.serializer(),
                WesternTpdbCacheSnapshot(
                    positives = positives.toMap(),
                    negatives = negatives.toMap()
                )
            )
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(json)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    companion object {
        const val MIN_NEGATIVE_TTL_MS = 14L * 24L * 60L * 60L * 1_000L
        const val DEFAULT_NEGATIVE_TTL_MS = 21L * 24L * 60L * 60L * 1_000L
        const val MAX_NEGATIVE_TTL_MS = 30L * 24L * 60L * 60L * 1_000L

        private val COLLAPSE_WHITESPACE = Regex("""\s+""")

        fun normalizeWesternCreatorKey(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isBlank()) return ""
            return Normalizer.normalize(trimmed, Normalizer.Form.NFKC)
                .replace(COLLAPSE_WHITESPACE, " ")
                .trim()
                .lowercase(Locale.ROOT)
        }
    }
}
