package com.oentap.ledger.detail.extra

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.ImageView
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.oentap.ledger.R
import com.oentap.ledger.appwidget.AppWidgetRefresher
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.util.AccountIconBinder
import com.oentap.ledger.core.util.AmountUtils
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.AccountEntity
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.detail.DetailFormat
import com.oentap.ledger.ui.AmountLabel
import com.oentap.ledger.ui.GlassPage
import com.oentap.ledger.ui.LedgerAddButton
import com.oentap.ledger.ui.SettlementMetric
import com.oentap.ledger.widget.EmptyView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 直接从明细进入时即时保存，从记一笔进入时将编辑结果交回主表单。 */
class DetailRefundListActivity : GlassPage() {
    private val db by lazy { AppDatabase.get(this) }
    private val type by lazy { intent.getIntExtra(EXTRA_TYPE, DetailEntity.TYPE_SPEEDING) }
    private val saveDb by lazy { intent.getBooleanExtra(EXTRA_SAVE_DB, false) }
    private val detailId by lazy { intent.getLongExtra(EXTRA_DETAIL_ID, -1L) }
    private val params by lazy { RefundParamsCodec.read(intent) }
    private lateinit var rates: CurrencySnapshot
    private var bookId = 0L
    private var currency = 0
    private var maxAmount = 0.0
    private var accountId = 0L
    private var accounts = emptyMap<Long, AccountEntity>()
    private var records by mutableStateOf(emptyList<RefundRecord>())
    private var ready by mutableStateOf(false)
    private var saving by mutableStateOf(false)
    private var editPosition = -1
    private var pendingResult: RefundRecord? = null
    private val sum get() = ExtraRounding.round(records.sumOf { it.amount })
    private val remaining get() = ExtraRounding.round(maxAmount - sum).coerceAtLeast(0.0)
    private val editor = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val record = RefundCodec.recordFromJson(result.data?.getStringExtra(DetailRefundActivity.EXTRA_RESULT))
            if (record != null) {
                if (ready) applyResult(record) else pendingResult = record
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        editPosition = savedInstanceState?.getInt(STATE_POSITION, -1) ?: -1
        lifecycleScope.launch {
            val main = if (saveDb) db.detailDao().findById(detailId) else null
            if (saveDb && (main == null || main.isDelete)) {
                ExtraUi.toast(this@DetailRefundListActivity, R.string.cycle_error)
                finish()
                return@launch
            }
            bookId = main?.bookId?.takeIf { it > 0 } ?: params?.bookId?.takeIf { it > 0 } ?: ExtraDb.bookId(this@DetailRefundListActivity, db)
            rates = CurrencySnapshot.load(db, ExtraDb.bookCurrency(db, bookId))
            currency = main?.currency ?: intent.getIntExtra(EXTRA_CURRENCY, 0)
            accountId = main?.accountId ?: intent.getLongExtra(EXTRA_ACCOUNT_ID, 0L)
            maxAmount = main?.let(ExtraDetail::currencyAmount) ?: intent.getDoubleExtra(EXTRA_MAX, 0.0)
            accounts = db.accountDao().all().associateBy { it.id }
            records = when {
                main != null -> RefundStore.records(db, main)
                savedInstanceState?.containsKey(STATE_RECORDS) == true -> RefundCodec.listFromJson(savedInstanceState.getString(STATE_RECORDS))
                else -> RefundCodec.listFromJson(intent.getStringExtra(EXTRA_RECORDS))
            }
            ready = true
            pendingResult?.let(::applyResult)
            pendingResult = null
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_POSITION, editPosition)
        if (ready && !saveDb) outState.putString(STATE_RECORDS, RefundCodec.listToJson(records))
        super.onSaveInstanceState(outState)
    }

    private fun amountText(value: Double, currencyId: Int = currency) =
        AmountUtils.withCurrency(AmountUtils.grouped(value), rates.code(currencyId))

    @Composable
    override fun Content() {
        BackHandler {
            if (!saving) {
                if (ready) setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_RESULT, RefundCodec.listToJson(records)))
                finish()
            }
        }
        ListPage(getString(R.string.detail_refund_list)) {
            if (!ready) return@ListPage
            val colors = MiuixTheme.colorScheme
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SettlementMetric("原单金额", amountText(maxAmount), colors.onSurface)
                    SettlementMetric(if (remaining == 0.0) "已全额退款" else "已退款", amountText(sum), colors.primary)
                    SettlementMetric("剩余可退", amountText(remaining), colors.onSurface)
                }
            }
            val backdrop = rememberLayerBackdrop()
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().layerBackdrop(backdrop).background(colors.surface)) {
                    if (records.isEmpty()) {
                        AndroidView(factory = { EmptyView(it).apply { setText(R.string.detail_refund_amount_none) } },
                            modifier = Modifier.fillMaxWidth().align(Alignment.Center).padding(bottom = 76.dp))
                    } else {
                        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(top = 10.dp, bottom = 90.dp)) {
                            itemsIndexed(records) { index, record -> RefundRow(index, record) }
                        }
                    }
                }
                if (remaining > 0 && !saving) {
                    val alignment = when (Settings.get(this@DetailRefundListActivity).fabPosition) {
                        1 -> Alignment.BottomCenter
                        2 -> Alignment.BottomStart
                        else -> Alignment.BottomEnd
                    }
                    LedgerAddButton(backdrop, onClick = { openEditor(-1) }, label = getString(R.string.add_refund),
                        modifier = Modifier.align(alignment).padding(horizontal = 4.dp, vertical = 2.dp))
                }
            }
        }
    }

    @Composable
    private fun RefundRow(index: Int, record: RefundRecord) {
        val colors = MiuixTheme.colorScheme
        val account = accounts[record.accountId]
        val outgoing = type == DetailEntity.TYPE_INCOME
        val direction = if (outgoing) DetailEntity.TYPE_SPEEDING else DetailEntity.TYPE_INCOME
        val amountColor = Color(DetailFormat.amountColor(this, direction, DetailEntity.BX_NONE, false))
        val formatted = (if (outgoing) "-" else "+") + amountText(record.amount, record.currency)
        val remark = record.remark?.trim()?.takeUnless { it.endsWith("-退款") }.orEmpty()
        Card(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().combinedClickable(enabled = !saving, role = Role.Button,
                onClickLabel = "编辑退款", onLongClickLabel = "删除退款",
                onClick = { openEditor(index) }, onLongClick = { confirmRemove(index) })
                .padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AndroidView(factory = { ImageView(it) }, update = { AccountIconBinder.bind(it, account) },
                    modifier = Modifier.size(40.dp).background(colors.primary.copy(.07f), CircleShape).padding(7.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(account?.name ?: record.accountName ?: "历史退款", Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        AmountLabel(formatted, Modifier.weight(1.2f), 18.sp, amountColor, TextAlign.End)
                    }
                    Text(if (record.summaryOnly) "仅有退款总额" else ExtraUi.dateTimeText(record.time),
                        fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
                    if (remark.isNotBlank()) Text(remark, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (record.diff > 0) Text(getString(R.string.detail_refund_amount2, amountText(record.diff, record.currency)),
                        fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
                }
                Icon(painterResource(R.drawable.ot_arrow), null, Modifier.size(16.dp), tint = colors.onSurfaceVariantSummary)
            }
        }
    }

    private fun openEditor(position: Int) {
        if (saving) return
        val existing = records.getOrNull(position)
        editPosition = position
        val record = existing ?: RefundRecord(amount = remaining, currency = currency, accountId = accountId)
        val prefill = if (existing == null) params?.copy(bookId = bookId) else null
        editor.launch(DetailRefundActivity.create(this, type, record, editMode = existing != null,
            params = prefill ?: RefundParams(bookId = bookId), limit = remaining + (existing?.amount ?: 0.0)))
    }

    private fun confirmRemove(position: Int) {
        ExtraUi.confirm(this, getString(R.string.action_delete), getString(R.string.detail_refund_delete)) {
            persist(records.filterIndexed { index, _ -> index != position })
        }
    }

    private fun applyResult(record: RefundRecord) {
        val index = editPosition
        editPosition = -1
        val updated = records.toMutableList()
        when {
            index == -1 && record.amount > 0 -> updated.add(record)
            index !in updated.indices -> return
            record.amount <= 0 -> updated.removeAt(index)
            else -> updated[index] = record
        }
        persist(updated)
    }

    private fun persist(updated: List<RefundRecord>) {
        if (saving) return
        if (!saveDb) {
            records = updated
            return
        }
        saving = true
        lifecycleScope.launch {
            try {
                db.withTransaction {
                    val main = checkNotNull(db.detailDao().findById(detailId))
                    val previous = RefundStore.records(db, main)
                    check(!main.isDelete && previous.size == records.size && previous.indices.all { index ->
                        previous[index].copy(accountName = null) == records[index].copy(accountName = null)
                    })
                    check(updated.sumOf { it.amount } <= ExtraDetail.currencyAmount(main) + 0.005)
                    val touched = RefundStore.apply(db, main, updated, rates)
                    ExtraDb.recompute(db, touched)
                }
                records = updated
                AppWidgetRefresher.refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ExtraUi.toast(this@DetailRefundListActivity, R.string.auto_confirm_save_failed)
            } finally {
                saving = false
            }
        }
    }

    companion object {

        private const val STATE_POSITION = "edit_position"
        private const val STATE_RECORDS = "refund_records"

        private const val EXTRA_TYPE = "init5"
        private const val EXTRA_RECORDS = "init"
        private const val EXTRA_MAX = "init2"
        private const val EXTRA_ACCOUNT_ID = "init3"
        private const val EXTRA_CURRENCY = "init4"
        private const val EXTRA_SAVE_DB = "init6"
        private const val EXTRA_DETAIL_ID = "init7"

        /** 返回：最新退款记录列表 JSON。 */
        const val EXTRA_RESULT = "result"

        /** 与原版 DetailRefundListActivity.create 参数一一对应。 */
        fun create(
            context: Context,
            type: Int,
            records: List<RefundRecord>,
            maxAmount: Double,
            accountId: Long,
            currency: Int,
            saveDb: Boolean,
            detailId: Long,
            params: RefundParams? = null
        ): Intent {
            val intent = Intent(context, DetailRefundListActivity::class.java)
            intent.putExtra(EXTRA_TYPE, type)
            intent.putExtra(EXTRA_RECORDS, RefundCodec.listToJson(records))
            intent.putExtra(EXTRA_MAX, maxAmount)
            intent.putExtra(EXTRA_ACCOUNT_ID, accountId)
            intent.putExtra(EXTRA_CURRENCY, currency)
            intent.putExtra(EXTRA_SAVE_DB, saveDb)
            intent.putExtra(EXTRA_DETAIL_ID, detailId)
            RefundParamsCodec.write(intent, params)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return intent
        }

        /** 便捷入口：直接按明细打开（自动读取已退款记录与上限）。 */
        fun start(context: Context, detail: DetailEntity) {
            context.startActivity(
                create(
                    context,
                    detail.detailType,
                    emptyList(),
                    if (detail.currencyAmount != 0.0) detail.currencyAmount else detail.amount,
                    detail.accountId,
                    detail.currency,
                    true,
                    detail.id
                )
            )
        }
    }
}
