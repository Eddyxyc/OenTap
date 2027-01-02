package com.oentap.ledger.setting

import android.content.Intent
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.colorResource
import com.oentap.ledger.R
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.oentap.ledger.ui.MenuGlyph
import androidx.compose.ui.unit.dp
import com.oentap.ledger.BuildConfig
import com.oentap.ledger.core.Settings
import com.oentap.ledger.extra.ChartHomeSettingActivity
import com.oentap.ledger.transfer.TransferEntry
import com.oentap.ledger.ui.GlassPage
import com.oentap.ledger.ui.showLedgerPicker
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.preference.ArrowPreference

class SettingActivity : GlassPage() {
    private val settings by lazy { Settings.get(this) }
    private var mode by mutableIntStateOf(Settings.THEME_FOLLOW_SYSTEM)

    override fun onResume() {
        super.onResume()
        mode = settings.themeMode.coerceIn(Settings.THEME_FOLLOW_SYSTEM, Settings.THEME_DARK)
    }

    private fun open(activity: Class<*>) = startActivity(Intent(this, activity))

    /** 搜索命中的设置项直接落到对应页面（报表卡片/小结在「自定义报表首页」里，导出直接停在导出 Tab）。 */
    private fun openDestination(destination: SettingsDestination) {
        when (destination) {
            SettingsDestination.THEME -> open(ThemeSettingActivity::class.java)
            SettingsDestination.HOME -> open(HomeSettingActivity::class.java)
            SettingsDestination.BOOK -> open(BookSettingActivity::class.java)
            SettingsDestination.CREATE -> open(CreateSettingActivity::class.java)
            SettingsDestination.CHART -> open(ChartSettingActivity::class.java)
            SettingsDestination.CHART_HOME -> open(ChartHomeSettingActivity::class.java)
            SettingsDestination.NOTIFY -> open(NotifySettingActivity::class.java)
            SettingsDestination.IMPORT_EXPORT -> TransferEntry.openImportExport(this)
            SettingsDestination.EXPORT -> TransferEntry.openExport(this)
            SettingsDestination.BACKUP -> TransferEntry.openBackup(this)
            SettingsDestination.LOCK -> open(PrivacySettingActivity::class.java)
            SettingsDestination.MORE -> open(MoreSettingActivity::class.java)
            SettingsDestination.ABOUT -> open(AboutActivity::class.java)
        }
    }

    @Composable
    override fun Content() {
        val group = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)
        val accent = MiuixTheme.colorScheme.primary
        val iris = colorResource(R.color.settings_iris)
        val teal = colorResource(R.color.settings_teal)
        val coral = colorResource(R.color.settings_coral)
        val slate = colorResource(R.color.settings_slate)
        Page("设置", actions = {
            GlassIconButton(onClick = {
                this@SettingActivity.showLedgerPicker { close ->
                    SettingsSearchPanel(onClose = close) { destination ->
                        close()
                        openDestination(destination)
                    }
                }
            }) {
                Icon(painterResource(R.drawable.ot_search), "搜索设置", Modifier.size(23.dp),
                    tint = MiuixTheme.colorScheme.onSurface)
            }
        }) { backdrop ->
            item {
                Card(Modifier.padding(12.dp)) {
                    GlassDropdownPreference(title = "外观模式", backdrop = backdrop,
                        startAction = { MenuGlyph(R.drawable.ot_moon, iris) },
                        items = listOf("跟随系统", "浅色", "深色"), selectedIndex = mode,
                        onSelectedIndexChange = {
                            mode = it
                            settings.themeMode = it
                            settings.applyNightMode()
                        })
                    ArrowPreference(title = "主题与显示", startAction = { MenuGlyph(R.drawable.ot_palette, coral) },
                        onClick = { open(ThemeSettingActivity::class.java) })
                    ArrowPreference(title = "自定义首页", startAction = { MenuGlyph(R.drawable.ot_home, accent) },
                        onClick = { open(HomeSettingActivity::class.java) })
                }
            }
            item {
                SmallTitle("账本")
                Card(group) {
                    ArrowPreference(title = "账本管理", startAction = { MenuGlyph(R.drawable.ot_book, accent) },
                        onClick = { open(BookSettingActivity::class.java) })
                    ArrowPreference(title = "记账设置", startAction = { MenuGlyph(R.drawable.ot_edit, teal) },
                        onClick = { open(CreateSettingActivity::class.java) })
                    ArrowPreference(title = "报表与统计", startAction = { MenuGlyph(R.drawable.ot_stats, iris) },
                        onClick = { open(ChartSettingActivity::class.java) })
                    ArrowPreference(title = "通知与提醒", startAction = { MenuGlyph(R.drawable.ot_bell, coral) },
                        onClick = { open(NotifySettingActivity::class.java) })
                }
            }
            item {
                SmallTitle("数据与隐私")
                Card(group) {
                    ArrowPreference(title = "账单导入与导出", startAction = { MenuGlyph(R.drawable.ot_archive, accent) },
                        onClick = { TransferEntry.openImportExport(this@SettingActivity) })
                    ArrowPreference(title = "数据备份与恢复", startAction = { MenuGlyph(R.drawable.ot_cloud, teal) },
                        onClick = { TransferEntry.openBackup(this@SettingActivity) })
                    ArrowPreference(title = "应用锁", startAction = { MenuGlyph(R.drawable.ot_lock, slate) },
                        onClick = { open(PrivacySettingActivity::class.java) })
                }
            }
            item {
                Card(group) {
                    ArrowPreference(title = "扩展功能", startAction = { MenuGlyph(R.drawable.ot_grid, slate) },
                        onClick = { open(MoreSettingActivity::class.java) })
                    ArrowPreference(title = "关于一点记", startAction = { MenuGlyph(R.drawable.ot_info, accent) },
                        summary = "OenTap  " + BuildConfig.VERSION_NAME,
                        onClick = { open(AboutActivity::class.java) })
                }
            }
        }
    }
}
