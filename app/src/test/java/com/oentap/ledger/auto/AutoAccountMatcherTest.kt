package com.oentap.ledger.auto

import com.oentap.ledger.auto.parser.MultiAccountItem
import com.oentap.ledger.auto.parser.ParserModel
import com.oentap.ledger.data.entity.AccountEntity
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.data.entity.SubCategoryEntity
import com.oentap.ledger.main.entry.MultiAccountEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoAccountMatcherTest {
    private val cash = AccountEntity(id = 1, name = "现金")
    private val debit = AccountEntity(id = 2, name = "招商银行", type = AccountEntity.TYPE_DEBIT, cardNum = "**** 1234")
    private val credit = AccountEntity(id = 3, name = "招商银行信用卡（4321）", type = AccountEntity.TYPE_CREDIT)
    private val accounts = listOf(cash, debit, credit)

    @Test fun staleMappingsNeverOverrideAnUnknownCardOrADifferentTail() {
        val unknown = AutoAccountMatcher("测试银行(9999)")
        assertNull(unknown.match(accounts, selectedId = null, legacyId = cash.id))
        assertFalse(unknown.compatible(cash))
        assertNull(AutoAccountMatcher("招商银行(9999)").match(accounts, debit.id, cash.id))
        assertNull(AutoAccountMatcher("建设银行(1234)").match(accounts, debit.id, null))
        assertNull(AutoAccountMatcher("招商银行信用卡(1234)").match(accounts, null, null))
    }

    @Test fun matchesBankAliasesAndRejectsAmbiguousNamesUnlessExplicitlySelected() {
        assertEquals(debit, AutoAccountMatcher("招行(1234)").match(accounts, null, cash.id))
        assertEquals(credit, AutoAccountMatcher("中国招商银行 (4321)").match(accounts, null, null))
        assertNull(AutoAccountMatcher("招商银行").match(accounts, null, debit.id))
        assertEquals(credit, AutoAccountMatcher("招商银行").match(accounts, credit.id, null))
        val duplicate = debit.copy(id = 4, name = "另一张卡")
        assertNull(AutoAccountMatcher("尾号1234").match(accounts + duplicate, null, debit.id))
        assertEquals(debit, AutoAccountMatcher("招商银行(1234)").match(accounts + duplicate, null, debit.id))
        assertNull(AutoAccountMatcher("现金").match(accounts + cash.copy(id = 5), null, null))
    }

    @Test fun filtersBothBookAndLoanDirectionAndPlacesSingleFundingText() {
        val loan = AccountEntity(id = 8, name = "借贷对象", type = AccountEntity.TYPE_BORROW, books = listOf(9L))
        assertTrue(isAccountUsable(loan, 9L, borrow = true))
        assertFalse(isAccountUsable(loan, 8L, borrow = true))
        assertFalse(isAccountUsable(loan, 9L))
        assertFalse(isAccountUsable(cash.copy(isDelete = true), 9L))
        assertTrue(isAccountUsable(cash, 9L))
        val model = ParserModel().apply { account = "招商银行(1234)" }
        val type = DetailEntity.TYPE_BORROW
        for (name in listOf("借入", "借出", "还款", "收款")) {
            val second = name == "借出" || name == "还款"
            assertTrue(requiresBorrowAccount(type, name, second))
            assertFalse(requiresBorrowAccount(type, name, !second))
            assertNull(autoAccountText(model, type, name, second))
            assertEquals(model.account, autoAccountText(model, type, name, !second))
        }
    }

    @Test fun learnsOnlyUniqueSharesWhenOrderChanges() {
        val parsed = listOf(MultiAccountItem("招商银行", 2.1), MultiAccountItem("现金", 13.3))
        val chosen = listOf(MultiAccountEntry(1, 13.3), MultiAccountEntry(2, 2.1))
        assertEquals(listOf("招商银行" to 2L, "现金" to 1L), comboMappings(parsed, chosen))
        assertTrue(comboMappings(parsed.map { it.copy(amount = 2.1) }, chosen).isEmpty())
        assertTrue(comboMappings(parsed, chosen.map { it.copy(amount = 13.3) }).isEmpty())
        assertTrue(comboMappings(parsed.map { it.copy(name = "同名") }, chosen).isEmpty())
    }

    @Test fun missingMerchantMatchNeverSelectsTheFirstBreakfastCategory() {
        val items = listOf("早餐", "午餐", "生活用品", "买菜原料", "茶酒咖啡").map { SubCategoryEntity(name = it) }
        assertNull(AutoMapper.inferSubcategory("DemoStore", items))
        assertEquals("生活用品", AutoMapper.inferSubcategory("北街超市", items)?.name)
        assertEquals("买菜原料", AutoMapper.inferSubcategory("花园生鲜", items)?.name)
        assertEquals("茶酒咖啡", AutoMapper.inferSubcategory("瑞幸咖啡", items)?.name)
    }
}
