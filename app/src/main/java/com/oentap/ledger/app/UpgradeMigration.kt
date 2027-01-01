package com.oentap.ledger.app

import android.content.Context
import com.oentap.ledger.appwidget.AppWidgetRefresher
import com.oentap.ledger.appwidget.WidgetPrefs
import com.oentap.ledger.auto.data.AutoSettings
import com.oentap.ledger.core.Settings
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.setting.NotifyReminder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 同包名覆盖升级。原库、偏好和 Keystore 均原位使用，版本标记只属于本机。 */
internal object UpgradeMigration {
    private const val PREFS = "oentap_upgrade"
    private const val VERSION_KEY = "storage_version"
    private const val VERSION = 1
    private val lock = Mutex()

    suspend fun runIfNeeded(context: Context) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        lock.withLock {
            val state = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (state.getInt(VERSION_KEY, 0) >= VERSION) return@withLock

            // 首装时 Application 可能先于启动页读到空库，等默认账本建好再重试。
            if (!repairSelections(app, AppDatabase.get(app))) return@withLock
            NotifyReminder.sync(app)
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
