package com.oentap.ledger.widget

import android.content.Context
import android.util.AttributeSet
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oentap.ledger.R
import com.oentap.ledger.core.ThemeAccent
import com.oentap.ledger.ui.LedgerTheme
import com.oentap.ledger.ui.MenuGlyph
import com.oentap.ledger.ui.showLedgerMessage
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 带当前值和可选说明的设置入口。 */
class CommonSettingTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AbstractComposeView(context, attrs, defStyleAttr) {
    var title by mutableStateOf("")
    var text by mutableStateOf("")
    private var summary by mutableStateOf<String?>(null)
    private var active by mutableStateOf(isEnabled)
    private val hint: String
    private val icon: Int
    private val tint: Color
    private val tip: String?
    private val tipTitle: String?
    private val amount: Boolean

    init {
        val a = context.obtainStyledAttributes(attrs, R.styleable.CommonSettingTextView)
        title = a.getString(R.styleable.CommonSettingTextView_title_text).orEmpty()
        text = a.getString(R.styleable.CommonSettingTextView_value_text).orEmpty()
        hint = a.getString(R.styleable.CommonSettingTextView_value_hint).orEmpty()
        summary = a.getString(R.styleable.CommonSettingTextView_sub_title_text)
        icon = a.getResourceId(R.styleable.CommonSettingTextView_icon_src, 0)
        tint = Color(a.getColor(R.styleable.CommonSettingTextView_icon_tint, ThemeAccent.primary(context)))
        tip = a.getString(R.styleable.CommonSettingTextView_ct_tip_text)
        tipTitle = a.getString(R.styleable.CommonSettingTextView_ct_tip_title)
        amount = a.getBoolean(R.styleable.CommonSettingTextView_value_is_amount, false)
        a.recycle()
    }

    @Composable
    override fun Content() {
        LedgerTheme {
            ArrowPreference(title = title, summary = summary, enabled = active,
                startAction = if (icon == 0) null else ({ MenuGlyph(icon, tint) }),
                endActions = {
                    if (!tip.isNullOrEmpty()) SettingHelp(title) { context.showLedgerMessage(tipTitle ?: title, tip) }
                    val value = text.ifEmpty { hint }
                    if (value.isNotEmpty()) {
                        val font = if (amount) AmountTextView.getFont()?.let { FontFamily(it) } else null
                        Text(value, Modifier.widthIn(max = 158.dp), fontSize = 15.sp, fontFamily = font,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                }, onClick = { performClick() })
        }
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        active = enabled
    }

    fun setSubTitle(text: CharSequence?) { summary = text?.toString()?.takeIf { it.isNotBlank() } }
    fun setSubTitle(resId: Int) = setSubTitle(context.getText(resId))
    fun setText(value: CharSequence?) { text = value?.toString().orEmpty() }
    fun setText(resId: Int) = setText(context.getText(resId))
    fun setTitle(value: CharSequence?) { title = value?.toString().orEmpty() }
    fun setTitle(resId: Int) = setTitle(context.getText(resId))
}

@Composable
internal fun SettingHelp(label: String, onClick: () -> Unit) {
    Icon(painterResource(R.drawable.ot_help), "$label 的说明",
        modifier = Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClick).padding(10.dp),
        tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}
