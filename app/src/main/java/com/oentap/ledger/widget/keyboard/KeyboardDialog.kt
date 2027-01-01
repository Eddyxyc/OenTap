package com.oentap.ledger.widget.keyboard

import android.content.Context
import android.view.View
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.oentap.ledger.R
import com.oentap.ledger.core.util.AmountUtils
import com.oentap.ledger.ui.AmountLabel
import com.oentap.ledger.ui.PickerPanel
import com.oentap.ledger.ui.ledgerContent
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 输入时在键盘上方显示原始数字，保留刚输入的负号、小数点和末尾的零。 */
class KeyboardDialog(
    context: Context,
    @StringRes titleRes: Int,
    initial: Double,
    supportNegative: Boolean,
    showBalanceEdit: Boolean = false,
    initialBalanceEdit: Boolean = false
) : BottomSheetDialog(context) {
    private val keyboard = KeyboardWidget(this.context)
    private var preview by mutableStateOf(AmountUtils.plain(initial))
    private var balanceEdit by mutableStateOf(initialBalanceEdit)
    private var onConfirm: ((Boolean, Boolean) -> Unit)? = null
    private var onTextChange: ((String) -> Unit)? = null

    init {
        keyboard.setType(if (supportNegative) 1 else 2)
        keyboard.setInitValue(preview)
        keyboard.setBtnSaveText(R.string.action_confirm)
        keyboard.setKbOnTextChangeListener(object : OnKbTextChangeListener {
            override fun onTextChange(value: String) {
                preview = keyboard.getValue()
                onTextChange?.invoke(value)
            }
        })
        keyboard.setKbOnConfirmListener(object : OnKbConfirmListener {
            override fun onConfirm(recreate: Boolean, fromCalculator: Boolean) {
                if (keyboard.getValue().toDoubleOrNull() == null) return
                onConfirm?.invoke(recreate, fromCalculator)
                dismiss()
            }
        })
        setContentView(ComposeView(this.context).apply {
            ledgerContent {
                PickerPanel(context.getString(titleRes), { cancel() }) {
                    Card(Modifier.fillMaxWidth()) {
                        AmountLabel(preview, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            34.sp, MiuixTheme.colorScheme.primary, TextAlign.End)
                        if (showBalanceEdit) {
                            BasicComponent(
                                title = context.getString(R.string.account_edit_amount),
                                summary = "原金额 " + AmountUtils.grouped(initial),
                                onClick = { balanceEdit = !balanceEdit },
                                endActions = {
                                    Checkbox(
                                        state = ToggleableState(balanceEdit),
                                        onClick = null
                                    )
                                }
                            )
                        }
                    }
                    AndroidView(factory = { keyboard }, modifier = Modifier.fillMaxWidth())
                }
            }
        })
        findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.background = null
        behavior.state = BottomSheetBehavior.STATE_EXPANDED
        behavior.skipCollapsed = true
    }

    fun getValue(): String = keyboard.getValue()

    fun isBalanceEditChecked(): Boolean = balanceEdit

    fun setKbOnConfirmListener(listener: ((Boolean, Boolean) -> Unit)?) {
        onConfirm = listener
    }

    fun setKbOnTextChangeListener(listener: ((String) -> Unit)?) {
        onTextChange = listener
    }
}
