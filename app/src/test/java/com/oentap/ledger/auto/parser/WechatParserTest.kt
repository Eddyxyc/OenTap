package com.oentap.ledger.auto.parser

import com.oentap.ledger.auto.data.AutoSourceConfig
import com.oentap.ledger.data.entity.DetailEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WechatParserTest {
    private fun page(vararg fields: String, cls: String? = null, pkg: String = AutoSourceConfig.PKG_WX,
                     config: AutoSourceConfig = AutoSourceConfig()): ParserModel? =
        AutoPageParser.parse(pkg, cls, fields.toList(), config, "微信")

    private fun assertBill(model: ParserModel?, amount: Double, type: Int): ParserModel {
        val result = requireNotNull(model)
        assertEquals("微信", result.channel)
        assertEquals(type, result.entity.detailType)
        assertEquals(amount, result.entity.amount, 0.00001)
        return result
    }

    @Test fun successWithSplitAmountAndDiscount() {
        val result = assertBill(page("浮窗", "微信支付", "支付成功", "湖畔小店", "￥", "12", ".34", "元",
            "原价", "¥15.00", "优惠", "-¥2.66", "付款方式，零钱，按钮", "查看账单详情", "完成"),
            12.34, DetailEntity.TYPE_SPEEDING)
        assertEquals("湖畔小店", result.shop)
        assertEquals("微信钱包", result.account)
        assertEquals(2.66, result.entity.preferentialAmount, 0.001)
    }

    @Test fun mergedAccessibilityDescriptionPrioritizesRealPayment() {
        val result = assertBill(page("付款成功，商户名称：便利店，原价：30.00元，实付金额：￥ 26 元，付款方式：招商银行(1234)，完成"),
            26.0, DetailEntity.TYPE_SPEEDING)
        assertEquals("便利店", result.shop)
        assertEquals("招商银行(1234)", result.account)
        assertEquals(4.0, result.entity.preferentialAmount, 0.001)
    }

    @Test fun billPreservesSignThousandsAndPaymentTime() {
        val time = "2025年11月03日 12:34:56"
        val result = assertBill(page("账单详情", "青禾便利店", "−￥1,234.56", "当前状态", "支付成功", "支付时间", time,
            "商品", "日用品", "支付方式", "零钱", "交易单号", "4200000000001", "零钱余额", "¥3200.00"),
            1234.56, DetailEntity.TYPE_SPEEDING)
        assertEquals("青禾便利店", result.shop)
        assertEquals("微信钱包", result.account)
        assertEquals(AutoDateParser.parse(time), result.entity.time)
        assertEquals("日用品-青禾便利店", result.entity.remark)
    }

    @Test fun paymentReceiptAndClassicBill() {
        val result = assertBill(page("订单支付成功通知\n支付金额：￥19.99元\n收款方：花店\n付款方式：零钱"),
            19.99, DetailEntity.TYPE_SPEEDING)
        assertEquals("花店", result.shop)
        assertBill(page("便利店,支出¥18.88", "当前状态", "支付成功", "交易单号", "1234567890", "账单服务"),
            18.88, DetailEntity.TYPE_SPEEDING)
    }

    @Test fun incomeAndTransferReceipt() {
        val income = assertBill(page("交易详情", "二维码收款-来自朋友", "＋", "￥", "30", ".", "80", "当前状态", "已收钱"),
            30.80, DetailEntity.TYPE_INCOME)
        assertEquals("二维码收款", income.shop)
        assertEquals("微信钱包", income.account)
        assertBill(page("你已收款，资金将存入零钱", "¥88.00"), 88.0, DetailEntity.TYPE_INCOME)
        assertBill(page("已收款", "￥20.00", "转账时间", "12:30", "转账说明", "午饭"), 20.0, DetailEntity.TYPE_INCOME)
        assertBill(page("支付成功", "转账说明", "午饭", "¥10.00", "完成"), 10.0, DetailEntity.TYPE_SPEEDING)
    }

    @Test fun merchantAndRefund() {
        val merchant = assertBill(page("收款详情", "支付金额", "19元", "商品名称", "午饭"), 19.0, DetailEntity.TYPE_INCOME)
        assertEquals("微信商家账户", merchant.account)
        val refund = assertBill(page("退款详情", "退款成功", "支付金额", "￥100.00", "退款金额", "￥23.00", "退款方式", "零钱"),
            23.0, DetailEntity.TYPE_INCOME)
        assertEquals("微信钱包", refund.account)
    }

    @Test fun withdrawalAndBalanceTransfer() {
        val withdrawal = assertBill(page("零钱提现", "到账成功", "提现金额", "¥100.00", "手续费", "¥0.10",
            "到账银行卡", "储蓄卡"), 100.0, DetailEntity.TYPE_TRANSFER)
        assertEquals("微信钱包", withdrawal.account)
        assertEquals("储蓄卡", withdrawal.account2)
        assertEquals(0.10, withdrawal.handlingFee, 0.001)
        val transfer = assertBill(page("已转入", "¥20.00", "转入方式", "零钱"), 20.0, DetailEntity.TYPE_TRANSFER)
        assertEquals("微信钱包", transfer.account)
        assertEquals("零钱通", transfer.account2)
    }

    @Test fun honorsSourceSwitchIncludingClones() {
        val clone = "com.example.clone"
        val config = AutoSourceConfig(wxPkgs = listOf(clone))
        val fields = arrayOf("支付成功", "￥ 5.00", "完成")
        assertBill(page(*fields, pkg = clone, config = config), 5.0, DetailEntity.TYPE_SPEEDING)
        config.wx = false
        assertNull(page(*fields, pkg = clone, config = config))
        assertNull(page(*fields, config = config))
    }

    @Test fun singleAmountGroupReceiptsAndRedPackets() {
        assertBill(page("微信支付中心", "支付成功", "52", "完成"), 52.0, DetailEntity.TYPE_SPEEDING)
        assertBill(page("小李发起的群收款", "已收齐", "收到¥28.00"), 28.0, DetailEntity.TYPE_INCOME)
        assertBill(page("小李发起的群收款", "已支付￥20.5元"), 20.5, DetailEntity.TYPE_SPEEDING)
        assertBill(page("返回", "小李的红包", "8.88元", "已存入零钱"), 8.88, DetailEntity.TYPE_INCOME)
        assertBill(page("微信支付收款到账9.50元"), 9.5, DetailEntity.TYPE_INCOME)
    }

    @Test fun groupRedPacketUsesOwnAmountBeforeOtherMembersAndTotal() {
        val result = assertBill(page("返回", "小林", "发的红包", "恭喜发财，大吉大利", "¥", "2", ".", "36", "元",
            "已存入", "微信零钱，可直接消费", "已领取", "2/5", "个，共8.00/20.00元", "小王", "5.64元", "手气最佳"),
            2.36, DetailEntity.TYPE_INCOME)
        assertEquals("小林发的红包", result.shop)
        assertEquals("微信钱包", result.account)
        assertBill(page("张三的红包", "1.28", "已存入零钱", "10个红包共88.00元", "小李", "16.00元"),
            1.28, DetailEntity.TYPE_INCOME)
        assertBill(page("红包详情", "祝你好运", "8.88元已存入零钱，可直接消费"), 8.88, DetailEntity.TYPE_INCOME)
    }

    @Test fun receiptWithoutCombinedNameOrDepositLabel() {
        val cls = "com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyDetailUI"
        assertBill(page("返回", "10", ".08", "元", "已存入零钱", cls = cls), 10.08, DetailEntity.TYPE_INCOME)
        assertBill(page("返回", "小赵的红包", "0.56元", "回复表情到聊天", "5个红包共30元", "小唐", "10元"),
            0.56, DetailEntity.TYPE_INCOME)
        assertBill(page("小赵的红包", "1.88元", "用此表情回复"), 1.88, DetailEntity.TYPE_INCOME)
    }

    @Test fun redPacketSenderUsesConfirmedTotalAndPaymentMethod() {
        val sent = assertBill(page("红包已发出", "红包金额18.88元", "付款方式", "招商银行(5612)", "完成"),
            18.88, DetailEntity.TYPE_SPEEDING)
        assertEquals("招商银行(5612)", sent.account)
        assertBill(page("我发出的红包", "恭喜发财", "3个红包共18.88元", "小张", "7.60元"),
            18.88, DetailEntity.TYPE_SPEEDING)
        assertBill(page("你发的红包", "已领取1/5个，共8.88/50.00元", "小赵", "8.88元"),
            50.00, DetailEntity.TYPE_SPEEDING)
        assertBill(page("返回", "我发的红包", "5个红包共50元，已被抢光", "小王", "20.00元"),
            50.00, DetailEntity.TYPE_SPEEDING)
        assertBill(page("我发的红包", "红包金额10.00元", "未领取的红包，将于24小时后发起退款"),
            10.00, DetailEntity.TYPE_SPEEDING)
        val bill = assertBill(page("账单详情", "微信红包-来自小周", "+6.30", "当前状态", "已领取", "交易时间", "2026-02-03 12:34:56"),
            6.30, DetailEntity.TYPE_INCOME)
        assertEquals(PageKind.WX_NEW_BILL, bill.pageKind)
        assertEquals(AutoDateParser.parse("2026-02-03 12:34:56"), bill.entity.time)
        assertBill(page("账单详情", "微信红包-来自小周", "+6.30", "交易成功"), 6.30, DetailEntity.TYPE_INCOME)
    }

    @Test fun redPacketNeedsOwnSuccessfulTransaction() {
        assertNull(page("小李的红包", "手慢了，红包派完了", "5个红包共20元", "小钱", "5.30元"))
        assertNull(page("小李的红包", "未领取的红包，将于24小时后发起退款", "10.00元"))
        assertNull(page("小李的红包", "3个红包共100元", "小董", "20.00元"))
        assertNull(page("小李的红包", "5个红包共50元，已被抢光", "小王", "20.00元"))
        assertNull(page("我发的红包", "红包金额18.88元", "红包已过期"))
        assertNull(page("小李的红包", "已存入零钱", "已领取1/5个，共8.88/50.00元", "小王", "8.88元"))
        assertNull(page("发红包", "总金额", "¥88.00", "塞钱进红包"))
        assertNull(page("小李的红包", "88.00元", "已存入零钱", "按住说话"))
        assertNull(page("聊天", "小李的红包", "88.00元", "已存入零钱"))
        assertNull(page("小李的红包", "88.00元", "已存入零钱", cls = "com.tencent.mm.ui.chatting.ChattingUI"))
        assertNull(page("小李的红包", "0.00元", "已存入零钱"))
    }

    @Test fun redPacketServiceNotificationsRequireCompletedPayment() {
        val notify = WechatNotificationParser
        assertBill(notify.parse("微信支付", "小周的红包8.88元已存入零钱"), 8.88, DetailEntity.TYPE_INCOME)
        assertBill(notify.parse("微信支付", "微信红包已到账8.88元"), 8.88, DetailEntity.TYPE_INCOME)
        assertBill(notify.parse("微信支付", "红包发送成功，红包金额：20.00元"), 20.00, DetailEntity.TYPE_SPEEDING)
        assertNull(notify.parse("小王", "小王的红包8.88元已存入零钱"))
        assertNull(notify.parse("微信支付", "收到一个微信红包，点击领取 8.88元"))
        assertNull(notify.parse("微信支付", "微信红包，红包已到账，2.00元，红包已到账，8.88元"))
    }

    @Test fun paymentWithRedPacketDiscountKeepsMerchant() {
        val result = assertBill(page("支付成功", "花店", "实付金额", "¥18.00", "红包抵扣", "¥2.00", "完成"),
            18.00, DetailEntity.TYPE_SPEEDING)
        assertEquals("花店", result.shop)
    }

    @Test fun ignoresIncompletePaymentsChatAndLists() {
        val cls = "com.tencent.mm.plugin.remittance.ui.RemittanceUI"
        assertNull(page("付款方式", "零钱", "￥18.00", "请输入支付密码", cls = cls))
        assertNull(page("收付款", "付款码", "向商家付款", "¥1.00", cls = cls))
        assertNull(page("账单详情", "支付失败", "支付金额", "12.30元"))
        assertNull(page("账单详情", "当前状态", "待付款", "-18.00", "付款方式", "零钱"))
        assertNull(page("聊天", "午饭", "¥12.34", "按住 说话"))
        assertNull(page("全部账单", "已支付", "¥18.00", "已支付", "¥6.00"))
        assertNull(page("订单支付成功通知", "支付金额", "¥18.00", "订单支付成功通知", "支付金额", "¥18.00"))
        assertNull(page("微信支付", "支付成功", "¥12.34", "通讯录", "发现", "我"))
        assertNull(page("支付成功", "¥16.00", "¥18.00", "完成"))
        assertNull(page("支付成功", "¥18.00", "完成", cls = "com.tencent.mm.ui.chatting.ChattingUI"))
    }

    @Test fun rejectsBalanceOrderNumberCardAndInvalidAmounts() {
        assertNull(page("支付成功", "原价", "¥48.00", "零钱余额", "¥12.34", "完成"))
        assertNull(page("支付成功", "尾号", "4321", "交易单号", "20251219", "完成"))
        for (amount in listOf("0.00", "10000000", "19.234", "1e3", "NaN", "-")) {
            assertNull(amount, page("支付成功", "支付金额", amount, "完成"))
        }
    }

    @Test fun notificationDirectionComesFromTransaction() {
        val notify = WechatNotificationParser
        assertBill(notify.parse("微信支付", "微信支付收款到账25.50元"), 25.50, DetailEntity.TYPE_INCOME)
        assertBill(notify.parse("微信", "微信支付收款到账10元（备注：早餐）"), 10.0, DetailEntity.TYPE_INCOME)
        assertBill(notify.parse("微信收款助手", "顾客通过扫码向你付款18元"), 18.0, DetailEntity.TYPE_INCOME)
        assertBill(notify.parse("微信", "微信支付：退款到账￥12.00"), 12.0, DetailEntity.TYPE_INCOME)
        val payment = assertBill(notify.parse("微信支付", "订单支付成功通知\n支付金额：￥1,099.00\n收款方：小店\n支付方式：零钱"),
            1099.0, DetailEntity.TYPE_SPEEDING)
        assertEquals("小店", payment.shop)
        assertEquals("微信钱包", payment.account)
    }

    @Test fun ignoresUnrelatedNotificationsAndSummaries() {
        val notify = WechatNotificationParser
        assertNull(notify.parse("朋友", "我已支付￥38.50"))
        assertNull(notify.parse("微信", "朋友：微信支付收款到账7.80元"))
        assertNull(notify.parse("微信支付", "订单支付成功通知"))
        assertNull(notify.parse("微信支付", "支付失败，支付金额：￥200.00"))
        assertNull(notify.parse("微信支付", "退款申请，退款金额：￥33.30"))
        assertNull(notify.parse("微信收款助手", "今日收款累计8笔，合计￥20.00"))
        assertNull(notify.parse("微信支付", "收款到账10元，收款到账20元"))
    }
}
