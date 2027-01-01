package com.oentap.ledger.detail

import android.content.Intent
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.ThemeAccent
import com.oentap.ledger.core.base.GlassViewActivity
import com.oentap.ledger.core.util.AmountUtils
import com.oentap.ledger.core.widget.WidgetUtils
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.data.entity.DetailLinkEntity
import com.oentap.ledger.data.repo.LedgerRepository
import com.oentap.ledger.databinding.DetailBatchEditLayoutBinding
import com.oentap.ledger.databinding.DetailListItemBinding
import com.oentap.ledger.extra.ExtraReconciliation
import com.oentap.ledger.ui.BatchAction
import com.oentap.ledger.ui.BatchActionBar
import com.oentap.ledger.ui.bindBatchCheck
import com.oentap.ledger.ui.chooseOne
import com.oentap.ledger.ui.ledgerContent
import com.oentap.ledger.ui.showLedgerMessage
import kotlinx.coroutines.launch

/** 明细、搜索、账户、日历和报表等列表的批量选择。 */
abstract class BatchSelectAdapter(
    private val onClick: (DetailEntity) -> Unit,
    private val onLongClick: (DetailEntity) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    val renderer = DetailRowRenderer()
    var selectionMode = false
        internal set
    internal val selected = linkedSetOf<Long>()
    internal var onSelectionChanged: (() -> Unit)? = null

    internal fun select(details: List<DetailEntity>) {
        selected.clear()
        details.mapTo(selected) { it.id }
        notifyDataSetChanged()
        onSelectionChanged?.invoke()
    }

    protected fun bindDetail(binding: DetailListItemBinding, detail: DetailEntity, position: Int) {
        styleDetailRow(binding, position)
        renderer.bind(binding, detail, selectable = selectionMode)
        val checked = selectionMode && detail.id in selected
        binding.ckb.visibility = View.GONE
        binding.batchCheck.bindBatchCheck(if (selectionMode) ToggleableState(checked) else null, binding.root)
        val context = binding.root.context
        val cardColor = WidgetUtils.colorSurfaceContainerLow(context)
        binding.root.setCardBackgroundColor(if (checked) {
            ColorUtils.blendARGB(cardColor, ThemeAccent.primary(context), .14f)
        } else cardColor)
        binding.root.isSelected = checked
        binding.root.setOnClickListener {
            if (selectionMode) {
                if (!selected.remove(detail.id)) selected.add(detail.id)
                notifyItemChanged(position)
                onSelectionChanged?.invoke()
            } else onClick(detail)
        }
        binding.root.setOnLongClickListener {
            if (selectionMode) it.performClick() else onLongClick(detail)
            true
        }
    }
}

class DetailBatchBars(
    private val activity: AppCompatActivity,
    private val binding: DetailBatchEditLayoutBinding,
    private val adapter: BatchSelectAdapter,
    private val list: RecyclerView,
    /** 当前列表里已加载的明细（全选 / 金额合计 / 批量操作的数据源）。 */
    private val details: () -> List<DetailEntity>,
    /** 当前账本（迁移时排除自己）。 */
    private val bookId: () -> Long,
    /** 操作结束或退出批量模式后刷新列表。 */
    private val onFinished: () -> Unit,
    /** 进入（true）/退出（false）批量模式的页面修饰。 */
    private val onChrome: (Boolean) -> Unit = {}
) {

    private data class Selection(val count: Int = 0, val total: Int = 0, val summary: String = "")

    private var selection by mutableStateOf(Selection())
    private var normalPadding = list.paddingBottom
    val selectionMode get() = adapter.selectionMode

    fun setup() {
        adapter.onSelectionChanged = ::update
        val actions = listOf(
            BatchAction(activity.getString(R.string.action_edit), R.drawable.ot_edit, run = ::openBatchEdit),
            BatchAction(activity.getString(R.string.action_check), R.drawable.ot_check, run = ::markSelectedChecked),
            BatchAction(activity.getString(R.string.action_migrate), R.drawable.ic_book_move, run = ::migrateSelected),
            BatchAction(activity.getString(R.string.action_export), R.drawable.ic_export, run = ::exportSelected),
            BatchAction(activity.getString(R.string.detail_merge), R.drawable.ic_merge, minCount = 2, run = ::mergeSelected),
            BatchAction(activity.getString(R.string.detail_link), R.drawable.ic_link, minCount = 2, run = ::linkSelected),
            BatchAction(activity.getString(R.string.action_delete), R.drawable.ot_trash,
                destructive = true, run = ::confirmDeleteSelected)
        )
        binding.root.ledgerContent {
            Box(if (activity is GlassViewActivity) Modifier else Modifier.navigationBarsPadding()) {
                BatchActionBar(
                    count = selection.count,
                    total = selection.total,
                    countLabel = activity.getString(R.string.batch_count, selection.count),
                    actions = actions,
                    onSelectAll = { adapter.select(if (it) details() else emptyList()) },
                    onCancel = ::exit,
                    summary = selection.summary
                )
            }
        }
        // GlassViewActivity 的内容已经在系统安全区内。其余列表保留各自的普通模式留白。
        if (activity !is GlassViewActivity) {
            val basePadding = list.paddingBottom
            ViewCompat.setOnApplyWindowInsetsListener(list) { _, insets ->
                normalPadding = basePadding + insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
                updatePadding()
                insets
            }
            ViewCompat.requestApplyInsets(list)
        }
        binding.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updatePadding() }
    }

    private fun updatePadding() {
        val padding = if (selectionMode) maxOf(normalPadding, binding.root.height) else normalPadding
        if (list.paddingBottom != padding) list.updatePadding(bottom = padding)
    }

    /** 长按进入时预选该笔，关联组的批量入口则从空选择开始。 */
    fun enter(preSelect: DetailEntity? = null) {
        if (selectionMode || details().isEmpty()) return
        adapter.selectionMode = true
        adapter.select(listOfNotNull(preSelect))
        binding.root.visibility = View.VISIBLE
        onChrome(true)
        updatePadding()
    }

    fun exit() {
        if (!selectionMode) return
        adapter.selectionMode = false
        adapter.select(emptyList())
        binding.root.visibility = View.GONE
        onChrome(false)
        updatePadding()
    }

    fun update() {
        if (!selectionMode) return
        val rows = details()
        if (rows.isEmpty()) {
            exit()
            return
        }
        val selected = rows.filter { it.id in adapter.selected }
        // 搜索、过滤和编辑可能让原先选中的明细不再属于当前列表。
        if (selected.size != adapter.selected.size) {
            adapter.selected.retainAll(selected.mapTo(mutableSetOf()) { it.id })
        }
        val settings = Settings.get(activity)
        val summary = selected.groupBy { it.detailType }.toSortedMap().entries.joinToString("  ·  ") { (type, items) ->
            val amount = if (settings.hideAmount) DetailFormat.HIDE_TEXT
                else AmountUtils.display(items.sumOf(DetailGrouping::sumAmount), settings.amountCompact)
            batchTypeLabel(type) + " " + amount
        }
        selection = Selection(selected.size, rows.size, summary)
    }

    // ---------------- 批量操作 ----------------

    private fun selectedIds(): List<Long> = adapter.selected.toList()

    private fun confirmDeleteSelected() {
        val ids = selectedIds()
        if (ids.isEmpty()) return
        activity.showLedgerMessage(activity.getText(R.string.action_delete),
            activity.getString(R.string.batch_delete, ids.size),
            activity.getText(R.string.action_delete)) {
            activity.lifecycleScope.launch {
                val db = AppDatabase.get(activity)
                val repo = LedgerRepository(db)
                ids.forEach { repo.delete(it) }
                db.accountDao().all().forEach { repo.recomputeAccountBalance(it.id) }
                exit()
                onFinished()
            }
        }
    }

    /** 批量对账：标记为已核对（口径同 ExtraReconciliation：refundAccountId == -100）。 */
    private fun markSelectedChecked() {
        val ids = selectedIds()
        if (ids.isEmpty()) return
        activity.lifecycleScope.launch {
            val db = AppDatabase.get(activity)
            ids.forEach { id ->
                db.detailDao().findById(id)?.let { ExtraReconciliation.setChecked(db, it, true) }
            }
            android.widget.Toast.makeText(
                activity,
                activity.getString(R.string.account_reconciliation_confirm_tip, ids.size),
                android.widget.Toast.LENGTH_SHORT
            ).show()
            exit()
            onFinished()
        }
    }

    /** 批量编辑入口（原版 detail/base/i.java case 2）：按类型分组，多类型先选类型。 */
    private fun openBatchEdit() {
        val selected = adapter.selected.toSet()
        if (selected.isEmpty()) return
        val byType = details()
            .filter { selected.contains(it.id) && it.detailType != DetailEntity.TYPE_SYSTEM }
            .groupBy { it.detailType }
        if (byType.isEmpty()) {
            android.widget.Toast.makeText(activity, activity.getString(R.string.batch_no_change), android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        if (byType.size > 1) {
            val types = byType.keys.toList()
            val labels = types.map {
                    activity.getString(R.string.batch_edit_item, byType.getValue(it).size, batchTypeLabel(it))
                }
            activity.chooseOne(activity.getString(R.string.batch_edit_dialog_title), labels, -1) { which ->
                val type = types[which]
                DetailBatchEditActivity.start(activity, byType.getValue(type).map { it.id }.toLongArray(), type)
            }
            return
        }
        val entry = byType.entries.first()
        DetailBatchEditActivity.start(activity, entry.value.map { it.id }.toLongArray(), entry.key)
    }

    private fun batchTypeLabel(type: Int): String = when (type) {
        DetailEntity.TYPE_INCOME -> "收入"
        DetailEntity.TYPE_TRANSFER -> "转账"
        DetailEntity.TYPE_BORROW -> "借贷"
        DetailEntity.TYPE_SYSTEM -> activity.getString(R.string.system)
        else -> "支出"
    }

    /** 批量迁移：移动到其它账本。 */
    private fun migrateSelected() {
        val ids = selectedIds()
        if (ids.isEmpty()) return
        activity.lifecycleScope.launch {
            val db = AppDatabase.get(activity)
            val books = db.accountBookDao().all().filter { it.id != bookId() }
            if (books.isEmpty()) {
                Toast.makeText(activity, "请先创建另一个账本，再迁移明细", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val names = books.map { it.name }.toTypedArray()
            activity.chooseOne(activity.getString(R.string.action_migrate), names.toList(), -1) { which ->
                activity.lifecycleScope.launch {
                    val target = books[which]
                    ids.forEach { id ->
                        db.detailDao().findById(id)?.let { detail ->
                            detail.bookId = target.id
                            detail.lastUpdateTime = System.currentTimeMillis()
                            db.detailDao().update(detail)
                        }
                    }
                    val repo = LedgerRepository(db)
                    db.accountDao().all().forEach { repo.recomputeAccountBalance(it.id) }
                    android.widget.Toast.makeText(
                        activity,
                        activity.getString(R.string.batch_migrate_success, ids.size),
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                    exit()
                    onFinished()
                }
            }
        }
    }

    /** 合并明细：金额相加，保留最早那笔的类别/账户。 */
    private fun mergeSelected() {
        val ids = selectedIds()
        if (ids.size < 2) return
        activity.showLedgerMessage(activity.getText(R.string.detail_merge),
            activity.getString(R.string.detail_merge_msg, ids.size)) {
            activity.lifecycleScope.launch {
                val db = AppDatabase.get(activity)
                val repo = LedgerRepository(db)
                val list = ids.mapNotNull { db.detailDao().findById(it) }.sortedBy { it.time }
                if (list.size < 2) return@launch
                val base = list.first()
                base.amount = list.sumOf { it.amount }
                base.lastUpdateTime = System.currentTimeMillis()
                db.detailDao().update(base)
                list.drop(1).forEach { repo.delete(it.id) }
                db.accountDao().all().forEach { repo.recomputeAccountBalance(it.id) }
                exit()
                onFinished()
            }
        }
    }

    /** 关联明细：给选中的多笔明细打上同一个 linkId。 */
    private fun linkSelected() {
        val ids = selectedIds()
        if (ids.size < 2) return
        activity.showLedgerMessage(activity.getText(R.string.detail_link),
            activity.getString(R.string.batch_link, ids.size)) {
            activity.lifecycleScope.launch {
                val db = AppDatabase.get(activity)
                val linkId = db.detailLinkDao().insert(
                    DetailLinkEntity(name = activity.getString(R.string.detail_link_default_name))
                )
                ids.forEach { id ->
                    db.detailDao().findById(id)?.let { detail ->
                        detail.linkId = linkId
                        detail.lastUpdateTime = System.currentTimeMillis()
                        db.detailDao().update(detail)
                    }
                }
                android.widget.Toast.makeText(
                    activity,
                    activity.getString(R.string.batch_link_success),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                exit()
                onFinished()
            }
        }
    }

    /** 导出明细：把选中明细拼成 CSV 文本分享。 */
    private fun exportSelected() {
        val selected = adapter.selected.toSet()
        val list = details().filter { selected.contains(it.id) }
        if (list.isEmpty()) return
        val accounts = adapter.renderer.accountNames
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
        val sb = StringBuilder()
        sb.append("日期,类型,分类,账户,金额,备注\n")
        list.forEach { d ->
            val type = batchTypeLabel(d.detailType)
            sb.append(fmt.format(java.util.Date(d.time))).append(',')
                .append(type).append(',')
                .append(d.typeName ?: "").append(',')
                .append(accounts[d.accountId] ?: "").append(',')
                .append(AmountUtils.plain(d.amount)).append(',')
                .append((d.remark ?: "").replace(",", " ")).append('\n')
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, activity.getString(R.string.action_export))
            putExtra(Intent.EXTRA_TEXT, sb.toString())
        }
        activity.startActivity(Intent.createChooser(intent, activity.getString(R.string.action_export)))
    }
}
