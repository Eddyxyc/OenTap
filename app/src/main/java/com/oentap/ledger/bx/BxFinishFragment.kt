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
import kotlinx.coroutines.launch

/**
 * 已报销列表（原版 com.cxincx.xxjz.setting.bx.BxFinishFragment）。
 *
 * - 点击明细进入「记一笔」编辑（原版 setting/bx/f.java:39-59 → DetailCreateStarter.startToEdit）
 * - 长按明细打开批量操作与明细菜单
 */
class BxFinishFragment : XxFragment<SettlementListFragmentBinding>() {

    private lateinit var adapter: BxListAdapter
    private lateinit var repository: BxRepository
    private var bookId: Long = 0L

    override fun inflateBinding(inflater: LayoutInflater, container: ViewGroup?): SettlementListFragmentBinding =
        SettlementListFragmentBinding.inflate(inflater, container, false)

    override fun initView(savedInstanceState: Bundle?) {
        bookId = arguments?.getLong(ARG_BOOK_ID) ?: 0L
        repository = BxRepository(requireContext())
        adapter = BxListAdapter(
            selectable = false,
            amountOf = { detail -> BxFormat.bxFinished(detail) },
            // 原版 setting/bx/f.java:39-59：整行点击 = 进「记一笔」编辑
            onItemClick = { detail ->
                com.oentap.ledger.main.entry.DetailCreateActivity.startEdit(requireContext(), detail.id)
            },
            onItemLongClick = ::showItemMenu
        )
        adapter.attach(binding, R.string.bx_finish_empty)
        (activity as? BxActivity)?.filterLive?.observe(viewLifecycleOwner) { reload() }
    }

    override fun onResume() {
        super.onResume()
        if (::adapter.isInitialized) reload()
    }

    private fun reload() {
        viewLifecycleOwner.lifecycleScope.launch {
            if (bookId <= 0L) bookId = repository.resolveBookId()
            val raw = repository.bxList(bookId, DetailEntity.BX_FINISH)
            val list = (activity as? BxActivity)?.filterLive?.value?.filter(raw) ?: raw
            val groups = repository.groupBx(list, DetailEntity.BX_FINISH)
            adapter.submit(groups, repository.accountNames(), repository.subIcons())
        }
    }

    /**
     * 长按明细：复用明细页的通用长按菜单（原版 setting/bx/BxFinishFragment.java:30-33 →
     * account/vm/b.java:532-568 u(..., z4=true, ...)）。原版该菜单没有「改为待报销」，
     * 撤销报销由「记一笔」编辑页的报销 chip 二次确认完成（detail/v.java:123-141 case5）。
     */
    private fun showItemMenu(detail: DetailEntity) {
        DetailActions.show(
            requireActivity() as AppCompatActivity,
            detail,
            onBatch = { openBatch(detail) }
        ) { reload() }
    }

    /** 批量操作（原版 o0/a.java:319-327）：条件锁本账本 + 已报销。 */
    private fun openBatch(detail: DetailEntity) {
        SearchActivity.startForBatch(
            requireContext(),
            DetailFilter(
                bx = intArrayOf(DetailEntity.BX_FINISH),
                bookIds = longArrayOf(bookId),
                detailTypes = intArrayOf(DetailEntity.TYPE_SPEEDING)
            ),
            detail.id
        )
    }

    companion object {
        private const val ARG_BOOK_ID = "book_id"

        fun newInstance(bookId: Long): BxFinishFragment = BxFinishFragment().apply {
            arguments = Bundle().apply { putLong(ARG_BOOK_ID, bookId) }
        }
    }
}
