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
            """["/data/user/0/com.cxincx.xxjz/files/images/20240102_120000.jpg"]"""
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
    }
}
