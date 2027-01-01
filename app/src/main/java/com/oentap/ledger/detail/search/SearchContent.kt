package com.oentap.ledger.detail.search

import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.recyclerview.widget.RecyclerView
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.util.AmountUtils
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.detail.DetailFormat
import com.oentap.ledger.detail.DetailStats
import com.oentap.ledger.extra.QuickDate
import com.oentap.ledger.ui.AmountLabel
import com.oentap.ledger.ui.LedgerHolder
import com.oentap.ledger.ui.PickerChip
import com.oentap.ledger.ui.PickerLink
import com.oentap.ledger.ui.PickerSearch
import com.oentap.ledger.ui.chooseOne
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SearchField(
    title: String,
    query: String,
    autoFocus: Boolean,
    onChange: (String) -> Unit,
    onSubmit: () -> Unit
) {
    val request = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    Box(Modifier.padding(horizontal = dimensionResource(R.dimen.content_margin)).padding(top = 8.dp)) {
        PickerSearch(title, query, Modifier.focusRequester(request), onSearch = {
            focus.clearFocus()
            onSubmit()
        }, update = onChange)
    }
    LaunchedEffect(Unit) { if (autoFocus) request.requestFocus() }
}

@Composable
internal fun ActiveFilter(label: String, edit: () -> Unit, clear: () -> Unit) {
    val tint = MiuixTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().padding(horizontal = dimensionResource(R.dimen.content_margin))
        .padding(bottom = 10.dp).clip(RoundedCornerShape(16.dp)).background(tint.copy(.10f)),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(onClick = edit).heightIn(min = 46.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(R.drawable.ot_filter_active), null, Modifier.size(19.dp), tint = tint)
            Text(label, Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = tint,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        PickerLink("清除筛选", clear)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchLanding(
    dates: List<QuickDate>,
    history: List<String>,
    onDate: (QuickDate) -> Unit,
    onPick: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit
) {
    val colors = MiuixTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(horizontal = dimensionResource(R.dimen.content_margin)).padding(bottom = 16.dp)) {
        Text("按时间查找", Modifier.padding(horizontal = 6.dp, vertical = 12.dp),
            fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            dates.forEach { date ->
                PickerChip(stringResource(date.label), false, Modifier.weight(1f)) { onDate(date) }
            }
        }
        if (history.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(top = 14.dp, start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.search_history), Modifier.weight(1f),
                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Box(Modifier.size(46.dp).clip(CircleShape).clickable(onClick = onClear), Alignment.Center) {
                    Icon(painterResource(R.drawable.ot_trash), stringResource(R.string.search_clear_history),
                        Modifier.size(20.dp), tint = colors.onSurfaceVariantSummary)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                history.forEach { keyword ->
                    Text(keyword, Modifier.clip(CircleShape).background(colors.surfaceContainer)
                        .combinedClickable(onLongClickLabel = "删除这条记录", onLongClick = { onRemove(keyword) },
                            onClick = { onPick(keyword) }).padding(horizontal = 16.dp, vertical = 11.dp),
                        fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** 合计与排序跟随结果一起滚动，键盘弹出时也能查看明细。 */
internal class SearchHeader(private val content: @Composable () -> Unit) : RecyclerView.Adapter<LedgerHolder>() {
    override fun getItemCount() = 1
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = LedgerHolder(parent)
    override fun onBindViewHolder(holder: LedgerHolder, position: Int) {
        holder.bind { Column(Modifier.fillMaxWidth()) { content() } }
    }
}

@Composable
internal fun SearchSummary(stats: DetailStats, sort: Int, onSort: (Int) -> Unit) {
    val context = LocalContext.current
    val settings = Settings.get(context)
    val colors = MiuixTheme.colorScheme
    val labels = remember(context) { context.resources.getStringArray(R.array.detail_list_sort).toList() }
    val margin = dimensionResource(R.dimen.content_margin)
    @Composable
    fun RowScope.Value(label: Int, amount: Double, tint: Color) {
        Column(Modifier.weight(1f).padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(stringResource(label), fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
            val value = if (settings.hideAmount) DetailFormat.HIDE_TEXT else AmountUtils.display(amount, settings.amountCompact)
            AmountLabel(value, Modifier.fillMaxWidth(), size = 18.sp, color = tint, align = TextAlign.Center)
        }
    }
    Card(Modifier.fillMaxWidth().padding(horizontal = margin)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 14.dp)) {
            Value(if (stats.preferentialMode) R.string.detail_create_preferential_title else R.string.income,
                if (stats.preferentialMode) stats.preferential else stats.income,
                Color(DetailFormat.amountColor(context, DetailEntity.TYPE_INCOME, DetailEntity.BX_NONE, false)))
            Value(R.string.speeding, stats.expense,
                Color(DetailFormat.amountColor(context, DetailEntity.TYPE_SPEEDING, DetailEntity.BX_NONE, false)))
            if (!stats.preferentialMode) Value(R.string.balance, stats.balance, colors.onSurface)
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = margin).padding(start = 6.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text("共 ${stats.count} 笔", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(stats.sortText, fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
        }
        Row(Modifier.clip(CircleShape).background(colors.surfaceContainer).clickable {
            context.chooseOne(context.getString(R.string.action_sort), labels, sort, onSort)
        }.heightIn(min = 42.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(labels[sort], fontSize = 14.sp)
            Icon(painterResource(R.drawable.ot_down), stringResource(R.string.action_sort),
                Modifier.size(16.dp), tint = colors.onSurfaceVariantSummary)
        }
    }
}
