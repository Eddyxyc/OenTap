package com.oentap.ledger.chart

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oentap.ledger.R
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Locale

/**
 * 普通报表（小类/大类/标签/角色/商家/账户）的顶部总览卡，沿用报表首页 ReportCards 与
 * 收支差 ChartBalanceOverview 的 Miuix 视觉：标题 + 账期、环图与总金额、图例、占比/金额切换。
 */
@Composable
internal fun ChartReportOverview(
    title: String,
    subtitle: String,
    total: Double,
    slices: List<PieSlice>,
    palette: IntArray,
    hidden: Boolean,
    expense: Boolean,
    redExpense: Boolean,
    piePercent: Boolean,
    emptyText: String,
    onTogglePie: () -> Unit
) {
    val colors = MiuixTheme.colorScheme
    val muted = colors.onSurfaceVariantSummary
    val tint = colorResource(
        when {
            expense == redExpense -> R.color.pie_chart_1
            else -> R.color.pie_chart_7
        }
    )
    val direction = stringResource(if (expense) R.string.speeding else R.string.income)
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
            Text(subtitle, fontSize = 12.sp, color = muted, maxLines = 1)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.size(124.dp), Alignment.Center) {
                ReportRing(slices, palette, Modifier.fillMaxSize())
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("总" + direction, fontSize = 12.sp, color = muted)
                    BasicText(
                        reportMoney(total, hidden), Modifier.widthIn(max = 86.dp), maxLines = 1,
                        style = TextStyle(color = tint, fontWeight = FontWeight.SemiBold),
                        autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 20.sp)
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (slices.isEmpty()) {
                    Text(emptyText, fontSize = 13.sp, color = muted)
                } else {
                    slices.forEachIndexed { index, slice ->
                        val fraction = if (total <= 0.0) 0.0 else slice.amount / total
                        val label = if (piePercent) {
                            if (fraction >= 1.0) "100%" else String.format(Locale.getDefault(), "%.1f%%", fraction * 100)
                        } else {
                            reportMoney(slice.amount, hidden)
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Spacer(
                                Modifier.size(8.dp).background(
                                    Color(palette.getOrElse(index) { palette.firstOrNull() ?: 0 }), CircleShape
                                )
                            )
                            Text(slice.name, Modifier.weight(1f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Row(
                        Modifier.clip(CircleShape).background(colors.surface)
                            .clickable(onClick = onTogglePie)
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(painterResource(R.drawable.ot_swap), null, Modifier.size(13.dp), tint = muted)
                        Text(
                            stringResource(if (piePercent) R.string.chart_percent else R.string.chart_not_percent),
                            fontSize = 12.sp, color = muted
                        )
                    }
                }
            }
        }
    }
}
