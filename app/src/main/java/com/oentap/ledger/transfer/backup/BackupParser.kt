package com.oentap.ledger.transfer.backup

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/** 自有备份 data.json 的解析与版本校验（纯 JVM，可单测）。 */
internal object BackupParser {
    const val ENTRY_DATA = "data.json"

    fun parse(bytes: ByteArray, gson: Gson): BackupSnapshot {
        val text = if (isZip(bytes)) readZipData(bytes) else bytes.toString(Charsets.UTF_8)
        val parsed = try {
            JsonParser.parseString(text)
        } catch (e: Exception) {
            null
        }
        if (parsed == null || !parsed.isJsonObject) throw IllegalStateException("不是有效的备份文件")
        val root = parsed.asJsonObject
        val format = root.get("format")?.takeIf { it.isJsonPrimitive }?.asString
        if (format != BackupSnapshot.FORMAT) {
            throw IllegalStateException("不是一点记的备份文件")
        }
        val versionElement = root.get("version")
        val version = versionElement
            ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
            ?.asInt ?: throw IllegalStateException("备份文件缺少版本信息，无法恢复")
        if (version > BackupSnapshot.VERSION) {
            throw IllegalStateException("备份文件版本高于当前应用版本，无法恢复")
        }
        if (version < 1) throw IllegalStateException("备份文件版本无效，无法恢复")
        // 旧备份把某些列表写成 null 时，删掉 null 让数据类默认空列表生效，避免 NPE。
        val clean = JsonObject()
        for ((key, value) in root.entrySet()) if (!value.isJsonNull) clean.add(key, value)
        val snapshot = try {
            gson.fromJson(clean, BackupSnapshot::class.java)
        } catch (e: Exception) {
            null
        } ?: throw IllegalStateException("不是有效的备份文件")
        return snapshot.copy(version = version, preferences = BackupPrefs.normalize(snapshot.preferences))
    }

    fun isZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()

    /** 取 ZIP 里的 data.json；原版 .lch 是 AES 加密包，这里会给出可读的失败原因。 */
    fun readZipData(bytes: ByteArray): String {
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && entry.name == ENTRY_DATA) {
                        return zip.readBytes().toString(Charsets.UTF_8)
                    }
                    entry = zip.nextEntry
                }
            }
        } catch (e: Exception) {
            throw IllegalStateException("压缩包读取失败，.lch 文件请使用「导入 .lch 备份」", e)
        }
        throw IllegalStateException("缺少 data.json，.lch 文件请使用「导入 .lch 备份」")
    }
}
