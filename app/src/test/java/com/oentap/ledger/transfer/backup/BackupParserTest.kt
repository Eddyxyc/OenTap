package com.oentap.ledger.transfer.backup

import com.google.gson.GsonBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupParserTest {
    private val gson = GsonBuilder().serializeNulls().create()

    @Test fun parsesCurrentJsonAndIgnoresExplicitNullLists() {
        val raw = "{\"format\":\"oentap-backup\",\"version\":9,\"config\":null,\"details\":null,\"accounts\":[{\"id\":1,\"name\":\"现金\"}]}"
        val snapshot = BackupParser.parse(raw.toByteArray(), gson)
        assertEquals(9, snapshot.version)
        assertTrue(snapshot.details.isEmpty())
        assertTrue(snapshot.deletedDetails.isEmpty())
        assertEquals(listOf("现金"), snapshot.accounts.map { it.name })
    }

    @Test fun parsesZipContainer() {
        val raw = "{\"format\":\"oentap-backup\",\"version\":8,\"details\":[{\"id\":5,\"amount\":12.5}]}"
        val zip = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { out ->
                out.putNextEntry(ZipEntry("data.json"))
                out.write(raw.toByteArray())
                out.closeEntry()
                out.putNextEntry(ZipEntry("photo/a.jpg"))
                out.write(byteArrayOf(1, 2, 3))
                out.closeEntry()
            }
        }.toByteArray()
        val snapshot = BackupParser.parse(zip, gson)
        assertEquals(8, snapshot.version)
        assertEquals(12.5, snapshot.details.single().amount, 0.0)
    }

    @Test fun rejectsMissingInvalidFutureOrForeignVersions() {
        val missing = "{\"format\":\"oentap-backup\"}".toByteArray()
        assertTrue(assertThrows(IllegalStateException::class.java) { BackupParser.parse(missing, gson) }
            .message.orEmpty().contains("版本"))
        val invalid = "{\"format\":\"oentap-backup\",\"version\":0}".toByteArray()
        assertThrows(IllegalStateException::class.java) { BackupParser.parse(invalid, gson) }
        val future = "{\"format\":\"oentap-backup\",\"version\":99}".toByteArray()
        assertTrue(assertThrows(IllegalStateException::class.java) { BackupParser.parse(future, gson) }
            .message.orEmpty().contains("高于"))
        val foreign = "{\"format\":\"other\",\"version\":1}".toByteArray()
        assertThrows(IllegalStateException::class.java) { BackupParser.parse(foreign, gson) }
    }

    @Test fun recognizesOenTapBackupsAndListsLchOnlyForImport() {
        assertEquals(".oentapbak", LocalBackupStore.EXT)
        assertTrue(LocalBackupStore.isBackupFile("OenTap_1.OENTAPBAK"))
        assertTrue(LocalBackupStore.isBackupFile("data.json"))
        assertFalse(LocalBackupStore.isBackupFile("data.oentapbak.tmp"))
        assertFalse(LocalBackupStore.isBackupFile("data.lch"))
        assertTrue(LocalBackupStore.isListedFile("data.lch"))
    }

    @Test fun rejectsZipWithoutDataJson() {
        val zip = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { out ->
                out.putNextEntry(ZipEntry("photo/a.jpg"))
                out.write(byteArrayOf(1))
                out.closeEntry()
            }
        }.toByteArray()
        assertTrue(assertThrows(IllegalStateException::class.java) { BackupParser.parse(zip, gson) }
            .message.orEmpty().contains("缺少 data.json"))
    }
}
