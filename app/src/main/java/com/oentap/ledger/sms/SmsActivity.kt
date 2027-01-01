package com.oentap.ledger.sms

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.oentap.ledger.R
import com.oentap.ledger.auto.AutoDuplicates
import com.oentap.ledger.auto.AutoPipeline
import com.oentap.ledger.auto.AutoSettingActivity
import com.oentap.ledger.auto.data.AutoSettings
import com.oentap.ledger.auto.parser.ParserModel
import com.oentap.ledger.core.util.AmountUtils
import com.oentap.ledger.core.util.DateUtils
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.main.entry.DetailCreateActivity
import com.oentap.ledger.ui.GlassPage
import com.oentap.ledger.ui.PickerLink
import com.oentap.ledger.ui.PickerPanel
import com.oentap.ledger.ui.PickerSearch
import com.oentap.ledger.ui.showLedgerMessage
import com.oentap.ledger.ui.showLedgerPicker
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

class SmsActivity : GlassPage() {
    private var records by mutableStateOf<List<SmsRecord>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        var pendingSmsId = if (savedInstanceState == null) intent.getLongExtra(EXTRA_SMS_ID, 0L) else 0L
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SmsStore.changes(this@SmsActivity).collect { rows ->
                    records = rows
                    if (pendingSmsId > 0L) {
                        rows.firstOrNull { it.id == pendingSmsId }?.let(::onItemClick)
                        pendingSmsId = 0L
                    }
                }
            }
        }
    }

    @Composable
    override fun Content() {
        val rows = records
        val colors = MiuixTheme.colorScheme
        var query by rememberSaveable { mutableStateOf("") }
        val term = query.trim()
        val visible = remember(rows, term) {
            if (term.isEmpty()) rows.orEmpty() else rows.orEmpty().filter {
                it.content.contains(term, true) || it.address?.contains(term) == true ||
                    it.channel?.contains(term, true) == true
            }
        }
        Page(stringResource(R.string.sms_list_title), actions = {
            if (!rows.isNullOrEmpty()) {
                if (term.isEmpty()) {
                    GlassIconButton(onClick = ::confirmClearAll) {
                        Icon(painterResource(R.drawable.ot_trash), "清空短信记录", Modifier.size(22.dp), tint = colors.onSurface)
                    }
                }
                GlassIconButton(onClick = ::showAddDialog) {
                    Icon(painterResource(R.drawable.ot_add), getString(R.string.sms_add_title), Modifier.size(25.dp), tint = colors.primary)
                }
            }
        }) {
            if (rows == null) return@Page
            if (rows.isEmpty()) {
                item {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 68.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(64.dp).background(colors.primary.copy(.1f), CircleShape), Alignment.Center) {
                            Icon(painterResource(R.drawable.ot_chat), null, Modifier.size(32.dp), tint = colors.primary)
                        }
                        Text(stringResource(R.string.sms_list_empty), fontSize = 18.sp, fontWeight = FontWeight.Medium)
                        Text("粘贴银行交易短信，识别金额和收支类型。", color = colors.onSurfaceVariantSummary, fontSize = 14.sp)
                        TextButton(text = getString(R.string.sms_add_title), onClick = ::showAddDialog,
                            modifier = Modifier.padding(top = 6.dp), colors = ButtonDefaults.textButtonColorsPrimary())
                    }
                }
                return@Page
            }
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 6.dp)) {
                    PickerSearch("短信内容或号码", query) { query = it }
                    val pending = rows.count { !it.read }
                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        val summary = when {
                            term.isNotEmpty() -> if (visible.isEmpty()) "没有匹配的短信" else "找到 ${visible.size} 条短信"
                            pending > 0 -> "待处理 $pending 条"
                            else -> "全部已处理"
                        }
                        Text(summary, Modifier.weight(1f), fontSize = 15.sp, color = colors.onSurfaceVariantSummary)
                        if (pending > 0 && term.isEmpty()) PickerLink(getString(R.string.auto_draft_read_all), ::markAllRead)
                    }
                }
            }
            items(visible) { record ->
                Card(Modifier.padding(horizontal = 12.dp, vertical = 5.dp)) {
                    SmsItem(record, { onItemClick(record) }, { confirmDelete(record) })
                }
            }
        }
    }

    private fun markAllRead() {
        lifecycleScope.launch {
            SmsStore.markAllRead(this@SmsActivity)
        }
    }

    // ---- 点击：解析入账 ----

    private fun onItemClick(record: SmsRecord) {
        lifecycleScope.launch {
            val model = SmsStore.parse(record)
            if (model == null || !model.isValid()) {
                if (record.detailId > 0L &&
                    AppDatabase.get(this@SmsActivity).detailDao().findById(record.detailId)?.isDelete == false) {
                    DetailCreateActivity.startEdit(this@SmsActivity, record.detailId)
                    return@launch
                }
                showParseFailureDialog(record)
                return@launch
            }
            presentParsed(record, model)
        }
    }

    /**
     * 解析成功后：原版行为是弹确认面板（命中重复账单时进入「该账单已添加」模式），
     * 关掉确认面板时用本地确认弹窗兜底。
     */
    private suspend fun presentParsed(record: SmsRecord, model: ParserModel) {
        val settings = AutoSettings.get(this)
        if (AutoPipeline.openSmsDraft(this, model)) return
        val duplicateId = AutoDuplicates.find(this, model)
        if (duplicateId > 0L) {
            SmsStore.handled(this, model, duplicateId)
            // 原版 j0.java：showRepeat 开 → 面板「已添加」；关 → 只提示
            if (!settings.showRepeat) {
                toast(getString(R.string.auto_tip_already_add))
                return
            }
            SmsAuto.showPanel(this, model, duplicateId)
            return
        }
        if (settings.confirmPanel) {
            SmsAuto.showPanel(this, model)
        } else {
            showEntryDialog(record, model)
        }
    }

    /** 关闭确认面板时的本地确认弹窗。 */
    private fun showEntryDialog(record: SmsRecord, model: ParserModel) {
        val typeName = when (model.entity.detailType) {
            DETAIL_TYPE_INCOME -> getString(R.string.income)
            DETAIL_TYPE_TRANSFER -> getString(R.string.transfer)
            else -> getString(R.string.speeding)
        }
        val message = buildString {
            append(typeName)
            append("  ").append(model.currencyCode?.plus(" ") ?: "¥")
            append(AmountUtils.plain(model.entity.amount))
            model.channel?.takeIf { it.isNotEmpty() }?.let { append("\n").append(it) }
            model.shop?.takeIf { it.isNotEmpty() && it != model.channel }?.let { append("\n").append(it) }
            append("\n\n")
            append(record.content)
        }
        showLedgerMessage(getText(R.string.sms_confirm), message,
            getText(R.string.sms_confirm)) { submit(model) }
    }

    private fun submit(model: ParserModel) {
        lifecycleScope.launch {
            when (SmsAuto.submit(this@SmsActivity, model)) {
                SmsAuto.RESULT_SAVED -> toast("已记账")
                SmsAuto.RESULT_DRAFT -> toast(getString(R.string.auto_draft_save_success))
                SmsAuto.RESULT_DUPLICATE -> toast(getString(R.string.auto_tip_already_add))
                SmsAuto.RESULT_PANEL -> Unit
                else -> showMissingSettingDialog()
            }
        }
    }

    private fun showMissingSettingDialog() {
        showLedgerMessage("账单未保存", "请检查「自动记账」里的默认类别和默认账户，再打开这条短信重试。",
            "自动记账设置") {
            AutoSettingActivity.start(this@SmsActivity)
        }
    }

    private fun showParseFailureDialog(record: SmsRecord) {
        val message = getString(R.string.sms_fail_msg, record.timeLabel())
        showLedgerMessage(getText(R.string.sms_fail_title), message, "手动记账",
            other = if (record.read) null else "标为已处理",
            onOther = {
                lifecycleScope.launch { SmsStore.markHandled(this@SmsActivity, record.id, record.time) }
            }) {
            DetailCreateActivity.startAt(this, record.time, smsId = record.id)
        }
    }

    private fun showAddDialog() {
        showLedgerPicker { close ->
            var body by remember { mutableStateOf("") }
            val colors = MiuixTheme.colorScheme
            PickerPanel(getString(R.string.sms_add_title), close) {
                BasicTextField(value = body, onValueChange = { body = it }, minLines = 4, maxLines = 8,
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false)
                        .background(colors.surfaceContainer, RoundedCornerShape(18.dp)).padding(16.dp),
                    textStyle = TextStyle(color = colors.onSurface, fontSize = 16.sp, lineHeight = 23.sp),
                    cursorBrush = SolidColor(colors.primary), decorationBox = { field ->
                        Box {
                            if (body.isEmpty()) Text(getString(R.string.sms_add_msg), color = colors.onSurfaceVariantSummary)
                            field()
                        }
                    })
                TextButton(text = "识别短信", modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    enabled = body.isNotBlank(), colors = ButtonDefaults.textButtonColorsPrimary(), onClick = {
                        val content = body.trim()
                        close()
                        lifecycleScope.launch {
                            val record = SmsStore.add(this@SmsActivity, content, System.currentTimeMillis(),
                                applyFilter = false) ?: return@launch
                            onItemClick(record)
                        }
                    })
            }
        }
    }

    private fun confirmDelete(record: SmsRecord) {
        showLedgerMessage(getText(R.string.action_delete), getText(R.string.sms_delete), getText(R.string.action_delete)) {
            lifecycleScope.launch {
                SmsStore.delete(this@SmsActivity, record.id)
            }
        }
    }

    private fun confirmClearAll() {
        if (records.isNullOrEmpty()) {
            toast(getString(R.string.sms_list_empty))
            return
        }
        showLedgerMessage("清空短信记录", getText(R.string.sms_delete_all_msg), getText(R.string.sms_delete_all)) {
            lifecycleScope.launch {
                SmsStore.clear(this@SmsActivity)
            }
        }
    }

    private fun toast(message: CharSequence?) {
        if (message.isNullOrEmpty()) return
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {

        private const val DETAIL_TYPE_INCOME = 1

        private const val DETAIL_TYPE_TRANSFER = 2

        /** 通知点进来时携带的短信 id（原版 SmsDialogReceiver 的 "init" extra）。 */
        const val EXTRA_SMS_ID = "init"

        /** 自动记账页和短信快捷方式共用入口。 */
        fun start(context: Context, smsId: Long = 0L) {
            val intent = Intent(context, SmsActivity::class.java)
            if (smsId > 0L) intent.putExtra(EXTRA_SMS_ID, smsId)
            if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}

private fun SmsRecord.timeLabel() = DateUtils.relativeDay(time) + " " + DateUtils.timeOfDay(time)

@Composable
private fun SmsItem(record: SmsRecord, onOpen: () -> Unit, onDelete: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val source = record.channel?.takeIf { it.isNotBlank() } ?: record.address?.takeIf { it.isNotBlank() } ?: "交易短信"
    val address = record.address?.takeIf { it.isNotBlank() && it != source }
    Column(Modifier.fillMaxWidth().combinedClickable(onClick = onOpen, onLongClick = onDelete,
        onLongClickLabel = "删除短信记录").padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(source, Modifier.weight(1f), fontWeight = FontWeight.Medium, maxLines = 1,
                overflow = TextOverflow.Ellipsis, fontSize = 16.sp)
            val state = when {
                record.detailId > 0L -> "已记账"
                record.read -> "已处理"
                else -> "待处理"
            }
            val tint = if (record.read) colors.onSurfaceVariantSummary else colors.primary
            Text(state, Modifier.background(tint.copy(.1f), CircleShape).padding(horizontal = 9.dp, vertical = 3.dp),
                fontSize = 12.sp, color = tint)
        }
        Text(record.content, color = if (record.read) colors.onSurfaceVariantSummary else colors.onSurface,
            fontSize = 15.sp, lineHeight = 22.sp)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(listOfNotNull(address, record.timeLabel()).joinToString(" · "), Modifier.weight(1f),
                color = colors.onSurfaceVariantSummary, fontSize = 13.sp)
            when (record.parseState) {
                SmsStore.PARSE_OK -> {
                    val type = when (record.detailType) {
                        1 -> R.string.income
                        2 -> R.string.transfer
                        else -> R.string.speeding
                    }
                    val currency = record.currencyCode?.takeIf { it.isNotBlank() }?.plus(" ") ?: "¥"
                    Text(stringResource(type) + " " + currency + AmountUtils.plain(record.amount),
                        fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
                SmsStore.PARSE_FAIL -> Text(if (record.detailId > 0L) "手动记账" else "未识别",
                    color = colors.onSurfaceVariantSummary, fontSize = 13.sp)
            }
        }
    }
}
