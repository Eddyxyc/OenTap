package com.oentap.ledger.app

import android.content.Context
import android.content.SharedPreferences
import java.io.File

/** 普通偏好文件。WebDAV 的加密数据需要用原文件名解密，由 SecureStore 单独迁移。 */
internal object PreferenceFiles {
    const val SETTINGS = "oentap_settings"
    const val AUTO = "oentap_auto"
    const val CHART = "oentap_chart"
    const val EXTRA = "oentap_extra"
    const val SETTING_EXTRAS = "oentap_setting_extras"
    const val APP_WIDGET = "oentap_app_widget"
    const val WIDGET_CONFIG = "oentap_widget_config"
    const val TRANSFER = "oentap_transfer"
    const val WIDGET = "oentap_widget"
    const val LOCK = "oentap_lock"

    val names = setOf(SETTINGS, AUTO, CHART, EXTRA, SETTING_EXTRAS, APP_WIDGET, WIDGET_CONFIG, TRANSFER, WIDGET, LOCK)

    // 同一进程内所有入口使用同一个文件。若移动失败，继续用原文件，下次进程启动时重试。
    private val activeNames = mutableMapOf<String, String>()

    @Synchronized
    fun open(context: Context, name: String): SharedPreferences {
        val app = context.applicationContext
        val active = activeNames.getOrPut(name) {
            if (name in names) migrateFile(File(app.dataDir, "shared_prefs"), name) else name
        }
        return app.getSharedPreferences(active, Context.MODE_PRIVATE)
    }

    /** 在 Android 缓存 SharedPreferences 之前做同目录原子改名，兼容上次写入中断的 .bak。 */
    internal fun migrateFile(directory: File, name: String): String {
        val destination = File(directory, "$name.xml")
        if (destination.exists() || File(directory, "$name.xml.bak").exists()) return name
        val previous = LegacyNames.previous(name)
        val source = File(directory, "$previous.xml")
        val backup = File(directory, "$previous.xml.bak")
        val current = if (backup.exists()) backup else source
        if (!current.exists()) return name
        if (!current.renameTo(destination)) return previous
        if (current == backup) source.delete()
        return name
    }
}
