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
 * 应收 / 应付列表（原版 com.cxincx.xxjz.detail.PreFragment）。
 *
 * - 按月分组、可勾选的未结清明细（isPre=true）
 * - 底部「全选 + 合计 + 笔数 + 收款/付款」→ [PreConfirmActivity]
 * - 点击明细 → 主记账页编辑；长按：原版明细操作菜单
 */
class PreListFragment : XxFragment<SettlementListFragmentBinding>() {

    private lateinit var adapter: BxListAdapter
    private lateinit var repository: BxRepository
    private var bookId: Long = 0L
    private var detailType: Int = DetailEntity.TYPE_INCOME
    private var relink: BxRelinkParams? = null

    override fun inflateBinding(inflater: LayoutInflater, container: ViewGroup?): SettlementListFragmentBinding =
        SettlementListFragmentBinding.inflate(inflater, container, false)

    override fun initView(savedInstanceState: Bundle?) {
        bookId = arguments?.getLong(ARG_BOOK_ID) ?: 0L
        detailType = arguments?.getInt(ARG_DETAIL_TYPE) ?: DetailEntity.TYPE_INCOME
        relink = BxRelinkParams.from(arguments)
        repository = BxRepository(requireContext())
        adapter = BxListAdapter(
            selectable = true,
            amountOf = { detail -> BxFormat.preRemain(detail) },
            onItemClick = { detail ->
                // 原版 detail/c2.java:38-46 明细点击 → DetailCreateStarter.startToEdit（主记账页编辑）
                com.oentap.ledger.main.entry.DetailCreateActivity.startEdit(requireContext(), detail.id)
            },
            onItemLongClick = ::showItemMenu
        )
        val empty = if (isSpeeding()) R.string.pre_speeding_empty else R.string.pre_income_empty
        val label = if (isSpeeding()) R.string.pre_speeding_confirm else R.string.pre_income_confirm
        val icon = if (isSpeeding()) R.drawable.ot_expense else R.drawable.ot_income
        adapter.attach(binding, empty, BatchAction(getString(label), icon, run = ::openConfirm))
        (activity as? PreActivity)?.filterLive?.observe(viewLifecycleOwner) { reload() }
    }

    override fun onResume() {
        super.onResume()
        if (::adapter.isInitialized) reload()
    }

    private fun isSpeeding(): Boolean = detailType == DetailEntity.TYPE_SPEEDING

    // ---------------- 数据 ----------------

    private fun reload() {
        viewLifecycleOwner.lifecycleScope.launch {
            if (bookId <= 0L) bookId = repository.resolveBookId()
            val raw = repository.preList(bookId, detailType)
            val list = (activity as? PreActivity)?.filterLive?.value?.filter(raw) ?: raw
            adapter.submit(
                repository.groupPre(list),
                repository.accountNames(),
                repository.subIcons()
            )
        }
    }

    // ---------------- 操作 ----------------

    private fun openConfirm() {
        val ids = adapter.selectedIds().toLongArray()
        if (ids.isEmpty()) return
        PreConfirmActivity.start(requireContext(), ids, isSpeeding(), relink)
    }

    /**
     * 长按明细：复用明细页的通用长按菜单（原版 detail/PreFragment.java:31-34 →
     * account/vm/b.java:532-568 u(..., z4=true, ...)）。原版的「编辑」由整行点击完成，
     * 该菜单里同样没有这一项。
     */
    private fun showItemMenu(detail: DetailEntity) {
        DetailActions.show(
            requireActivity() as AppCompatActivity,
            detail,
            onBatch = { openBatch(detail) }
        ) { reload() }
    }

    /** 批量操作（原版 detail/g0.java:84-92）：条件锁本账本 + 应收应付 + 当前类型。 */
    private fun openBatch(detail: DetailEntity) {
        SearchActivity.startForBatch(
            requireContext(),
            DetailFilter(
                preFlags = intArrayOf(PRE_FLAG_PRE),
                bookIds = longArrayOf(bookId),
                detailTypes = intArrayOf(detailType)
            ),
            detail.id
        )
    }

    companion object {
        private const val ARG_BOOK_ID = "book_id"
        private const val ARG_DETAIL_TYPE = "detail_type"

        /** 原版 DetailFilterModel.f1773t = {2}：只看应收应付明细。 */
        private const val PRE_FLAG_PRE = 2

        fun newInstance(bookId: Long, detailType: Int, relink: BxRelinkParams? = null): PreListFragment = PreListFragment().apply {
            arguments = Bundle().apply {
                putLong(ARG_BOOK_ID, bookId)
                putInt(ARG_DETAIL_TYPE, detailType)
                BxRelinkParams.put(this, relink)
            }
        }
    }
}
