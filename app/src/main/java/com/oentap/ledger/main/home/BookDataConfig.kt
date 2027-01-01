package com.oentap.ledger.main.home

import com.oentap.ledger.core.Settings
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.AccountBookEntity
import org.json.JSONObject

/**
 * 账本级的首页封面配置（原版 entity/ConfigEntity.DataConfig）。
 *
 * 原版把三栏口径 h1/h2/h3、封面配色等存在 AccountBookEntity.dataConfig（JSON 字符串）里，
 * 每个账本独立；我方此前用的是全局 Settings.homeColumn1/2/3。这里补齐 dataConfig 的解析/落库，
 * 首次读取时用全局设置迁移（原版 ConfigEntity.f() 的默认 h1=5/h2=4/h3=3）。
 */
data class BookDataConfig(
    var h1: Int = DEFAULT_H1,
    var h2: Int = DEFAULT_H2,
    var h3: Int = DEFAULT_H3,
    var color: Boolean = false,
    var alpha: Int = 90,
    var style: Int = 0,
) {

    fun toJson(): String = JSONObject().apply {
        put("h1", h1)
        put("h2", h2)
        put("h3", h3)
        put("color", color)
        put("alpha", alpha)
        put("style", style)
    }.toString()

    companion object {
        const val DEFAULT_H1 = 5
        const val DEFAULT_H2 = 4
        const val DEFAULT_H3 = 3

        /** 解析账本 dataConfig；空串/坏 JSON 返回 null，由调用方按默认值新建。 */
        fun parse(raw: String?): BookDataConfig? {
            if (raw.isNullOrBlank()) return null
            return try {
                val json = JSONObject(raw)
                fun int(vararg keys: String, default: Int): Int {
                    for (key in keys) if (json.has(key)) {
                        val value = json.optInt(key, default)
                        if (value in 0..99) return value
                    }
                    return default
                }
                BookDataConfig(
                    h1 = int("h1", "f2093h1", default = DEFAULT_H1),
                    h2 = int("h2", default = DEFAULT_H2),
                    h3 = int("h3", "f2094h3", default = DEFAULT_H3),
                    color = json.optBoolean("color", false),
                    alpha = json.optInt("alpha", 90),
                    style = json.optInt("style", 0),
                )
            } catch (t: Throwable) {
                null
            }
        }

        /** 读账本配置；dataConfig 为空时用全局 Settings 三栏值迁移并落库（原版 b() 的懒创建）。 */
        suspend fun load(db: AppDatabase, bookId: Long, settings: Settings): BookDataConfig {
            val book = db.accountBookDao().find(bookId)
            return load(db, book, settings)
        }

        suspend fun load(db: AppDatabase, book: AccountBookEntity?, settings: Settings): BookDataConfig {
            parse(book?.dataConfig)?.let { return it }
            val created = BookDataConfig(
                h1 = settings.homeColumn1,
                h2 = settings.homeColumn2,
                h3 = settings.homeColumn3,
            )
            if (book != null) {
                // 首次迁移：把旧的全局三栏值写回当前账本，之后切账本各自独立
                db.accountBookDao().update(book.copy(dataConfig = created.toJson()))
            }
            return created
        }

        suspend fun save(db: AppDatabase, bookId: Long, config: BookDataConfig) {
            val book = db.accountBookDao().find(bookId) ?: return
            // 原版 dataConfig 还保存小组件口径 a1/a2/a3 等字段；只更新封面相关键，
            // 保留未知键避免编辑一次封面就抹掉其他配置。
            val merged = try {
                JSONObject(book.dataConfig ?: "{}").apply {
                    put("h1", config.h1)
                    put("h2", config.h2)
                    put("h3", config.h3)
                    put("color", config.color)
                    put("alpha", config.alpha)
                    put("style", config.style)
                }.toString()
            } catch (t: Throwable) {
                config.toJson()
            }
            db.accountBookDao().update(book.copy(dataConfig = merged))
        }
    }
}
