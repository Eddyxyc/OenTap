package com.oentap.ledger.detail.extra

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.ImageView
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.oentap.ledger.R
import com.oentap.ledger.account.AccountRepository
import com.oentap.ledger.appwidget.AppWidgetRefresher
import com.oentap.ledger.core.util.AmountUtils
import com.oentap.ledger.core.util.CategoryIconBinder
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.AccountEntity
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.data.entity.DetailLinkEntity
import com.oentap.ledger.data.entity.SubCategoryEntity
import com.oentap.ledger.data.repo.bookIdMatches
import com.oentap.ledger.detail.DetailFormat
import com.oentap.ledger.ui.AmountLabel
import com.oentap.ledger.ui.FormButtons
import com.oentap.ledger.ui.GlassPage
import com.oentap.ledger.ui.GlassPageLayout
import com.oentap.ledger.ui.LedgerNotice
import com.oentap.ledger.ui.SettlementMetric
import com.oentap.ledger.ui.SettlementRow
import com.oentap.ledger.ui.pickSettlementAccount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 按原单币种分配金额，保存时将拆出的明细归入同一关联组。 */
class DetailSplitActivity : GlassPage() {
    private val db by lazy { AppDatabase.get(this) }
    private lateinit var rates: CurrencySnapshot
    private var detail by mutableStateOf<DetailEntity?>(null)
    private var accounts: List<AccountEntity> = emptyList()
    private var subCategories: List<SubCategoryEntity> = emptyList()
    private var categories: Map<Long, String> = emptyMap()
    private var oldAmount = 0.0
    private var refunded = 0.0
    private val splits = mutableStateListOf<SplitItem>()
    private var saving by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch { loadData() }
    }

    private suspend fun loadData() {
        val id = intent.getLongExtra(EXTRA_DETAIL_ID, 0L)
        val entity = db.detailDao().findById(id)
        if (entity == null || entity.isDelete) {
            ExtraUi.toast(this, R.string.cycle_error)
            finish()
            return
        }
        val bookId = entity.bookId.takeIf { it > 0L } ?: ExtraDb.bookId(this, db)
        rates = CurrencySnapshot.load(db, ExtraDb.bookCurrency(db, bookId))
        accounts = AccountRepository(db).accountsForBook(bookId)
        categories = ExtraDb.categories(db).filter { bookIdMatches(it.bookId, bookId) }.associate { it.id to it.name }
        subCategories = ExtraDb.subCategories(db).filter {
            it.detailType == entity.detailType && bookIdMatches(it.bookId, bookId)
        }
        refunded = ExtraDetail.baseRefund(entity, rates.bookCurrency)
        oldAmount = ExtraDetail.remaining(entity, rates.bookCurrency)
        splits.add(createSplit(entity))
        detail = entity
    }

    private fun createSplit(source: DetailEntity): SplitItem = SplitItem(
        categoryId = source.typeId,
        itemTypeId = source.itemTypeId,
        typeName = source.typeName,
        itemTypeName = source.itemTypeName,
        icon = subCategories.firstOrNull { it.id == source.itemTypeId }?.icon,
        accountId = accounts.firstOrNull { it.id == source.accountId }?.id ?: 0L,
        amount = ExtraRounding.round(oldAmount - sumAmount()).coerceAtLeast(0.0),
        remark = source.remark
    )

    private fun sumAmount(): Double = ExtraRounding.round(splits.sumOf { it.amount })

    private fun amountText(value: Double): String =
        AmountUtils.withCurrency(ExtraRounding.plain(value), rates.code(detail?.currency ?: 0))

    @Composable
    override fun Content() {
        val source = detail
        val state = rememberLazyListState()
        val entries = splits.toList()
        GlassPageLayout(getString(R.string.detail_split_label), actions = {
            if (source != null && !saving) GlassIconButton(onClick = {
                splits.add(createSplit(source))
                state.requestScrollToItem(if (refunded > 0) splits.size else splits.lastIndex)
            }) {
                Icon(painterResource(R.drawable.ot_add), getString(R.string.detail_split_add),
                    Modifier.size(24.dp), tint = MiuixTheme.colorScheme.onSurface)
            }
        }, bottomBar = {
            if (source != null) FormButtons(if (saving) "正在保存…" else "保存拆分", secondaryButton = {
                TextButton(getString(R.string.action_cancel), modifier = Modifier.weight(1f), enabled = !saving,
                    onClick = { finish() })
            }, save = ::save)
        }) { padding, behavior, _ ->
            if (source == null) return@GlassPageLayout
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp)) {
                SplitSummary()
                LazyColumn(state = state, modifier = Modifier.fillMaxSize().nestedScroll(behavior.nestedScrollConnection),
                    contentPadding = PaddingValues(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (refunded > 0) item {
                        LedgerNotice("按退款后的金额拆分，原退款 ${amountText(refunded)} 保留在第一笔明细中。")
                    }
                    itemsIndexed(entries) { index, entry -> SplitCard(index, entry, source.detailType) }
                }
            }
        }
    }

    @Composable
    private fun SplitSummary() {
        val total = sumAmount()
        val remaining = ExtraRounding.round(oldAmount - total)
        val colors = MiuixTheme.colorScheme
        Card(Modifier.fillMaxWidth().padding(top = 10.dp)) {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SettlementMetric(if (refunded > 0) "可拆分" else "原金额", amountText(oldAmount), colors.onSurface)
                SettlementMetric("已分配 · ${splits.size} 笔", amountText(total), colors.primary)
                SettlementMetric(if (remaining < 0) "超出" else "待分配", amountText(kotlin.math.abs(remaining)),
                    if (remaining < 0) colors.error else colors.onSurface)
            }
        }
    }

    @Composable
    private fun SplitCard(index: Int, item: SplitItem, type: Int) {
        val colors = MiuixTheme.colorScheme
        val name = item.itemTypeName ?: item.typeName ?: getString(R.string.new_detail_no_type)
        val account = accounts.firstOrNull { it.id == item.accountId }
        Card(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1.2f).clickable(enabled = !saving, role = Role.Button, onClickLabel = "选择类别") {
                    pickType(index)
                }.padding(start = 16.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AndroidView(factory = { ImageView(it) }, update = { CategoryIconBinder.bindEntryIcon(it, item.icon, name) },
                        modifier = Modifier.size(36.dp))
                    Text(name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 17.sp)
                    Icon(painterResource(R.drawable.ot_down), null, Modifier.size(16.dp), tint = colors.onSurfaceVariantSummary)
                }
                val amountColor = Color(DetailFormat.amountColor(this@DetailSplitActivity, type, 0, false))
                AmountLabel(amountText(item.amount), Modifier.weight(1f)
                    .clickable(enabled = !saving, role = Role.Button, onClickLabel = "修改金额") { pickAmount(index) }
                    .padding(horizontal = 4.dp, vertical = 14.dp), 22.sp, amountColor, TextAlign.End)
                Icon(painterResource(R.drawable.ot_trash), "移除第 " + (index + 1) + " 笔",
                    Modifier.size(48.dp).clickable(enabled = !saving, role = Role.Button) {
                        if (splits.getOrNull(index) === item) splits.removeAt(index)
                    }
                        .padding(14.dp), tint = colors.error)
            }
            SettlementRow(getString(R.string.menu_account), account?.name ?: getString(R.string.new_detail_tip_account_error),
                { pickAccount(index) }, account = account)
            SettlementRow(getString(R.string.auto_widget_remark), item.remark?.takeIf { it.isNotBlank() } ?: "添加备注",
                { pickRemark(index) }, icon = R.drawable.ot_edit)
        }
    }

    private fun pickType(position: Int) {
        val item = splits.getOrNull(position) ?: return
        if (subCategories.isEmpty()) {
            ExtraUi.toast(this, R.string.cycle_tip_no_detail)
            return
        }
        val labels = subCategories.map { sub ->
            val parent = categories[sub.categoryId].orEmpty()
            if (parent.isEmpty()) sub.name else parent + "/" + sub.name
        }
        val checked = subCategories.indexOfFirst { it.id == item.itemTypeId }
        ExtraUi.singleChoice(this, getString(R.string.budget_create_type), labels, checked) { which ->
            val sub = subCategories[which]
            splits[position] = item.copy(itemTypeId = sub.id, categoryId = sub.categoryId,
                itemTypeName = sub.name, typeName = categories[sub.categoryId], icon = sub.icon)
        }
    }

    private fun pickAccount(position: Int) {
        if (saving) return
        val item = splits.getOrNull(position) ?: return
        pickSettlementAccount(accounts, item.accountId) { account ->
            splits[position] = item.copy(accountId = account.id)
        }
    }

    private fun pickAmount(position: Int) {
        val item = splits.getOrNull(position) ?: return
        ExtraUi.inputAmount(this, "拆分金额", item.amount, allowZero = true) { value ->
            splits[position] = item.copy(amount = value)
        }
    }

    private fun pickRemark(position: Int) {
        if (saving) return
        val item = splits.getOrNull(position) ?: return
        ExtraUi.inputText(this, getString(R.string.auto_widget_remark), item.remark) { value ->
            splits[position] = item.copy(remark = value)
        }
    }

    private fun save() {
        if (detail == null || saving) return
        if (splits.size < 2) {
            ExtraUi.toast(this, R.string.detail_split_error_num)
            return
        }
        if (splits.any { it.accountId <= 0L }) {
            ExtraUi.toast(this, R.string.new_detail_tip_account_error)
            return
        }
        val total = sumAmount()
        if (kotlin.math.abs(total - oldAmount) > 0.005) {
            ExtraUi.confirm(
                this,
                getString(R.string.tip),
                getString(
                    R.string.detail_split_error_amount, amountText(total), amountText(oldAmount)
                )
            ) { doSave() }
            return
        }
        doSave()
    }

    private fun doSave() {
        val source = detail ?: return
        if (saving) return
        saving = true
        val entries = splits.toList()
        lifecycleScope.launch {
            try {
                db.withTransaction {
                    val current = db.detailDao().findById(source.id)
                    check(current != null && !current.isDelete && current.lastUpdateTime == source.lastUpdateTime) {
                        getString(R.string.cycle_error)
                    }
                    val linkId = ensureLink(source)
                    val touched = LinkedHashSet<Long>()
                    touched.add(source.accountId)
                    entries.forEachIndexed { index, item ->
                        val target = ExtraDetail.clone(source)
                        target.id = 0L
                        target.time = source.time
                        target.accountId = item.accountId
                        target.typeId = item.categoryId
                        target.itemTypeId = item.itemTypeId
                        target.typeName = item.typeName
                        target.itemTypeName = item.itemTypeName
                        target.linkId = linkId
                        target.remark = item.remark
                        target.from = source.from
                        target.isDelete = false
                        target.lastUpdateTime = System.currentTimeMillis()
                        // 输入的是净额。第一笔还原含退款的原额，并接回已有退款流水，避免余额再抵扣一次。
                        val carryRefund = index == 0 && refunded > 0
                        if (carryRefund) {
                            target.refundAmount = source.refundAmount
                            target.refundCurrencyAmount = refunded
                            target.refundList = source.refundList
                            target.refundAccountId = source.refundAccountId
                        }
                        if (index > 0) {
                            target.preferentialAmount = 0.0
                            target.bxAmount = 0.0
                            target.bxCurrencyAmount = 0.0
                        }
                        val gross = if (carryRefund) item.amount + refunded else item.amount
                        ExtraDetail.setCurrencyAmount(target, gross, source.currency, rates)
                        val account = accounts.firstOrNull { it.id == item.accountId }
                        if (account != null) {
                            ExtraDetail.applyAccountAmount(target, account.currency, rates)
                        } else {
                            target.accountAmount = target.amount
                        }
                        ExtraDb.fillNames(db, target)
                        val newId = db.detailDao().insert(target)
                        if (carryRefund) {
                            db.detailDao().listRefundChildren(source.id, includeDiff = true).forEach { child ->
                                db.detailDao().update(child.copy(cycleId = newId, lastUpdateTime = target.lastUpdateTime))
                            }
                        }
                        touched.add(item.accountId)
                    }
                    db.detailDao().softDelete(source.id, System.currentTimeMillis())
                    ExtraDb.recompute(db, touched)
                }
                AppWidgetRefresher.refresh()
                finish()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                saving = false
                ExtraUi.toast(this@DetailSplitActivity, e.message)
            }
        }
    }

    private suspend fun ensureLink(source: DetailEntity): Long {
        if (source.linkId > 0L && db.detailLinkDao().find(source.linkId) != null) return source.linkId
        return db.detailLinkDao().insert(DetailLinkEntity(name = LINK_SPLIT))
    }

    private data class SplitItem(
        val categoryId: Long,
        val itemTypeId: Long,
        val typeName: String?,
        val itemTypeName: String?,
        val icon: String?,
        val accountId: Long,
        val amount: Double,
        val remark: String?
    )

    companion object {

        private const val EXTRA_DETAIL_ID = "init"
        internal const val LINK_SPLIT = "交易拆分"

        /** 原版 DetailSplitActivity.start(context, detailId)。 */
        fun start(context: Context, detailId: Long) {
            val intent = Intent(context, DetailSplitActivity::class.java)
            intent.putExtra(EXTRA_DETAIL_ID, detailId)
            if (context !is android.app.Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
