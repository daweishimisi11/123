package com.av123.video.data.workspace

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceTest {

    @Test
    fun defaultWorkspace_keepsExistingDatabaseName() {
        assertEquals("videohub.db", workspaceDatabaseFileName(DEFAULT_WORKSPACE_ID))
        assertEquals("videohub.db", workspaceDatabaseFileName(" default "))
        assertEquals("videohub.db", workspaceDatabaseFileName(null))
        assertEquals("videohub.db", workspaceDatabaseFileName(""))
        assertEquals("videohub.db", workspaceDatabaseFileName("   "))
    }

    @Test
    fun extensionWorkspace_usesWorkspacePrefixForDbAndNamespace() {
        assertEquals("workspace_space_b.db", workspaceDatabaseFileName("space_b"))
        assertEquals("workspace_space_c.db", workspaceDatabaseFileName("space_c"))
        assertEquals("workspace_space_b", workspaceNamespacePrefix("space_b"))
        assertEquals("workspace_default", workspaceNamespacePrefix(DEFAULT_WORKSPACE_ID))
    }

    @Test
    fun normalizeWorkspaceId_stripsUnsafePathAndRegionCharacters() {
        val normalized = normalizeWorkspaceId(" ../日本 space/b ")
        assertFalse(normalized.contains('/'))
        assertFalse(normalized.contains('\\'))
        assertFalse(normalized.contains('.'))
        assertTrue(normalized.isNotBlank())
        assertNotEqualsDefaultDb(normalized)

        assertEquals(DEFAULT_WORKSPACE_ID, normalizeWorkspaceId("../"))
        assertEquals("space-b_1", normalizeWorkspaceId("space-b 1"))
    }

    @Test
    fun workspaceBackupFileName_usesNeutralWorkspaceNamespace() {
        val date = LocalDate.of(2026, 12, 24)
        assertEquals(
            "workspace_default_backup-2026-12-24.json",
            workspaceBackupFileName(DEFAULT_WORKSPACE_ID, date)
        )
        assertEquals(
            "workspace_space_b_backup-2026-12-24.json",
            workspaceBackupFileName("space_b", date)
        )
    }

    private fun assertNotEqualsDefaultDb(normalized: String) {
        assertTrue(workspaceDatabaseFileName(normalized) != DEFAULT_WORKSPACE_DATABASE_NAME)
    }
}
