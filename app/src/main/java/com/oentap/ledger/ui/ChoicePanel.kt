package com.oentap.ledger.ui

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.TextStyle
import com.oentap.ledger.budget.BudgetCalc
import com.oentap.ledger.core.util.AmountUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oentap.ledger.R
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class Choice(val id: Long, val name: String, val group: Long = 0L)

internal data class MemberSplit(
    val total: Double,
    val custom: Map<Long, Double>,
    val edit: (Double, (Double) -> Unit) -> Unit
)

@Composable
internal fun ChoicePanel(
    title: String,
    options: List<Choice>,
    initial: List<Long>,
    close: () -> Unit,
    multi: Boolean = false,
    switchable: Boolean = false,
    searchable: Boolean = options.size > 7,
    clearable: Boolean = multi,
    groups: List<Choice> = emptyList(),
    initialGroup: Long = 0L,
    onAdd: ((Long) -> Unit)? = null,
    split: MemberSplit? = null,
    onDraft: ((List<Long>) -> Unit)? = null,
    onCancel: (() -> Unit)? = null,
    onManage: (() -> Unit)? = null,
    onPick: (List<Long>, Map<Long, Double>) -> Unit
) {
    val colors = MiuixTheme.colorScheme
    var multiple by remember { mutableStateOf(multi) }
    var query by remember { mutableStateOf("") }
    var group by remember { mutableLongStateOf(initialGroup.takeIf { id -> groups.any { it.id == id } } ?: 0) }
    var ids by remember { mutableStateOf(initial.toSet()) }
    var custom by remember { mutableStateOf(split?.custom.orEmpty()) }
    val chosen = remember(ids, options) { options.filter { it.id in ids }.map { it.id } }
    val amounts = if (multiple && split != null) BudgetCalc.allocateMemberAmounts(chosen, custom, split.total) else emptyMap()
    val visible = remember(query, group, options) {
        options.filter { if (query.isNotBlank()) it.name.contains(query.trim(), true) else group == 0L || it.group == group }
    }
    fun update(next: Set<Long>) {
        ids = next
        custom = custom.filterKeys { it in next }
        onDraft?.invoke(options.filter { it.id in next }.map { it.id })
    }
    fun submit(selection: List<Long>) {
        close()
        onPick(selection, if (multiple) custom.filterKeys { it in selection } else emptyMap())
    }
    PickerPanel(title, { close(); onCancel?.invoke() }, closeLabel = if (onDraft == null) "取消" else "关闭", actions = {
        if (onManage != null) PickerLink("管理") { close(); onManage() }
        if (onAdd != null) RoundAction(R.drawable.ot_add, "新建$title") { close(); onAdd(group) }
        if (clearable) PickerLink("清空") { if (multiple) update(emptySet()) else submit(emptyList()) }
    }) {
        if (switchable) {
            LedgerSegments(listOf("单选", "多选"), if (multiple) 1 else 0, Modifier.padding(bottom = 10.dp)) {
                multiple = it == 1
                if (!multiple) {
                    custom = emptyMap()
                    update(chosen.take(1).toSet())
                }
            }
        }
        if (searchable) PickerSearch(title, query) { query = it }
        if (groups.isNotEmpty() && query.isBlank()) {
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                (listOf(Choice(0, "全部")) + groups).forEach { item ->
                    PickerChip(item.name, group == item.id, Modifier.widthIn(min = 68.dp)) { group = item.id }
                }
            }
        }
        val shape = RoundedCornerShape(20.dp)
        val highlight = MiuixTheme.colorScheme.primary
        val listState = key(query, group) {
            val first = remember {
                if (multi || query.isNotBlank()) 0
                else (visible.indexOfFirst { it.id in ids } - 1).coerceAtLeast(0)
            }
            rememberLazyListState(initialFirstVisibleItemIndex = first)
        }
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(min = 60.dp, max = 430.dp)
            .clip(shape).background(colors.surfaceContainer), state = listState,
            contentPadding = PaddingValues(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (visible.isEmpty()) item {
                Text(if (query.isNotBlank()) "没有匹配项" else "暂无$title", Modifier.padding(15.dp),
                    fontSize = 15.sp, color = colors.onSurfaceVariantSummary)
            }
            items(visible, key = { it.id }) { item ->
                val checked = item.id in ids
                val rowShape = RoundedCornerShape(15.dp)
                val selectModifier = if (multiple) {
                    Modifier.toggleable(value = checked, role = Role.Checkbox) {
                        update(if (checked) ids - item.id else ids + item.id)
                    }
                } else {
                    Modifier.selectable(selected = checked, role = Role.RadioButton) {
                        submit(listOf(item.id))
                    }
                }
                Row(Modifier.fillMaxWidth().clip(rowShape)
                    .background(if (checked) highlight.copy(.14f) else Color.Transparent)
                    .then(if (checked) Modifier.border(1.5.dp, highlight, rowShape) else Modifier)
                    .then(selectModifier)
                    .heightIn(min = 52.dp).padding(horizontal = 13.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(item.name, Modifier.weight(1f), fontSize = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        color = if (checked) highlight else colors.onSurface,
                        fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal)
                    val amount = amounts[item.id]
                    if (amount != null && split != null) {
                        Row(Modifier.clip(CircleShape).clickable {
                            split.edit(amount) { custom = custom + (item.id to it) }
                        }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            AmountLabel(AmountUtils.plain(amount), Modifier.widthIn(max = 106.dp), 15.sp,
                                if (item.id in custom) colors.primary else colors.onSurface)
                            Icon(painterResource(R.drawable.ot_edit), "修改金额", Modifier.padding(start = 5.dp).size(16.dp),
                                tint = colors.primary)
                        }
                    }
                    if (checked) {
                        // 与首页导入来源等选择行一致：选中项使用主题色浅底、描边和圆形勾选。
                        Icon(painterResource(R.drawable.ot_check), "已选择",
                            Modifier.size(22.dp).background(highlight, CircleShape).padding(3.dp),
                            tint = colors.onPrimary)
                    } else if (multiple) {
                        Box(Modifier.size(22.dp).border(1.5.dp, colors.onSurface.copy(.18f), CircleShape))
                    }
                }
            }
        }
        if (multiple) {
            if (split != null) {
                val total = amounts.values.sum()
                Text("已分配 " + AmountUtils.plain(total) + " / " + AmountUtils.plain(split.total),
                    Modifier.padding(start = 6.dp, top = 10.dp), fontSize = 14.sp,
                    color = if (kotlin.math.abs(total - split.total) > .005) colors.error else colors.onSurfaceVariantSummary)
            }
            PickerConfirm(if (chosen.isEmpty()) "确定" else "确定（${chosen.size}）") { submit(chosen) }
        }
    }
}

internal fun Context.chooseOne(title: CharSequence, options: List<CharSequence>, selected: Int, pick: (Int) -> Unit) {
    val entries = options.mapIndexed { index, name -> Choice(index.toLong(), name.toString()) }
    showLedgerPicker { close ->
        ChoicePanel(title.toString(), entries, listOf(selected.toLong()), close) { ids, _ -> pick(ids.single().toInt()) }
    }
}

internal fun Context.chooseMany(title: CharSequence, options: List<CharSequence>, checked: BooleanArray,
    pick: (BooleanArray) -> Unit) {
    val entries = options.mapIndexed { index, name -> Choice(index.toLong(), name.toString()) }
    val initial = checked.indices.filter { checked[it] }.map { it.toLong() }
    showLedgerPicker { close ->
        ChoicePanel(title.toString(), entries, initial, close, multi = true) { ids, _ ->
            val selected = ids.toSet()
            pick(BooleanArray(checked.size) { it.toLong() in selected })
        }
    }
}

@Composable
internal fun PickerSearch(
    title: String,
    query: String,
    fieldModifier: Modifier = Modifier,
    onSearch: (() -> Unit)? = null,
    update: (String) -> Unit
) {
    val colors = MiuixTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp).background(colors.surfaceContainer, CircleShape)
        .padding(horizontal = 15.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Icon(painterResource(R.drawable.ot_search), null, Modifier.size(19.dp), tint = colors.onSurfaceVariantSummary)
        BasicTextField(value = query, onValueChange = update, singleLine = true,
            keyboardOptions = if (onSearch == null) KeyboardOptions.Default else
                KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
            keyboardActions = if (onSearch == null) KeyboardActions.Default else
                KeyboardActions(onSearch = { onSearch() }),
            textStyle = TextStyle(fontSize = 16.sp, color = colors.onSurface), cursorBrush = SolidColor(colors.primary),
            modifier = fieldModifier.weight(1f).padding(vertical = 13.dp), decorationBox = { field ->
                Box {
                    if (query.isEmpty()) BasicText("搜索$title", maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = colors.onSurfaceVariantSummary),
                        autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 15.sp))
                    field()
                }
            })
        if (query.isNotEmpty()) PickerLink("清除") { update("") }
    }
}
