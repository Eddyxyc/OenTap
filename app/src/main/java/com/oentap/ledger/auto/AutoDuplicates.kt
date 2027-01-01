package com.oentap.ledger.auto

import android.content.Context
import com.oentap.ledger.auto.data.AutoSettings
import com.oentap.ledger.auto.parser.BankAccounts
import com.oentap.ledger.auto.parser.ParserModel
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.detail.extra.ComboSplitter
import com.oentap.ledger.detail.extra.FeeSplitter
import com.oentap.ledger.sms.SmsStore
import kotlin.math.abs

/** 同一次收款可能同时出现在支付页、银行通知、短信和手工输入中。 */
internal object AutoDuplicates {
    private const val WINDOW = 60_000L
    private val tail = Regex("""(?<![0-9])[0-9]{4}(?![0-9])""")

    private fun String?.normalized() = orEmpty().trim().replace(" ", "")
        .replace("（", "(").replace("）", ")")

    private fun compatible(first: String?, second: String?): Boolean {
        val left = first.normalized()
        val right = second.normalized()
        return left.isEmpty() || right.isEmpty() || left == right
    }

    private fun sameAmount(a: Double, b: Double) = Math.round(a * 100) == Math.round(b * 100)

    private fun compatibleCard(first: String?, second: String?): Boolean {
        val left = tail.find(first.orEmpty())?.value ?: return true
        val right = tail.find(second.orEmpty())?.value ?: return true
        return left == right
    }

    private fun accountKey(text: String?): String {
        val name = text.normalized()
        return when (name) {
            "微信", "微信支付", "零钱", "微信零钱" -> "微信钱包"
            "支付宝余额", "支付宝账户余额" -> "支付宝"
            else -> {
                val card = tail.find(name)?.value ?: return name
                val bank = name.substringBefore(card).trimEnd('(', '*').removeSuffix("尾号")
                BankAccounts.canonical(bank) + "(" + card + ")"
            }
        }
    }

    /** 自动合并待处理项时比弹出重复提示更保守，避免丢掉同价的另一笔。 */
    fun sameSource(first: ParserModel, second: ParserModel): Boolean {
        if (first.smsId > 0 && first.smsId == second.smsId && first.smsReceivedAt == second.smsReceivedAt) return true
        val left = first.entity
        val right = second.entity
        if (left.detailType != right.detailType || !sameAmount(left.amount, right.amount) ||
            abs(left.time - right.time) > WINDOW || first.currencyCode != second.currencyCode) return false
        if (first.selection != null && second.selection != null && first.selection?.bookId != second.selection?.bookId) return false
        if (accountKey(first.account) != accountKey(second.account) || accountKey(first.account2) != accountKey(second.account2)) return false
        if (first.multiAccount.orEmpty() != second.multiAccount.orEmpty()) return false
        val shop = first.shop.normalized()
        if (shop != second.shop.normalized()) return false
        return shop.isNotEmpty() || (left.time == right.time && first.channel == second.channel)
    }

    suspend fun find(
        context: Context, model: ParserModel, onlyAuto: Boolean = false, chosen: DetailEntity? = model.selection
    ): Long {
        val db = AppDatabase.get(context)
        val recorded = SmsStore.source(context, model)?.detailId ?: 0L
        if (recorded > 0L) {
            val detail = db.detailDao().findById(recorded)
            if (detail != null && !detail.isDelete && !detail.isPre) return recorded
        }
        if (chosen?.isPre == true) return 0L
        val mapper = AutoMapper(context, db, AutoSettings.get(context))
        val book = if (chosen == null) mapper.resolveBook(model.shop) else db.accountBookDao().find(chosen.bookId) ?: return 0L
        val type = chosen?.detailType ?: model.entity.detailType
        val time = (chosen?.time ?: model.entity.time).takeIf { it > 0 } ?: System.currentTimeMillis()
        val candidates = db.autoDao().detailsInWindow(book.id, time - WINDOW, time + WINDOW, type)
        if (candidates.isEmpty()) return 0L
        val currency = when {
            chosen != null -> chosen.currency
            model.currencyCode != null -> db.currencyDao().all().firstOrNull { it.code == model.currencyCode }?.id?.toInt() ?: return 0L
            model.bankMessage || model.smsId > 0L -> 0
            else -> book.currency
        }
        val itemName = chosen?.itemTypeName
        val firstText = autoAccountText(model, type, itemName, false)
        val secondText = autoAccountText(model, type, itemName, true)
        val firstId = chosen?.accountId?.takeIf { it > 0 } ?: mapper.resolveAccount(
            book.id, firstText, fallback = false, borrow = requiresBorrowAccount(type, itemName, false)
        )?.id
        val secondId = chosen?.account2Id?.takeIf { it > 0 } ?: mapper.resolveAccount(
            book.id, secondText, fallback = false, borrow = requiresBorrowAccount(type, itemName, true)
        )?.id
        val accounts = model.selectedAccounts.orEmpty().map { it.accountId }.toSet()
        val seen = mutableSetOf<Long>()
        val incoming = chosen?.currencyAmount?.takeIf { it > 0 } ?: chosen?.amount ?: model.entity.amount
        val fee = if (type == DetailEntity.TYPE_TRANSFER) model.handlingFee else 0.0
        val interest = if (type == DetailEntity.TYPE_BORROW) model.interest else 0.0
        val principal = if (onlyAuto) incoming else FeeSplitter.principal(incoming, fee, model.outIncludeHandlingFee, interest)
        for (row in candidates) {
            if (row.id in seen || (onlyAuto && row.from != DetailEntity.FROM_AUTO)) continue
            if (row.from == DetailEntity.FROM_ACCOUNT_CHANGE || row.from == DetailEntity.FROM_REFUND) continue
            val party = row.shopName?.takeIf { it.isNotBlank() } ?: row.remark
            if (!compatible(party, model.shop) && !compatible(party, chosen?.shopName ?: model.shop)) continue
            val main = paymentRows(db, row).filter { it.currencyRate >= 0f }
            if (main.isEmpty()) continue
            main.mapTo(seen) { it.id }
            if (main.any { (if (it.currencyAmount > 0) it.currency else book.currency) != currency }) continue
            if (accounts.isNotEmpty() && accounts != main.map { it.accountId }.toSet()) continue
            if (accounts.isEmpty() && main.size > 1 && model.multiAccount.isNullOrEmpty()) continue
            if (accounts.isEmpty() && firstId != null && main.none { it.accountId == firstId }) continue
            if (secondId != null && type >= DetailEntity.TYPE_TRANSFER && row.account2Id != secondId) continue
            if (firstId == null && !firstText.isNullOrBlank()) {
                val account = db.accountDao().find(row.accountId) ?: continue
                val card = account.cardNum?.trim()?.takeLast(4)?.ifEmpty { null } ?: account.name
                if (!compatibleCard(firstText, card)) continue
                if (!AutoAccountMatcher(firstText).compatible(account) &&
                    (party.isNullOrBlank() || party.normalized() != model.shop.normalized())) continue
            }
            val total = main.sumOf { it.currencyAmount.takeIf { value -> value > 0 } ?: it.amount }
            if (sameAmount(incoming, total) || sameAmount(principal, total)) return main.minOf { it.id }
        }
        return 0L
    }

    /** 只允许替换完整的自动记账组。已关联退款、分期、报销的明细需从原单编辑。 */
    suspend fun replaceableRows(db: AppDatabase, id: Long): List<DetailEntity> {
        val row = db.detailDao().findById(id) ?: return emptyList()
        if (row.isDelete || row.from != DetailEntity.FROM_AUTO || row.currencyRate < 0f) return emptyList()
        val rows = paymentRows(db, row)
        if (row.linkId > 0 && rows.size != db.detailDao().listByLink(row.linkId).size) return emptyList()
        if (rows.any { it.refundAmount > 0 || it.installment > 0 || it.bxAmount > 0 || it.isPre }) return emptyList()
        return rows
    }

    /** 只合并组合支付和手续费、利息衍生行，手动关联的其他明细独立处理。 */
    suspend fun paymentRows(db: AppDatabase, row: DetailEntity): List<DetailEntity> {
        if (row.linkId <= 0) return listOf(row)
        val name = db.detailLinkDao().find(row.linkId)?.name
        val combo = name == ComboSplitter.linkName(row.detailType, row.itemTypeName.orEmpty())
        if (!combo && name != "转账关联" && name != "借贷关联") return listOf(row)
        val linked = db.detailDao().listByLink(row.linkId)
        return linked.filter {
            it.bookId == row.bookId && it.from == row.from && it.time == row.time &&
                (it.id == row.id || it.currencyRate < 0f || (combo && it.detailType == row.detailType))
        }
    }
}
