package com.av123.video.ui.util

import android.content.pm.PackageManager
import org.junit.Assert.assertEquals
import org.junit.Test

class LauncherIconManagerTest {

    @Test
    fun `resolveActiveLauncherIcon returns default when all components use manifest default`() {
        val active = resolveActiveLauncherIcon { PackageManager.COMPONENT_ENABLED_STATE_DEFAULT }
        assertEquals(LauncherIconStyle.BERRY, active)
    }

    @Test
    fun `resolveActiveLauncherIcon returns explicitly enabled optional style`() {
        val active = resolveActiveLauncherIcon { style ->
            when (style) {
                LauncherIconStyle.BERRY -> PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                LauncherIconStyle.SAKURA -> PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            }
        }
        assertEquals(LauncherIconStyle.SAKURA, active)
    }

    @Test
    fun `resolveActiveLauncherIcon prefers enabled non-default if default is still enabled`() {
        val active = resolveActiveLauncherIcon { style ->
            when (style) {
                LauncherIconStyle.BERRY -> PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                LauncherIconStyle.SAKURA -> PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            }
        }
        assertEquals(LauncherIconStyle.SAKURA, active)
    }

    @Test
    fun `buildLauncherIconUpdates enables target before disabling others`() {
        val updates = buildLauncherIconUpdates(LauncherIconStyle.SAKURA)
        assertEquals(
            listOf(
                LauncherIconStyle.SAKURA to PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                LauncherIconStyle.BERRY to PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            ),
            updates
        )
    }
}
