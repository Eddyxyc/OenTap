package com.oentap.ledger.transfer.import

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.oentap.ledger.R
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.data.repo.LedgerRepository
import com.oentap.ledger.detail.DetailListActivity
import com.oentap.ledger.ui.GlassPage
import com.oentap.ledger.ui.LedgerAction
import com.oentap.ledger.ui.LedgerNotice
import com.oentap.ledger.ui.confirmWithOption
import com.oentap.ledger.ui.inputLedgerText
import com.oentap.ledger.ui.showLedgerActions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ImportManageActivity : GlassPage() {
    private var batches by mutableStateOf<List<ImportBatch>?>(null)
    private var saving by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)
    private var loadJob: Job? = null
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    override fun onResume() {
        super.onResume()
        if (!saving) reload()
    }

    @Composable
    override fun Content() {
        val colors = MiuixTheme.colorScheme
        val group = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 9.dp)
        val records = batches
        BackHandler(enabled = saving) { }
        Page(getString(R.string.import_manage)) {
            error?.let { message ->
                item { LedgerNotice(message, group, error = true, action = "刷新", onOpen = ::reload) }
            }
            if (saving) item { Text("正在更新…", group.padding(8.dp), color = colors.onSurfaceVariantSummary) }
            if (records.isNullOrEmpty() && error == null) {
                item {
                    Column(group.padding(top = 82.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(painterResource(R.drawable.ot_archive), null, Modifier.size(48.dp), tint = colors.onSurfaceVariantSummary)
                        Text(getString(if (records == null) R.string.loading else R.string.import_manage_empty),
                            color = colors.onSurfaceVariantSummary)
                    }
                }
            }
            items(records.orEmpty(), key = { it.id }) { batch ->
                Card(group) {
                    Row(Modifier.fillMaxWidth().padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).clickable(enabled = !saving, onClickLabel = "查看明细") { open(batch) }
                            .padding(start = 14.dp, top = 15.dp, bottom = 15.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SourceGlyph(ImportSource.fromName(batch.sourceName) ?: ImportSource.OTHER)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(batch.title, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(timeFormat.format(Date(batch.time)) + " · " + batch.count + " 笔",
                                    color = colors.onSurfaceVariantSummary, fontSize = 13.sp)
                            }
                        }
                        GlassIconButton(onClick = { if (!saving) options(batch) }) {
                            Icon(painterResource(R.drawable.ot_more), "更多操作", Modifier.size(22.dp), tint = colors.onSurface)
                        }
                    }
                }
            }
        }
    }

    private fun open(batch: ImportBatch) {
        DetailListActivity.startFiltered(this, DetailEntity.FROM_IMPORT, title = batch.title, crossBook = true,
            limit = 0, emptyTipRes = R.string.import_manage_empty, ids = batch.detailIds)
    }

    private fun options(batch: ImportBatch) {
        showLedgerActions(batch.title, listOf(
            LedgerAction("查看明细", R.drawable.ot_receipt) { open(batch) },
            LedgerAction(getString(R.string.action_rename), R.drawable.ot_edit) {
                inputLedgerText(getText(R.string.action_rename), batch.title, getText(R.string.common_error_name),
                    maxLength = 30) { name ->
                    if (name.isNotBlank()) update { ImportBatchStore.rename(applicationContext, batch.id, name) }
                }
            },
            LedgerAction(getString(R.string.import_manage_delete), R.drawable.ot_trash, destructive = true) {
                confirmWithOption(getString(R.string.import_manage_delete), getString(R.string.import_manage_delete_msg),
                    checked = true, positive = getString(R.string.action_delete),
                    message = batch.title + " · " + batch.count + " 笔。一起删除的明细无法恢复。") { deleteDetails ->
                    update { deleteBatch(batch, deleteDetails) }
                }
            }
        ), subtitle = timeFormat.format(Date(batch.time)) + " · " + batch.count + " 笔")
    }

    private fun reload() {
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            try {
                batches = withContext(Dispatchers.IO) { ImportBatchStore.list(applicationContext) }
                error = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "读取导入记录失败"
            }
        }
    }

    private fun update(change: suspend () -> Unit) {
        if (saving) return
        loadJob?.cancel()
        saving = true
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { change() }
                reload()
                loadJob?.join()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "更新导入记录失败"
            } finally {
                saving = false
            }
        }
    }

    private suspend fun deleteBatch(batch: ImportBatch, deleteDetails: Boolean) {
        val db = AppDatabase.get(applicationContext)
        db.withTransaction {
            if (deleteDetails) {
                val accounts = LinkedHashSet<Long>()
                batch.detailIds.forEach { id ->
                    val detail = db.detailDao().findById(id) ?: return@forEach
                    accounts.add(detail.accountId)
                    accounts.add(detail.account2Id)
                    db.detailDao().deleteForever(id)
                }
                val repository = LedgerRepository(db)
                accounts.filter { it > 0L }.forEach { repository.recomputeAccountBalance(it) }
            }
            ImportBatchStore.remove(applicationContext, batch.id)
        }
    }

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, ImportManageActivity::class.java)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
