package com.oentap.ledger.bx

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row as HeaderRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.ThemeAccent
import com.oentap.ledger.core.widget.WidgetUtils
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.databinding.DetailListItemBinding
import com.oentap.ledger.databinding.SettlementListFragmentBinding
import com.oentap.ledger.detail.DetailRowRenderer
import com.oentap.ledger.detail.styleDetailRow
import com.oentap.ledger.ui.BatchAction
import com.oentap.ledger.ui.BatchActionBar
import com.oentap.ledger.ui.LedgerGroup
import com.oentap.ledger.ui.LedgerHolder
import com.oentap.ledger.ui.bindBatchCheck
import com.oentap.ledger.ui.ledgerContent
import top.yukonga.miuix.kmp.basic.Checkbox

/** 报销和应收应付共用月份分组和明细选择，合计金额由各页按结算口径提供。 */
class BxListAdapter(
    private val selectable: Boolean,
    private val flatten: Boolean = false,
    private val clickSelects: Boolean = false,
    private val amountOf: (DetailEntity) -> Double,
    private val onItemClick: (DetailEntity) -> Unit = {},
    private val onItemLongClick: (DetailEntity) -> Unit = {}
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private val renderer = DetailRowRenderer(showDate = false)
    private val rows = mutableListOf<Row>()
    private val groups = mutableListOf<BxGroup>()
    private val expandedKeys = LinkedHashSet<String>()
    private val selectedIds = LinkedHashSet<Long>()
    private val amounts = HashMap<Long, Double>()
    private data class Selection(val count: Int, val total: Int, val amount: Double)
    private var selection by mutableStateOf(Selection(0, 0, 0.0))

    sealed class Row {
        class Group(val group: BxGroup) : Row()
        class Item(val detail: DetailEntity) : Row()
    }

    internal fun attach(binding: SettlementListFragmentBinding, emptyLabel: Int, action: BatchAction? = null) {
        binding.emptyView.setText(emptyLabel)
        binding.rvList.layoutManager = LinearLayoutManager(binding.root.context)
        binding.rvList.adapter = this
        binding.rvList.itemAnimator = null
        if (action != null) {
            // 外层 GlassViewActivity 已留出导航栏安全区。
            binding.rvList.setEmptyListener { empty -> binding.layoutButton.isVisible = !empty }
            binding.layoutButton.ledgerContent {
                val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
                BatchActionBar(
                    count = selection.count,
                    total = selection.total,
                    countLabel = if (Settings.get(binding.root.context).hideAmount) HIDE_TEXT else BxFormat.plain(selection.amount),
                    summary = binding.root.context.getString(R.string.batch_count, selection.count),
                    actions = listOf(action),
                    onSelectAll = { if (it) selectAll() else clearSelection() },
                    onCancel = { if (selection.count > 0) clearSelection() else back?.onBackPressed() }
                )
            }
        }
        binding.rvList.setEmptyView(binding.emptyView)
    }

    fun submit(newGroups: List<BxGroup>, accountNames: Map<Long, String>, subIcons: Map<Long, String?>) {
        renderer.accountNames = accountNames
        renderer.subCategoryIcons = subIcons
        groups.clear()
        groups.addAll(newGroups)

        amounts.clear()
        groups.forEach { group ->
            group.items.forEach { detail ->
                amounts[detail.id] = amountOf(detail)
            }
        }
        selectedIds.retainAll(amounts.keys)
        if (!flatten) {
            expandedKeys.retainAll(groups.map { it.key }.toSet())
            if (expandedKeys.isEmpty() && groups.isNotEmpty()) expandedKeys.add(groups.first().key)
        }
        rebuild()
        selectionChanged()
    }

    private fun rebuild() {
        rows.clear()
        groups.forEach { group ->
            if (!flatten) rows.add(Row.Group(group))
            if (flatten || expandedKeys.contains(group.key)) {
                group.items.forEach { rows.add(Row.Item(it)) }
            }
        }
    }

    // ---------------- 勾选 ----------------

    fun selectedIds(): List<Long> = selectedIds.toList()

    fun selectedTotal(): Double = selectedIds.sumOf { amounts.getValue(it) }

    private fun selectAll() {
        selectedIds.clear()
        groups.forEach { group -> group.items.mapTo(selectedIds) { it.id } }
        selectionChanged()
    }

    private fun clearSelection() {
        selectedIds.clear()
        selectionChanged()
    }

    private fun toggle(detail: DetailEntity) {
        if (detail.id !in amounts) return
        if (!selectedIds.remove(detail.id)) selectedIds.add(detail.id)
        selectionChanged()
    }

    private fun groupState(group: BxGroup): ToggleableState = when (group.items.count { it.id in selectedIds }) {
        0 -> ToggleableState.Off
        group.items.size -> ToggleableState.On
        else -> ToggleableState.Indeterminate
    }

    private fun toggleGroup(group: BxGroup) {
        if (groups.none { it === group }) return
        if (groupState(group) == ToggleableState.On) {
            group.items.forEach { selectedIds.remove(it.id) }
        } else {
            group.items.forEach { selectedIds.add(it.id) }
        }
        selectionChanged()
    }

    private fun selectionChanged() {
        if (selectable) selection = Selection(selectedIds.size, amounts.size, selectedTotal())
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = rows.size

    override fun getItemViewType(position: Int): Int = when (rows[position]) {
        is Row.Group -> TYPE_GROUP
        is Row.Item -> TYPE_ITEM
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        if (viewType == TYPE_GROUP) return LedgerHolder(parent)
        val binding = DetailListItemBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        if (selectable) binding.selectionSlot.updateLayoutParams { height = WidgetUtils.dp(binding.root, 48f) }
        return ItemHolder(binding)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is Row.Group -> bindGroup(holder as LedgerHolder, row.group)
            is Row.Item -> {
                holder as ItemHolder
                styleDetailRow(holder.binding, position)
                bindItem(holder, row.detail)
            }
        }
    }

    private fun bindGroup(holder: LedgerHolder, group: BxGroup) {
        val amount = groupTotalText(group.total, Settings.get(holder.itemView.context).hideAmount)
        val expanded = expandedKeys.contains(group.key)
        val state = groupState(group)
        holder.bind {
            HeaderRow(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (selectable) {
                    Box(Modifier.size(width = 62.dp, height = 48.dp)
                        .semantics { contentDescription = group.key + "整组" }
                        .triStateToggleable(state, role = Role.Checkbox) { toggleGroup(group) },
                        contentAlignment = Alignment.Center) {
                        Checkbox(state = state, onClick = null)
                    }
                }
                LedgerGroup(group.key, group.items.size, expanded, amount) { toggleExpanded(group) }
            }
        }
    }

    private fun bindItem(holder: ItemHolder, detail: DetailEntity) {
        val binding = holder.binding
        val checked = selectable && detail.id in selectedIds
        renderer.bind(binding, detail, selectable)
        binding.ckb.visibility = View.GONE
        if (selectable) {
            // 复选框独立勾选，点击明细本身仍然进入编辑。
            binding.selectionSlot.setOnClickListener { toggle(detail) }
            binding.selectionSlot.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            binding.batchCheck.contentDescription = "选择" + binding.tvName.text
            binding.batchCheck.bindBatchCheck(ToggleableState(checked), binding.selectionSlot)
        }
        val context = binding.root.context
        if (detail.bx == DetailEntity.BX_WAIT && detail.bxAmount > 0 && !Settings.get(context).hideAmount) {
            val left = BxFormat.groupTotalText(BxFormat.bxRemain(detail))
            binding.tvBx.text = context.getString(R.string.bx_wait) + " " + left
        }
        val background = WidgetUtils.colorSurfaceContainerLow(context)
        binding.root.setCardBackgroundColor(if (checked) {
            ColorUtils.blendARGB(background, ThemeAccent.primary(context), .14f)
        } else background)
        binding.root.isSelected = checked
        binding.root.setOnClickListener {
            if (selectable && clickSelects) toggle(detail) else onItemClick(detail)
        }
        binding.root.setOnLongClickListener {
            onItemLongClick(detail)
            true
        }
    }

    private fun toggleExpanded(group: BxGroup) {
        if (!expandedKeys.remove(group.key)) expandedKeys.add(group.key)
        rebuild()
        notifyDataSetChanged()
    }

    private fun groupTotalText(value: Double, hide: Boolean): String =
        if (hide) HIDE_TEXT else BxFormat.groupTotalText(value)

    private class ItemHolder(val binding: DetailListItemBinding) :
        RecyclerView.ViewHolder(binding.root)

    private companion object {
        const val TYPE_GROUP = 1
        const val TYPE_ITEM = 2
        const val HIDE_TEXT = "****"
    }
}
