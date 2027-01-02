package com.oentap.ledger.chart

import com.oentap.ledger.data.entity.DetailEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartAggregatorTest {
    private fun detail(
        type: Int = DetailEntity.TYPE_SPEEDING,
        tag: String? = null,
        shop: String? = null,
        bx: Int = DetailEntity.BX_NONE,
        isPre: Boolean = false,
        isNotInclude: Boolean = false,
        isDelete: Boolean = false
    ) = DetailEntity(
        detailType = type,
        amount = 12.5,
        typeName = "餐饮",
        itemTypeName = "午餐",
        tagName = tag,
        shopName = shop,
        bx = bx,
        isPre = isPre,
        isNotInclude = isNotInclude,
        isDelete = isDelete
    )

    @Test fun hideTagAndShopSwitchesOnlyApplyToTheirOwnDimension() {
        // 回归：开启「隐藏无标签 / 无商家」后，小类 / 大类 / 账户等维度仍要统计无标签无商家的新记账明细。
        val untagged = detail()
        val flagsOffOrOn = listOf(ChartDimension.ITEM_TYPE, ChartDimension.TYPE, ChartDimension.ACCOUNT, ChartDimension.MEMBER)
        flagsOffOrOn.forEach { dimension ->
            assertTrue(ChartAggregator.countsFor(untagged, DetailEntity.TYPE_SPEEDING, dimension, hideTagNone = true, hideShopNone = true))
        }
        assertFalse(ChartAggregator.countsFor(untagged, DetailEntity.TYPE_SPEEDING, ChartDimension.TAG, hideTagNone = true))
        assertTrue(ChartAggregator.countsFor(untagged, DetailEntity.TYPE_SPEEDING, ChartDimension.TAG, hideTagNone = false))
        assertFalse(ChartAggregator.countsFor(untagged, DetailEntity.TYPE_SPEEDING, ChartDimension.SHOP, hideShopNone = true))
        assertTrue(ChartAggregator.countsFor(untagged, DetailEntity.TYPE_SPEEDING, ChartDimension.SHOP, hideShopNone = false))
    }

    @Test fun includedSkipsReimbursementAndInvalidDetails() {
        val normal = detail(type = DetailEntity.TYPE_INCOME)
        val pending = detail(bx = DetailEntity.BX_WAIT)
        val finished = detail(bx = DetailEntity.BX_FINISH)
        val pre = detail(isPre = true)
        val excluded = detail(isNotInclude = true)
        val deleted = detail(isDelete = true)
        val speeding = detail()
        val kept = ChartAggregator.included(
            listOf(normal, pending, finished, pre, excluded, deleted, speeding),
            DetailEntity.TYPE_INCOME
        )
        assertEquals(listOf(normal), kept)
    }
}
