package com.oentap.ledger.transfer.import

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.ImageView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.R
import com.oentap.ledger.account.AccountTypes
import com.oentap.ledger.core.util.AccountIconBinder
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.AccountEntity
import com.oentap.ledger.data.entity.AutoAccountMapEntity
import com.oentap.ledger.transfer.TransferUi
import com.oentap.ledger.ui.GlassPage
import com.oentap.ledger.ui.chooseOne
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** XLS 只在确认导入时创建所选明细用到的账户。 */
class ImportAccountActivity : GlassPage() {
    private val pending = ImportSession.get()
    private val autoCreate = pending?.result?.autoCreateAccounts == true
    private val names = pending?.result?.accounts.orEmpty().toList()
    private var accounts = emptyList<AccountEntity>()
    private val mapping = mutableStateMapOf<BillAccount, Long>()
    private val newTypes = mutableStateMapOf<BillAccount, Int>()
    private var ready by mutableStateOf(false)
    private var saving by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (pending == null) {
            finish()
            return
        }
        lifecycleScope.launch {
            val db = AppDatabase.get(this@ImportAccountActivity)
            accounts = db.accountDao().all()
            val ids = savedInstanceState?.getLongArray("mapping")
            val types = savedInstanceState?.getIntArray("types")
            names.forEachIndexed { index, key ->
                val choices = candidates(key)
                val selected = ids?.getOrNull(index)
                val matched = if (selected != null) choices.find { it.id == selected } else {
                    choices.find { it.name.trim() == key.name }
                }
                if (matched != null) {
                    mapping[key] = matched.id
                } else if (!autoCreate) {
                    val saved = runCatching { db.autoDao().accountMap(key.name) }.getOrNull()
                    if (saved != null && choices.any { it.id == saved.accountId }) mapping[key] = saved.accountId
                }
                types?.getOrNull(index)?.takeIf { it >= 0 }?.let { newTypes[key] = it }
            }
            ready = true
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (ready) {
            outState.putLongArray("mapping", LongArray(names.size) { mapping[names[it]] ?: 0L })
            outState.putIntArray("types", IntArray(names.size) { newTypes[names[it]] ?: -1 })
        }
        super.onSaveInstanceState(outState)
    }

    @Composable
    override fun Content() {
        val data = pending ?: return
        val colors = MiuixTheme.colorScheme
        val remaining = names.size - mapping.size
        val needsMapping = !autoCreate && remaining > 0
        val group = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
        BackHandler(enabled = saving) { }
        Page(getString(R.string.import_account), bottomBar = {
            if (ready) {
                Box(Modifier.background(colors.surface).navigationBarsPadding().padding(vertical = 10.dp)) {
                    TextButton(
                        text = when {
                            saving -> getString(R.string.import_tip_account_doing)
                            needsMapping -> "继续关联（剩 $remaining 个）"
                            else -> "下一步 · 预览 ${data.result.rows.size} 笔明细"
                        },
                        modifier = group,
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        enabled = !saving,
                        onClick = {
                            if (needsMapping) names.firstOrNull { it !in mapping }?.let(::pickAccount)
                            else save()
                        }
                    )
                }
            }
        }) {
            if (!ready) {
                item { Text(getString(R.string.loading), group.padding(12.dp), color = colors.onSurfaceVariantSummary) }
                return@Page
            }
            item {
                Card(group.padding(top = 8.dp, bottom = 10.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val accent = MiuixTheme.colorScheme.primary
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(painterResource(R.drawable.ot_book), null, Modifier.size(21.dp), tint = accent)
                            Text(data.options.bookName.ifBlank { getString(R.string.import_account_title, names.size) },
                                Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("已关联 ${mapping.size} / ${names.size}", fontSize = 14.sp,
                                color = accent, fontWeight = FontWeight.Medium)
                        }
                        if (remaining > 0) {
                            val hint = if (autoCreate) {
                                "剩余 $remaining 个账户中，仅新建所选明细用到的账户。"
                            } else "点按待关联的账户，选择对应的本地账户。"
                            Text(hint,
                                fontSize = 14.sp, lineHeight = 20.sp, color = colors.onSurfaceVariantSummary)
                        }
                    }
                }
            }
            items(names, key = { "${it.borrowTarget}:${it.name}" }) { key ->
                Card(group.padding(bottom = 8.dp)) {
                    AccountRow(key)
                }
            }
        }
    }

    @Composable
    private fun AccountRow(key: BillAccount) {
        val linkedId = mapping[key]
        val linked = accounts.firstOrNull { it.id == linkedId }
        val type = newTypes[key]
        val account = linked ?: remember(key, type) { if (autoCreate) key.suggestAccount(type) else null }
        val (label, tint) = when {
            linked != null -> "已关联" to colorResource(R.color.icon_type_green)
            account != null -> "将新建" to colorResource(R.color.md_theme_tertiary)
            else -> "待关联" to MiuixTheme.colorScheme.primary
        }
        val summary = if (account == null) "选择本地账户" else {
            val typeName = AccountTypes.nameOf(this, account.type)
            when {
                account.name.trim() != key.name -> account.name + " · " + typeName
                typeName == key.name -> null
                else -> typeName
            }
        }
        ArrowPreference(
            title = if (key.borrowTarget) getString(R.string.import_borrow_target, key.name) else key.name,
            summary = summary,
            startAction = {
                val icon = Modifier.padding(end = 6.dp).size(34.dp)
                if (account != null) {
                    AndroidView(factory = { ImageView(it) }, modifier = icon,
                        update = { AccountIconBinder.bind(it, account) })
                } else {
                    Icon(painterResource(R.drawable.ot_wallet), null,
                        icon.background(tint.copy(alpha = .12f), CircleShape).padding(6.dp), tint = tint)
                }
            },
            endActions = {
                Text(label, Modifier.padding(end = 6.dp).background(tint.copy(alpha = .12f), CircleShape)
                    .padding(horizontal = 8.dp, vertical = 4.dp), color = tint, fontSize = 13.sp,
                    fontWeight = FontWeight.Medium)
            },
            enabled = !saving,
            onClick = { pickAccount(key) }
        )
    }

    private fun candidates(key: BillAccount): List<AccountEntity> {
        if (!autoCreate) return accounts
        val bookId = requireNotNull(pending).options.bookId
        return accounts.filter { key.accepts(it, bookId) }
    }

    private fun pickAccount(key: BillAccount) {
        val choices = candidates(key)
        val labels = choices.map {
            val type = AccountTypes.nameOf(this, it.type)
            if (it.name == type) it.name else it.name + " · " + type
        }.toMutableList()
        val canCreate = autoCreate && choices.none { it.name.trim() == key.name }
        if (canCreate) {
            labels.add(getString(R.string.import_account_create))
            if (!key.borrowTarget) labels.add("指定新账户类型")
        }
        if (labels.isEmpty()) {
            TransferUi.toast(this, getString(R.string.account_empty_tip))
            return
        }
        val selected = when {
            key in mapping -> choices.indexOfFirst { it.id == mapping[key] }
            key in newTypes -> labels.lastIndex
            canCreate -> choices.size
            else -> -1
        }
        chooseOne(key.name, labels, selected) { which ->
            when {
                which < choices.size -> {
                    mapping[key] = choices[which].id
                    newTypes.remove(key)
                }
                which == choices.size -> {
                    mapping.remove(key)
                    newTypes.remove(key)
                }
                else -> {
                    val types = AccountTypes.names(this).take(AccountEntity.TYPE_BORROW)
                    chooseOne("新账户类型", types, newTypes[key] ?: key.suggestAccount().type) { type ->
                        mapping.remove(key)
                        newTypes[key] = type
                    }
                }
            }
        }
    }

    private fun save() {
        if (saving) return
        if (!autoCreate && names.any { it !in mapping }) {
            TransferUi.toast(this, getString(R.string.import_tip_account_null))
            return
        }
        val data = pending ?: return
        saving = true
        val options = data.options.copy(accountMap = mapping.toMap(), newAccountTypes = newTypes.toMap())
        ImportSession.put(data.copy(options = options))
        lifecycleScope.launch {
            if (!autoCreate) runCatching {
                val dao = AppDatabase.get(this@ImportAccountActivity).autoDao()
                val now = System.currentTimeMillis()
                options.accountMap.forEach { (key, id) ->
                    dao.saveAccountMap(AutoAccountMapEntity(text = key.name, accountId = id, useTime = now))
                }
            }
            ImportPreviewActivity.start(this@ImportAccountActivity)
            finish()
        }
    }

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, ImportAccountActivity::class.java)
            if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
