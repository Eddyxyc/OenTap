package com.oentap.ledger.auto

import com.oentap.ledger.auto.parser.ParsedDetail
import com.oentap.ledger.auto.parser.ParserModel
import com.oentap.ledger.data.entity.AutoDraftEntity
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.main.entry.MultiAccountEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoDuplicatesTest {
    private fun payment() = ParserModel("招商银行").apply {
        account = "招商银行(1234)"
        shop = "南街超市"
        entity = ParsedDetail(47.21, 1_000_000L)
    }

    @Test fun handlesRoundingAndTheOneMinuteBoundary() {
        val second = payment().apply {
            entity.amount = 47.20999999
            entity.time += 60_000L
            account = "招行（1234）"
        }
        assertTrue(AutoDuplicates.sameSource(payment(), second))
        second.entity.time++
        assertFalse(AutoDuplicates.sameSource(payment(), second))
        assertFalse(AutoDuplicates.sameSource(payment(), payment().apply { entity.amount = 47.22 }))
    }

    @Test fun keepsDifferentPurchasesInTheQueue() {
        val first = payment()
        listOf(
            payment().apply { account = "招商银行(4321)" },
            payment().apply { account = "建设银行(1234)" },
            payment().apply { account = "现金" },
            payment().apply { shop = "北街超市" },
            payment().apply { currencyCode = "USD" },
            payment().apply { entity.detailType = DetailEntity.TYPE_INCOME }
        ).forEach { assertFalse(AutoDuplicates.sameSource(first, it)) }
        assertFalse(AutoDuplicates.sameSource(payment().apply { account = "现金" }, payment().apply { account = "微信" }))
    }

    @Test fun keepsBothSidesOfTransfersAndTheBookDistinct() {
        val first = payment().apply {
            entity.detailType = DetailEntity.TYPE_TRANSFER
            account2 = "工商银行(9876)"
            selection = DetailEntity(bookId = 2L)
        }
        val other = payment().apply {
            entity.detailType = DetailEntity.TYPE_TRANSFER
            account2 = "工商银行(9875)"
            selection = DetailEntity(bookId = 3L)
        }
        assertFalse(AutoDuplicates.sameSource(first, other))
        other.account2 = first.account2
        assertFalse(AutoDuplicates.sameSource(first, other))
        other.selection = null
        assertTrue(AutoDuplicates.sameSource(first, other))
    }

    @Test fun replayRequiresBothSmsIdAndReceiptTime() {
        val first = payment().apply { smsId = 21L; smsReceivedAt = 123L }
        val other = payment().apply { smsId = 21L; smsReceivedAt = 123L; entity.time += 600_000L }
        assertTrue(AutoDuplicates.sameSource(first, other))
        other.smsReceivedAt++
        assertFalse(AutoDuplicates.sameSource(first, other))
    }

    @Test fun previousDraftRestoresSelectionAndFillsMissingAmountsAndTime() {
        val draft = AutoDraftEntity(time = 12345, model = """{
            "data":{"entity":{},"account":"测试银行(9999)"},"amount":36.30,
            "selection":{"bookId":2,"itemTypeName":"夜宵","accountId":1}
        }""")
        val restored = requireNotNull(AutoPipeline.decodeDraft(draft)?.data)
        assertEquals(36.30, restored.entity.amount, 0.001)
        assertEquals(12345L, restored.entity.time)
        assertEquals("夜宵", restored.selection?.itemTypeName)
        assertEquals(2L, restored.selection?.bookId)
        assertNull(restored.selectedAccounts)
        assertEquals("测试银行(9999)", restored.account)
    }

    @Test fun roundTripsPhotoSplitCurrencyAndReplacementAcrossHosts() {
        val original = payment().apply {
            draftId = 35L
            selectedCurrency = 1
            selection = DetailEntity(bookId = 4, img = "bill.png")
            selectedAccounts = listOf(MultiAccountEntry(5, 17.21), MultiAccountEntry(6, 30.0))
            acceptedDuplicateId = 14
            replaceVersions = mapOf(14L to 52L, 15L to 53L)
        }
        val restored = requireNotNull(AutoPipeline.decodeModel(AutoPipeline.encodeModel(original)))
        assertEquals(original.selectedAccounts, restored.selectedAccounts)
        assertEquals(original.selectedCurrency, restored.selectedCurrency)
        assertEquals(original.selection?.img, restored.selection?.img)
        assertEquals(original.draftId, restored.draftId)
        assertEquals(original.acceptedDuplicateId, restored.acceptedDuplicateId)
        assertEquals(original.replaceVersions, restored.replaceVersions)
    }
}
