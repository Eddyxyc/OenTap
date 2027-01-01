package com.oentap.ledger.setting

import android.os.Bundle
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.base.XxSettingActivity
import com.oentap.ledger.databinding.SettingLinkActivityBinding

/**
 * 关联设置。
 *
 * 原版只有一个开关：优先查看关联明细（x9.d.g0 / AppConfig click_detail_to_link）。
 */
class LinkSettingActivity : XxSettingActivity() {

    private lateinit var binding: SettingLinkActivityBinding
    private val settings by lazy { Settings.get(this) }

    override fun initContentView() {
        binding = SettingLinkActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        pageTitle = getString(R.string.setting_link)

        binding.layoutLink.setCheckedWithoutAnim(settings.linkPriority)
        binding.layoutLink.setOnCheckedChangeListener { _, checked ->
            settings.linkPriority = checked
        }
    }
}
