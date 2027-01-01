package com.oentap.ledger.transfer.lch

import com.oentap.ledger.misc.DetailPhotoStore

/** 小星记账账单图片引用的解析规则。 */
internal object LchPhotos {
    fun isRemote(entry: String): Boolean {
        val value = entry.trim()
        return value.startsWith("http://", ignoreCase = true) ||
            value.startsWith("https://", ignoreCase = true)
    }

    fun parse(img: String?): List<String> = DetailPhotoStore.read(img)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

    fun localName(entry: String): String? {
        if (isRemote(entry)) return null
        val path = entry.trim().substringBefore('?').substringBefore('#')
        val name = path.substringAfterLast('/').substringAfterLast('\\').trim()
        return name.takeIf { it.isNotEmpty() && it != "." && it != ".." }
    }

    /** 账户/分类自定义相册图标的 icon 值是否为本地图片路径（内置图标 key 不算）。 */
    fun isLocalImage(entry: String?): Boolean {
        val value = entry?.trim().orEmpty()
        if (value.isEmpty() || isRemote(value)) return false
        val path = value.removePrefix("file:").substringBefore('?').substringBefore('#')
        return path.endsWith(".jpg", true) || path.endsWith(".jpeg", true) ||
            path.endsWith(".png", true) || path.endsWith(".webp", true) || path.endsWith(".gif", true)
    }

    fun encode(entries: List<String>): String? = DetailPhotoStore.encode(entries)
}
