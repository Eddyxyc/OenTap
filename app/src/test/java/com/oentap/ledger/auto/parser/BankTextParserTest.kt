package com.oentap.ledger.auto.parser

import com.oentap.ledger.data.entity.DetailEntity
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BankTextParserTest {
    private fun stamp(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int = 0) =
        Calendar.getInstance().apply {
            clear()
            set(year, month - 1, day, hour, minute, second)
        }.timeInMillis

    @Test fun transactionDateAndTailFromBody() {
        val received = stamp(2026, 12, 31, 5, 13, 43)
        val sms = requireNotNull(SmsParser.parse(
            "【测试银行】您尾号9999的账户于11月18日消费人民币42.25元，商户：北街超市", time = received
        ))
        assertEquals(stamp(2026, 11, 18, 5, 13, 43), sms.entity.time)
        assertEquals("测试银行(9999)", sms.account)
        assertEquals("北街超市", sms.shop)
        assertEquals(42.25, sms.entity.amount, 0.001)
        assertEquals(DetailEntity.TYPE_SPEEDING, sms.entity.detailType)
        assertNull(sms.currencyCode)
    }

    @Test fun newYearAndMidnightAreRelativeToOriginalReceipt() {
        val received = stamp(2025, 1, 1, 0, 3)
        val old = requireNotNull(SmsParser.parse("您的卡尾号9999于12月31日23:59:42消费5元[招行]", time = received))
        assertEquals(stamp(2024, 12, 31, 23, 59, 42), old.entity.time)
        assertEquals("招商银行(9999)", old.account)
        val midnight = SmsParser.parse("【工行】2025-01-01 00:00:00 收入1,222.90元", time = received)
        assertEquals(stamp(2025, 1, 1, 0, 0), midnight?.entity?.time)
        assertEquals(received, SmsParser.parse("您的卡于02月31日支出18.50元", time = received)?.entity?.time)
        assertEquals(received, SmsParser.parse("消费12.30元", time = received)?.entity?.time)
    }

    @Test fun bankNotificationAndSmsUseSameAccountAndCurrency() {
        val sms = requireNotNull(SmsParser.parse("【中国工商银行】您储蓄卡尾号1234消费USD12.35，商户：小店。"))
        val notice = requireNotNull(NotificationParser.parse("com.icbc", "动账通知", "卡号****1234消费12.35美元，商户：小店。"))
        assertEquals("工商银行(1234)", notice.account)
        assertEquals(notice.account, sms.account)
        assertEquals("USD", notice.currencyCode)
        assertEquals(notice.currencyCode, sms.currencyCode)
        assertEquals(sms.entity.amount, notice.entity.amount, 0.001)
        assertEquals(12.35, sms.entity.amount, 0.001)
        assertEquals("HKD", SmsParser.parse("【招商银行】消费退款到账港币18.50元")?.currencyCode)
    }

    @Test fun preservesTransferDirectionAndFeeBasis() {
        val sms = requireNotNull(SmsParser.parse(
            "【招商银行】转入账户：建设银行(4321)，转出账户：招商银行(6789)，转账金额1,234.00元，另收手续费2.50元。"
        ))
        assertEquals("招商银行(6789)", sms.account)
        assertEquals("建设银行(4321)", sms.account2)
        assertEquals(DetailEntity.TYPE_TRANSFER, sms.entity.detailType)
        assertEquals(1234.0, sms.entity.amount, 0.001)
        assertEquals(2.5, sms.handlingFee, 0.001)
        assertTrue(sms.outIncludeHandlingFee)
        val included = requireNotNull(SmsParser.parse("【工行】尾号1234向尾号4321转账101元，含手续费1元"))
        assertFalse(included.outIncludeHandlingFee)
        assertEquals("工商银行(1234)", included.account)
        assertEquals("工商银行(4321)", included.account2)
        val debit = requireNotNull(SmsParser.parse("【建行】取款100.00元，另收手续费2元"))
        assertEquals(102.0, debit.entity.amount, 0.001)
        assertEquals(0.0, debit.handlingFee, 0.001)
    }

    @Test fun refusesAmbiguousAmountsAndUnfinishedPayments() {
        assertNull(NotificationParser.parse("微信支付", "微信支付", "￥100.00"))
        for (text in listOf("消费1234", "消费12.345元", "消费1,23.40元", "支付失败12元", "退款中18元",
            "您消费12元，收入25元", "支付12元可享优惠", "您有待入账金额22.50元", "账户余额1,234.00元",
            "您的验证码1234，消费99.00元", "转账120元正在处理", "转入-1元", "消费+10.00元")) {
            assertNull(text, SmsParser.parse(text))
        }
    }

    @Test fun notificationTitleAndBankSpecificWording() {
        val sms = requireNotNull(SmsParser.parse("【建行】您的尾号9876储蓄卡在东街药店消费人民币55.00元，活期余额220.00元。"))
        assertEquals("东街药店", sms.shop)
        assertEquals("建设银行(9876)", sms.account)
        val notice = requireNotNull(NotificationParser.parse("cmb.pb", "收款到账19元", "尾号8765，商户名称：小店"))
        assertEquals(DetailEntity.TYPE_INCOME, notice.entity.detailType)
        assertEquals("招商银行(8765)", notice.account)
        assertEquals(19.0, notice.entity.amount, 0.001)
        val salary = requireNotNull(SmsParser.parse("您尾号9999的卡于12/31 09:45代发工资人民币2,500元。【中国农业银行】"))
        assertEquals("农业银行(9999)", salary.account)
        assertEquals(DetailEntity.TYPE_INCOME, salary.entity.detailType)
        assertEquals("代发工资", salary.shop)
        val deposit = requireNotNull(SmsParser.parse("【工行】交易时间：2026.2.9 08:30，交易类型：转入，交易金额：人民币180.00元"))
        assertEquals(DetailEntity.TYPE_INCOME, deposit.entity.detailType)
        assertEquals(stamp(2026, 2, 9, 8, 30), deposit.entity.time)
    }

    @Test fun validatesTwoAmountsInSameTransfer() {
        val message = "【建行】尾号1234转出101元至招商银行尾号9999，手续费1元，实际到账"
        val sms = requireNotNull(SmsParser.parse(message + "100元"))
        assertEquals("建设银行(1234)", sms.account)
        assertEquals("招商银行(9999)", sms.account2)
        assertEquals(DetailEntity.TYPE_TRANSFER, sms.entity.detailType)
        assertFalse(sms.outIncludeHandlingFee)
        assertNull(SmsParser.parse(message + "5元"))
    }
}
