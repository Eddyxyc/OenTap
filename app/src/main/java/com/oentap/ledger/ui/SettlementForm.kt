package com.oentap.ledger.ui

import android.content.Context
import android.widget.ImageView
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.oentap.ledger.R
import com.oentap.ledger.core.util.AccountIconBinder
import com.oentap.ledger.data.entity.AccountEntity
import com.oentap.ledger.main.entry.EntryAccounts
import com.oentap.ledger.widget.keyboard.KeyboardWidget
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 退款、报销和收付款共用金额与表单区，键盘固定在可滚动内容下方。 */
@Composable
internal fun SettlementForm(
    amountTitle: String,
    amount: String,
    onAmountClick: (() -> Unit)?,
    keyboard: KeyboardWidget?,
    summary: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MiuixTheme.colorScheme
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Card(Modifier.fillMaxWidth()) {
                val edit = if (onAmountClick == null) Modifier else Modifier.clickable(
                    role = Role.Button, onClickLabel = "修改金额", onClick = onAmountClick
                )
                Column(Modifier.fillMaxWidth().then(edit).padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(amountTitle, Modifier.weight(1f, fill = false), fontSize = 15.sp,
                            color = colors.onSurfaceVariantSummary)
                        if (onAmountClick != null) Icon(painterResource(R.drawable.ot_edit), null,
                            Modifier.size(16.dp), tint = colors.onSurfaceVariantSummary)
                    }
                    AmountLabel(amount, Modifier.fillMaxWidth().padding(top = 4.dp), size = 34.sp, color = colors.primary)
                    if (!summary.isNullOrBlank()) Text(summary, Modifier.padding(top = 5.dp), fontSize = 13.sp,
                        lineHeight = 19.sp, color = colors.onSurfaceVariantSummary)
                }
            }
            content()
        }
        if (keyboard != null) AndroidView(factory = { keyboard }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
internal fun SettlementRow(
    title: String,
    value: String,
    onClick: () -> Unit,
    account: AccountEntity? = null,
    icon: Int = 0
) {
    val colors = MiuixTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp)
        .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (account != null) {
            AndroidView(factory = { ImageView(it) }, update = { AccountIconBinder.bind(it, account) },
                modifier = Modifier.size(23.dp))
        } else if (icon != 0) {
            Icon(painterResource(icon), null, Modifier.size(23.dp), tint = colors.primary)
        }
        Text(title, Modifier.widthIn(max = 154.dp), fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Text(value, Modifier.weight(1f), fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End, color = colors.onSurfaceVariantSummary)
        Icon(painterResource(R.drawable.ot_arrow), null, Modifier.size(16.dp), tint = colors.onSurfaceVariantSummary)
    }
}

@Composable
internal fun RowScope.SettlementMetric(title: String, amount: String, color: Color) {
    Column(Modifier.weight(1f)) {
        Text(title, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, fontSize = 13.sp)
        AmountLabel(amount, Modifier.fillMaxWidth().padding(top = 4.dp), 21.sp, color)
    }
}

internal fun Context.pickSettlementAccount(
    accounts: List<AccountEntity>,
    selectedId: Long,
    onPick: (AccountEntity) -> Unit
) {
    if (accounts.isEmpty()) {
        Toast.makeText(this, R.string.account_empty_tip, Toast.LENGTH_SHORT).show()
        return
    }
    showLedgerPicker { close ->
        EntryAccounts(accounts, selectedId, total = 0.0, initial = emptyList(), close = close,
            onPick = onPick, onCombo = null)
    }
}
