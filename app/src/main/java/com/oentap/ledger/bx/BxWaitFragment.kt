package com.oentap.ledger.bx

import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.R
import com.oentap.ledger.core.base.XxFragment
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.databinding.SettlementListFragmentBinding
import com.oentap.ledger.detail.DetailActions
import com.oentap.ledger.detail.search.SearchActivity
import com.oentap.ledger.extra.DetailFilter
import com.oentap.ledger.ui.BatchAction
import kotlinx.coroutines.launch

/**
 * 待报销列表（原版 com.cxincx.xxjz.setting.bx.BxWaitFragment）。
 *
 * - 按月分组、可勾选（bx=1 的支出明细），底部「全选 + 合计 + 笔数 + 报销」
 * - 点复选框勾选，点整行进「记一笔」编辑（原版 setting/bx/g.java:38-47）
 * - 勾选后点「报销」直接进入 [BxConfirmActivity]（原版金额确认页）
 * - 长按明细打开批量操作与明细菜单
 */
class BxWaitFragment : XxFragment<SettlementListFragmentBinding>() {

    private lateinit var adapter: BxListAdapter
    private lateinit var repository: BxRepository
    private var bookId: Long = 0L
    private var relink: BxRelinkParams? = null

    override fun inflateBinding(inflater: LayoutInflater, container: ViewGroup?): SettlementListFragmentBinding =
        SettlementListFragmentBinding.inflate(inflater, container, false)

    override fun initView(savedInstanceState: Bundle?) {
        bookId = arguments?.getLong(ARG_BOOK_ID) ?: 0L
        relink = BxRelinkParams.from(arguments)
        repository = BxRepository(requireContext())
        adapter = BxListAdapter(
            selectable = true,
            // 原版 setting/bx/g.java:38-47：整行点击 = 进「记一笔」编辑，勾选只由左侧复选框触发
            onItemClick = { detail ->
                com.oentap.ledger.main.entry.DetailCreateActivity.startEdit(requireContext(), detail.id)
            },
            amountOf = { detail -> BxFormat.bxRemain(detail) },
            onItemLongClick = ::showItemMenu
        )
        adapter.attach(binding, R.string.bx_wait_empty,
            BatchAction(getString(R.string.bx), R.drawable.ot_receipt, run = ::openCreate))
        (activity as? BxActivity)?.filterLive?.observe(viewLifecycleOwner) { reload() }
    }

    override fun onResume() {
        super.onResume()
        if (::adapter.isInitialized) reload()
    }

    // ---------------- 数据 ----------------

    private fun reload() {
        viewLifecycleOwner.lifecycleScope.launch {
            if (bookId <= 0L) bookId = repository.resolveBookId()
            val raw = repository.bxList(bookId, DetailEntity.BX_WAIT)
            val list = (activity as? BxActivity)?.filterLive?.value?.filter(raw) ?: raw
            val groups = repository.groupBx(list, DetailEntity.BX_WAIT)
            adapter.submit(groups, repository.accountNames(), repository.subIcons())
        }
    }

    // ---------------- 操作 ----------------

    /**
     * 勾选后点「报销」直接进金额确认页（原版 c4/a.java:249-256 → BxConfirmActivity.start）。
     */
    private fun openCreate() {
        val ids = adapter.selectedIds().toLongArray()
        if (ids.isEmpty()) return
        BxConfirmActivity.start(
            requireContext(),
            ids,
            relink?.amount ?: adapter.selectedTotal(),
            relink?.accountId?.takeIf { it > 0L } ?: 0L,
            relink?.time?.takeIf { it > 0L } ?: System.currentTimeMillis(),
            relink = relink
        )
    }

    /**
     * 长按明细：复用明细页的通用长按菜单（原版 setting/bx/BxWaitFragment.java:36-39 调
     * account/vm/b.java:532-568 u(..., z4=true, ...)），批量位为 true 所以首项是「批量操作」；
     * 原版该菜单里没有「非报销」，改为待报销状态由「记一笔」的报销 chip 控制。
     */
    private fun showItemMenu(detail: DetailEntity) {
        DetailActions.show(
            requireActivity() as AppCompatActivity,
            detail,
            onBatch = { openBatch(detail) }
        ) { reload() }
    }

    /** 批量操作（原版 j7/d.java:372-384）：进搜索页批量模式，条件锁本账本 + 待报销。 */
    private fun openBatch(detail: DetailEntity) {
        SearchActivity.startForBatch(
            requireContext(),
            DetailFilter(
                bx = intArrayOf(DetailEntity.BX_WAIT),
                bookIds = longArrayOf(bookId),
                detailTypes = intArrayOf(DetailEntity.TYPE_SPEEDING)
            ),
            detail.id
        )
    }

    companion object {
        private const val ARG_BOOK_ID = "book_id"

        fun newInstance(bookId: Long, relink: BxRelinkParams? = null): BxWaitFragment = BxWaitFragment().apply {
            arguments = Bundle().apply {
                putLong(ARG_BOOK_ID, bookId)
                BxRelinkParams.put(this, relink)
            }
        }
    }
}
