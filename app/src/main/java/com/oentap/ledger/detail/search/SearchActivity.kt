package com.oentap.ledger.detail.search

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.base.GlassViewActivity
import com.oentap.ledger.core.util.AmountUtils
import com.oentap.ledger.core.util.DateUtils
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.databinding.MainSearchActivityBinding
import com.oentap.ledger.detail.DetailActions
import com.oentap.ledger.detail.DetailBatchBars
import com.oentap.ledger.detail.DetailFormat
import com.oentap.ledger.detail.DetailGroup
import com.oentap.ledger.detail.DetailGrouping
import com.oentap.ledger.detail.DetailListAdapter
import com.oentap.ledger.detail.DetailOpen
import com.oentap.ledger.detail.DetailStats
import com.oentap.ledger.detail.DetailVisibility
import com.oentap.ledger.detail.extra.ExtraDb
import com.oentap.ledger.extra.DetailFilter
import com.oentap.ledger.extra.QuickDate
import com.oentap.ledger.extra.SearchFilterActivity
import com.oentap.ledger.extra.datePresets
import com.oentap.ledger.extra.loadFilterNames
import com.oentap.ledger.extra.searchFilterSummary
import com.oentap.ledger.main.entry.DetailCreateActivity
import com.oentap.ledger.ui.ledgerContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Calendar
import kotlin.math.abs

/** 首页、全部明细和批量操作入口共用搜索页。 */
open class SearchActivity : GlassViewActivity() {
    private val binding by lazy { MainSearchActivityBinding.inflate(layoutInflater) }
    private val db by lazy { AppDatabase.get(this) }
    private val settings by lazy { Settings.get(this) }
    private val historyPrefs by lazy { getSharedPreferences("search_history", Context.MODE_PRIVATE) }
    private lateinit var adapter: DetailListAdapter
    private lateinit var batchBars: DetailBatchBars
    private var bookId = 0L
    private var query by mutableStateOf("")
    private var sortType by mutableIntStateOf(DetailGrouping.SORT_DATE_DESC)
    private var stats by mutableStateOf(DetailStats())
    private var filter by mutableStateOf<DetailFilter?>(null)
    private var history by mutableStateOf<List<String>>(emptyList())
    private var dates by mutableStateOf<List<QuickDate>>(emptyList())
    private var loadedDetails: List<DetailEntity> = emptyList()
    private var pendingSelection: LongArray? = null
    private var searchJob: Job? = null

    private val filterLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            applyFilter(DetailFilter.fromJson(result.data?.getStringExtra(SearchFilterActivity.RESULT_FILTER)))
        }
    }

    override fun initContentView() = setContentView(binding.root)

    override fun initView(savedInstanceState: Bundle?) {
        pageTitle = getString(R.string.search_hint_home)
        query = savedInstanceState?.getString(STATE_QUERY).orEmpty()
        sortType = savedInstanceState?.getInt(STATE_SORT) ?: DetailGrouping.SORT_DATE_DESC
        val source = savedInstanceState ?: intent.extras
        filter = DetailFilter.fromJson(source?.getString(EXTRA_FILTER))?.takeUnless { it.isEmpty }
        pendingSelection = if (savedInstanceState != null) savedInstanceState.getLongArray(STATE_SELECTION)
            else intent.getLongExtra(EXTRA_BATCH_DETAIL_ID, 0L).takeIf { it > 0L }?.let { longArrayOf(it) }
        bookId = settings.currentBookId.takeIf { it > 0L } ?: 0L
        history = loadHistory(bookId)
        setupList()
        setupSearchBar(autoFocus = savedInstanceState == null && filter == null && pendingSelection == null)
        search()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_QUERY, query)
        outState.putInt(STATE_SORT, sortType)
        outState.putString(EXTRA_FILTER, DetailFilter.toJson(filter))
        val selection = if (batchBars.selectionMode) adapter.selected.toLongArray() else pendingSelection
        outState.putLongArray(STATE_SELECTION, selection)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        dates = datePresets(DateUtils.dayStart(System.currentTimeMillis()), settings).drop(1).take(4)
    }

    override fun onRestart() {
        super.onRestart()
        // 编辑、删除或补记之后回到原来的结果位置。
        search(resetPosition = false)
    }

    private fun setupSearchBar(autoFocus: Boolean) {
        topActions = {
            val active = filter != null
            GlassIconButton(onClick = ::openFilter) {
                Icon(painterResource(if (active) R.drawable.ot_filter_active else R.drawable.ot_filter),
                    getString(R.string.search_filter), Modifier.size(24.dp),
                    tint = if (active) colorResource(R.color.md_theme_primary) else MiuixTheme.colorScheme.onSurface)
            }
        }
        binding.queryBar.ledgerContent {
            Column {
                SearchField("金额、类别、标签、商家或备注", query, autoFocus, ::setKeyword, ::recordKeyword)
                filter?.let { current ->
                    var names by remember { mutableStateOf<Map<Int, Map<Long, String>>>(emptyMap()) }
                    LaunchedEffect(Unit) { names = loadFilterNames() }
                    val label = remember(current, names, dates) { searchFilterSummary(current, names, dates) }
                    ActiveFilter(label, ::openFilter) { applyFilter(null) }
                }
            }
        }
        binding.layoutHistory.ledgerContent {
            SearchLanding(dates, history, onDate = { date ->
                applyFilter(DetailFilter(dateStart = date.start, dateEnd = date.end))
            }, onPick = { keyword ->
                hideInput()
                setKeyword(keyword)
                recordKeyword()
            }, onRemove = { updateHistory(history - it) }, onClear = { updateHistory(emptyList()) })
        }
    }

    private fun openFilter() {
        hideInput()
        filterLauncher.launch(SearchFilterActivity.create(this, filter))
    }

    private fun applyFilter(next: DetailFilter?) {
        hideInput()
        filter = next?.takeUnless { it.isEmpty }
        search()
    }

    private fun setupList() {
        adapter = DetailListAdapter(onItemClick = ::openDetail, onItemLongClick = { detail ->
            hideInput()
            DetailActions.show(this, detail, onBatch = { batchBars.enter(detail) }) { search(resetPosition = false) }
        }, onGroupClick = ::createNewOnDay).apply {
            showStats = false
            showSortRow = false
            renderer.showDate = true
        }
        val header = SearchHeader {
            SearchSummary(stats, sortType) { index ->
                sortType = index
                search()
            }
        }
        binding.mainList.layoutManager = LinearLayoutManager(this)
        binding.mainList.adapter = ConcatAdapter(header, adapter)
        binding.mainList.itemAnimator = null
        binding.mainList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) hideInput()
            }
        })
        batchBars = DetailBatchBars(this, binding.layoutEdit, adapter, binding.mainList,
            { loadedDetails }, { bookId }, { search(resetPosition = false) }, onChrome = { if (it) hideInput() })
        batchBars.setup()
    }

    protected open fun openDetail(detail: DetailEntity) {
        hideInput()
        recordKeyword()
        DetailOpen.open(this, detail)
    }

    private fun createNewOnDay(group: DetailGroup) {
        if (batchBars.selectionMode || DetailGrouping.isSortByAmount(sortType)) return
        val source = Calendar.getInstance().apply { timeInMillis = group.dayStart }
        val target = Calendar.getInstance()
        target.set(source.get(Calendar.YEAR), source.get(Calendar.MONTH), source.get(Calendar.DAY_OF_MONTH))
        DetailCreateActivity.startAt(this, target.timeInMillis)
    }

    private fun setKeyword(value: String) {
        query = value
        search()
    }

    private fun recordKeyword() {
        val keyword = query.trim()
        if (keyword.isNotEmpty()) updateHistory((listOf(keyword) + (history - keyword)).take(HISTORY_MAX))
    }

    private fun loadHistory(book: Long): List<String> {
        val key = if (book > 0L) KEY_HISTORY + "_" + book else KEY_HISTORY
        val raw = if (book > 0L && historyPrefs.contains(key)) {
            historyPrefs.getString(key, "").orEmpty()
        } else {
            historyPrefs.getString(KEY_HISTORY, "").orEmpty()
        }
        return raw.lines().filter { it.isNotBlank() }
    }

    private fun updateHistory(items: List<String>) {
        history = items
        val key = if (bookId > 0L) KEY_HISTORY + "_" + bookId else KEY_HISTORY
        historyPrefs.edit().putString(key, items.joinToString("\n")).apply()
    }

    private fun search(resetPosition: Boolean = true) {
        searchJob?.cancel()
        val keyword = query.trim()
        val criteria = filter
        val showHistory = keyword.isEmpty() && criteria == null && pendingSelection == null
        binding.layoutHistory.isVisible = showHistory
        if (showHistory) {
            batchBars.exit()
            loadedDetails = emptyList()
            adapter.clear()
            binding.mainList.isVisible = false
            binding.emptyView.isVisible = false
            return
        }
        val sort = sortType
        searchJob = lifecycleScope.launch {
            val books = criteria?.bookIds?.takeIf { it.isNotEmpty() }?.toList()
                ?: listOf(ExtraDb.bookId(this@SearchActivity, db))
            val start = criteria?.dateStart?.takeIf { it > 0L }?.let(DateUtils::dayStart) ?: 0L
            val end = criteria?.dateEnd?.takeIf { it > 0L }?.let { day ->
                Calendar.getInstance().apply {
                    timeInMillis = DateUtils.dayStart(day)
                    add(Calendar.DAY_OF_MONTH, 1)
                }.timeInMillis
            } ?: Long.MAX_VALUE
            val matches = if (keyword.isEmpty()) {
                db.detailDao().listRangeBooks(books, start, end)
            } else {
                // SQLite 将实数转成文本时会去掉末尾的零，同时匹配界面显示的两位小数金额。
                val amount = keyword.replace(",", "").toDoubleOrNull()?.takeIf { it.isFinite() }
                db.detailDao().search(books, "%$keyword%", amount, start, end)
            }
            val hideSystem = settings.hideSystemType
            val hideAmount = settings.hideAmount
            val (rows, groups, summary) = withContext(Dispatchers.Default) {
                val visible = DetailVisibility.filter(matches, hideSystem)
                val rows = criteria?.filter(visible) ?: visible
                val total = if (hideAmount) DetailFormat.HIDE_TEXT else
                    AmountUtils.grouped(rows.sumOf { abs(DetailGrouping.sumAmount(it)) })
                val stats = DetailGrouping.stats(rows, false, 1, "合计 $total", preferentialMode = criteria?.preferential == true)
                Triple(rows, DetailGrouping.build(rows, sort), stats)
            }
            val accounts = db.accountDao().all().associate { it.id to it.name }
            val icons = db.subCategoryDao().all().associate { it.id to it.icon }
            val firstBook = books.first()
            if (bookId != firstBook) {
                bookId = firstBook
                history = loadHistory(bookId)
            }
            loadedDetails = rows
            stats = summary
            adapter.renderer.accountNames = accounts
            adapter.renderer.subCategoryIcons = icons
            adapter.submit(groups, summary)
            binding.mainList.isVisible = rows.isNotEmpty()
            binding.emptyView.isVisible = rows.isEmpty()
            if (resetPosition) binding.mainList.scrollToPosition(0)
            pendingSelection?.let { ids ->
                pendingSelection = null
                val selected = ids.toSet()
                val found = rows.filter { it.id in selected }
                if (ids.isEmpty() || found.isNotEmpty()) {
                    batchBars.enter()
                    adapter.select(found)
                }
            }
            batchBars.update()
        }
    }

    override fun onBackPressedCompat(): Boolean {
        if (batchBars.selectionMode) {
            batchBars.exit()
            return true
        }
        recordKeyword()
        return false
    }

    private fun hideInput() {
        binding.queryBar.clearFocus()
        WindowCompat.getInsetsController(window, binding.root).hide(WindowInsetsCompat.Type.ime())
    }

    companion object {
        private const val STATE_QUERY = "query"
        private const val STATE_SORT = "sort"
        private const val STATE_SELECTION = "selection"
        private const val KEY_HISTORY = "items"
        private const val HISTORY_MAX = 20

        /** 批量入口附带的筛选条件（原版 "init2"）。 */
        private const val EXTRA_FILTER = "init2"

        /** 批量入口待预选的明细 id（原版 "init3"）。 */
        private const val EXTRA_BATCH_DETAIL_ID = "init3"

        /** 明细搜索入口（原版 SearchActivity.start）。 */
        fun start(context: Context) {
            context.startActivity(intentOf(context))
        }

        /**
         * 从长按菜单进入批量模式（原版 detail/search/SearchActivity.java:52-57 startForBatch）：
         * 携带筛选条件进入，列表加载后预选 [detailId]，直接处于批量模式。
         */
        fun startForBatch(context: Context, filterModel: DetailFilter?, detailId: Long) {
            val intent = intentOf(context).putExtra(
                EXTRA_FILTER,
                if (filterModel == null) null else DetailFilter.toJson(filterModel)
            )
            if (detailId > 0L) intent.putExtra(EXTRA_BATCH_DETAIL_ID, detailId)
            context.startActivity(intent)
        }

        private fun intentOf(context: Context): Intent {
            val intent = Intent(context, SearchActivity::class.java)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return intent
        }
    }
}
