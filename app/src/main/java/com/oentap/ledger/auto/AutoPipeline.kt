package com.oentap.ledger.auto

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.room.withTransaction
import com.google.gson.Gson
import com.oentap.ledger.R
import com.oentap.ledger.account.AccountRepository
import com.oentap.ledger.auto.data.AutoSettings
import com.oentap.ledger.auto.parser.AutoDraftModel
import com.oentap.ledger.auto.parser.PageText
import com.oentap.ledger.auto.parser.ParserModel
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.AutoDraftEntity
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.appwidget.AppWidgetRefresher
import com.oentap.ledger.detail.extra.ComboSplitter
import com.oentap.ledger.detail.extra.FeeSplitter
import com.oentap.ledger.extra.ExtraCurrencyTable
import com.oentap.ledger.main.entry.MultiAccountEntry
import com.oentap.ledger.sms.SmsAuto
import com.oentap.ledger.sms.SmsStore
import com.oentap.ledger.sms.SmsNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 自动记账落库管线：解析结果 → 确认面板（原版 AutoWidget）/ 直接入账 / 草稿箱。
 *
 * 原版是「无障碍服务识别 → 悬浮面板（AutoWidget）让用户确认 → 保存」，
 * 这里的默认链路与之对齐：
 * - 确认面板（settings.confirmPanel，默认开）：AutoMapper 先组装好明细预填面板，
 *   有悬浮窗权限走 WindowManager 悬浮面板，没有则用透明 Activity / 通知兜底，
 *   用户点「保存」才落库，点「忽略」不产生明细；
 * - 直接入账（关掉确认面板才走）：复用确认保存的事务，按账户页口径一次汇总余额；
 * - 待确认草稿（directSave=false）：整包解析结果写入 auto_draft，用户在草稿箱里确认。
 *
 * 首次识别和最终保存都查重，最终检查与落库处于同一事务。
 */
object AutoPipeline {

    private const val TAG = "XxAuto"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val submissionLock = Mutex()
    private val gson = Gson()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /** 页面、通知、短信共用一次提交顺序，查重与直接写入之间不允许插入另一来源。 */
    suspend fun <T> serializeSubmission(block: suspend () -> T): T =
        submissionLock.withLock { block() }

    /**
     * 提交一次识别结果（无障碍 / 通知 / 草稿确认后都可复用）。
     *
     * @param packageName 来源包名，用于草稿箱展示与渠道名
     */
    fun submit(context: Context, model: ParserModel, packageName: String) {
        val app = context.applicationContext
        if (model.entity.amount <= 0.0) return
        scope.launch {
            try {
                // 同一笔支付可能同时由页面与通知触发，查重和写入按顺序执行。
                if (AutoSettings.get(app).enabled) process(app, model, packageName)
            } catch (e: Exception) {
                Log.w(TAG, "自动记账处理失败", e)
            }
        }
    }

    suspend fun process(context: Context, model: ParserModel, packageName: String): Int = serializeSubmission {
        val settings = AutoSettings.get(context)
        val db = AppDatabase.get(context)
        val sms = packageName == SmsAuto.SOURCE
        val duplicateId = AutoDuplicates.find(context, model)
        if (duplicateId > 0) return@serializeSubmission repeat(context, model, packageName, duplicateId)
        if (sms && smsDraft(context, model) != null) {
            SmsStore.handled(context, model, 0L)
            return@serializeSubmission SmsAuto.RESULT_DRAFT
        }
        if (settings.confirmPanel) {
            AutoConfirmHost.show(context, model, packageName)
            return@serializeSubmission SmsAuto.RESULT_PANEL
        }
        val mapper = AutoMapper(context, db, settings)
        val entity = if (settings.directSave) mapper.buildEntity(model) else null
        if (entity == null || !mapper.isReadyToSave(entity, model)) {
            saveDraft(context, model, packageName, notify = !sms)
            return@serializeSubmission SmsAuto.RESULT_DRAFT
        }
        val result = commit(context, model, entity, emptyList())
        if (result.duplicateId > 0) return@serializeSubmission repeat(context, model, packageName, result.duplicateId)
        if (!sms) toast(context, buildSavedText(context, entity))
        SmsAuto.RESULT_SAVED
    }

    private suspend fun repeat(context: Context, model: ParserModel, pkg: String, id: Long): Int {
        SmsStore.handled(context, model, id)
        if (AutoSettings.get(context).showRepeat) {
            AutoConfirmHost.show(context, model, pkg, id)
            return SmsAuto.RESULT_PANEL
        }
        toast(context, context.getString(R.string.auto_tip_already_add))
        return SmsAuto.RESULT_DUPLICATE
    }

    data class SaveResult(val id: Long = 0, val duplicateId: Long = 0)

    suspend fun saveConfirmed(
        context: Context, model: ParserModel, entity: DetailEntity, multi: List<MultiAccountEntry>
    ): SaveResult = serializeSubmission {
        val result = commit(context, model, entity, multi)
        if (result.id > 0) toast(context, buildSavedText(context, entity))
        result
    }

    private suspend fun commit(
        context: Context, model: ParserModel, entity: DetailEntity, multi: List<MultiAccountEntry>
    ): SaveResult {
        val db = AppDatabase.get(context)
        val mapper = AutoMapper(context, db, AutoSettings.get(context))
        val result = db.withTransaction {
            if (model.draftId > 0L) checkNotNull(db.autoDao().draft(model.draftId))
            val selected = checkNotNull(mapper.restoreSelection(entity, model, multi))
            val duplicate = AutoDuplicates.find(context, model, chosen = selected)
            if (duplicate > 0 && duplicate != model.acceptedDuplicateId) {
                SmsStore.handled(context, model, duplicate)
                return@withTransaction SaveResult(duplicateId = duplicate)
            }
            val touched = mutableSetOf<Long>()
            model.replaceVersions?.let { versions ->
                val rows = AutoDuplicates.replaceableRows(db, model.acceptedDuplicateId)
                check(rows.isNotEmpty() && rows.all { it.bookId == selected.bookId })
                check(rows.associate { it.id to it.lastUpdateTime } == versions)
                for (row in rows) {
                    db.detailDao().softDelete(row.id, System.currentTimeMillis())
                    touched.add(row.accountId)
                    touched.add(row.account2Id)
                }
            }
            val id = insertPayment(db, model, selected, multi, touched)
            check(id > 0)
            val accounts = AccountRepository(db)
            val balances = accounts.balances()
            for (accountId in touched.filter { it > 0 }) accounts.updateBalance(accountId, balances[accountId] ?: 0.0)
            db.accountDao().find(selected.accountId)?.let {
                db.accountDao().update(it.copy(recentUseData = System.currentTimeMillis()))
            }
            mapper.saveMappings(model, selected.copy(id = id), multi)
            SmsStore.handled(context, model, id, model.replaceVersions?.keys.orEmpty())
            if (model.draftId > 0L) db.autoDao().deleteDraft(model.draftId)
            SaveResult(id)
        }
        if (result.id > 0) {
            AppWidgetRefresher.refresh()
            if (model.smsId > 0) SmsNotifier.cancel(context)
        }
        return result
    }

    private suspend fun insertPayment(
        db: AppDatabase, model: ParserModel, row: DetailEntity,
        multi: List<MultiAccountEntry>, touched: MutableSet<Long>
    ): Long {
        val book = checkNotNull(db.accountBookDao().find(row.bookId))
        val rates = ExtraCurrencyTable.of(db, book.currency)
        check(rates.all().any { it.id == row.currency && it.rate > 0 })
        row.amount = rates.toBase(row.currencyAmount, row.currency)
        check(row.amount > 0 && row.amount.isFinite())
        val fee = if (row.detailType == DetailEntity.TYPE_TRANSFER) rates.toBase(model.handlingFee, row.currency) else 0.0
        val interest = if (row.detailType == DetailEntity.TYPE_BORROW && row.itemTypeName in listOf("还款", "收款")) {
            rates.toBase(model.interest, row.currency)
        } else 0.0
        if (multi.isNotEmpty()) {
            check(multi.size >= 2 && multi.all { it.amount > 0 && it.amount.isFinite() })
            check(kotlin.math.abs(ComboSplitter.sum(multi) - row.currencyAmount) < 0.005)
            check(multi.any { rates.toBase(it.amount, row.currency) >= maxOf(kotlin.math.abs(fee), interest) })
            var firstId = 0L
            touched += ComboSplitter.save(db, row, multi, fee, model.outIncludeHandlingFee, interest) { firstId = it }
            return firstId
        }
        val account = checkNotNull(db.accountDao().find(row.accountId))
        val second = if (row.account2Id > 0) db.accountDao().find(row.account2Id) else null
        val split = FeeSplitter.adjustAmounts(
            db, row.bookId, row.amount, row.currency, row.currencyAmount,
            rates.convert(row.currencyAmount, row.currency, account.currency),
            second?.let { rates.convert(row.currencyAmount, row.currency, it.currency) } ?: 0.0,
            row.accountId, row.account2Id, fee, model.outIncludeHandlingFee, interest
        )
        check(split[0] > 0)
        val main = row.copy(id = 0, linkId = 0, amount = split[0], currencyAmount = split[1],
            baseCurrency = book.currency, baseCurrencyAmount = split[0], accountAmount = split[2], accountAmount2 = split[3])
        main.id = db.detailDao().insert(main)
        FeeSplitter.createDerived(db, main, fee, interest)
        touched.add(row.accountId)
        touched.add(row.account2Id)
        return main.id
    }

    /** 识别结果 → JSON（确认面板传给悬浮窗 / 兜底页）。 */
    fun encodeModel(model: ParserModel): String = try {
        gson.toJson(model)
    } catch (e: Exception) {
        Log.w(TAG, "识别结果序列化失败", e)
        ""
    }

    /** JSON → 识别结果（异常/空数据返回 null，调用方走兜底）。 */
    fun decodeModel(json: String?): ParserModel? {
        if (json.isNullOrEmpty()) return null
        return try {
            val model = gson.fromJson(json, ParserModel::class.java)
            if (model == null || model.entity.amount <= 0.0) null else model
        } catch (e: Exception) {
            Log.w(TAG, "识别结果解析失败", e)
            null
        }
    }

    /** 再次暂存更新同一行。完成前保留原草稿，重复通知不会覆盖手工修改。 */
    suspend fun saveDraft(context: Context, model: ParserModel, packageName: String, notify: Boolean = true) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val dao = db.autoDao()
            val original = if (model.draftId > 0) checkNotNull(dao.draft(model.draftId)) else null
            val existing = original ?: dao.drafts().firstOrNull {
                val stored = decodeDraft(it)?.data ?: return@firstOrNull false
                AutoDuplicates.sameSource(stored, model)
            }
            if (existing == null || original != null || (model.selection != null && decodeDraft(existing)?.data?.selection == null)) {
                val selection = model.selection
                val parsed = model.entity
                val snapshot = AutoDraftModel(
                    amount = selection?.currencyAmount?.takeIf { it > 0 } ?: parsed.amount,
                    detailType = selection?.detailType ?: parsed.detailType,
                    time = selection?.time ?: parsed.time.takeIf { it > 0L } ?: System.currentTimeMillis(),
                    remark = selection?.remark ?: parsed.remark,
                    preferentialAmount = selection?.preferentialAmount ?: parsed.preferentialAmount,
                    data = model
                )
                val draft = AutoDraftEntity(id = existing?.id ?: 0L, time = snapshot.time,
                    model = gson.toJson(snapshot), packageName = packageName)
                if (existing == null) dao.insertDraft(draft) else dao.updateDraft(draft)
            }
            SmsStore.handled(context, model, 0L)
        }
        if (notify) toast(context, context.getString(R.string.auto_draft_save_success))
    }

    suspend fun openDraft(context: Context, draft: AutoDraftEntity): Boolean {
        val db = AppDatabase.get(context)
        val current = db.autoDao().draft(draft.id) ?: return false
        val model = decodeDraft(current)?.data ?: return false
        model.draftId = current.id
        model.acceptedDuplicateId = 0L
        model.replaceVersions = null
        val duplicate = AutoDuplicates.find(context, model)
        AutoConfirmHost.show(context, model, current.packageName.orEmpty(), duplicate)
        return true
    }

    private suspend fun smsDraft(context: Context, model: ParserModel): AutoDraftEntity? {
        if (model.smsId <= 0) return null
        return AppDatabase.get(context).autoDao().drafts().firstOrNull {
            val source = decodeDraft(it)?.data ?: return@firstOrNull false
            AutoDuplicates.sameSource(source, model)
        }
    }

    suspend fun openSmsDraft(context: Context, model: ParserModel): Boolean {
        val draft = smsDraft(context, model) ?: return false
        return openDraft(context, draft)
    }

    /** 解析草稿 JSON（坏数据返回 null，不影响列表）。 */
    fun decodeDraft(draft: AutoDraftEntity): AutoDraftModel? {
        val json = draft.model ?: return null
        return try {
            val model = gson.fromJson(json, AutoDraftModel::class.java) ?: return null
            val parser = model.data ?: return null
            if (parser.selection == null) parser.selection = model.selection
            if (parser.entity.amount <= 0.0) parser.entity.amount = model.amount
            if (parser.entity.time <= 0L) {
                parser.entity.time = if (model.time > 0L) model.time else draft.time
            }
            if (parser.entity.remark.isNullOrEmpty()) parser.entity.remark = model.remark
            if (parser.entity.preferentialAmount <= 0.0) {
                parser.entity.preferentialAmount = model.preferentialAmount
            }
            model
        } catch (e: Exception) {
            Log.w(TAG, "草稿数据解析失败", e)
            null
        }
    }

    /** 面板显示中，独立的后续账单进入草稿队列。 */
    fun archiveWhilePanelOpen(context: Context, model: ParserModel, packageName: String) {
        if (model.draftId > 0) return
        val app = context.applicationContext
        scope.launch {
            try {
                serializeSubmission {
                    val id = AutoDuplicates.find(app, model)
                    if (id > 0L) SmsStore.handled(app, model, id)
                    else saveDraft(app, model, packageName, notify = false)
                }
            } catch (e: Exception) {
                Log.w(TAG, "待确认账单存入草稿失败", e)
            }
        }
    }

    private fun buildSavedText(context: Context, entity: DetailEntity): String {
        val shop = entity.shopName ?: entity.remark ?: context.getString(R.string.auto_detail_list_title)
        val amount = PageText.round2(entity.amount)
        return "已自动记账：" + shop + "  " + amount
    }

    /** 主线程 toast（服务里调用也不会崩）。 */
    fun toast(context: Context, message: CharSequence?) {
        if (message.isNullOrEmpty()) return
        mainHandler.post {
            try {
                Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Log.w(TAG, "toast 失败", e)
            }
        }
    }
}
