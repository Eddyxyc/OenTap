package com.oentap.ledger.extra

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oentap.ledger.R
import com.oentap.ledger.core.Settings
import com.oentap.ledger.core.util.AmountUtils
import com.oentap.ledger.core.util.DateUtils
import com.oentap.ledger.extra.SearchFilterSelectActivity as Selector
import com.oentap.ledger.ui.AmountLabel
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class FilterChip(val label: Int, val checked: Boolean, val onClick: () -> Unit)

/** 结果页展示已选值。长列表保留首项及数量，点击整条可回到筛选页查看。 */
internal fun Context.searchFilterSummary(
    filter: DetailFilter,
    names: Map<Int, Map<Long, String>>,
    dates: List<QuickDate>
): String {
    val labels = mutableListOf<String>()
    fun dimension(kind: Int, ids: LongArray?, title: Int) {
        val first = ids?.firstOrNull() ?: return
        val name = names[kind]?.get(first) ?: getString(title)
        labels.add(if (ids.size == 1) name else name + "等" + ids.size + "项")
    }
    with(filter) {
        if (dateStart > 0L || dateEnd > 0L) {
            val preset = dates.firstOrNull { it.start == dateStart && it.end == dateEnd }
            labels.add(when {
                preset != null -> getString(preset.label)
                dateStart == 0L -> "截至 " + DateUtils.dayChip(dateEnd, false)
                dateEnd == 0L -> DateUtils.dayChip(dateStart, false) + " 起"
                dateStart == dateEnd -> DateUtils.dayChip(dateStart, false)
                else -> DateUtils.dayChip(dateStart, false) + " 至 " + DateUtils.dayChip(dateEnd, false)
            })
        }
        if (amountMin >= 0 || amountMax >= 0) {
            labels.add(when {
                Settings.get(this@searchFilterSummary).hideAmount -> getString(R.string.detail_filter_amount)
                amountMin < 0 -> "≤ " + AmountUtils.plain(amountMax)
                amountMax < 0 -> "≥ " + AmountUtils.plain(amountMin)
                else -> AmountUtils.plain(amountMin) + " – " + AmountUtils.plain(amountMax)
            })
        }
        dimension(Selector.KIND_BOOK, bookIds, R.string.book)
        dimension(Selector.KIND_TYPE, typeIds, R.string.detail_filter_type)
        dimension(Selector.KIND_ACCOUNT, accountIds, R.string.detail_filter_account)
        dimension(Selector.KIND_TAG, tagIds, R.string.detail_filter_tag)
        dimension(Selector.KIND_MEMBER, memberIds, R.string.detail_filter_member)
        dimension(Selector.KIND_SHOP, shopIds, R.string.detail_shop_title)
        dimension(Selector.KIND_CURRENCY, currencyIds.toLongArrayOrNull(), R.string.detail_filter_currency)
        dimension(Selector.KIND_FROM, froms.toLongArrayOrNull(), R.string.detail_filter_from)
        dimension(Selector.KIND_BX, bx.toLongArrayOrNull(), R.string.detail_filter_bx)
        dimension(Selector.KIND_PRE, preFlags.toLongArrayOrNull(), R.string.pre_state)
        dimension(Selector.KIND_CHECK, checkFlags.toLongArrayOrNull(), R.string.account_reconciliation_state)
        dimension(Selector.KIND_BUDGET, budgetFlags.toLongArrayOrNull(), R.string.budget_label)
        if (remark.isNotBlank()) labels.add("备注含「$remark」")
        if (address.isNotBlank()) labels.add(address + getString(R.string.detail_filter_location))
        if (link.isNotBlank()) labels.add(link + "关联")
        if (refund) labels.add(getString(R.string.detail_filter_refund))
        if (image) labels.add(getString(R.string.detail_filter_image))
        if (include) labels.add(getString(R.string.detail_not_include_speeding))
        if (preferential) labels.add(getString(R.string.detail_filter_preferential))
    }
    return labels.joinToString(" · ").ifEmpty { "已应用筛选条件" }
}

/** 快选日期固定两行，避免横向滚动时隐藏当前选中的日期。 */
@Composable
internal fun FilterChips(chips: List<FilterChip>, singleChoice: Boolean = false) {
    val colors = MiuixTheme.colorScheme
    val columns = if (singleChoice) 5 else if (chips.size == 4) 2 else 3
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        chips.chunked(columns).forEach { group ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                group.forEach { chip ->
                    val click = if (singleChoice) {
                        Modifier.selectable(chip.checked, role = Role.RadioButton, onClick = chip.onClick)
                    } else {
                        Modifier.toggleable(chip.checked, role = Role.Checkbox) { chip.onClick() }
                    }
                    val background = if (chip.checked) MiuixTheme.colorScheme.primary else colors.onSurface.copy(.055f)
                    val text = if (chip.checked) MiuixTheme.colorScheme.onPrimary else colors.onSurface
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(background)
                        .then(click).heightIn(min = 44.dp).padding(horizontal = 3.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center) {
                        AmountLabel(stringResource(chip.label), size = 14.sp, color = text, align = TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
internal fun FilterRange(
    startLabel: Int,
    endLabel: Int,
    start: String?,
    end: String?,
    onPick: (Boolean) -> Unit
) {
    val colors = MiuixTheme.colorScheme
    val accent = MiuixTheme.colorScheme.primary
    @Composable
    fun RowScope.Field(labelRes: Int, value: String?, first: Boolean) {
        val label = stringResource(labelRes)
        val fill = if (value == null) colors.onSurface.copy(.055f) else accent.copy(.12f)
        Box(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(fill)
            .clickable(role = Role.Button) { onPick(first) }
            .semantics { if (value != null) contentDescription = label }
            .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 6.dp), Alignment.Center) {
            AmountLabel(value ?: label, size = 15.sp,
                color = if (value == null) colors.onSurfaceVariantSummary else accent, align = TextAlign.Center)
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Field(startLabel, start, true)
        Text("至", fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
        Field(endLabel, end, false)
    }
}

@Composable
internal fun FilterOption(title: Int, value: String, empty: String = "不限", onClick: () -> Unit) {
    val active = value.isNotBlank()
    val accent = MiuixTheme.colorScheme.primary
    val highlight = if (active) Modifier.background(accent.copy(.12f), RoundedCornerShape(10.dp))
        .padding(horizontal = 9.dp, vertical = 4.dp) else Modifier
    ArrowPreference(title = stringResource(title), onClick = onClick, endActions = {
        Text(if (active) value else empty, Modifier.widthIn(max = 164.dp).padding(end = 6.dp).then(highlight)
            .semantics { selected = active }, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) accent else MiuixTheme.colorScheme.onSurfaceVariantSummary)
    })
}

@Composable
internal fun SavedFilterRow(
    saved: List<SavedFilter>,
    filter: DetailFilter,
    onSelect: (SavedFilter) -> Unit,
    onDelete: (SavedFilter) -> Unit
) {
    val colors = MiuixTheme.colorScheme
    val accent = MiuixTheme.colorScheme.primary
    // 数组字段在 JSON 反序列化后会更换引用，比较实际内容以恢复高亮。
    val current = remember(filter) { DetailFilter.toJson(filter) }
    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(saved) { plan ->
            val active = remember(plan) { DetailFilter.toJson(plan.filter) } == current
            Box(Modifier.widthIn(max = 220.dp).clip(RoundedCornerShape(16.dp))
                .background(if (active) accent else colors.surfaceContainer)
                .semantics { selected = active }
                .combinedClickable(role = Role.Button, onClick = { onSelect(plan) },
                    onLongClickLabel = "删除常用方案", onLongClick = { onDelete(plan) })
                .heightIn(min = 46.dp).padding(horizontal = 16.dp, vertical = 8.dp), Alignment.Center) {
                Text(plan.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp,
                    color = if (active) MiuixTheme.colorScheme.onPrimary else colors.onSurface)
            }
        }
    }
}
