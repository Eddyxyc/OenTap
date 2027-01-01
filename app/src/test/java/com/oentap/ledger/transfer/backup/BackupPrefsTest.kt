package com.oentap.ledger.transfer.backup

import com.google.gson.GsonBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupPrefsTest {
    @Test fun readsEarlyMinifiedPreferencesAndWritesStableNames() {
        val gson = GsonBuilder().create()
        val bytes = """{
            "format":"oentap-backup","version":9,
            "preferences":[{"a":"xxjz_settings","b":[
                {"a":"scheme","b":"boolean","c":"true"},
                {"a":"tags","b":"string_set","d":["A","B"]}
            ]}]
        }""".toByteArray()
        val pref = BackupParser.parse(bytes, gson).preferences.single()
        assertEquals("xxjz_settings", pref.name)
        assertEquals(BackupPreferenceEntry("scheme", "boolean", "true"), pref.entries.first())
        assertEquals(listOf("A", "B"), pref.entries.last().strings)
        val exported = gson.toJsonTree(pref).asJsonObject
        assertTrue(exported.has("name"))
        assertEquals("scheme", exported.getAsJsonArray("entries")[0].asJsonObject["key"].asString)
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
        val spec = BackupPrefs.specs.single { it.name == "xxjz_transfer" }
        assertTrue(spec.allows("export_img_mode"))
        assertTrue(spec.allows("backup_max_count"))
        assertTrue(spec.allows("backup_auto_manage"))
        assertFalse(spec.allows("backup_dir_uri"))
        assertFalse(spec.allows("last_backup_file"))
        assertFalse(spec.allows("export_last_path"))
    }

    @Test fun autoPreferencesSkipPendingAndPermissionState() {
        val spec = BackupPrefs.specs.single { it.name == "xxjz_auto" }
        assertTrue(spec.allows("auto_enabled"))
        assertTrue(spec.allows("auto_default_account"))
        assertFalse(spec.allows("auto_pending_confirm"))
        assertFalse(spec.allows("auto_pending_confirm_package"))
        assertFalse(spec.allows("auto_pending_existing_id"))
        assertFalse(spec.allows("auto_requested_notifications"))
    }

    @Test fun sensitiveAndDeviceBoundPreferenceFilesAreNotBackedUp() {
        val names = BackupPrefs.specs.map { it.name }
        assertFalse("xxjz_webdav" in names)
        assertFalse("xxjz_lock" in names)
        assertFalse("xxjz_widget" in names)
        assertTrue("xxjz_settings" in names)
        assertTrue("search_history" in names)
        assertTrue("xxjz_extra" in names)
    }
}
