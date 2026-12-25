package com.av123.video.data.prefs

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSettingsBackupTest {

    @Test
    fun `encode and apply preferences round-trip all supported types and exclude secrets`() {
        val boolKey = booleanPreferencesKey("future_bool_flag")
        val intKey = intPreferencesKey("future_int_count")
        val longKey = longPreferencesKey("future_long_limit")
        val floatKey = floatPreferencesKey("future_float_ratio")
        val doubleKey = doublePreferencesKey("future_double_scale")
        val stringKey = stringPreferencesKey("future_string_value")
        val setKey = stringSetPreferencesKey("future_string_set")
        val tokenKey = stringPreferencesKey("tpdb_api_token")
        val legacyKey = stringPreferencesKey("cache_budget_preset")

        val source = mutablePreferencesOf(
            boolKey to true,
            intKey to 42,
            longKey to 9_999_999_999L,
            floatKey to 1.5f,
            doubleKey to 3.25,
            stringKey to "ltxjav",
            setKey to setOf("b", "a"),
            tokenKey to "super-secret-token",
            legacyKey to "GB_2"
        )

        val excluded = SettingsStore.BACKUP_EXCLUDED_PREF_KEY_NAMES
        val encoded = encodePreferencesBackup(source, excluded)

        assertEquals(7, encoded.size)
        assertFalse(encoded.containsKey("tpdb_api_token"))
        assertFalse(encoded.containsKey("cache_budget_preset"))

        val target = mutablePreferencesOf(tokenKey to "local-token")
        val tampered = encoded + mapOf(
            "tpdb_api_token" to BackupPrefValue(BackupPrefType.STRING, "evil-token"),
            "cache_budget_preset" to BackupPrefValue(BackupPrefType.STRING, "GB_8")
        )
        val applied = applyPreferencesBackup(target, tampered, excluded)

        assertEquals(7, applied)
        assertEquals(true, target[boolKey])
        assertEquals(42, target[intKey])
        assertEquals(9_999_999_999L, target[longKey])
        assertEquals(1.5f, target[floatKey])
        assertEquals(3.25, target[doubleKey])
        assertEquals("ltxjav", target[stringKey])
        assertEquals(setOf("a", "b"), target[setKey])
        assertEquals("local-token", target[tokenKey])
        assertNull(target[legacyKey])
    }

    @Test
    fun `applyPreferencesBackup skips malformed values and preserves existing keys`() {
        val intKey = intPreferencesKey("image_cache_limit_mb")
        val floatKey = floatPreferencesKey("progress_bar_actress_avatar_border_dp")
        val boolKey = booleanPreferencesKey("dynamic_color")
        val untouchedKey = booleanPreferencesKey("new_v99_setting")
        val target = mutablePreferencesOf(
            intKey to 256,
            floatKey to 0.5f,
            boolKey to true,
            untouchedKey to true
        )

        val applied = applyPreferencesBackup(
            target = target,
            entries = mapOf(
                "image_cache_limit_mb" to BackupPrefValue(BackupPrefType.INT, "not-a-number"),
                "progress_bar_actress_avatar_border_dp" to BackupPrefValue(BackupPrefType.FLOAT, "NaN"),
                "dynamic_color" to BackupPrefValue(BackupPrefType.BOOLEAN, "maybe")
            ),
            excludedKeyNames = SettingsStore.BACKUP_EXCLUDED_PREF_KEY_NAMES
        )

        assertEquals(0, applied)
        assertEquals(256, target[intKey])
        assertEquals(0.5f, target[floatKey])
        assertEquals(true, target[boolKey])
        assertEquals(true, target[untouchedKey])
    }

    @Test
    fun `all secret-like preference keys in SettingsStore are excluded from settings backup`() {
        val secretHints = listOf("token", "secret", "password", "cookie", "credential")
        val discoveredKeys = SettingsStore::class.java.declaredFields
            .filter { Preferences.Key::class.java.isAssignableFrom(it.type) }
            .map { field ->
                field.isAccessible = true
                (field.get(null) as Preferences.Key<*>).name
            }

        assertTrue("未发现 SettingsStore 中的任何 Preferences.Key", discoveredKeys.size >= 30)
        val unexcludedSecrets = discoveredKeys.filter { name ->
            val lower = name.lowercase()
            secretHints.any { lower.contains(it) } && name !in SettingsStore.SECRET_PREF_KEY_NAMES
        }
        assertEquals("发现未加入 SECRET_PREF_KEY_NAMES 的敏感偏好键", emptyList<String>(), unexcludedSecrets)
    }
}
