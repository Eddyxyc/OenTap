package com.oentap.ledger.bx

import com.oentap.ledger.ui.showLedgerMessage
import com.oentap.ledger.ui.showLedgerPicker
import com.oentap.ledger.ui.AmountPanel
import android.content.Context
import android.widget.Toast
import com.oentap.ledger.ui.DatePart
import com.oentap.ledger.ui.pickLedgerDate
import com.oentap.ledger.R
import java.util.Calendar

/** 报销与收付款共用的输入和提示。 */
object BxUi {

    fun toast(context: Context, message: CharSequence?) {
        if (message.isNullOrEmpty()) return
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun toast(context: Context, resId: Int) {
        Toast.makeText(context, resId, Toast.LENGTH_SHORT).show()
    }

    fun showAmountInput(context: Context, title: String, initial: Double, onPick: (Double) -> Unit) {
        context.showLedgerPicker { close ->
            AmountPanel(title, initial, close, allowZero = false, save = onPick)
        }
    }

    fun pickDate(context: Context, initial: Long, onPick: (Long) -> Unit) =
        context.pickLedgerDate(initial, onPick = onPick)

    fun pickTime(context: Context, initial: Long, onPick: (Long) -> Unit) =
        context.pickLedgerDate(initial, DatePart.TIME, onPick)

    /** 日期 + 时分合并成时间戳。 */
    fun combine(dateTime: Long, hour: Int, minute: Int): Long =
        Calendar.getInstance().apply {
            timeInMillis = dateTime
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    /** 二次确认（对齐原版 DialogHelper）。 */
    fun confirm(
        context: Context,
        titleRes: Int,
        messageRes: Int,
        positiveRes: Int = R.string.action_confirm,
        onConfirm: () -> Unit
    ) {
        confirm(context, titleRes, context.getString(messageRes), positiveRes, onConfirm)
    }

    /** 二次确认（带格式化文案）。 */
    fun confirm(
        context: Context,
        titleRes: Int,
        message: CharSequence,
        positiveRes: Int = R.string.action_confirm,
        onConfirm: () -> Unit
    ) {
        context.showLedgerMessage(context.getText(titleRes), message, context.getText(positiveRes), onConfirm = onConfirm)
    }
}
