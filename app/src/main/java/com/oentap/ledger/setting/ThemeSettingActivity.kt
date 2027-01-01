package com.oentap.ledger.setting

import android.content.Intent
import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.ThemeAccent
import com.oentap.ledger.core.ThemeAccent.Preset
import com.oentap.ledger.core.base.XxSettingActivity
import com.oentap.ledger.core.widget.WidgetConfig
import com.oentap.ledger.databinding.SettingThemeActivityBinding
import com.oentap.ledger.ui.MenuGlyph
import com.oentap.ledger.ui.PickerPanel
import com.oentap.ledger.ui.ledgerContent
import com.oentap.ledger.ui.showLedgerPicker
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 主题色与收支金额配色分别保存。 */
class ThemeSettingActivity : XxSettingActivity() {

    private lateinit var binding: SettingThemeActivityBinding
    private val settings by lazy { Settings.get(this) }
    private var selectedAccent by mutableStateOf<Preset?>(null)

    override fun initContentView() {
        binding = SettingThemeActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
    }

    override fun initView(savedInstanceState: Bundle?) {
        pageTitle = getString(R.string.setting_display)
        pushWidgetConfig()
        setupThemeSection()
        setupNavigationSection()
        setupDisplaySection()
        setupIconSection()
    }

    /** 控件层（AmountTextView / BudgetProgressBar）读的是 WidgetConfig，进页面时按设置回填一次。 */
    private fun pushWidgetConfig() {
        WidgetConfig.useSystemFont = settings.fontFollowSystem
        WidgetConfig.expenseRed = settings.amountColorRed
    }

    override fun onResume() {
        super.onResume()
        // 字体大小页返回后同步文案（原版靠 EventBus recreate）
        if (::binding.isInitialized) updateFontScaleText()
    }

    // ---------------- 主题外观 ----------------

    private fun setupThemeSection() {
        selectedAccent = if (ThemeAccent.dynamic(this)) null else ThemeAccent.selected(settings)
        binding.ckbTheme.setCheckedWithoutAnim(selectedAccent == null)
        if (ThemeAccent.supportsDynamic) {
            binding.ckbTheme.setOnCheckedChangeListener { _, enabled ->
                selectAccent(if (enabled) null else ThemeAccent.selected(settings))
            }
        } else {
            binding.ckbTheme.setSubTitle("动态主题需要 Android 12 或更高版本")
            binding.ckbTheme.isEnabled = false
        }
        binding.themeAccent.ledgerContent {
            val colors = MiuixTheme.colorScheme
            ArrowPreference(title = "主题色", startAction = { MenuGlyph(R.drawable.ot_layers, colors.primary) },
                endActions = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(14.dp).background(colors.primary, CircleShape))
                        Text(selectedAccent?.title ?: "自动", fontSize = 15.sp, color = colors.onSurfaceVariantSummary)
                    }
                }, onClick = ::showAccentPicker)
        }

        binding.tvDark.bindChoice(resources.getStringArray(R.array.setting_theme_dark).toList(), settings.themeMode) { mode ->
            if (mode == settings.themeMode) return@bindChoice
            settings.themeMode = mode
            settings.applyNightMode()
        }

        binding.tvAmountColor.bindChoice(
            resources.getStringArray(R.array.setting_amount_color).toList(),
            if (settings.amountColorRed) 0 else 1
        ) { which ->
            settings.amountColorRed = which == 0
            WidgetConfig.expenseRed = settings.amountColorRed
        }

        binding.tvFont.bindChoice(
            resources.getStringArray(R.array.setting_font).toList(),
            if (settings.fontFollowSystem) 1 else 0,
            labels = listOf(getString(R.string.setting_theme_font), getString(R.string.setting_theme_dark_system))
        ) { which ->
            settings.fontFollowSystem = which == 1
            WidgetConfig.useSystemFont = settings.fontFollowSystem
            recreate()
        }

        updateFontScaleText()
        binding.tvFontScale.setOnClickListener {
            startActivity(Intent(this, FontScaleActivity::class.java))
        }
    }

    private fun showAccentPicker() {
        val selected = selectedAccent
        showLedgerPicker { close ->
            PickerPanel("主题色", close) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (selected == null) {
                        Text("选择颜色后将关闭动态主题", Modifier.padding(horizontal = 6.dp),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary, fontSize = 14.sp)
                    }
                    AccentPicker(selected) { preset ->
                        close()
                        selectAccent(preset)
                    }
                }
            }
        }
    }

    private fun selectAccent(preset: Preset?) {
        val current = selectedAccent
        if (current == preset) return
        settings.setThemeAccent(preset?.key)
        selectedAccent = preset
        if (current == null || preset == null) recreate() else applyAccentOverlay()
        ThemeAccent.notifyChanged()
    }

    private fun updateFontScaleText() {
        binding.tvFontScale.setText(SettingOptions.fontScaleName(settings.fontScale))
    }

    // ---------------- 首页导航 ----------------

    private fun setupNavigationSection() {
        // 原版 tvHome -> HomeDataSettingActivity
        binding.tvHome.setOnClickListener {
            startActivity(Intent(this, HomeSettingActivity::class.java))
        }

        binding.tvBarStyle.bindChoice(
            resources.getStringArray(R.array.setting_bottom_bar).toList(), settings.bottomBarStyle
        ) { which ->
            if (which != settings.bottomBarStyle) settings.bottomBarStyle = which
        }

        // 原版 switchBar 勾选 = 显示底部导航栏（AppConfig hide_home_bottom_tab 取反）
        binding.switchBar.setCheckedWithoutAnim(settings.showBottomBar)
        binding.switchBar.setOnCheckedChangeListener { _, checked ->
            settings.showBottomBar = checked
        }
    }

    // ---------------- 数据展示 ----------------

    private fun setupDisplaySection() {
        // 原版 tvDetailStyle -> DetailStyleSettingActivity
        binding.tvDetailStyle.setOnClickListener {
            startActivity(Intent(this, DetailStyleActivity::class.java))
        }

        binding.switchSystemType.setCheckedWithoutAnim(settings.hideSystemType)
        binding.switchSystemType.setOnCheckedChangeListener { _, checked ->
            settings.hideSystemType = checked
        }

        // 记账时间：勾选 = 显示具体时间
        binding.switchTime.setCheckedWithoutAnim(settings.showTime)
        binding.switchTime.setOnCheckedChangeListener { _, checked ->
            settings.showTime = checked
        }

        binding.switchDateFormat.setCheckedWithoutAnim(settings.shortDateFormat)
        binding.switchDateFormat.setOnCheckedChangeListener { _, checked ->
            settings.shortDateFormat = checked
        }
    }

    // ---------------- 图标 / 功能 ----------------

    private fun setupIconSection() {
        binding.ckbRoundType.setCheckedWithoutAnim(settings.roundCategoryIcon)
        binding.ckbRoundType.setOnCheckedChangeListener { _, checked ->
            settings.roundCategoryIcon = checked
        }

        binding.ckbRoundAccount.setCheckedWithoutAnim(settings.roundAccountIcon)
        binding.ckbRoundAccount.setOnCheckedChangeListener { _, checked ->
            settings.roundAccountIcon = checked
        }

        // 原版 tvFeature -> FeatureSettingActivity
        binding.tvFeature.setOnClickListener {
            startActivity(Intent(this, FeatureSettingActivity::class.java))
        }
    }
}

@Composable
private fun AccentPicker(selected: Preset?, onSelect: (Preset) -> Unit) {
    val colors = MiuixTheme.colorScheme
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (row in Preset.entries.chunked(3)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (preset in row) {
                    val active = selected == preset
                    val tint = Color(ThemeAccent.swatch(context, preset))
                    val shape = RoundedCornerShape(18.dp)
                    val background = if (active) colors.primaryContainer else colors.surfaceContainer
                    Column(Modifier.weight(1f).clip(shape).background(background)
                        .selectable(selected = active, role = Role.RadioButton, onClick = { onSelect(preset) })
                        .padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        val ring = if (active) Modifier.border(2.dp, tint, CircleShape) else Modifier
                        Box(Modifier.size(42.dp).then(ring).padding(5.dp).background(tint, CircleShape),
                            contentAlignment = Alignment.Center) {
                            if (active) Icon(painterResource(R.drawable.ot_check), null,
                                Modifier.size(23.dp), tint = colors.onPrimary)
                        }
                        Text(preset.title, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) colors.onPrimaryContainer else colors.onSurface, fontSize = 15.sp)
                    }
                }
            }
        }
    }
}
