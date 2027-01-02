package com.oentap.ledger.transfer.lch

import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

internal class ImportProblem(message: String, val encrypted: Boolean = false) : Exception(message)

internal data class LchPreview(
    val fingerprint: String,
    val rows: Map<String, List<LchRow>>,
    val books: Map<Long, List<LchRow>>,
    /** Number of source detail rows that were soft-deleted. Kept fourth for test and caller compatibility. */
    val deleted: Int = 0,
    /** Soft-deleted detail rows grouped by source book. */
    val deletedBooks: Map<Long, List<LchRow>> = emptyMap()
) {
    /** Number of active detail rows shown in the import confirmation. */
    val count = books.values.sumOf { it.size }
    private val bookNames = rows["AccountBookEntity"].orEmpty().associate { it.id to it.text("name") }
    val sourceBookIds: List<Long> by lazy {
        val declared = rows["AccountBookEntity"].orEmpty()
            .sortedWith(compareBy<LchRow> { it.long("order") }.thenBy { it.id })
            .map { it.id }
        val referenced = rows.values.asSequence()
            .flatten()
            .flatMap { row ->
                sequenceOf(row.book) + row.ids("books").asSequence()
            }
            .filter { it > 0 }
            .toList()
        (declared + books.keys + deletedBooks.keys + referenced)
            .filter { it > 0 }
            .distinct()
    }
    // 读库时解析一次，预览和实际写入共用同一批图片引用。
    val detailPhotos = buildMap {
        for (book in books.values + deletedBooks.values) for (row in book) {
            val entries = LchPhotos.parse(row.text("img")).ifEmpty { LchPhotos.parse(row.text("photo")) }
            if (entries.isNotEmpty()) put(row.id, entries)
        }
    }
    val cyclePhotos = buildMap {
        for (row in rows["CycleEntity"].orEmpty()) {
            val entries = LchPhotos.parse(LchCycleDataConverter.image(row.text("data")))
            if (entries.isNotEmpty()) put(row.id, entries)
        }
    }
    val photoReferences = (detailPhotos.values + cyclePhotos.values).flatten().distinct()
    val remotePhotoCount = photoReferences.count(LchPhotos::isRemote)
    val photoDetailCount get() = detailPhotos.size

    private fun iconNames(vararg tables: String): Set<String> = tables.asSequence()
        .flatMap { rows[it].orEmpty().asSequence() }
        .mapNotNull { it.text("icon") }
        .filter(LchPhotos::isLocalImage)
        .mapNotNull(LchPhotos::localName)
        .toSet()

    val imageNeeds = LchImageNeeds(
        bills = photoReferences.mapNotNull(LchPhotos::localName).toSet(),
        categories = iconNames("TypeEntity", "ItemTypeEntity"),
        accounts = iconNames("AccountEntity"),
        // 小星 4.0.8 的自定义账本封面只是 files/images 下的文件名，
        // .lch 本身不包含图片，需要和账单图片一起从备份文件夹 / ZIP 匹配。
        covers = iconNames("AccountBookEntity")
    )
    val localPhotoNames get() = imageNeeds.names

    fun name(id: Long) = bookNames[id] ?: if (id == 0L) "导入账本" else "账本 $id"
}

/** Zip4j verifies the WinZip AES authentication code when the stream reaches EOF. */
internal object LchArchive {
    private const val LIMIT = 128L * 1024 * 1024
    private val legacyDatabase = Regex("""v[0-9]+(?:[.][0-9]+){1,3}_data""", RegexOption.IGNORE_CASE)

    private fun InputStream.copyBounded(file: File) = file.outputStream().buffered().use { out ->
        val buffer = ByteArray(32768)
        var total = 0L
        while (true) {
            val read = read(buffer)
            if (read == -1) break
            total += read
            if (total > LIMIT) throw ImportProblem("文件超过 128 MB，请选择较小的备份。")
            out.write(buffer, 0, read)
        }
    }

    private fun ZipFile.databaseEntry(): Pair<String, Boolean> {
        val entry = fileHeaders.singleOrNull { header ->
            val name = header.fileName.substringAfterLast('/')
            !header.isDirectory && (name.endsWith("_db2", true) || name.endsWith("_db", true) ||
                name.equals("data.mdb", true) || legacyDatabase.matches(name))
        } ?: throw ImportProblem("找不到唯一的账本数据库，请选择完整的小星记账 .lch 备份。")
        return entry.fileName to entry.isEncrypted
    }

    private fun extract(archive: File, entryName: String, password: CharArray): LchPreview {
        return ZipFile(archive, password).use { zip ->
            val entry = zip.fileHeaders.singleOrNull { it.fileName == entryName }
                ?: throw ImportProblem("找不到唯一的账本数据库，请选择完整的小星记账 .lch 备份。")
            if (entry.uncompressedSize !in 1..LIMIT) throw ImportProblem("数据库为空或超过 128 MB。")
            val bytes = ByteArray(entry.uncompressedSize.toInt())
            try {
                zip.getInputStream(entry).use { source ->
                    var position = 0
                    while (position < bytes.size) {
                        val size = source.read(bytes, position, minOf(32768, bytes.size - position))
                        if (size <= 0) throw ImportProblem("数据库长度校验失败，请使用完整的备份。")
                        position += size
                    }
                    if (source.read() != -1) throw ImportProblem("数据库长度与备份记录不符。")
                }
                val fingerprint = MessageDigest.getInstance("SHA-256").digest(bytes)
                    .joinToString("") { "%02x".format(it) }
                val rows = ObjectBoxReader(ByteBuffer.wrap(bytes)).read()
                val all = rows["DetailEntity"].orEmpty()
                // Keep details from deleted source books as well. The target book is
                // restored with isDelete=true, and its active/deleted details must
                // remain available if the user later restores that book.
                val live = all.filterNot { it.flag("isDelete") }
                val deletedRows = all.filter { it.flag("isDelete") }
                if (all.any { it.long("time") <= 0 || it.int("detailType") !in 0..4 || !it.amount("amount").isFinite() }) {
                    throw ImportProblem("备份包含无法识别的日期、金额或收支类型。")
                }
                val hasOther = rows.filterKeys { it != "DetailEntity" }.values.any { list ->
                    list.any { !it.flag("isDelete") }
                }
                if (live.isEmpty() && deletedRows.isEmpty() && !hasOther) {
                    throw ImportProblem("备份中没有可导入的账单。")
                }
                LchPreview(
                    fingerprint = fingerprint,
                    rows = rows - "DetailEntity",
                    books = live.groupBy { it.book },
                    deletedBooks = deletedRows.groupBy { it.book },
                    deleted = deletedRows.size
                )
            } finally {
                bytes.fill(0)
            }
        }
    }

    fun read(cacheDir: File, input: InputStream, password: CharArray): LchPreview {
        var temporary: File? = null
        var usedDefaultKey = false
        try {
            val archive = File.createTempFile("ledger-", ".lch", cacheDir)
            temporary = archive
            input.copyBounded(archive)
            val (entryName, encrypted) = ZipFile(archive).use { it.databaseEntry() }
            usedDefaultKey = encrypted && password.isEmpty()
            val key = if (usedDefaultKey) LchDefaultKey.copyPassword() else password
            try {
                return extract(archive, entryName, key)
            } finally {
                if (usedDefaultKey) key.fill(0.toChar())
            }
        } catch (e: ZipException) {
            if (e.type == ZipException.Type.WRONG_PASSWORD) {
                if (usedDefaultKey) {
                    throw ImportProblem("此备份已加密，请输入备份密码，或改用小星记账 .xls 导入。", encrypted = true)
                }
                throw ImportProblem("备份密码不正确，请重新输入。")
            }
            throw ImportProblem("备份损坏或格式不兼容，请检查文件和密码。")
        } catch (e: IOException) {
            throw ImportProblem("读取失败，请检查文件权限、剩余空间和备份完整性。")
        } catch (e: RuntimeException) {
            throw ImportProblem("无法解析账本数据库，请检查备份格式和版本。")
        } finally {
            password.fill(0.toChar())
            temporary?.delete()
        }
    }
}
