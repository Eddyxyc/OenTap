package com.oentap.ledger.app

import com.oentap.ledger.BuildConfig

/** 旧版用同一标识命名本机文件、系统任务和导入来源。新写入统一使用一点记名称。 */
internal object LegacyNames {
    val XLS_SOURCE = BuildConfig.LEGACY_SCHEME.uppercase()
    const val DATABASE = BuildConfig.LEGACY_SCHEME + ".db"

    fun previous(currentName: String): String {
        require(currentName.startsWith("oentap_"))
        return BuildConfig.LEGACY_SCHEME + currentName.removePrefix("oentap")
    }
}
