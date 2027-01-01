package com.oentap.ledger.extra

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.oentap.ledger.R
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.databinding.MainSearchSelectActivityBinding
import com.oentap.ledger.manage.ManageActivity
import com.oentap.ledger.ui.LedgerHolder
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 筛选条件选择（原版 detail/search/SearchFilterSelectActivity）。
 *
 * 分组与子项通过 LedgerHolder 渲染。
 *
 * 入参：维度 kind（[KIND_TYPE] 等）、已选 id、明细类型模式（0 全部 / 1 仅支出 / 2 仅收入 / 3 收支）。
 * 出参（RESULT_OK）：[RESULT_IDS]（LongArray，空数组表示「全部」）。
 *
 * 分组行按原版行为：默认收起，点标题展开/收起并同步整组勾选（o3.a.d = !d 且整组 f8229e 同步），
 * 点勾选框只切换整组选中、不动展开状态；搜索时自动摊开命中的分组与子项。
 */
class SearchFilterSelectActivity : ManageActivity() {

    private val filterList by lazy { MainSearchSelectActivityBinding.inflate(layoutInflater) }
    private lateinit var adapter: SelectAdapter

    private var kind: Int = KIND_TYPE
    private var detailTypeMode: Int = 0
    private val selected = LinkedHashSet<Long>()
    private val expandedGroups = mutableSetOf<Long>()
    private val collapsedSearchGroups = mutableSetOf<Long>()
    private val rows = mutableListOf<SelectRow>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kind = intent.getIntExtra(EXTRA_KIND, KIND_TYPE)
        detailTypeMode = intent.getIntExtra(EXTRA_MODE, 0)
        val ids = savedInstanceState?.getLongArray(EXTRA_SELECTED) ?: intent.getLongArrayExtra(EXTRA_SELECTED)
        ids?.forEach { selected.add(it) }
        savedInstanceState?.getLongArray(STATE_EXPANDED)?.forEach { expandedGroups.add(it) }
        savedInstanceState?.getString(STATE_SEARCH)?.let { text ->
            searching = true
            query = text
            savedInstanceState.getLongArray(STATE_COLLAPSED)?.forEach { collapsedSearchGroups.add(it) }
        }

        pageTitle = getString(titleResOf(kind))

        adapter = SelectAdapter()
        adapter.stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY
        filterList.rvList.layoutManager = LinearLayoutManager(this)
        filterList.rvList.addItemDecoration(
            com.oentap.ledger.core.util.ListSpacing(com.oentap.ledger.core.util.UiUtils.dp(this, 2f))
        )
        filterList.rvList.setHasFixedSize(true)
        filterList.rvList.itemAnimator = null
        filterList.rvList.adapter = adapter

        loadData()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLongArray(EXTRA_SELECTED, selected.toLongArray())
        outState.putLongArray(STATE_EXPANDED, expandedGroups.toLongArray())
        if (searching) {
            outState.putString(STATE_SEARCH, query)
            outState.putLongArray(STATE_COLLAPSED, collapsedSearchGroups.toLongArray())
        }
        super.onSaveInstanceState(outState)
    }

    @Composable
    override fun Content() {
        BackHandler { submit() }
        ManageList(filterList.root)
    }

    override fun applyFilter() {
        collapsedSearchGroups.clear()
        adapter.rebuild()
        filterList.rvList.scrollToPosition(0)
    }

    // ---------------- 选择逻辑 ----------------

    private fun clickAll() {
        selected.clear()
        adapter.notifyDataSetChanged()
    }

    private fun isExpanded(group: SelectRow.Group) = if (keyword.isEmpty()) {
        group.id in expandedGroups
    } else group.id !in collapsedSearchGroups

    /** 点分组标题：展开/收起（原版 s.java 的 group.d = !group.d，同时整组同步选中）。 */
    private fun clickGroupRow(group: SelectRow.Group) {
        val opening = !isExpanded(group)
        if (keyword.isEmpty()) {
            if (opening) expandedGroups.add(group.id) else expandedGroups.remove(group.id)
        } else {
            if (opening) collapsedSearchGroups.remove(group.id) else collapsedSearchGroups.add(group.id)
        }
        // 标题展开时清空整组，收起时选中整组。搜索结果的展开状态独立保存。
        if (opening) {
            group.ids.forEach { selected.remove(it) }
        } else {
            selected.addAll(group.ids)
        }
        adapter.rebuild()
    }

    /** 点分组勾选框：只切换整组选中，不动展开状态。 */
    private fun clickGroup(group: SelectRow.Group) {
        val allSelected = group.ids.isNotEmpty() && group.ids.all { selected.contains(it) }
        if (allSelected) {
            group.ids.forEach { selected.remove(it) }
        } else {
            selected.addAll(group.ids)
        }
        adapter.notifyDataSetChanged()
    }

    private fun clickItem(id: Long) {
        if (!selected.remove(id)) selected.add(id)
        adapter.notifyDataSetChanged()
    }

    private fun submit() {
        setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_IDS, selected.toLongArray()))
        finish()
    }

    // ---------------- 数据 ----------------

    private fun loadData() {
        lifecycleScope.launch {
            val db = AppDatabase.get(this@SearchFilterSelectActivity)
            rows.clear()
            rows.add(SelectRow.All)

            when (kind) {
                KIND_TYPE -> {
                    val allowed = allowedDetailTypes()
                    val categories = db.categoryDao().all().filter { it.detailType in allowed }
                    val subs = db.subCategoryDao().all().groupBy { it.categoryId }
                    categories.forEach { category ->
                        val children = subs[category.id].orEmpty()
                        if (children.isEmpty()) {
                            rows.add(SelectRow.Item(category.id, category.name))
                        } else {
                            rows.add(SelectRow.Group(category.id, category.name,
                                children.map { SelectRow.Item(it.id, it.name, nested = true) }))
                        }
                    }
                }
                KIND_ACCOUNT -> db.accountDao().all().forEach {
                    rows.add(SelectRow.Item(it.id, it.name))
                }
                KIND_TAG -> {
                    val groups = db.tagGroupDao().all()
                    val tags = db.tagDao().all()
                    val groupIds = groups.map { it.id }.toSet()
                    val children = tags.groupBy { it.groupId }
                    tags.filter { it.groupId !in groupIds }.forEach { rows.add(SelectRow.Item(it.id, it.name)) }
                    groups.forEach { group ->
                        val entries = children[group.id] ?: return@forEach
                        rows.add(SelectRow.Group(group.id, group.name,
                            entries.map { SelectRow.Item(it.id, it.name, nested = true) }))
                    }
                }
                KIND_SHOP -> {
                    val groups = db.shopGroupDao().all()
                    val shops = db.shopDao().all()
                    val groupIds = groups.map { it.id }.toSet()
                    val children = shops.groupBy { it.groupId }
                    shops.filter { it.groupId !in groupIds }.forEach { rows.add(SelectRow.Item(it.id, it.name)) }
                    groups.forEach { group ->
                        val entries = children[group.id] ?: return@forEach
                        rows.add(SelectRow.Group(group.id, group.name,
                            entries.map { SelectRow.Item(it.id, it.name, nested = true) }))
                    }
                }
                KIND_MEMBER -> db.memberDao().all().forEach {
                    rows.add(SelectRow.Item(it.id, it.name))
                }
                KIND_CURRENCY -> {
                    rows.add(SelectRow.Item(0L, BASE_CURRENCY_NAME))
                    db.currencyDao().all().forEach {
                        rows.add(SelectRow.Item(it.id, it.name))
                    }
                }
                KIND_BOOK -> db.accountBookDao().all().forEach {
                    rows.add(SelectRow.Item(it.id, it.name))
                }
                KIND_FROM -> addFixedRows(FROM_VALUES, fromNames())
                KIND_BX -> addFixedRows(
                    intArrayOf(0, 1, 2),
                    arrayOf(
                        getString(R.string.bx_none),
                        getString(R.string.bx_wait),
                        getString(R.string.bx_finish)
                    )
                )
                KIND_BUDGET -> addFixedRows(
                    intArrayOf(1, 2),
                    arrayOf(
                        getString(R.string.budget_include_budget),
                        getString(R.string.budget_not_include)
                    )
                )
                KIND_PRE -> addFixedRows(
                    intArrayOf(1, 2),
                    arrayOf(PRE_NORMAL, getString(R.string.pre_title))
                )
                KIND_CHECK -> addFixedRows(
                    intArrayOf(1, 2),
                    arrayOf(
                        getString(R.string.account_reconciliation_checked),
                        getString(R.string.account_reconciliation_uncheck)
                    )
                )
            }
            adapter.submit(rows)
        }
    }

    private fun addFixedRows(values: IntArray, names: Array<String>) {
        values.forEachIndexed { index, value ->
            rows.add(SelectRow.Item(value.toLong(), names.getOrElse(index) { value.toString() }))
        }
    }

    private fun fromNames(): Array<String> = FROM_VALUES.map { value ->
        when (value) {
            DetailEntity.FROM_NORMAL -> getString(R.string.detail_filter_from_normal)
            DetailEntity.FROM_VOICE -> "语音记账"
            DetailEntity.FROM_AUTO -> "自动记账"
            DetailEntity.FROM_CYCLE -> "周期记账"
            DetailEntity.FROM_IMPORT -> "导入"
            DetailEntity.FROM_TEMPLATE -> "模板记账"
            DetailEntity.FROM_ACCOUNT_CHANGE -> getString(R.string.detail_filter_from_account_change)
            else -> "快捷记账"
        }
    }.toTypedArray()

    private fun allowedDetailTypes(): List<Int> = when (detailTypeMode) {
        1 -> listOf(0)
        2 -> listOf(1)
        3 -> listOf(0, 1)
        else -> listOf(0, 1, 2, 3)
    }

    private fun titleResOf(kind: Int): Int = when (kind) {
        KIND_TYPE -> R.string.detail_filter_type
        KIND_ACCOUNT -> R.string.detail_filter_account
        KIND_TAG -> R.string.detail_filter_tag
        KIND_MEMBER -> R.string.detail_filter_member
        KIND_SHOP -> R.string.detail_shop_title
        KIND_CURRENCY -> R.string.detail_filter_currency
        KIND_BOOK -> R.string.book
        KIND_FROM -> R.string.detail_filter_from
        KIND_BX -> R.string.detail_filter_bx
        KIND_BUDGET -> R.string.budget_label
        KIND_PRE -> R.string.pre_state
        else -> R.string.account_reconciliation_state
    }

    // ---------------- 列表 ----------------

    private sealed class SelectRow {
        object All : SelectRow()
        object Empty : SelectRow()
        class Group(val id: Long, val title: String, val children: List<Item>) : SelectRow() {
            val ids = children.map { it.id }
        }
        class Item(val id: Long, val name: String, val nested: Boolean = false) : SelectRow()
    }

    private inner class SelectAdapter : RecyclerView.Adapter<LedgerHolder>() {
        private var allRows: List<SelectRow> = emptyList()
        private val visible = mutableListOf<SelectRow>()
        private val allIds = mutableSetOf<Long>()

        fun submit(list: List<SelectRow>) {
            allRows = list
            allIds.clear()
            for (row in list) {
                when (row) {
                    is SelectRow.Group -> allIds.addAll(row.ids)
                    is SelectRow.Item -> allIds.add(row.id)
                    else -> Unit
                }
            }
            rebuild()
        }

        /** 搜索命中组名时展示整组，命中子项时保留其所属组名。 */
        fun rebuild() {
            val term = keyword
            visible.clear()
            for (row in allRows) {
                when (row) {
                    SelectRow.All -> visible.add(row)
                    SelectRow.Empty -> Unit
                    is SelectRow.Item -> if (row.name.contains(term, ignoreCase = true)) visible.add(row)
                    is SelectRow.Group -> {
                        val matches = if (term.isEmpty() || row.title.contains(term, ignoreCase = true)) {
                            row.children
                        } else row.children.filter { it.name.contains(term, ignoreCase = true) }
                        if (matches.isEmpty()) continue
                        visible.add(row)
                        if (isExpanded(row)) visible.addAll(matches)
                    }
                }
            }
            if (visible.size == 1) visible.add(SelectRow.Empty)
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = visible.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = LedgerHolder(parent)

        override fun onBindViewHolder(holder: LedgerHolder, position: Int) {
            when (val row = visible[position]) {
                SelectRow.All -> {
                    val unrestricted = selected.isEmpty()
                    val state = if (unrestricted || selected.containsAll(allIds)) ToggleableState.On
                        else ToggleableState.Indeterminate
                    val count = if (unrestricted) null else "已选 ${selected.size} 项"
                    holder.bind { FilterRow("全部", state, ::clickAll, count = count) }
                }
                SelectRow.Empty -> holder.bind {
                    Box(Modifier.fillMaxWidth().padding(vertical = 36.dp), contentAlignment = Alignment.Center) {
                        Text(if (keyword.isEmpty()) "暂无可选项" else "没有匹配项",
                            fontSize = 15.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    }
                }
                is SelectRow.Group -> {
                    val count = row.ids.count { it in selected }
                    val state = when (count) {
                        0 -> ToggleableState.Off
                        row.ids.size -> ToggleableState.On
                        else -> ToggleableState.Indeterminate
                    }
                    val open = isExpanded(row)
                    holder.bind {
                        FilterRow(row.title, state, { clickGroupRow(row) }, count = "$count / ${row.ids.size}",
                            expanded = open, toggle = { clickGroup(row) })
                    }
                }
                is SelectRow.Item -> {
                    val state = ToggleableState(row.id in selected)
                    holder.bind { FilterRow(row.name, state, { clickItem(row.id) }, nested = row.nested) }
                }
            }
        }
    }

    @Composable
    private fun FilterRow(
        title: String,
        state: ToggleableState,
        click: () -> Unit,
        count: String? = null,
        nested: Boolean = false,
        expanded: Boolean? = null,
        toggle: (() -> Unit)? = null
    ) {
        val colors = MiuixTheme.colorScheme
        val accent = MiuixTheme.colorScheme.primary
        val active = state != ToggleableState.Off
        val background = when (state) {
            ToggleableState.On -> accent.copy(alpha = .15f)
            ToggleableState.Indeterminate -> accent.copy(alpha = .09f)
            ToggleableState.Off -> colors.surfaceContainer
        }
        val action = if (toggle == null) Modifier.triStateToggleable(state, role = Role.Checkbox, onClick = click)
            else Modifier.clickable(onClick = click)
        Row(Modifier.fillMaxWidth().padding(start = if (nested) 24.dp else 0.dp, bottom = 3.dp)
            .clip(RoundedCornerShape(16.dp)).background(background).then(action)
            .padding(start = 16.dp, end = 4.dp).heightIn(min = if (nested) 50.dp else 56.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (expanded != null) {
                Icon(painterResource(if (expanded) R.drawable.ot_down else R.drawable.ot_arrow),
                    if (expanded) "收起" else "展开", Modifier.size(18.dp),
                    tint = if (active) accent else colors.onSurfaceVariantSummary)
            }
            Text(title, Modifier.weight(1f).padding(vertical = 6.dp), fontSize = if (nested) 15.sp else 16.sp,
                maxLines = 3, overflow = TextOverflow.Ellipsis, color = if (active) accent else colors.onSurface,
                fontWeight = if (active || expanded != null) FontWeight.SemiBold else FontWeight.Normal)
            if (count != null) Text(count, fontSize = 13.sp,
                color = if (active) accent else colors.onSurfaceVariantSummary)
            val check = if (toggle == null) Modifier else Modifier.semantics { contentDescription = title + "整组" }
                .triStateToggleable(state, role = Role.Checkbox, onClick = toggle)
            Box(Modifier.size(48.dp).then(check), contentAlignment = Alignment.Center) {
                Checkbox(state = state, onClick = null)
            }
        }
    }

    companion object {
        const val KIND_TYPE = 0
        const val KIND_ACCOUNT = 1
        const val KIND_TAG = 2
        const val KIND_MEMBER = 3
        const val KIND_SHOP = 4
        const val KIND_CURRENCY = 5
        const val KIND_BOOK = 6
        const val KIND_FROM = 7
        const val KIND_BX = 8
        const val KIND_BUDGET = 9
        const val KIND_PRE = 10
        const val KIND_CHECK = 11

        private const val EXTRA_KIND = "init2"
        private const val EXTRA_SELECTED = "init"
        private const val EXTRA_MODE = "init4"
        private const val STATE_EXPANDED = "expanded_groups"
        private const val STATE_COLLAPSED = "collapsed_search_groups"
        private const val STATE_SEARCH = "search_text"

        /** 出参：选中的 id（空数组表示全部）。 */
        const val RESULT_IDS = "result"

        private val FROM_VALUES = intArrayOf(
            DetailEntity.FROM_NORMAL,
            DetailEntity.FROM_VOICE,
            DetailEntity.FROM_AUTO,
            DetailEntity.FROM_CYCLE,
            DetailEntity.FROM_IMPORT,
            DetailEntity.FROM_TEMPLATE,
            DetailEntity.FROM_ACCOUNT_CHANGE,
            DetailEntity.FROM_SCHEME
        )

        private const val PRE_NORMAL = "正常（非应收应付）"
        private const val BASE_CURRENCY_NAME = "人民币"

        fun create(
            context: Context,
            kind: Int,
            selectedIds: LongArray? = null,
            detailTypeMode: Int = 0
        ): Intent = Intent(context, SearchFilterSelectActivity::class.java)
            .putExtra(EXTRA_KIND, kind)
            .putExtra(EXTRA_SELECTED, selectedIds)
            .putExtra(EXTRA_MODE, detailTypeMode)

        @Suppress("DEPRECATION")
        fun startForResult(
            activity: Activity,
            kind: Int,
            selectedIds: LongArray?,
            detailTypeMode: Int,
            requestCode: Int
        ) {
            activity.startActivityForResult(
                create(activity, kind, selectedIds, detailTypeMode),
                requestCode
            )
        }

        fun start(context: Context, kind: Int, selectedIds: LongArray? = null, detailTypeMode: Int = 0) {
            val intent = create(context, kind, selectedIds, detailTypeMode)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
