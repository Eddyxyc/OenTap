package com.oentap.ledger.transfer.lch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LchPhotosTest {
    private fun preview(vararg images: String?): LchPreview {
        val details = images.mapIndexed { index, image ->
            LchRow(index + 10L, buildMap {
                put("accountBookId", 1L)
                if (image != null) put("img", image)
            })
        }
        return LchPreview("fingerprint", emptyMap(), mapOf(1L to details), 0)
    }

    @Test fun extractsLocalAndRemotePhotoReferences() {
        val data = preview(
            """{"s":["20240101_100000.jpg","https://example.com/a.jpg"]}""",
            """{"f1845s":["20240101_100000.jpg"]}""",
            """["/data/user/0/com.example.ledger/files/images/20240102_120000.jpg"]"""
        )
        assertEquals(listOf("20240101_100000.jpg", "20240102_120000.jpg"), data.localPhotoNames)
        assertEquals(1, data.remotePhotoCount)
        assertEquals(3, data.photoDetailCount)
        assertEquals(3, data.photoReferences.size)
    }

    @Test fun normalizesLocalBasenameAndRecognizesRemoteLinks() {
        assertTrue(LchPhotos.isRemote("https://example.com/a.jpg"))
        assertTrue(LchPhotos.isRemote("HTTP://example.com/a.jpg"))
        assertFalse(LchPhotos.isRemote("20240101_100000.jpg"))
        assertEquals("a.jpg", LchPhotos.localName("C:\\backup\\images\\a.jpg"))
        assertEquals("a.jpg", LchPhotos.localName("file/path/a.jpg"))
        assertNull(LchPhotos.localName("https://example.com/a.jpg"))
        assertNull(LchPhotos.localName(".."))
    }

    @Test fun recognizesCustomIconImageFiles() {
        assertTrue(LchPhotos.isLocalImage("/data/user/0/icon.jpg"))
        assertTrue(LchPhotos.isLocalImage("file:/storage/emulated/0/icon.PNG"))
        assertTrue(LchPhotos.isLocalImage("icon_123.webp"))
        assertFalse(LchPhotos.isLocalImage("Money"))
        assertFalse(LchPhotos.isLocalImage("iw7c_12"))
        assertFalse(LchPhotos.isLocalImage("ic_type_custom12"))
        assertFalse(LchPhotos.isLocalImage("https://example.com/icon.png"))
        assertFalse(LchPhotos.isLocalImage(null))
    }

    @Test fun previewCollectsCustomIconFilesForPhotoScanning() {
        val preview = LchPreview(
            "fingerprint",
            mapOf(
                "AccountEntity" to listOf(LchRow(1, mapOf("icon" to "/storage/icon_a.png"))),
                "TypeEntity" to listOf(LchRow(2, mapOf("icon" to "Food"))),
                "ItemTypeEntity" to listOf(LchRow(3, mapOf("icon" to "file:/storage/icon_b.jpg")))
            ),
            emptyMap(),
            0
        )
        assertEquals(setOf("icon_a.png", "icon_b.jpg"), preview.localPhotoNames.toSet())
        assertEquals(setOf("icon_a.png"), preview.imageNeeds.accounts)
        assertEquals(setOf("icon_b.jpg"), preview.imageNeeds.categories)
        assertTrue(preview.imageNeeds.bills.isEmpty())
        assertTrue(preview.photoReferences.isEmpty())
        assertEquals(0, preview.photoDetailCount)
    }

    @Test fun builtInIconsPlaceholdersAndRemotePhotosNeedNoPicker() {
        val data = preview(null, "", "[]", "0", "false", "null", """{"s":["null", " "]}""",
            "https://example.com/receipt.jpg").copy(rows = mapOf(
            "AccountEntity" to listOf(LchRow(1, mapOf("icon" to "Money"))),
            "TypeEntity" to listOf(LchRow(2, mapOf("icon" to "iw7c_12"))),
            "ItemTypeEntity" to listOf(LchRow(3, mapOf("icon" to "ic_type_custom12")))
        ))
        assertTrue(data.imageNeeds.names.isEmpty())
        assertEquals(1, data.remotePhotoCount)
        assertEquals(1, data.photoDetailCount)
    }

    @Test fun categoryOnlyCountsDistinctFilenamesFromBothLevels() {
        val data = preview().copy(rows = mapOf(
            "TypeEntity" to listOf(LchRow(1, mapOf("icon" to "file:food.png"))),
            "ItemTypeEntity" to listOf(LchRow(2, mapOf("icon" to "/local/food.png")))
        ))
        assertEquals(LchImageNeeds(categories = setOf("food.png")), data.imageNeeds)
        assertEquals(0, data.photoDetailCount)
    }

    @Test fun keepsLegacyDeletedAndRecurringPhotosWithoutDoubleCountingSharedFiles() {
        val legacy = LchRow(1, mapOf("img" to "[]", "photo" to "old.jpg"))
        val cycle = LchRow(2, mapOf("data" to """{"img":"cycle.jpg"}"""))
        val data = preview("/path/shared.png", "shared.png").copy(
            rows = mapOf(
                "CycleEntity" to listOf(cycle),
                "TypeEntity" to listOf(LchRow(3, mapOf("icon" to "file:shared.png")))
            ),
            deleted = 1,
            deletedBooks = mapOf(1L to listOf(legacy))
        )
        assertEquals(listOf("old.jpg"), data.detailPhotos[1L])
        assertEquals(listOf("cycle.jpg"), data.cyclePhotos[2L])
        assertEquals(setOf("shared.png", "old.jpg", "cycle.jpg"), data.imageNeeds.bills)
        assertEquals(3, data.imageNeeds.names.size)
        val pending = data.imageNeeds.excluding(setOf("old.jpg", "shared.png"))
        assertEquals(LchImageNeeds(bills = setOf("cycle.jpg")), pending)
        assertTrue(pending.excluding(setOf("cycle.jpg")).names.isEmpty())
    }

    @Test fun previewCollectsCustomBookCoverFiles() {
        val data = LchPreview(
            "fingerprint",
            mapOf(
                "AccountBookEntity" to listOf(
                    LchRow(1, mapOf("name" to "生存账本", "icon" to "20240101_100000.jpg")),
                    LchRow(2, mapOf("name" to "日常账本", "icon" to "home3"))
                )
            ),
            emptyMap(),
            0
        )
        assertEquals(setOf("20240101_100000.jpg"), data.imageNeeds.covers)
        assertEquals(setOf("20240101_100000.jpg"), data.localPhotoNames.toSet())
        assertTrue(data.imageNeeds.bills.isEmpty())
    }

    @Test fun mapsImportedBookCoverToCopiedFileAndFallsBackWhenMissing() {
        val source = "/storage/emulated/0/Android/data/com.cxincx.xxjz/files/images/20240101_100000.jpg"
        assertEquals("lch_abcdef123456_20240101_100000.jpg",
            LchPhotos.mappedBookIcon(source, "lch_abcdef123456_20240101_100000.jpg"))
        assertEquals("20240101_100000.jpg", LchPhotos.mappedBookIcon(source, null))
        assertEquals("https://example.com/cover.jpg",
            LchPhotos.mappedBookIcon(source, "https://example.com/cover.jpg"))
    }
}
