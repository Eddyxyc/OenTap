package com.oentap.ledger.transfer.backup

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.annotations.SerializedName
import com.oentap.ledger.app.LegacyNames
import com.oentap.ledger.app.PreferenceFiles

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
 * WebDAV 凭据、应用锁、目录授权、小组件跨天记录和待确认草稿仅保存在当前设备。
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
        Spec(PreferenceFiles.SETTINGS),
        Spec(PreferenceFiles.AUTO, excludedKeys = autoExcludedKeys),
        Spec(PreferenceFiles.CHART),
        Spec(PreferenceFiles.EXTRA),
        Spec(PreferenceFiles.SETTING_EXTRAS),
        Spec("detail_create"),
        Spec("detail_actions"),
        Spec("search_history"),
        Spec(PreferenceFiles.APP_WIDGET),
        Spec(PreferenceFiles.WIDGET_CONFIG),
        Spec(PreferenceFiles.TRANSFER, includedKeys = transferKeys)
    )

    /** 只接收备份白名单内的配置，两种名称同时存在时采用新版。 */
    fun normalize(preferences: List<BackupPreference>): List<BackupPreference> {
        val incoming = preferences.associateBy { it.name }
        return specs.mapNotNull { spec ->
            incoming[spec.name] ?: if (spec.name in PreferenceFiles.names) {
                incoming[LegacyNames.previous(spec.name)]?.copy(name = spec.name)
            } else null
        }
    }

    fun capture(context: Context): List<BackupPreference> = specs.mapNotNull { spec ->
        val all = PreferenceFiles.open(context, spec.name).all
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
            val prefs = PreferenceFiles.open(context, spec.name)
            val editor = prefs.edit()
            prefs.all.keys.filter { spec.allows(it) }.forEach { editor.remove(it) }
            incoming[spec.name]?.entries
                ?.filter { spec.allows(it.key) }
                ?.forEach { applyEntry(editor, it) }
            editor.commit()
        }
    }
}
