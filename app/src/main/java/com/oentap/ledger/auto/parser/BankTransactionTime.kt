package com.oentap.ledger.auto.parser

import java.util.Calendar

/** 缺省年份、日期或时刻均以短信接收时间为准，重新打开历史记录也得到同一交易时间。 */
internal object BankTransactionTime {
    private val fullDate = Regex("""(?<!\d)(20\d{2})[年./-](\d{1,2})[月./-](\d{1,2})(?!\d)[日号]?""")
    private val compactDate = Regex("""(?<!\d)(20\d{2})(\d{2})(\d{2})(?!\d)""")
    private val monthDay = Regex("""(?<!\d)(\d{1,2})[月/-](\d{1,2})(?!\d)[日号]?""")
    private val clock = Regex("""(\d{1,2})[:：时点](\d{2})(?:[:：分](\d{2}))?""")
    private val standaloneClock = Regex("""(?:交易时间|支付时间|北京时间|于|今日|今天)[:：\s]*(?=\d{1,2}[:：时点])""")
    private val separator = Regex("""[\s,，T]*""")

    fun parse(text: String, received: Long): Long {
        val reference = received.takeIf { it > 0 } ?: System.currentTimeMillis()
        val full = fullDate.find(text) ?: compactDate.find(text)
        val stamp = full ?: monthDay.find(text)
        val start = stamp?.range?.last ?: standaloneClock.find(text)?.range?.last ?: return reference
        val offset = separator.matchAt(text, start + 1)?.range?.last ?: start
        val time = clock.matchAt(text, offset + 1)
        val calendar = Calendar.getInstance().apply {
            timeInMillis = reference
            isLenient = false
        }
        if (stamp != null) {
            val index = if (full == null) 1 else 2
            val year = full?.groupValues?.get(1)?.toInt()
            val month = stamp.groupValues[index].toInt()
            val day = stamp.groupValues[index + 1].toInt()
            val currentMonth = calendar.get(Calendar.MONTH) + 1
            val afterReceipt = month > currentMonth || month == currentMonth && day > calendar.get(Calendar.DAY_OF_MONTH)
            val inferredYear = calendar.get(Calendar.YEAR) - if (afterReceipt) 1 else 0
            calendar.set(year ?: inferredYear, month - 1, day)
        }
        if (time != null) {
            calendar.set(Calendar.HOUR_OF_DAY, time.groupValues[1].toInt())
            calendar.set(Calendar.MINUTE, time.groupValues[2].toInt())
            calendar.set(Calendar.SECOND, time.groupValues[3].toIntOrNull() ?: 0)
            calendar.set(Calendar.MILLISECOND, 0)
        }
        return try {
            if (stamp == null && calendar.timeInMillis > reference + 12 * 60 * 60 * 1000L) {
                calendar.add(Calendar.DAY_OF_MONTH, -1)
            }
            calendar.timeInMillis
        } catch (_: IllegalArgumentException) {
            reference
        }
    }
}
