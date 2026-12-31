package com.oentap.ledger.auto.parser

import com.oentap.ledger.data.entity.DetailEntity

object NotificationParser {
    fun parse(
        channel: String,
        title: String?,
        content: String?,
        time: Long = System.currentTimeMillis()
    ): ParserModel? {
        val body = content?.takeIf { it.isNotBlank() } ?: title ?: return null
        return BankTextParser.parse(body, channel, time, title)
    }
}

object SmsParser {
    fun parse(
        content: String?,
        channel: String? = null,
        time: Long = System.currentTimeMillis()
    ): ParserModel? {
        if (content.isNullOrBlank()) return null
        return BankTextParser.parse(content, channel ?: "银行短信", time)
    }
}

private object BankTextParser {
    private val rejected = Regex(
        "验证码|校验码|动态码|动态密码|支付密码|失败|未成功|撤销|冲正|已退回|待支付|待付款|未支付|未付款|" +
            "交易关闭|取消交易|已取消|退款中|申请退款|预计到账|待入账|待收款|待确认|待领取|满减券|优惠券待|" +
            "还款提醒|应还款|最低还款|可用额度提醒|账单日提醒|累计消费|消费满|支付满|满[0-9]+减|[0-9]+笔|" +
            "正在处理|处理中|交易申请|预约转账|预授权|可享|领券|返现活动|预计扣款|将于|即将|尚未到账"
    )
    private val currencyCodes = mapOf(
        "人民币" to "CNY", "RMB" to "CNY", "¥" to "CNY", "￥" to "CNY",
        "美元" to "USD", "美金" to "USD", "$" to "USD", "港币" to "HKD", "港元" to "HKD", "HK$" to "HKD",
        "欧元" to "EUR", "€" to "EUR", "英镑" to "GBP", "£" to "GBP", "日元" to "JPY", "日币" to "JPY",
        "韩元" to "KRW", "加元" to "CAD", "澳元" to "AUD", "新加坡元" to "SGD", "新台币" to "TWD",
        "瑞士法郎" to "CHF", "泰铢" to "THB", "新西兰元" to "NZD"
    )
    private val currency = (currencyCodes.keys + currencyCodes.values).joinToString("|") { Regex.escape(it) }
    private const val NUMBER = """(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\.[0-9]{1,2})?(?![0-9.]|,[0-9])"""
    private const val DEBIT = "转账支出|消费|支出|已支付|支付|付款|转出|取款|扣款|支取|转账|汇款|汇出|缴费|扣划"
    private const val CREDIT = "工资入账|代发工资|收入|存入|转入|入账|收款到账|收款|到账|转账收入|转账到账|结息|汇入|贷记|存款"
    private const val REFUND = "消费退款|退款到账|退货入账|退款入账|退款|退货"
    private val credits = Regex("$REFUND|$CREDIT")
    private val operationLabel = Regex("""(?:交易类型|交易摘要|交易方向|收支类型)[：:\s]*($REFUND|$CREDIT|$DEBIT)""")
    private val transfer = Regex("转账|转出|转入|转至|转到|汇款|汇入|汇出|收款账户|收款账号")
    private val amount = """[：:\s]*([+\-]?)($currency)?\s*([+\-]?)($NUMBER)\s*($currency|元)?"""
    private val transaction = Regex(
        "($REFUND|$CREDIT|$DEBIT|交易金额)(?:人民币账户)?(?:成功|到账|入账|了)?(?:人民币金额|金额|合计)?为?" +
            """(?:[（(](?:消费|快捷支付|网上支付|转账|取款|代发工资|工资|支付宝|微信支付|财付通)[）)])?""" + amount,
        RegexOption.IGNORE_CASE
    )
    private val fee = Regex("(?:手续费|转账费|服务费)(?:金额|为)?" + amount, RegexOption.IGNORE_CASE)
    private val feeIncluded = Regex("(?<!不)(?:含|包括)(?:转账)?(?:手续费|服务费)|已扣除手续费")
    private val merchantBeforePayment = Regex("""(?:在|向)([^，,。；;【\[\s]{2,32}?)(?:消费|付款|支付)(?=人民币|[0-9¥￥])""")
    private val merchant = Regex(
        """(?:商户名称|商户简称|商户(?!号|编号)|商家|收款方名称|收款方|收款人|对方户名|交易对方|消费地点|支付给)""" +
            """[：:\s]*([^，,。；;【\[\s]{1,50})"""
    )
    private val transactionTitles = setOf("支付成功", "付款成功", "收款到账", "退款到账", "扣款成功", "转账成功", "转账到账")
    private val whitespace = Regex("""\s+""")

    private data class Money(val value: Double, val currency: String?)

    /** 标题和正文都可能提供交易方向，只有正文单独给出金额时才需要拼入标题。 */
    fun parse(raw: String, channel: String, time: Long, title: String? = null): ParserModel? {
        if (raw.length > 4096 || title.orEmpty().length > 4096 || rejected.containsMatchIn(raw) ||
            title?.let(rejected::containsMatchIn) == true) return null
        val text = raw.trim().replace(whitespace, " ")
        val heading = title?.trim()
        val message = when {
            heading.isNullOrEmpty() || heading == text -> text
            heading in transactionTitles -> "$heading $text"
            transaction.containsMatchIn(heading) && !transaction.containsMatchIn(text) -> heading
            else -> text
        }
        val matches = transaction.findAll(message).mapNotNull { match ->
            val label = match.groupValues[1]
            val operation = if (label == "交易金额") operationLabel.find(text)?.groupValues?.get(1) ?: label else label
            val price = money(match.groupValues, 2, credits.matches(operation)) ?: return@mapNotNull null
            operation to price
        }.take(3).toList()
        val (operation, price) = matches.firstOrNull() ?: return null
        if (price.value <= 0.0) return null
        val income = credits.matches(operation)
        val bank = BankAccounts.channel(text, BankAccounts.channel(heading.orEmpty(), channel))
        val (account, account2) = BankAccounts.parse(text, bank, transfer.containsMatchIn(message), income)
        val isTransfer = account2 != null || operation == "转账" || operation == "汇款"
        val handling = fee.find(text)?.let { money(it.groupValues, 1, false) ?: return null }
        if (handling != null && handling.currency != price.currency) return null
        val extraFee = handling?.value ?: 0.0
        // 同笔转账可能同时列出转出金额、手续费和到账金额。其他多笔摘要一律跳过。
        var included = feeIncluded.containsMatchIn(text)
        if (matches.size > 1) {
            val (second, settled) = matches[1]
            if (matches.size != 2 || !isTransfer || second != "到账" || settled.currency != price.currency) return null
            included = when (settled.value) {
                price.value -> false
                PageText.round2(price.value - extraFee) -> true
                else -> return null
            }
        }
        if (isTransfer && included && price.value <= extraFee) return null
        val total = when {
            isTransfer || included || extraFee == 0.0 -> price.value
            income -> PageText.round2(price.value - extraFee)
            else -> PageText.round2(price.value + extraFee)
        }
        val name = (merchant.find(text) ?: merchantBeforePayment.find(text))?.groupValues?.get(1)
        val model = ParserModel(bank)
        model.bankMessage = true
        model.account = account
        model.account2 = account2
        model.currencyCode = price.currency
        if (isTransfer) {
            model.handlingFee = extraFee
            model.outIncludeHandlingFee = extraFee > 0.0 && !included
        }
        model.shop = name ?: operation.takeIf { it.contains("退款") || it.contains("工资") || it == "结息" }
        model.entity = ParsedDetail(
            amount = total,
            time = BankTransactionTime.parse(text, time),
            remark = model.shop,
            detailType = when {
                isTransfer -> DetailEntity.TYPE_TRANSFER
                income -> DetailEntity.TYPE_INCOME
                else -> DetailEntity.TYPE_SPEEDING
            }
        )
        return model.takeIf { it.isValid() }
    }

    private fun money(parts: List<String>, start: Int, income: Boolean): Money? {
        val sign = parts[start] + parts[start + 2]
        if (sign.isNotEmpty() && sign != (if (income) "+" else "-")) return null
        val prefix = parts[start + 1]
        val value = parts[start + 3]
        val suffix = parts[start + 4]
        if (prefix.isEmpty() && suffix.isEmpty() && !value.contains('.')) return null
        val code = currencyCode(prefix.ifEmpty { suffix })
        if (prefix.isNotEmpty() && suffix.isNotEmpty() && suffix != "元" && currencyCode(suffix) != code) return null
        return Money(PageText.parseDouble(value.replace(",", "")), code)
    }

    private fun currencyCode(currency: String): String? {
        val key = currency.uppercase()
        return (currencyCodes[key] ?: key).takeUnless { it.isBlank() || it == "CNY" || it == "元" }
    }
}
