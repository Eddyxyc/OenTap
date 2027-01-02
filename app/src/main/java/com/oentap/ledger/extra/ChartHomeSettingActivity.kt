package com.oentap.ledger.extra

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.base.XxSettingActivity
import com.oentap.ledger.core.util.ListSpacing
import com.oentap.ledger.core.util.UiUtils
import com.oentap.ledger.databinding.HomeOrderItemBinding
import com.oentap.ledger.databinding.SettingChartActivityBinding

/** 报表卡片的显示选项和拖动排序。 */
class ChartHomeSettingActivity : XxSettingActivity() {
    private lateinit var binding: SettingChartActivityBinding
    private val prefs by lazy { ExtraPrefs(this) }
    private val settings by lazy { Settings.get(this) }

    override fun initContentView() {
        binding = SettingChartActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        pageTitle = getString(R.string.setting_chart_home)
        binding.layoutSummary.setChecked(settings.chartSummary)
        binding.layoutSummary.setOnCheckedChangeListener { _, value -> settings.chartSummary = value }
        binding.layoutTag.setChecked(settings.chartTagEmpty)
        binding.layoutTag.setOnCheckedChangeListener { _, value -> applyTagSwitch(value) }
        binding.layoutShop.setChecked(settings.chartShopEmpty)
        binding.layoutShop.setOnCheckedChangeListener { _, value -> applyShopSwitch(value) }

        val order = OrderAdapter()
        binding.rvList.layoutManager = LinearLayoutManager(this)
        binding.rvList.isNestedScrollingEnabled = false
        binding.rvList.addItemDecoration(ListSpacing(UiUtils.dp(this, 8f)))
        binding.rvList.adapter = order
        ExtraDrag.attach(binding.rvList, onMove = order::move)
    }

    private fun applyTagSwitch(checked: Boolean) {
        settings.chartTagEmpty = checked
        settings.setFlag(FLAG_HIDE_TAG_NONE, !checked)
    }

    private fun applyShopSwitch(checked: Boolean) {
        settings.chartShopEmpty = checked
        settings.setFlag(FLAG_HIDE_SHOP_NONE, !checked)
    }

    private inner class OrderAdapter : RecyclerView.Adapter<OrderAdapter.Holder>() {

        /** 0=支出 1=收入 2=结余 3=小结（对应 ChartFragment 四张卡片）。 */
        private val titles = intArrayOf(R.string.speeding, R.string.income, R.string.balance, R.string.chart_summary)
        private val items: MutableList<Int> = prefs.chartCardOrder().toMutableList()

        inner class Holder(val binding: HomeOrderItemBinding) :
            RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(HomeOrderItemBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.binding.tvName.setText(titles[items[position]])
        }

        fun move(from: Int, to: Int) {
            if (from == to) return
            if (from !in items.indices || to !in items.indices) return
            val item = items.removeAt(from)
            items.add(to, item)
            prefs.setChartCardOrder(items)
        }
    }

    companion object {
        private const val FLAG_HIDE_TAG_NONE = "hide_tag_none"
        private const val FLAG_HIDE_SHOP_NONE = "hide_shop_none"

        fun start(context: Context) {
            val intent = Intent(context, ChartHomeSettingActivity::class.java)
            if (context !is android.app.Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
