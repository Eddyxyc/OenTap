package com.oentap.ledger.detail.extra

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.oentap.ledger.R
import com.oentap.ledger.account.AccountRepository
import com.oentap.ledger.appwidget.AppWidgetRefresher
import com.oentap.ledger.core.util.AmountUtils
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.AccountEntity
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.ui.GlassPage
import com.oentap.ledger.ui.GlassPageLayout
import com.oentap.ledger.ui.SettlementForm
import com.oentap.ledger.ui.SettlementRow
import com.oentap.ledger.ui.pickSettlementAccount
import com.oentap.ledger.widget.keyboard.KeyboardWidget
import com.oentap.ledger.widget.keyboard.OnKbConfirmListener
import com.oentap.ledger.widget.keyboard.OnKbTextChangeListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.preference.SwitchPreference

/** 明细菜单直接写入退款，记一笔和记录列表通过 Activity 结果接收本次修改。 */
class DetailRefundActivity : GlassPage(), OnKbTextChangeListener, OnKbConfirmListener {
    private val db by lazy { AppDatabase.get(this) }
    private val editMode by lazy { intent.getBooleanExtra(EXTRA_EDIT, false) }
    private val saveDb by lazy { intent.getBooleanExtra(EXTRA_SAVE_DB, false) }
    private val detailId by lazy { intent.getLongExtra(EXTRA_DETAIL_ID, -1L) }
    private val income by lazy { intent.getIntExtra(EXTRA_TYPE, 0) == DetailEntity.TYPE_INCOME }
    private val original by lazy { RefundCodec.recordFromJson(intent.getStringExtra(EXTRA_RECORD)) ?: RefundRecord() }
    private val keyboard by lazy {
        KeyboardWidget(this).apply {
            setType(if (editMode) 3 else 2)
            setKbOnTextChangeListener(this@DetailRefundActivity)
            setKbOnConfirmListener(this@DetailRefundActivity)
        }
    }
    private lateinit var rates: CurrencySnapshot
    private var currency = 0
    private var limit = 0.0
    private var accounts = emptyList<AccountEntity>()
    private var account by mutableStateOf<AccountEntity?>(null)
    private var amount by mutableDoubleStateOf(0.0)
    private var accountAmount by mutableDoubleStateOf(0.0)
    private var time by mutableLongStateOf(0L)
    private var remark by mutableStateOf("")
    private var rememberAccount by mutableStateOf(false)
    private var ready by mutableStateOf(false)
    private var saving by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch { loadData(savedInstanceState) }
    }

    private suspend fun loadData(state: Bundle?) {
        val params = RefundParamsCodec.read(intent)
        val main = if (saveDb) db.detailDao().findById(detailId) else null
        if (saveDb && (main == null || main.isDelete)) {
            ExtraUi.toast(this, R.string.cycle_error)
            finish()
            return
        }
        val bookId = main?.bookId?.takeIf { it > 0 } ?: params?.bookId?.takeIf { it > 0 } ?: ExtraDb.bookId(this, db)
        rates = CurrencySnapshot.load(db, ExtraDb.bookCurrency(db, bookId))
        currency = main?.currency ?: original.currency
        limit = if (main != null) {
            ExtraDetail.remaining(main, rates.bookCurrency) + if (editMode) original.amount else 0.0
        } else intent.getDoubleExtra(EXTRA_LIMIT, 0.0)
        val restored = RefundCodec.recordFromJson(state?.getString(STATE_RECORD))
        val prefill = params?.takeUnless { editMode }
        amount = restored?.amount ?: prefill?.amount?.takeIf { it > 0 } ?: original.amount
        time = restored?.time ?: prefill?.time?.takeIf { it > 0L } ?: original.time.takeIf { it > 0L } ?: System.currentTimeMillis()
        remark = restored?.remark ?: prefill?.remark ?: original.remark.orEmpty()
        accounts = AccountRepository(db).accountsForBook(bookId)
        val locked = if (editMode) 0L else RefundStore.rememberedAccountId(db, income)
        val remembered = accounts.firstOrNull { it.id == locked }
        rememberAccount = if (restored == null) remembered != null else state?.getBoolean(STATE_REMEMBER) == true
        val choices = listOfNotNull(restored?.accountId, remembered?.id, prefill?.accountId, original.accountId, main?.accountId)
        account = choices.firstNotNullOfOrNull { id -> accounts.firstOrNull { it.id == id } } ?: accounts.firstOrNull()
        val saved = restored ?: original.takeIf { editMode }
        accountAmount = saved?.accountAmount?.takeIf { it > 0 && saved.accountId == account?.id } ?: convertedAmount()
        keyboard.resetAmount(AmountUtils.plain(amount))
        ready = true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (ready) {
            outState.putString(STATE_RECORD, RefundCodec.recordToJson(buildRecord()))
            outState.putBoolean(STATE_REMEMBER, rememberAccount)
        }
        super.onSaveInstanceState(outState)
    }

    @Composable
    override fun Content() {
        BackHandler(enabled = saving) { }
        GlassPageLayout(if (editMode) "编辑退款" else getString(R.string.detail_refund),
            actions = {}, bottomBar = {}, expandable = false) { padding, _, _ ->
            if (!ready) return@GlassPageLayout
            val title = if (currency == rates.bookCurrency) getString(R.string.detail_refund_title)
                else getString(R.string.detail_refund_title_currency, rates.code(currency))
            val available = if (limit > 0) "本次可退 " + AmountUtils.withCurrency(AmountUtils.grouped(limit), rates.code(currency)) else null
            Box(Modifier.fillMaxSize().padding(padding)) {
                SettlementForm(title, AmountUtils.grouped(amount), ::editAmount, keyboard, available) {
                    Card {
                        val selected = account
                        SettlementRow(getString(if (income) R.string.batch_account else R.string.bx_account_title),
                            selected?.name ?: getString(R.string.detail_refund_none), ::pickAccount,
                            account = selected, icon = R.drawable.ot_wallet)
                        if (selected != null && selected.currency != currency) {
                            SettlementRow(getString(R.string.detail_refund_account_amount),
                                AmountUtils.withCurrency(AmountUtils.grouped(accountAmount), rates.code(selected.currency).ifEmpty { "CNY" }),
                                ::editAccountAmount, icon = R.drawable.ot_swap)
                        }
                    }
                    Card {
                        SettlementRow(getString(R.string.detail_refund_date), ExtraUi.dateText(time),
                            { ExtraUi.pickDate(this@DetailRefundActivity, time) { time = it } }, icon = R.drawable.ot_calendar)
                        SettlementRow(getString(R.string.detail_refund_time), ExtraUi.clockText(time),
                            { ExtraUi.pickTime(this@DetailRefundActivity, time) { time = it } }, icon = R.drawable.ot_clock)
                        SettlementRow(getString(R.string.auto_widget_remark), remark.ifBlank { "添加备注" },
                            { ExtraUi.inputText(this@DetailRefundActivity, getString(R.string.auto_widget_remark), remark) { remark = it } },
                            icon = R.drawable.ot_edit)
                    }
                    if (!editMode) Card {
                        SwitchPreference(title = getString(if (income) R.string.detail_refund_account_ckb_income
                            else R.string.detail_refund_account_ckb_speeding),
                            checked = rememberAccount, onCheckedChange = { rememberAccount = it })
                    }
                }
            }
        }
    }

    private fun convertedAmount(): Double = account?.let { rates.convert(amount, currency, it.currency) } ?: 0.0

    private fun pickAccount() {
        pickSettlementAccount(accounts, account?.id ?: 0L) {
            if (account?.id != it.id) {
                account = it
                accountAmount = convertedAmount()
            }
        }
    }

    private fun editAmount() {
        ExtraUi.inputAmount(this, getString(R.string.detail_refund_title), amount) { value ->
            val text = AmountUtils.plain(value)
            keyboard.resetAmount(text)
            onTextChange(text)
        }
    }

    private fun editAccountAmount() {
        val current = account ?: return
        val code = rates.code(current.currency).ifEmpty { "CNY" }
        ExtraUi.inputAmount(this, getString(R.string.currency_detail_amount1, code), accountAmount, allowZero = true) {
            accountAmount = it
        }
    }

    override fun onTextChange(value: String) {
        amount = value.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
        accountAmount = convertedAmount()
    }

    override fun onConfirm(recreate: Boolean, fromCalculator: Boolean) {
        if (saving || !ready || isFinishing) return
        when {
            recreate && editMode -> ExtraUi.confirm(this, getString(R.string.action_delete),
                getString(R.string.detail_refund_delete)) { submit(original.copy(amount = 0.0)) }
            amount <= 0.0 -> ExtraUi.toast(this, R.string.common_error_amount_invalid)
            account == null -> ExtraUi.toast(this, R.string.new_detail_tip_account_error)
            limit > 0 && amount > limit + 0.005 -> ExtraUi.toast(this, "退款金额不能超过 " + AmountUtils.plain(limit))
            else -> submit(buildRecord())
        }
    }

    private fun buildRecord() = original.copy(
        amount = ExtraRounding.round(amount), currency = currency, time = time, accountId = account?.id ?: 0L,
        accountName = account?.name, remark = remark.trim(), baseAmount = rates.toBook(amount, currency), summaryOnly = false,
        accountAmount = accountAmount.takeIf { it > 0.0 } ?: convertedAmount()
    )

    private fun submit(target: RefundRecord) {
        if (saving) return
        saving = true
        val locked = if (rememberAccount) target.accountId else 0L
        lifecycleScope.launch {
            try {
                db.withTransaction {
                    if (saveDb) {
                        val main = checkNotNull(db.detailDao().findById(detailId))
                        check(!main.isDelete)
                        val records = RefundStore.records(db, main).toMutableList()
                        if (editMode) {
                            val index = records.indexOfFirst { it.time == original.time && it.accountId == original.accountId && it.amount == original.amount }
                            check(index >= 0)
                            records.removeAt(index)
                        }
                        if (target.amount > 0) records.add(target)
                        check(records.sumOf { it.amount } <= ExtraDetail.currencyAmount(main) + 0.005)
                        val touched = RefundStore.apply(db, main, records, rates)
                        ExtraDb.recompute(db, touched)
                    }
                    if (!editMode) RefundStore.rememberAccount(db, income, locked)
                }
                if (saveDb) {
                    AppWidgetRefresher.refresh()
                    ExtraUi.toast(this@DetailRefundActivity, R.string.save_success)
                    setResult(Activity.RESULT_OK)
                } else {
                    setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_RESULT, RefundCodec.recordToJson(target))
                        .putExtra(EXTRA_RESULT_EDIT, editMode))
                }
                finish()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                saving = false
                ExtraUi.toast(this@DetailRefundActivity, R.string.auto_confirm_save_failed)
            }
        }
    }

    companion object {

        private const val STATE_RECORD = "record"
        private const val STATE_REMEMBER = "remember"
        private const val EXTRA_LIMIT = "refund_limit"
        private const val EXTRA_TYPE = "init3"
        private const val EXTRA_RECORD = "init"
        private const val EXTRA_EDIT = "init2"
        private const val EXTRA_SAVE_DB = "init4"
        private const val EXTRA_DETAIL_ID = "init5"

        /** 返回：退款记录 JSON（RefundCodec.recordToJson）。 */
        const val EXTRA_RESULT = "result"

        /** 返回：是否编辑态（true 时 [EXTRA_RESULT] 是一条已存在的记录，amount=0 表示删除）。 */
        const val EXTRA_RESULT_EDIT = "result_edit"

        /**
         * 与原版 DetailRefundActivity.create 参数一一对应。
         * @param type 明细类型（0 支出 / 1 收入）
         * @param editMode 编辑已有退款记录
         * @param saveDb 直接落库（否则把结果回传给调用方）
         * @param detailId 原明细 id（saveDb 时必填）
         */
        fun create(
            context: Context,
            type: Int,
            record: RefundRecord,
            editMode: Boolean = false,
            saveDb: Boolean = false,
            detailId: Long = -1L,
            params: RefundParams? = null,
            limit: Double = 0.0
        ): Intent {
            val intent = Intent(context, DetailRefundActivity::class.java)
            intent.putExtra(EXTRA_TYPE, type)
            intent.putExtra(EXTRA_RECORD, RefundCodec.recordToJson(record))
            intent.putExtra(EXTRA_EDIT, editMode)
            intent.putExtra(EXTRA_SAVE_DB, saveDb)
            intent.putExtra(EXTRA_DETAIL_ID, detailId)
            intent.putExtra(EXTRA_LIMIT, limit)
            RefundParamsCodec.write(intent, params)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return intent
        }

        fun start(
            context: Context,
            type: Int,
            record: RefundRecord,
            editMode: Boolean = false,
            saveDb: Boolean = false,
            detailId: Long = -1L,
            params: RefundParams? = null
        ) {
            context.startActivity(create(context, type, record, editMode, saveDb, detailId, params))
        }
    }
}
