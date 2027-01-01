package com.oentap.ledger.main

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.oentap.ledger.ui.LedgerAction
import com.oentap.ledger.ui.showLedgerActions
import com.oentap.ledger.R
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.graphics.Color
import com.google.android.material.divider.MaterialDividerItemDecoration
import com.oentap.ledger.ui.BackupPrompt
import com.oentap.ledger.ui.TodayCard
import com.oentap.ledger.ui.RecentHeader
import com.oentap.ledger.ui.BalanceCard
import com.oentap.ledger.ui.BookHeader
import com.oentap.ledger.ui.FirstEntry
import com.oentap.ledger.ui.ledgerContent
import com.oentap.ledger.transfer.TransferEntry
import com.oentap.ledger.account.AccountRepository
import com.oentap.ledger.budget.BudgetActivity
import com.oentap.ledger.budget.BudgetCalc
import com.oentap.ledger.budget.BudgetRepository
import com.oentap.ledger.data.entity.BudgetItemEntity
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.ThemeAccent
import com.oentap.ledger.core.base.XxFragment
import com.oentap.ledger.core.util.AmountUtils
import com.oentap.ledger.core.util.DateUtils
import com.oentap.ledger.core.util.UiUtils
import com.oentap.ledger.core.widget.WidgetUtils
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.dao.HomeTotals
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.databinding.MainHomeFragmentBinding
import com.oentap.ledger.databinding.MainHomeFragmentDetailListBinding
import com.oentap.ledger.databinding.MainHomeListFootBinding
import com.oentap.ledger.detail.DetailActions
import com.oentap.ledger.detail.DetailFormat
import com.oentap.ledger.detail.DetailListActivity
import com.oentap.ledger.main.home.BookDataConfig
import com.oentap.ledger.main.home.HomeBudgetAdapter
import com.oentap.ledger.main.home.HomeDayAdapter
import com.oentap.ledger.main.home.HomeQuickEntryAdapter
import com.oentap.ledger.main.home.QuickTile
import com.oentap.ledger.setting.SettingOptions
import com.oentap.ledger.sms.SmsActivity
import com.oentap.ledger.sms.SmsStore
import com.oentap.ledger.transfer.TransferPrefs
import com.oentap.ledger.transfer.backup.BackupDialogSheet
import com.oentap.ledger.transfer.backup.BackupScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

/** 首页：封面卡（三栏可配置）+ 最近明细 + 预算 + 快捷入口 + 今日日历卡 + 记一笔。 */
class HomeFragment : XxFragment<MainHomeFragmentBinding>() {

    private var loadJob: Job? = null
    private var budgetJob: Job? = null
    private lateinit var listBinding: MainHomeFragmentDetailListBinding
    private lateinit var adapter: HomeDayAdapter

    private var year: Int = 0
    private var month: Int = 0
    private var bookId: Long = 0
    /** 当前账本 useCount == 1，封面文字切深色（原版 HomeFragment.updateCover）。 */
    private var coverTextDark by mutableStateOf(false)

    private var coverKey: String? by mutableStateOf(null)

    /** 最近一次首页三栏金额，进首页设置预览时带过去（原版 c4/a.java:184-185）。 */
    private var columnValues: List<Double> = listOf(0.0, 0.0, 0.0)

    override fun inflateBinding(inflater: LayoutInflater, container: ViewGroup?): MainHomeFragmentBinding =
        MainHomeFragmentBinding.inflate(inflater, container, false)

    override fun initView(savedInstanceState: Bundle?) {
        setupToolbar()
        setupTopCard()
        setupList()
        setupBudget()
        setupCalendarCard()
        setupQuickEntry()
        applyHomeOrder()

        binding.refresh.setColorSchemeColors(ThemeAccent.primary(requireContext()))
        binding.refresh.setOnRefreshListener {
            when (Settings.get(requireContext()).homeRefresh) {
                1 -> {
                    // 原版 main/home/HomeFragment.java:209 下拉「数据备份与恢复」→ BackupDialog
                    binding.refresh.isRefreshing = false
                    BackupDialogSheet.show(requireContext(), showMenu = true)
                }
                2 -> runImmediateBackup()
                3 -> {
                    binding.refresh.isRefreshing = false
                    startActivity(android.content.Intent(requireContext(), com.oentap.ledger.main.entry.DetailCreateActivity::class.java))
                }
                4 -> {
                    binding.refresh.isRefreshing = false
                    startActivity(android.content.Intent(requireContext(), com.oentap.ledger.detail.DetailListActivity::class.java))
                }
                else -> reload()
            }
        }

        (requireActivity() as MainActivity).observePage(this)
    }

    // ---------------- 工具栏 ----------------

    private fun setupToolbar() {
        binding.bookHeader.ledgerContent {
            BookHeader(bookName,
                onMenu = { (activity as? MainActivity)?.openDrawer() },
                onBook = ::chooseBook,
                onSearch = { startActivity(android.content.Intent(requireContext(), com.oentap.ledger.detail.search.SearchActivity::class.java)) },
                onBackup = {
                    Settings.get(requireContext()).homeBackupClicked = true
                    BackupDialogSheet.show(requireContext(), showMenu = true)
                })
        }
    }

    /**
     * 下拉「立即自动备份」（原版 main/home/HomeFragment.java:216 → BackupService.b(ctx,true)）。
     * 原版静默执行：未开启自动备份也不提示，失败只记日志（P1-9）。
     */
    private fun runImmediateBackup() {
        val ctx = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { BackupScheduler.runAutoBackup(ctx, force = true) }
                    .onFailure { android.util.Log.w("XxHomeBackup", "下拉自动备份失败", it) }
            }
            if (!isAdded) return@launch
            binding.refresh.isRefreshing = false
        }
    }

    override fun onDestroyView() {
        calendarCard = null
        moduleContainers.clear()
        super.onDestroyView()
    }

    private fun chooseBook() {
        if (Settings.get(requireContext()).hideBookBar) {
            viewLifecycleOwner.lifecycleScope.launch {
                val count = AppDatabase.get(requireContext()).detailDao().count(bookId)
                toast(getString(R.string.home_book_no_open_tip2, count))
            }
        } else {
            startActivity(com.oentap.ledger.manage.BookManageActivity.create(requireContext()))
        }
    }

    private var bookName by mutableStateOf("日常账本")

    /** 首页模块容器：type -> 容器（0=明细、2=预算、3=快捷入口、8=今日日历）。 */
    private val moduleContainers = LinkedHashMap<Int, LinearLayout>()

    private var quickEntryCard: View? = null
    private var quickEntryList: RecyclerView? = null
    private var quickEntryAdapter: HomeQuickEntryAdapter? = null
    private var quickTipView: View? = null

    private var budgetAdapter: HomeBudgetAdapter? = null
    private var budgetFoot: View? = null

    private var calendarCard: ComposeView? = null

    // ---------------- 顶部封面卡 ----------------

    private fun openCover() {
        val settings = Settings.get(requireContext())
        if (settings.clickCoverToBook && !settings.hideBookBar) {
            chooseBook()
        } else {
            startActivity(android.content.Intent(requireContext(), com.oentap.ledger.setting.HomeSettingActivity::class.java)
                .putExtra("init", columnValues[0]).putExtra("init2", columnValues[1]).putExtra("init3", columnValues[2]))
        }
    }

    private fun setupTopCard() {
        binding.layoutBackup.ledgerContent {
            BackupPrompt { TransferEntry.openBackup(requireContext()) }
        }
        listOf(binding.layoutRecycle, binding.layoutDraft, binding.layoutSms, binding.layoutPraise)
            .forEach {
                it.visibility = View.GONE
                it.setText("")
            }
        val ctx = requireContext()
        binding.layoutSms.showCloseButton()
        binding.layoutSms.setOnClickCloseButtonListener { binding.layoutSms.hide() }
        binding.layoutSms.setOnClickListener { SmsActivity.start(ctx) }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                SmsStore.changes(ctx).collect { messages ->
                    val unread = messages.count { !it.read }
                    binding.layoutSms.visibility = if (unread > 0) View.VISIBLE else View.GONE
                    if (unread > 0) binding.layoutSms.setText(getString(R.string.sms_home_tip, unread))
                }
            }
        }
    }

    private suspend fun loadBook(db: AppDatabase, settings: Settings): BookDataConfig {
        val dao = db.accountBookDao()
        val book = if (settings.currentBookId == 0L) {
            dao.all().firstOrNull()?.also { settings.currentBookId = it.id }
        } else dao.find(settings.currentBookId)
        bookId = settings.currentBookId
        bookName = book?.name ?: "日常账本"
        coverTextDark = book?.useCount == 1L
        // 老版本只有一个全局封面，首次进入时迁移到当前账本。
        if (book != null && book.icon.isNullOrEmpty() && settings.homeCover.isNotEmpty()) {
            book.icon = settings.homeCover
            dao.update(book)
            settings.homeCover = ""
        }
        coverKey = book?.icon?.ifEmpty { null }
        return BookDataConfig.load(db, book, settings)
    }

    private fun module(type: Int): LinearLayout = moduleContainers.getOrPut(type) {
        val container = LinearLayout(requireContext())
        container.orientation = LinearLayout.VERTICAL
        container.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        binding.contentLayout.addView(container)
        container
    }

    /**
     * 应用「首页模块顺序」（原版 HomeFragment.initContentLayout）。
     * 支持 0 明细列表、2 预算、3 快捷入口、8 今日日历四个模块（原版 HomeOrderConfig）。
     */
    private fun applyHomeOrder() {
        val order = SettingOptions.parseHomeOrder(Settings.get(requireContext()).homeOrder)
        val sorted = moduleContainers.entries.sortedBy { entry ->
            order.indexOf(entry.key).let { if (it < 0) Int.MAX_VALUE else it }
        }
        if (sorted.indices.all { binding.contentLayout.getChildAt(it) === sorted[it].value }) return
        binding.contentLayout.removeAllViews()
        sorted.forEach { binding.contentLayout.addView(it.value) }
    }

    // ---------------- 明细列表 ----------------

    private fun setupList() {
        listBinding = MainHomeFragmentDetailListBinding.inflate(layoutInflater, binding.contentLayout, false)
        listBinding.recentHeader.ledgerContent {
            RecentHeader { startActivity(android.content.Intent(requireContext(), DetailListActivity::class.java)) }
        }
        module(0).addView(listBinding.root)
        adapter = HomeDayAdapter(
            onClick = { detail -> com.oentap.ledger.detail.DetailOpen.open(requireContext(), detail) },
            onLongClick = { detail -> showDetailActions(detail) }
        )
        listBinding.rvList.layoutManager = LinearLayoutManager(requireContext())
        val ctx = requireContext()
        listBinding.rvList.addItemDecoration(MaterialDividerItemDecoration(ctx, RecyclerView.VERTICAL).apply {
            dividerInsetStart = UiUtils.dp(ctx, 62f)
            dividerInsetEnd = UiUtils.dp(ctx, 16f)
            dividerColor = androidx.core.graphics.ColorUtils.setAlphaComponent(WidgetUtils.colorOnSurface(ctx), 18)
            dividerThickness = UiUtils.dp(ctx, 0.75f).coerceAtLeast(1)
            isLastItemDecorated = false
        })
        listBinding.rvList.adapter = adapter
        listBinding.rvList.isNestedScrollingEnabled = false
        listBinding.mainEmptyView.ledgerContent {
            FirstEntry(onCreate = {
                startActivity(android.content.Intent(requireContext(), com.oentap.ledger.main.entry.DetailCreateActivity::class.java))
            }, onImport = { TransferEntry.openImport(requireContext()) })
        }
    }

    /**
     * 首页明细长按，对齐原版 main/home/HomeFragment.java:326-337 + main/home/h.java:
     * 走 account/vm/b.u(..., z4=true, callback) 完整动态菜单；
     * 「批量操作」跳明细页批量模式（DetailListActivity.startForBatch，定位到该明细记账月并预选）。
     */
    private fun showDetailActions(detail: DetailEntity) {
        val activity = requireActivity() as? AppCompatActivity ?: return
        DetailActions.show(
            activity,
            detail,
            onBatch = { DetailListActivity.startForBatch(requireContext(), detail) }
        ) { reload() }
    }

    // ---------------- 预算模块 ----------------

    /**
     * 预算卡容器（原版 main_home_fragment_budget_item：rv_budget_list + empty_view）。
     * 数据在 refreshBudgetList() 里按「首页显示」的预算列表重建（P0-2）。
     */
    private fun setupBudget() {
        val card = layoutInflater.inflate(R.layout.main_home_fragment_budget_item, binding.contentLayout, false) as ViewGroup
        // 原版 initContentLayout：type2 左右 content_margin、上下 card_margin
        (card.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            val inset = resources.getDimensionPixelSize(R.dimen.content_margin)
            lp.leftMargin = inset
            lp.rightMargin = inset
            lp.topMargin = resources.getDimensionPixelSize(R.dimen.card_margin)
            card.layoutParams = lp
        }
        val list = card.findViewById<com.oentap.ledger.core.widget.EmptySwipeRecyclerView>(R.id.rv_budget_list)
        val empty = card.findViewById<View>(R.id.empty_view)
        list.layoutManager = LinearLayoutManager(requireContext())
        list.isNestedScrollingEnabled = false
        list.addItemDecoration(com.oentap.ledger.core.util.ListSpacing(UiUtils.dp(requireContext(), 2f)))
        val budgetAdapter = HomeBudgetAdapter(
            onItemClick = { item ->
                com.oentap.ledger.extra.BudgetDetailActivity.startForBudget(requireContext(), item.id)
            },
            onItemLongClick = { item -> showBudgetOp(item) }
        )
        list.adapter = budgetAdapter
        list.setEmptyView(empty)
        empty.setOnClickListener { BudgetActivity.start(requireContext()) }
        this.budgetAdapter = budgetAdapter
        module(2).addView(card)

        // 「更多预算」foot（原版 home_budget_list_foot，点击进预算页）
        val foot = MainHomeListFootBinding.inflate(layoutInflater, binding.contentLayout, false)
        foot.tvFooterName.text = getString(R.string.home_budget_list_foot)
        foot.root.setOnClickListener { BudgetActivity.start(requireContext()) }
        (foot.root.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            lp.topMargin = UiUtils.dp(requireContext(), 2f)
            foot.root.layoutParams = lp
        }
        module(2).addView(foot.root)
        budgetFoot = foot.root
    }

    /** 重建首页预算列表；无「首页显示」预算时走 empty_view（原版 home_budget_foot）。 */
    private fun refreshBudgetList() {
        budgetJob?.cancel()
        val settings = Settings.get(requireContext())
        val visible = settings.showBudget && settings.homeBudgetItem
        module(2).visibility = if (visible) View.VISIBLE else View.GONE
        budgetFoot?.visibility = if (visible && !settings.homeBudgetHideMore) View.VISIBLE else View.GONE
        if (!visible) return
        budgetJob = viewLifecycleOwner.lifecycleScope.launch {
            val ctx = context ?: return@launch
            val repo = BudgetRepository.get(ctx)
            val startDay = settings.monthStartDay
            val weekDay = settings.weekStartDay
            val requestedBook = bookId
            val requestedYear = year
            val requestedMonth = month
            val rows = ArrayList<HomeBudgetAdapter.Row>()
            for (detailType in intArrayOf(0, 1, 2)) {
                val groups = try {
                    withContext(Dispatchers.Default) {
                        repo.loadGroups(requestedBook, detailType, BudgetRepository.DATE_TYPE_ALL,
                            requestedYear, requestedMonth, startDay, weekDay)
                    }
                } catch (e: Exception) {
                    ensureActive()
                    emptyList()
                }
                groups.forEach { group ->
                    group.items.filter { it.showHome }.forEach { item ->
                        rows.add(
                            HomeBudgetAdapter.Row(
                                item = item,
                                summary = BudgetCalc.summaryWith(item, item.speeding, requestedYear, requestedMonth, startDay, weekDay)
                            )
                        )
                    }
                }
            }
            budgetAdapter?.submit(rows)
        }
    }

    /** 预算长按（原版 main/home/c.java）：隐藏更多预算时直接进预算页，否则弹 budget_op。 */
    private fun showBudgetOp(item: BudgetItemEntity) {
        if (Settings.get(requireContext()).homeBudgetHideMore) {
            BudgetActivity.start(requireContext())
            return
        }
        val hide = resources.getStringArray(R.array.budget_op).first()
        requireActivity().showLedgerActions("预算", listOf(
            LedgerAction(hide, R.drawable.ot_eye_off) {
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        BudgetRepository.get(requireContext()).setShowHome(item.id, false)
                    } catch (e: Exception) {
                        android.util.Log.w("XxHomeBudget", "取消首页显示失败", e)
                    }
                    refreshBudgetList()
                }
            }
        ))
    }

    // ---------------- 今日日历卡 ----------------

    private fun setupCalendarCard() {
        val margin = resources.getDimensionPixelSize(R.dimen.content_margin)
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(margin, UiUtils.dp(requireContext(), 10f), margin, 0) }
        calendarCard = ComposeView(requireContext()).also { module(8).addView(it, params) }
    }

    private fun renderTodayCard(totals: HomeTotals) {
        val card = calendarCard ?: return
        val now = System.currentTimeMillis()
        val context = requireContext()
        val hide = Settings.get(context).hideAmount
        fun amount(value: Double) = if (hide) "••••" else AmountUtils.display(value, true)
        fun color(type: Int) = Color(DetailFormat.amountColor(context, type, DetailEntity.BX_NONE, false))
        card.ledgerContent {
            TodayCard(DateUtils.dayHeader(now), totals.count, amount(totals.income), amount(totals.expense),
                color(DetailEntity.TYPE_INCOME), color(DetailEntity.TYPE_SPEEDING), ::openCalendar)
        }
    }

    // ---------------- 快捷入口 ----------------

    private suspend fun refreshQuickEntry() {
        val list = quickEntryList ?: return
        val ctx = requireContext()
        val settings = Settings.get(ctx)
        // P1-2：开关关闭时整卡（不是只藏列表）GONE，原版 updateQuickEntry 直接 return
        if (!settings.homeShowQuickEntry) {
            quickEntryCard?.visibility = View.GONE
            return
        }
        quickEntryCard?.visibility = View.VISIBLE
        val ids = try {
            com.oentap.ledger.scheme.QuickEntryStore.homeIds(ctx)
        } catch (e: Exception) {
            android.util.Log.w("XxHomeQuick", "读取快捷入口配置失败", e)
            emptyList()
        }
        val defs = ids.mapNotNull { com.oentap.ledger.scheme.QuickEntryDefs.find(it) }
        val counts = try {
            com.oentap.ledger.scheme.QuickEntryCounts.load(ctx)
        } catch (e: Exception) {
            com.oentap.ledger.scheme.QuickEntryCounts.Counts()
        }
        val tiles = ArrayList<QuickTile>(defs.size + 1)
        defs.forEach { def ->
            val title = com.oentap.ledger.scheme.QuickEntryCounts.title(ctx, def.id, counts)
            tiles.add(
                QuickTile(
                    defId = def.id,
                    title = title,
                    iconRes = def.iconRes,
                    tint = ctx.getColor(def.tintRes),
                    onTint = ctx.getColor(def.onTintRes)
                ) { com.oentap.ledger.scheme.QuickEntryDefs.open(ctx, def.id) }
            )
        }
        // 末尾固定追加「全部」。
        tiles.add(
            QuickTile(
                defId = -1,
                title = ctx.getString(R.string.detail_type_all),
                iconRes = R.drawable.ot_grid,
                tint = ctx.getColor(R.color.type_10),
                onTint = ctx.getColor(R.color.on_type_10)
            ) { com.oentap.ledger.scheme.QuickEntryActivity.start(ctx) }
        )
        currentCoroutineContext().ensureActive()
        quickEntryAdapter?.submit(tiles)
        list.visibility = View.VISIBLE
        // 原版 updateQuickEntry：非 VIP 且 useDayCache>30 且已过 2026-03-05 时显示推广遮罩
        val useDayCache = try {
            AppDatabase.get(ctx).configDao().get()?.useDayCache ?: 0
        } catch (e: Exception) {
            0
        }
        val showTip = useDayCache > 30 && System.currentTimeMillis() >= TIP_CUTOFF
        currentCoroutineContext().ensureActive()
        quickTipView?.visibility = if (showTip) View.VISIBLE else View.GONE
    }

    /**
     * 首页快捷入口长按拖拽排序（原版 main/home/HomeFragment.java:706：
     * `rvList.setLongPressDragEnabled(true, new e(this))`，回调 main/entry/d.java:155-183）。
     * 原版口径：只有同 viewType 才能换位、id 为 -1 的「全部」占位项不可拖；松手后整体落库。
     */
    private fun setupQuickEntryDrag(list: RecyclerView, adapter: HomeQuickEntryAdapter) {
        val callback = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.START or ItemTouchHelper.END, 0
        ) {
            override fun isLongPressDragEnabled(): Boolean = true

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                if (from == to) return false
                // 原版 d.d：d()==-1 的「全部」项不参与交换
                val fromId = adapter.tileAt(from)?.defId ?: return false
                val toId = adapter.tileAt(to)?.defId ?: return false
                if (fromId == -1 || toId == -1) return false
                adapter.move(from, to)
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                // 原版 d.e：拖拽结束后把整份 id 序列写回 home_quick_entry
                persistQuickEntryOrder(adapter)
            }
        }
        ItemTouchHelper(callback).attachToRecyclerView(list)
    }

    /** 落库首页快捷入口顺序（原版 main/entry/d.e：只存 id 数组，-1「全部」不入库）。 */
    private fun persistQuickEntryOrder(adapter: HomeQuickEntryAdapter) {
        val ids = adapter.currentIds().filter { it > 0 }
        if (ids.isEmpty()) return
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                com.oentap.ledger.scheme.QuickEntryStore.save(ctx, ids)
            } catch (e: Exception) {
                android.util.Log.w("XxHomeQuick", "保存快捷入口顺序失败", e)
            }
        }
    }

    private fun setupQuickEntry() {
        val card = layoutInflater.inflate(R.layout.main_home_fragment_quick_entry, binding.contentLayout, false)
        // 布局里的 SwipeRecyclerView 是反编译桩（AdapterWrapper.onBindViewHolder 空实现），换成普通 RecyclerView
        val old = card.findViewById<View>(R.id.rv_list)
        val tip = card.findViewById<View>(R.id.tv_quick_tip)
        tip.visibility = View.GONE
        tip.setOnClickListener {
            // 原版点 tip 弹 VIP 弹窗；本版无 VIP 体系，点击后隐藏，避免遮罩挡住宫格
            it.visibility = View.GONE
        }
        quickTipView = tip
        val parent = old.parent as ViewGroup
        val index = parent.indexOfChild(old)
        val list = RecyclerView(requireContext())
        list.layoutParams = old.layoutParams
        list.clipToPadding = false
        list.overScrollMode = View.OVER_SCROLL_NEVER
        parent.removeViewAt(index)
        parent.addView(list, index)
        // 列数按屏宽动态计算（原版 main/entry/d.java:146-153），至少 4 列
        list.layoutManager = GridLayoutManager(requireContext(), com.oentap.ledger.scheme.QuickEntryColumns.count(requireContext()))
        list.itemAnimator = null
        list.isNestedScrollingEnabled = false
        val adapter = HomeQuickEntryAdapter()
        list.adapter = adapter
        quickEntryList = list
        quickEntryAdapter = adapter
        setupQuickEntryDrag(list, adapter)
        // 与预算卡一致：原版快捷入口卡左右留 8dp、上方 12dp
        (card.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            val inset = resources.getDimensionPixelSize(R.dimen.content_margin)
            lp.leftMargin = inset
            lp.rightMargin = inset
            lp.topMargin = UiUtils.dp(requireContext(), 12f)
            card.layoutParams = lp
        }
        quickEntryCard = card
        module(3).addView(card)
    }

    // ---------------- 数据加载 ----------------

    private fun reload() {
        loadJob?.cancel()
        budgetJob?.cancel()
        loadJob = viewLifecycleOwner.lifecycleScope.launch { reloadInternal() }
    }

    private suspend fun reloadInternal() = coroutineScope {
        val settings = Settings.get(requireContext())
        val db = AppDatabase.get(requireContext())
        val config = loadBook(db, settings)
        val now = Calendar.getInstance()
        year = now.get(Calendar.YEAR)
        month = now.get(Calendar.MONTH)
        val today = DateUtils.dayStart(now.timeInMillis)
        launch { refreshQuickEntry() }
        val recent = db.detailDao().recentForHome(bookId, settings.hideSystemType)
        val todayTotals = db.detailDao().homeTotals(bookId, settings.hideSystemType, today, today + DAY_MS)
        val columns = computeHomeColumns(settings, db, config, now.timeInMillis, todayTotals)
        if (recent.isNotEmpty()) {
            val accounts = db.accountDao().all()
            val subCategories = db.subCategoryDao().all()
            val locations = locationAddresses(db, recent)
            ensureActive()
            adapter.accountNames = accounts.associate { it.id to it.name }
            adapter.subCategoryIcons = subCategories.associate { it.id to it.icon }
            adapter.subCategoryTints = subCategories.associate { it.id to it.tint }
            adapter.locationAddresses = locations
        }
        ensureActive()
        render(columns, recent, todayTotals)
        refreshBudgetList()
        launch { refreshHomeTips(recent) }
        applyHomeOrder()
        binding.refresh.isRefreshing = false
    }

    /** 按当前账本 dataConfig（h1/h2/h3）计算封面卡三栏：标题 + 金额（P0-3）。 */
    private suspend fun computeHomeColumns(
        settings: Settings,
        db: AppDatabase,
        config: BookDataConfig,
        now: Long,
        today: HomeTotals
    ): List<Pair<String, Double>> {
        val keys = intArrayOf(config.h1, config.h2, config.h3)
        // 原版 q2/d.s(date)：本周起始按账本 weekStart（1=周一…7=周日）
        val weekStart = com.oentap.ledger.budget.BudgetPeriod.startOfWeek(now, settings.weekStartDay)
        val weekEnd = weekStart + 7 * DAY_MS
        val yearStart = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.MONTH, 0)
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val yearEnd = Calendar.getInstance().apply {
            timeInMillis = yearStart
            add(Calendar.YEAR, 1)
        }.timeInMillis

        // 三栏共用同一时段的汇总，只查询用户选择的时间范围。
        val cache = mutableMapOf<Pair<Long, Long>, HomeTotals>()
        suspend fun totals(range: Pair<Long, Long>): HomeTotals = cache.getOrPut(range) {
            db.detailDao().homeTotals(bookId, settings.hideSystemType, range.first, range.second)
        }
        val monthRange = DateUtils.monthRange(year, month, settings.monthStartDay)
        val passedDays = passedDaysOfMonth(settings.monthStartDay, now).toDouble()
        val remainDays = remainDaysOfMonth(settings.monthStartDay, now).toDouble()

        val budget = if (keys.none { it == 9 || it == 10 || it == 23 }) null else try {
            BudgetRepository.get(requireContext()).loadBudgetSummary(
                bookId, year, month, detailType = 0, showHomeOnly = false,
                monthStartDay = settings.monthStartDay, weekStartDay = settings.weekStartDay
            )
        } catch (e: Exception) {
            null
        }

        var assets = 0.0
        var debts = 0.0
        if (keys.any { it in 13..15 }) {
            val accountRepo = AccountRepository(db)
            val balances = accountRepo.balances()
            accountRepo.accounts().forEach { account ->
                val balance = balances[account.id] ?: 0.0
                if (balance >= 0) assets += balance else debts += -balance
            }
        }

        val epsilon = 1e-10
        return keys.map { key ->
            val title = SettingOptions.homeColumnName(key)
            val value = when (key) {
                0 -> today.expense
                1 -> today.income
                2 -> today.balance
                16 -> totals(weekStart to weekEnd).expense
                17 -> totals(weekStart to weekEnd).income
                18 -> totals(weekStart to weekEnd).balance
                3 -> totals(monthRange).expense
                4 -> totals(monthRange).income
                5 -> totals(monthRange).balance
                6 -> totals(yearStart to yearEnd).expense
                7 -> totals(yearStart to yearEnd).income
                8 -> totals(yearStart to yearEnd).balance
                23 -> {
                    // 原版 c3/q.java key 23：max(EPS, max(EPS, (剩余预算+本月已花)/剩余天数) - 本月已花)
                    val remain = budget?.remain ?: 0.0
                    val monthExpense = totals(monthRange).expense
                    val perDay = (remain + monthExpense) / remainDays.coerceAtLeast(epsilon)
                    Math.max(epsilon, Math.max(epsilon, perDay) - monthExpense)
                }
                9 -> budget?.remain ?: 0.0
                10 -> Math.max(epsilon, budget?.remain ?: 0.0) / remainDays
                11 -> totals(monthRange).expense / passedDays
                12 -> totals(monthRange).income / passedDays
                19 -> totals(monthRange).balance / passedDays
                13 -> assets - debts
                14 -> assets
                15 -> debts
                20 -> totals(0L to Long.MAX_VALUE).expense
                21 -> totals(0L to Long.MAX_VALUE).income
                else -> totals(0L to Long.MAX_VALUE).balance
            }
            title to value
        }
    }

    /** 原版 q2/d.java j()：本月已过天数（按 monthStartDay 口径）。 */
    private fun passedDaysOfMonth(startDay: Int, now: Long): Int {
        val calendar = Calendar.getInstance().apply { timeInMillis = now }
        val day = calendar.get(Calendar.DAY_OF_MONTH)
        if (startDay <= 1) return day.coerceAtLeast(1)
        if (day >= startDay) return day - startDay + 1
        val prev = Calendar.getInstance().apply {
            timeInMillis = now
            add(Calendar.MONTH, -1)
        }
        val prevDays = prev.getActualMaximum(Calendar.DAY_OF_MONTH)
        return (prevDays - startDay + 1 + day).coerceAtLeast(1)
    }

    /** 原版 q2/d.java q()：本月剩余天数（含今天，按 monthStartDay 口径）。 */
    private fun remainDaysOfMonth(startDay: Int, now: Long): Int {
        val calendar = Calendar.getInstance().apply { timeInMillis = now }
        val day = calendar.get(Calendar.DAY_OF_MONTH)
        val monthDays = calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
        if (startDay <= 1) return (monthDays + 1 - day).coerceAtLeast(1)
        if (day < startDay) return (startDay - day).coerceAtLeast(1)
        return (monthDays - day + startDay).coerceAtLeast(1)
    }

    private fun render(columns: List<Pair<String, Double>>, details: List<DetailEntity>, today: HomeTotals) {
        val settings = Settings.get(requireContext())
        val hide = settings.hideAmount
        columnValues = columns.map { it.second }
        val values = columns.map { (title, value) -> title to if (hide) "••••" else AmountUtils.grouped(value) }
        binding.cardTop.ledgerContent {
            BalanceCard(values, hide, onToggle = {
                settings.hideAmount = !settings.hideAmount
                com.oentap.ledger.core.widget.WidgetConfig.hideAmount = settings.hideAmount
                render(columns, details, today)
                refreshBudgetList()
            }, onOpen = ::openCover, cover = coverKey, darkText = coverTextDark)
        }

        // P0-1：扁平最近明细（原版 loadRecentList，无日期分组、无时间范围）
        val count = settings.homeDetailCount.coerceIn(0, 6)
        val recent = details.take(count)
        adapter.submitDetails(recent, count)
        val empty = details.isEmpty()
        listBinding.recentCard.visibility = if (recent.isEmpty()) View.GONE else View.VISIBLE
        listBinding.mainEmptyView.visibility = if (empty) View.VISIBLE else View.GONE
        renderTodayCard(today)
    }

    private suspend fun locationAddresses(db: AppDatabase, details: List<DetailEntity>): Map<Long, String> {
        val ids = details.map { it.locationId }.filter { it > 0L }.distinct()
        if (ids.isEmpty()) return emptyMap()
        // 与记账页同源：地址口径开关只存在 app_config 的 location_show_detail（原版 x9.d.d / c3/e.java:192），
        // 不另设 SharedPreferences 副本，避免两套开关不一致。
        val showDetail = try {
            db.appConfigDao().get("location_show_detail")?.toBoolean() ?: false
        } catch (e: Exception) {
            false
        }
        return try {
            db.locationDao().findByIds(ids).associate { location ->
                val text = if (showDetail) {
                    location.addressDetail?.takeIf { it.isNotEmpty() } ?: location.address.orEmpty()
                } else {
                    location.address?.takeIf { it.isNotEmpty() } ?: location.addressDetail.orEmpty()
                }
                location.id to text
            }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    /** 原版：点日历卡 → 日历视图（DetailCalendarActivity）。 */
    private fun openCalendar() {
        com.oentap.ledger.misc.DetailCalendarActivity.start(requireContext())
    }

    /** P1-8：备份引导 / 回收站 / 草稿 / 短信四条提示（原版 showBackupGuideOrPraise + loadRecycleCount 等）。 */
    private suspend fun refreshHomeTips(details: List<DetailEntity>) = coroutineScope {
        val ctx = requireContext()
        val prefs = TransferPrefs.get(ctx)

        // 备份引导：有≥3条明细且两路自动备份都未开启（原版 getBackupGuide == 1）
        val backupGuide = details.size >= 3 && !prefs.autoBackupLocal && !prefs.autoBackupWeb
        binding.layoutBackup.visibility = if (backupGuide) View.VISIBLE else View.GONE

        // 切换账本或导入后会重建首页。查询内部可能将取消转成默认值，更新视图前检查生命周期。
        val requestedBook = bookId
        launch {
            val db = AppDatabase.get(ctx)
            val recycle = try {
                db.detailDao().countDeleted(requestedBook)
            } catch (e: Exception) {
                0
            }
            ensureActive()
            if (requestedBook != bookId) return@launch
            binding.layoutRecycle.visibility = if (recycle > 500) View.VISIBLE else View.GONE
            if (recycle > 500) {
                binding.layoutRecycle.setText(R.string.setting_recycle_tip_msg)
                binding.layoutRecycle.removeCloseButton()
                binding.layoutRecycle.setOnClickListener {
                    com.oentap.ledger.detail.RecycleActivity.start(ctx)
                }
            }
        }

        // 草稿未读数
        launch {
            val db = AppDatabase.get(ctx)
            val draft = try {
                db.autoDao().unreadCount()
            } catch (e: Exception) {
                0
            }
            ensureActive()
            binding.layoutDraft.visibility = if (draft > 0) View.VISIBLE else View.GONE
            if (draft > 0) {
                binding.layoutDraft.setText(ctx.getString(R.string.auto_draft_home_tip, draft))
                binding.layoutDraft.showCloseButton()
                binding.layoutDraft.setOnClickCloseButtonListener { binding.layoutDraft.hide() }
                binding.layoutDraft.setOnClickListener {
                    com.oentap.ledger.auto.AutoDraftActivity.start(ctx)
                }
            }
        }
        // 评分引导（praise）依赖原版 PraiseModel / 远程配置，本版无对应实现，保持隐藏
        binding.layoutPraise.visibility = View.GONE
    }

    private fun toast(message: String) {
        Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
    }

    override fun onShow() = reload()

    private companion object {
        const val DAY_MS = 24L * 60L * 60L * 1000L

        /** 原版快捷入口推广遮罩的截止日期 2026-03-05。 */
        val TIP_CUTOFF: Long = java.util.GregorianCalendar(2026, Calendar.MARCH, 5).timeInMillis
    }
}
