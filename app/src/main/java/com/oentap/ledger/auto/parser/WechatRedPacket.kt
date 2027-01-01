package com.oentap.ledger.auto.parser

/** 群红包会同时显示本人金额、红包合计和其他成员的领取记录。 */
internal object WechatRedPacket {
    data class Packet(val title: String, val amount: Double, val received: Boolean)

    private val heading = Regex("的(?:拼手气|普通|专属)?红包|微信红包[-－]|红包已(?:发|到账|存入)|发红包成功|红包发送成功|已发出红包|红包金额")
    private val arrived = Regex("已(?:成功)?(?:存入|转入)(?:微信)?零钱|红包已到账|领取成功")
    private val sent = Regex("红包已发(?:出|送|放)|红包发送成功|发红包成功|已发出红包|微信红包-发给")
    private val ownTitle = Regex("[我你您]发(?:出)?的红包")
    private val listStart = Regex("已领取[0-9/]+个|[0-9]+个红包|[0-9]+人已领取|领取记录|手气最佳|被抢光|未领取的红包")
    private val total = Regex("(?:红包总额|总金额|[0-9]+个红包共|已领取[0-9/]+个(?:红包)?共[0-9,.]+/)(¥?[0-9,.]+元?)")
    private val splitMarker = Regex("红包金额|领取金额|红包总额|已(?:成功)?存入|已转入|红包已到账|领取成功|红包已发出|红包发送成功|发红包成功|回复表情到聊天|用此表情回复")
    private val rejected = Regex("手慢了|红包已过期|红包已退回|领取失败|发送失败|塞钱进红包|拆红包|红包已失效|已退回零钱|红包已被退还")
    private val attachedPrice = Regex("(红包)(?=[+¥0-9])")
    private val packetClassNames = setOf(
        "LuckyMoneyDetailUI", "LuckyMoneyNewReceiveUI", "LuckyMoneyNotHookReceiveUI",
        "LuckyMoneyBeforeDetailUI", "LuckyMoneyBusiReceiveUI", "LuckyMoneyBusiDetailUI"
    )

    fun matches(texts: List<String>, cls: String?): Boolean =
        (cls?.contains(".luckymoney.") == true ||
            cls?.substringAfterLast('.') in packetClassNames) || texts.any {
            "红包" in it && (it == "微信红包" || it == "红包详情" || it == "发红包" || it == "红包" || heading.containsMatchIn(it))
        }

    fun parse(texts: List<String>, bill: Boolean): Packet? {
        if (PageText.hasAny(texts, "聊天", "聊天信息", "消息列表", "[微信红包]")) return null
        val nodes = texts.map { it.replace(" ", "") }
        val page = nodes.joinToString("")
        if (rejected.containsMatchIn(page)) return null

        // 先截断领取列表，避免把群内其他人的金额或红包个数拿来记账。
        val end = listStart.find(page)?.range?.first ?: page.length
        val summary = page.take(end)
        val credited = arrived.containsMatchIn(summary) || summary.endsWith("已存入") ||
            page.contains("回复表情到聊天") || page.contains("用此表情回复")

        // 有的版本将金额、状态和标题放在同一段无障碍描述中。
        val fields = mutableListOf<String>()
        var remaining = end
        for (node in nodes) {
            if (remaining <= 0) break
            val text = attachedPrice.replace(node.take(remaining), "$1 ")
            remaining -= node.length
            val parts = splitMarker.replace(text) { if (it.value.endsWith("金额")) " 金额 " else " " + it.value + " " }.split(' ')
            fields.addAll(parts.filter(String::isNotBlank))
        }
        val title = title(fields)
        val outgoing = sent.containsMatchIn(page) || ownTitle.matches(title)
        val paid = texts.any { it in WechatFields.payments }
        if (!credited && !outgoing && !bill && !paid) return null
        val amount = WechatFields.mainAmount(fields)
        val received = when {
            credited -> true
            outgoing -> false
            amount?.sign == '+' || amount?.label == "收入" || page.contains("微信红包-来自") -> true
            amount?.sign == '-' || amount?.label == "支出" || paid -> false
            else -> return null
        }
        if (received && amount?.sign == '-' || !received && amount?.sign == '+') return null
        val value = if (received) amount?.value else {
            val sentTotal = total.find(page)?.groupValues?.get(1)
            WechatFields.number(sentTotal) ?: amount?.value
        }
        if (value == null || value <= 0 || value >= ParserModel.MAX_AMOUNT) return null
        return Packet(if (ownTitle.matches(title)) "微信红包" else title, value, received)
    }

    private fun title(fields: List<String>): String {
        val index = fields.indexOfFirst { it.endsWith("的红包") || it.startsWith("微信红包-") }
        if (index < 0) return "微信红包"
        val name = fields[index]
        if (name != "发的红包" && name != "的红包" && name != "发出的红包") return name
        val sender = fields.getOrNull(index - 1)?.takeUnless { it == "返回" || it == "微信红包" }
        return if (sender == null) "微信红包" else sender + name
    }
}
