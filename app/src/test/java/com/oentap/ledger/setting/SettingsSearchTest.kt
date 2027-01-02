package com.oentap.ledger.setting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 设置搜索的匹配逻辑：空格分词 AND、大小写不敏感、中文与英文关键词都能命中。 */
class SettingsSearchTest {

    @Test
    fun titleHitComesBeforeKeywordOnlyHit() {
        val results = searchSettings("卡片顺序")
        assertEquals("卡片顺序", results.first().title)
        assertTrue(results.any { it.destination == SettingsDestination.HOME })
        assertTrue(results.any { it.destination == SettingsDestination.CHART_HOME })
    }

    @Test
    fun keywordsCanTargetSubItems() {
        assertEquals(SettingsDestination.CREATE, searchSettings("键盘 触感").first().destination)
        assertEquals(SettingsDestination.CREATE, searchSettings("标签多选").first().destination)
        assertEquals(SettingsDestination.CHART_HOME, searchSettings("月度总结").first().destination)
        assertEquals(SettingsDestination.HOME, searchSettings("卡片排序").first().destination)
    }

    @Test
    fun englishKeywordsAreCaseInsensitive() {
        assertEquals(SettingsDestination.MORE, searchSettings("URL scheme").first().destination)
        assertEquals(SettingsDestination.CHART_HOME, searchSettings("chart card").first().destination)
        assertEquals(SettingsDestination.NOTIFY, searchSettings("daily reminder").first().destination)
    }

    @Test
    fun unmatchedQueryReturnsEmpty() {
        assertTrue(searchSettings("不存在的设置项xyz").isEmpty())
        assertTrue(searchSettings("   ").isEmpty())
    }
}
