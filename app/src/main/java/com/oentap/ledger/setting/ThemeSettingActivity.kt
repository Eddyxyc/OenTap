package com.oentap.ledger.setting

import android.content.Intent
import android.os.Bundle
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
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
import com.oentap.ledger.ui.PickerConfirm
import com.oentap.ledger.ui.PickerPanel
import com.oentap.ledger.ui.ledgerContent
import com.oentap.ledger.ui.showLedgerPicker
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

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
                    AccentPicker(
                        selected = selected,
                        customColor = ThemeAccent.swatch(this@ThemeSettingActivity, Preset.Custom),
                        onSelect = { preset ->
                            close()
                            selectAccent(preset)
                        },
                        onCustom = {
                            close()
                            showCustomAccentPicker()
                        }
                    )
                }
            }
        }
    }

    private fun selectAccent(preset: Preset?) {
        val current = selectedAccent
        if (current == preset) return
        settings.setThemeAccent(preset?.key)
        selectedAccent = preset
        if (current == null || preset == null || current == Preset.Custom || preset == Preset.Custom) {
            recreate()
        } else {
            applyAccentOverlay()
        }
        ThemeAccent.notifyChanged()
    }

    private fun showCustomAccentPicker() {
        val initial = settings.customAccentColor
        showLedgerPicker { close ->
            CustomAccentPanel(initial, onClose = close) { color ->
                close()
                selectCustomAccent(color)
            }
        }
    }

    private fun selectCustomAccent(color: Int) {
        settings.customAccentColor = color
        settings.setThemeAccent(Preset.Custom.key)
        selectedAccent = Preset.Custom
        ThemeAccent.notifyChanged()
        recreate()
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
private fun AccentPicker(
    selected: Preset?,
    customColor: Int,
    onSelect: (Preset) -> Unit,
    onCustom: () -> Unit
) {
    val colors = MiuixTheme.colorScheme
    val context = LocalContext.current
    // 「自定义」单独放一行，预设保持两行三列。
    val presets = Preset.entries.filter { it != Preset.Custom }
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (row in presets.chunked(3)) {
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
        val customActive = selected == Preset.Custom
        val customShape = RoundedCornerShape(18.dp)
        Row(
            Modifier.fillMaxWidth().clip(customShape)
                .background(if (customActive) colors.primaryContainer else colors.surfaceContainer)
                .selectable(selected = customActive, role = Role.RadioButton, onClick = onCustom)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(
                    Brush.sweepGradient(
                        listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
                    )
                ),
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.size(13.dp).background(colors.surface, CircleShape))
            }
            Column(Modifier.weight(1f)) {
                Text("自定义", fontSize = 15.sp,
                    fontWeight = if (customActive) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (customActive) colors.onPrimaryContainer else colors.onSurface)
                Text("色相、饱和度、明度自己调", fontSize = 12.sp, color = colors.onSurfaceVariantSummary)
            }
            Box(Modifier.size(22.dp).clip(CircleShape).background(Color(customColor)))
            if (customActive) {
                Icon(painterResource(R.drawable.ot_check), null, Modifier.size(18.dp),
                    tint = colors.onPrimaryContainer)
            }
        }
    }
}

@Composable
private fun CustomAccentPanel(initialColor: Int, onClose: () -> Unit, onApply: (Int) -> Unit) {
    val colors = MiuixTheme.colorScheme
    val hsv = remember(initialColor) {
        FloatArray(3).also { android.graphics.Color.colorToHSV(initialColor, it) }
    }
    var hue by remember(initialColor) { mutableFloatStateOf(hsv[0]) }
    var saturation by remember(initialColor) { mutableFloatStateOf(hsv[1]) }
    var value by remember(initialColor) { mutableFloatStateOf(hsv[2]) }
    val color = android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, value))
    val hex = String.format(java.util.Locale.ROOT, "#%06X", color and 0xFFFFFF)
    PickerPanel("自定义主题色", onClose) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(Color(color)))
                Column {
                    Text("预览", fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
                    Text(hex, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            ColorSlider(
                label = "色相", value = hue / 360f,
                onChange = { hue = it * 360f },
                brush = Brush.horizontalGradient(
                    listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
                )
            )
            ColorSlider(
                label = "饱和度", value = saturation,
                onChange = { saturation = it },
                brush = Brush.horizontalGradient(
                    listOf(
                        Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 0f, value))),
                        Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, value)))
                    )
                )
            )
            ColorSlider(
                label = "明度", value = value,
                onChange = { value = it },
                brush = Brush.horizontalGradient(
                    listOf(
                        Color.Black,
                        Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, 1f)))
                    )
                )
            )
            PickerConfirm("应用") { onApply(color) }
        }
    }
}

@Composable
private fun ColorSlider(label: String, value: Float, onChange: (Float) -> Unit, brush: Brush) {
    val colors = MiuixTheme.colorScheme
    val currentOnChange by rememberUpdatedState(onChange)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text("${(value.coerceIn(0f, 1f) * 100).roundToInt()}%", fontSize = 12.sp,
                color = colors.onSurfaceVariantSummary)
        }
        Canvas(
            Modifier.fillMaxWidth().height(30.dp)
                .pointerInput(Unit) {
                    detectTapGestures { currentOnChange((it.x / size.width.toFloat()).coerceIn(0f, 1f)) }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        currentOnChange((change.position.x / size.width.toFloat()).coerceIn(0f, 1f))
                    }
                }
        ) {
            val cy = size.height / 2f
            val track = 12.dp.toPx()
            drawRoundRect(
                brush = brush,
                topLeft = Offset(0f, cy - track / 2f),
                size = Size(size.width, track),
                cornerRadius = CornerRadius(track / 2f)
            )
            val r = 9.dp.toPx()
            val x = value.coerceIn(0f, 1f) * (size.width - 2 * r) + r
            drawCircle(Color.White, r, Offset(x, cy))
            drawCircle(Color.Black.copy(alpha = .12f), r, Offset(x, cy), style = Stroke(1.dp.toPx()))
        }
    }
}
