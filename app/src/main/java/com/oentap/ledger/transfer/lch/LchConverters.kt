package com.oentap.ledger.transfer.lch

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.oentap.ledger.budget.cycle.CycleDetailModel
import java.text.SimpleDateFormat
import java.util.Locale

internal fun parseLchIds(value: String?): List<Long> =
    value.orEmpty().let { text ->
        Regex("-?\\d+").findAll(text)
            .mapNotNull { it.value.toLongOrNull() }
            .filter { it > 0 }
            .distinct()
            .toList()
    }

/**
 * 小星 4.x 的 CycleEntity.data 使用混淆后的 Gson 字段名。
 * 这里把它转换成一点记的语义化 CycleDetailModel，同时重映射所有本地 id。
 */
internal object LchCycleDataConverter {
    private val timePatterns = listOf(
        "yyyy-MM-dd HH:mm:ss",
        "MMM dd, yyyy hh:mm:ss a",
        "MMM dd, yyyy HH:mm:ss",
        "yyyy-MM-dd'T'HH:mm:ss"
    )

    fun image(source: String?): String? {
        val root = parseObject(source) ?: return null
        return root.rawString("img")
    }

    fun accountIds(source: String?): List<Long> {
        val root = parseObject(source) ?: return emptyList()
        return (root.firstIds("f1698e", "f2501e", "e") + root.firstIds("f1699f", "f2502f", "f"))
            .distinct()
    }

    /** 模板里的账本 id（旧版 f1705m / 4.0.x f2508m）；老数据 CycleEntity.bookId 可能为 0。 */
    fun bookId(source: String?): Long {
        val root = parseObject(source) ?: return 0L
        return root.firstLong("f1705m", "f2508m", "m")?.takeIf { it > 0 } ?: 0L
    }

    /** data 无法解析时仍保留周期任务壳，用最小模板让任务可见并可编辑/删除。 */
    fun fallback(bookId: Long, accountId: Long, time: Long): String = CycleDetailModel(
        time = time.takeIf { it > 0 } ?: System.currentTimeMillis(),
        bookId = bookId,
        accountId = accountId
    ).toJson()

    fun convert(
        source: String?,
        bookId: Long,
        mapId: (String, Long) -> Long,
        mapCurrency: (Int) -> Int = { it },
        mapImage: (String?) -> String? = { it },
        fallbackTime: Long = System.currentTimeMillis()
    ): String? {
        val root = parseObject(source) ?: return null
        val time = root.firstLong("f1696a", "f2499a", "a")
            ?.takeIf { it > 0 }
            ?: parseTime(root.firstString("f1696a", "f2499a", "a"))
            ?: fallbackTime
        val memberIds = root.firstIds("f1703k", "f2506k", "k")
            .map { mapId("member", it) }
            .filter { it > 0 }
        val tagIds = root.firstIds("f1708p", "f2511p", "p")
            .map { mapId("tag", it) }
            .filter { it > 0 }
        val amount = root.firstDouble("g") ?: 0.0
        val currencyAmount = root.firstDouble("f1709q", "f2512q", "q")?.takeIf { it != 0.0 } ?: amount
        val model = CycleDetailModel(
            time = time,
            detailType = root.firstInt("f1697b", "f2500b", "b") ?: 0,
            typeId = mapId("type", root.firstLong("c") ?: 0L),
            itemTypeId = mapId("itemType", root.firstLong("d") ?: 0L),
            accountId = mapId("account", root.firstLong("f1698e", "f2501e", "e") ?: 0L),
            account2Id = mapId("account", root.firstLong("f1699f", "f2502f", "f") ?: 0L),
            shopId = mapId("shop", root.firstLong("f1713u", "f2516u", "u") ?: 0L),
            bookId = bookId,
            amount = amount,
            currency = mapCurrency(root.firstInt("f1700h", "f2503h", "h") ?: 0),
            currencyAmount = currencyAmount,
            accountAmount = root.firstDouble("f1715x", "f2518x", "x") ?: currencyAmount,
            accountAmount2 = root.firstDouble("f1716y", "f2519y", "y") ?: 0.0,
            isReimbursement = root.firstBool("f1701i", "f2504i", "i") ?: false,
            isNotInclude = root.firstBool("f1712t", "f2515t", "t") ?: false,
            bx = root.firstInt("f1702j", "f2505j", "j") ?: 0,
            isPre = root.firstBool("f1711s", "f2514s", "s") ?: false,
            preferentialAmount = root.firstDouble("v") ?: 0.0,
            img = mapImage(root.rawString("img")),
            remark = root.firstString("f1704l", "f2507l", "l"),
            memberIds = memberIds.takeIf { it.isNotEmpty() },
            tagIds = tagIds.takeIf { it.isNotEmpty() },
            memberAmount = root.firstString("f1714w", "f2517w", "w"),
            handlingFee = root.firstDouble("f1706n", "f2509n", "n") ?: 0.0,
            outIncludeHandlingFee = root.firstBool("f1707o", "f2510o", "o") ?: true,
            interest = root.firstDouble("f1710r", "f2513r", "r") ?: 0.0
        )
        return model.toJson()
    }

    private fun parseObject(source: String?): JsonObject? {
        if (source.isNullOrBlank()) return null
        return runCatching {
            val parsed = JsonParser.parseString(source)
            if (parsed.isJsonObject) parsed.asJsonObject else null
        }.getOrNull()
    }

    private fun parseTime(value: String?): Long? {
        if (value.isNullOrBlank()) return null
        for (pattern in timePatterns) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }.parse(value)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    private fun JsonObject.firstString(vararg keys: String): String? {
        for (key in keys) {
            val value = get(key) ?: continue
            if (value.isJsonNull) continue
            if (value.isJsonPrimitive) return value.asString
            return value.toString()
        }
        return null
    }

    private fun JsonObject.rawString(key: String): String? {
        val value = get(key) ?: return null
        if (value.isJsonNull) return null
        return if (value.isJsonPrimitive) value.asString else value.toString()
    }

    private fun JsonObject.firstLong(vararg keys: String): Long? {
        for (key in keys) {
            val value = get(key) ?: continue
            if (value.isJsonNull) continue
            if (value.isJsonPrimitive) {
                val primitive = value.asJsonPrimitive
                if (primitive.isNumber) return primitive.asLong
                primitive.asString.trim().toLongOrNull()?.let { return it }
            }
        }
        return null
    }

    private fun JsonObject.firstInt(vararg keys: String): Int? = firstLong(*keys)?.toInt()

    private fun JsonObject.firstDouble(vararg keys: String): Double? {
        for (key in keys) {
            val value = get(key) ?: continue
            if (value.isJsonNull) continue
            if (value.isJsonPrimitive) {
                val primitive = value.asJsonPrimitive
                val parsed = if (primitive.isNumber) primitive.asDouble
                else primitive.asString.trim().toDoubleOrNull()
                if (parsed != null && parsed.isFinite()) return parsed
            }
        }
        return null
    }

    private fun JsonObject.firstBool(vararg keys: String): Boolean? {
        for (key in keys) {
            val value = get(key) ?: continue
            if (value.isJsonNull) continue
            if (value.isJsonPrimitive) {
                val primitive = value.asJsonPrimitive
                if (primitive.isBoolean) return primitive.asBoolean
                if (primitive.isNumber) return primitive.asInt != 0
                primitive.asString.trim().toBooleanStrictOrNull()?.let { return it }
                primitive.asString.trim().toIntOrNull()?.let { return it != 0 }
            }
        }
        return null
    }

    private fun JsonObject.firstIds(vararg keys: String): List<Long> {
        for (key in keys) {
            val value = get(key) ?: continue
            if (value.isJsonNull) continue
            if (value is JsonArray) {
                val ids = value.mapNotNull { element: JsonElement ->
                    if (element.isJsonPrimitive) {
                        val primitive = element.asJsonPrimitive
                        if (primitive.isNumber) primitive.asLong
                        else primitive.asString.trim().toLongOrNull()
                    } else null
                }.filter { it > 0 }
                if (ids.isNotEmpty()) return ids
            } else if (value.isJsonPrimitive) {
                val ids = parseLchIds(value.asString)
                if (ids.isNotEmpty()) return ids
            }
        }
        return emptyList()
    }
}
