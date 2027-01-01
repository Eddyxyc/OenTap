package com.oentap.ledger.scheme

import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import com.oentap.ledger.BuildConfig
import com.oentap.ledger.R
import com.oentap.ledger.auto.AutoConfirmHost
import com.oentap.ledger.auto.AutoStarter
import com.oentap.ledger.auto.parser.ParserModel
import com.oentap.ledger.core.Settings
import com.oentap.ledger.main.entry.DetailCreateActivity

/** oentap://api/create 和 oentap://api/dialog 都要经过用户确认才会入账。 */
class SchemeEntryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = intent.data
        if (!Settings.get(this).enableScheme) {
            toast(R.string.scheme_error_no_open)
        } else if (data != null && data.isHierarchical && data.scheme in setOf("oentap", BuildConfig.LEGACY_SCHEME)) {
            when (data.path?.takeIf { it.isNotEmpty() } ?: "/" + data.host) {
                "/create" -> DetailCreateActivity.startWithScheme(this, data.toString())
                "/dialog" -> showConfirmation(data)
            }
        }
        finish()
    }

    private fun showConfirmation(data: Uri) {
        if (!AutoStarter.isEnabled(this) || !AutoStarter.isAccessibilityServiceOn(this)) {
            toast(R.string.scheme_dialog_auto_not_run)
            return
        }
        val model = ParserModel(data.getQueryParameter("channel")).apply {
            shop = data.getQueryParameter("shop")
            account = data.getQueryParameter("account")
            account2 = data.getQueryParameter("account2")
            entity.amount = data.getQueryParameter("amount")?.toDoubleOrNull() ?: 0.0
            entity.detailType = schemeType(data.getQueryParameter("type"))
            entity.time = data.getQueryParameter("time")?.let(::parseSchemeTime) ?: System.currentTimeMillis()
            entity.remark = data.getQueryParameter("remark")
        }
        if (model.isValid()) AutoConfirmHost.show(this, model, packageName)
        else toast(R.string.common_error_amount_invalid)
    }

    private fun toast(res: Int) = Toast.makeText(this, res, Toast.LENGTH_SHORT).show()
}

internal fun schemeType(name: String?): Int = when (name) {
    "收入" -> 1
    "转账" -> 2
    "借贷", "借出", "借入", "还款", "收款" -> 3
    else -> 0
}

/** 链接里的 time：支持 yyyy-MM-dd / yyyy-MM-dd HH:mm / yyyy-MM-dd HH:mm:ss / 毫秒时间戳。 */
internal fun parseSchemeTime(text: String): Long? {
    text.toLongOrNull()?.let { if (it > 0L) return it }
    val patterns = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd")
    for (pattern in patterns) {
        try {
            val format = java.text.SimpleDateFormat(pattern, java.util.Locale.getDefault())
            format.isLenient = false
            return format.parse(text)?.time
        } catch (e: Exception) {
            // 换下一个格式
        }
    }
    return null
}
