package com.oentap.ledger.extra

import org.junit.Assert.assertEquals
import org.junit.Test

class ExtraCurrencyTableTest {
    private val usd = ExtraCurrency(1, "美元", "USD", 7.1f)

    @Test fun convertsAtTheHalfCentBoundary() {
        val table = ExtraCurrencyTable(listOf(usd), 0)
        assertEquals(65.68, table.toBase(9.25, usd.id), 0.0001)
        assertEquals(-65.68, table.toBase(-9.25, usd.id), 0.0001)
        assertEquals(9.25, table.fromBase(65.68, usd.id), 0.0001)
    }

    @Test fun convertsYuanInForeignCurrencyBooks() {
        val table = ExtraCurrencyTable(listOf(usd), usd.id)
        assertEquals(10.0, table.toBase(71.0, 0), 0.0001)
        assertEquals(65.68, table.fromBase(9.25, 0), 0.0001)
        assertEquals(71.0, table.convert(71.0, 0, 0), 0.0001)
    }
}
