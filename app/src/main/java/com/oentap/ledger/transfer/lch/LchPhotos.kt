package com.oentap.ledger.transfer.lch

import com.oentap.ledger.misc.DetailPhotoStore

/** 以备份中的文件名匹配，多个分类和账单可以引用同一张图。 */
internal data class LchImageNeeds(
    val bills: Set<String> = emptySet(),
    val categories: Set<String> = emptySet(),
    val accounts: Set<String> = emptySet(),
    /** 账本自定义封面图片（小星 AccountBookEntity.icon 里的文件名）。 */
    val covers: Set<String> = emptySet()
) {
    val names = (bills + categories + accounts + covers).toList()

    fun excluding(found: Set<String>) = LchImageNeeds(
        bills = bills - found,
        categories = categories - found,
        accounts = accounts - found,
        covers = covers - found
    )
}

/** 小星记账账单图片引用的解析规则。 */
internal object LchPhotos {
    private val extensions = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp", "avif")

    fun isRemote(entry: String): Boolean {
        val value = entry.trim()
        return value.startsWith("http://", ignoreCase = true) ||
            value.startsWith("https://", ignoreCase = true)
    }

    fun parse(img: String?): List<String> = DetailPhotoStore.read(img)
        .map { it.trim() }
        .filter { isRemote(it) || isLocalImage(it) }
        .distinct()

    fun localName(entry: String): String? {
        if (isRemote(entry)) return null
        val path = entry.trim().removePrefix("file:").substringBefore('?').substringBefore('#')
        val name = path.substringAfterLast('/').substringAfterLast('\\').trim()
        return name.takeIf { it.isNotEmpty() && it != "." && it != ".." }
    }

    /** 账户/分类自定义相册图标的 icon 值是否为本地图片路径（内置图标 key 不算）。 */
    fun isLocalImage(entry: String?): Boolean {
        val value = entry?.trim().orEmpty()
        if (value.isEmpty() || isRemote(value)) return false
        val name = localName(value) ?: return false
        return name.substringBeforeLast('.').isNotBlank() &&
            name.substringAfterLast('.', "").lowercase() in extensions
    }

    fun encode(entries: List<String>): String? = DetailPhotoStore.encode(entries)

    /** 账本封面导入后的 icon 值：优先使用已复制的映射文件名，缺失时保留文件名以回退默认封面。 */
    fun mappedBookIcon(raw: String, mapped: String?): String = when {
        mapped == null -> localName(raw) ?: raw
        isRemote(mapped) -> mapped
        else -> mapped
    }
}
