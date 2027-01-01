package com.oentap.ledger.extra

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.oentap.ledger.R
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.ui.BatchAction
import com.oentap.ledger.ui.BatchActionBar
import com.oentap.ledger.ui.GlassPage
import com.oentap.ledger.ui.LedgerNotice
import com.oentap.ledger.ui.PickerPanel
import com.oentap.ledger.ui.showLedgerPicker
import com.oentap.ledger.widget.EmptyView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 三种回收站共用选择、确认和提交逻辑。选中项以数据库 ID 跟随列表更新。 */
abstract class RecycleListPage<T>(
    private val pageTitle: Int,
    private val itemUnit: String,
    private val itemId: (T) -> Long
) : GlassPage() {
    protected val database by lazy { AppDatabase.get(this) }
    private var rows by mutableStateOf<List<T>?>(null)
    private val selected = mutableStateSetOf<Long>()
    private var confirming = false
    private var busy by mutableStateOf(false)
    private var revision by mutableIntStateOf(0)

    protected abstract suspend fun load()
    protected abstract suspend fun applySelection(ids: Set<Long>, restore: Boolean)

    @Composable
    protected abstract fun RowContent(item: T)

    protected fun submit(items: List<T>) {
        if (selected.isNotEmpty()) selected.retainAll(items.mapTo(HashSet(), itemId))
        rows = items
    }

    @Composable
    final override fun Content() {
        LaunchedEffect(revision) { load() }
        BackHandler(enabled = busy || selected.isNotEmpty()) { if (!busy) selected.clear() }
        val list = rows
        Page(getString(pageTitle), bottomBar = {
            if (!list.isNullOrEmpty()) {
                Box(Modifier.fillMaxWidth().background(MiuixTheme.colorScheme.surface).navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp)) {
                    if (busy) {
                        Text("正在处理…", Modifier.align(Alignment.Center).padding(vertical = 16.dp))
                    } else {
                        BatchActionBar(
                            count = selected.size,
                            total = list.size,
                            countLabel = "已选 ${selected.size} / ${list.size}",
                            actions = listOf(
                                BatchAction(getString(R.string.recycle_rollback), R.drawable.ot_cycle) { confirm(true) },
                                BatchAction(getString(R.string.recycle_delete), R.drawable.ot_trash, destructive = true) { confirm(false) }
                            ),
                            onSelectAll = { all ->
                                if (all) selected.addAll(list.map(itemId)) else selected.clear()
                            },
                            onCancel = { if (selected.isEmpty()) finish() else selected.clear() }
                        )
                    }
                }
            }
        }) {
            if (list == null) return@Page
            if (list.isEmpty()) item {
                Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                    AndroidView(modifier = Modifier.fillMaxWidth(),
                        factory = { EmptyView(it).apply { setText(R.string.recycle_empty_tip) } })
                }
            }
            items(list, key = itemId) { item ->
                val id = itemId(item)
                val checked = id in selected
                val card = colorResource(R.color.settings_card)
                val fill = if (checked) lerp(card, MiuixTheme.colorScheme.primary, .14f) else card
                val toggle: () -> Unit = {
                    if (!busy && !selected.remove(id)) selected.add(id)
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)
                    .clip(RoundedCornerShape(20.dp)).background(fill)
                    .semantics { toggleableState = ToggleableState(checked) }
                    .combinedClickable(enabled = !busy, role = Role.Checkbox, onClick = toggle, onLongClick = toggle)
                    .heightIn(min = 64.dp).padding(start = 16.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Checkbox(state = ToggleableState(checked), onClick = null)
                    Box(Modifier.weight(1f)) { RowContent(item) }
                }
            }
        }
    }

    @Composable
    protected fun ItemName(name: String, summary: String? = null) {
        Column(Modifier.fillMaxWidth().padding(end = 16.dp, top = 14.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(name, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            if (!summary.isNullOrBlank()) Text(summary, fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }

    private fun confirm(restore: Boolean) {
        if (selected.isEmpty() || busy || confirming) return
        confirming = true
        val ids = selected.toSet()
        val action = if (restore) "还原" else getString(R.string.recycle_delete)
        val target = "${ids.size} $itemUnit"
        showLedgerPicker(onCancel = { confirming = false }) { close ->
            val dismiss = {
                confirming = false
                close()
            }
            PickerPanel("$action $target", dismiss) {
                LedgerNotice(
                    if (restore) "所选 $target 将回到原来的列表。" else "彻底删除后，这 $target 将无法恢复。",
                    icon = if (restore) R.drawable.ot_cycle else R.drawable.ot_trash,
                    error = !restore
                )
                val colors = if (restore) ButtonDefaults.textButtonColorsPrimary() else {
                    ButtonDefaults.textButtonColorsPrimary(
                        color = colorResource(R.color.md_theme_error),
                        textColor = colorResource(R.color.md_theme_onError)
                    )
                }
                TextButton(
                    text = "确认$action",
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = colors,
                    onClick = {
                        dismiss()
                        if (!busy && selected.size == ids.size && selected.containsAll(ids)) commit(ids, restore)
                    }
                )
            }
        }
    }

    private fun commit(ids: Set<Long>, restore: Boolean) {
        busy = true
        lifecycleScope.launch {
            try {
                database.withTransaction { applySelection(ids, restore) }
                rows = rows?.filterNot { itemId(it) in ids }
                selected.clear()
                extraToast(this@RecycleListPage, if (restore) R.string.recycle_rollback_success else R.string.recycle_delete_success)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                extraToast(this@RecycleListPage, "操作未完成，请核对列表后重试")
            } finally {
                busy = false
                revision++
            }
        }
    }
}
