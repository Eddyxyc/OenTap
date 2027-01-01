package com.oentap.ledger.extra

import android.content.Context
import com.oentap.ledger.app.PreferenceFiles
import android.content.SharedPreferences
import com.oentap.ledger.chart.ChartDimension

/**
 * extra 包页面用到的本地设置。
 *
 * 原版这些键分散在 Settings（x9.d）与 AppConfigEntity 里；新工程为了不改 core/Settings.kt，
 * 使用独立的 SharedPreferences 保存，并沿用原来的键名，
 * 后续如需并入 core.Settings 只要同键搬迁即可。
 *
 * 主要使用方：
 * - [RemarkSettingActivity]：备注三开关；
 * - [ChartHomeSettingActivity]：报表首页页签顺序；
 * - [SearchFilterActivity]：常用筛选方案。
 */
class ExtraPrefs(context: Context) {

    private val sp: SharedPreferences =
        PreferenceFiles.open(context, PreferenceFiles.EXTRA)

    // ---------------- 备注设置（原版 x9.d.X / Y / Z） ----------------

    /** 显示历史备注（原版 setting_remark_link）。 */
    var remarkLink: Boolean
        get() = sp.getBoolean(KEY_REMARK_LINK, true)
        set(value) {
            sp.edit().putBoolean(KEY_REMARK_LINK, value).apply()
        }

    /** 仅输入后显示历史备注（原版 x9.d.Y）。 */
    var remarkLinkEmpty: Boolean
        get() = sp.getBoolean(KEY_REMARK_LINK_EMPTY, false)
        set(value) {
            sp.edit().putBoolean(KEY_REMARK_LINK_EMPTY, value).apply()
        }

    /** 显示常用备注（原版 setting_remark_common_title）。 */
    var remarkCommon: Boolean
        get() = sp.getBoolean(KEY_REMARK_COMMON, true)
        set(value) {
            sp.edit().putBoolean(KEY_REMARK_COMMON, value).apply()
        }

    // ---------------- 自定义报表首页 ----------------

    /** 报表首页页签顺序（逗号分隔的 [ChartDimension] 名，默认与原版一致）。 */
    var chartHomeOrder: String
        get() = sp.getString(KEY_CHART_HOME_ORDER, DEFAULT_CHART_ORDER).orEmpty()
        set(value) {
            sp.edit().putString(KEY_CHART_HOME_ORDER, value).apply()
        }

    /** 解析后的页签顺序；非法项会被丢弃，缺失项按默认顺序补齐。 */
    fun chartOrder(): List<ChartDimension> {
        val parsed = chartHomeOrder.split(",")
            .mapNotNull { ChartDimension.ofName(it.trim()) }
            .distinct()
        val missing = ChartDimension.TAB_ORDER.filter { it !in parsed }
        return parsed + missing
    }

    fun setChartOrder(order: List<ChartDimension>) {
        chartHomeOrder = order.joinToString(",") { it.name }
    }

    /** 报表首页卡片顺序（原版 ConfigEntity.chartData.list；0=支出 1=收入 2=结余 3=小结）。 */
    var chartHomeCards: String
        get() = sp.getString(KEY_CHART_HOME_CARDS, DEFAULT_CHART_CARDS).orEmpty()
        set(value) {
            sp.edit().putString(KEY_CHART_HOME_CARDS, value).apply()
        }

    fun chartCardOrder(): List<Int> {
        val parsed = chartHomeCards.split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it in CARD_INDEXES }
            .distinct()
        return parsed + CARD_INDEXES.filter { it !in parsed }
    }

    fun setChartCardOrder(order: List<Int>) {
        chartHomeCards = order.joinToString(",") { it.toString() }
    }

    // ---------------- 高级筛选 ----------------

    /** 常用筛选方案（JSON 数组，见 [SavedFilter]）。 */
    var commonFilters: String
        get() = sp.getString(KEY_COMMON_FILTERS, "").orEmpty()
        set(value) {
            sp.edit().putString(KEY_COMMON_FILTERS, value).apply()
        }

    private companion object {

        const val KEY_CHART_HOME_CARDS = "chart_home_cards"
        const val DEFAULT_CHART_CARDS = "0,1,2,3"
        val CARD_INDEXES = listOf(0, 1, 2, 3)

        const val KEY_REMARK_LINK = "remark_link"
        const val KEY_REMARK_LINK_EMPTY = "remark_link_empty"
        const val KEY_REMARK_COMMON = "remark_common"

        const val KEY_CHART_HOME_ORDER = "chart_home_order"
        const val KEY_COMMON_FILTERS = "search_filter_common"

        const val DEFAULT_CHART_ORDER = "ITEM_TYPE,TYPE,TAG,MEMBER,SHOP,ACCOUNT"
    }
}
