package com.oentap.ledger.extra

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.R
import com.oentap.ledger.budget.BudgetPeriod
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.util.AmountUtils
import com.oentap.ledger.core.util.DateUtils
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.extra.SearchFilterSelectActivity as Selector
import com.oentap.ledger.ui.DatePanel
import com.oentap.ledger.ui.DatePart
import com.oentap.ledger.ui.FormButtons
import com.oentap.ledger.ui.GlassPage
import com.oentap.ledger.ui.NumberInputPanel
import com.oentap.ledger.ui.chooseOne
import com.oentap.ledger.ui.showLedgerPicker
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** 日期筛选以首、末两天的本地零点表示，起止日期都包含在内。 */
internal data class QuickDate(val label: Int, val start: Long, val end: Long)

internal fun datePresets(today: Long, settings: Settings): List<QuickDate> {
    fun shiftDay(time: Long, count: Int) = Calendar.getInstance().apply {
        timeInMillis = time
        add(Calendar.DAY_OF_MONTH, count)
    }.timeInMillis
    val calendar = Calendar.getInstance().apply { timeInMillis = today }
    val year = calendar.get(Calendar.YEAR)
    val week = BudgetPeriod.startOfWeek(today, settings.weekStartDay)
    val month = DateUtils.monthRange(year, calendar.get(Calendar.MONTH), settings.monthStartDay)
    val yearStart = DateUtils.monthRange(year, Calendar.JANUARY, 1).first
    val yearEnd = DateUtils.monthRange(year, Calendar.DECEMBER, 1).second
    return listOf(
        QuickDate(R.string.detail_type_all, 0L, 0L),
        QuickDate(R.string.date_picker_date_1, today, today),
        QuickDate(R.string.date_picker_date_week, week, shiftDay(week, 6)),
        QuickDate(R.string.date_picker_date_month, month.first, shiftDay(month.second, -1)),
        QuickDate(R.string.date_picker_date_year, yearStart, shiftDay(yearEnd, -1)),
        QuickDate(R.string.date_picker_date_7, shiftDay(today, -6), today),
        QuickDate(R.string.date_picker_date_30, shiftDay(today, -29), today),
        QuickDate(R.string.date_picker_date_90, shiftDay(today, -89), today),
        QuickDate(R.string.date_picker_date_180, shiftDay(today, -179), today),
        QuickDate(R.string.date_picker_date_365, shiftDay(today, -364), today)
    )
}

/** 搜索、日历、报表、报销及应收应付共用筛选页，回传原有的 DetailFilter JSON。 */
class SearchFilterActivity : GlassPage() {
    private val settings by lazy { Settings.get(this) }
    private val prefs by lazy { ExtraPrefs(this) }
    private val from by lazy { intent.getIntExtra(EXTRA_FROM, FROM_SEARCH) }
    private val detailTypeMode by lazy { intent.getIntExtra(EXTRA_MODE, 0) }
    private val initial by lazy { DetailFilter.fromJson(intent.getStringExtra(EXTRA_FILTER)) }
    private var filter by mutableStateOf(DetailFilter())
    private var savedFilters by mutableStateOf<List<SavedFilter>>(emptyList())
    private var currentBookId by mutableLongStateOf(0L)
    private var names by mutableStateOf<Map<Int, Map<Long, String>>>(emptyMap())
    private var today by mutableLongStateOf(0L)
    private var preset by mutableIntStateOf(0)
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        filter = DetailFilter.fromJson(savedInstanceState?.getString(STATE_FILTER)) ?: initial ?: DetailFilter()
        preset = savedInstanceState?.getInt(STATE_PRESET) ?: 0
        savedFilters = SavedFilter.listFromJson(prefs.commonFilters)
        currentBookId = Settings.get(this).currentBookId
        lifecycleScope.launch { names = loadFilterNames() }
    }

    override fun onResume() {
        super.onResume()
        today = DateUtils.dayStart(System.currentTimeMillis())
        currentBookId = Settings.get(this).currentBookId
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_FILTER, DetailFilter.toJson(filter))
        outState.putInt(STATE_PRESET, preset)
        super.onSaveInstanceState(outState)
    }

    @Composable
    override fun Content() {
        // 从已有条件重置后，返回键也要把清空结果交还给调用方。
        BackHandler(enabled = initial?.isEmpty == false || !filter.isEmpty, onBack = ::submit)
        val group = Modifier.padding(horizontal = 12.dp).padding(bottom = 6.dp)
        val showDate = from != FROM_CHART && from != FROM_CALENDAR
        val showStatus = from != FROM_ACCOUNT && from != FROM_BX && from != FROM_PRE_INCOME
        Page(getString(R.string.search_filter), actions = {
            GlassIconButton(onClick = ::saveCommonFilter) {
                Icon(painterResource(R.drawable.ot_template), getString(R.string.detail_filter_save_common),
                    Modifier.size(24.dp), tint = MiuixTheme.colorScheme.onSurface)
            }
        }, bottomBar = {
            FormButtons(getString(R.string.action_confirm), secondaryButton = {
                TextButton(getString(R.string.batch_rollback), modifier = Modifier.weight(1f),
                    enabled = !filter.isEmpty, onClick = {
                        preset = 0
                        filter = DetailFilter()
                    })
            }, save = ::submit)
        }) {
            val visibleSaved = savedFilters.filter { it.visibleIn(currentBookId, from) }
            if (visibleSaved.isNotEmpty()) item {
                SmallTitle("常用方案")
                SavedFilterRow(visibleSaved, filter, onSelect = {
                    preset = 0
                    filter = it.filter.copy()
                }, onDelete = ::confirmDelete)
            }
            if (showDate) item {
                SmallTitle(getString(R.string.detail_filter_date))
                Card(group) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        QuickDates()
                        FilterRange(R.string.date_picker_date_start, R.string.date_picker_date_end,
                            dateText(filter.dateStart), dateText(filter.dateEnd), ::pickDate)
                    }
                }
            }
            item {
                SmallTitle(getString(R.string.detail_filter_amount))
                Card(group) {
                    Box(Modifier.padding(12.dp)) {
                        FilterRange(R.string.detail_filter_min_amount, R.string.detail_filter_max_amount,
                            amountText(filter.amountMin), amountText(filter.amountMax), ::pickAmount)
                    }
                }
            }
            item {
                SmallTitle("明细条件")
                Card(group) {
                    Box(Modifier.padding(12.dp)) { OtherConditions() }
                    if (showStatus && !settings.showBook) Dimension(R.string.book, Selector.KIND_BOOK, filter.bookIds)
                    Dimension(R.string.detail_filter_type, Selector.KIND_TYPE, filter.typeIds)
                    if (from != FROM_ACCOUNT) Dimension(R.string.detail_filter_account, Selector.KIND_ACCOUNT, filter.accountIds)
                    if (settings.showTag) Dimension(R.string.detail_filter_tag, Selector.KIND_TAG, filter.tagIds)
                    if (settings.showMember) Dimension(R.string.detail_filter_member, Selector.KIND_MEMBER, filter.memberIds)
                    if (settings.showShop) Dimension(R.string.detail_shop_title, Selector.KIND_SHOP, filter.shopIds)
                    if (settings.showCurrency) Dimension(R.string.detail_filter_currency, Selector.KIND_CURRENCY,
                        filter.currencyIds.toLongArrayOrNull())
                    FilterOption(R.string.auto_widget_remark, filter.remark) {
                        extraInputText(this@SearchFilterActivity, getString(R.string.auto_widget_remark), filter.remark,
                            getString(R.string.detail_filter_remark_hint)) { filter = filter.copy(remark = it) }
                    }
                    Presence(R.string.detail_filter_location, filter.address) { filter = filter.copy(address = it) }
                    Presence(R.string.detail_link_name, filter.link) { filter = filter.copy(link = it) }
                }
            }
            item {
                SmallTitle("来源与状态")
                Card(group.padding(bottom = 8.dp)) {
                    Dimension(R.string.detail_filter_from, Selector.KIND_FROM, filter.froms.toLongArrayOrNull())
                    if (from != FROM_BX && from != FROM_PRE_INCOME && from != FROM_CHART) {
                        Dimension(R.string.detail_filter_bx, Selector.KIND_BX, filter.bx.toLongArrayOrNull())
                    }
                    if (settings.showBudget) Dimension(R.string.budget_label, Selector.KIND_BUDGET,
                        filter.budgetFlags.toLongArrayOrNull())
                    if (showStatus) {
                        Dimension(R.string.account_reconciliation_state, Selector.KIND_CHECK, filter.checkFlags.toLongArrayOrNull())
                        Dimension(R.string.pre_state, Selector.KIND_PRE, filter.preFlags.toLongArrayOrNull())
                    }
                }
            }
        }
    }

    @Composable
    private fun OtherConditions() {
        val options = buildList {
            add(FilterChip(R.string.detail_filter_image, filter.image) { filter = filter.copy(image = !filter.image) })
            if (from != FROM_PRE_INCOME && from != FROM_CHART) {
                add(FilterChip(R.string.detail_filter_refund, filter.refund) { filter = filter.copy(refund = !filter.refund) })
            }
            if (settings.showPreferential && from != FROM_PRE_INCOME) {
                add(FilterChip(R.string.detail_filter_preferential, filter.preferential) {
                    filter = filter.copy(preferential = !filter.preferential)
                })
            }
            if (from != FROM_BX && from != FROM_CHART) {
                add(FilterChip(R.string.detail_not_include_speeding, filter.include) { filter = filter.copy(include = !filter.include) })
            }
            if (from == FROM_CHART) {
                add(bxChip(R.string.bx_wait, DetailEntity.BX_WAIT))
                add(bxChip(R.string.bx_finish, DetailEntity.BX_FINISH))
            }
        }
        FilterChips(options)
    }

    private fun bxChip(label: Int, status: Int): FilterChip {
        val checked = filter.bx?.contains(status) == true
        return FilterChip(label, checked) {
            val values = filter.bx?.toMutableList() ?: mutableListOf()
            if (checked) values.remove(status) else values.add(status)
            filter = filter.copy(bx = values.takeIf { it.isNotEmpty() }?.toIntArray())
        }
    }

    @Composable
    private fun Dimension(title: Int, kind: Int, ids: LongArray?) {
        val labels = names[kind]
        val summary = if (ids == null) "" else ids.joinToString("、", limit = 3, truncated = "等${ids.size}项") {
            labels?.get(it) ?: it.toString()
        }
        FilterOption(title, summary, getString(R.string.detail_type_all)) {
            Selector.startForResult(this, kind, ids, detailTypeMode, kind)
        }
    }

    @Composable
    private fun Presence(title: Int, value: String, onPick: (String) -> Unit) {
        FilterOption(title, value) {
            val options = listOf("有", "无", "不限")
            val current = options.indexOf(value.trim()).takeIf { it >= 0 } ?: options.lastIndex
            chooseOne(getString(title), options, current) { onPick(if (it == options.lastIndex) "" else options[it]) }
        }
    }

    @Composable
    private fun QuickDates() {
        val dates = remember(today) { datePresets(today, settings) }
        // 本周最后一天与近 7 天等区间可能相同，优先高亮本次点选的快捷项。
        val matches = dates.filter { it.start == filter.dateStart && it.end == filter.dateEnd }
        val active = matches.firstOrNull { it.label == preset } ?: matches.firstOrNull()
        FilterChips(dates.map { date ->
            FilterChip(date.label, date == active) {
                preset = date.label
                filter = filter.copy(dateStart = date.start, dateEnd = date.end)
            }
        }, singleChoice = true)
    }

    private fun dateText(value: Long): String? = if (value > 0) dateFormat.format(Date(value)) else null
    private fun amountText(value: Double): String? = if (value >= 0) AmountUtils.plain(value) else null

    private fun pickDate(start: Boolean) {
        val initial = if (start) filter.dateStart else filter.dateEnd
        val title = getString(if (start) R.string.date_picker_date_start else R.string.date_picker_date_end)
        showLedgerPicker { close ->
            val clear: (() -> Unit)? = if (initial <= 0L) null else ({
                close()
                preset = 0
                filter = if (start) filter.copy(dateStart = 0L) else filter.copy(dateEnd = 0L)
            })
            DatePanel(initial, DatePart.DATE, close, clear, title) { date ->
                close()
                preset = 0
                val day = DateUtils.dayStart(date)
                filter = if (start) {
                    filter.copy(dateStart = day, dateEnd = if (filter.dateEnd in 1L until day) day else filter.dateEnd)
                } else {
                    filter.copy(dateStart = minOf(filter.dateStart, day), dateEnd = day)
                }
            }
        }
    }

    private fun pickAmount(minimum: Boolean) {
        val initial = if (minimum) filter.amountMin else filter.amountMax
        val title = getString(if (minimum) R.string.detail_filter_min_amount else R.string.detail_filter_max_amount)
        showLedgerPicker { close ->
            NumberInputPanel(title, amountText(initial).orEmpty(), close, hint = "不限", keyboard = KeyboardType.Decimal,
                error = "请输入有效金额", parse = { input ->
                    if (input.isEmpty()) -1.0 else input.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
                }) { amount ->
                filter = if (minimum) filter.copy(amountMin = amount) else filter.copy(amountMax = amount)
            }
        }
    }

    private fun saveCommonFilter() {
        extraInputText(this, getString(R.string.detail_filter_save_common_title), "",
            getString(R.string.detail_filter_save_common_hint)) { name ->
            if (name.isBlank()) return@extraInputText
            if (savedFilters.any { it.visibleIn(currentBookId, from) && it.name == name }) {
                extraToast(this, R.string.detail_filter_save_common_error)
                return@extraInputText
            }
            savedFilters = savedFilters + SavedFilter(name, filter.copy(), currentBookId, from)
            prefs.commonFilters = SavedFilter.listToJson(savedFilters)
            extraToast(this, "已保存常用方案")
        }
    }

    private fun confirmDelete(saved: SavedFilter) {
        extraConfirm(this, getString(R.string.action_delete), getString(R.string.detail_filter_save_delete, saved.name)) {
            savedFilters = savedFilters.filterNot {
                it.name == saved.name && it.bookId == saved.bookId && it.from == saved.from
            }
            prefs.commonFilters = SavedFilter.listToJson(savedFilters)
        }
    }

    private fun submit() {
        setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_FILTER, DetailFilter.toJson(filter)))
        finish()
    }

    @Deprecated("系统维度选择页回传")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK || data == null) return
        val ids = data.getLongArrayExtra(Selector.RESULT_IDS)?.takeIf { it.isNotEmpty() }
        filter = when (requestCode) {
            Selector.KIND_TYPE -> filter.copy(typeIds = ids)
            Selector.KIND_ACCOUNT -> filter.copy(accountIds = ids)
            Selector.KIND_TAG -> filter.copy(tagIds = ids)
            Selector.KIND_MEMBER -> filter.copy(memberIds = ids)
            Selector.KIND_SHOP -> filter.copy(shopIds = ids)
            Selector.KIND_BOOK -> filter.copy(bookIds = ids)
            Selector.KIND_CURRENCY -> filter.copy(currencyIds = ids.toIntArrayOrNull())
            Selector.KIND_FROM -> filter.copy(froms = ids.toIntArrayOrNull())
            Selector.KIND_BX -> filter.copy(bx = ids.toIntArrayOrNull())
            Selector.KIND_BUDGET -> filter.copy(budgetFlags = ids.toIntArrayOrNull())
            Selector.KIND_PRE -> filter.copy(preFlags = ids.toIntArrayOrNull())
            Selector.KIND_CHECK -> filter.copy(checkFlags = ids.toIntArrayOrNull())
            else -> return
        }
    }

    companion object {
        /** 明细列表 / 搜索页。 */
        const val FROM_SEARCH = 0

        /** 报销页。 */
        const val FROM_BX = 1

        /** 报表页。 */
        const val FROM_CHART = 2

        /** 账户详情。 */
        const val FROM_ACCOUNT = 3

        /** 应收应付。 */
        const val FROM_PRE_INCOME = 4

        /** 日历视图。 */
        const val FROM_CALENDAR = 5

        private const val EXTRA_FILTER = "init"
        private const val EXTRA_FROM = "init2"
        private const val EXTRA_MODE = "init3"

        /** 出参：筛选条件 JSON（用 DetailFilter.fromJson 还原）。 */
        const val RESULT_FILTER = "result"

        private const val STATE_FILTER = "filter_draft"
        private const val STATE_PRESET = "date_preset"

        /** 打开高级筛选并等待结果（原版 create(context, DetailFilterModel[, from])）。 */
        fun create(
            context: Context,
            filter: DetailFilter?,
            from: Int = FROM_SEARCH,
            detailTypeMode: Int = 0
        ): Intent = Intent(context, SearchFilterActivity::class.java)
            .putExtra(EXTRA_FILTER, DetailFilter.toJson(filter))
            .putExtra(EXTRA_FROM, from)
            .putExtra(EXTRA_MODE, detailTypeMode)

        @Suppress("DEPRECATION")
        fun startForResult(
            activity: Activity,
            filter: DetailFilter?,
            requestCode: Int,
            from: Int = FROM_SEARCH,
            detailTypeMode: Int = 0
        ) {
            activity.startActivityForResult(
                create(activity, filter, from, detailTypeMode),
                requestCode
            )
        }

        fun start(context: Context, filter: DetailFilter? = null, from: Int = FROM_SEARCH) {
            val intent = create(context, filter, from)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}

/** 高级筛选和搜索结果摘要使用同一份标签映射。 */
internal suspend fun Context.loadFilterNames(): Map<Int, Map<Long, String>> {
    val db = AppDatabase.get(this)
    return mapOf(
        Selector.KIND_TYPE to (db.categoryDao().all().associate { it.id to it.name } +
            db.subCategoryDao().all().associate { it.id to it.name }),
        Selector.KIND_ACCOUNT to db.accountDao().all().associate { it.id to it.name },
        Selector.KIND_TAG to db.tagDao().all().associate { it.id to it.name },
        Selector.KIND_MEMBER to db.memberDao().all().associate { it.id to it.name },
        Selector.KIND_SHOP to db.shopDao().all().associate { it.id to it.name },
        Selector.KIND_BOOK to db.accountBookDao().all().associate { it.id to it.name },
        Selector.KIND_CURRENCY to (db.currencyDao().all().associate { it.id to it.name } + (0L to "人民币")),
        Selector.KIND_FROM to mapOf(
            DetailEntity.FROM_NORMAL.toLong() to getString(R.string.detail_filter_from_normal),
            DetailEntity.FROM_VOICE.toLong() to "语音记账",
            DetailEntity.FROM_AUTO.toLong() to "自动记账",
            DetailEntity.FROM_CYCLE.toLong() to "周期记账",
            DetailEntity.FROM_IMPORT.toLong() to "导入",
            DetailEntity.FROM_TEMPLATE.toLong() to "模板记账",
            DetailEntity.FROM_ACCOUNT_CHANGE.toLong() to getString(R.string.detail_filter_from_account_change),
            DetailEntity.FROM_SCHEME.toLong() to "快捷记账"
        ),
        Selector.KIND_BX to mapOf(0L to getString(R.string.bx_none), 1L to getString(R.string.bx_wait),
            2L to getString(R.string.bx_finish)),
        Selector.KIND_BUDGET to mapOf(1L to getString(R.string.budget_include_budget), 2L to getString(R.string.budget_not_include)),
        Selector.KIND_PRE to mapOf(1L to "正常（非应收应付）", 2L to getString(R.string.pre_title)),
        Selector.KIND_CHECK to mapOf(1L to getString(R.string.account_reconciliation_checked),
            2L to getString(R.string.account_reconciliation_uncheck))
    )
}
