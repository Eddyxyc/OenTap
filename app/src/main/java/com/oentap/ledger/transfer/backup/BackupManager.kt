package com.oentap.ledger.transfer.backup

import android.content.Context
import android.content.Intent
import androidx.room.withTransaction
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import com.oentap.ledger.BuildConfig
import com.oentap.ledger.app.UpgradeMigration
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.misc.DetailPhotoStore
import com.oentap.ledger.transfer.TransferPrefs
import com.oentap.ledger.transfer.import.ImportBatchStore
import com.oentap.ledger.transfer.import.ImportSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 备份 / 恢复：把 Room 全量数据序列化成 JSON，连同账单图片打成 ZIP，恢复时清空并回写。
 *
 * 说明：
 * - 容器：ZIP，含 `data.json`（[BackupSnapshot]）与 `photo/` 下的图片文件（对应
 *   [DetailPhotoStore.photoDir]，账单图片、账本自定义封面、自定义图标都在这一个目录里）。
 *   v1/v2 的旧纯 JSON 备份仍可直接恢复（按字节内容识别，不看扩展名）。
 * - 不清表后插入的方式：清表用 `openHelper.writableDatabase.execSQL`，插入仍走 DAO（保留显式 id，关系不丢）。
 * - .lch 数据库由 LchImportActivity 追加导入。
 */
class BackupManager(private val context: Context) {

    companion object {
        /** 恢复成功后发出的全局刷新广播（原版 g4/c.java:22-25 的 q()）。 */
        const val ACTION_DATA_RESTORED = "com.oentap.ledger.action.DATA_RESTORED"

        /** ZIP 里的数据条目名（v3 起）。 */
        private const val ENTRY_DATA = "data.json"

        /** ZIP 里的图片目录前缀（对应 getExternalFilesDir/photo）。 */
        private const val ENTRY_PHOTO = "photo/"

        /** ZIP 里的自定义图片图标目录（对应 filesDir/account_icons、filesDir/category_icons）。 */
        private const val ENTRY_ACCOUNT_ICONS = "account_icons/"
        private const val ENTRY_CATEGORY_ICONS = "category_icons/"
    }

    private val db = AppDatabase.get(context)
    private val gson: Gson = GsonBuilder().serializeNulls().create()

    // ---------------- 备份 ----------------

    /** 读取全量数据生成快照。 */
    suspend fun createSnapshot(): BackupSnapshot = withContext(Dispatchers.IO) {
        ImportBatchStore.migrateLegacyIfNeeded(context, db)
        db.withTransaction {
        val books = db.accountBookDao().allIncludingDeleted()
        // 一次读取整张明细表：不再只遍历有效账本，避免遗漏已删除账本、回收站和软删除明细。
        val allDetails = db.detailDao().allIncludingDeleted()
        val details = allDetails.filterNot { it.isDelete }
        val deleted = allDetails.filter { it.isDelete }
        val budgets = db.budgetDao().all()
        val budgetGroups = db.budgetGroupDao().all()
        BackupSnapshot(
            appVersion = BuildConfig.VERSION_NAME,
            createdAt = System.currentTimeMillis(),
            deviceName = TransferPrefs.get(context).deviceName,
            books = books,
            accounts = db.accountDao().allIncludingDeleted(),
            categories = db.categoryDao().allIncludingDeleted(),
            subCategories = db.subCategoryDao().allIncludingDeleted(),
            tags = db.tagDao().allIncludingDeleted(),
            tagGroups = db.tagGroupDao().allIncludingDeleted(),
            shops = db.shopDao().allIncludingDeleted(),
            shopGroups = db.shopGroupDao().allIncludingDeleted(),
            members = db.memberDao().allIncludingDeleted(),
            details = details,
            deletedDetails = deleted,
            budgets = budgets,
            budgetGroups = budgetGroups,
            currencies = db.currencyDao().allIncludingDeleted(),
            config = db.configDao().get(),
            appConfig = db.appConfigDao().all(),
            locations = db.locationDao().all(),
            linkGroups = db.detailLinkDao().all(),
            summaries = db.chartSummaryDao().all(),
            importTypeMaps = db.importTypeMapDao().all(),
            importBatches = db.importBatchDao().all(),
            cycles = db.cycleDao().all(),
            typeMaps = db.typeMapDao().all(),
            autoTypeMaps = db.autoDao().allTypeMaps(),
            autoAccountMaps = db.autoDao().allAccountMaps(),
            autoBookMaps = db.autoDao().allBookMaps(),
            autoMemberMaps = db.autoDao().allMemberMaps(),
            autoRemarkMaps = db.autoDao().allRemarkMapsAll(),
            autoShopMaps = db.autoDao().allShopMaps(),
            autoTagMaps = db.autoDao().allTagMaps(),
            autoDrafts = db.autoDao().drafts(),
            itemTypeShopMaps = db.itemTypeShopMapDao().all(),
            accountBalanceEdits = db.accountBalanceEditDao().all(),
            preferences = BackupPrefs.capture(context)
        )
        }
    }

    /** 打包成 ZIP 写到输出流（ZIP 内含 data.json 与 photo/ 图片）。 */
    suspend fun write(output: OutputStream, snapshot: BackupSnapshot) = withContext(Dispatchers.IO) {
        ZipOutputStream(BufferedOutputStream(output)).use { zip ->
            zip.putNextEntry(ZipEntry(ENTRY_DATA))
            zip.write(gson.toJson(snapshot).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            DetailPhotoStore.photoDir(context).listFiles()
                ?.filter { it.isFile && it.length() > 0L }
                ?.sortedBy { it.name }
                ?.forEach { file ->
                    zip.putNextEntry(ZipEntry(ENTRY_PHOTO + file.name))
                    file.inputStream().use { input -> input.copyTo(zip) }
                    zip.closeEntry()
                }
            writeDirectory(zip, ENTRY_ACCOUNT_ICONS, File(context.filesDir, "account_icons"))
            writeDirectory(zip, ENTRY_CATEGORY_ICONS, File(context.filesDir, "category_icons"))
        }
    }

    /** 把应用私有目录里的自定义图标写入 ZIP；只收普通非空文件，文件名保持原样。 */
    private fun writeDirectory(zip: ZipOutputStream, prefix: String, dir: File) {
        dir.listFiles()
            ?.filter { it.isFile && it.length() > 0L && it.name.isNotEmpty() }
            ?.sortedBy { it.name }
            ?.forEach { file ->
                zip.putNextEntry(ZipEntry(prefix + file.name))
                file.inputStream().use { input -> input.copyTo(zip) }
                zip.closeEntry()
            }
    }

    /** 打包成字节数组（云盘上传用）。 */
    suspend fun toBytes(snapshot: BackupSnapshot): ByteArray = withContext(Dispatchers.IO) {
        val buffer = ByteArrayOutputStream()
        write(buffer, snapshot)
        buffer.toByteArray()
    }

    /** 解析备份（ZIP 或 v1/v2 旧 JSON），不落库。 */
    suspend fun read(input: InputStream): BackupSnapshot = withContext(Dispatchers.IO) {
        BackupParser.parse(input.readBytes(), gson)
    }

    /** 备份到本地文件。 */
    suspend fun backupToFile(file: File): BackupSnapshot {
        val snapshot = createSnapshot()
        file.parentFile?.mkdirs()
        file.outputStream().use { output -> write(output, snapshot) }
        return snapshot
    }

    suspend fun restoreFromFile(file: File) {
        restoreFromBytes(file.readBytes())
    }

    /**
     * 按名字恢复（当前备份目录，SAF 或默认位置都支持）。
     * SAF 目录里的文件没有 `java.io.File` 路径，只能通过 LocalBackupStore.openInput 读流。
     */
    suspend fun restoreByName(name: String) {
        val stream = com.oentap.ledger.transfer.backup.LocalBackupStore.openInput(context, name)
            ?: throw java.io.FileNotFoundException(name)
        val bytes = withContext(Dispatchers.IO) { stream.use { it.readBytes() } }
        restoreFromBytes(bytes)
    }

    /** 恢复一份备份字节：先解压到暂存目录，再安装图片文件、归一化路径、写库；写库失败会回滚图片。 */
    suspend fun restoreFromBytes(bytes: ByteArray) {
        val snapshot = withContext(Dispatchers.IO) { BackupParser.parse(bytes, gson) }
        val staged = withContext(Dispatchers.IO) { extractToStaging(bytes) }
        val installed = withContext(Dispatchers.IO) { installStaged(staged, snapshot.version) }
        try {
            // 纯 JSON 旧备份没有图片文件，不能把原有绝对路径改坏。
            restore(if (staged.isArchive) normalizePaths(snapshot) else snapshot)
            withContext(Dispatchers.IO) {
                installed.commit.forEach { runCatching { it() } }
                cleanupStaged(staged)
            }
        } catch (t: Throwable) {
            withContext(Dispatchers.IO) {
                installed.rollback.asReversed().forEach { runCatching { it() } }
                cleanupStaged(staged)
            }
            throw t
        }
    }

    // ---------------- 容器编解码（解析见 BackupParser） ----------------

    private class StagedAssets(
        val isArchive: Boolean,
        val token: Long,
        val photo: File?,
        val account: File?,
        val category: File?
    )

    private class RestoreAssetActions {
        val rollback = mutableListOf<() -> Unit>()
        val commit = mutableListOf<() -> Unit>()
    }

    /** 解压到目标目录同级的暂存目录；解压失败直接中止，不修改现有图片和数据库。 */
    private fun extractToStaging(bytes: ByteArray): StagedAssets {
        if (!BackupParser.isZip(bytes)) return StagedAssets(false, System.nanoTime(), null, null, null)
        val token = System.nanoTime()
        val photoTarget = DetailPhotoStore.photoDir(context)
        val photo = File(photoTarget.parentFile ?: context.cacheDir, ".photo_restore_$token")
        val account = File(context.filesDir, ".account_icons_restore_$token")
        val category = File(context.filesDir, ".category_icons_restore_$token")
        try {
            if (!photo.mkdirs() || !account.mkdirs() || !category.mkdirs()) {
                // mkdirs 在目录已存在时返回 false，这里用 exists 兜底。
                if (!photo.isDirectory || !account.isDirectory || !category.isDirectory) {
                    throw IllegalStateException("无法创建图片暂存目录")
                }
            }
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val name = entry.name
                    if (!entry.isDirectory) {
                        val target = when {
                            name.startsWith(ENTRY_PHOTO) -> photo to name.removePrefix(ENTRY_PHOTO)
                            name.startsWith(ENTRY_ACCOUNT_ICONS) -> account to name.removePrefix(ENTRY_ACCOUNT_ICONS)
                            name.startsWith(ENTRY_CATEGORY_ICONS) -> category to name.removePrefix(ENTRY_CATEGORY_ICONS)
                            else -> null
                        }
                        if (target != null && isSafeZipFileName(target.second)) {
                            val (dir, fileName) = target
                            val file = File(dir, fileName)
                            file.outputStream().use { output -> zip.copyTo(output) }
                        }
                    }
                    entry = zip.nextEntry
                }
            }
        } catch (e: Exception) {
            photo.deleteRecursively()
            account.deleteRecursively()
            category.deleteRecursively()
            throw IllegalStateException("备份文件中的图片解压失败", e)
        }
        return StagedAssets(true, token, photo, account, category)
    }

    private fun isSafeZipFileName(name: String): Boolean =
        name.isNotEmpty() && name != "." && name != ".." &&
            !name.contains('/') && !name.contains('\\') && !name.contains("..")

    /** 把暂存文件装到正式目录，同时登记回滚动作；失败时撤回已安装的目录/文件。 */
    private fun installStaged(staged: StagedAssets, version: Int): RestoreAssetActions {
        val actions = RestoreAssetActions()
        if (!staged.isArchive || staged.photo == null || staged.account == null || staged.category == null) {
            return actions
        }
        try {
            val photoTarget = DetailPhotoStore.photoDir(context)
            val accountTarget = File(context.filesDir, "account_icons")
            val categoryTarget = File(context.filesDir, "category_icons")
            if (version >= 9) {
                replaceDirectory(photoTarget, staged.photo, staged.token, actions)
                replaceDirectory(accountTarget, staged.account, staged.token, actions)
                replaceDirectory(categoryTarget, staged.category, staged.token, actions)
            } else {
                // 旧备份没有图标目录，只覆盖/补充 photo/，不能删除当前设备已有的图标。
                overlayDirectory(photoTarget, staged.photo, staged.token, actions)
            }
        } catch (e: Exception) {
            actions.rollback.asReversed().forEach { runCatching { it() } }
            throw IllegalStateException("恢复备份图片失败", e)
        }
        return actions
    }

    private fun replaceDirectory(target: File, staged: File, token: Long, actions: RestoreAssetActions) {
        val parent = target.parentFile ?: throw IllegalStateException("图片目录不可用")
        if (!parent.exists() && !parent.mkdirs()) throw IllegalStateException("图片目录不可用")
        val old = File(parent, "." + target.name + ".restore_old_" + token)
        var hadOld = false
        if (target.exists()) {
            old.deleteRecursively()
            if (!target.renameTo(old)) throw IllegalStateException("无法备份原有图片")
            hadOld = true
        }
        if (!staged.renameTo(target)) {
            if (hadOld) old.renameTo(target)
            throw IllegalStateException("无法写入恢复后的图片")
        }
        actions.rollback.add {
            target.deleteRecursively()
            if (hadOld) old.renameTo(target)
        }
        actions.commit.add {
            if (hadOld) old.deleteRecursively()
        }
    }

    private fun overlayDirectory(target: File, staged: File, token: Long, actions: RestoreAssetActions) {
        if (!target.exists() && !target.mkdirs()) throw IllegalStateException("图片目录不可用")
        val backup = File(target.parentFile, "." + target.name + ".restore_old_" + token)
        for (file in staged.listFiles().orEmpty().filter { it.isFile }) {
            val dest = File(target, file.name)
            var existingBackup: File? = null
            if (dest.exists()) {
                if (!backup.exists() && !backup.mkdirs()) throw IllegalStateException("无法备份原有图片")
                existingBackup = File(backup, file.name)
                if (!dest.renameTo(existingBackup)) throw IllegalStateException("无法备份原有图片")
            }
            if (!file.renameTo(dest)) {
                if (existingBackup != null && existingBackup.exists()) existingBackup.renameTo(dest)
                throw IllegalStateException("无法写入恢复后的图片")
            }
            val old = existingBackup
            actions.rollback.add {
                if (dest.exists()) dest.delete()
                if (old != null && old.exists()) old.renameTo(dest)
            }
            actions.commit.add {
                if (old != null) old.delete()
                backup.deleteRecursively()
            }
        }
    }

    private fun cleanupStaged(staged: StagedAssets) {
        staged.photo?.deleteRecursively()
        staged.account?.deleteRecursively()
        staged.category?.deleteRecursively()
    }

    /** 旧备份可能是其它设备的绝对路径：恢复时按目录名映射回当前设备的文件。 */
    private fun normalizePaths(snapshot: BackupSnapshot): BackupSnapshot {
        val photoDir = runCatching { DetailPhotoStore.photoDir(context) }.getOrNull()
        val accountDir = File(context.filesDir, "account_icons")
        val categoryDir = File(context.filesDir, "category_icons")
        fun relocate(value: String?, account: Boolean): String? =
            relocateIcon(value, account, accountDir, categoryDir, photoDir)
        fun relocatePhoto(value: String?): String? = normalizePhotoField(value)

        return snapshot.copy(
            details = snapshot.details.map { it.copy(
                img = relocatePhoto(it.img),
                photo = relocatePhoto(it.photo)
            ) },
            deletedDetails = snapshot.deletedDetails.map { it.copy(
                img = relocatePhoto(it.img),
                photo = relocatePhoto(it.photo)
            ) },
            accounts = snapshot.accounts.map { it.copy(icon = relocate(it.icon, account = true)) },
            categories = snapshot.categories.map { it.copy(icon = relocate(it.icon, account = false)) },
            subCategories = snapshot.subCategories.map { it.copy(icon = relocate(it.icon, account = false)) },
            shops = snapshot.shops.map { it.copy(icon = relocate(it.icon, account = false)) },
            members = snapshot.members.map { it.copy(icon = relocate(it.icon, account = false)) },
            budgets = snapshot.budgets.map { it.copy(icon = relocate(it.icon, account = false)) },
            books = snapshot.books.map { it.copy(icon = relocateBookCover(it.icon)) },
            cycles = snapshot.cycles.map { it.copy(data = normalizeCycleData(it.data)) },
            appConfig = snapshot.appConfig.map { row ->
                if (row.key == "scheme_list") {
                    row.copy(value = normalizeSchemeIcons(row.value) { relocate(it, account = false) })
                } else row
            }
        )
    }

    private fun relocateIcon(
        value: String?,
        account: Boolean,
        accountDir: File,
        categoryDir: File,
        photoDir: File?
    ): String? {
        if (value.isNullOrBlank()) return value
        val trimmed = value.trim()
        if (isNonFileReference(trimmed)) return value
        val infos = absolutePathInfo(trimmed) ?: return value
        val target = when (infos.first) {
            "account_icons" -> File(accountDir, infos.second).absolutePath
            "category_icons" -> File(categoryDir, infos.second).absolutePath
            "photo" -> photoDir?.let { File(it, infos.second).absolutePath } ?: return value
            else -> return value
        }
        return if (account) {
            com.oentap.ledger.core.util.AccountIconBinder.FILE_PREFIX + target
        } else {
            target
        }
    }

    private fun relocateBookCover(value: String?): String? {
        if (value.isNullOrBlank()) return value
        val trimmed = value.trim()
        if (isNonFileReference(trimmed)) return value
        val infos = absolutePathInfo(trimmed) ?: return value
        return if (infos.first == "photo") infos.second else value
    }

    private fun isNonFileReference(value: String): Boolean =
        value.startsWith("http://", true) || value.startsWith("https://", true) ||
            value.startsWith("content://", true) || value.startsWith("data:", true)

    /** 返回 (所在目录名, 文件名)；只接受 account_icons/category_icons/photo 三类应用目录。 */
    private fun absolutePathInfo(value: String): Pair<String, String>? {
        var path = value.removePrefix("file:")
        if (value.startsWith("file://") || path.startsWith("//")) path = path.removePrefix("//")
        path = path.replace('\\', '/')
        val absolute = path.startsWith("/") || Regex("^[A-Za-z]:/").containsMatchIn(path)
        if (!absolute) return null
        val name = path.substringAfterLast('/')
        if (name.isEmpty() || name == "." || name == "..") return null
        val parent = path.substringBeforeLast('/', "").substringAfterLast('/')
        if (parent != "account_icons" && parent != "category_icons" && parent != "photo") return null
        return parent to name
    }

    /** 明细/周期模板图片：绝对路径或 file: 路径只保留文件名，由 DetailPhotoStore 从当前 photo 目录解析。 */
    private fun normalizePhotoField(value: String?): String? {
        if (value.isNullOrBlank()) return value
        val images = DetailPhotoStore.read(value)
        if (images.isEmpty()) return value
        val mapped = images.map { entry ->
            if (isNonFileReference(entry)) return@map entry
            if (!entry.startsWith("file:") && !entry.startsWith("/") &&
                !Regex("^[A-Za-z]:[\\\\/]").containsMatchIn(entry)) return@map entry
            var path = entry.removePrefix("file:")
            path = path.removePrefix("//").replace('\\', '/')
            path.substringAfterLast('/').takeIf { it.isNotEmpty() && it != "." && it != ".." } ?: entry
        }
        return if (mapped == images) value else DetailPhotoStore.encode(mapped)
    }

    private fun normalizeCycleData(json: String?): String? {
        if (json.isNullOrBlank()) return json
        return try {
            val parsed = JsonParser.parseString(json)
            if (!parsed.isJsonObject) return json
            val obj = parsed.asJsonObject
            val img = obj.get("img") ?: return json
            if (!img.isJsonPrimitive) return json
            val current = img.asString
            val normalized = normalizePhotoField(current) ?: return json
            if (normalized == current) json else {
                obj.addProperty("img", normalized)
                obj.toString()
            }
        } catch (_: Exception) {
            json
        }
    }

    /** 模板（scheme_list）里保存的分类图标可能是旧设备绝对路径，随同一套图标映射重写。 */
    private fun normalizeSchemeIcons(json: String?, relocate: (String?) -> String?): String? {
        if (json.isNullOrBlank()) return json
        return try {
            val parsed = JsonParser.parseString(json)
            if (!parsed.isJsonArray) return json
            val array = parsed.asJsonArray
            var changed = false
            for (element in array) {
                if (!element.isJsonObject) continue
                val obj = element.asJsonObject
                val icon = obj.get("icon") ?: continue
                if (!icon.isJsonPrimitive) continue
                val old = icon.asString
                val mapped = relocate(old) ?: old
                if (mapped != old) {
                    obj.addProperty("icon", mapped)
                    changed = true
                }
            }
            if (changed) array.toString() else json
        } catch (_: Exception) {
            json
        }
    }

    // ---------------- 恢复 ----------------

    /** 清空现有数据并写入快照（事务内完成，失败整体回滚）。 */
    suspend fun restore(snapshot: BackupSnapshot) {
        withContext(Dispatchers.IO) {
            db.withTransaction {
                val sqlite = db.openHelper.writableDatabase
                BackupSnapshot.TABLES.forEach { table ->
                    // app_config 是 v3 才进快照的：恢复旧备份时不能清，否则设置全丢
                    if (table == "app_config" && snapshot.version < 3) return@forEach
                    // config 快照为空时不要清空当前全局配置（旧/损坏备份防御）
                    if (table == "config" && snapshot.config == null) return@forEach
                    // chart_summary 是 v4 才进快照的：恢复旧备份时不能清，否则现有小结被抹掉
                    if (table == "chart_summary" && snapshot.version < 4) return@forEach
                    // import_type_map 是 v5 才进快照的：同上，旧备份不动现有规则
                    if (table == "import_type_map" && snapshot.version < 5) return@forEach
                    // import_batch 是 v7 才进快照的：旧备份不清，否则「导入管理」历史被抹掉
                    if (table == "import_batch" && snapshot.version < 7) return@forEach
                    // v8 新增的三张记忆/分组表：旧备份不清，保留当前设备已有数据。
                    if (snapshot.version < 8 && (
                        table == "budget_group" || table == "item_type_shop_map" ||
                        table == "account_balance_edit"
                    )) return@forEach
                    // v6 新增的周期/自动记账/类别记忆表：旧备份不动，避免抹掉现有映射
                    if (snapshot.version < 6 && (table == "cycle" || table == "type_map" || table.startsWith("auto_"))) return@forEach
                    try {
                        sqlite.execSQL("DELETE FROM " + table)
                    } catch (e: Exception) {
                        // 表不存在时忽略
                    }
                }
                snapshot.books.forEach { db.accountBookDao().insert(it) }
                snapshot.categories.forEach { db.categoryDao().insert(it) }
                snapshot.subCategories.forEach { db.subCategoryDao().insert(it) }
                snapshot.accounts.forEach { db.accountDao().insert(it) }
                snapshot.tagGroups.forEach { db.tagGroupDao().insert(it) }
                snapshot.tags.forEach { db.tagDao().insert(it) }
                snapshot.shopGroups.forEach { db.shopGroupDao().insert(it) }
                snapshot.shops.forEach { db.shopDao().insert(it) }
                snapshot.members.forEach { db.memberDao().insert(it) }
                snapshot.currencies.forEach { db.currencyDao().insert(it) }
                if (snapshot.version >= 8) snapshot.budgetGroups.forEach { db.budgetGroupDao().insert(it) }
                snapshot.budgets.forEach { db.budgetDao().insert(it) }
                snapshot.details.forEach { db.detailDao().insert(it) }
                snapshot.deletedDetails.forEach { db.detailDao().insert(it) }
                snapshot.locations.forEach { db.locationDao().insert(it) }
                snapshot.linkGroups.forEach { db.detailLinkDao().insert(it) }
                snapshot.config?.let { db.configDao().save(it) }
                snapshot.appConfig.forEach { db.appConfigDao().put(it) }
                snapshot.summaries.forEach { db.chartSummaryDao().put(it) }
                snapshot.importTypeMaps.forEach { db.importTypeMapDao().put(it) }
                // v7：导入批次历史（原版整库备份自带 ImportBillEntity）
                if (snapshot.version >= 7) snapshot.importBatches.forEach { batch ->
                    db.importBatchDao().put(batch.copy(sourceName = ImportSource.normalizeName(batch.sourceName)))
                }
                // v6：周期任务、类别记忆、自动记账映射与草稿
                snapshot.cycles.forEach { db.cycleDao().insert(it) }
                snapshot.typeMaps.forEach { db.typeMapDao().put(it) }
                snapshot.autoTypeMaps.forEach { db.autoDao().putTypeMap(it) }
                snapshot.autoAccountMaps.forEach { db.autoDao().putAccountMap(it) }
                snapshot.autoBookMaps.forEach { db.autoDao().putBookMap(it) }
                snapshot.autoMemberMaps.forEach { db.autoDao().putMemberMap(it) }
                snapshot.autoRemarkMaps.forEach { db.autoDao().putRemarkMapForRestore(it) }
                snapshot.autoShopMaps.forEach { db.autoDao().putShopMap(it) }
                snapshot.autoTagMaps.forEach { db.autoDao().putTagMap(it) }
                snapshot.autoDrafts.forEach { db.autoDao().putDraft(it) }
                if (snapshot.version >= 8) {
                    snapshot.itemTypeShopMaps.forEach { db.itemTypeShopMapDao().put(it) }
                    snapshot.accountBalanceEdits.forEach { db.accountBalanceEditDao().put(it) }
                }
            }
            // v9：SharedPreferences 用户设置（白名单）与数据库同一份快照恢复；
            // 未包含在备份里的设备/敏感键保持当前设备值。
            if (snapshot.version >= 9) runCatching {
                BackupPrefs.restore(context, snapshot.preferences)
                ImportBatchStore.migrateLegacyIfNeeded(context, db)
            }
            // 恢复后校验当前账本和自动记账引用，避免快照里的旧 id 失效。
            runCatching {
                UpgradeMigration.repairSelections(context, db)
                val settings = com.oentap.ledger.core.Settings.get(context)
                // 刷新进程内全局设置与缓存，主题/字体/配色/成员名/位置地址立即使用恢复后的值。
                com.oentap.ledger.core.widget.WidgetConfig.useSystemFont = settings.fontFollowSystem
                com.oentap.ledger.core.widget.WidgetConfig.expenseRed = settings.amountColorRed
                com.oentap.ledger.core.widget.WidgetConfig.hideAmount = settings.hideAmount
                com.oentap.ledger.widget.AmountTextView.initFont(context)
                com.oentap.ledger.core.util.MemberNamesCache.refreshAsync(context)
                com.oentap.ledger.core.util.LocationAddressCache.refreshAsync(context)
            }
            // 恢复后刷新桌面小组件（原版恢复完同样会调 AppWidget.b()）
            runCatching { com.oentap.ledger.appwidget.AppWidgetRefresher.refresh(context) }
            // 通知界面重建：首页/账户/报表/明细都在 onResume 读库，原版这里发的是全局刷新事件
            try {
                context.sendBroadcast(Intent(ACTION_DATA_RESTORED).setPackage(context.packageName))
            } catch (t: Throwable) {
                // 广播失败不影响恢复结果
            }
        }
        withContext(Dispatchers.Main.immediate) {
            runCatching { com.oentap.ledger.core.Settings.get(context).applyNightMode() }
        }
    }
}
