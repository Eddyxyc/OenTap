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
    ): String = commonFilters(rows, mapId, { it }, { it })

    fun commonFilters(
        rows: Iterable<LchRow>,
        mapId: (kind: String, oldId: Long) -> Long,
        mapCurrency: (Int) -> Int,
        mapBook: (Long) -> Long = { it }
    ): String {
        val values = rows.mapNotNull { row ->
            val name = row.text("text") ?: return@mapNotNull null
            val converted = convertFilterJson(row.text("filter"), mapId, mapCurrency) ?: return@mapNotNull null
            val filter = runCatching {
                val element: JsonElement = JsonParser.parseString(converted)
                element.takeIf { it.isJsonObject }?.asJsonObject
            }.getOrNull() ?: return@mapNotNull null
            // 原版 bookId 把「来源页 + 账本」编码在一个 long 里：
            // (from + 1) * 10^16 + 当前账本 id；旧格式没有编码时按普通账本 id 处理。
            val rawBook = row.long("bookId")
            val scale = 10_000_000_000_000_000L
            val scopeFrom = if (rawBook >= scale) (rawBook / scale).toInt() - 1 else -1
            val scopeBook = if (rawBook >= scale) rawBook % scale else rawBook
            FilterValue(name, filter, row.long("order"), mapBook(scopeBook), scopeFrom)
        }
            .sortedWith(compareBy<FilterValue> { it.order }.thenBy { it.name })
            .map {
                mapOf<String, Any>(
                    "name" to it.name,
                    "filter" to it.filter,
                    "bookId" to it.bookId,
                    "from" to it.from
                )
            }
        return gson.toJson(values)
    }

    /** Convert the obfuscated DetailFilterModel JSON stored by ObjectBox. */
    fun convertFilterJson(
        source: String?,
        mapId: (kind: String, oldId: Long) -> Long = { _, id -> id }
    ): String? = convertFilterJson(source, mapId, { it })

    fun convertFilterJson(
        source: String?,
        mapId: (kind: String, oldId: Long) -> Long,
        mapCurrency: (Int) -> Int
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
        val currencies = input.arrayValues("f1767n")
            .mapNotNull { it.intOrNull() }
            .map { mapCurrency(it) }
            .distinct()
        if (currencies.isNotEmpty()) {
            output.add("currencyIds", JsonArray().apply { currencies.forEach(::add) })
        }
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

    /** 小组件配置（原版 ConfigEntity.DataConfig，4.0.x 存于 voiceMapData）。 */
    data class WidgetData(
        val a1: Int = 0,
        val a2: Int = 3,
        val a3: Int = 5,
        val style: Int = 0,
        val action: Int = 0,
        val color: Boolean = false,
        val alpha: Int = 90,
        val match: Boolean = false,
        val book: Long = 0L
    )

    /**
     * 原版首页模块顺序 JSON（{"list":[{"order":0,"type":8},...]}）转成一点记
     * Settings.homeOrder 使用的逗号串（按 order 排序的 type）。
     */
    fun homeOrder(raw: String?): String? {
        val list = orderedList(raw) ?: return null
        val types = list.mapIndexedNotNull { index, item ->
            val type = item.intAny("type") ?: return@mapIndexedNotNull null
            (item.intAny("order") ?: index) to type
        }.sortedWith(compareBy<Pair<Int, Int>> { it.first }).map { it.second }
        return types.takeIf { it.isNotEmpty() }?.joinToString(",")
    }

    /**
     * 原版报表卡片顺序 JSON（type 4 支出 / 5 收入 / 6 结余 / 7 小结）转成一点记
     * ExtraPrefs.chartHomeCards 使用的 0..3 逗号串。
     */
    fun chartCards(raw: String?): String? {
        val list = orderedList(raw) ?: return null
        val cards = list.mapIndexedNotNull { index, item ->
            val type = item.intAny("type") ?: return@mapIndexedNotNull null
            val card = when (type) {
                in 4..7 -> type - 4
                in 0..3 -> type
                else -> return@mapIndexedNotNull null
            }
            (item.intAny("order") ?: index) to card
        }.sortedWith(compareBy<Pair<Int, Int>> { it.first }).map { it.second }.distinct()
        return cards.takeIf { it.isNotEmpty() }?.joinToString(",")
    }

    /** 原版首页快捷入口 JSON（{"list":[4,7,6,5]}）转成一点记 QuickEntryStore 需要的数组。 */
    fun quickEntries(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val root = runCatching { JsonParser.parseString(raw) }.getOrNull() ?: return null
        val array = when {
            root.isJsonArray -> root.asJsonArray
            root.isJsonObject -> root.asJsonObject.get("list")?.takeIf { it.isJsonArray }?.asJsonArray
            else -> null
        } ?: return null
        val ids = array.mapNotNull { it.intOrNull() }
        return if (ids.isEmpty()) null else gson.toJson(ids)
    }

    /** 解析原版 DataConfig / 小组件配置 JSON，兼容 4.0.8 混淆字段名与语义字段名。 */
    fun widgetData(raw: String?): WidgetData? {
        if (raw.isNullOrBlank()) return null
        val input = runCatching { JsonParser.parseString(raw) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        if (input.size() == 0) return null
        return WidgetData(
            a1 = input.intAny("a1", "f2091a1") ?: 0,
            a2 = input.intAny("a2", "f2092a2") ?: 3,
            a3 = input.intAny("a3") ?: 5,
            style = input.intAny("style") ?: 0,
            action = input.intAny("action") ?: 0,
            color = input.booleanValue("color") ?: false,
            alpha = (input.intAny("alpha") ?: 90).coerceIn(0, 100),
            match = input.booleanValue("match") ?: false,
            book = input.longValue("book") ?: 0L
        )
    }

    /**
     * 旧版 ConfigEntity.detailRestart（DetailRestartClearConfig）字段名与
     * DetailRestartConfig 不同；备份缺少实体表时作为回退。
     * 返回顺序与一点记 arrays.restart_config 一致：金额、备注、图片、日期、标签、成员、商家。
     */
    fun restartFlagsFromConfig(raw: String?): BooleanArray? {
        if (raw.isNullOrBlank()) return null
        val input = runCatching { JsonParser.parseString(raw) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        fun flag(key: String, default: Boolean) = input.booleanValue(key) ?: default
        return booleanArrayOf(
            flag("amount", true),
            flag("remark", true),
            flag("img", true),
            flag("date", false),
            flag("tag", false),
            flag("member", false),
            flag("shop", false)
        )
    }

    /**
     * 小星自定义图标键 iw7c_1..iw7c_155 对应资源 ic_type_custom1..154 / ic_default_budget；
     * 一点记分类图标选择页使用资源名，这里在导入时统一成后者。其它内置键/图片路径原样保留。
     */
    fun categoryIcon(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val match = Regex("""^iw7c_(\d+)$""").matchEntire(value) ?: return value
        val index = match.groupValues[1].toIntOrNull()
        return when {
            index == 155 -> "ic_default_budget"
            index != null && index in 1..154 -> "ic_type_custom$index"
            else -> value
        }
    }

    private fun orderedList(raw: String?): List<JsonObject>? {
        if (raw.isNullOrBlank()) return null
        val root = runCatching { JsonParser.parseString(raw) }.getOrNull() ?: return null
        val list = when {
            root.isJsonObject -> root.asJsonObject.get("list")?.takeIf { it.isJsonArray }?.asJsonArray
            root.isJsonArray -> root.asJsonArray
            else -> null
        } ?: return null
        val objects = list.mapNotNull { it.takeIf { element -> element.isJsonObject }?.asJsonObject }
        return objects.takeIf { it.isNotEmpty() }
    }

    private fun JsonObject.intAny(vararg keys: String): Int? {
        for (key in keys) {
            val value = get(key) ?: continue
            if (value.isJsonNull) continue
            if (!value.isJsonPrimitive) continue
            val primitive = value.asJsonPrimitive
            val parsed = if (primitive.isNumber) runCatching { primitive.asInt }.getOrNull()
                else primitive.asString.trim().toIntOrNull()
            if (parsed != null) return parsed
        }
        return null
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

    private data class FilterValue(
        val name: String,
        val filter: JsonObject,
        val order: Long,
        val bookId: Long,
        val from: Int
    )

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

    /**
     * 明细 memberAmount JSON（原版 MemberAmountEntity$Data，字段 data[].{memberId,amount,custom}）
     * 里的旧成员 id 重映射为一点记新 id；无法映射的条目丢弃。
     */
    fun remapMemberAmount(
        raw: String?,
        mapMember: (Long) -> Long
    ): String? {
        if (raw.isNullOrBlank()) return null
        val root = runCatching { JsonParser.parseString(raw) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val key = when {
            root.get("data")?.isJsonArray == true -> "data"
            root.get("Data")?.isJsonArray == true -> "Data"
            else -> return null
        }
        val items = root.getAsJsonArray(key)
        val output = JsonArray()
        for (element in items) {
            if (!element.isJsonObject) continue
            val item = element.asJsonObject
            val oldId = item.get("memberId")?.longOrNull() ?: continue
            val newId = mapMember(oldId)
            if (newId <= 0L) continue
            val copy = JsonObject()
            copy.addProperty("memberId", newId)
            item.get("amount")?.takeIf { it.isJsonPrimitive }?.let { copy.add("amount", it) }
            item.get("custom")?.takeIf { it.isJsonPrimitive }?.let { copy.add("custom", it) }
            output.add(copy)
        }
        if (output.size() == 0) return null
        val result = JsonObject()
        result.add(key, output)
        return gson.toJson(result)
    }
}
