package com.oentap.ledger.transfer.lch

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.oentap.ledger.misc.DetailPhotoStore
import java.io.File
import java.util.Locale
import java.util.zip.ZipInputStream

internal sealed interface LchPhotoSource {
    data class Folder(val treeUri: Uri) : LchPhotoSource
    data class Archive(val uri: Uri, val name: String) : LchPhotoSource
}

internal data class LchPhotoScan(
    val source: LchPhotoSource,
    val displayName: String?,
    val readable: Boolean,
    val files: Map<String, DocumentFile>,
    val matched: Set<String>,
    val missing: Set<String>
)

internal object LchPhotoScanner {
    private const val MAX_FILES = 5000
    private const val MAX_DIRS = 400
    private const val MAX_DEPTH = 4
    private const val MAX_ARCHIVE_ENTRIES = 50_000

    fun scan(context: Context, source: LchPhotoSource, wanted: Collection<String>): LchPhotoScan {
        val names = wanted.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return when (source) {
            is LchPhotoSource.Folder -> scanFolder(context, source, names)
            is LchPhotoSource.Archive -> scanArchive(context, source, names)
        }
    }

    private fun scanFolder(
        context: Context,
        source: LchPhotoSource.Folder,
        names: List<String>
    ): LchPhotoScan {
        val wantedKeys = names.mapTo(mutableSetOf()) { key(it) }
        val root = runCatching { DocumentFile.fromTreeUri(context, source.treeUri) }.getOrNull()
        val readable = root != null && runCatching { root.exists() && root.canRead() }.getOrDefault(false)
        val found = mutableMapOf<String, DocumentFile>()
        if (root != null && readable && wantedKeys.isNotEmpty()) {
            val visited = mutableSetOf<String>()
            candidateDirs(root).forEach { dir ->
                if (visited.add(dir.uri.toString())) collectDirect(dir, wantedKeys, found)
            }
            if (found.size < wantedKeys.size) scanRemaining(root, wantedKeys, found, visited)
        }
        return LchPhotoScan(
            source = source,
            displayName = root?.name?.takeIf { it.isNotBlank() },
            readable = readable,
            files = found,
            matched = names.filter { key(it) in found }.toSet(),
            missing = names.filter { key(it) !in found }.toSet()
        )
    }

    private fun scanArchive(
        context: Context,
        source: LchPhotoSource.Archive,
        names: List<String>
    ): LchPhotoScan {
        val wantedKeys = names.mapTo(mutableSetOf()) { key(it) }
        val found = mutableSetOf<String>()
        var readable = false
        try {
            val input = context.contentResolver.openInputStream(source.uri)
            if (input != null) {
                input.buffered().use { stream ->
                    ZipInputStream(stream).use { zip ->
                        readable = true
                        var count = 0
                        while (count < MAX_ARCHIVE_ENTRIES) {
                            val entry = zip.nextEntry ?: break
                            count++
                            if (!entry.isDirectory) {
                                val name = baseName(entry.name)
                                if (name != null && key(name) in wantedKeys) found.add(key(name))
                            }
                            zip.closeEntry()
                        }
                    }
                }
            }
        } catch (ignored: Exception) {
            readable = false
            found.clear()
        }
        return LchPhotoScan(
            source = source,
            displayName = source.name.takeIf { it.isNotBlank() },
            readable = readable,
            files = emptyMap(),
            matched = names.filter { key(it) in found }.toSet(),
            missing = names.filter { key(it) !in found }.toSet()
        )
    }

    private fun candidateDirs(root: DocumentFile): List<DocumentFile> {
        val result = mutableListOf<DocumentFile>()
        fun add(path: List<String>) {
            var current: DocumentFile? = root
            for (part in path) current = current?.let { child(it, part) }
            current?.takeIf { it.isDirectory }?.let { result.add(it) }
        }
        add(listOf("账单图片"))
        add(listOf("小星记账", "数据备份", "账单图片"))
        add(listOf("小星记账备份", "账单图片"))
        add(listOf("数据备份", "账单图片"))
        add(emptyList())
        return result
    }

    private fun child(dir: DocumentFile, name: String): DocumentFile? {
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return null
        return children.firstOrNull { it.isDirectory && it.name == name }
            ?: children.firstOrNull { it.isDirectory && it.name.equals(name, ignoreCase = true) }
    }

    private fun collectDirect(
        dir: DocumentFile,
        wantedKeys: Set<String>,
        found: MutableMap<String, DocumentFile>
    ) {
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (child in children) {
            if (!child.isFile) continue
            val name = child.name?.trim().orEmpty()
            if (name.isEmpty()) continue
            val nameKey = key(name)
            if (nameKey in wantedKeys && nameKey !in found) found[nameKey] = child
        }
    }

    private fun scanRemaining(
        root: DocumentFile,
        wantedKeys: Set<String>,
        found: MutableMap<String, DocumentFile>,
        visited: MutableSet<String>
    ) {
        val queue = ArrayDeque<Pair<DocumentFile, Int>>()
        queue.add(root to 0)
        var filesSeen = 0
        while (queue.isNotEmpty() && found.size < wantedKeys.size &&
            filesSeen < MAX_FILES && visited.size < MAX_DIRS) {
            val (dir, depth) = queue.removeFirst()
            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
            for (child in children) {
                when {
                    child.isDirectory -> if (depth < MAX_DEPTH && visited.size < MAX_DIRS) {
                        if (visited.add(child.uri.toString())) queue.add(child to depth + 1)
                    }
                    child.isFile -> {
                        filesSeen++
                        val name = child.name?.trim().orEmpty()
                        if (name.isNotEmpty()) {
                            val nameKey = key(name)
                            if (nameKey in wantedKeys && nameKey !in found) found[nameKey] = child
                        }
                        if (filesSeen >= MAX_FILES) break
                    }
                }
            }
        }
    }

    private fun key(name: String) = name.lowercase(Locale.ROOT)

    private fun baseName(path: String): String? {
        val name = path.substringAfterLast('/').substringAfterLast('\\').trim()
        return name.takeIf { it.isNotEmpty() && it != "." && it != ".." }
    }
}

internal interface LchPhotoSink {
    fun map(images: List<String>): List<String>
    /** 已映射文件名对应的绝对路径（供账户/分类自定义图标字段使用）。 */
    fun absolute(name: String): String
    val imported: Int
    val missing: Int
    fun rollback()
}

internal class LchPhotoImporter(
    private val context: Context,
    private val scan: LchPhotoScan?,
    fingerprint: String
) : LchPhotoSink {
    private val prefix = "lch_${fingerprint.take(12)}_"
    private val directory by lazy { runCatching { DetailPhotoStore.photoDir(context) }.getOrNull() }
    private val mapped = mutableMapOf<String, String?>()
    private val missingNames = mutableSetOf<String>()
    private val created = mutableListOf<File>()
    private val archiveTargets = mutableMapOf<String, String>()
    private var archiveReady = false

    override val imported: Int
        get() = mapped.values.filterNotNull().distinct().size

    override val missing: Int
        get() = missingNames.size

    /** 同一份备份之前已复制成功的文件可以直接复用，不用再次授权目录。 */
    fun pendingImages(needs: LchImageNeeds): LchImageNeeds {
        if (needs.names.isEmpty()) return needs
        val found = needs.names.filterTo(mutableSetOf()) { existing(it) != null }
        return needs.excluding(found)
    }

    private fun existing(name: String): String? {
        val dir = directory ?: return null
        val target = File(dir, prefix + safeName(name))
        return target.name.takeIf { target.isFile && target.length() > 0L }
    }

    override fun map(images: List<String>): List<String> {
        if (scan?.source is LchPhotoSource.Archive) ensureArchive()
        val result = LinkedHashSet<String>()
        for (raw in images) {
            val entry = raw.trim()
            if (entry.isEmpty()) continue
            if (LchPhotos.isRemote(entry)) {
                result.add(entry)
                continue
            }
            val name = LchPhotos.localName(entry) ?: continue
            val target = if (mapped.containsKey(name)) mapped[name] else resolve(name).also { mapped[name] = it }
            if (target != null) result.add(target) else missingNames.add(name)
        }
        return result.toList()
    }

    override fun absolute(name: String): String =
        if (LchPhotos.isRemote(name)) name
        else File(runCatching { DetailPhotoStore.photoDir(context) }.getOrElse { return name }, name).absolutePath

    override fun rollback() {
        created.asReversed().forEach {
            try {
                it.delete()
            } catch (_: Exception) {
            }
        }
        created.clear()
    }

    private fun resolve(name: String): String? = existing(name) ?: when (scan?.source) {
        is LchPhotoSource.Archive -> archiveTargets[name]
        is LchPhotoSource.Folder -> copyFolder(name)
        null -> null
    }

    private fun copyFolder(name: String): String? {
        val document = scan?.files?.get(name.lowercase(Locale.ROOT)) ?: return null
        val dir = directory ?: return null
        val target = File(dir, prefix + safeName(name))
        if (target.isFile && target.length() > 0L) return target.name
        val temp = File(dir, target.name + "." + System.nanoTime() + ".tmp")
        return try {
            val input = context.contentResolver.openInputStream(document.uri) ?: return null
            input.use { source ->
                temp.outputStream().use { output -> source.copyTo(output) }
            }
            if (temp.length() <= 0L) return null
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                if (target.isFile && target.length() > 0L) return target.name
                return null
            }
            created.add(target)
            target.name
        } catch (ignored: Exception) {
            null
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    private fun ensureArchive() {
        if (archiveReady) return
        archiveReady = true
        val source = scan?.source as? LchPhotoSource.Archive ?: return
        val wanted = scan.matched.associateBy { it.lowercase(Locale.ROOT) }
        if (wanted.isEmpty()) return
        val dir = directory ?: return
        var copiedBytes = 0L
        try {
            val input = context.contentResolver.openInputStream(source.uri) ?: return
            input.buffered().use { stream ->
                ZipInputStream(stream).use { zip ->
                    var count = 0
                    while (count < MAX_ARCHIVE_ENTRIES && copiedBytes < MAX_ARCHIVE_TOTAL_BYTES) {
                        val entry = zip.nextEntry ?: break
                        count++
                        try {
                            if (entry.isDirectory) continue
                            val name = entry.name.substringAfterLast('/')
                                .substringAfterLast('\\').trim()
                            val wantedName = wanted[name.lowercase(Locale.ROOT)] ?: continue
                            if (archiveTargets.containsKey(wantedName)) continue
                            val target = File(dir, prefix + safeName(wantedName))
                            if (target.isFile && target.length() > 0L) {
                                archiveTargets[wantedName] = target.name
                                continue
                            }
                            val temp = File(dir, target.name + "." + System.nanoTime() + ".tmp")
                            val bytes = writeArchiveEntry(zip, temp)
                            if (bytes <= 0L) {
                                temp.delete()
                                continue
                            }
                            if (target.exists()) target.delete()
                            if (temp.renameTo(target)) {
                                created.add(target)
                                archiveTargets[wantedName] = target.name
                                copiedBytes += bytes
                            } else {
                                temp.delete()
                            }
                        } finally {
                            try {
                                zip.closeEntry()
                            } catch (_: Exception) {
                            }
                        }
                    }
                }
            }
        } catch (ignored: Exception) {
            // 解压失败的条目按缺失处理，不影响账单导入。
        }
    }

    private fun writeArchiveEntry(zip: ZipInputStream, target: File): Long {
        var total = 0L
        target.outputStream().use { output ->
            val buffer = ByteArray(32768)
            while (true) {
                val read = zip.read(buffer)
                if (read == -1) break
                total += read
                if (total > MAX_IMAGE_BYTES) return 0L
                output.write(buffer, 0, read)
            }
        }
        return total
    }

    private fun safeName(name: String): String {
        val cleaned = name.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_").trim().trimEnd('.')
        val base = cleaned.ifEmpty { "image.jpg" }
        if (base.length <= 100) return base
        val dot = base.lastIndexOf('.')
        val ext = if (dot in 1..base.length - 2) base.substring(dot).take(10) else ""
        return base.take(100 - ext.length) + ext
    }

    private companion object {
        const val MAX_ARCHIVE_ENTRIES = 50_000
        const val MAX_ARCHIVE_TOTAL_BYTES = 512L * 1024L * 1024L
        const val MAX_IMAGE_BYTES = 64L * 1024L * 1024L
    }
}
