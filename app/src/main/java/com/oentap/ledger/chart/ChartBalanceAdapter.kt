package com.oentap.ledger.chart

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.oentap.ledger.R
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.databinding.ChartListBalanceDayItemBinding
import com.oentap.ledger.detail.DetailFormat

/**
 * 收支差视图的一行（原版 i3.a：标题 + 支出 + 收入 + 结余）。
 *
 * 日/月/年三种粒度共用这张行布局 [com.oentap.ledger.R.layout.chart_list_balance_day_item]，
 * 与原版 ChartListAdapter.TYPE_BALANCE 一致。
 *
 * @param title 行标题（月收支差「2026-11」、日收支差「11-05」、年收支差「2026」）
 * @param start 该桶的起始时间（含），点击行按这个范围下钻明细
 * @param end 该桶的结束时间（不含）
 */
data class ChartBalanceRow(
    val title: String,
    val income: Double,
    val speeding: Double,
    val start: Long,
    val end: Long
) {
    /** 原版 i3.a 的 f6820k：结余 = 收入 - 支出。 */
    val balance: Double get() = income - speeding
}

/**
 * 收支差列表适配器（原版 ChartListAdapter 的 TYPE_BALANCE 分支）。
 *
 * 行布局为两行卡片：第一行日期 + 结余大数字，第二行收入 / 支出；
 * 收入/支出金额颜色跟随设置里的「红涨绿跌」偏好（DetailFormat.amountColor），结余用报表结余蓝。
 */
class ChartBalanceAdapter(
    private val format: (Double) -> String,
    private val onItemClick: (ChartBalanceRow) -> Unit
) : RecyclerView.Adapter<ChartBalanceAdapter.Holder>() {

    private val items = ArrayList<ChartBalanceRow>()

    fun submit(rows: List<ChartBalanceRow>) {
        items.clear()
        items.addAll(rows)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(
            ChartListBalanceDayItemBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
        )

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = items[position]
        val context = holder.itemView.context
        holder.binding.tvDate.text = row.title
        holder.binding.tvIncome.text = format(row.income)
        holder.binding.tvSpeeding.text = format(row.speeding)
        holder.binding.tvBalance.text = format(row.balance)
        // 收入用收入色、支出用支出色；结余与报表首页的结余趋势保持同一个蓝色。
        holder.binding.tvIncome.setTextColor(
            DetailFormat.amountColor(context, DetailEntity.TYPE_INCOME, 0, false)
        )
        holder.binding.tvSpeeding.setTextColor(
            DetailFormat.amountColor(context, DetailEntity.TYPE_SPEEDING, 0, false)
        )
        holder.binding.tvBalance.setTextColor(ContextCompat.getColor(context, R.color.line_chart_blue))
        holder.itemView.setOnClickListener { onItemClick(row) }
    }

    class Holder(val binding: ChartListBalanceDayItemBinding) :
        RecyclerView.ViewHolder(binding.root)
}
