package com.oentap.ledger.setting

import android.os.Bundle
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.base.XxSettingActivity
import com.oentap.ledger.databinding.SettingFeatureActivityBinding
import com.oentap.ledger.widget.CommonSettingSwitch

/**
 * 功能开关。
 *
 * 原版 initView 的 8 个开关与判定：
 * 角色 / 商家 / 标签 / 币种 / 优惠 —— 勾选 = 功能开启（对应 hide_x 取反）；
 * 预算 —— !hide_budget；多账本 —— !hide_book；收入大类 —— 直接取开关值。
 * 原版这几个开关带 VIP 校验（o1.a.w），免费版没有会员体系，这里直接生效。
 */
class FeatureSettingActivity : XxSettingActivity() {

    private lateinit var binding: SettingFeatureActivityBinding
    private val settings by lazy { Settings.get(this) }

    override fun initContentView() {
        binding = SettingFeatureActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        pageTitle = getString(R.string.setting_feature)

        bind(binding.switchMember, settings.showMember) { settings.showMember = it }
        bind(binding.switchShop, settings.showShop) { settings.showShop = it }
        bind(binding.switchTag, settings.showTag) { settings.showTag = it }
        bind(binding.switchBudget, settings.showBudget) { settings.showBudget = it }
        // 多账本：勾选 = 显示账本切换（原版 !x9.d.I）。showBook 在搜索筛选里按「隐藏」语义使用，同步写入
        bind(binding.switchBook, !settings.hideBookBar) { checked ->
            settings.hideBookBar = !checked
            settings.showBook = !checked
        }
        bind(binding.switchCurrency, settings.showCurrency) { settings.showCurrency = it }
        bind(binding.switchPreferential, settings.showPreferential) { settings.showPreferential = it }
        bind(binding.switchIncomeBig, settings.showIncomeBig) { settings.showIncomeBig = it }
    }

    private fun bind(
        view: CommonSettingSwitch,
        checked: Boolean,
        onChange: (Boolean) -> Unit
    ) {
        view.setCheckedWithoutAnim(checked)
        view.setOnCheckedChangeListener { _, value -> onChange(value) }
    }
}
