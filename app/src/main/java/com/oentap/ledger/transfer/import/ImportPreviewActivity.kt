package com.oentap.ledger.transfer.import

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oentap.ledger.R
import com.oentap.ledger.transfer.TransferUi
import com.oentap.ledger.ui.GlassPage
import com.oentap.ledger.ui.LedgerNotice
import com.oentap.ledger.ui.PickerPanel
import com.oentap.ledger.ui.chooseOne
import com.oentap.ledger.ui.showLedgerPicker
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

class ImportPreviewActivity : GlassPage() {
    private val model by viewModels<ImportPreviewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (model.data == null) {
            TransferUi.toast(this, getString(R.string.import_detail_empty))
            finish()
        }
    }

    @Composable
    override fun Content() {
        val data = model.data ?: return
        val result = model.result
        val rows = model.rows
        val group = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
        BackHandler(enabled = model.saving) { }
        if (result != null) {
            Page(getString(R.string.import_finish_title), bottomBar = {
                ImportResultActions(result.success > 0, ::finish) {
                    ImportManageActivity.start(this@ImportPreviewActivity)
                    finish()
                }
            }) {
                item { ImportResultCard(data, result, group) }
                if (result.failedLines.isNotEmpty()) {
                    item { Text("未导入的明细", group.padding(12.dp), fontWeight = FontWeight.Medium) }
                    items(result.failedLines.size) { index ->
                        Text(result.failedLines[index], group.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }
            }
            return
        }
        Page("导入预览", bottomBar = { if (rows.isNotEmpty()) Actions() }) {
            if (model.loading) {
                item { Text("正在核对账单…", group.padding(12.dp)) }
                return@Page
            }
            item { ImportSummary(data, rows, group.padding(top = 8.dp)) }
            model.error?.let { message ->
                item {
                    LedgerNotice(message, group.padding(top = 10.dp), error = true,
                        action = if (rows.isEmpty()) "重试" else null,
                        onOpen = if (rows.isEmpty()) model::load else null)
                }
            }
            if (rows.isEmpty()) return@Page
            item {
                Row(group.padding(horizontal = 8.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("共 " + rows.size + " 笔明细", Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("点按明细修改分类", fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
            items(rows.size) { index ->
                val row = rows[index]
                PreviewRow(row, model.accountLabel(row), model.isSelected(index), enabled = !model.saving,
                    modifier = group.padding(bottom = 8.dp), onToggle = { model.toggle(index) },
                    onEdit = { if (!model.savingRule) editCategory(index) })
            }
        }
    }

    @Composable
    private fun Actions() {
        val count = model.count
        val state = when (count) {
            0 -> ToggleableState.Off
            model.rows.size -> ToggleableState.On
            else -> ToggleableState.Indeterminate
        }
        val colors = MiuixTheme.colorScheme
        Row(Modifier.fillMaxWidth().background(colors.surface).navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.triStateToggleable(state, enabled = !model.saving, role = Role.Checkbox, onClick = model::selectAll)
                .heightIn(min = 48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Checkbox(state, onClick = null)
                Text(getString(R.string.action_select_all), fontSize = 15.sp)
            }
            TextButton(getString(R.string.action_cancel), modifier = Modifier.weight(1f), enabled = !model.saving,
                onClick = ::finish)
            TextButton(text = when {
                model.saving -> "正在导入…"
                count == 0 -> "确认导入"
                else -> "导入 " + count + " 笔"
            }, modifier = Modifier.weight(2f), enabled = count > 0 && !model.saving && !model.savingRule,
                colors = ButtonDefaults.textButtonColorsPrimary(), onClick = model::importSelected)
        }
    }

    private fun editCategory(index: Int) {
        val row = model.rows[index]
        val choices = model.choices(row)
        if (choices.isEmpty()) {
            TransferUi.toast(this, getString(R.string.import_tip_type_null))
            return
        }
        val matching = model.matchingRows(index)
        val labels = choices.map { it.label }
        val initial = choices.indexOfFirst {
            it.name == row.categoryName && it.itemName == row.itemName
        }
        showLedgerPicker { close ->
            var picked by remember { mutableIntStateOf(initial) }
            var rememberRule by remember { mutableStateOf(true) }
            val choice = choices.getOrNull(picked)
            val canRemember = row.ruleText.isNotEmpty() && choice?.itemId != 0L
            PickerPanel("关联分类", close) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    Text(row.ruleText.ifBlank { row.categoryName }, Modifier.padding(horizontal = 8.dp),
                        fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    if (row.remark.isNotBlank() && row.remark != row.ruleText) {
                        Text(row.remark, Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    }
                    Card(Modifier.padding(top = 12.dp)) {
                        ArrowPreference(title = getString(R.string.import_type_dialog_to), endActions = {
                            Text(choice?.label ?: "选择分类", Modifier.widthIn(max = 160.dp).padding(end = 6.dp),
                                color = MiuixTheme.colorScheme.primary, fontSize = 16.sp)
                        }, onClick = {
                            chooseOne("选择分类", labels, picked) { picked = it }
                        })
                        if (canRemember) SwitchPreference(title = "记住此规则", summary = "下次导入此账本时自动关联",
                            checked = rememberRule, onCheckedChange = { rememberRule = it })
                    }
                    if (matching.size > 1) {
                        Text("本批中交易描述和类型相同的 " + matching.size + " 笔明细会一起更新。",
                            Modifier.padding(start = 8.dp, end = 8.dp, top = 10.dp),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary, fontSize = 14.sp)
                    }
                }
                TextButton(text = "保存分类", modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    enabled = choice != null, colors = ButtonDefaults.textButtonColorsPrimary(), onClick = {
                        if (choice != null) {
                            model.applyCategory(matching, choice, rememberRule && canRemember)
                            close()
                        }
                    })
            }
        }
    }

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, ImportPreviewActivity::class.java)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
