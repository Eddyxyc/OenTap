package com.oentap.ledger.auto

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.unit.dp
import com.oentap.ledger.ui.LedgerSegments
import com.oentap.ledger.ui.ledgerContent
import com.oentap.ledger.ui.chooseOne
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.auto.AutoAccessibilityService
import com.oentap.ledger.R
import com.oentap.ledger.auto.data.AutoSettings
import com.oentap.ledger.core.base.XxSettingActivity
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.databinding.SettingAutoNotifyActivityBinding
import com.oentap.ledger.extra.HelpActivity
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 常驻通知设置（原版 com.cxincx.xxjz.setting.AutoNotifySettingActivity，
 * 布局 setting_auto_notify_activity.xml）。
 *
 * 「数据一/数据二」与原版一致：先选 R.array.auto_notify_type2 的 4 项
 * （显示统计数据 / 显示账户余额 / 今日支付推荐 / 不显示），
 * 选「显示统计数据」再进 24 项统计项（ConfigEntity.TYPE 顺序，见 [AutoNotifyData]）。
 * 右上角 info 菜单进帮助页 auto/23.html。
 */
class AutoNotifySettingActivity : XxSettingActivity() {

    private lateinit var binding: SettingAutoNotifyActivityBinding
    private val settings by lazy { AutoSettings.get(this) }

    override fun initContentView() {
        binding = SettingAutoNotifyActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        pageTitle = getString(R.string.auto_notify_label2)
        helpAction = { HelpActivity.start(this, "file:///android_asset/support/auto/23.html") }

        binding.layoutSetting.setOnClickListener { AutoStarter.openAppNotificationSettings(this) }
        setupStyle()
        setupSwitches()
        setupActions()

        binding.layoutNotify.setOnClickListener {
            pickData { value ->
                settings.notifyData1 = value
                refreshDataTexts()
                refreshNotification()
            }
        }
        binding.layoutNotify2.setOnClickListener {
            pickData { value ->
                settings.notifyData2 = value
                refreshDataTexts()
                refreshNotification()
            }
        }
        binding.layoutBook.setOnClickListener { pickBook() }

        refreshDataTexts()
        refreshBook()
        applyStyleVisibility()
    }

    // ---- 样式 ----

    private fun setupStyle() {
        binding.rgStyle.ledgerContent {
            var selected by remember {
                mutableIntStateOf(if (settings.notifyStyle == AutoSettings.NOTIFY_STYLE_CLASSIC) 1 else 0)
            }
            LedgerSegments(listOf("使用原生样式", "使用经典样式"), selected) { index ->
                selected = index
                settings.notifyStyle = if (index == 1) AutoSettings.NOTIFY_STYLE_CLASSIC else AutoSettings.NOTIFY_STYLE_SYSTEM
                applyStyleVisibility()
                refreshNotification()
            }
        }
    }

    private fun applyStyleVisibility() {
        val system = settings.notifyStyle == AutoSettings.NOTIFY_STYLE_SYSTEM
        binding.layoutSwitchContent.visibility = if (system) View.VISIBLE else View.GONE
        binding.layoutSwitchLogo.visibility = if (system) View.GONE else View.VISIBLE
        binding.layoutAction.visibility = if (system) View.GONE else View.VISIBLE
        binding.tvTip.visibility = if (system) View.VISIBLE else View.GONE
    }

    // ---- 开关 ----

    private fun setupSwitches() {
        binding.layoutSwitchCreate.setChecked(!settings.notifyHideCreate)
        binding.layoutSwitchCreate.setOnCheckedChangeListener { _, checked ->
            settings.notifyHideCreate = !checked
            refreshNotification()
        }
        binding.layoutSwitchTemplate.setChecked(!settings.notifyHideTemplate)
        binding.layoutSwitchTemplate.setOnCheckedChangeListener { _, checked ->
            settings.notifyHideTemplate = !checked
            refreshNotification()
        }
        binding.layoutSwitchLogo.setChecked(!settings.notifyHideLogo)
        binding.layoutSwitchLogo.setOnCheckedChangeListener { _, checked ->
            settings.notifyHideLogo = !checked
            refreshNotification()
        }
        binding.layoutSwitchContent.setChecked(settings.notifyOnlyTitle)
        binding.layoutSwitchContent.setOnCheckedChangeListener { _, checked ->
            settings.notifyOnlyTitle = checked
            refreshNotification()
        }
    }

    private fun setupActions() {
        // 保留旧 RadioGroup 和 ID 供布局兼容，显示统一的 Miuix 圆角选项。
        binding.rgAction.visibility = View.GONE
        binding.actionOptions.ledgerContent {
            var selected by remember { mutableIntStateOf(settings.notifyAction.coerceIn(0, 2)) }
            NotifyActionChoices(selected) { value ->
                selected = value
                settings.notifyAction = value
                refreshNotification()
            }
        }
    }

    // ---- 通知数据 ----

    /** 原版 showNotifyTypeDialog：直接列出 R.array.auto_notify_type2 的 4 个选项（无标题）。 */
    private fun pickData(onPick: (Int) -> Unit) {
        chooseOne("通知内容", resources.getStringArray(R.array.auto_notify_type2).toList(), -1) { which ->
            when (which) {
                0 -> pickStatistic(onPick)
                1 -> pickAccount(onPick)
                2 -> onPick(AutoSettings.DATA_ACCOUNT)
                else -> onPick(AutoSettings.DATA_NONE)
            }
        }
    }

    /** 原版 d.o(activity, ConfigEntity.k(), true, ...)：24 项统计口径（无标题 + 取消）。 */
    private fun pickStatistic(onPick: (Int) -> Unit) {
        chooseOne("统计数据", AutoNotifyData.statNames().toList(), -1) { which -> onPick(which) }
    }

    /** 「显示账户余额」：选账户，值 = -(账户 id + 100)（原版 main/home/f.java case 2）。 */
    private fun pickAccount(onPick: (Int) -> Unit) {
        lifecycleScope.launch {
            val accounts = AppDatabase.get(this@AutoNotifySettingActivity).accountDao().all()
                .filter { !it.isDelete }
            if (accounts.isEmpty()) {
                AutoStarter.toast(this@AutoNotifySettingActivity, "暂无账户")
                return@launch
            }
            val names = accounts.map { it.name as CharSequence }.toTypedArray()
            chooseOne("选择账户", names.toList(), -1) { which ->
                onPick(-((accounts[which].id + 100L).toInt()))
            }
        }
    }

    private fun refreshDataTexts() {
        lifecycleScope.launch {
            binding.layoutNotify.setText(
                AutoNotifyData.name(this@AutoNotifySettingActivity, settings.notifyData1)
            )
            binding.layoutNotify2.setText(
                AutoNotifyData.name(this@AutoNotifySettingActivity, settings.notifyData2)
            )
        }
    }

    private fun pickBook() {
        lifecycleScope.launch {
            val books = AppDatabase.get(this@AutoNotifySettingActivity).accountBookDao().all()
            val labels = ArrayList<String>()
            labels.add(getString(R.string.auto_book_default_cur))
            books.forEach { labels.add(it.name) }
            val checked = if (settings.notifyBookId > 0L) {
                books.indexOfFirst { it.id == settings.notifyBookId } + 1
            } else {
                0
            }
            chooseOne(getString(R.string.auto_notify_book), labels, checked.coerceAtLeast(0)) { which ->
                settings.notifyBookId = if (which == 0) -1L else books[which - 1].id
                refreshBook()
                refreshNotification()
            }
        }
    }

    private fun refreshBook() {
        lifecycleScope.launch {
            val text = if (settings.notifyBookId > 0L) {
                AppDatabase.get(this@AutoNotifySettingActivity).accountBookDao().find(settings.notifyBookId)?.name
                    ?: getString(R.string.auto_book_default_cur)
            } else {
                getString(R.string.auto_book_default_cur)
            }
            binding.layoutBook.setText(text)
        }
    }

    private fun refreshNotification() {
        AutoNotifyManager.update(this, AutoAccessibilityService.paused)
    }

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, AutoNotifySettingActivity::class.java)
            if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}

@androidx.compose.runtime.Composable
private fun NotifyActionChoices(selected: Int, onSelect: (Int) -> Unit) {
    val colors = MiuixTheme.colorScheme
    val labels = listOf(
        stringResource(R.string.auto_notify_action1),
        stringResource(R.string.auto_notify_action2),
        stringResource(R.string.auto_notify_action3)
    )
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        labels.forEachIndexed { index, label ->
            val checked = index == selected
            val shape = RoundedCornerShape(15.dp)
            Row(
                Modifier.fillMaxWidth().clip(shape)
                    .background(if (checked) colors.primary.copy(alpha = .14f) else colors.surfaceContainer)
                    .selectable(checked, role = Role.RadioButton, onClick = { onSelect(index) })
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(label, Modifier.weight(1f), color = colors.onSurface)
                if (checked) {
                    Icon(
                        painterResource(R.drawable.ot_check),
                        "已选择",
                        Modifier.clip(CircleShape).background(colors.primary).padding(4.dp),
                        tint = colors.onPrimary
                    )
                }
            }
        }
    }
}
