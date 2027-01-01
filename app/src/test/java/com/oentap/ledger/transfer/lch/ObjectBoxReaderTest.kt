package com.oentap.ledger.transfer.lch

import com.oentap.ledger.budget.cycle.CycleDetailModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream

class ObjectBoxReaderTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun readsLegacyCyclesWith64BitIdsAndConvertsOldFields() {
        val bytes = requireNotNull(javaClass.getResourceAsStream("/ledger64.bin")).use { it.readBytes() }
        val preview = LchArchive.read(folder.root, ByteArrayInputStream(bytes), charArrayOf())
        assertEquals(1, preview.count)
        val cycle = preview.rows["CycleEntity"]?.singleOrNull()
        assertNotNull("64 位 id 的 CycleEntity 不能被当作关系键跳过", cycle)
        assertEquals(1647526918795L, cycle!!.id)
        assertEquals(1, cycle.int("cycleType"))
        assertEquals(2, cycle.int("endMode"))
        val source = requireNotNull(cycle.text("data"))
        val converted = LchCycleDataConverter.convert(
            source, bookId = 1L, mapId = { _, id -> id }, mapCurrency = { it }, mapImage = { it },
            fallbackTime = cycle.long("startTime")
        )
        val model = requireNotNull(CycleDetailModel.from(converted))
        assertEquals(1L, model.accountId)
        assertEquals(2L, model.itemTypeId)
        assertEquals(28.5, model.amount, 0.0)
        assertEquals(28.5, model.currencyAmount, 0.0)
        assertEquals("旧分期", model.remark)
        assertEquals(0.5, model.handlingFee, 0.0)
        assertEquals(1L, LchCycleDataConverter.accountIds(source).first())
        assertEquals(1L, LchCycleDataConverter.bookId(source))
    }
}
