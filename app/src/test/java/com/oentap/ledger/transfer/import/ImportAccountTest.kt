package com.oentap.ledger.transfer.import

import com.oentap.ledger.app.LegacyNames
import com.oentap.ledger.data.entity.AccountEntity
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.extra.ExtraAccountIcons
import com.oentap.ledger.extra.ExtraBanks
import org.junit.Assert.*
import org.junit.Test

class ImportAccountTest {
    @Test fun xlsSourceKeepsItsSelectionAndNormalizesOldBatches() {
        val source = ImportSource.XIAOXING_XLS
        assertEquals(source, ImportSource.of(2))
        assertEquals(source, ImportSource.fromName(LegacyNames.XLS_SOURCE))
        assertEquals(source, ImportSource.fromName(source.name))
        assertEquals("FUTURE_SOURCE", ImportSource.normalizeName("FUTURE_SOURCE"))

        val json = """[{
            "id":"b1", "title":"工资", "sourceName":"${LegacyNames.XLS_SOURCE}",
            "time":123, "count":2, "bookId":7, "detailIds":[11,13]
        }]"""
        val batch = requireNotNull(ImportBatchStore.decodeLegacy(json)).single()
        assertEquals(source.name, batch.sourceName)
        assertEquals("工资", batch.title)
        assertEquals(7L, batch.bookId)
        assertEquals("11,13", batch.detailIds)
        assertNull(ImportBatchStore.decodeLegacy(json.dropLast(1)))
        assertNull(ImportBatchStore.decodeLegacy("[{}]"))
    }

    @Test fun incomeExpensePreviewDoesNotAskForAccountsOnlyUsedByExcludedTransfers() {
        val expense = ParsedRow(1L, DetailEntity.TYPE_SPEEDING, 12.0, accountName = "现金")
        val income = ParsedRow(2L, DetailEntity.TYPE_INCOME, 35.0, accountName = "余额")
        val transfer = ParsedRow(3L, DetailEntity.TYPE_TRANSFER, 80.0, accountName = "转出卡", account2Name = "转入卡")
        val parsed = ParseResult(ImportSource.WECHAT, "sample.csv", listOf(expense, transfer, income), skipped = 1)
        val preview = parsed.forImport(true)
        assertEquals(listOf(expense, income), preview.rows)
        assertEquals(setOf(expense.account, income.account), preview.accounts)
        assertEquals(2, preview.skipped)
        assertEquals(preview, preview.forImport(true))
        assertEquals(parsed, parsed.forImport(false))
    }

    @Test fun matchesTheAccountPickerForBanksWalletsAndCreditProducts() {
        for (type in listOf(AccountEntity.TYPE_DEBIT, AccountEntity.TYPE_CREDIT, AccountEntity.TYPE_NET)) {
            for (item in ExtraBanks.listOf(type).filterNot { it.name == "自定义" }) {
                val created = BillAccount(item.name, false).suggestAccount()
                assertEquals(item.name, type, created.type)
                assertEquals(item.name, ExtraAccountIcons.bankDrawable(type, item.id),
                    ExtraAccountIcons.drawableOfKey(created.icon))
            }
        }
    }

    @Test fun zaBankIsSearchableOnlyInTheDebitCardPicker() {
        val type = AccountEntity.TYPE_DEBIT
        val banks = ExtraBanks.listOf(type)
        val za = banks.single { it.name.startsWith("众安银行") }
        assertEquals("众安银行储蓄卡", za.name)
        assertEquals('Z', za.initial)
        assertEquals("众安银行", ExtraAccountIcons.bankKey(za.id))
        assertNotEquals(ExtraAccountIcons.drawableOfKey("众邦银行"), ExtraAccountIcons.bankDrawable(type, za.id))
        for (query in listOf("众安", "眾安銀行", "ZA Bank", "zabank")) {
            assertEquals(za, banks.single { ExtraBanks.matches(it.name, query) })
        }
        assertTrue(ExtraBanks.listOf(AccountEntity.TYPE_CREDIT).none { it.name.startsWith("众安银行") })
        assertTrue(ExtraBanks.listOf(AccountEntity.TYPE_CREDIT).any { it.name == "招商银行信用卡" })
    }

    @Test fun preservesNamesAndRecognizesSpecificProductsBeforeTheirPlatforms() {
        fun check(name: String, type: Int, icon: String) {
            val account = BillAccount(name, false).suggestAccount()
            assertEquals(name, account.name)
            assertEquals(name, type, account.type)
            assertEquals(name, icon, account.icon)
            assertNotEquals(0, ExtraAccountIcons.drawableOfKey(account.icon))
        }
        check("支付宝小荷包（旅行）", AccountEntity.TYPE_NET, "小荷包")
        check("支付宝小荷包（生活）", AccountEntity.TYPE_NET, "小荷包")
        check("抖音月付", AccountEntity.TYPE_CREDIT, "Dou分期")
        check("微信 零钱通", AccountEntity.TYPE_NET, "零钱通")
        check("中国建设银行信用卡 (1234)", AccountEntity.TYPE_CREDIT, "建设银行")
        check("中国银行储蓄卡（外币）", AccountEntity.TYPE_DEBIT, "中国银行")
        check("香港眾安銀行", AccountEntity.TYPE_DEBIT, "众安银行")
        check("ZA Bank (1234)", AccountEntity.TYPE_DEBIT, "众安银行")
        check("众安银行储蓄卡", AccountEntity.TYPE_DEBIT, "众安银行")
        check("万事达储蓄卡", AccountEntity.TYPE_DEBIT, "万事达卡")
        check("示例银行储蓄卡", AccountEntity.TYPE_DEBIT, "储蓄卡")
        check("家庭备用金", AccountEntity.TYPE_CASH, "现金")
    }

    @Test fun onlyOverridesFundingTypesAndKeepsTheBankIcon() {
        val account = BillAccount("招商银行", false).suggestAccount(AccountEntity.TYPE_CREDIT)
        assertEquals(AccountEntity.TYPE_CREDIT, account.type)
        assertEquals("招商银行", account.icon)
        val borrower = BillAccount("招商银行", true).suggestAccount(AccountEntity.TYPE_NET)
        assertEquals(AccountEntity.TYPE_BORROW, borrower.type)
        assertEquals("债务", borrower.icon)
    }

    @Test fun xlsUsesBothTransferSidesAndKeepsBorrowersSeparate() {
        val transfer = RawTable("转账", listOf(
            listOf("转账日期", "转账类别", "金额", "转出账户", "转入账户"),
            listOf("2025-04-30", "账户互转", "15", " 钱包 ", "银行卡")
        ))
        val loans = RawTable("借贷", listOf(
            listOf("借贷日期", "借贷类别", "金额", "借贷对象", "账户"),
            listOf("2025-05-01", "借入", "30", "钱包", "银行卡"),
            listOf("2025-05-02", "还款", "20", "钱包", "银行卡")
        ))
        val result = BillParser.parse(ImportSource.XIAOXING_XLS, "books.XLS", listOf(transfer, loans))
        val wallet = BillAccount("钱包", false)
        val bank = BillAccount("银行卡", false)
        val borrower = BillAccount("钱包", true)
        assertTrue(result.autoCreateAccounts)
        assertEquals(setOf(wallet, bank, borrower), result.accounts)
        assertEquals(borrower, result.rows[1].account)
        assertEquals(borrower, result.rows[2].secondAccount)
        assertEquals(setOf(wallet, bank), result.copy(rows = result.rows.take(1)).accounts)
        assertFalse(result.copy(fileName = "books.csv").autoCreateAccounts)
    }

    @Test fun accountSelectionChecksBookAndRole() {
        val key = BillAccount("钱包", false)
        val account = AccountEntity(name = "钱包", books = listOf(2L))
        assertTrue(key.accepts(account, 2L))
        assertTrue(key.accepts(account.copy(books = emptyList()), 1L))
        assertFalse(key.accepts(account, 1L))
        assertFalse(key.accepts(account.copy(isDelete = true), 2L))
        assertFalse(key.accepts(account.copy(type = AccountEntity.TYPE_BORROW), 2L))
    }
}
