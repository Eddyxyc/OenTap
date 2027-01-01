package com.oentap.ledger.transfer.lch

import com.google.gson.JsonParser
import com.oentap.ledger.R
import com.oentap.ledger.core.util.CategoryIcon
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

    @Test
    fun convertsConfigOrderJsonAndQuickEntries() {
        val home = """{"list":[{"order":0,"type":8},{"order":1,"type":0},{"order":2,"type":2},{"order":3,"type":3}]}"""
        assertEquals("8,0,2,3", LchSupplementConverters.homeOrder(home))
        val chart = """{"list":[{"order":3,"type":7},{"order":0,"type":4},{"order":2,"type":6},{"order":1,"type":5}]}"""
        assertEquals("0,1,2,3", LchSupplementConverters.chartCards(chart))
        assertEquals("[4,7,6,5]", LchSupplementConverters.quickEntries("""{"list":[4,7,6,5]}"""))
        assertEquals("[1,2]", LchSupplementConverters.quickEntries("[1,2]"))
    }

    @Test
    fun parsesWidgetConfigWithLegacyAndSemanticKeys() {
        val semantic = LchSupplementConverters.widgetData(
            """{"a1":1,"a2":4,"a3":6,"action":2,"alpha":80,"book":3,"color":true,"match":true,"style":1}"""
        )!!
        assertEquals(1, semantic.a1)
        assertEquals(4, semantic.a2)
        assertEquals(6, semantic.a3)
        assertEquals(2, semantic.action)
        assertEquals(80, semantic.alpha)
        assertEquals(3L, semantic.book)
        assertTrue(semantic.color)
        assertTrue(semantic.match)
        assertEquals(1, semantic.style)
        val obfuscated = LchSupplementConverters.widgetData("""{"f2091a1":2,"f2092a2":5,"a3":7}""")!!
        assertEquals(2, obfuscated.a1)
        assertEquals(5, obfuscated.a2)
        assertEquals(7, obfuscated.a3)
    }

    @Test
    fun restartFlagsFollowOneTapArrayOrder() {
        val flags = LchSupplementConverters.restartFlagsFromConfig(
            """{"amount":false,"remark":true,"img":false,"date":true,"tag":true,"member":true,"shop":false}"""
        )!!
        assertFalse(flags[0]) // 金额
        assertTrue(flags[1])  // 备注
        assertFalse(flags[2]) // 图片
        assertTrue(flags[3])  // 日期
        assertTrue(flags[4])  // 标签
        assertTrue(flags[5])  // 角色
        assertFalse(flags[6]) // 商家
    }

    @Test
    fun remapsMemberAmountIdsAndDropsUnknownMembers() {
        val source = """{"data":[{"memberId":10,"amount":12.5,"custom":true},{"memberId":99,"amount":3.0,"custom":false}]}"""
        val converted = LchSupplementConverters.remapMemberAmount(source) { old ->
            if (old == 10L) 501L else 0L
        }!!
        val array = JsonParser.parseString(converted).asJsonObject["data"].asJsonArray
        assertEquals(1, array.size())
        val item = array[0].asJsonObject
        assertEquals(501L, item["memberId"].asLong)
        assertEquals(12.5, item["amount"].asDouble, 0.0)
        assertTrue(item["custom"].asBoolean)
        assertEquals(null, LchSupplementConverters.remapMemberAmount(source) { 0L })
    }

    @Test
    fun remapsCommonFilterCurrencyIds() {
        val converted = LchSupplementConverters.convertFilterJson(
            """{"f1767n":[3,5]}""",
            mapId = { _, id -> id },
            mapCurrency = { if (it == 3) 30 else 50 }
        )!!
        val json = JsonParser.parseString(converted).asJsonObject
        assertEquals(listOf(30, 50), json["currencyIds"].asJsonArray.map { it.asInt })
    }

    @Test
    fun mapsXiaoXingCustomCategoryIconKeys() {
        assertEquals("ic_type_custom19", LchSupplementConverters.categoryIcon("iw7c_19"))
        assertEquals("ic_default_budget", LchSupplementConverters.categoryIcon("iw7c_155"))
        assertEquals("Food", LchSupplementConverters.categoryIcon("Food"))
        assertEquals("/tmp/icon.png", LchSupplementConverters.categoryIcon("/tmp/icon.png"))
        assertEquals(null, LchSupplementConverters.categoryIcon(null))
        // 旧数据里残留的 iw7c_N 也能在渲染端兜底解析
        assertEquals(R.drawable.ic_type_custom19, CategoryIcon.ofOrNull("iw7c_19"))
        assertEquals(R.drawable.ic_default_budget, CategoryIcon.ofOrNull("iw7c_155"))
        assertEquals(R.drawable.ic_play_ktv, CategoryIcon.ofOrNull("卡拉OK"))
        assertEquals(R.drawable.ic_type_medical, CategoryIcon.ofOrNull("医教其它"))
    }

    @Test
    fun decodesCommonFilterBookAndOriginScope() {
        val scale = 10_000_000_000_000_000L
        val encoded = 3L * scale + 7L // from=2（报表）、来源账本 7
        val json = LchSupplementConverters.commonFilters(
            listOf(LchRow(1, mapOf("text" to "报表方案", "filter" to "{}", "order" to 1L, "bookId" to encoded))),
            mapId = { _, id -> id },
            mapCurrency = { it },
            mapBook = { it + 100L }
        )
        val saved = SavedFilter.listFromJson(json).single()
        assertEquals("报表方案", saved.name)
        assertEquals(107L, saved.bookId)
        assertEquals(2, saved.from)
        assertTrue(saved.visibleIn(107L, 2))
        assertFalse(saved.visibleIn(107L, 0))
    }
}
