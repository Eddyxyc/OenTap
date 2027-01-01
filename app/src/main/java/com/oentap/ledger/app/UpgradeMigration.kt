package com.oentap.ledger.app

import android.content.Context
import com.oentap.ledger.appwidget.AppWidgetRefresher
import com.oentap.ledger.appwidget.WidgetPrefs
import com.oentap.ledger.auto.data.AutoSettings
import com.oentap.ledger.core.Settings
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.setting.NotifyReminder
import com.oentap.ledger.transfer.backup.BackupScheduler
import com.oentap.ledger.transfer.import.ImportBatchStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 数据库和偏好在首次打开前迁移，这里处理依赖账本内容的设置和系统任务。 */
internal object UpgradeMigration {
    private const val PREFS = "oentap_upgrade"
    private const val VERSION_KEY = "storage_version"
    private const val VERSION = 2
    private val lock = Mutex()

    suspend fun runIfNeeded(context: Context) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        lock.withLock {
            val state = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (state.getInt(VERSION_KEY, 0) >= VERSION) return@withLock

            // 首装时 Application 可能先于启动页读到空库，等默认账本建好再重试。
            val db = AppDatabase.get(app)
            if (!repairSelections(app, db)) return@withLock
            ImportBatchStore.migrateLegacyIfNeeded(app, db)
            try {
                NotifyReminder.migrate(app)
                BackupScheduler.migrate(app)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("UpgradeMigration", "定时任务将在下次启动重试迁移", e)
                return@withLock
            }
            AppWidgetRefresher.refresh(app)
            check(state.edit().putInt(VERSION_KEY, VERSION).commit())
        }
    }

    /** 升级或恢复备份后，只修复已失效的引用。每项可重复执行，全部落盘后才能记版本。 */
    suspend fun repairSelections(context: Context, db: AppDatabase): Boolean {
        val books = db.accountBookDao().all().map { it.id }
        if (books.isEmpty()) return false

        val auto = AutoSettings.get(context)
        val accountId = auto.defaultAccountId
        val missingAccount = accountId > 0L && db.accountDao().find(accountId)?.isDelete != false

        Settings.get(context).ensureCurrentBook(books)
        auto.repairSelections(books, if (missingAccount) accountId else null)
        WidgetPrefs.repairBook(context, books)
        return true
    }
}
