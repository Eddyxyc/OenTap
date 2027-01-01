package com.oentap.ledger.budget.cycle

import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.detail.extra.FeeSplitter
import org.junit.Assert.assertEquals
import org.junit.Test

class CycleTemplateFeeTest {
    @Test fun feeAndInterestOnlyApplyToTransferAndBorrowRepay() {
        assertEquals(2.0, CycleExecutor.templateFee(DetailEntity.TYPE_TRANSFER, 2.0), 0.0)
        assertEquals(0.0, CycleExecutor.templateFee(DetailEntity.TYPE_SPEEDING, 2.0), 0.0)
        assertEquals(0.0, CycleExecutor.templateFee(DetailEntity.TYPE_BORROW, 2.0), 0.0)

        assertEquals(3.0, CycleExecutor.templateInterest(DetailEntity.TYPE_BORROW, "还款", 3.0), 0.0)
        assertEquals(3.0, CycleExecutor.templateInterest(DetailEntity.TYPE_BORROW, "收款", 3.0), 0.0)
        assertEquals(0.0, CycleExecutor.templateInterest(DetailEntity.TYPE_BORROW, "借入", 3.0), 0.0)
        assertEquals(0.0, CycleExecutor.templateInterest(DetailEntity.TYPE_TRANSFER, "还款", 3.0), 0.0)
    }

    @Test fun principalMatchesTransferFeeSubsidyAndBorrowInterest() {
        // 转账：手续费未包含在转出金额里 -> 主行扣手续费
        assertEquals(98.0, FeeSplitter.principal(100.0, 2.0, outInclude = false, interest = 0.0), 0.0)
        // 转账：手续费已包含在转出金额里 -> 主行保持 100
        assertEquals(100.0, FeeSplitter.principal(100.0, 2.0, outInclude = true, interest = 0.0), 0.0)
        // 补贴（负手续费）包含在到账金额里 -> 主行加负数
        assertEquals(98.0, FeeSplitter.principal(100.0, -2.0, outInclude = true, interest = 0.0), 0.0)
        assertEquals(100.0, FeeSplitter.principal(100.0, -2.0, outInclude = false, interest = 0.0), 0.0)
        // 借贷还款利息 -> 主行只留本金
        assertEquals(95.0, FeeSplitter.principal(100.0, 0.0, outInclude = true, interest = 5.0), 0.0)
    }
}
