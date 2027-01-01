package com.oentap.ledger.setting

import android.content.Intent
import android.os.Bundle
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.base.XxSettingActivity
import com.oentap.ledger.databinding.ChartSettingActivityBinding
import com.oentap.ledger.extra.ChartHomeSettingActivity
import com.oentap.ledger.ui.chooseOne

/**
 * 报表与统计。
 *
 * 原版 initView：自定义报表首页入口 + 每月起始日 / 每周起始日两个条目列表；
 * 报表首页改动后返回当前页会刷新两项文案（原版 EventBus，这里 onResume 同步）。
 */
class ChartSettingActivity : XxSettingActivity() {

    private lateinit var binding: ChartSettingActivityBinding
    private val settings by lazy { Settings.get(this) }

    override fun initContentView() {
        binding = ChartSettingActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        // 原版设置页不动 chart_click_tip（grep setting/ChartSettingActivity.java 无命中）：
        // 气泡只由「首次点击支出报表卡片」关闭，见 chart/ChartFragment.dismissChartTip()
        pageTitle = getString(R.string.setting_chart)

        // 原版 layoutChart -> ChartHomeSettingActivity
        binding.layoutChart.setOnClickListener {
            startActivity(Intent(this, ChartHomeSettingActivity::class.java))
        }

        binding.tvMonthStart.setOnClickListener {
            val days = (1..28).map { getString(R.string.setting_month_start_day, it) }
            SettingNav.numberGrid(this, binding.tvMonthStart.title, days, settings.monthStartDay - 1) { which ->
                settings.monthStartDay = which + 1
                updateMonthStart()
            }
        }

        binding.tvWeekStart.setOnClickListener {
            val weekNames = resources.getStringArray(R.array.week_arr).toList()
            val current = SettingOptions.weekStartIndex(settings.weekStartDay)
            chooseOne(binding.tvWeekStart.title, weekNames, current) { which ->
                settings.weekStartDay = SettingOptions.weekStartDayFromIndex(which)
                binding.tvWeekStart.setText(weekNames[which])
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) {
            updateMonthStart()
            val weekNames = resources.getStringArray(R.array.week_arr)
            binding.tvWeekStart.setText(weekNames[SettingOptions.weekStartIndex(settings.weekStartDay)])
        }
    }

    private fun updateMonthStart() {
        binding.tvMonthStart.setText(
            getString(R.string.setting_month_start_day, settings.monthStartDay)
        )
    }
}
