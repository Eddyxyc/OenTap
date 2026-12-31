package com.oentap.ledger.auto

import androidx.room.withTransaction
import com.oentap.ledger.auto.data.AutoDao
import com.oentap.ledger.auto.data.AutoSettings
import com.oentap.ledger.auto.parser.PageText
import com.oentap.ledger.auto.parser.ParserModel
import com.oentap.ledger.core.Settings
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.repo.bookIdMatches
import com.oentap.ledger.data.entity.AccountBookEntity
import com.oentap.ledger.data.entity.AccountEntity
import com.oentap.ledger.data.entity.AppConfigEntity
import com.oentap.ledger.data.entity.AutoAccountMapEntity
import com.oentap.ledger.data.entity.AutoBookMapEntity
import com.oentap.ledger.data.entity.AutoMemberMapEntity
import com.oentap.ledger.data.entity.AutoRemarkMapEntity
import com.oentap.ledger.data.entity.AutoShopMapEntity
import com.oentap.ledger.data.entity.AutoTagMapEntity
import com.oentap.ledger.data.entity.AutoTypeMapEntity
import com.oentap.ledger.data.entity.CategoryEntity
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.data.entity.ShopEntity
import com.oentap.ledger.data.entity.SubCategoryEntity
import com.oentap.ledger.data.entity.TagEntity
import com.oentap.ledger.data.entity.TagGroupEntity
import com.oentap.ledger.main.entry.MultiAccountEntry
import java.util.Calendar

/**
 * 按目标账本将解析结果匹配为待确认明细。账户或分类有歧义时留空，等用户选择。
 * 完成入账后由 [saveMappings] 记住选择。
 */
class AutoMapper(
    private val context: android.content.Context,
    private val db: AppDatabase,
    private val settings: AutoSettings
) {

    private val dao: AutoDao get() = db.autoDao()

    /** 当前账本（沿用记一笔页的「当前账本」设置）。 */
    suspend fun currentBook(): AccountBookEntity {
        val books = db.accountBookDao().all()
        if (books.isEmpty()) {
            val id = db.accountBookDao().insert(AccountBookEntity(name = "日常账本"))
            return db.accountBookDao().find(id) ?: AccountBookEntity(id = id, name = "日常账本")
        }
        val currentId = Settings.get(context).currentBookId
        return books.firstOrNull { it.id == currentId } ?: books.first()
    }

    /**
     * 把解析结果组装成待入账的明细（不落库）。
     *
     * @throws IllegalStateException 数据库上下文缺失
     */
    suspend fun buildEntity(
        model: ParserModel,
        targetBook: AccountBookEntity? = null,
        detailType: Int = model.entity.detailType.coerceIn(DetailEntity.TYPE_SPEEDING, DetailEntity.TYPE_BORROW)
    ): DetailEntity {
        val parsed = model.entity
        val book = targetBook ?: resolveBook(model.shop)
        val (category, itemType) = resolveType(book, detailType, model.shop, parsed.time)
        val twoAccounts = detailType == DetailEntity.TYPE_TRANSFER || detailType == DetailEntity.TYPE_BORROW
        val account = if (model.multiAccount.isNullOrEmpty()) {
            resolveAccount(book.id, autoAccountText(model, detailType, itemType?.name, false),
                fallback = !twoAccounts, borrow = requiresBorrowAccount(detailType, itemType?.name, false))
        } else null
        val account2 = if (twoAccounts) {
            resolveAccount(book.id, autoAccountText(model, detailType, itemType?.name, true),
                fallback = false, borrow = requiresBorrowAccount(detailType, itemType?.name, true))
                ?.takeUnless { it.id == account?.id }
        } else null

        var remark = parsed.remark ?: model.shop
        when (settings.remarkMode) {
            REMARK_EMPTY -> remark = null
            REMARK_MEMORY -> {
                val shop = model.shop?.trim()
                if (!shop.isNullOrEmpty()) {
                    val mapped = dao.remarkMaps(shop, 1).firstOrNull()?.remark
                    if (!mapped.isNullOrEmpty()) remark = mapped
                }
            }
            else -> Unit
        }

        val amount = PageText.round2(Math.abs(parsed.amount))
        var accountAmount = amount
        if (detailType == DetailEntity.TYPE_TRANSFER && model.handlingFee > 0.0 && model.outIncludeHandlingFee) {
            accountAmount = PageText.round2(amount + model.handlingFee)
        }

        val tagIds = resolveTags(book, model)
        val memberIds = resolveMembers(book, model.shop)
        val shopText = model.shop?.trim()?.takeIf { it.isNotEmpty() && settings.shopMode == SHOP_MEMORY && !twoAccounts }
        val shop = shopText?.let { resolveShop(book, it) }

        val tagNames = tagIds.mapNotNull { id -> db.tagDao().find(id)?.name }
        return DetailEntity(
            bookId = book.id,
            detailType = detailType,
            typeId = category?.id ?: 0L,
            itemTypeId = itemType?.id ?: 0L,
            typeName = category?.name,
            itemTypeName = itemType?.name,
            accountId = account?.id ?: 0L,
            account2Id = account2?.id ?: 0L,
            time = if (parsed.time > 0L) parsed.time else System.currentTimeMillis(),
            amount = amount,
            currency = if (model.bankMessage || model.smsId > 0) 0 else book.currency,
            currencyAmount = amount,
            accountAmount = accountAmount,
            accountAmount2 = if (twoAccounts) amount else 0.0,
            preferentialAmount = if (detailType == DetailEntity.TYPE_SPEEDING) PageText.round2(Math.abs(parsed.preferentialAmount)) else 0.0,
            remark = remark,
            shopId = shop?.id ?: 0L,
            shopName = shop?.name ?: shopText,
            tagIds = tagIds,
            tagName = tagNames.takeIf { it.isNotEmpty() }?.joinToString(","),
            memberIds = memberIds,
            memberSumAmount = -1.0,
            from = DetailEntity.FROM_AUTO,
            lastUpdateTime = System.currentTimeMillis()
        )
    }

    /** 保存前按数据库中的最新归属复核面板选择，同时处理打开面板后账户或分类被删的情况。 */
    suspend fun restoreSelection(
        selection: DetailEntity,
        model: ParserModel,
        multi: List<MultiAccountEntry> = emptyList()
    ): DetailEntity? {
        val book = db.accountBookDao().find(selection.bookId) ?: return null
        val type = selection.detailType
        if (selection.accountId <= 0L || type !in DetailEntity.TYPE_SPEEDING..DetailEntity.TYPE_BORROW) return null
        val category = db.categoryDao().find(selection.typeId)?.takeIf {
            !it.isDelete && it.detailType == type && bookIdMatches(it.bookId, book.id)
        } ?: return null
        val sub = if (selection.itemTypeId == 0L) null else {
            db.subCategoryDao().find(selection.itemTypeId)?.takeIf {
                !it.isDelete && it.categoryId == category.id && it.detailType == type &&
                    bookIdMatches(it.bookId, book.id)
            } ?: return null
        }
        if (type == DetailEntity.TYPE_BORROW && sub?.name !in BORROW_TYPES) return null
        val borrowFirst = requiresBorrowAccount(type, sub?.name, false)
        val sourceIds = multi.map { it.accountId }.ifEmpty { listOf(selection.accountId) }
        if (selection.accountId != sourceIds.first() || sourceIds.distinct().size != sourceIds.size) return null
        if (sourceIds.any { !isAccountUsable(db.accountDao().find(it), book.id, borrowFirst) }) return null
        if (type == DetailEntity.TYPE_TRANSFER || type == DetailEntity.TYPE_BORROW) {
            val second = db.accountDao().find(selection.account2Id)
            val borrowSecond = requiresBorrowAccount(type, sub?.name, true)
            if (!isAccountUsable(second, book.id, borrowSecond) || selection.account2Id in sourceIds) return null
        }
        val shop = if (selection.shopId > 0L) {
            db.shopDao().find(selection.shopId)?.takeIf { !it.isDelete && bookIdMatches(it.bookId, book.id) }
                ?: return null
        } else null
        val tags = selection.tagIds.distinct().map { id ->
            db.tagDao().find(id)?.takeIf { !it.isDelete && bookIdMatches(it.bookId, book.id) } ?: return null
        }
        for (id in selection.memberIds) {
            val member = db.memberDao().find(id) ?: return null
            if (member.isDelete || !bookIdMatches(member.bookId, book.id)) return null
        }
        return selection.copy(
            id = 0L,
            time = selection.time.takeIf { it > 0L } ?: model.entity.time,
            account2Id = if (type == DetailEntity.TYPE_TRANSFER || type == DetailEntity.TYPE_BORROW) selection.account2Id else 0L,
            typeName = category.name,
            itemTypeName = sub?.name,
            shopName = shop?.name ?: selection.shopName,
            tagIds = tags.map { it.id },
            tagName = tags.takeIf { it.isNotEmpty() }?.joinToString(",") { it.name },
            lastUpdateTime = System.currentTimeMillis()
        )
    }

    // ---- 账本 ----

    /** 原版 d4.b：0 当前账本 / -1 同商户记忆 / >0 指定账本。 */
    suspend fun resolveBook(shop: String?): AccountBookEntity {
        val books = db.accountBookDao().all()
        val current = currentBook()
        val mode = settings.bookMode
        if (mode > 0L) {
            return books.firstOrNull { it.id == mode } ?: current
        }
        if (mode == 0L) return current
        if (shop.isNullOrEmpty()) return current
        val mapped = dao.bookMap(shop.trim()) ?: return current
        return books.firstOrNull { it.id == mapped.bookId } ?: current
    }

    // ---- 账户 ----

    /** 只有缺少账户文本的单账户收支，才使用用户设置的默认账户。 */
    suspend fun resolveAccount(
        bookId: Long,
        text: String?,
        fallback: Boolean = true,
        borrow: Boolean = false
    ): AccountEntity? {
        if (text.isNullOrBlank()) {
            val id = settings.defaultAccountId
            if (borrow || !fallback || id <= 0L) return null
            return db.accountDao().find(id)?.takeIf { isAccountUsable(it, bookId) }
        }
        val key = text.trim()
        val accounts = db.accountDao().all().filter { isAccountUsable(it, bookId, borrow) }
        val memory = accountMemory(bookId, key, accounts)
        return AutoAccountMatcher(key).match(accounts, memory.selected?.accountId, memory.legacyId)
    }

    private data class AccountMemory(val selected: AutoAccountMapEntity?, val legacyId: Long?)

    private suspend fun accountMemory(bookId: Long, key: String, available: List<AccountEntity>): AccountMemory {
        var legacyId: Long? = null
        for (row in dao.accountMaps(key)) {
            if (available.none { it.id == row.accountId }) continue
            val scope = db.appConfigDao().get(accountScopeKey(row.id))
            if (scope == accountScope(bookId, row)) return AccountMemory(row, legacyId)
            if (scope == null && legacyId == null) legacyId = row.accountId
        }
        return AccountMemory(null, legacyId)
    }

    // 账户可跨账本共享。保留映射表原文，同时记录手选所在账本和行内容，避免恢复旧备份后复用 ID。
    private fun accountScopeKey(id: Long) = "auto_account_book_$id"

    private fun accountScope(bookId: Long, row: AutoAccountMapEntity) =
        "$bookId:${row.accountId}:${row.useTime}:${row.text}"

    /** 直接入账和草稿确认前的共同检查；组合账户由确认面板补全和校验。 */
    fun isReadyToSave(entity: DetailEntity, model: ParserModel): Boolean {
        if (entity.typeId <= 0L || entity.accountId <= 0L) return false
        if (!model.multiAccount.isNullOrEmpty() || !model.currencyCode.isNullOrBlank()) return false
        if (!entity.amount.isFinite() || !entity.accountAmount.isFinite() ||
            entity.amount <= 0.0 || entity.accountAmount <= 0.0) return false
        if (entity.detailType == DetailEntity.TYPE_BORROW && entity.itemTypeName !in BORROW_TYPES) return false
        if (entity.detailType == DetailEntity.TYPE_TRANSFER || entity.detailType == DetailEntity.TYPE_BORROW) {
            return entity.account2Id > 0L && entity.account2Id != entity.accountId
        }
        return true
    }

    // ---- 类别 ----

    /** 原版 a4.e.o + a4.e.n + a4.e.s：文本 → 小类（含账本默认类别）。 */
    suspend fun resolveType(
        book: AccountBookEntity,
        detailType: Int,
        shop: String?,
        time: Long
    ): Pair<CategoryEntity?, SubCategoryEntity?> {
        val categories = db.categoryDao().list(detailType).filter { bookIdMatches(it.bookId, book.id) }
        val categoryById = categories.associateBy { it.id }
        val subCategories = db.subCategoryDao().all().filter {
            bookIdMatches(it.bookId, book.id) && it.detailType == detailType &&
                !it.isDelete && categoryById.containsKey(it.categoryId)
        }

        fun pairOf(sub: SubCategoryEntity?): Pair<CategoryEntity?, SubCategoryEntity?> {
            if (sub == null) return null to null
            return categoryById[sub.categoryId] to sub
        }

        val key = shop?.trim().orEmpty()
        val inferred = inferSubcategory(key, subCategories)
        if (key.isNotEmpty()) {
            val mapped = dao.typeMap(key, book.id, detailType)
            val sub = subCategories.firstOrNull { it.id == mapped?.itemTypeId }
            if (mapped != null && sub != null) {
                // 旧版把第一个支出分类（通常为早餐）当成匹配结果，又把它保存成记忆。
                val mayBeFallback = sub.name in MEAL_NAMES && inferred?.name !in MEAL_NAMES
                if (!mayBeFallback || db.appConfigDao().get(mealKey(mapped.id)) == mealChoice(mapped)) {
                    return pairOf(sub)
                }
            }
        }
        if (inferred != null) return pairOf(maybeAdjustMeal(inferred, subCategories, detailType, time))
        val default = when (detailType) {
            DetailEntity.TYPE_SPEEDING -> subCategories.find { it.id == book.defSpeeding }
            DetailEntity.TYPE_INCOME -> subCategories.find { it.id == book.defIncome }
            DetailEntity.TYPE_TRANSFER -> subCategories.find { it.name == "账户互转" }
            DetailEntity.TYPE_BORROW -> subCategories.find { it.name == "借入" }
            else -> null
        }
        if (default != null) return pairOf(default)
        return categories.singleOrNull { it.name == key } to null
    }

    private fun mealKey(id: Long) = "auto_chosen_meal_$id"

    private fun mealChoice(row: AutoTypeMapEntity) = "${row.itemTypeId}:${row.useTime}:${row.text}"

    /** 原版 a4.e.n：早/午/晚餐、夜宵按时间换类别。 */
    private fun maybeAdjustMeal(
        sub: SubCategoryEntity,
        candidates: List<SubCategoryEntity>,
        detailType: Int,
        time: Long
    ): SubCategoryEntity {
        if (detailType != 0 || !MEAL_NAMES.contains(sub.name)) return sub
        val hour = Calendar.getInstance().apply {
            if (time > 0L) timeInMillis = time
        }.get(Calendar.HOUR_OF_DAY)
        val meal = when (hour) {
            in 4..9 -> "早餐"
            in 10..14 -> "午餐"
            in 15..20 -> "晚餐"
            else -> "夜宵"
        }
        if (meal == sub.name) return sub
        return candidates.firstOrNull { it.name == meal } ?: sub
    }

    // ---- 商家 / 标签 / 角色 ----

    private suspend fun resolveShop(book: AccountBookEntity, shopText: String): ShopEntity? {
        val mapped = dao.shopMap(shopText, book.id)
        if (mapped != null) return db.shopDao().find(mapped.shopId)?.takeIf {
            !it.isDelete && bookIdMatches(it.bookId, book.id)
        }
        return db.shopDao().all().singleOrNull {
            bookIdMatches(it.bookId, book.id) && it.name.trim() == shopText
        }
    }

    /** 原版 a4.e.r：交易渠道标签 + 同商户标签映射。 */
    suspend fun resolveTags(book: AccountBookEntity, model: ParserModel): List<Long> {
        val tags = mutableListOf<Long>()
        val channel = model.channel
        if (settings.channelTag && !channel.isNullOrEmpty()) {
            tags.add(ensureChannelTag(book.id, channel))
        }
        val shopName = model.shop?.trim()
        if (settings.tagMode == TAG_MEMORY && !shopName.isNullOrBlank()) {
            val mappings = dao.tagMaps(shopName)
            if (mappings.isNotEmpty()) {
                val available = tagIdsForBook(book.id)
                val mapped = mappings.firstOrNull { it.tagIds.any(available::contains) }
                tags.addAll(mapped?.tagIds.orEmpty().filter(available::contains))
            }
        }
        return tags.distinct()
    }

    private suspend fun tagIdsForBook(bookId: Long) = db.tagDao().all()
        .filter { bookIdMatches(it.bookId, bookId) }.mapTo(mutableSetOf()) { it.id }

    /** 原版 a4.e.p：同商户角色映射，否则账本默认角色。 */
    suspend fun resolveMembers(book: AccountBookEntity, shopText: String?): List<Long> {
        val members = db.memberDao().all().filter { bookIdMatches(it.bookId, book.id) }
        if (settings.memberMode == MEMBER_MEMORY && !shopText.isNullOrBlank()) {
            val memberIds = members.mapTo(mutableSetOf()) { it.id }
            val mapped = dao.memberMaps(shopText.trim()).firstOrNull { it.memberIds.any(memberIds::contains) }
            if (mapped != null) return mapped.memberIds.filter(memberIds::contains).distinct()
        }
        val default = members.firstOrNull { it.isDefault } ?: members.firstOrNull()
        return listOfNotNull(default?.id)
    }

    private suspend fun ensureChannelTag(bookId: Long, channel: String): Long = db.withTransaction {
        val groups = db.tagGroupDao().all()
        val group = groups.firstOrNull { bookIdMatches(it.bookId, bookId) && it.name == CHANNEL_TAG_GROUP }
            ?: run {
                val id = db.tagGroupDao().insert(TagGroupEntity(bookId = bookId, name = CHANNEL_TAG_GROUP))
                TagGroupEntity(id = id, bookId = bookId, name = CHANNEL_TAG_GROUP)
            }
        val tags = db.tagDao().all()
        val existing = tags.firstOrNull {
            bookIdMatches(it.bookId, bookId) && it.groupId == group.id && it.name == channel
        }
        if (existing != null) return@withTransaction existing.id
        val entity = TagEntity(bookId = bookId, groupId = group.id, name = channel)
        db.tagDao().insert(entity)
    }

    /** 「交易渠道」分组下的标签 id（回写映射表时要排除，原版 a4.c 同样排除）。 */
    suspend fun channelTagIds(bookId: Long): Set<Long> {
        val group = db.tagGroupDao().all()
            .firstOrNull { bookIdMatches(it.bookId, bookId) && it.name == CHANNEL_TAG_GROUP }
            ?: return emptySet()
        return db.tagDao().all()
            .filter { it.groupId == group.id && !it.isDelete }
            .map { it.id }
            .toSet()
    }

    // ---------------- 保存后回写映射（原版 a4.c）----------------

    suspend fun saveMappings(
        model: ParserModel,
        entity: DetailEntity,
        multi: List<MultiAccountEntry> = emptyList()
    ) = db.withTransaction<Unit> {
        val now = System.currentTimeMillis()
        val type = entity.detailType
        val firstBorrow = requiresBorrowAccount(type, entity.itemTypeName, false)
        if (multi.isNotEmpty()) {
            for ((text, id) in comboMappings(model.multiAccount.orEmpty(), multi)) {
                saveAccountMapping(entity.bookId, text, id, firstBorrow)
            }
        } else if (model.multiAccount.isNullOrEmpty()) {
            val text = autoAccountText(model, type, entity.itemTypeName, false)
            saveAccountMapping(entity.bookId, text, entity.accountId, firstBorrow)
        }
        if (type == DetailEntity.TYPE_TRANSFER || type == DetailEntity.TYPE_BORROW) {
            val text = autoAccountText(model, type, entity.itemTypeName, true)
            val secondBorrow = requiresBorrowAccount(type, entity.itemTypeName, true)
            saveAccountMapping(entity.bookId, text, entity.account2Id, secondBorrow)
        }

        val shop = model.shop?.trim()?.takeIf { it.isNotEmpty() } ?: return@withTransaction
        saveTypeMapping(shop, entity, now)
        val remark = entity.remark?.trim()
        if (!remark.isNullOrBlank() && remark != shop && remark != model.entity.remark?.trim()) {
            val old = dao.remarkMap(shop, remark)
            dao.saveRemarkMap(AutoRemarkMapEntity(old?.id ?: 0L, shop, remark, now))
            trimRemarkMaps(shop)
        }

        val bookMap = dao.bookMap(shop)
        if (bookMap?.bookId != entity.bookId) {
            dao.saveBookMap(AutoBookMapEntity(bookMap?.id ?: 0L, shop, entity.bookId, now))
        }
        if (settings.tagMode == TAG_MEMORY) saveTagMapping(shop, entity, now)
        if (type == DetailEntity.TYPE_SPEEDING || type == DetailEntity.TYPE_INCOME) {
            if (settings.shopMode == SHOP_MEMORY) saveShopMapping(shop, entity, now)
            if (settings.memberMode == MEMBER_MEMORY) saveMemberMapping(shop, entity, now)
        }
    }

    private suspend fun saveAccountMapping(bookId: Long, text: String?, accountId: Long, borrow: Boolean) {
        if (text.isNullOrBlank() || accountId <= 0L) return
        val key = text.trim()
        val accounts = db.accountDao().all().filter { isAccountUsable(it, bookId, borrow) }
        val account = accounts.find { it.id == accountId } ?: return
        val matcher = AutoAccountMatcher(key)
        if (!matcher.compatible(account)) return
        val memory = accountMemory(bookId, key, accounts)
        if (matcher.match(accounts, memory.selected?.accountId, memory.legacyId)?.id == accountId) return
        val row = AutoAccountMapEntity(memory.selected?.id ?: 0L, key, accountId, System.currentTimeMillis())
        val id = dao.saveAccountMap(row)
        db.appConfigDao().put(AppConfigEntity(accountScopeKey(id), accountScope(bookId, row)))
    }

    private suspend fun saveTypeMapping(shop: String, entity: DetailEntity, now: Long) {
        val book = db.accountBookDao().find(entity.bookId) ?: return
        val type = entity.detailType
        val old = dao.typeMap(shop, book.id, type)
        val defaultId = when (type) {
            DetailEntity.TYPE_SPEEDING -> book.defSpeeding
            DetailEntity.TYPE_INCOME -> book.defIncome
            else -> 0L
        }
        if (entity.itemTypeId == 0L || entity.itemTypeId == defaultId) {
            if (old != null) dao.deleteTypeMap(old.id)
            return
        }
        // 只记录对推断结果的修正，避免把自动匹配当作用户偏好。
        if (resolveType(book, type, shop, entity.time).second?.id == entity.itemTypeId) return
        val row = AutoTypeMapEntity(old?.id ?: 0L, shop, entity.itemTypeId, now)
        val id = dao.saveTypeMap(row)
        if (entity.itemTypeName in MEAL_NAMES) {
            db.appConfigDao().put(AppConfigEntity(mealKey(id), mealChoice(row)))
        }
    }

    private suspend fun saveTagMapping(shop: String, entity: DetailEntity, now: Long) {
        val mappings = dao.tagMaps(shop)
        if (mappings.isEmpty() && entity.tagIds.isEmpty()) return
        val available = tagIdsForBook(entity.bookId)
        val old = mappings.firstOrNull { it.tagIds.any(available::contains) }
        val channels = channelTagIds(entity.bookId)
        val ids = entity.tagIds.filter { it in available && it !in channels }.distinct()
        if (ids.isEmpty()) {
            if (old != null) dao.deleteTagMap(old.id)
        } else if (old?.tagIds != ids) {
            dao.saveTagMap(AutoTagMapEntity(old?.id ?: 0L, shop, ids, now))
        }
    }

    private suspend fun saveShopMapping(shop: String, entity: DetailEntity, now: Long) {
        val old = dao.shopMap(shop, entity.bookId)
        if (entity.shopId == 0L) {
            if (old != null) dao.deleteShopMap(old.id)
        } else if (old?.shopId != entity.shopId) {
            val target = db.shopDao().find(entity.shopId) ?: return
            if (!target.isDelete && bookIdMatches(target.bookId, entity.bookId)) {
                dao.saveShopMap(AutoShopMapEntity(old?.id ?: 0L, shop, entity.shopId, now))
            }
        }
    }

    private suspend fun saveMemberMapping(shop: String, entity: DetailEntity, now: Long) {
        val members = db.memberDao().all().filter { bookIdMatches(it.bookId, entity.bookId) }.associateBy { it.id }
        val ids = entity.memberIds.filter(members::containsKey).distinct()
        val old = dao.memberMaps(shop).firstOrNull { it.memberIds.any(members::containsKey) }
        if (ids.isEmpty() || ids.size == 1 && members[ids.first()]?.isDefault == true) {
            if (old != null) dao.deleteMemberMap(old.id)
        } else if (old?.memberIds != ids) {
            dao.saveMemberMap(AutoMemberMapEntity(old?.id ?: 0L, shop, ids, now))
        }
    }

    private suspend fun trimRemarkMaps(shop: String) {
        val all = dao.allRemarkMaps(shop)
        if (all.size > REMARK_MAP_LIMIT) {
            all.drop(REMARK_MAP_LIMIT).forEach { dao.deleteRemarkMap(it.id) }
        }
    }

    companion object {
        const val CHANNEL_TAG_GROUP = "交易渠道"
        const val REMARK_MAP_LIMIT = 5

        const val REMARK_KEEP = 0
        const val REMARK_EMPTY = 1
        const val REMARK_MEMORY = 2

        const val MEMBER_MEMORY = 0
        const val SHOP_MEMORY = 0
        const val TAG_MEMORY = 0

        private val MEAL_NAMES = setOf("早餐", "午餐", "晚餐", "夜宵")
        private val BORROW_TYPES = setOf("借入", "借出", "还款", "收款")

        private val SEMANTIC_TYPES = listOf(
            listOf("超市", "便利店", "商超", "日用品", "百货商店", "杂货店") to "生活用品",
            listOf("生鲜", "菜市场", "菜场", "买菜", "蔬菜") to "买菜原料",
            listOf("餐厅", "饭店", "面馆", "快餐", "餐饮") to "午餐",
            listOf("药房", "药店", "药品") to "医疗药品",
            listOf("铁路", "12306", "火车票") to "火车",
            listOf("ETC", "高速公路", "过路费") to "过路过桥",
            listOf("中石油", "中石化", "加油") to "加油",
            listOf("地铁") to "地铁",
            listOf("公交") to "公交",
            listOf("停车") to "停车费",
            listOf("滴滴", "打车", "出租车") to "打车",
            listOf("美团外卖", "饿了么", "外卖") to "午餐",
            listOf("星巴克", "瑞幸", "咖啡") to "茶酒咖啡",
            listOf("房租", "租金", "公寓") to "住宿房租",
            listOf("电费", "水费", "燃气费", "供电局", "自来水") to "水电燃气",
            listOf("话费", "中国移动", "中国联通", "中国电信") to "话费",
            listOf("工资", "薪资", "代发") to "工资薪水",
            listOf("退款", "退货", "退回款") to "退款返款",
            listOf("信用卡还款", "信用还款", "花呗还款", "白条还款") to "信用还款",
            listOf("红包", "礼金") to "礼金红包",
            listOf("报销") to "报销款",
            listOf("利息", "结息") to "利息"
        )

        internal fun inferSubcategory(shop: String, candidates: List<SubCategoryEntity>): SubCategoryEntity? {
            if (shop.isBlank()) return null
            val matches = candidates.filter { it.name.length >= 2 && shop.contains(it.name) }
            if (matches.isNotEmpty()) {
                val longest = matches.maxOf { it.name.length }
                return matches.singleOrNull { it.name.length == longest }
            }
            return semanticTypeNames(shop).firstNotNullOfOrNull { name ->
                candidates.singleOrNull { it.name == name }
            }
        }

        private fun semanticTypeNames(shop: String): List<String> = SEMANTIC_TYPES
            .filter { (keywords, _) -> keywords.any { shop.contains(it, ignoreCase = true) } }
            .sortedByDescending { (keywords, _) ->
                keywords.filter { shop.contains(it, ignoreCase = true) }.maxOf { it.length }
            }
            .map { it.second }
    }
}
