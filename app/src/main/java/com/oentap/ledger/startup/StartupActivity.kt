package com.oentap.ledger.startup

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.oentap.ledger.R
import com.oentap.ledger.app.UpgradeMigration
import com.oentap.ledger.core.Settings
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.DefaultData
import com.oentap.ledger.main.MainActivity
import com.oentap.ledger.setting.GestureLockActivity
import com.oentap.ledger.setting.LockStore
import com.oentap.ledger.setting.PasswordActivity
import com.oentap.ledger.setting.PrivacySettingActivity
import com.oentap.ledger.transfer.import.repairImportedAccounts
import com.oentap.ledger.ui.showLedgerMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 启动页：初始化默认数据 / 当前账本，按需解锁，然后进入主框架。 */
class StartupActivity : AppCompatActivity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.oentap.ledger.core.util.FontScaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.startup_activity)
        prepareLedger()
    }

    private fun prepareLedger() {
        lifecycleScope.launch {
            try {
                val db = AppDatabase.get(applicationContext)
                DefaultData.initIfNeeded(db)
                UpgradeMigration.runIfNeeded(applicationContext)
                val settings = Settings.get(applicationContext)
                com.oentap.ledger.misc.CurrencySupport.ensureSeed(db, settings)
                if (settings.currentBookId == 0L) {
                    settings.currentBookId = db.accountBookDao().all().firstOrNull()?.id ?: 1L
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Startup", "账本初始化失败", e)
                showLedgerMessage(
                    getText(R.string.startup_storage_error),
                    getText(R.string.startup_storage_retry_hint),
                    positive = getText(R.string.startup_retry),
                    onCancel = { finish() },
                    onConfirm = { prepareLedger() }
                )
                return@launch
            }
            runCatching { repairImportedAccounts(AppDatabase.get(applicationContext)) }
            // 周期记账到期补齐（幂等，静默失败）
            runCatching { com.oentap.ledger.budget.cycle.CycleScheduler.executeAsync(applicationContext) }
            runCatching { com.oentap.ledger.detail.extra.CycleExtraScheduler.executeAsync(applicationContext) }
            runCatching { com.oentap.ledger.transfer.TransferEntry.setupAutoBackup(applicationContext) }
            // 原版启动升级 case23：已固定的「记一笔」快捷方式刷新 intent/图标（setting/recycle/j.java:710-722）
            runCatching { com.oentap.ledger.core.AppShortcuts.refreshPinned(applicationContext) }
            startLockOrMain()
        }
    }

    private fun startLockOrMain() {
        if (!PrivacySettingActivity.needsUnlock(this)) {
            goMain()
            return
        }
        if (LockStore.hasPassword(this)) {
            PasswordActivity.startVerify(this, REQ_UNLOCK)
        } else {
            startActivityForResult(
                Intent(this, GestureLockActivity::class.java)
                    .putExtra(GestureLockActivity.EXTRA_MODE, GestureLockActivity.MODE_VERIFY),
                REQ_UNLOCK
            )
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_UNLOCK) {
            if (resultCode == Activity.RESULT_OK) goMain() else finish()
        }
    }

    private fun goMain() {
        startActivity(Intent(this, MainActivity::class.java))
        val backup = intent.data
        if (intent.action == Intent.ACTION_VIEW && intent.type == "application/x-lch" && backup?.scheme == "content") {
            com.oentap.ledger.transfer.lch.LchImportActivity.start(this, backup)
        }
        finish()
    }

    private companion object {
        const val REQ_UNLOCK = 1001
    }
}
