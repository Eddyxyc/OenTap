package com.oentap.ledger.app

import android.app.Application
import com.oentap.ledger.core.Settings
import com.oentap.ledger.transfer.webdav.WebDavConfig
import com.oentap.ledger.widget.AmountTextView
import kotlinx.coroutines.launch

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
        val settings = Settings.get(this)
        settings.applyNightMode()
        // 原版 BaseApplication 启动时把主题/字体/金额配色等读入全局开关
        com.oentap.ledger.core.widget.WidgetConfig.useSystemFont = settings.fontFollowSystem
        com.oentap.ledger.core.widget.WidgetConfig.expenseRed = settings.amountColorRed
        com.oentap.ledger.core.widget.WidgetConfig.hideAmount = settings.hideAmount
        AmountTextView.initFont(this)
        com.oentap.ledger.core.util.MemberNamesCache.refreshAsync(this)
        // 记账位置的地址文本（明细第二行「地址」用），与成员缓存同样启动时加载一次。
        com.oentap.ledger.core.util.LocationAddressCache.refreshAsync(this)
        com.oentap.ledger.core.util.AppLog.log(this, "App", "启动，版本 " + com.oentap.ledger.BuildConfig.VERSION_NAME)
        // 到期类提醒随设备重启/升级重排（原版 StartupActivity 里同样会重排）
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            // 小组件、手势锁等本次启动未访问的文件也在后台完成迁移。
            PreferenceFiles.names.forEach { PreferenceFiles.open(this@App, it) }
            try {
                WebDavConfig.migrateLegacy(this@App)
            } catch (e: Exception) {
                android.util.Log.w("UpgradeMigration", "云盘配置将在下次使用时重试迁移")
            }
            // 首次进程可能由小组件、后台任务或快捷指令启动。
            try {
                UpgradeMigration.runIfNeeded(this@App)
            } catch (e: Exception) {
                android.util.Log.w("UpgradeMigration", "启动页将重试升级检查", e)
            }
            try {
                com.oentap.ledger.setting.DueNotify.syncCredit(this@App)
                com.oentap.ledger.setting.DueNotify.syncBorrow(this@App)
            } catch (e: Exception) {
                android.util.Log.w("DueNotify", "sync failed", e)
            }
        }
    }

    companion object {
        lateinit var instance: App
            private set
    }
}
