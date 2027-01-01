package com.oentap.ledger.chart

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.extra.AccountChartActivity
import com.oentap.ledger.ui.PickerChip
import com.oentap.ledger.ui.PickerPanel
import com.oentap.ledger.ui.showLedgerPicker
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class ReportChoice(val label: String, val checked: Boolean, val select: () -> Unit)

internal fun Context.showChartTypePicker(current: ChartType?, from: Int, onSelected: (ChartType) -> Unit) {
    val settings = Settings.get(this)
    val types = ChartType.entries.filterNot { type ->
        type.isLineChart || when (type.dimension) {
            ChartDimension.TAG -> settings.hideTag
            ChartDimension.MEMBER -> settings.hideMember
            ChartDimension.SHOP -> settings.hideShop
            ChartDimension.TYPE -> type == ChartType.INCOME_TYPE && !settings.showIncomeBig
            else -> false
        }
    }
    fun option(type: ChartType) = ReportChoice(type.titleOf(this), type == current) { onSelected(type) }

    // 逐月支出、逐月收入的下钻仅展示对应方向，收支差下钻可选两个方向。
    val sections = buildList {
        if (from != 3) {
            add(R.string.chart_speeding to types.filter { it.detailType == DetailEntity.TYPE_SPEEDING }.map(::option))
        }
        if (from != 2) {
            add(R.string.chart_income to types.filter { it.detailType == DetailEntity.TYPE_INCOME }.map(::option))
        }
        if (from !in 2..4) {
            add(R.string.chart_balance to listOf(
                option(ChartType.BALANCE_DAY), option(ChartType.BALANCE), option(ChartType.BALANCE_YEAR),
                option(ChartType.SPEEDING_MONTH), option(ChartType.INCOME_MONTH),
                ReportChoice(getString(R.string.account_chart_label), false) { AccountChartActivity.start(this@showChartTypePicker) }
            ))
        }
    }
    showLedgerPicker { close ->
        PickerPanel(getString(R.string.action_swap_chart), close) {
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                val chipWidth = with(LocalDensity.current) { 15.sp.toDp() * 4 + 20.dp }
                val columns = ((maxWidth + 8.dp) / (chipWidth + 8.dp)).toInt().coerceIn(1, 3)
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    sections.forEach { (title, choices) ->
                        ReportGroup(stringResource(title), choices, columns, close)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportGroup(title: String, choices: List<ReportChoice>, columns: Int, close: () -> Unit) {
    // 先过滤再分行，四项排成 2+2，五项排成 3+2，末行按钮均分整行宽度。
    val rowSize = if (choices.size == 4) minOf(2, columns) else columns
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.padding(start = 4.dp).semantics { heading() }, fontSize = 14.sp,
            fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        choices.chunked(rowSize).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { choice ->
                    PickerChip(choice.label, choice.checked, Modifier.weight(1f).semantics { selected = choice.checked }) {
                        close()
                        choice.select()
                    }
                }
            }
        }
    }
}
