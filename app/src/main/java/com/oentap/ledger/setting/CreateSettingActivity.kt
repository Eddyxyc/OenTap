package com.oentap.ledger.setting

import android.content.Intent
import android.os.Bundle
import android.view.View
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.base.XxSettingActivity
import com.oentap.ledger.databinding.SettingBillActivityBinding

/**
 * 记账设置。
 *
 * 原版 initView：长按记账按钮 / 记账按钮位置 两个条目列表，记账 / 报销 / 关联 / 币种 四个入口，
 * 语音备注开关；币种管理在「多币种」关闭时整行隐藏。
 */
class CreateSettingActivity : XxSettingActivity() {

    private lateinit var binding: SettingBillActivityBinding
    private val settings by lazy { Settings.get(this) }

    override fun initContentView() {
        binding = SettingBillActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        pageTitle = getString(R.string.setting_create_title)

        // 已有配置以 -1 表示未设置，0 和 1 分别为语音、模板。
        val actions = resources.getStringArray(R.array.setting_long_click)
        val action = settings.longClickAction.takeIf { it in actions.indices } ?: -1
        binding.layoutLongClick.bindChoice(listOf(getString(R.string.no_set)) + actions, action + 1) { which ->
            settings.longClickAction = which - 1
        }

        val fabNames = resources.getStringArray(R.array.fab_position).toList()
        binding.layoutFabPosition.bindChoice(fabNames, settings.fabPosition) { which ->
            settings.fabPosition = which
        }

        binding.tvDetailCreate.setOnClickListener {
            startActivity(Intent(this, DetailSettingActivity::class.java))
        }
        binding.layoutBx.setOnClickListener {
            startActivity(Intent(this, BxSettingActivity::class.java))
        }
        binding.layoutLink.setOnClickListener {
            startActivity(Intent(this, LinkSettingActivity::class.java))
        }
        binding.tvCurrency.setOnClickListener {
            SettingNav.open(this, "com.oentap.ledger.misc.CurrencyManageActivity")
        }
        // 原版：tvCurrency.setVisibility(x9.d.O ? 8 : 0)
        binding.tvCurrency.visibility = if (settings.showCurrency) View.VISIBLE else View.GONE

        binding.layoutRemark.setCheckedWithoutAnim(settings.voiceRemark)
        binding.layoutRemark.setOnCheckedChangeListener { _, checked ->
            settings.voiceRemark = checked
        }
    }
}
