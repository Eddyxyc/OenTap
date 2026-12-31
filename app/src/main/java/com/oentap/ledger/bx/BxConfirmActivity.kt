package com.oentap.ledger.bx

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.R
import com.oentap.ledger.account.belongsToBook
import com.oentap.ledger.core.base.GlassViewActivity
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.AccountEntity
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.extra.ExtraCurrencyTable
import com.oentap.ledger.ui.LedgerNotice
import com.oentap.ledger.ui.SettlementForm
import com.oentap.ledger.ui.SettlementRow
import com.oentap.ledger.ui.pickSettlementAccount
import com.oentap.ledger.ui.ledgerContent
import com.oentap.ledger.widget.keyboard.KeyboardWidget
import com.oentap.ledger.widget.keyboard.OnKbConfirmListener
import com.oentap.ledger.widget.keyboard.OnKbTextChangeListener
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.preference.SwitchPreference

/** 单笔部分报销时可选择是否结束，批量或足额报销时自动结束。 */
class BxConfirmActivity : GlassViewActivity(), OnKbTextChangeListener, OnKbConfirmListener {
    override val expandableTitle = false

    private val repository by lazy { BxRepository(this) }
    private val detailIds by lazy { intent.getLongArrayExtra(EXTRA_IDS)?.toList().orEmpty() }
    private val relink by lazy { BxRelinkParams.from(intent) }
    private val keyboard by lazy {
        KeyboardWidget(this).apply {
            setType(2)
            setKbOnTextChangeListener(this@BxConfirmActivity)
            setKbOnConfirmListener(this@BxConfirmActivity)
        }
    }
    private var details: List<DetailEntity> = emptyList()
    private var accounts: List<AccountEntity> = emptyList()
    private var account by mutableStateOf<AccountEntity?>(null)
    private var time by mutableLongStateOf(0L)
    private var amountText by mutableStateOf("")
    private var finishPartial by mutableStateOf(false)
    private var remain = 0.0
    private lateinit var currencyTable: ExtraCurrencyTable
    private var reportCurrency = 0
    private val amount get() = BxFormat.parseAmount(amountText)
    private val canContinue get() = details.size == 1 && amount < remain
    private val amountCurrency: Int get() = when {
        relink != null -> 0
        reportCurrency < 0 -> currencyTable.baseCurrencyId
        else -> reportCurrency
    }

    override fun initContentView() {
        setContentView(ComposeView(this).apply { ledgerContent { ConfirmForm() } })
    }

    override fun initView(savedInstanceState: Bundle?) {
        pageTitle = getString(R.string.bx)
        time = intent.getLongExtra(EXTRA_TIME, System.currentTimeMillis())
        lifecycleScope.launch {
            details = repository.details(detailIds).filter {
                !it.isDelete && it.detailType == DetailEntity.TYPE_SPEEDING && it.bx != DetailEntity.BX_FINISH && !it.isPre
            }
            if (details.isEmpty()) {
                BxUi.toast(this@BxConfirmActivity, R.string.bx_wait_empty)
                finish()
                return@launch
            }
            val bookId = details.first().bookId
            accounts = repository.accounts().filter { it.belongsToBook(bookId) }
            val selected = intent.getLongExtra(EXTRA_ACCOUNT_ID, 0L).takeIf { it > 0L }
                ?: repository.lastBxIncomeAccountId(bookId, accounts)
                ?: details.first().accountId
            account = accounts.firstOrNull { it.id == selected }
            val db = AppDatabase.get(this@BxConfirmActivity)
            val bookCurrency = db.accountBookDao().find(bookId)?.currency ?: 0
            currencyTable = ExtraCurrencyTable.of(db, bookCurrency)
            reportCurrency = details.map { it.currency }.distinct().singleOrNull() ?: -1
            remain = calcRemain(bookCurrency)
            amountText = BxFormat.plain(relink?.amount ?: remain)
            keyboard.setInitValue(amountText)
        }
    }

    /** 同币种按原币计算，跨币种按账本本位币汇总，与 BxRepository.saveBx 一致。 */
    private fun calcRemain(bookCurrency: Int): Double {
        if (reportCurrency == -1) return BxFormat.round(details.sumOf { BxFormat.bxRemain(it) })
        return BxFormat.round(details.sumOf { detail ->
            val value = if (detail.currency == bookCurrency) detail.amount else detail.currencyAmount
            val refund = if (detail.currency == bookCurrency) detail.refundAmount else detail.refundCurrencyAmount
            value - refund - detail.bxCurrencyAmount
        })
    }

    @Composable
    private fun ConfirmForm() {
        if (amountText.isEmpty()) return
        val currency = amountCurrency
        val accountCurrency = account?.currency ?: currency
        val currencyCode = currencyTable.entity(currency).code
        val title = if (currencyTable.isBase(currency) && currency == accountCurrency) {
            getString(R.string.bx_amount_title)
        } else getString(R.string.bx_amount_title2, currencyCode)
        val total = BxFormat.plain(remain) + currencyTable.codeSuffix(currency)
        SettlementForm(
            amountTitle = title,
            amount = amountText,
            onAmountClick = { editAmount(title) },
            keyboard = keyboard,
            summary = getString(R.string.bx_sum_info, details.size, total).substringBefore('\n')
        ) {
            Card {
                SettlementRow(getString(R.string.bx_account_title), account?.name ?: getString(R.string.bx_account_none),
                    onClick = ::pickAccount, account = account, icon = R.drawable.ot_wallet)
            }
            if (currency != accountCurrency) {
                LedgerNotice(getString(R.string.bx_currency_tip, currencyCode, currencyTable.entity(accountCurrency).code))
            }
            Card {
                SettlementRow(getString(R.string.bx_date), BxFormat.dateText(time),
                    onClick = { BxUi.pickDate(this@BxConfirmActivity, time) { time = it } }, icon = R.drawable.ot_calendar)
                SettlementRow(getString(R.string.bx_time), BxFormat.timeText(time),
                    onClick = { BxUi.pickTime(this@BxConfirmActivity, time) { time = it } }, icon = R.drawable.ot_clock)
            }
            Card {
                val tip = when {
                    details.size > 1 -> R.string.bx_ckb_finish_tip2
                    canContinue -> R.string.bx_ckb_finish_tip_def
                    else -> R.string.bx_ckb_finish_tip
                }
                SwitchPreference(title = getString(R.string.bx_ckb_finish), summary = getString(tip),
                    checked = !canContinue || finishPartial, enabled = canContinue,
                    onCheckedChange = { finishPartial = it })
            }
        }
    }

    private fun editAmount(title: String) {
        BxUi.showAmountInput(this, title, amount) { value ->
            onTextChange(BxFormat.plain(value))
            keyboard.resetAmount(amountText)
        }
    }

    private fun pickAccount() {
        pickSettlementAccount(accounts, account?.id ?: 0L) { account = it }
    }

    override fun onTextChange(value: String) {
        amountText = value
        finishPartial = false
    }

    override fun onConfirm(recreate: Boolean, fromCalculator: Boolean) {
        if (isFinishing || isLoadingShowing()) return
        val selected = account
        if (selected == null) {
            BxUi.toast(this, R.string.bx_account_none)
            return
        }
        if (amount <= 0.0) {
            BxUi.toast(this, R.string.budget_create_tip_amount)
            return
        }
        showLoadingDialog(R.string.doing)
        lifecycleScope.launch {
            val result = try {
                repository.saveBx(detailIds, amount, selected.id, time,
                    finish = !canContinue || finishPartial, remark = null, reportCurrency = amountCurrency)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                BxSaveResult(false, getString(R.string.auto_confirm_save_failed))
            } finally {
                dismissLoadingDialog()
            }
            if (result.success) {
                BxUi.toast(this@BxConfirmActivity, R.string.bx_success)
                finish()
            } else {
                BxUi.toast(this@BxConfirmActivity, result.message)
            }
        }
    }

    companion object {
        const val EXTRA_IDS = "init"
        const val EXTRA_AMOUNT = "init2"
        const val EXTRA_ACCOUNT_ID = "init3"
        const val EXTRA_TIME = "init4"
        const val EXTRA_REMARK = "init5"

        fun start(
            context: Context,
            ids: LongArray,
            amount: Double,
            accountId: Long,
            time: Long,
            remark: String? = null,
            relink: BxRelinkParams? = null
        ) {
            val intent = Intent(context, BxConfirmActivity::class.java)
                .putExtra(EXTRA_IDS, ids)
                .putExtra(EXTRA_AMOUNT, amount)
                .putExtra(EXTRA_ACCOUNT_ID, accountId)
                .putExtra(EXTRA_TIME, time)
                .putExtra(EXTRA_REMARK, remark)
            BxRelinkParams.put(intent, relink)
            if (context !is android.app.Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
