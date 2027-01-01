package com.oentap.ledger.transfer.lch

import com.google.gson.JsonParser
import com.oentap.ledger.extra.SavedFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LchSupplementConvertersTest {
    @Test
    fun mapsConfigFieldsAndClampsInvalidMonthStart() {
        val row = LchRow(1, mapOf(
            "id" to 7L,
            "monthStart" to 99,
            "accountSort" to 2,
            "homeOrder" to "{list:[]}",
            "chartOrder" to "chart",
            "detailAction" to "detail",
            "hideBudget" to 1,
            "hideBudgetItem" to 0,
            "hideQuickEntry" to 1,
            "showPraise" to 0,
            "bxNotInclude" to 1,
            "bxNotShow" to 1,
            "voiceMapData" to "voice",
            "smsFilter" to "bank",
            "headUrl" to "https://example.com/avatar",
            "firstStart" to 1234L,
            "homeRefresh" to 1
        ))

        val config = LchSupplementConverters.config(row)

        assertEquals(7L, config.id)
        assertEquals(28, config.monthStart)
        assertEquals(2, config.accountSort)
        assertEquals("{list:[]}", config.homeOrder)
        assertEquals("chart", config.chartOrder)
        assertEquals("detail", config.detailAction)
        assertTrue(config.hideBudget)
        assertFalse(config.hideBudgetItem)
        assertTrue(config.hideQuickEntry)
        assertFalse(config.showPraise)
        assertTrue(config.bxNotInclude)
        assertTrue(config.bxNotShow)
        assertEquals("voice", config.voiceMapData)
        assertEquals("bank", config.smsFilter)
        assertEquals("https://example.com/avatar", config.headUrl)
        assertEquals(1234L, config.firstStart)
        assertEquals(1, config.homeRefresh)
    }

    @Test
    fun keepsCustomCurrencyFieldsAndUsesSafeRateFallback() {
        val currency = LchSupplementConverters.currency(
            LchRow(9, mapOf(
                "id" to 9L, "name" to "测试币", "code" to "TST",
                "rate" to 0.0, "order" to 3L, "use" to 1, "auto" to 0,
                "custom" to 1, "isDelete" to 0
            ))
        )

        assertEquals(9L, currency.id)
        assertEquals("测试币", currency.name)
        assertEquals("TST", currency.code)
        assertEquals(1f, currency.rate)
        assertEquals(3L, currency.order)
        assertTrue(currency.use)
        assertFalse(currency.auto)
        assertTrue(currency.custom)
        assertFalse(currency.isDelete)
    }

    @Test
    fun serializesRemarksSortedAndDeduplicated() {
        val json = LchSupplementConverters.commonRemarks(listOf(
            LchRow(1, mapOf("remark" to "午饭", "order" to 20L)),
            LchRow(2, mapOf("remark" to "早餐", "order" to 10L)),
            LchRow(3, mapOf("remark" to "午饭", "order" to 5L)),
            LchRow(4, mapOf("remark" to "  " , "order" to 1L))
        ))
        val array = JsonParser.parseString(json).asJsonArray

        assertEquals(2, array.size())
        assertEquals("午饭", array[0].asJsonObject["remark"].asString)
        assertEquals(5L, array[0].asJsonObject["order"].asLong)
        assertEquals("早餐", array[1].asJsonObject["remark"].asString)
    }

    @Test
    fun convertsObfuscatedCommonFilterAndRemapsIds() {
        val source = """
            {"f1757a":100,"f1758b":200,"c":1.5,"d":9.5,
             "f1759e":"午饭","f1760f":[10],"g":[2],
             "f1761h":[20],"f1762i":[30],"f1763j":[40],
             "f1764k":[50],"f1765l":[60],"f1766m":[1,2],
             "f1767n":[3],"f1770q":[2],"f1772s":0,
             "f1773t":[1],"f1774u":[2],"v":"有",
             "f1775w":"订单","f1768o":true,"f1769p":false,
             "f1771r":true,"f1776x":false}
        """.trimIndent()
        val converted = LchSupplementConverters.convertFilterJson(source) { kind, id ->
            if (kind == "book") id + 1000 else id + 100
        }
        assertNotNull(converted)
        val json = JsonParser.parseString(converted).asJsonObject

        assertEquals(100L, json["dateStart"].asLong)
        assertEquals(200L, json["dateEnd"].asLong)
        assertEquals(1.5, json["amountMin"].asDouble, 0.0)
        assertEquals(9.5, json["amountMax"].asDouble, 0.0)
        assertEquals(1010L, json["bookIds"].asJsonArray[0].asLong)
        assertEquals(120L, json["typeIds"].asJsonArray[0].asLong)
        assertEquals(130L, json["accountIds"].asJsonArray[0].asLong)
        assertEquals(1, json["bx"].asJsonArray[0].asInt)
        assertEquals(3, json["currencyIds"].asJsonArray[0].asInt)
        assertEquals(2, json["budgetFlags"].asJsonArray[0].asInt)
        assertEquals(0, json["detailTypes"].asJsonArray[0].asInt)
        assertTrue(json["refund"].asBoolean)
        assertTrue(json["include"].asBoolean)
        assertEquals("有", json["address"].asString)
        assertEquals("订单", json["link"].asString)
    }

    @Test
    fun parsesGsonDateTextUsedByObjectBoxFilterConverter() {
        val converted = LchSupplementConverters.convertFilterJson(
            "{\"f1757a\":\"Jan 2, 2024 03:04:05 AM\"}"
        )
        assertNotNull(converted)
        val json = JsonParser.parseString(converted).asJsonObject
        assertTrue(json["dateStart"].asLong > 0L)
    }

    @Test
    fun serializesCommonFiltersInSavedFilterShape() {
        val json = LchSupplementConverters.commonFilters(listOf(
            LchRow(1, mapOf("text" to "大额", "filter" to "{\"c\":100}", "order" to 3L)),
            LchRow(2, mapOf("text" to "日期", "filter" to "{\"f1757a\":10}", "order" to 1L))
        ))
        val array = JsonParser.parseString(json).asJsonArray

        assertEquals(2, array.size())
        assertEquals("日期", array[0].asJsonObject["name"].asString)
        assertEquals(10L, array[0].asJsonObject["filter"].asJsonObject["dateStart"].asLong)
        assertEquals(100.0, array[1].asJsonObject["filter"].asJsonObject["amountMin"].asDouble, 0.0)

        val parsed = SavedFilter.listFromJson(json)
        assertEquals(2, parsed.size)
        assertEquals("日期", parsed[0].name)
        assertEquals(10L, parsed[0].filter.dateStart)
        assertEquals(100.0, parsed[1].filter.amountMin, 0.0)
    }
}
