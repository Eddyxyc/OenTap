package com.oentap.ledger.transfer.backup

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.annotations.SerializedName

/** v9 首批本地压缩包曾写入短字段名。读取兼容两种格式，导出使用固定名称。 */
data class BackupPreference(
    @SerializedName(value = "name", alternate = ["a"])
    val name: String = "",
    @SerializedName(value = "entries", alternate = ["b"])
    val entries: List<BackupPreferenceEntry> = emptyList()
)

data class BackupPreferenceEntry(
    @SerializedName(value = "key", alternate = ["a"])
    val key: String = "",
    /** boolean / int / long / float / string / string_set */
    @SerializedName(value = "type", alternate = ["b"])
    val type: String = "",
    @SerializedName(value = "value", alternate = ["c"])
    val value: String? = null,
    @SerializedName(value = "strings", alternate = ["d"])
    val strings: List<String>? = null
)

/**
 * 一点记自己的 SharedPreferences 用户数据备份规则。
 *
 * 只备份用户可迁移的数据；设备绑定或敏感信息明确排除：
 * - xxjz_webdav：WebDAV 密码由 Android Keystore 加密，换机不可解密，也不应随备份扩散；
 * - xxjz_lock：应用锁密码/手势，恢复旧锁可能把用户锁在门外；
 * - xxjz_widget：小组件只在跨天时记录的 last_day，属于瞬时状态；
 * - xxjz_transfer 中的目录 URI、上次备份/导入/导出路径与时间：属于当前设备的环境状态；
 * - xxjz_auto 中的待确认草稿与通知权限申请标记：属于瞬时/设备状态。
 */
internal object BackupPrefs {

    private val transferKeys = setOf(
        "export_format", "export_config", "export_img_mode",
        "import_check_duplicate", "import_only_speeding_income", "import_last_source", "import_batches",
        "auto_backup", "backup_hour", "backup_device_name", "backup_max_count",
        "quick_sync", "auto_backup_web", "auto_backup_web_wifi", "backup_auto_manage"
    )

    private val autoExcludedKeys = setOf(
        "auto_pending_confirm",
        "auto_pending_confirm_package",
        "auto_pending_existing_id",
        "auto_requested_notifications"
    )

    data class Spec(
        val name: String,
        val includedKeys: Set<String>? = null,
        val excludedKeys: Set<String> = emptySet()
    ) {
        fun allows(key: String): Boolean =
            (includedKeys == null || key in includedKeys) && key !in excludedKeys
    }

    /** 新增偏好文件时在这里登记；v9 备份开始按白名单保存。 */
    val specs: List<Spec> = listOf(
        Spec("xxjz_settings"),
        Spec("xxjz_auto", excludedKeys = autoExcludedKeys),
        Spec("xxjz_chart"),
        Spec("xxjz_extra"),
        Spec("xxjz_setting_extras"),
        Spec("detail_create"),
        Spec("detail_actions"),
        Spec("search_history"),
        Spec("xxjz_app_widget"),
        Spec("xxjz_widget_config"),
        Spec("xxjz_transfer", includedKeys = transferKeys)
    )

    fun capture(context: Context): List<BackupPreference> = specs.mapNotNull { spec ->
        val all = context.applicationContext
            .getSharedPreferences(spec.name, Context.MODE_PRIVATE).all
        val entries = encodeEntries(all, spec)
        if (entries.isEmpty()) null else BackupPreference(spec.name, entries)
    }

    /** 纯函数：把 SharedPreferences.all 中允许的键编码成稳定的列表，便于单测。 */
    fun encodeEntries(values: Map<String, *>, spec: Spec): List<BackupPreferenceEntry> =
        values.entries.asSequence()
            .filter { spec.allows(it.key) }
            .mapNotNull { (key, raw) ->
                when (raw) {
                    null -> null
                    is Boolean -> BackupPreferenceEntry(key, "boolean", raw.toString())
                    is Int -> BackupPreferenceEntry(key, "int", raw.toString())
                    is Long -> BackupPreferenceEntry(key, "long", raw.toString())
                    is Float -> BackupPreferenceEntry(key, "float", raw.toString())
                    is String -> BackupPreferenceEntry(key, "string", raw)
                    is Set<*> -> BackupPreferenceEntry(
                        key, "string_set", strings = raw.filterIsInstance<String>().sorted()
                    )
                    else -> null
                }
            }
            .sortedBy { it.key }
            .toList()

    /** 纯函数：校验并还原每条偏好；未知类型/非法数值不会写坏系统。 */
    @Suppress("UNCHECKED_CAST")
    fun applyEntry(editor: SharedPreferences.Editor, entry: BackupPreferenceEntry) {
        when (entry.type) {
            "boolean" -> entry.value?.toBooleanStrictOrNull()?.let { editor.putBoolean(entry.key, it) }
            "int" -> entry.value?.toIntOrNull()?.let { editor.putInt(entry.key, it) }
            "long" -> entry.value?.toLongOrNull()?.let { editor.putLong(entry.key, it) }
            "float" -> entry.value?.toFloatOrNull()?.takeIf { it.isFinite() }?.let { editor.putFloat(entry.key, it) }
            "string" -> editor.putString(entry.key, entry.value ?: "")
            "string_set" -> editor.putStringSet(entry.key, (entry.strings ?: emptyList()).toSet())
        }
    }

    /** v9 备份按白名单精确恢复：允许的键先清空再写入，白名单外的设备/敏感键保持不动。 */
    fun restore(context: Context, preferences: List<BackupPreference>) {
        val incoming = preferences.associateBy { it.name }
        for (spec in specs) {
            val prefs = context.applicationContext
                .getSharedPreferences(spec.name, Context.MODE_PRIVATE)
            val editor = prefs.edit()
            prefs.all.keys.filter { spec.allows(it) }.forEach { editor.remove(it) }
            incoming[spec.name]?.entries
                ?.filter { spec.allows(it.key) }
                ?.forEach { applyEntry(editor, it) }
            editor.commit()
        }
    }
}
