package com.oentap.ledger.auto.parser

/** 银行简称、通知渠道及卡号尾四位在短信和通知中使用相同的账户键。 */
internal object BankAccounts {
    private val aliases = mapOf(
        "工行" to "工商银行", "农行" to "农业银行", "建行" to "建设银行", "中行" to "中国银行",
        "交行" to "交通银行", "招行" to "招商银行", "中信" to "中信银行", "邮储" to "邮政储蓄",
        "邮储银行" to "邮政储蓄", "邮政储蓄银行" to "邮政储蓄", "浦发" to "浦发银行",
        "上海浦东发展银行" to "浦发银行", "农信" to "农村信用社", "信合" to "农村信用社",
        "眾安銀行" to "众安银行", "ZA Bank" to "众安银行", "ZABank" to "众安银行"
    )
    val notificationChannels = mapOf(
        "com.icbc" to "工商银行", "com.chinamworld.main" to "建设银行", "com.android.bankabc" to "农业银行",
        "com.bankcomm.Bankcomm" to "交通银行", "cmb.pb" to "招商银行",
        "com.cmbchina.ccd.pluto.cmbActivity" to "招商银行", "com.pingan.paces.ccms" to "平安银行",
        "com.spdbccc.app" to "浦发银行", "com.ecitic.bank.mobile" to "中信银行", "com.cgbchina.xpt" to "广发银行",
        "com.cebbank.mobile.cemb" to "光大银行", "com.cib.cibmb" to "兴业银行",
        "cn.com.spdb.mobilebank.per" to "浦发银行", "com.bank.psbc.zx" to "邮政储蓄"
    )
    private val signature = Regex("""[【\[]([^【】\[\]]{2,24})[】\]]""")
    private val prefix = Regex("""^([\u4e00-\u9fff]{2,12}?(?:银行|信用社))[:：\s]""")
    private val bankBeforeCard = Regex(
        """([\u4e00-\u9fff]{2,10}?(?:银行|信用社)|工行|农行|建行|中行|交行|招行|邮储)""" +
            """(?:储蓄卡|借记卡|信用卡|账户|卡)?[：:\s（(]*$"""
    )
    private val tail = Regex(
        """(?:尾号|尾数|末四位|后四位|末4位|后4位|账号|帐号|账户|卡号|卡|[（(]|[*＊]{2,})""" +
            """[为是：:\s（(]*[0-9*＊Xx]{0,16}([0-9]{4})(?![0-9年月日.])"""
    )
    private val role = Regex("(转入|收款|转至|转到|至|向|给)|转出|付款|从|由")
    private data class Card(val account: String, val receiver: Boolean?)

    fun channel(text: String, fallback: String): String {
        val sender = signature.findAll(text).map { it.groupValues[1].trim() }.firstOrNull {
            it.contains("银行") || it.endsWith("信用社") || it.endsWith("农信") || it.endsWith("信合") ||
                it.removeSuffix("信用卡") in aliases || it == "支付宝" || it == "微信支付"
        }
        return canonical(sender ?: prefix.find(text)?.groupValues?.get(1) ?: fallback)
    }

    fun canonical(value: String): String {
        val name = value.trim().removeSuffix("信用卡中心").removeSuffix("信用卡").removeSuffix("储蓄卡")
            .removeSuffix("借记卡").removeSuffix("贷记卡")
        val short = if (name.startsWith("中国") && name.length > 4) name.drop(2) else name
        return aliases[short] ?: notificationChannels[short] ?: short
    }

    /** 只传递末四位。优先使用文字说明的方向，避免把收款人卡号记作付款账户。 */
    fun parse(text: String, bank: String, transfer: Boolean, incoming: Boolean): Pair<String, String?> {
        val cards = mutableListOf<Card>()
        var start = 0
        for (match in tail.findAll(text)) {
            val context = text.substring(start, match.range.first).takeLast(32)
            val label = role.findAll(context).lastOrNull()
            val prefix = context.substring(label?.range?.last?.plus(1) ?: 0)
                .removePrefix("账户").removePrefix("账号").trimStart('您', '的', '：', ':', ' ')
            val explicitBank = bankBeforeCard.find(prefix)?.groupValues?.get(1)
            if (match.value.first() in "（(" && explicitBank == null) continue
            val account = (explicitBank?.let(::canonical) ?: bank) + "(" + match.groupValues[1] + ")"
            cards.add(Card(account, label?.let { it.groups[1] != null }))
            start = match.range.last + 1
            if (cards.size == 2) break
        }
        val first = cards.firstOrNull() ?: return bank to null
        val second = cards.getOrNull(1)
        if (!transfer || second == null || first.account == second.account) return first.account to null
        val receiverFirst = first.receiver ?: second.receiver?.not() ?: incoming
        return if (receiverFirst) second.account to first.account else first.account to second.account
    }
}
