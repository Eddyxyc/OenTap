package com.oentap.ledger.auto.parser

import com.oentap.ledger.data.entity.DetailEntity

/** 先确定交易含义，再选择对应的金额和账户。 */
object CommonAppParser {
    fun parse(texts: List<String>, channel: String, kind: Int = PageKind.GENERIC): ParserModel? =
        parse(BillFields(texts), channel, kind)

    internal fun parse(fields: BillFields, channel: String, kind: Int): ParserModel? {
        val texts = fields.lines
        val operation = fields.value("交易类型", "资金方向", "收支类型", "类型")
        val displayed = fields.displayedAmount()
        val model = ParserModel(channel)
        val detail = model.entity
        val shop = fields.merchant()
        model.shop = shop
        model.account = fields.paymentAccount()
        val wallet = when (kind) {
            PageKind.PDD_BILL -> "多多钱包"
            PageKind.MT_BILL -> "美团零钱"
            PageKind.DY_BILL, PageKind.DY_PAY -> "抖音零钱"
            PageKind.JD_BILL, PageKind.JD_PAY -> "京东钱包"
            PageKind.DCEP_BILL, PageKind.DCEP_PAY -> "数字人民币"
            else -> channel
        }
        val refund = PageText.containsAny(texts, "退款成功", "已退款", "退款到账", "已全额退款", "有退款", "部分退款", "全部退款") ||
            PageText.hasAll(texts, "退款详情", "退款时间") ||
            operation?.contains("退款") == true || fields.value("退款金额", "实际退款") != null
        val repayment = PageText.containsAny(texts, "还款成功", "信用卡还款", "还信用卡", "还款详情", "白条还款", "月付还款") ||
            operation == "还款"
        val specific = when {
            refund -> {
                detail.detailType = DetailEntity.TYPE_INCOME
                model.account = fields.value("退款到", "退款至", "退款去向", "退款方式") ?: model.account
                detail.remark = listOfNotNull("退款", shop).joinToString("-")
                val returned = fields.amount("实际退款", "退款到账金额", "退款金额", "退款总额", "退回金额", "入账金额")
                if (returned == null && PageText.containsAny(texts, "有退款", "部分退款")) return null
                returned ?: BillFields.money(displayed) ?: fields.amount("金额", "交易金额") ?: return null
            }
            repayment -> {
                detail.detailType = DetailEntity.TYPE_TRANSFER
                model.shop = "信用还款"
                model.account2 = fields.receiver() ?: when {
                    PageText.contains(texts, "抖音月付") -> "抖音月付"
                    PageText.contains(texts, "美团月付") -> "美团月付"
                    PageText.contains(texts, "白条") -> "京东白条"
                    PageText.contains(texts, "花呗") -> "花呗"
                    else -> null
                }
                fields.amount("还款金额")
            }
            kind == PageKind.JD_BILL && PageText.startsWith(texts, "京东小金库-转入") -> {
                detail.detailType = DetailEntity.TYPE_TRANSFER
                model.account2 = "京东小金库"
                model.shop = "京东小金库转入"
                fields.amount("转入金额", "确认金额")
            }
            kind == PageKind.JD_BILL && PageText.startsWith(texts, "京东小金库-转出") -> {
                detail.detailType = DetailEntity.TYPE_TRANSFER
                model.account = "京东小金库"
                model.account2 = fields.receiver()
                model.shop = "京东小金库转出"
                fields.amount("到账金额", "转出金额")
            }
            fields.value("转入到") != null || PageText.has(texts, "转入余额宝") -> {
                detail.detailType = DetailEntity.TYPE_TRANSFER
                model.account2 = fields.value("转入到") ?: "余额宝"
                model.shop = "转入" + model.account2
                fields.amount("转入金额")
            }
            fields.value("从哪转出") != null || PageText.has(texts, "余额宝转出") -> {
                detail.detailType = DetailEntity.TYPE_TRANSFER
                model.account = fields.value("从哪转出") ?: "余额宝"
                model.account2 = fields.receiver()
                model.shop = model.account + "转出"
                fields.amount("到账金额", "转出金额")
            }
            operation == "结息" || PageText.hasAny(texts, "收益详情", "结息", "奖励发放") || fields.value("收益发放") != null -> {
                detail.detailType = DetailEntity.TYPE_INCOME
                val fund = fields.value("收益发放")
                model.account = fund ?: model.account ?: wallet
                model.shop = fund?.plus("收益") ?: "利息"
                fields.amount("收入金额", "到账金额")
            }
            operation == "提现" || PageText.containsAny(texts, "提现成功", "余额提现", "提现金额", "存银行成功", "从钱包转出", "提现至") -> {
                detail.detailType = DetailEntity.TYPE_TRANSFER
                model.account = model.account ?: wallet
                model.account2 = fields.receiver() ?: fields.value("银行卡")
                model.shop = wallet + "提现"
                fields.amount("到账金额", "提现金额")
            }
            operation == "充值" || PageText.containsAny(texts, "充钱包成功", "余额充值", "充值成功", "充值详情", "零钱充值") -> {
                detail.detailType = DetailEntity.TYPE_TRANSFER
                model.account2 = fields.receiver() ?: wallet
                model.shop = wallet + "充值"
                fields.amount("充值金额", "到账金额")
            }
            operation?.contains("转账") == true || PageText.has(texts, "转给本人") ||
                PageText.containsAny(texts, "转账成功", "已转账", "转账给", "转出成功", "转入账户", "对方卡号") -> {
                detail.detailType = DetailEntity.TYPE_TRANSFER
                model.account2 = fields.receiver() ?: fields.value("收款方", "收款人")
                model.shop = shop ?: "账户互转"
                fields.amount("到账金额", "转账金额", "转出金额")
            }
            operation in setOf("收入", "转入", "存入", "收款") || displayed?.startsWith('+') == true ||
                PageText.hasAny(texts, "收入", "入账", "赔付详情", "存入") ||
                PageText.containsAny(texts, "收款成功", "收款到账", "已到账", "已收款", "收入金额", "实收金额", "收款金额", "入账金额") -> {
                detail.detailType = DetailEntity.TYPE_INCOME
                model.account = fields.value("收款方式") ?: fields.receiver() ?: model.account ?: wallet
                fields.amount("收款金额", "收入金额", "实收金额", "入账金额", "到账金额", "赔付金额")
            }
            else -> null
        }
        val actual = fields.paid()
        val amount = specific ?: actual ?: fields.amount("付款金额", "支付金额", "交易金额", "金额")
            ?: BillFields.money(displayed) ?: fields.amount("订单金额", "合计") ?: return null
        if (amount <= 0) return null
        detail.amount = amount
        detail.time = if (refund) AutoDateParser.parse(fields.value("退款时间")).takeIf { it > 0 } ?: fields.time()
            else fields.time()
        if (detail.detailType == DetailEntity.TYPE_TRANSFER) {
            model.handlingFee = fields.amount("手续费", "提现手续费", "服务费") ?: 0.0
            val credited = fields.amount("到账金额")
            val debited = fields.amount("转出金额", "提现金额")
            if (credited != null && debited != null && debited > credited && model.handlingFee == 0.0) {
                model.handlingFee = PageText.round2(debited - credited)
            }
            model.outIncludeHandlingFee = model.handlingFee > 0.0 && (credited == null || amount == credited)
        } else if (detail.detailType == DetailEntity.TYPE_SPEEDING) {
            detail.preferentialAmount = fields.discount(amount)
            if (wallet == "数字人民币" && model.account == null) model.account = wallet
        }
        model.multiAccount = fields.multiAccount()?.map { it.copy(name = accountName(kind, it.name)) }
        model.account = when {
            model.multiAccount != null -> null
            model.account != null -> accountName(kind, model.account)
            detail.detailType == DetailEntity.TYPE_SPEEDING -> paymentHint(kind, texts)
            else -> null
        }
        model.account2 = accountName(kind, model.account2)
        if (kind == PageKind.TB_PAY && model.shop == null) model.shop = channel
        detail.remark = detail.remark ?: model.shop
        return model.takeIf { it.isValid() }
    }

    private fun accountName(kind: Int, name: String?): String? {
        if (name.isNullOrBlank()) return null
        return when (kind) {
            PageKind.JD_BILL, PageKind.JD_PAY -> when (name) {
                "白条", "白条付款", "白条支付" -> "京东白条"
                "小金库" -> "京东小金库"
                else -> name
            }
            PageKind.DY_BILL, PageKind.DY_PAY -> {
                val account = name.substringBefore('￥').substringBefore('¥').trimEnd(' ', '：', ':')
                    .removePrefix("抖音支付").trimStart(' ', '-').removeSurrounding("(", ")").removeSurrounding("（", "）")
                if (account == "零钱") "抖音零钱" else account.ifEmpty { name }
            }
            PageKind.TB_PAY -> when {
                name == "账户余额" || name == "余额" -> "支付宝"
                name.startsWith("花呗") -> "花呗"
                else -> name
            }
            PageKind.PDD_BILL -> if (name == "多多钱包余额") "多多钱包" else name
            else -> name
        }
    }

    /** 部分支付结果只有渠道名称，没有“支付方式”字段。 */
    private fun paymentHint(kind: Int, texts: List<String>): String? = when (kind) {
        PageKind.JD_PAY -> when {
            PageText.hasAny(texts, "白条付款", "白条支付") -> "京东白条"
            else -> texts.firstOrNull { it == "云闪付" || it == "数字人民币" || it == "微信支付" }
        }
        PageKind.DY_PAY -> texts.firstOrNull { it == "抖音月付" }
        PageKind.TB_PAY -> when {
            "云闪付" in texts -> "云闪付"
            "支付宝账号" in texts -> {
                val account = texts.getOrNull(texts.indexOf("支付宝账号") + 2)
                accountName(kind, account?.takeIf { it == "余额" || it == "账户余额" || it.startsWith("花呗") || it.contains("银行") })
            }
            else -> null
        }
        else -> null
    }
}
