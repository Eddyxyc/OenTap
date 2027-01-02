package com.oentap.ledger.extra

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.ImageView
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.room.withTransaction
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.oentap.ledger.R
import com.oentap.ledger.account.AccountCredit
import com.oentap.ledger.account.AccountRepository
import com.oentap.ledger.account.AccountTypes
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.util.AccountIconBinder
import com.oentap.ledger.core.util.AmountUtils
import com.oentap.ledger.core.widget.WidgetUtils
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.AccountEntity
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.detail.DetailActions
import com.oentap.ledger.detail.DetailOpen
import com.oentap.ledger.detail.DetailRowRenderer
import com.oentap.ledger.main.entry.DetailCreateActivity
import com.oentap.ledger.ui.AmountLabel
import com.oentap.ledger.ui.AmountPanel
import com.oentap.ledger.ui.GlassPage
import com.oentap.ledger.ui.LedgerAction
import com.oentap.ledger.ui.LedgerAddButton
import com.oentap.ledger.ui.LedgerSegments
import com.oentap.ledger.ui.showLedgerActions
import com.oentap.ledger.ui.showLedgerMessage
import com.oentap.ledger.ui.showLedgerPicker
import com.oentap.ledger.widget.EmptyView
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 对账按账户汇总，筛选只影响列表，余额和批量操作始终针对整个账户。 */
class AccountDetailCheckActivity : GlassPage() {
    private val accountId by lazy { intent.getLongExtra(EXTRA_ID, -1L) }
    private val database by lazy { AppDatabase.get(this) }
    private val repository by lazy { AccountRepository(database) }
    private val renderer = DetailRowRenderer(showDate = true)
    private val adapter = ExtraReconcileAdapter(
        renderer = renderer,
        onCheck = ::toggleCheck,
        onClick = { DetailOpen.open(this, it) },
        onLongClick = { DetailActions.show(this, it, onChanged = ::reloadAsync) }
    )
    private var loading: Job? = null
    private var account by mutableStateOf<AccountEntity?>(null)
    private var balance by mutableDoubleStateOf(0.0)
    private var mode by mutableIntStateOf(MODE_UNCHECKED)
    private var details: List<DetailEntity> = emptyList()
    private var counts by mutableStateOf(listOf(0, 0, 0))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = savedInstanceState?.getInt(STATE_MODE, MODE_UNCHECKED) ?: MODE_UNCHECKED
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_MODE, mode)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        // 新增、编辑和返回都从数据库刷新，保留本页选择的核对状态。
        reloadAsync()
    }

    private fun reloadAsync() {
        loading?.cancel()
        loading = lifecycleScope.launch {
            val entity = repository.account(accountId)
            if (entity == null || entity.isDelete) {
                finish()
                return@launch
            }
            val rows = repository.detailsOf(accountId)
            renderer.accountNames = repository.accounts().associate { it.id to it.name }
            account = entity
            details = rows
            val detailBalance = AccountRepository.balanceOf(accountId, rows)
            val installment = if (AccountTypes.isCredit(entity.type)) {
                AccountCredit.installmentRemaining(entity, database.cycleDao().listByAccount(accountId))
            } else 0.0
            balance = AccountCredit.balanceWithInstallments(entity, detailBalance, installment)
            val checked = rows.count(ExtraReconciliation::isChecked)
            counts = listOf(rows.size - checked, checked, rows.size)
            showFilteredRows()
        }
    }

    private fun showFilteredRows() {
        val filtered = when (mode) {
            MODE_CHECKED -> details.filter(ExtraReconciliation::isChecked)
            MODE_ALL -> details
            else -> details.filterNot(ExtraReconciliation::isChecked)
        }
        adapter.submit(filtered)
    }

    @Composable
    override fun Content() {
        val entity = account
        ListPage(getString(R.string.account_reconciliation), actions = {
            if (entity != null) {
                GlassIconButton(onClick = ::showActions) {
                    Icon(painterResource(R.drawable.ot_more), getString(R.string.detail_option_more),
                        Modifier.size(24.dp), tint = MiuixTheme.colorScheme.onSurface)
                }
            }
        }) {
            if (entity == null) return@ListPage
            AccountSummary(entity)
            val labels = listOf(R.string.account_reconciliation_uncheck, R.string.account_reconciliation_checked,
                R.string.detail_type_all)
            LedgerSegments(
                tabs = labels.mapIndexed { index, label -> getString(label) + " " + counts[index] },
                selectedMode = mode,
                modifier = Modifier.padding(vertical = 10.dp)
            ) { selected ->
                mode = selected
                showFilteredRows()
            }
            ReconciliationList()
        }
    }

    @Composable
    private fun AccountSummary(entity: AccountEntity) {
        val colors = MiuixTheme.colorScheme
        val credit = AccountTypes.isCredit(entity.type)
        val label = if (credit) R.string.account_create_credit_limit_balance else R.string.account_create_amount
        val amount = if (credit) AccountCredit.available(entity, balance) else balance
        val settings = Settings.get(this)
        val value = when {
            settings.hideAmount -> getString(R.string.account_hide_amount)
            settings.amountCompact -> AmountUtils.compactGrouped(amount)
            else -> AmountUtils.grouped(amount)
        }
        Card {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AndroidView(factory = { ImageView(it) }, update = { AccountIconBinder.bind(it, entity) },
                    modifier = Modifier.size(42.dp).background(colors.primary.copy(.07f), CircleShape).padding(6.dp))
                Text(entity.name, Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.Medium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    Text(getString(label), fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
                    AmountLabel(value, Modifier.fillMaxWidth(), size = 20.sp, align = TextAlign.End)
                }
            }
        }
    }

    @Composable
    private fun ReconciliationList() {
        val backdrop = rememberLayerBackdrop()
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().layerBackdrop(backdrop).background(MiuixTheme.colorScheme.surface)) {
                AndroidView(factory = { context ->
                    RecyclerView(context).apply {
                        id = R.id.rv_list
                        layoutManager = LinearLayoutManager(context)
                        adapter = this@AccountDetailCheckActivity.adapter
                        clipToPadding = false
                        setPadding(0, 0, 0, WidgetUtils.dp(context, 88f))
                    }
                }, modifier = Modifier.fillMaxSize())
                if (counts[mode] == 0) {
                    val message = when {
                        counts[MODE_ALL] == 0 -> R.string.chart_detail_empty_tip_account
                        mode == MODE_CHECKED -> R.string.account_reconciliation_empty_checked
                        else -> R.string.account_reconciliation_empty_unchecked
                    }
                    AndroidView(factory = { EmptyView(it) }, update = { it.setText(message) },
                        modifier = Modifier.fillMaxWidth().align(Alignment.Center).padding(bottom = 76.dp))
                }
            }
            val alignment = when (Settings.get(this@AccountDetailCheckActivity).fabPosition) {
                1 -> Alignment.BottomCenter
                2 -> Alignment.BottomStart
                else -> Alignment.BottomEnd
            }
            LedgerAddButton(backdrop, onClick = {
                DetailCreateActivity.startForAccount(this@AccountDetailCheckActivity, accountId)
            }, modifier = Modifier.align(alignment).padding(horizontal = 4.dp, vertical = 2.dp))
        }
    }

    private fun showActions() {
        showLedgerActions(getString(R.string.account_reconciliation), listOf(
            LedgerAction(getString(R.string.account_reconciliation_confirm_title), R.drawable.ot_check) {
                confirmMarkAll(true)
            },
            LedgerAction(getString(R.string.account_reconciliation_not_confirm_title), R.drawable.ot_cycle) {
                confirmMarkAll(false)
            },
            LedgerAction(getString(R.string.account_reconciliation_adjust), R.drawable.ot_calc, run = ::showBalanceAdjustDialog)
        ), subtitle = account?.name)
    }

    private fun confirmMarkAll(checked: Boolean) {
        val title = if (checked) R.string.account_reconciliation_confirm_title else R.string.account_reconciliation_not_confirm_title
        val message = if (checked) R.string.account_reconciliation_confirm_msg else R.string.account_reconciliation_not_confirm_msg
        showLedgerMessage(getText(title), getText(message)) {
            lifecycleScope.launch {
                val count = database.withTransaction {
                    ExtraReconciliation.markAll(database, repository.detailsOf(accountId), checked)
                }
                if (count <= 0) {
                    toast(getString(R.string.account_reconciliation_no_tip))
                } else {
                    toast(
                        getString(
                            if (checked) R.string.account_reconciliation_confirm_tip
                            else R.string.account_reconciliation_no_confirm_tip,
                            count
                        )
                    )
                }
                reloadAsync()
            }
        }
    }

    private fun toggleCheck(detail: DetailEntity, checked: Boolean) {
        lifecycleScope.launch {
            database.withTransaction {
                val current = database.detailDao().findById(detail.id) ?: return@withTransaction
                if (!current.isDelete && (current.accountId == accountId || current.account2Id == accountId)) {
                    ExtraReconciliation.setChecked(database, current, checked)
                }
            }
            reloadAsync()
        }
    }

    /** 输入实际余额，与账面差额写一条「余额变更」明细。 */
    private fun showBalanceAdjustDialog() {
        val entity = account ?: return
        showLedgerPicker { close ->
            AmountPanel(getString(R.string.account_create_amount), balance, close, signed = true) { actual ->
                val delta = AccountRepository.round(actual - balance)
                if (delta == 0.0) {
                    toast(getString(R.string.account_balance_edit_tip, "0.00"))
                    return@AmountPanel
                }
                lifecycleScope.launch {
                    val settings = Settings.get(this@AccountDetailCheckActivity)
                    var bookId = settings.currentBookId
                    if (bookId <= 0L) {
                        bookId = repository.bookId()
                        settings.currentBookId = bookId
                    }
                    database.withTransaction {
                        repository.addBalanceChangeDetail(entity, delta, bookId)
                        repository.recomputeBalance(entity.id)
                    }
                    toast(getString(R.string.account_balance_edit_tip, AmountUtils.trim(delta)))
                    reloadAsync()
                }
            }
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val EXTRA_ID = "init"
        private const val MODE_UNCHECKED = 0
        private const val MODE_CHECKED = 1
        private const val MODE_ALL = 2
        private const val STATE_MODE = "reconciliation.mode"

        fun create(context: Context, accountId: Long): Intent =
            Intent(context, AccountDetailCheckActivity::class.java).putExtra(EXTRA_ID, accountId)

        fun start(context: Context, accountId: Long) {
            context.startActivity(create(context, accountId))
        }
    }
}
