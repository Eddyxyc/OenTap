package com.oentap.ledger.auto

import com.oentap.ledger.ui.showLedgerMessage
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import com.oentap.ledger.R
import com.oentap.ledger.widget.CommonLinearLayoutManager
import com.oentap.ledger.auto.data.AutoSourceMeta
import com.oentap.ledger.core.base.GlassViewActivity
import com.oentap.ledger.core.util.DateUtils
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.AutoDraftEntity
import com.oentap.ledger.databinding.AutoDraftActivityBinding
import com.oentap.ledger.databinding.AutoDraftItemBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 草稿箱（原版 setting/auto/AutoDraftActivity，布局 auto_draft_activity.xml + auto_draft_item.xml）。
 *
 * 点草稿确认入账，长按删除。手选分类显示在摘要里。
 */
class AutoDraftActivity : GlassViewActivity() {

    private lateinit var binding: AutoDraftActivityBinding
    private lateinit var adapter: DraftAdapter
    private val confirming = mutableSetOf<Long>()

    override fun initContentView() {
        binding = AutoDraftActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        pageTitle = getString(R.string.auto_draft)
        topActions = { PageAction(R.drawable.ot_trash, "清空草稿", ::clearAll) }
        adapter = DraftAdapter(
            onClick = { row -> confirmDraft(row.entity) },
            onLongClick = { row -> deleteDraft(row.entity) }
        )
        binding.rvList.layoutManager = CommonLinearLayoutManager(this)
        binding.rvList.adapter = adapter
        binding.rvList.setEmptyView(binding.emptyView)
        binding.rvList.itemAnimator = null
        binding.btnReadAll.setOnClickListener { markAllRead() }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AppDatabase.get(this@AutoDraftActivity).invalidationTracker.createFlow("auto_draft").collectLatest { load() }
            }
        }
    }

    private suspend fun load() {
        val drafts = AppDatabase.get(this).autoDao().drafts()
        val rows = withContext(Dispatchers.Default) {
            drafts.map { draft ->
                val model = AutoPipeline.decodeDraft(draft)
                val selected = model?.data?.selection
                val shop = model?.data?.shop ?: model?.data?.entity?.remark
                val amount = model?.let { com.oentap.ledger.core.util.AmountUtils.plain(it.amount) }
                val summary = listOfNotNull(amount, selected?.itemTypeName ?: selected?.typeName, shop)
                    .filter { it.isNotBlank() }.distinct().joinToString(" · ")
                val appName = AutoSourceMeta.appName(this@AutoDraftActivity, draft.packageName)
                    .ifEmpty { draft.packageName ?: "" }
                DraftRow(
                    entity = draft,
                    appName = appName.ifEmpty { "自动记账" },
                    iconRes = AutoSourceMeta.appIcon(draft.packageName),
                    title = DateUtils.relativeDay(draft.time) + " " + DateUtils.timeOfDay(draft.time) +
                        if (summary.isEmpty()) "" else "  $summary",
                    read = draft.read
                )
            }
        }
        confirming.retainAll(drafts.map { it.id }.toSet())
        adapter.submit(rows)
        binding.layoutTop.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        binding.tvNum.text = rows.count { !it.read }.toString()
        binding.btnReadAll.visibility = if (rows.any { !it.read }) View.VISIBLE else View.GONE
    }

    private fun confirmDraft(draft: AutoDraftEntity) {
        if (!confirming.add(draft.id)) return
        lifecycleScope.launch {
            val ok = try {
                AutoPipeline.openDraft(this@AutoDraftActivity, draft)
            } catch (e: Exception) {
                false
            }
            confirming.remove(draft.id)
            if (!ok) AutoStarter.toast(this@AutoDraftActivity, "草稿无法读取，请刷新后重试")
        }
    }

    private fun deleteDraft(draft: AutoDraftEntity) {
        showLedgerMessage(getText(R.string.action_delete), getText(R.string.auto_draft_delete)) {
            lifecycleScope.launch {
                AppDatabase.get(this@AutoDraftActivity).autoDao().deleteDraft(draft.id)
            }
        }
    }

    private fun markAllRead() {
        lifecycleScope.launch {
            AppDatabase.get(this@AutoDraftActivity).autoDao().markAllDraftsRead()
        }
    }

    private fun clearAll() {
        if (adapter.itemCount == 0) {
            AutoStarter.toast(this, getString(R.string.auto_draft_list_empty))
            return
        }
        showLedgerMessage(getText(R.string.sms_delete_all), getText(R.string.auto_draft_delete_all_msg)) {
            lifecycleScope.launch {
                AppDatabase.get(this@AutoDraftActivity).autoDao().clearDrafts()
            }
        }
    }

    private data class DraftRow(
        val entity: AutoDraftEntity,
        val appName: String,
        val iconRes: Int,
        val title: String,
        val read: Boolean
    )

    private class DraftAdapter(
        private val onClick: (DraftRow) -> Unit,
        private val onLongClick: (DraftRow) -> Unit
    ) : RecyclerView.Adapter<DraftAdapter.Holder>() {

        private val items = mutableListOf<DraftRow>()

        fun submit(rows: List<DraftRow>) {
            items.clear()
            items.addAll(rows)
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(AutoDraftItemBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val row = items[position]
            holder.bind(row, onClick, onLongClick)
        }

        class Holder(private val binding: AutoDraftItemBinding) : RecyclerView.ViewHolder(binding.root) {
            fun bind(
                row: DraftRow,
                onClick: (DraftRow) -> Unit,
                onLongClick: (DraftRow) -> Unit
            ) {
                binding.root.alpha = if (row.read) 0.5f else 1.0f
                binding.tvMask.visibility = if (row.read) View.GONE else View.VISIBLE
                binding.tvName.text = row.appName
                binding.imgLogo.setImageResource(row.iconRes)
                binding.tvTime.text = row.title
                binding.root.setOnClickListener { onClick(row) }
                binding.root.setOnLongClickListener {
                    onLongClick(row)
                    true
                }
            }
        }
    }

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, AutoDraftActivity::class.java)
            if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
