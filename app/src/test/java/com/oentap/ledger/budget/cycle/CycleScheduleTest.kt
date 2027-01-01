package com.oentap.ledger.budget.cycle

import com.oentap.ledger.data.entity.CycleEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CycleScheduleTest {
    @Test fun finishedBranchesMatchXiaoXing() {
        val never = CycleEntity(endMode = CycleEntity.END_NEVER, nextCreateTime = 10, endTime = 5)
        assertFalse(CycleSchedule.isFinished(never))

        val byCount = CycleEntity(endMode = CycleEntity.END_COUNT, executeCount = 3, addCount = 2)
        assertFalse(CycleSchedule.isFinished(byCount))
        assertTrue(CycleSchedule.isFinished(byCount.copy(addCount = 3)))

        val byDate = CycleEntity(endMode = CycleEntity.END_DATE, nextCreateTime = 100, endTime = 100)
        assertFalse(CycleSchedule.isFinished(byDate))
        assertTrue(CycleSchedule.isFinished(byDate.copy(nextCreateTime = 101)))
    }

    @Test fun pausedCycleStillAdvancesPastPausedPeriods() {
        val cycle = CycleEntity(
            type = CycleEntity.EVERY_DAY,
            startTime = 1000,
            nextCreateTime = 1000,
            endTime = 100000,
            endMode = CycleEntity.END_NEVER,
            isPause = true
        )
        val now = 1000L + 3 * CycleSchedule.DAY_MS
        assertFalse(CycleSchedule.canExecute(cycle, now))
        assertTrue(CycleSchedule.canAdvanceIgnoringPause(cycle, now))
    }
}
