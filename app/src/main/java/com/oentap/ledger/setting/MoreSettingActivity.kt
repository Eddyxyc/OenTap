package com.oentap.ledger.setting

import android.content.Intent
import android.os.Bundle
import androidx.core.content.pm.ShortcutManagerCompat
import com.oentap.ledger.R
import com.oentap.ledger.appwidget.AppWidgetDataSettingActivity
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.base.XxSettingActivity
import com.oentap.ledger.core.util.applyRecentsSetting
import com.oentap.ledger.databinding.SettingMoreActivityBinding
import com.oentap.ledger.extra.HelpActivity

/**
 * 扩展功能。
 *
 * 原版 initView：桌面小组件设置入口 / 创建「记一笔」快捷方式 / 隐藏后台开关 /
 * URL Scheme 开关 + 接口文档（asset support/scheme.html）。
 */
class MoreSettingActivity : XxSettingActivity() {

    private lateinit var binding: SettingMoreActivityBinding
    private val settings by lazy { Settings.get(this) }

    override fun initContentView() {
        binding = SettingMoreActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        pageTitle = getString(R.string.setting_app_more)

        // 原版 tvAppWidget -> AppWidgetDataSettingActivity
        binding.tvAppWidget.setOnClickListener {
            startActivity(Intent(this, AppWidgetDataSettingActivity::class.java))
        }

        binding.ckbScheme.setCheckedWithoutAnim(settings.enableScheme)
        binding.ckbScheme.setOnCheckedChangeListener { _, checked ->
            settings.enableScheme = checked
        }

        // 原版 tvSchemeDoc -> HelpActivity.start(asset support/scheme.html)
        binding.tvSchemeDoc.setOnClickListener {
            HelpActivity.start(this, SCHEME_DOC_URL)
        }

        binding.tvShortcut.setOnClickListener { requestPinShortcut() }

        binding.switchRemoveRecent.setCheckedWithoutAnim(settings.removeRecent)
        binding.switchRemoveRecent.setOnCheckedChangeListener { _, checked ->
            settings.removeRecent = checked
            applyRecentsSetting()
        }
    }

    /** 创建「记一笔」桌面快捷方式（原版 c1 case 2）。 */
    private fun requestPinShortcut() {
        val supported = try {
            ShortcutManagerCompat.isRequestPinShortcutSupported(this)
        } catch (e: Exception) {
            false
        }
        if (!supported) {
            SettingNav.toast(this, getString(R.string.setting_shortcut_failure))
            return
        }
        var ok = false
        try {
            val shortcut = com.oentap.ledger.core.AppShortcuts.pinnedDetailCreate(this)
            ok = ShortcutManagerCompat.requestPinShortcut(this, shortcut, null)
        } catch (e: Exception) {
            ok = false
        }
        if (ok) {
            SettingNav.message(this, getString(R.string.tip), getString(R.string.setting_shortcut_success))
        } else {
            SettingNav.toast(this, getString(R.string.setting_shortcut_failure))
        }
    }

    companion object {
        /** 原版 SettingMoreActivity 的接口文档地址。 */
        private const val SCHEME_DOC_URL = "file:///android_asset/support/scheme.html"
    }
}
