package com.av123.video.data.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceModelsTest {

    @Test
    fun defaultWorkspace_keepsLegacyDatabaseAndNamespace() {
        assertEquals("videohub.db", workspaceDatabaseName(null))
        assertEquals("videohub.db", workspaceDatabaseName(""))
        assertEquals("videohub.db", workspaceDatabaseName("  "))
        assertEquals("videohub.db", workspaceDatabaseName(DEFAULT_WORKSPACE_ID))
        assertEquals("workspace_default", workspaceCacheNamespace(" default "))
        assertTrue(DefaultWorkspace.isDefault)
        assertEquals("default", DefaultWorkspace.id)
        assertEquals("videohub.db", DefaultWorkspace.databaseName)
        assertEquals(listOf("123", "LTX"), DefaultWorkspace.siteBadges)
    }

    @Test
    fun extensionWorkspace_usesIsolatedDatabaseFile() {
        val workspace = Workspace(id = "space_b")
        assertFalse(workspace.isDefault)
        assertEquals("workspace_space_b.db", workspace.databaseName)
        assertEquals("workspace_space_b", workspace.cacheNamespace)
        assertEquals("workspace_space_c.db", workspaceDatabaseName(" space_c "))
        assertEquals("space_c", normalizeWorkspaceId(" space_c "))
    }
}
