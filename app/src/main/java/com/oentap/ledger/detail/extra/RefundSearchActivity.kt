package com.oentap.ledger.detail.extra

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.oentap.ledger.core.base.GlassViewActivity
import com.oentap.ledger.core.util.AmountUtils
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.databinding.MainSearchActivityBinding
import com.oentap.ledger.detail.DetailGrouping
import com.oentap.ledger.detail.DetailListAdapter
import com.oentap.ledger.detail.DetailStats
import com.oentap.ledger.detail.search.SearchField
import com.oentap.ledger.ui.ledgerContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 退款原单沿用明细搜索栏，只在原账本内列出可退款的账单。 */
class RefundSearchActivity : GlassViewActivity() {
    private val binding by lazy { MainSearchActivityBinding.inflate(layoutInflater) }
    private val db by lazy { AppDatabase.get(this) }
    private val adapter = DetailListAdapter(onItemClick = ::pick, onItemLongClick = ::pick).apply {
        showStats = false
        showSortRow = false
        renderer.showDate = true
    }
    private val detailType by lazy { intent.getIntExtra(EXTRA_DETAIL_TYPE, DetailEntity.TYPE_SPEEDING) }
    private val params by lazy { RefundParamsCodec.read(intent) }
    private var query by mutableStateOf("")
    private var searchJob: Job? = null

    override fun initContentView() = setContentView(binding.root)

    override fun initView(savedInstanceState: Bundle?) {
        pageTitle = "查找退款原单"
        val target = when (detailType) {
            DetailEntity.TYPE_SPEEDING -> "选择原支出"
            DetailEntity.TYPE_INCOME -> "选择原收入"
            else -> "选择原账单"
        }
        pageSubtitle = params?.amount?.takeIf { it > 0 }?.let {
            "$target · 本次退款 ${AmountUtils.grouped(it)}"
        } ?: target
        query = savedInstanceState?.getString(STATE_QUERY).orEmpty()
        binding.mainList.layoutManager = LinearLayoutManager(this)
        binding.mainList.adapter = adapter
        binding.mainList.itemAnimator = null
        binding.queryBar.ledgerContent {
            SearchField("原账单", query, savedInstanceState == null, onChange = {
                query = it
                search(SEARCH_DELAY)
            }, onSubmit = { search() })
        }
        search()
    }

    override fun onRestart() {
        super.onRestart()
        search()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_QUERY, query)
        super.onSaveInstanceState(outState)
    }

    private fun search(wait: Long = 0L) {
        searchJob?.cancel()
        val keyword = query.trim()
        searchJob = lifecycleScope.launch {
            delay(wait)
            val book = params?.bookId?.takeIf { it > 0L } ?: ExtraDb.bookId(this@RefundSearchActivity, db)
            val currency = ExtraDb.bookCurrency(db, book)
            val all = db.detailDao().listAlive(book)
            val type = detailType
            val groups = withContext(Dispatchers.Default) {
                val tokens = keyword.split(" ").filter { it.isNotEmpty() }
                val items = all.filter {
                    !it.isPre && it.detailType in DetailEntity.TYPE_SPEEDING..DetailEntity.TYPE_INCOME &&
                        (type == DETAIL_TYPE_ALL || it.detailType == type) &&
                        it.from != DetailEntity.FROM_REFUND &&
                        ExtraDetail.baseAmount(it, currency) - ExtraDetail.baseRefund(it, currency) > 0.005 &&
                        matchesKeyword(it, tokens)
                }
                DetailGrouping.build(items, DetailGrouping.SORT_DATE_DESC)
            }
            adapter.renderer.accountNames = db.accountDao().all().associate { it.id to it.name }
            adapter.renderer.subCategoryIcons = db.subCategoryDao().all().associate { it.id to it.icon }
            adapter.submit(groups, DetailStats())
            binding.mainList.isVisible = groups.isNotEmpty()
            binding.emptyView.isVisible = groups.isEmpty()
            binding.mainList.scrollToPosition(0)
        }
    }

    /**
     * 原版 c3.q.R 关键字匹配：空格分词，每个词都需命中分类/类型/标签/备注/商家/金额显示之一
     * （不区分大小写）；关键字为空时命中全部。
     */
    private fun matchesKeyword(detail: DetailEntity, tokens: List<String>): Boolean {
        if (tokens.isEmpty()) return true
        val fields = listOfNotNull(
            detail.itemTypeName,
            detail.typeName,
            detail.tagName,
            detail.remark,
            detail.shopName,
            AmountUtils.plain(detail.amount),
            AmountUtils.grouped(detail.amount),
            AmountUtils.plain(detail.currencyAmount),
            AmountUtils.grouped(detail.currencyAmount)
        )
        return tokens.all { token -> fields.any { it.contains(token, ignoreCase = true) } }
    }

    /**
     * 原版 RefundSearchActivity.onListItemClick → c0.b.o(this, detail, mRefundParams)：
     * 选中原账单后直接进入退款页/退款记录页（带预填参数），不再返回调用页。
     */
    private fun pick(detail: DetailEntity) {
        ExtraEntries.refund(this, detail, params)
    }

    companion object {
        private const val STATE_QUERY = "query"
        private const val SEARCH_DELAY = 300L
        private const val DETAIL_TYPE_ALL = -1

        /** 入参：限定明细类型（0 支出 / 1 收入 / -1 不限）。 */
        private const val EXTRA_DETAIL_TYPE = "INIT_DETAIL_TYPE"

        /** 返回：选中的原明细 id。 */
        const val EXTRA_RESULT_DETAIL_ID = "result_detail_id"

        fun start(
            context: Context,
            params: RefundParams? = null,
            detailType: Int = DetailEntity.TYPE_SPEEDING
        ) {
            val intent = Intent(context, RefundSearchActivity::class.java)
            intent.putExtra(EXTRA_DETAIL_TYPE, detailType)
            RefundParamsCodec.write(intent, params)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
