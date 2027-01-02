package com.oentap.ledger.chart

import com.oentap.ledger.core.util.DateUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class ChartPeriodTest {
    private fun time(year: Int, month: Int, day: Int): Long =
        Calendar.getInstance().apply {
            clear()
            set(year, month, day, 12, 0, 0)
        }.timeInMillis

    @Test fun currentBillingMonthContainsTodayWithMonthStartDay() {
        // 每月起始日 = 5 时，2027-01-02 属于 2026 年 12 月账单（2026-12-05 ~ 2027-01-05）。
        val today = time(2027, 0, 2)
        assertEquals(2026 to 11, DateUtils.billingMonthOf(today, 5))
        assertEquals(2026, DateUtils.billingYearOf(today, 5))
        val period = ChartPeriod.containing(today, 5)
        assertEquals(2026, period.year)
        assertEquals(11, period.month)
        assertEquals("2026-12", period.title())
        assertTrue(today >= period.start && today < period.end)
        val year = ChartPeriod.containingYear(today, 5)
        assertEquals(2026, year.year)
        assertTrue(today >= year.start && today < year.end)
    }

    @Test fun billingMonthFallsBackToCalendarMonthWhenStartDayIsFirstOrInvalid() {
        val today = time(2027, 0, 2)
        assertEquals(2027 to 0, DateUtils.billingMonthOf(today, 1))
        assertEquals(2027 to 0, DateUtils.billingMonthOf(today, 31))
        assertEquals(2027, DateUtils.billingYearOf(today, 1))
        assertEquals(2027, DateUtils.billingYearOf(today, 31))
    }

    @Test fun onStartDayTheEntryBelongsToNewBillingMonth() {
        val day = time(2027, 0, 5)
        assertEquals(2027 to 0, DateUtils.billingMonthOf(day, 5))
        val period = ChartPeriod.containing(day, 5)
        assertEquals("2027-01", period.title())
        assertTrue(day >= period.start && day < period.end)
        assertEquals(2027, DateUtils.billingYearOf(day, 5))
    }
}
