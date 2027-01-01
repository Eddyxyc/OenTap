package com.oentap.ledger.transfer.lch

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Read the committed LMDB B-tree without opening the user's database for writing.
 * ObjectBox keys use network order. LMDB pages and FlatBuffers use little endian.
 * Schema layout follows objectbox-backup-dump (pi, MIT).
 */
internal class ObjectBoxReader(private val input: ByteBuffer) {
    private val db = input.order(ByteOrder.LITTLE_ENDIAN)
    private val word = when {
        db.getInt(16) == MAGIC -> 8
        db.getInt(12) == MAGIC -> 4
        else -> throw IllegalArgumentException("无法识别 ObjectBox 数据库")
    }
    private val header = word + 8
    private val pageSize = db.getInt(header + 8 + 2 * word)
    private val schemas = mutableMapOf<Int, Schema>()
    private val visited = mutableSetOf<Int>()
    private val rows = mutableMapOf<String, MutableList<LchRow>>()
    private val relations = mutableMapOf<Int, MutableMap<Long, MutableSet<Long>>>()
    private var recordCount = 0
    private var textBytes = 0L

    private data class Schema(val name: String, val fields: Map<Int, Field>)
    private data class Field(val name: String, val type: Int)

    fun read(): Map<String, List<LchRow>> {
        require(pageSize in 1024..65536 && pageSize.countOneBits() == 1)
        val rootOffset = header + 8 + 2 * word + 2 * (8 + 5 * word) - word
        val txOffset = rootOffset + 2 * word
        val meta = listOf(0, pageSize).filter {
            db.getInt(it + header) == MAGIC && db.u16(it + word + 2) == 8
        }.maxBy { db.word(it + txOffset) }
        val root = db.word(meta + rootOffset)
        walk(root, 0)
        mergeRelations()
        val detail = schemas.values.single { it.name == "DetailEntity" }
        val names = detail.fields.values.map { it.name }
        require(names.containsAll(listOf("time", "amount", "detailType")))
        return rows
    }

    private fun ByteBuffer.word(offset: Int) = if (word == 8) getLong(offset) else getInt(offset).toLong() and 0xffffffffL
    private fun ByteBuffer.u16(offset: Int) = getShort(offset).toInt() and 0xffff

    private fun pageOffset(page: Long): Int {
        require(page >= 2 && page < db.limit() / pageSize)
        val offset = page.toInt() * pageSize
        require(db.word(offset) == page)
        return offset
    }

    private fun walk(page: Long, depth: Int) {
        val start = pageOffset(page)
        require(depth < 32 && visited.add(start))
        val flags = db.u16(start + word + 2)
        require(flags == 1 || flags == 2)
        val lower = db.u16(start + word + 4)
        val upper = db.u16(start + word + 6)
        require(lower in header..upper && upper <= pageSize && lower % 2 == 0)
        for (slot in header until lower step 2) {
            val offset = db.u16(start + slot)
            require(offset in upper..pageSize - 8)
            val node = start + offset
            val valueSize = db.getInt(node)
            val nodeFlags = db.u16(node + 4)
            if (flags == 1) {
                val child = (valueSize.toLong() and 0xffffffffL) or (nodeFlags.toLong() shl 32)
                walk(child, depth + 1)
                continue
            }
            val keySize = db.u16(node + 6)
            val keyStart = node + 8
            // 关系键是 12 字节且首字节 0x08；对象 id > UInt32.MAX 的记录键也是 12 字节
            // （4 字节 type + 8 字节大端 id，首字节 0x18），不能一律当关系跳过。
            if (keySize == 12 && (db.get(keyStart).toInt() and 0xff) == 0x08) {
                require(offset + 8 + 12 <= pageSize)
                readRelation(keyStart)
                continue
            }
            if (keySize != 8 && keySize != 12) continue // ordinary indexes have longer keys
            val dataStart = keyStart + keySize
            require(offset + 8 + keySize <= pageSize)
            val type = Integer.reverseBytes(db.getInt(keyStart))
            val id = if (keySize == 12) {
                java.lang.Long.reverseBytes(db.getLong(keyStart + 4))
            } else {
                Integer.reverseBytes(db.getInt(keyStart + 4)).toLong() and 0xffffffffL
            }
            if (id == 0L) continue
            val schema = if (type == 0) null else {
                // 64 位 id 对象键的 type 低位置 1（如 0x18000055），不能按 8 字节键的
                // 0xffff0003 掩码过滤；允许低 2 位为 0/1，schema 下标右移两位即可。
                if ((type and 0xffff0002.toInt()) != 0x18000000) continue
                schemas[(type and 0xffff) / 4] ?: continue
            }
            require(valueSize in 4..4 * 1024 * 1024)
            val pos = if (nodeFlags == 1) {
                require(offset + 8 + keySize + word <= pageSize)
                val overflow = pageOffset(db.word(dataStart))
                require(db.u16(overflow + word + 2) == 4)
                val count = db.getInt(overflow + word + 4)
                require(count in 1..db.limit() / pageSize && valueSize <= count * pageSize - header)
                overflow + header
            } else {
                require(nodeFlags == 0 && offset + 8 + keySize + valueSize <= pageSize)
                dataStart
            }
            require(pos <= db.limit() - valueSize)
            val slice = db.duplicate()
            slice.position(pos)
            slice.limit(pos + valueSize)
            val fb = Table(slice.slice().order(ByteOrder.LITTLE_ENDIAN))
            if (schema == null) {
                val model = fb.schema() ?: continue
                require(id <= 16383 && schemas.put(id.toInt(), model) == null)
            } else {
                require(++recordCount <= 100_000)
                val row = fb.record(id, schema)
                rows.getOrPut(schema.name) { mutableListOf() }.add(row)
            }
        }
    }

    private fun readRelation(key: Int) {
        if ((db.get(key).toInt() and 0xff) != 0x08) return
        val descriptor = db.get(key + 3).toInt() and 0xff
        if ((descriptor and 3) != 0) return // direction 2 is the reverse index
        val relationId = descriptor ushr 2
        val source = db.u32be(key + 4)
        val target = db.u32be(key + 8)
        if (source <= 0 || target <= 0) return
        relations.getOrPut(relationId) { mutableMapOf() }
            .getOrPut(source) { linkedSetOf() }
            .add(target)
    }

    private fun mergeRelations() {
        for ((relationId, bySource) in relations) {
            val field = RELATION_FIELDS[relationId] ?: continue
            val table = rows[field.first] ?: continue
            for (row in table) {
                val targets = bySource[row.id] ?: continue
                row.addIds(field.second, targets)
            }
        }
    }

    private fun ByteBuffer.u32be(offset: Int): Long =
        ((get(offset).toLong() and 0xff) shl 24) or
            ((get(offset + 1).toLong() and 0xff) shl 16) or
            ((get(offset + 2).toLong() and 0xff) shl 8) or
            (get(offset + 3).toLong() and 0xff)

    private inner class Table(val b: ByteBuffer) {
        private val root = b.getInt(0)

        // Vtables may be shared and can follow a table. Their delta is signed.
        private fun field(table: Int, index: Int): Int? {
            val vt = table - b.getInt(table)
            val relative = 4 + index * 2
            if (relative >= b.u16(vt)) return null
            val offset = b.u16(vt + relative)
            if (offset == 0) return null
            require(offset >= 4 && offset < b.u16(vt + 2))
            return table + offset
        }

        private fun target(p: Int): Int {
            val offset = b.getInt(p)
            require(offset in 4..b.limit() - p - 4)
            return p + offset
        }

        private fun string(p: Int): String {
            val pos = target(p)
            val n = b.getInt(pos)
            require(n in 0..minOf(262144, b.limit() - pos - 4))
            textBytes += n
            require(textBytes <= 24L * 1024 * 1024)
            val bytes = ByteArray(n)
            b.position(pos + 4)
            b.get(bytes)
            return String(bytes, Charsets.UTF_8)
        }

        fun schema(): Schema? {
            val name = string(field(root, 3) ?: return null)
            if (name !in SUPPORTED) return null
            val vector = target(requireNotNull(field(root, 4)))
            val n = b.getInt(vector)
            require(n in 1..512)
            val fields = mutableMapOf<Int, Field>()
            for (i in 1..n) {
                val property = target(vector + 4 * i)
                val uid = b.getInt(field(property, 1) ?: continue)
                val key = string(field(property, 6) ?: continue)
                val kind = b.getInt(field(property, 7) ?: continue) and 255
                require(uid in 1..4096)
                fields[uid - 1] = Field(key, kind)
            }
            return Schema(name, fields)
        }

        fun record(id: Long, schema: Schema): LchRow {
            val values = mutableMapOf<String, Any>()
            for ((slot, property) in schema.fields) {
                val pos = field(root, slot) ?: continue
                val value: Any = when (property.type) {
                    1, 2 -> b.get(pos).toInt()
                    3, 4 -> b.u16(pos)
                    5 -> b.getInt(pos)
                    6, 10, 11 -> b.getLong(pos)
                    7 -> b.getFloat(pos)
                    8 -> b.getDouble(pos)
                    9 -> string(pos)
                    else -> continue
                }
                values[property.name] = value
            }
            require((values["id"] as? Number)?.toLong()?.let { it == id } != false)
            return LchRow(id, values)
        }
    }

    companion object {
        private const val MAGIC = -1091583778 // 0xBEEFC0DE
        private val SUPPORTED = setOf(
            "AccountBookEntity", "AccountEntity", "TypeEntity", "ItemTypeEntity",
            "DetailEntity", "ShopEntity", "ShopGroupEntity", "MemberEntity",
            "TagEntity", "TagGroupEntity", "CycleEntity", "TemplateEntity",
            "BudgetItemEntity", "BudgetGroupEntity", "AutoTypeMapEntity",
            "AutoAccountMapEntity", "AutoBookMapEntity", "AutoMemberMapEntity",
            "AutoRemarkMapEntity", "AutoShopMapEntity", "AutoTagMapEntity",
            "ItemTypeAccountMapEntity", "ItemTypeMemberMapEntity",
            "ItemTypeShopMapEntity", "ImportTypeMapEntity", "DetailLinkEntity",
            "LocationEntity", "ConfigEntity", "CommonRemarkEntity",
            "CommonFilterEntity", "SmsEntity", "AutoDraftEntity",
            "CreditManageFeeEntity", "AccountBalanceNotifyEntity",
            "AccountBalanceEditEntity", "DetailRestartConfig",
            "AccountGroupEntity", "CurrencyEntity", "AppConfigEntity",
            "ChartSummaryEntity", "ImportBillEntity", "BudgetEntity",
            "SearchHistoryEntity"
        )
        private val RELATION_FIELDS = mapOf(
            1 to ("DetailEntity" to "memberIds"),
            4 to ("ItemTypeMemberMapEntity" to "memberIds"),
            5 to ("DetailEntity" to "tagIds"),
            10 to ("TemplateEntity" to "memberIds"),
            11 to ("TemplateEntity" to "tagIds"),
            13 to ("AutoTagMapEntity" to "tagIds"),
            14 to ("AutoMemberMapEntity" to "memberIds"),
            15 to ("TagGroupEntity" to "tagIds")
        )
    }
}

internal class LchRow(val id: Long, values: Map<String, Any>) {
    private val values = values.toMutableMap()

    fun text(key: String) = (values[key] as? String)?.takeIf { it.isNotBlank() }
    fun has(key: String) = values.containsKey(key)
    fun long(key: String) = (values[key] as? Number)?.toLong() ?: 0L
    fun intOrNull(key: String) = (values[key] as? Number)?.toInt()
    fun int(key: String) = intOrNull(key) ?: 0
    fun flag(key: String) = int(key) != 0
    fun amount(key: String): Double {
        val value = (values[key] as? Number)?.toDouble() ?: 0.0
        require(value.isFinite())
        return value
    }
    fun ids(key: String): List<Long> = when (val value = values[key]) {
        is Collection<*> -> value.mapNotNull { item ->
            (item as? Number)?.toLong() ?: item?.toString()?.trim()?.toLongOrNull()
        }
        is Array<*> -> value.mapNotNull { item ->
            (item as? Number)?.toLong() ?: item?.toString()?.trim()?.toLongOrNull()
        }
        is LongArray -> value.toList()
        is IntArray -> value.map { it.toLong() }
        is String -> parseLchIds(value)
        else -> emptyList()
    }.filter { it > 0 }.distinct()

    fun addIds(key: String, extra: Collection<Long>) {
        val merged = (ids(key) + extra).filter { it > 0 }.distinct()
        if (merged.isNotEmpty()) values[key] = merged
    }

    val book get() = long("accountBookId").takeIf { it > 0 } ?: long("bookId")
}
