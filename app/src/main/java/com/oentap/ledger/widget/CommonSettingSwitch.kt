package com.oentap.ledger.widget

import android.content.Context
import android.util.AttributeSet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.AbstractComposeView
import com.oentap.ledger.R
import com.oentap.ledger.core.ThemeAccent
import com.oentap.ledger.ui.LedgerTheme
import com.oentap.ledger.ui.MenuGlyph
import com.oentap.ledger.ui.showLedgerMessage
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.preference.SwitchPreference

/** XML 设置行沿用原有的绑定与保存逻辑，开关与设置首页使用同一套控件。 */
class CommonSettingSwitch @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AbstractComposeView(context, attrs, defStyleAttr) {
    private var title by mutableStateOf("")
    private var summary by mutableStateOf<String?>(null)
    private val icon: Int
    private val tint: Color
    private val toggleRow: Boolean
    private val toggleSwitch: Boolean
    private var active by mutableStateOf(isEnabled)
    private var checkedState by mutableStateOf(false)
    private var listener: ((CommonSettingSwitch, Boolean) -> Unit)? = null
    var onTipClick: (() -> Unit)? = null
    val isChecked: Boolean get() = checkedState

    init {
        val a = context.obtainStyledAttributes(attrs, R.styleable.CommonSettingSwitch)
        title = a.getString(R.styleable.CommonSettingSwitch_cs_title).orEmpty()
        summary = a.getString(R.styleable.CommonSettingSwitch_cs_sub_title)
        icon = a.getResourceId(R.styleable.CommonSettingSwitch_cs_icon, 0)
        tint = Color(a.getColor(R.styleable.CommonSettingSwitch_icon_tint, ThemeAccent.primary(context)))
        toggleRow = a.getBoolean(R.styleable.CommonSettingSwitch_cs_click_layout, true)
        toggleSwitch = a.getBoolean(R.styleable.CommonSettingSwitch_cs_switch_clickable, true)
        val tip = a.getString(R.styleable.CommonSettingSwitch_cs_tip_text)
        val tipTitle = a.getString(R.styleable.CommonSettingSwitch_cs_tip_title) ?: title
        a.recycle()
        if (!tip.isNullOrBlank()) onTipClick = { context.showLedgerMessage(tipTitle, tip) }
    }

    @Composable
    override fun Content() {
        LedgerTheme {
            val glyph: (@Composable () -> Unit)? = if (icon == 0) null else ({ MenuGlyph(icon, tint) })
            if (!toggleRow && toggleSwitch) {
                // 提醒可以点整行修改时间，也可以单独拨动开关。
                BasicComponent(title = title, summary = summary, startAction = glyph, enabled = active,
                    onClick = { performClick() }, endActions = {
                        Switch(checked = checkedState, enabled = active, onCheckedChange = ::setChecked)
                    })
            } else {
                SwitchPreference(title = title, summary = summary, startAction = glyph, enabled = active,
                    checked = checkedState, endActions = { onTipClick?.let { SettingHelp(title, it) } },
                    onCheckedChange = { value ->
                        // 云端备份及快速同步由页面确认后更新状态。
                        if (toggleRow) setChecked(value) else performClick()
                    })
            }
        }
    }

    fun setChecked(value: Boolean) {
        if (checkedState == value) return
        checkedState = value
        listener?.invoke(this, value)
    }

    fun setCheckedWithoutAnim(value: Boolean) = setChecked(value)

    fun setOnCheckedChangeListener(onChanged: (CommonSettingSwitch, Boolean) -> Unit) {
        listener = onChanged
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        active = enabled
    }

    fun setTitle(resId: Int) { title = context.getString(resId) }
    fun setSubTitle(text: String?) { summary = text?.takeIf { it.isNotBlank() } }
    fun setSubTitle(resId: Int) = setSubTitle(context.getString(resId))
}
