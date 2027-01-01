package com.oentap.ledger.transfer.import

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.util.AmountUtils
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.detail.DetailFormat
import com.oentap.ledger.transfer.TransferUi
import com.oentap.ledger.ui.AmountLabel
import com.oentap.ledger.ui.FormButtons
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ImportSummary(data: ImportSession.PendingImport, rows: List<ParsedRow>, modifier: Modifier) {
    val duplicates = remember(rows) { rows.count { it.duplicate } }
    val colors = MiuixTheme.colorScheme
    Card(modifier) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SourceGlyph(data.result.source)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(data.result.fileName, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("导入至 " + data.options.bookName, fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
            }
        }
        if (duplicates > 0) {
            Text("有 " + duplicates + " 笔疑似重复，勾选后仍会导入。",
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                color = colorResource(R.color.md_theme_error), fontSize = 14.sp)
        }
    }
}

@Composable
internal fun PreviewRow(
    row: ParsedRow,
    account: String,
    checked: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    onToggle: () -> Unit,
    onEdit: () -> Unit
) {
    val context = LocalContext.current
    val colors = MiuixTheme.colorScheme
    val primary = MiuixTheme.colorScheme.primary
    val name = listOf(row.categoryName, row.itemName).filter { it.isNotBlank() }.distinct().joinToString(" / ")
        .ifEmpty { context.getString(when (row.detailType) {
            DetailEntity.TYPE_INCOME -> R.string.income
            DetailEntity.TYPE_TRANSFER -> R.string.transfer
            DetailEntity.TYPE_BORROW -> R.string.borrow
            else -> R.string.speeding
        }) }
    val amount = remember(row.amount, row.detailType, row.currencyName) {
        val sign = when (row.detailType) {
            DetailEntity.TYPE_INCOME -> "+"
            DetailEntity.TYPE_SPEEDING -> "-"
            else -> ""
        }
        AmountUtils.withCurrency(sign + AmountUtils.grouped(row.amount), row.currencyName)
    }
    val time = remember(row.time) { TransferUi.dateTimeText(row.time) }
    val tint = Color(DetailFormat.amountColor(context, row.detailType, row.bx, false))
    Card(modifier) {
        Row(Modifier.fillMaxWidth().background(if (checked) primary.copy(alpha = .13f) else Color.Transparent),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(52.dp).heightIn(min = 60.dp).semantics { contentDescription = "选择" + name + "明细" }
                .toggleable(checked, enabled, role = Role.Checkbox, onValueChange = { onToggle() }),
                contentAlignment = Alignment.Center) {
                Checkbox(state = ToggleableState(checked), onClick = null)
            }
            Column(Modifier.weight(1f).clickable(enabled, onClickLabel = "修改分类", onClick = onEdit)
                .padding(top = 13.dp, bottom = 13.dp, end = 14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.weight(1f, fill = false), fontWeight = FontWeight.Medium,
                            color = if (row.selectedItemId != null) primary else colors.onSurface,
                            fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Icon(painterResource(R.drawable.ot_arrow), null, Modifier.size(16.dp), tint = colors.onSurfaceVariantSummary)
                    }
                    AmountLabel(if (Settings.get(context).hideAmount) DetailFormat.HIDE_TEXT else amount,
                        Modifier.widthIn(max = 132.dp), size = 17.sp, color = tint, align = TextAlign.End)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(time, fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
                    Text(account, Modifier.weight(1f), fontSize = 13.sp, color = colors.onSurfaceVariantSummary,
                        maxLines = 2, textAlign = TextAlign.End, overflow = TextOverflow.Ellipsis)
                }
                if (row.remark.isNotBlank()) Text(row.remark, fontSize = 14.sp, color = colors.onSurfaceVariantSummary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (row.duplicate) {
                    val warning = colorResource(R.color.md_theme_error)
                    Text("疑似重复", Modifier.background(warning.copy(alpha = .10f), CircleShape)
                        .padding(horizontal = 8.dp, vertical = 3.dp), fontSize = 12.sp, color = warning)
                }
            }
        }
    }
}

@Composable
internal fun ImportResultCard(data: ImportSession.PendingImport, result: ImportResult, modifier: Modifier) {
    val colors = MiuixTheme.colorScheme
    val tint = colorResource(if (result.failed > 0) R.color.md_theme_error else R.color.amount_green)
    Card(modifier.padding(vertical = 10.dp)) {
        Column(Modifier.fillMaxWidth().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(painterResource(if (result.failed > 0) R.drawable.ot_info else R.drawable.ot_check), null,
                Modifier.size(54.dp).background(tint.copy(.12f), CircleShape).padding(11.dp), tint = tint)
            Text("成功导入 " + result.success + " 笔", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Text(data.options.bookName, fontSize = 16.sp)
            Text(data.result.fileName, color = colors.onSurfaceVariantSummary, fontSize = 14.sp,
                textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (result.failed > 0) Text("导入失败 " + result.failed + " 笔", color = tint, fontSize = 15.sp)
        }
    }
}

@Composable
internal fun ImportResultActions(hasRecords: Boolean, finish: () -> Unit, manage: () -> Unit) {
    FormButtons("完成", secondaryButton = {
        if (hasRecords) TextButton("导入管理", modifier = Modifier.weight(1.5f), onClick = manage)
    }, save = finish)
}
