package com.oentap.ledger.transfer.lch

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.oentap.ledger.data.entity.ConfigEntity
import com.oentap.ledger.data.entity.CurrencyEntity
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Pure data conversions for the parts of a 小星 `.lch` backup that are stored
 * outside the ledger rows.  Keeping these conversions independent from Room
 * makes the field mapping testable without an Android database.
 */
internal object LchSupplementConverters {
    private val gson = Gson()
    private val dateFormats = listOf(
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd",
        // Gson's default Date adapter used by the original app.
        "MMM d, yyyy hh:mm:ss a",
        "MMM dd, yyyy hh:mm:ss a",
        "MMM d, yyyy HH:mm:ss",
        "MMM dd, yyyy HH:mm:ss"
    )

    /** Convert the singleton ObjectBox ConfigEntity to the Room representation. */
    fun config(row: LchRow): ConfigEntity = ConfigEntity(
        id = row.long("id").takeIf { it > 0L } ?: 1L,
        monthStart = row.int("monthStart").coerceIn(1, 28),
        accountSort = row.int("accountSort").coerceIn(0, 2),
        homeOrder = row.text("homeOrder"),
        chartOrder = row.text("chartOrder"),
        detailAction = row.text("detailAction"),
        hideBudget = row.flag("hideBudget"),
        hideBudgetItem = row.flag("hideBudgetItem"),
        hideQuickEntry = row.flag("hideQuickEntry"),
        showPraise = row.intOrNull("showPraise")?.let { it != 0 } ?: true,
        bxNotInclude = row.flag("bxNotInclude"),
        bxNotShow = row.flag("bxNotShow"),
        voiceMapData = row.text("voiceMapData"),
        smsFilter = row.text("smsFilter"),
        headUrl = row.text("headUrl"),
        firstStart = row.long("firstStart"),
        useDayCache = row.int("useDayCache"),
        homeRefresh = row.intOrNull("homeRefresh")
    )

    /** Convert a CurrencyEntity while preserving all fields, including custom currencies. */
    fun currency(row: LchRow): CurrencyEntity = CurrencyEntity(
        id = row.long("id"),
        name = row.text("name").orEmpty(),
        code = row.text("code").orEmpty(),
        rate = row.amount("rate").toFloat().takeIf { it.isFinite() && it > 0f } ?: 1f,
        order = row.long("order"),
        use = row.flag("use"),
        auto = row.intOrNull("auto")?.let { it != 0 } ?: true,
        custom = row.flag("custom"),
        isDelete = row.flag("isDelete")
    )

    /**
     * Serialize CommonRemarkEntity rows in the format consumed by
     * [com.oentap.ledger.extra.CommonRemarkStore].  The source has a per-book
     * relation, while the current UI has one global list, so duplicate remarks
     * are collapsed deterministically by their earliest order.
     */
    fun commonRemarks(rows: Iterable<LchRow>): String {
        val values = rows.mapNotNull { row ->
            val remark = row.text("remark") ?: return@mapNotNull null
            remark to row.long("order")
        }
            .groupBy { it.first }
            .map { (remark, values) -> remark to values.minOf { it.second } }
            .sortedWith(compareBy<Pair<String, Long>> { it.second }.thenBy { it.first })
            .map { mapOf("remark" to it.first, "order" to it.second) }
        return gson.toJson(values)
    }

    /**
     * Convert CommonFilterEntity rows to the JSON array used by SavedFilter.
     * [mapId] remaps source-local ids to Room ids.  Passing the identity mapper
     * is valid for a preview or when the caller has no remapping to perform.
     */
    fun commonFilters(
        rows: Iterable<LchRow>,
        mapId: (kind: String, oldId: Long) -> Long = { _, id -> id }
    ): String {
        val values = rows.mapNotNull { row ->
            val name = row.text("text") ?: return@mapNotNull null
            val converted = convertFilterJson(row.text("filter"), mapId) ?: return@mapNotNull null
            val filter = runCatching {
                val element: JsonElement = JsonParser.parseString(converted)
                element.takeIf { it.isJsonObject }?.asJsonObject
            }.getOrNull() ?: return@mapNotNull null
            FilterValue(name, filter, row.long("order"))
        }
            .sortedWith(compareBy<FilterValue> { it.order }.thenBy { it.name })
            .map { mapOf<String, Any>("name" to it.name, "filter" to it.filter) }
        return gson.toJson(values)
    }

    /** Convert the obfuscated DetailFilterModel JSON stored by ObjectBox. */
    fun convertFilterJson(
        source: String?,
        mapId: (kind: String, oldId: Long) -> Long = { _, id -> id }
    ): String? {
        if (source.isNullOrBlank()) return null
        val input = runCatching { JsonParser.parseString(source).takeIf { it.isJsonObject }?.asJsonObject }
            .getOrNull() ?: return null
        val output = JsonObject()

        input.longValue("f1757a")?.let { output.addProperty("dateStart", it) }
        input.longValue("f1758b")?.let { output.addProperty("dateEnd", it) }
        input.doubleValue("c")?.let { output.addProperty("amountMin", it) }
        input.doubleValue("d")?.let { output.addProperty("amountMax", it) }
        input.stringValue("f1759e")?.let { output.addProperty("remark", it) }
        input.stringValue("v")?.let { output.addProperty("address", it) }
        input.stringValue("f1775w")?.let { output.addProperty("link", it) }

        copyLongIds(input, output, "f1760f", "bookIds", "book", mapId)
        copyLongIds(input, output, "f1761h", "typeIds", "itemType", mapId)
        copyLongIds(input, output, "f1762i", "accountIds", "account", mapId)
        copyLongIds(input, output, "f1763j", "tagIds", "tag", mapId)
        copyLongIds(input, output, "f1764k", "memberIds", "member", mapId)
        copyLongIds(input, output, "f1765l", "shopIds", "shop", mapId)
        copyInts(input, output, "g", "froms")
        copyInts(input, output, "f1766m", "bx")
        copyInts(input, output, "f1767n", "currencyIds")
        copyInts(input, output, "f1770q", "budgetFlags")
        copyInts(input, output, "f1773t", "preFlags")
        copyInts(input, output, "f1774u", "checkFlags")
        input.intValue("f1772s")?.takeIf { it >= 0 }?.let { detailType ->
            output.add("detailTypes", JsonArray().apply { add(detailType) })
        }
        input.booleanValue("f1768o")?.let { output.addProperty("refund", it) }
        input.booleanValue("f1769p")?.let { output.addProperty("preferential", it) }
        input.booleanValue("f1771r")?.let { output.addProperty("include", it) }
        input.booleanValue("f1776x")?.let { output.addProperty("image", it) }
        return gson.toJson(output)
    }

    private fun copyLongIds(
        input: JsonObject,
        output: JsonObject,
        sourceKey: String,
        targetKey: String,
        kind: String,
        mapId: (String, Long) -> Long
    ) {
        val values = input.arrayValues(sourceKey)
            .mapNotNull { it.longOrNull() }
            .map { mapId(kind, it) }
            .filter { it > 0L }
            .distinct()
        if (values.isNotEmpty()) output.add(targetKey, JsonArray().apply { values.forEach(::add) })
    }

    private fun copyInts(input: JsonObject, output: JsonObject, sourceKey: String, targetKey: String) {
        val values = input.arrayValues(sourceKey).mapNotNull { it.intOrNull() }
        if (values.isNotEmpty()) output.add(targetKey, JsonArray().apply { values.forEach(::add) })
    }

    private data class FilterValue(val name: String, val filter: JsonObject, val order: Long)

    private fun JsonObject.arrayValues(key: String): List<JsonElement> {
        val value = get(key) ?: return emptyList()
        return if (value.isJsonArray) value.asJsonArray.toList() else listOf(value)
    }

    private fun JsonElement.longOrNull(): Long? = when {
        !isJsonPrimitive -> null
        asJsonPrimitive.isNumber -> runCatching { asLong }.getOrNull()
        else -> asString.trim().toLongOrNull()
    }

    private fun JsonElement.intOrNull(): Int? = longOrNull()?.toInt()

    private fun JsonObject.longValue(key: String): Long? = get(key)?.let { element ->
        element.longOrNull() ?: element.asStringOrNull()?.let(::parseDate)
    }

    private fun JsonObject.doubleValue(key: String): Double? = get(key)?.let { element ->
        if (!element.isJsonPrimitive) null else runCatching { element.asDouble }.getOrNull()
    }?.takeIf { it.isFinite() }

    private fun JsonObject.intValue(key: String): Int? = get(key)?.intOrNull()

    private fun JsonObject.booleanValue(key: String): Boolean? = get(key)?.let { element ->
        if (!element.isJsonPrimitive) null
        else if (element.asJsonPrimitive.isBoolean) element.asBoolean
        else element.asString.trim().toIntOrNull()?.let { it != 0 }
    }

    private fun JsonObject.stringValue(key: String): String? = get(key)?.asStringOrNull()
        ?.takeIf { it.isNotBlank() }

    private fun JsonElement.asStringOrNull(): String? =
        if (isJsonPrimitive) runCatching { asString }.getOrNull() else null

    private fun parseDate(value: String): Long? {
        for (pattern in dateFormats) {
            val result = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }.parse(value)?.time
            }.getOrNull()
            if (result != null) return result
        }
        return null
    }
}
