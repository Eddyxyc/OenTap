package com.oentap.ledger.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PreferenceFilesTest {
    @get:Rule val prefs = TemporaryFolder()

    @Test fun migratesEveryRegisteredFileOnceAndKeepsLaterEdits() {
        for (name in PreferenceFiles.names) {
            val previous = LegacyNames.previous(name)
            val source = prefs.newFile("$previous.xml").apply { writeText("旧设置") }
            assertEquals(name, PreferenceFiles.migrateFile(prefs.root, name))
            val current = prefs.root.resolve("$name.xml")
            assertFalse(source.exists())
            assertEquals("旧设置", current.readText())
            current.writeText("新设置")
            assertEquals(name, PreferenceFiles.migrateFile(prefs.root, name))
            assertEquals("新设置", current.readText())
        }
    }

    @Test fun recoversLastCommittedWriteWhenOldFileIsIncomplete() {
        val name = PreferenceFiles.SETTINGS
        val previous = LegacyNames.previous(name)
        val incomplete = prefs.newFile("$previous.xml").apply { writeText("<map>") }
        val backup = prefs.newFile("$previous.xml.bak").apply { writeText("<map/>") }
        assertEquals(name, PreferenceFiles.migrateFile(prefs.root, name))
        assertEquals("<map/>", prefs.root.resolve("$name.xml").readText())
        assertFalse(incomplete.exists())
        assertFalse(backup.exists())
    }

    @Test fun leavesCurrentBackupForAndroidToRecoverBeforeReadingOldNames() {
        val name = PreferenceFiles.LOCK
        val previous = prefs.newFile("${LegacyNames.previous(name)}.xml")
        val backup = prefs.newFile("$name.xml.bak").apply { writeText("最新设置") }
        assertEquals(name, PreferenceFiles.migrateFile(prefs.root, name))
        assertFalse(prefs.root.resolve("$name.xml").exists())
        assertTrue(previous.exists())
        assertEquals("最新设置", backup.readText())
    }

    @Test fun neverOverwritesCurrentPreferencesWithStaleData() {
        val name = PreferenceFiles.TRANSFER
        prefs.newFile("${LegacyNames.previous(name)}.xml.bak").writeText("旧设置")
        val current = prefs.newFile("$name.xml").apply { writeText("新设置") }
        assertEquals(name, PreferenceFiles.migrateFile(prefs.root, name))
        assertEquals("新设置", current.readText())
    }
}
