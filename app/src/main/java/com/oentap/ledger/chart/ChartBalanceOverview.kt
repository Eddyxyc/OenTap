package com.oentap.ledger.chart

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oentap.ledger.R
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 月 / 日 / 年收支差总览（Miuix 卡片，沿用报表首页 ReportCards 的视觉）：
 * 顶部结余大数字 + 收入 / 支出彩色胶囊；下方是趋势图与「结余 / 收支」分段切换。
 * 列表行仍由 RecyclerView 承载，点击行下钻明细的逻辑不变。
 */
@Composable
internal fun ChartBalanceOverview(
    title: String,
    income: Double,
    expense: Double,
    averageNote: String,
    hidden: Boolean,
    redExpense: Boolean,
    showFlow: Boolean,
    labels: List<String>,
    balanceValues: List<Double>,
    incomeValues: List<Double>,
    expenseValues: List<Double>,
    emptyText: String,
    onShowFlowChange: (Boolean) -> Unit
) {
    val colors = MiuixTheme.colorScheme
    val muted = colors.onSurfaceVariantSummary
    val balanceTint = colorResource(R.color.line_chart_blue)
    val incomeTint = colorResource(if (redExpense) R.color.pie_chart_7 else R.color.pie_chart_1)
    val expenseTint = colorResource(if (redExpense) R.color.pie_chart_1 else R.color.pie_chart_7)
    val balance = income - expense

    Column(
        Modifier.fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 6.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(colors.surfaceContainer)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(averageNote, fontSize = 12.sp, color = muted, maxLines = 1)
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.balance), fontSize = 12.sp, color = muted)
            BasicText(
                reportMoney(balance, hidden),
                maxLines = 1,
                style = TextStyle(color = balanceTint, fontWeight = FontWeight.SemiBold),
                autoSize = TextAutoSize.StepBased(minFontSize = 18.sp, maxFontSize = 32.sp)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricPill(stringResource(R.string.income), income, incomeTint, hidden, Modifier.weight(1f))
            MetricPill(stringResource(R.string.speeding), expense, expenseTint, hidden, Modifier.weight(1f))
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(colors.onSurface.copy(alpha = .07f)))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(if (showFlow) R.string.chart_flow_trend else R.string.chart_balance_trend),
                Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold
            )
            FlowToggle(showFlow, onShowFlowChange)
        }
        if (labels.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(96.dp), Alignment.Center) {
                Text(emptyText, fontSize = 13.sp, color = muted)
            }
        } else {
            val series = if (showFlow) {
                listOf(
                    TrendSeries(stringResource(R.string.speeding), expenseValues, expenseTint),
                    TrendSeries(stringResource(R.string.income), incomeValues, incomeTint)
                )
            } else {
                listOf(TrendSeries(stringResource(R.string.balance), balanceValues, balanceTint))
            }
            if (showFlow) {
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    series.forEach { line ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Spacer(Modifier.size(8.dp).background(line.color, CircleShape))
                            Text(line.name, fontSize = 13.sp)
                        }
                    }
                }
            }
            TrendPlot(
                labels, series, hidden,
                modifier = Modifier.fillMaxWidth().height(if (labels.size == 1) 96.dp else 150.dp)
            )
        }
    }
}

@Composable
private fun MetricPill(label: String, value: Double, tint: Color, hidden: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(tint.copy(alpha = .10f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(label, fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        BasicText(
            reportMoney(value, hidden), maxLines = 1,
            style = TextStyle(color = tint, fontWeight = FontWeight.SemiBold),
            autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 15.sp)
        )
    }
}

@Composable
private fun FlowToggle(showFlow: Boolean, onChange: (Boolean) -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(Modifier.clip(CircleShape).background(colors.surface).padding(3.dp).selectableGroup()) {
        listOf(false to R.string.balance, true to R.string.speeding_income).forEach { (flow, label) ->
            val active = flow == showFlow
            Box(
                Modifier.heightIn(min = 30.dp).clip(CircleShape)
                    .background(if (active) colors.surfaceContainer else Color.Transparent)
                    .selectable(active, role = Role.Tab) { onChange(flow) }
                    .padding(horizontal = 12.dp),
                Alignment.Center
            ) {
                Text(
                    stringResource(label), fontSize = 13.sp, maxLines = 1,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) colors.primary else colors.onSurfaceVariantSummary
                )
            }
        }
    }
}
