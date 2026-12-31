package com.oentap.ledger.auto.parser

import com.oentap.ledger.data.entity.DetailEntity

/** 数字人民币的交易详情会朗读收支方向和小数点，付款和收款钱包可能同时出现。 */
internal object DigitalYuanParser {
    private const val WALLET = "数字人民币"
    private val signedAmount = Regex("""(收入|支出)[：:]?([¥￥]?[0-9,]+(?:[.点][0-9]{1,2})?元)""")
    private val spokenAmount = Regex("""[¥￥]?[0-9,]+点[0-9]{1,2}元?""")

    fun parse(texts: List<String>, kind: Int): ParserModel? {
        val lines = texts.map { line ->
            val compact = line.replace(" ", "")
            val direction = signedAmount.matchEntire(compact)
            if (direction != null) {
                val sign = if (direction.groupValues[1] == "收入") "+" else "-"
                sign + direction.groupValues[2].replace('点', '.')
            } else if (spokenAmount.matches(compact)) {
                compact.replace('点', '.')
            } else line
        }
        val fields = BillFields(lines)
        val model = CommonAppParser.parse(fields, WALLET, kind) ?: return null
        val title = lines.firstOrNull { it.startsWith("充钱包-") || it.startsWith("存银行-") }
        val bank = title?.substringAfter('-')?.trim()?.takeIf { it.isNotEmpty() }
        val outgoing = fields.value("付款钱包") ?: fields.paymentAccount()
        val incoming = fields.value("收款钱包", "收款方式") ?: fields.receiver()
        when {
            title?.startsWith("充钱包-") == true || "充钱包成功" in lines -> {
                model.entity.detailType = DetailEntity.TYPE_TRANSFER
                model.shop = "充钱包"
                model.account = bank ?: outgoing ?: fields.value("银行卡")
                model.account2 = incoming ?: WALLET
            }
            title?.startsWith("存银行-") == true || "存银行成功" in lines -> {
                model.entity.detailType = DetailEntity.TYPE_TRANSFER
                model.shop = "存银行"
                model.account = outgoing ?: WALLET
                model.account2 = bank ?: incoming ?: fields.value("银行卡")
            }
            model.entity.detailType == DetailEntity.TYPE_INCOME -> {
                model.account = fields.value("退款去向", "退款至", "退款到", "退款方式") ?: incoming ?: WALLET
            }
            else -> {
                model.account = outgoing ?: WALLET
                if (model.entity.detailType == DetailEntity.TYPE_TRANSFER) model.account2 = incoming
            }
        }
        if ("转钱成功" in lines && model.shop == null) {
            val amountIndex = lines.indexOf(fields.displayedAmount())
            val payee = lines.getOrNull(amountIndex + 1)
            if (amountIndex >= 0 && payee?.startsWith("转给") == true) {
                model.shop = payee.removePrefix("转给").trim(' ', '：', ':').ifEmpty { null }
            }
        }
        if (model.multiAccount != null) model.account = null
        if (model.entity.detailType == DetailEntity.TYPE_TRANSFER) model.entity.preferentialAmount = 0.0
        val note = fields.value("转钱附言")?.takeUnless { it == "无" }
        val name = model.entity.remark?.takeIf { it.startsWith("退款") } ?: model.shop
        val reference = listOfNotNull(name, fields.value("商品"), note).distinct().joinToString("-")
        if (reference.isNotEmpty()) model.entity.remark = reference
        return model
    }
}
