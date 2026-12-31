package com.oentap.ledger.auto.parser

import com.oentap.ledger.auto.data.AutoSourceConfig
import com.oentap.ledger.auto.data.AutoSourceConfig.Companion.PKG_ALI
import com.oentap.ledger.auto.data.AutoSourceConfig.Companion.PKG_DCEP
import com.oentap.ledger.auto.data.AutoSourceConfig.Companion.PKG_DY
import com.oentap.ledger.auto.data.AutoSourceConfig.Companion.PKG_JD
import com.oentap.ledger.auto.data.AutoSourceConfig.Companion.PKG_MTWM
import com.oentap.ledger.auto.data.AutoSourceConfig.Companion.PKG_PDD
import com.oentap.ledger.auto.data.AutoSourceConfig.Companion.PKG_TB
import com.oentap.ledger.auto.data.AutoSourceConfig.Companion.PKG_TM
import com.oentap.ledger.auto.data.AutoSourceConfig.Companion.PKG_WSBANK
import com.oentap.ledger.auto.data.AutoSourceConfig.Companion.PKG_YSF
import com.oentap.ledger.data.entity.DetailEntity.Companion.TYPE_INCOME
import com.oentap.ledger.data.entity.DetailEntity.Companion.TYPE_SPEEDING
import com.oentap.ledger.data.entity.DetailEntity.Companion.TYPE_TRANSFER
import org.junit.Assert.*
import org.junit.Test

class PaymentParserTest {
    private val config = AutoSourceConfig(taobao = true, tmall = true)

    private fun page(pkg: String, vararg fields: String) =
        AutoPageParser.parse(pkg, null, fields.toList(), config, pkg)

    private fun checkBill(type: Int, amount: Double, model: ParserModel?): ParserModel {
        val bill = requireNotNull(model)
        assertEquals(bill.toString(), type, bill.entity.detailType)
        assertEquals(bill.toString(), amount, bill.entity.amount, 0.001)
        return bill
    }

    @Test fun alipayAndRefundAmounts() {
        val bill1 = checkBill(TYPE_SPEEDING, 18.8,
            page(PKG_ALI, "支付成功", "实付金额", "¥18.80", "商户名称", "测试小店", "付款方式", "账户余额", "完成"))
        assertEquals("支付宝", bill1.account)
        assertEquals("测试小店", bill1.shop)
        checkBill(TYPE_INCOME, 20.0,
            page(PKG_ALI, "账单详情", "有退款", "商户名称", "测试小店", "付款金额", "100.00元", "退款金额", "20.00元"))
        checkBill(TYPE_INCOME, 20.0,
            page(PKG_ALI, "账单详情", "退款成功", "退款金额", "20.00元", "商户名称", "测试小店"))
    }

    @Test fun withdrawalsKeepBothAccountsAndFee() {
        val bill2 = checkBill(TYPE_TRANSFER, 100.0,
            page(PKG_ALI, "提现成功", "提现金额", "¥100.00", "到账银行卡", "测试银行(1234)", "手续费", "0.10元", "完成"))
        assertEquals("支付宝", bill2.account)
        assertEquals("测试银行(1234)", bill2.account2)
        assertEquals(0.10, bill2.handlingFee, 0.001)
        val bill35 = checkBill(TYPE_TRANSFER, 100.0,
            page(PKG_ALI, "账单详情", "提现成功", "提现金额", "¥100.00", "到账银行卡", "测试银行(1234)", "手续费", "0.10元"))
        assertEquals("测试银行(1234)", bill35.account2)
        assertEquals(0.10, bill35.handlingFee, 0.001)
    }

    @Test fun interestAndRepaymentDirections() {
        val bill4 = checkBill(TYPE_INCOME, 3.2,
            page(PKG_WSBANK, "网商银行·账单详情", "结息", "金额", "¥3.20", "交易类型", "结息", "交易时间", "2026-12-10 12:00:00"))
        assertEquals("网商银行", bill4.account)
        checkBill(TYPE_INCOME, 3.2,
            page(PKG_WSBANK, "网商银行·账单详情", "结息", "icon", "¥", "3.20", "交易成功", "交易类型", "结息", "交易时间", "2026-12-10 12:00:00"))
        val bill5 = checkBill(TYPE_TRANSFER, 500.0,
            page(PKG_WSBANK, "网商银行·账单详情", "还款", "金额", "¥500.00", "交易类型", "还信用卡", "付款账户", "网商银行", "收款账户", "测试银行信用卡"))
        assertEquals("测试银行信用卡", bill5.account2)
        checkBill(TYPE_TRANSFER, 500.0,
            page(PKG_WSBANK, "网商银行·账单详情", "信用卡还款", "icon", "¥", "500.00", "交易成功", "交易类型", "还信用卡", "付款账户", "网商银行", "收款账户", "测试银行信用卡"))
        val bill32 = checkBill(TYPE_TRANSFER, 28.0,
            page(PKG_DY, "还款详情", "抖音月付", "还款成功", "还款金额", "¥28.00", "付款方式", "测试银行"))
        assertEquals("抖音月付", bill32.account2)
        val bill34 = checkBill(TYPE_TRANSFER, 82.0,
            page(PKG_ALI, "账单详情", "支付宝信用卡还款", "还款成功", "还款金额", "¥82.00", "付款方式", "余额", "还款到", "测试银行信用卡"))
        assertEquals("支付宝", bill34.account)
        assertEquals("测试银行信用卡", bill34.account2)
    }

    @Test fun unionPayUsesFinalAmountInEitherOrder() {
        checkBill(TYPE_SPEEDING, 12.5,
            page(PKG_YSF, "支付成功", "¥12.50", "付款方式", "测试银行(1234)"))
        checkBill(TYPE_SPEEDING, 12.5,
            page(PKG_YSF, "支付成功", "￥12.50", "付款方式", "测试银行(1234)"))
        val bill8 = checkBill(TYPE_SPEEDING, 88.0,
            page(PKG_YSF, "交易详情", "示例店铺", "-¥88.00", "实付金额", "88.00元", "订单金额", "100.00元"))
        assertEquals(12.0, bill8.entity.preferentialAmount, 0.001)
        checkBill(TYPE_SPEEDING, 88.0,
            page(PKG_YSF, "交易详情", "测试店铺", "-¥88.00", "实付金额（元）", "88.00", "订单金额", "100.00元"))
        checkBill(TYPE_SPEEDING, 88.0,
            page(PKG_YSF, "交易详情", "测试店铺", "-¥88.00", "订单金额", "100.00元", "实付金额（元）", "88.00"))
    }

    @Test fun skipUnpaidCancelledAndTrackingPages() {
        assertNull(page(PKG_JD, "订单详情", "待付款", "应付金额", "¥99.00", "立即支付"))
        assertNull(page(PKG_JD, "订单详情", "已取消", "订单金额", "¥68.00", "重新购买"))
        assertNull(page(PKG_TB, "订单详情", "等待付款", "需付款", "¥29.90"))
        assertNull(page(PKG_MTWM, "订单跟踪", "支付成功", "应付金额", "￥25.00"))
    }

    @Test fun paidOrders() {
        val bill11 = checkBill(TYPE_SPEEDING, 28.0,
            page(PKG_MTWM, "交易详情", "支付成功", "实付金额", "¥28.00", "商户名称", "测试餐厅", "支付方式", "银行卡"))
        assertEquals("测试餐厅", bill11.shop)
        assertEquals("银行卡", bill11.account)
        val bill12 = checkBill(TYPE_SPEEDING, 28.0,
            page(PKG_MTWM, "交易详情", "交易成功", "订单金额", "40.00", "支付金额", "40.00", "实付金额", "28.00", "优惠", "12.00"))
        assertEquals(12.0, bill12.entity.preferentialAmount, 0.001)
        checkBill(TYPE_SPEEDING, 9.9,
            page(PKG_DY, "消费详情", "¥9.90", "商家", "测试店铺"))
    }

    @Test fun walletAndFundTransfers() {
        val bill13 = checkBill(TYPE_TRANSFER, 50.0,
            page(PKG_PDD, "充值成功", "¥50.00", "充值方式", "银行卡"))
        assertEquals("多多钱包", bill13.account2)
        checkBill(TYPE_TRANSFER, 50.0,
            page(PKG_PDD, "充值成功", "余额充值", "50.00", "付款方式", "测试银行"))
        val bill15 = checkBill(TYPE_TRANSFER, 80.0,
            page(PKG_DCEP, "存银行成功", "¥80.00", "完成"))
        assertNull(bill15.account2)
        val bill28 = checkBill(TYPE_TRANSFER, 80.0,
            page(PKG_DCEP, "存银行成功", "¥", "80.00", "存钱到 测试银行"))
        assertEquals("测试银行", bill28.account2)
        val bill29 = checkBill(TYPE_TRANSFER, 80.0,
            page(PKG_DCEP, "充钱包成功", "¥", "80.00", "充钱到", "数字人民币"))
        assertEquals("数字人民币", bill29.account2)
        val bill30 = checkBill(TYPE_INCOME, 0.62,
            page(PKG_ALI, "收益详情", "收益发放：余利宝", "+0.62", "创建时间", "2026-12-10 12:00:00"))
        assertEquals("余利宝", bill30.account)
        val bill31 = checkBill(TYPE_TRANSFER, 100.0,
            page(PKG_ALI, "转入详情", "转入到：余利宝", "100.00", "创建时间", "2026-12-10 12:00:00"))
        assertEquals("余利宝", bill31.account2)
    }

    @Test fun bankTransactionsAndNoise() {
        val bill17 = checkBill(TYPE_SPEEDING, 12.5,
            NotificationParser.parse("测试银行", "动账提醒", "您尾号1234的储蓄卡消费人民币12.50元，商户：测试小店。"))
        assertEquals("测试银行(1234)", bill17.account)
        assertEquals("测试小店", bill17.shop)
        assertNull(NotificationParser.parse("测试银行", "余额提醒", "您的可用余额为人民币888.88元。"))
        assertNull(NotificationParser.parse("支付宝", "好礼来袭", "您有一张￥10.00优惠券待领取"))
        checkBill(TYPE_INCOME, 18.5,
            SmsParser.parse("【测试银行】您尾号1234的卡消费退款到账人民币18.50元。"))
        assertNull(SmsParser.parse("【测试银行】您尾号1234的卡消费人民币18.50元失败。"))
        assertNull(SmsParser.parse("【测试银行】本月账户余额人民币3680.00元。"))
    }

    @Test fun sameReceiptAcrossAllFourSources() {
        checkBill(TYPE_INCOME, 20.0,
            NotificationParser.parse("支付宝", "支付宝", "收款到账20.00元"))
        checkBill(TYPE_INCOME, 20.0,
            SmsParser.parse("【测试银行】收款到账20.00元。"))
        checkBill(TYPE_INCOME, 20.0,
            NotificationParser.parse("测试银行", "动账通知", "收款到账20.00元。"))
        checkBill(TYPE_INCOME, 20.0,
            page(PKG_ALI, "收款详情", "当前状态", "收款成功", "收款金额", "20.00元", "收款方式", "余额"))
    }

    @Test fun sourceSwitchesSurviveReload() {
        val old = AutoSourceConfig.decode("""{"tb":true,"tm":true,"ali":false,"ysf":false}""")
        assertFalse(old.isEnabled(PKG_TB))
        assertFalse(old.isEnabled(AutoSourceConfig.PKG_TM))
        assertTrue(old.acceptsNotification("com.icbc"))
        assertFalse(old.acceptsNotification(PKG_ALI))
        assertFalse(old.acceptsNotification(PKG_YSF))
        val saved = AutoSourceConfig.decode(old.copy(bankNotifications = false, taobao = true).encode())
        assertFalse(saved.acceptsNotification("com.icbc"))
        assertTrue(saved.isEnabled(PKG_TB))
    }

    @Test fun preservesSmsAndNotificationTime() {
        val time = 1680000000000L
        assertEquals(time, SmsParser.parse("【测试银行】消费12.30元", time = time)?.entity?.time)
        assertEquals(time, NotificationParser.parse("银行", "付款成功", "￥12.30", time)?.entity?.time)
    }

    @Test fun neverUseBalanceDiscountOrOriginalOrderAsRefund() {
        assertNull(page(PKG_ALI, "账单详情", "账户余额", "100.00", "优惠", "1.00元"))
        assertNull(page(PKG_ALI, "账单详情", "有退款", "付款金额", "100.00元"))
        assertNull(page(PKG_ALI, "账单详情", "订单金额", "100.00元", "实付金额", "0.00元"))
    }

    @Test fun alipayTapRequiresSuccessEvenOnNfcResultActivity() {
        val activity = "com.alipay.android.phone.nfcpay.ui.NfcPayActivity"
        val waiting = listOf("碰一下", "安全支付中…", "¥12.30", "付款方式", "账户余额")
        assertNull(AutoPageParser.parse(PKG_ALI, activity, waiting, config, "支付宝"))
        assertNull(AutoPageParser.parse(PKG_ALI, activity, listOf("碰一下", "¥12.30"), config, "支付宝"))
        val success = waiting + listOf("支付成功", "计算中", "碰一下立减", "¥1.00")
        val bill = checkBill(TYPE_SPEEDING, 12.30, AutoPageParser.parse(PKG_ALI, activity, success, config, "支付宝"))
        assertEquals("支付宝", bill.account)
        assertEquals(1.0, bill.entity.preferentialAmount, 0.001)
        assertNull(AutoPageParser.parse(PKG_ALI, activity, success + "支付失败", config, "支付宝"))
        assertNull(page(PKG_ALI, "支付成功", "计算中", "碰一下立减", "¥1.00"))
        assertNull(page(PKG_ALI, "还款信用卡", "还款金额", "¥100.00", "银行处理中"))
    }

    @Test fun digitalYuanSpokenAmountsWalletSidesAndNotes() {
        val paid = checkBill(TYPE_SPEEDING, 10.25, page(PKG_DCEP, "交易详情", "便利店", "支出 10 点 25 元",
            "付款钱包 北京银行(1234)", "收款钱包", "商户钱包", "转钱附言：午餐", "优惠 ¥1.00"))
        assertEquals("北京银行(1234)", paid.account)
        assertEquals("便利店-午餐", paid.entity.remark)
        assertEquals(1.0, paid.entity.preferentialAmount, 0.001)
        val income = checkBill(TYPE_INCOME, 13.50, page(PKG_DCEP, "交易详情", "张三", "收入13点50元",
            "付款钱包", "对方钱包", "收款钱包 北京银行(1234)"))
        assertEquals("北京银行(1234)", income.account)
        val topUp = checkBill(TYPE_TRANSFER, 25.0, page(PKG_DCEP, "交易详情", "充钱包-测试银行(0001)", "收入25元"))
        assertEquals("测试银行(0001)", topUp.account)
        assertEquals("数字人民币", topUp.account2)
        val withdraw = checkBill(TYPE_TRANSFER, 5.0, page(PKG_DCEP, "交易详情", "存银行-测试银行(0001)", "支出5元"))
        assertEquals("数字人民币", withdraw.account)
        assertEquals("测试银行(0001)", withdraw.account2)
        val sent = checkBill(TYPE_SPEEDING, 5.25, page(PKG_DCEP, "转钱成功 ¥5点25", "转给 便利店"))
        assertEquals("便利店", sent.shop)
        assertEquals("数字人民币", sent.account)
        assertNull(page(PKG_DCEP, "交易详情", "转钱失败", "支出 5 点 25 元"))
    }

    @Test fun jdCashierAndWallet() {
        val bill = checkBill(TYPE_SPEEDING, 42.25, page(PKG_JD, "付款成功", "白条支付¥42.25，共优惠¥5.00", "查看订单", "¥99.00"))
        assertEquals("京东白条", bill.account)
        assertEquals(5.0, bill.entity.preferentialAmount, 0.001)
        assertNull(page(PKG_JD, "付款成功", "查看订单", "猜你喜欢", "¥999.00"))
        assertNull(page(PKG_JD, "下单成功", "需付款", "¥99.00", "查看订单"))
        val transfer = checkBill(TYPE_TRANSFER, 120.0, page(PKG_JD, "账单详情", "京东小金库-转出",
            "转出金额：120.00", "转出至：测试银行(8888)"))
        assertEquals("京东小金库", transfer.account)
        assertEquals("测试银行(8888)", transfer.account2)
    }

    @Test fun douyinCreditRefundAndCompensation() {
        val credit = checkBill(TYPE_SPEEDING, 12.34, page(PKG_DY, "购买成功", "抖音月付，确认收货后付款¥12.34", "完成"))
        assertEquals("抖音月付", credit.account)
        val refunded = checkBill(TYPE_INCOME, 5.80, page(PKG_DY, "退款详情", "实际退款：5.80元",
            "退款方式", "抖音支付(零钱)", "退款时间", "2025-02-20 14:58:45", "订单金额", "99.00"))
        assertEquals("抖音零钱", refunded.account)
        val payout = checkBill(TYPE_INCOME, 6.0, page(PKG_DY, "赔付详情", "赔付金额 ￥6.00", "赔付途径", "抖音支付-测试银行(0088)"))
        assertEquals("测试银行(0088)", payout.account)
        assertNull(page(PKG_DY, "退款详情", "退款处理中", "退款金额", "5.80元", "退款时间", "2025-02-20 14:58:45"))
    }

    @Test fun meituanTaobaoAndTmallCompletedOrders() {
        val meal = checkBill(TYPE_SPEEDING, 19.80, page(PKG_MTWM, "支付成功 ¥19.80", "已优惠￥8.20", "支付渠道 美团月付"))
        assertEquals(8.20, meal.entity.preferentialAmount, 0.001)
        assertEquals("美团月付", meal.account)
        checkBill(TYPE_INCOME, 8.20, page(PKG_MTWM, "交易详情", "入账金额：8.20", "退款成功", "退款至 美团零钱"))
        val shopping = checkBill(TYPE_SPEEDING, 30.99, page(PKG_TB, "支付成功", "¥30.99", "支付宝账号", "****", "账户余额", "查看订单"))
        assertEquals("支付宝", shopping.account)
        val order = checkBill(TYPE_SPEEDING, 20.50, page(PKG_TM, "订单详情", "商品金额：35.00", "实付款：￥20.50", "付款方式：花呗分期"))
        assertEquals("花呗", order.account)
        assertNull(page(PKG_TB, "支付成功", "正在校验", "¥30.99", "查看订单"))
        assertNull(page(PKG_TM, "订单详情", "实付款：￥20.50", "订单已取消"))
    }

    @Test fun pddMultiLinePaymentMethods() {
        val paid = checkBill(TYPE_SPEEDING, 19.9, page(PKG_PDD, "账单详情", "实付金额", "￥19.90",
            "支付方式", "多多钱包余额：¥10.00\n测试银行(1111)：¥9.90"))
        assertNull(paid.account)
        assertEquals(listOf(MultiAccountItem("多多钱包", 10.00), MultiAccountItem("测试银行(1111)", 9.90)), paid.multiAccount)
    }

    @Test fun midnightAndYearlessPaymentTimesUseTheReceiptDate() {
        val reference = AutoDateParser.parse("2026年01月01日 12:15:30")
        val midnight = AutoDateParser.parse("2025年12月31日 00:00", reference)
        assertTrue(midnight > 0)
        assertEquals(midnight, AutoDateParser.parse("12月31日 00:00", reference))
        assertEquals(midnight + 86_400_000L, AutoDateParser.parse("00:00", reference))
        assertEquals(reference - 86_400_000L, AutoDateParser.parse("12月31日", reference))
    }
}
