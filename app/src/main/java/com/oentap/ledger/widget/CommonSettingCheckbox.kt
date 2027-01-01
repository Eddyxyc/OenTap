package com.oentap.ledger.widget

import android.content.Context
import android.util.AttributeSet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.state.ToggleableState
import com.oentap.ledger.ui.LedgerTheme
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Checkbox

/** 设置页中表示附属选项的圆形勾选行。它保留传统 CompoundButton 的绑定接口。 */
class CommonSettingCheckbox @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AbstractComposeView(context, attrs, defStyleAttr) {
    private var title by mutableStateOf("")
    private var summary by mutableStateOf<String?>(null)
    private var active by mutableStateOf(isEnabled)
    private var checkedState by mutableStateOf(false)
    private var listener: ((CommonSettingCheckbox, Boolean) -> Unit)? = null

    init {
        val a = context.obtainStyledAttributes(attrs, com.oentap.ledger.R.styleable.CommonSettingCheckbox)
        title = a.getString(com.oentap.ledger.R.styleable.CommonSettingCheckbox_cc_title).orEmpty()
        summary = a.getString(com.oentap.ledger.R.styleable.CommonSettingCheckbox_cc_sub_title)
        a.recycle()
    }

    val isChecked: Boolean
        get() = checkedState

    @Composable
    override fun Content() {
        LedgerTheme {
            BasicComponent(
                title = title,
                summary = summary,
                enabled = active,
                onClick = { setChecked(!checkedState) },
                endActions = {
                    Checkbox(state = ToggleableState(checkedState), onClick = null)
                }
            )
        }
    }

    fun setChecked(value: Boolean) {
        if (checkedState == value) return
        checkedState = value
        listener?.invoke(this, value)
    }

    fun setCheckedWithoutAnim(value: Boolean) = setChecked(value)

    fun setOnCheckedChangeListener(onChanged: (CommonSettingCheckbox, Boolean) -> Unit) {
        listener = onChanged
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        active = enabled
    }
}
