package com.oentap.ledger.account

import com.oentap.ledger.data.dao.BalanceEntry
import com.oentap.ledger.data.entity.AccountEntity
import com.oentap.ledger.data.entity.DetailEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class AccountBalancesTest {
    @Test fun sumsBothSidesAcrossBooksBeforeRounding() {
        val totals = mutableMapOf<Long, Double>()
        AccountRepository.accumulateBalances(totals, listOf(
            BalanceEntry(DetailEntity.TYPE_INCOME, 1, 0, 80.004, 0.0, 0.0),
            BalanceEntry(DetailEntity.TYPE_SPEEDING, 1, 0, 5.0, 4.0, 0.0),
            BalanceEntry(DetailEntity.TYPE_TRANSFER, 1, 2, 10.0, 12.0, 9.5)
        ))
        AccountRepository.accumulateBalances(totals, listOf(
            BalanceEntry(DetailEntity.TYPE_SYSTEM, 1, 0, 0.004, 0.0, 0.0),
            BalanceEntry(DetailEntity.TYPE_BORROW, 2, 1, 2.0, 0.0, 0.0),
            BalanceEntry(DetailEntity.TYPE_TRANSFER, 2, 2, 3.0, 3.0, 2.5)
        ))
        assertEquals(mapOf(1L to 66.01, 2L to 7.0), totals.mapValues { AccountRepository.round(it.value) })
    }

    @Test fun creditTotalDebtIncludesUnpaidInstallments() {
        val credit = AccountEntity(type = AccountEntity.TYPE_CREDIT)
        // 截图场景：当前欠款 1,240.31，未入账分期 1,489.87，总欠款应为 2,730.18。
        assertEquals(-2730.18, AccountCredit.balanceWithInstallments(credit, -1240.31, 1489.87), 0.0)
        // 非信用账户不扣分期。
        val cash = AccountEntity(type = AccountEntity.TYPE_CASH)
        assertEquals(100.0, AccountCredit.balanceWithInstallments(cash, 100.0, 50.0), 0.0)
    }
}
