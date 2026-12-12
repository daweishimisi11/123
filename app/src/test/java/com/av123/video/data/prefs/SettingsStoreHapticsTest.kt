package com.av123.video.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 触感反馈开关的存储契约：
 * - 键缺省（老用户升级、首次安装）→ 保持开启，不改变既有手感
 * - 写入 false 后读回 false，写入 true 后读回 true
 *
 * `SettingsStore` 本体依赖 Android `Context`（`preferencesDataStore` 委托），JVM 单元测试
 * 无法实例化，故在 DataStore 层用与 `KEY_HAPTICS_ENABLED` 相同的键名（`haptics_enabled`）
 * 验证缺省回退与读写往返，另用 [AppSettings] 断言默认值。
 *
 * 注意：每个 DataStore 实例只写一次。Windows 上 datastore-core 的 FileStorage 用
 * `File.renameTo` 落盘，目标文件已存在时会失败（"Unable to rename ..."），故往返用例
 * 各自使用独立的临时目录。
 */
class SettingsStoreHapticsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val hapticsKey = booleanPreferencesKey("haptics_enabled")

    private fun newDataStore(folderName: String): DataStore<Preferences> {
        val file = File(tempFolder.newFolder(folderName), "app_settings.preferences_pb")
        return PreferenceDataStoreFactory.create(produceFile = { file })
    }

    @Test
    fun `missing key falls back to haptics enabled`() = runBlocking {
        val store = newDataStore("missing")

        val stored = store.data.first()[hapticsKey]

        assertTrue("缺省键应视为未写入", stored == null)
        assertTrue("缺省键必须回退为开启", stored ?: true)
        assertTrue("AppSettings 默认开启", AppSettings().hapticsEnabled)
    }

    @Test
    fun `setHapticsEnabled false round-trips back as false`() = runBlocking {
        val store = newDataStore("roundtrip_false")

        store.edit { it[hapticsKey] = false }

        assertFalse(store.data.first()[hapticsKey] ?: true)
    }

    @Test
    fun `setHapticsEnabled true round-trips back as true`() = runBlocking {
        val store = newDataStore("roundtrip_true")

        store.edit { it[hapticsKey] = true }

        assertTrue(store.data.first()[hapticsKey] ?: false)
    }
}
