package com.oentap.ledger.auto

import com.oentap.ledger.account.belongsToBook
import com.oentap.ledger.auto.parser.BankAccounts
import com.oentap.ledger.auto.parser.MultiAccountItem
import com.oentap.ledger.auto.parser.ParserModel
import com.oentap.ledger.data.entity.AccountEntity
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.extra.ExtraBanks
import com.oentap.ledger.main.entry.MultiAccountEntry
import kotlin.math.roundToLong

internal fun requiresBorrowAccount(detailType: Int, itemName: String?, second: Boolean): Boolean {
    if (detailType != DetailEntity.TYPE_BORROW) return false
    return if (second) itemName == "借出" || itemName == "还款" else itemName == "借入" || itemName == "收款"
}

internal fun isAccountUsable(account: AccountEntity?, bookId: Long, borrow: Boolean = false): Boolean =
    account != null && !account.isDelete && account.belongsToBook(bookId) &&
        (account.type == AccountEntity.TYPE_BORROW) == borrow

/** 单边借贷文本通常是资金账户，放到借贷对象的另一侧。 */
internal fun autoAccountText(model: ParserModel, detailType: Int, itemName: String?, second: Boolean): String? {
    val from = model.account?.takeIf { it.isNotBlank() }
    val to = model.account2?.takeIf { it.isNotBlank() }
    return when {
        detailType == DetailEntity.TYPE_INCOME -> if (second) null else to ?: from
        detailType == DetailEntity.TYPE_SPEEDING -> if (second) null else from ?: to
        detailType == DetailEntity.TYPE_BORROW && (from == null || to == null) ->
            if (requiresBorrowAccount(detailType, itemName, second)) null else from ?: to
        second -> to
        else -> from
    }
}

/** 卡尾号、银行和卡种有冲突时，连之前记住的账户也需要重新确认。 */
internal class AutoAccountMatcher(text: String) {
    private val name = normalize(text)
    private val tail = cardTail(name)
    private val bank = bankName(name)
    private val kind = when {
        name.contains("信用卡") || name.contains("贷记卡") -> AccountEntity.TYPE_CREDIT
        name.contains("储蓄卡") || name.contains("借记卡") -> AccountEntity.TYPE_DEBIT
        else -> null
    }

    fun compatible(account: AccountEntity): Boolean {
        val accountName = normalize(account.name)
        if (kind != null && account.type != kind) return false
        if (account.type == AccountEntity.TYPE_CASH && accountName != name) return false
        if (tail != null) {
            val accountTail = accountTail(account)
            if (accountTail != null && accountTail != tail) return false
            if (accountTail == null && account.type !in cardTypes) return false
        }
        if (bank != null) {
            val otherBank = bankName(accountName) ?: bankName(account.icon.orEmpty())
            if (otherBank != null && bank != otherBank) return false
            if (account.type !in cardTypes && accountName != name) return false
        }
        return true
    }

    fun match(accounts: List<AccountEntity>, selectedId: Long?, legacyId: Long?): AccountEntity? {
        if (name.isEmpty()) return null
        val candidates = accounts.filter(::compatible)
        candidates.firstOrNull { it.id == selectedId }?.let { return it }
        val exact = candidates.filter { normalize(it.name) == name }
        if (tail != null) {
            if (exact.isNotEmpty()) return exact.singleOrNull()
            val matching = candidates.filter { accountTail(it) == tail }
            if (bank != null) {
                val sameBank = matching.filter { bankName(it.name) == bank || bankName(it.icon.orEmpty()) == bank }
                if (sameBank.isNotEmpty()) return sameBank.singleOrNull()
            }
            return matching.singleOrNull()
        }
        if (bank != null) {
            return candidates.singleOrNull { bankName(it.name) == bank || bankName(it.icon.orEmpty()) == bank }
        }
        if (exact.isNotEmpty()) return exact.singleOrNull()
        // 旧版本曾把最近账户当作匹配记住。只接受还有名称依据的旧别名。
        val similar = candidates.singleOrNull { name.length >= 2 && normalize(it.name).startsWith(name) }
        return similar?.takeIf { it.id == legacyId }
    }

    private fun accountTail(account: AccountEntity): String? =
        account.cardNum?.filter(Char::isDigit)?.takeIf { it.length >= 4 }?.takeLast(4) ?: cardTail(account.name)

    private fun bankName(label: String): String? {
        val raw = normalize(label).substringBefore('(').substringBefore("尾号").trimEnd { it.isDigit() || it == '*' }
        val compact = BankAccounts.canonical(raw.removeSuffix("借记卡"))
        if (compact == "邮政储蓄") return compact
        return ExtraBanks.deposits.firstOrNull { compact.contains(it.name) }?.name
            ?: ExtraBanks.aliases.entries.firstOrNull { (_, aliases) ->
                aliases.any { compact.contains(it, ignoreCase = true) }
            }?.key
            ?: otherBank.find(compact)?.value
    }

    private fun normalize(value: String): String {
        val compact = value.filterNot(Char::isWhitespace).replace('（', '(').replace('）', ')').removeSuffix("的")
        return when (compact) {
            "微信", "微信支付", "零钱", "微信零钱" -> "微信钱包"
            "支付宝余额", "支付宝账户余额" -> "支付宝"
            else -> compact
        }
    }

    private fun cardTail(value: String): String? = digits.find(value)?.value?.takeLast(4)

    companion object {
        private val digits = Regex("""(?<!\d)\d{4,19}(?!\d)""")
        private val otherBank = Regex("""[\u4e00-\u9fff]{1,12}银行""")
        private val cardTypes = setOf(AccountEntity.TYPE_DEBIT, AccountEntity.TYPE_CREDIT)
    }
}

/** 只记住两端金额和原始名称都唯一的对应关系，用户重排组合账户不会影响匹配。 */
internal fun comboMappings(
    parsed: List<MultiAccountItem>,
    chosen: List<MultiAccountEntry>
): List<Pair<String, Long>> {
    if (parsed.size < 2 || parsed.size != chosen.size) return emptyList()
    val sources = parsed.groupBy { (it.amount * 100).roundToLong() }
    val targets = chosen.groupBy { (it.amount * 100).roundToLong() }
    return sources.mapNotNull { (amount, entries) ->
        val name = entries.singleOrNull()?.name?.trim() ?: return@mapNotNull null
        if (amount <= 0L || name.isEmpty() || parsed.count { it.name?.trim() == name } > 1) return@mapNotNull null
        val account = targets[amount]?.singleOrNull() ?: return@mapNotNull null
        name to account.accountId
    }
}
