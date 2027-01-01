package com.oentap.ledger.transfer.backup

import com.google.gson.GsonBuilder
import com.oentap.ledger.app.LegacyNames
import com.oentap.ledger.app.PreferenceFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupPrefsTest {
    @Test fun readsEarlyMinifiedPreferencesAndWritesStableNames() {
        val gson = GsonBuilder().create()
        val bytes = """{
            "format":"oentap-backup","version":9,
            "preferences":[{"a":"${LegacyNames.previous(PreferenceFiles.SETTINGS)}","b":[
                {"a":"scheme","b":"boolean","c":"true"},
                {"a":"tags","b":"string_set","d":["A","B"]}
            ]}]
        }""".toByteArray()
        val pref = BackupParser.parse(bytes, gson).preferences.single()
        assertEquals("oentap_settings", pref.name)
        assertEquals(BackupPreferenceEntry("scheme", "boolean", "true"), pref.entries.first())
        assertEquals(listOf("A", "B"), pref.entries.last().strings)
        val exported = gson.toJsonTree(pref).asJsonObject
        assertTrue(exported.has("name"))
        assertEquals("scheme", exported.getAsJsonArray("entries")[0].asJsonObject["key"].asString)
    }

    @Test fun currentPreferenceWinsOverOldNameAndThemeSurvivesBackup() {
        val old = BackupPreference(LegacyNames.previous(PreferenceFiles.SETTINGS))
        val accent = BackupPreferenceEntry("theme_accent", "string", "teal")
        val current = BackupPreference(PreferenceFiles.SETTINGS, listOf(accent))
        val lock = BackupPreference(LegacyNames.previous(PreferenceFiles.LOCK))
        assertEquals(listOf(current), BackupPrefs.normalize(listOf(current, old, lock)))
    }

    @Test fun preservesPreferenceTypesAndSortsKeys() {
        val spec = BackupPrefs.Spec("test")
        val encoded = BackupPrefs.encodeEntries(
            linkedMapOf(
                "z_string" to "food",
                "flag" to true,
                "count" to 7,
                "time" to 123456789012L,
                "ratio" to 1.5f,
                "tags" to linkedSetOf("b", "a")
            ), spec
        )
        assertEquals(listOf("count", "flag", "ratio", "tags", "time", "z_string"), encoded.map { it.key })
        assertEquals("int", encoded.first { it.key == "count" }.type)
        assertEquals("boolean", encoded.first { it.key == "flag" }.type)
        assertEquals("string_set", encoded.first { it.key == "tags" }.type)
        assertEquals(listOf("a", "b"), encoded.first { it.key == "tags" }.strings)
        assertEquals("long", encoded.first { it.key == "time" }.type)

        val json = GsonBuilder().serializeNulls().create().toJson(BackupPreference("test", encoded))
        val restored = GsonBuilder().create().fromJson(json, BackupPreference::class.java)
        assertEquals(encoded, restored.entries)
    }

    @Test fun transferBackupOnlyKeepsPortableSettings() {
        val spec = BackupPrefs.specs.single { it.name == PreferenceFiles.TRANSFER }
        assertTrue(spec.allows("export_img_mode"))
        assertTrue(spec.allows("backup_max_count"))
        assertTrue(spec.allows("backup_auto_manage"))
        assertFalse(spec.allows("backup_dir_uri"))
        assertFalse(spec.allows("last_backup_file"))
        assertFalse(spec.allows("export_last_path"))
    }

    @Test fun autoPreferencesSkipPendingAndPermissionState() {
        val spec = BackupPrefs.specs.single { it.name == PreferenceFiles.AUTO }
        assertTrue(spec.allows("auto_enabled"))
        assertTrue(spec.allows("auto_default_account"))
        assertFalse(spec.allows("auto_pending_confirm"))
        assertFalse(spec.allows("auto_pending_confirm_package"))
        assertFalse(spec.allows("auto_pending_existing_id"))
        assertFalse(spec.allows("auto_requested_notifications"))
    }

    @Test fun sensitiveAndDeviceBoundPreferenceFilesAreNotBackedUp() {
        val names = BackupPrefs.specs.map { it.name }
        assertFalse("oentap_webdav" in names)
        assertFalse(PreferenceFiles.LOCK in names)
        assertFalse(PreferenceFiles.WIDGET in names)
        assertTrue(PreferenceFiles.SETTINGS in names)
        assertTrue("search_history" in names)
        assertTrue(PreferenceFiles.EXTRA in names)
    }
}
