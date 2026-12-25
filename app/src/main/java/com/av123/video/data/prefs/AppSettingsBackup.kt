package com.av123.video.data.prefs

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.serialization.Serializable

/**
 * DataStore 偏好值的类型安全序列化表示。
 *
 * 直接从 `Preferences.asMap()` 自动导出/合并导入，后续新增任意普通设置项（`KEY_*`）
 * 均会自动随备份生效，无需再手动维护字段映射清单或字段计数。
 */
@Serializable
enum class BackupPrefType {
    BOOLEAN,
    INT,
    LONG,
    FLOAT,
    DOUBLE,
    STRING,
    STRING_SET
}

@Serializable
data class BackupPrefValue(
    val type: BackupPrefType,
    val value: String = "",
    val values: List<String> = emptyList()
)

/**
 * 单独隔离的密钥备份结构：仅当用户主动勾选「导出密钥 / 导入密钥」时读写。
 */
@Serializable
data class BackupSecrets(
    val tpdbApiToken: String = ""
)

/** 将 DataStore 原始偏好映射编码为可序列化备份 Map，自动跳过受排除键（密钥/历史遗留键）。 */
fun encodePreferencesBackup(
    prefs: Preferences,
    excludedKeyNames: Set<String>
): Map<String, BackupPrefValue> = buildMap {
    prefs.asMap().forEach { (key, rawValue) ->
        if (key.name in excludedKeyNames) return@forEach
        val encoded = encodePrefValue(rawValue) ?: return@forEach
        put(key.name, encoded)
    }
}

/** 仅按排除集合统计可随非密钥设置备份导出的 DataStore 条目数量。 */
fun countExportablePreferences(
    prefs: Preferences,
    excludedKeyNames: Set<String>
): Int = prefs.asMap().count { (key, rawValue) ->
    key.name !in excludedKeyNames && encodePrefValue(rawValue) != null
}

/**
 * 将备份中的原始偏好 Map 合并写入 [MutablePreferences]：
 * - 始终跳过 [excludedKeyNames]（防止手工篡改 JSON 绕过密钥隔离）；
 * - 跳过无法解析的非法数值/布尔值，保持本机原值不受影响；
 * - 未出现在备份中的新版本设置项保持本机当前值不变（合并语义）。
 */
fun applyPreferencesBackup(
    target: MutablePreferences,
    entries: Map<String, BackupPrefValue>,
    excludedKeyNames: Set<String>
): Int {
    var applied = 0
    entries.forEach { (name, entry) ->
        val cleanName = name.trim()
        if (cleanName.isBlank() || cleanName in excludedKeyNames) return@forEach
        if (applyPrefEntry(target, cleanName, entry)) {
            applied++
        }
    }
    return applied
}

private fun encodePrefValue(value: Any?): BackupPrefValue? = when (value) {
    is Boolean -> BackupPrefValue(BackupPrefType.BOOLEAN, value.toString())
    is Int -> BackupPrefValue(BackupPrefType.INT, value.toString())
    is Long -> BackupPrefValue(BackupPrefType.LONG, value.toString())
    is Float -> if (value.isFinite()) BackupPrefValue(BackupPrefType.FLOAT, value.toString()) else null
    is Double -> if (value.isFinite()) BackupPrefValue(BackupPrefType.DOUBLE, value.toString()) else null
    is String -> BackupPrefValue(BackupPrefType.STRING, value)
    is Set<*> -> {
        val strings = value.filterIsInstance<String>()
        if (strings.size == value.size) {
            BackupPrefValue(BackupPrefType.STRING_SET, values = strings.sorted())
        } else {
            null
        }
    }
    else -> null
}

private fun applyPrefEntry(
    target: MutablePreferences,
    name: String,
    entry: BackupPrefValue
): Boolean = when (entry.type) {
    BackupPrefType.BOOLEAN -> {
        val parsed = entry.value.trim().lowercase().toBooleanStrictOrNull() ?: return false
        target[booleanPreferencesKey(name)] = parsed
        true
    }
    BackupPrefType.INT -> {
        val parsed = entry.value.trim().toIntOrNull() ?: return false
        target[intPreferencesKey(name)] = parsed
        true
    }
    BackupPrefType.LONG -> {
        val parsed = entry.value.trim().toLongOrNull() ?: return false
        target[longPreferencesKey(name)] = parsed
        true
    }
    BackupPrefType.FLOAT -> {
        val parsed = entry.value.trim().toFloatOrNull()?.takeIf { it.isFinite() } ?: return false
        target[floatPreferencesKey(name)] = parsed
        true
    }
    BackupPrefType.DOUBLE -> {
        val parsed = entry.value.trim().toDoubleOrNull()?.takeIf { it.isFinite() } ?: return false
        target[doublePreferencesKey(name)] = parsed
        true
    }
    BackupPrefType.STRING -> {
        target[stringPreferencesKey(name)] = entry.value
        true
    }
    BackupPrefType.STRING_SET -> {
        target[stringSetPreferencesKey(name)] = entry.values.toSet()
        true
    }
}
