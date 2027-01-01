package com.oentap.ledger.transfer.lch

import com.oentap.ledger.budget.cycle.CycleDetailModel
import com.oentap.ledger.detail.extra.InstallmentCustomCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

class LchConvertersTest {
    @Test fun parsesObjectBoxRelationAndBudgetIdLists() {
        assertEquals(listOf(1L, 2L, 3L), parseLchIds("[1]#[2]#[3]"))
        val row = LchRow(1, mapOf("tagIds" to listOf(4L, 5L)))
        assertEquals(listOf(4L, 5L), row.ids("tagIds"))
        row.addIds("tagIds", listOf(5L, 6L))
        assertEquals(listOf(4L, 5L, 6L), row.ids("tagIds"))
    }

    @Test fun convertsObfuscatedCycleDataAndRemapsEveryLocalId() {
        val source = """
            {
              "f1696a":"2024-01-02 03:04:05",
              "f1697b":0,
              "c":10,
              "d":20,
              "f1698e":30,
              "f1699f":31,
              "g":12.5,
              "f1700h":0,
              "f1701i":false,
              "img":"a.jpg",
              "f1702j":0,
              "f1703k":[40,41],
              "f1704l":"午饭",
              "f1705m":1,
              "f1706n":1.2,
              "f1707o":false,
              "f1708p":[50],
              "f1709q":12.5,
              "f1710r":0.5,
              "f1711s":false,
              "f1712t":false,
              "f1713u":60,
              "v":0.0,
              "f1714w":"{}",
              "f1715x":12.5,
              "f1716y":0.0
            }
        """.trimIndent()
        val converted = LchCycleDataConverter.convert(
            source = source,
            bookId = 99,
            mapId = { kind, oldId -> mapped(oldId, kind) },
            mapImage = { "mapped:$it" },
            fallbackTime = 1
        )
        assertNotNull(converted)
        val model = CycleDetailModel.from(converted)!!
        assertEquals(mapped(10, "type"), model.typeId)
        assertEquals(mapped(20, "itemType"), model.itemTypeId)
        assertEquals(mapped(30, "account"), model.accountId)
        assertEquals(mapped(31, "account"), model.account2Id)
        assertEquals(mapped(60, "shop"), model.shopId)
        assertEquals(listOf(mapped(40, "member"), mapped(41, "member")), model.memberIds)
        assertEquals(listOf(mapped(50, "tag")), model.tagIds)
        assertEquals(99L, model.bookId)
        assertEquals("午饭", model.remark)
        assertEquals("mapped:a.jpg", model.img)
        assertEquals(1.2, model.handlingFee, 0.0)
        assertFalse(model.outIncludeHandlingFee)
        assertEquals(0.5, model.interest, 0.0)
        assertEquals(
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse("2024-01-02 03:04:05")!!.time,
            model.time
        )
    }

    @Test fun supportsNewerObfuscatedCycleFieldNamesAndOldJsonDefaults() {
        val source = """
            {"f2499a":"2024-01-02 03:04:05","f2500b":1,"f2501e":3,"f2502f":4,
             "f2503h":0,"f2504i":true,"f2505j":0,"f2506k":[5],"f2507l":"备注",
             "f2508m":1,"f2509n":0.0,"f2510o":false,"f2511p":[6],"f2512q":8.0,
             "f2513r":0.0,"f2514s":false,"f2515t":false,"f2516u":7,"f2517w":"{}",
             "f2518x":8.0,"f2519y":0.0}
        """.trimIndent()
        val converted = LchCycleDataConverter.convert(
            source = source,
            bookId = 2,
            mapId = { _, oldId -> oldId + 100 },
            fallbackTime = 1
        )
        val model = CycleDetailModel.from(converted)!!
        assertEquals(1, model.detailType)
        assertEquals(103L, model.accountId)
        assertEquals(104L, model.account2Id)
        assertEquals(listOf(105L), model.memberIds)
        assertEquals(listOf(106L), model.tagIds)
        assertEquals(107L, model.shopId)
        assertFalse(model.outIncludeHandlingFee)
        assertTrue(CycleDetailModel.from("""{"detailType":0}""")!!.outIncludeHandlingFee)
    }

    @Test fun previewKeepsBooksThatOnlyHaveCycleOrOtherData() {
        val book = LchRow(1, mapOf("name" to "周期账本"))
        val cycle = LchRow(2, mapOf("bookId" to 1L))
        val preview = LchPreview(
            "fingerprint",
            mapOf("AccountBookEntity" to listOf(book), "CycleEntity" to listOf(cycle)),
            emptyMap(),
            0
        )
        assertEquals(listOf(1L), preview.sourceBookIds)
    }

    @Test fun readsCycleTemplateBookIdFromBothFieldNameSets() {
        assertEquals(8L, LchCycleDataConverter.bookId("""{"f2508m":8}"""))
        assertEquals(9L, LchCycleDataConverter.bookId("""{"f1705m":9}"""))
        assertEquals(0L, LchCycleDataConverter.bookId("""{"f2508m":0}"""))
        assertEquals(0L, LchCycleDataConverter.bookId(null))
    }

    @Test fun fallsBackToMinimalValidCycleTemplate() {
        val json = LchCycleDataConverter.fallback(bookId = 7, accountId = 5, time = 1234L)
        val model = CycleDetailModel.from(json)
        assertNotNull(model)
        assertEquals(7L, model!!.bookId)
        assertEquals(5L, model.accountId)
        assertEquals(1234L, model.time)
    }

    @Test fun sharedInstallmentCustomListJsonIsCompatible() {
        val json = """{"list":[{"index":0,"amount":2500.0,"fee":12.5}]}"""
        val items = InstallmentCustomCodec.fromJson(json)
        assertEquals(1, items.size)
        assertEquals(0, items[0].index)
        assertEquals(2500.0, items[0].amount, 0.0)
        assertEquals(12.5, items[0].fee, 0.0)
        assertTrue(InstallmentCustomCodec.fromJson(null).isEmpty())
    }

    @Test fun convertsLegacySingleLetterInstallmentTemplateFields() {
        val source = """{"a":"2024-01-02 03:04:05","b":0,"c":10,"d":20,"e":30,"f":31,"g":139.0,"h":2,"i":false,"j":0,"k":[40],"l":"旧版分期","m":8,"n":1.5,"o":true,"p":[50]}"""
        val converted = LchCycleDataConverter.convert(
            source = source, bookId = 99,
            mapId = { kind, oldId -> mapped(oldId, kind) },
            mapCurrency = { it + 1 }, fallbackTime = 1
        )
        val model = CycleDetailModel.from(converted)!!
        assertEquals(mapped(10, "type"), model.typeId)
        assertEquals(mapped(20, "itemType"), model.itemTypeId)
        assertEquals(mapped(30, "account"), model.accountId)
        assertEquals(mapped(31, "account"), model.account2Id)
        assertEquals(139.0, model.amount, 0.0)
        assertEquals(139.0, model.currencyAmount, 0.0)
        assertEquals(3, model.currency)
        assertEquals("旧版分期", model.remark)
        assertEquals(1.5, model.handlingFee, 0.0)
        assertEquals(listOf(mapped(40, "member")), model.memberIds)
        assertEquals(listOf(mapped(50, "tag")), model.tagIds)
        assertEquals(
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse("2024-01-02 03:04:05")!!.time,
            model.time
        )
        assertEquals(8L, LchCycleDataConverter.bookId(source))
        assertEquals(listOf(30L, 31L), LchCycleDataConverter.accountIds(source))
    }

    private fun mapped(oldId: Long, kind: String): Long = oldId * 100 + kind.hashCode() % 7
}
