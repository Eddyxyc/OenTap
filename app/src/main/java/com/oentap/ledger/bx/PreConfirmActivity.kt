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
import com.oentap.ledger.data.entity.AccountEntity
import com.oentap.ledger.ui.FormButtons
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

/** 单笔可输入实际收付金额，多笔按合计结算并可选择合并明细。 */
class PreConfirmActivity : GlassViewActivity(), OnKbTextChangeListener, OnKbConfirmListener {
    override val expandableTitle = false

    private val repository by lazy { BxRepository(this) }
    private val ids by lazy { intent.getLongArrayExtra(EXTRA_IDS)?.toList().orEmpty() }
    private val speeding by lazy { intent.getBooleanExtra(EXTRA_SPEEDING, false) }
    private val accountTitle get() = if (speeding) R.string.pre_account_speeding else R.string.pre_account_income
    private val keyboard by lazy {
        KeyboardWidget(this).apply {
            setType(2)
            setKbOnTextChangeListener(this@PreConfirmActivity)
            setKbOnConfirmListener(this@PreConfirmActivity)
        }
    }
    private var accounts: List<AccountEntity> = emptyList()
    private var account by mutableStateOf<AccountEntity?>(null)
    private var time by mutableLongStateOf(0L)
    private var amountText by mutableStateOf("")
    private var merge by mutableStateOf(false)
    private var count = 0

    override fun initContentView() {
        setContentView(ComposeView(this).apply { ledgerContent { ConfirmForm() } })
    }

    override fun initView(savedInstanceState: Bundle?) {
        pageTitle = getString(if (speeding) R.string.pre_speeding_confirm else R.string.pre_income_confirm)
        val relink = BxRelinkParams.from(intent)
        time = relink?.time?.takeIf { it > 0L } ?: System.currentTimeMillis()
        lifecycleScope.launch {
            val details = repository.details(ids).filter { it.isPre && !it.isDelete }.sortedBy { it.time }
            if (details.isEmpty()) {
                BxUi.toast(this@PreConfirmActivity, if (speeding) R.string.pre_speeding_empty else R.string.pre_income_empty)
                finish()
                return@launch
            }
            val bookId = details.first().bookId
            accounts = repository.accounts().filter { it.belongsToBook(bookId) }
            val selected = relink?.accountId?.takeIf { it > 0L } ?: details.first().accountId
            account = accounts.firstOrNull { it.id == selected }
            count = details.size
            // 确认页汇总原明细币种金额，改记时预填本次识别的收付金额。
            val total = BxFormat.round(details.sumOf { BxFormat.preAmount(it) })
            amountText = BxFormat.plain(relink?.amount ?: total)
            if (count > 1) {
                bottomActions = { FormButtons(getString(R.string.action_confirm), save = ::save) }
            } else {
                keyboard.setInitValue(amountText)
            }
        }
    }

    @Composable
    private fun ConfirmForm() {
        if (amountText.isEmpty()) return
        val batch = count > 1
        val title = getString(if (speeding) R.string.pre_amount_speeding else R.string.pre_amount_income)
        val none = if (speeding) R.string.pre_speeding_account_none else R.string.pre_account_none
        val dateTitle = if (speeding) R.string.pre_speeding_date else R.string.pre_income_date
        val timeTitle = if (speeding) R.string.pre_speeding_time else R.string.pre_income_time
        SettlementForm(
            amountTitle = title,
            amount = amountText,
            onAmountClick = if (batch) null else ({ editAmount(title) }),
            keyboard = if (batch) null else keyboard,
            summary = if (batch) getString(R.string.book_item_sub, count) else null
        ) {
            Card {
                SettlementRow(getString(accountTitle), account?.name ?: getString(none),
                    onClick = ::pickAccount, account = account, icon = R.drawable.ot_wallet)
            }
            Card {
                SettlementRow(getString(dateTitle), BxFormat.dateText(time),
                    onClick = { BxUi.pickDate(this@PreConfirmActivity, time) { time = it } }, icon = R.drawable.ot_calendar)
                SettlementRow(getString(timeTitle), BxFormat.timeText(time),
                    onClick = { BxUi.pickTime(this@PreConfirmActivity, time) { time = it } }, icon = R.drawable.ot_clock)
            }
            if (batch) {
                Card {
                    SwitchPreference(title = getString(R.string.pre_income_one, pageTitle), checked = merge,
                        onCheckedChange = { merge = it })
                }
            }
        }
    }

    private fun pickAccount() {
        pickSettlementAccount(accounts, account?.id ?: 0L) { account = it }
    }

    private fun editAmount(title: String) {
        BxUi.showAmountInput(this, title, BxFormat.parseAmount(amountText)) { value ->
            amountText = BxFormat.plain(value)
            keyboard.resetAmount(amountText)
        }
    }

    override fun onTextChange(value: String) {
        amountText = value
    }

    override fun onConfirm(recreate: Boolean, fromCalculator: Boolean) {
        save()
    }

    private fun save() {
        if (isFinishing || isLoadingShowing()) return
        val selected = account
        if (selected == null) {
            BxUi.toast(this, if (speeding) R.string.pre_speeding_account_none else R.string.pre_account_none)
            return
        }
        val amount = BxFormat.parseAmount(amountText)
        if (amount <= 0.0) {
            BxUi.toast(this, R.string.budget_create_tip_amount)
            return
        }
        showLoadingDialog(R.string.doing)
        lifecycleScope.launch {
            val result = try {
                repository.settlePre(ids, amount, selected.id, time, count > 1 && merge)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                PreSaveResult(false, getString(R.string.auto_confirm_save_failed))
            } finally {
                dismissLoadingDialog()
            }
            if (result.success) {
                BxUi.toast(this@PreConfirmActivity,
                    if (speeding) R.string.pre_speeding_success else R.string.pre_income_success)
                finish()
            } else {
                BxUi.toast(this@PreConfirmActivity, result.message)
            }
        }
    }

    companion object {
        const val EXTRA_IDS = "init"
        const val EXTRA_SPEEDING = "init2"

        fun start(context: Context, ids: LongArray, speeding: Boolean, relink: BxRelinkParams? = null) {
            val intent = Intent(context, PreConfirmActivity::class.java)
                .putExtra(EXTRA_IDS, ids)
                .putExtra(EXTRA_SPEEDING, speeding)
            BxRelinkParams.put(intent, relink)
            if (context !is android.app.Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
