package com.oentap.ledger.transfer.lch

import androidx.room.withTransaction
import com.oentap.ledger.account.AccountRepository
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.DefaultData
import com.oentap.ledger.data.entity.*
import com.oentap.ledger.extra.ExtraAccountIcons
import com.oentap.ledger.scheme.SchemeModel
import com.oentap.ledger.scheme.SchemeStore
import com.oentap.ledger.transfer.import.BillAccount
import com.oentap.ledger.transfer.import.suggestAccount

internal fun LchRow?.importedAccount(oldId: Long): AccountEntity {
    val name = this?.text("name") ?: "导入账户 $oldId"
    val type = this?.intOrNull("type")
    val account = BillAccount(name, type == AccountEntity.TYPE_BORROW).suggestAccount(type)
    val icon = this?.text("icon")?.takeIf { ExtraAccountIcons.drawableOfKey(it) != 0 }
        ?: this?.let { ExtraAccountIcons.bankKey(it.int("iconRes")) }
    return if (icon == null) account else account.copy(icon = icon)
}

/** 选择用来复用默认现金账户的备份账户：优先同名“现金”，其次任意现金类型账户。 */
internal fun LchPreview.defaultCashSourceId(): Long? {
    val liveBooks = sourceBookIds.toSet()
    val byId = rows["AccountEntity"].orEmpty()
        .filterNot { it.flag("isDelete") }
        .filter { row ->
            val books = row.ids("books")
            books.isEmpty() || books.any { it in liveBooks }
        }
        .associateBy { it.id }
    val referenced = books.values.asSequence().flatten()
        .flatMap { row ->
            sequenceOf(row.long("accountId"), row.long("account2Id"), row.long("refundAccountId"))
        }
        .filter { it > 0 }
        .distinct()
    val candidates = (referenced + byId.keys).distinct().mapNotNull { id ->
        val account = byId[id]?.importedAccount(id) ?: return@mapNotNull null
        if (account.type == AccountEntity.TYPE_CASH) id to account.name else null
    }.toList()
    return candidates.firstOrNull { it.second == "现金" }?.first ?: candidates.firstOrNull()?.first
}

internal data class LchImportResult(
    val bookId: Long,
    val details: Int,
    val photos: Int,
    val missingPhotos: Int
)

/** All source ids are local to the backup. Only newly created Room ids may be referenced. */
internal class LchImporter(
    private val db: AppDatabase,
    private val source: LchPreview,
    private val photos: LchPhotoSink? = null
) {
    private data class PreparedImages(
        val details: Map<Long, String?>,
        val cycles: Map<Long, String?>
    )

    private val imported = "lch:" + source.fingerprint
    private val now = System.currentTimeMillis()
    private val books = mutableMapOf<Long, Long>()
    private val accounts = mutableMapOf<Long, Long>()
    private val accountBooks = mutableMapOf<Long, MutableSet<Long>>()
    private val categories = mutableMapOf<Long, Long>()
    private val subCategories = mutableMapOf<Long, Long>()
    private val tagGroups = mutableMapOf<Long, Long>()
    private val tags = mutableMapOf<Long, Long>()
    private val shopGroups = mutableMapOf<Long, Long>()
    private val shops = mutableMapOf<Long, Long>()
    private val members = mutableMapOf<Long, Long>()
    private val cycles = mutableMapOf<Long, Long>()
    private val locations = mutableMapOf<Long, Long>()
    private val links = mutableMapOf<Long, Long>()
    private val targets = mutableMapOf<Long, TargetBook>()
    private val sourceIndex by lazy { source.rows.mapValues { (_, rows) -> rows.associateBy { it.id } } }
    private var defaultAccountId: Long? = null
    private var defaultAccountSourceId: Long? = null

    private fun lookup(table: String, id: Long) = sourceIndex[table]?.get(id)

    suspend fun ensureNew() {
        if (db.appConfigDao().get(imported) != null) throw ImportProblem("这份备份已经导入过了。")
    }

    suspend fun save(): LchImportResult {
        try {
            ensureNew()
            val images = prepareImages()
            return db.withTransaction {
                ensureNew()
                val currentBooks = db.accountBookDao().all()
                val names = currentBooks.mapTo(mutableListOf()) { it.name }
                var reusableBook = reusableDefaultBook(currentBooks)
                defaultAccountSourceId = source.defaultCashSourceId()
                defaultAccountId = defaultAccountSourceId?.let { unusedDefaultAccount()?.id }

                for (oldBook in source.sourceBookIds) {
                    val old = lookup("AccountBookEntity", oldBook)
                    val original = source.name(oldBook)
                    val reuse = reusableBook
                    if (reuse != null) {
                        reusableBook = null
                        names.remove(reuse.name)
                    }
                    var name = original
                    var number = 1
                    while (name in names) name = "$original · 导入 ${number++}"
                    names.add(name)
                    val detailRows = source.books[oldBook].orEmpty()
                    val bookId = if (reuse == null) {
                        db.accountBookDao().insert(
                            AccountBookEntity(
                                name = name,
                                icon = "home0",
                                theme = old?.int("theme") ?: 0,
                                useCount = 1,
                                order = now + books.size,
                                currency = old?.int("currency") ?: 0,
                                monthStart = (old?.int("monthStart") ?: 1).coerceIn(1, 28),
                                detailCount = detailRows.size.toLong(),
                                dataConfig = old?.text("dataConfig")
                            )
                        )
                    } else {
                        db.accountBookDao().update(
                            reuse.copy(
                                name = name,
                                icon = "home0",
                                theme = old?.int("theme") ?: 0,
                                useCount = 1,
                                order = now + books.size,
                                currency = old?.int("currency") ?: 0,
                                monthStart = (old?.int("monthStart") ?: 1).coerceIn(1, 28),
                                detailCount = detailRows.size.toLong(),
                                isHide = false,
                                disable = false,
                                dataConfig = old?.text("dataConfig")
                            )
                        )
                        reuse.id
                    }
                    books[oldBook] = bookId
                }

                for ((oldBook, newBook) in books) {
                    val old = lookup("AccountBookEntity", oldBook) ?: continue
                    val chartBooks = old.ids("chartBooks").mapNotNull { books[it] }.filter { it > 0 }
                    if (chartBooks.isNotEmpty()) {
                        db.accountBookDao().find(newBook)?.let {
                            db.accountBookDao().update(it.copy(chartBooks = chartBooks))
                        }
                    }
                }

                for ((oldBook, newBook) in books) {
                    targets[oldBook] = TargetBook(newBook).also { it.prepare() }
                }

                importGroups()
                importCategories()
                targets.values.forEach { it.seedCategories() }
                importAccounts()
                importLocationsAndLinks()
                importCycles(images)
                val byAccount = mutableMapOf<Long, MutableList<DetailEntity>>()
                importDetails(images, byAccount)
                importBudgets()
                importTemplates()
                importAutoMaps()
                importTypeMaps()
                importImportTypeMaps()

                for (id in accounts.values) {
                    val entity = requireNotNull(db.accountDao().find(id))
                    entity.books = accountBooks.getValue(id).toList()
                    entity.balance = AccountRepository.balanceOf(id, byAccount[id].orEmpty())
                    db.accountDao().update(entity)
                }
                db.appConfigDao().put(AppConfigEntity(imported, books.values.joinToString(",")))
                LchImportResult(
                    bookId = books.values.firstOrNull() ?: 0L,
                    details = source.count,
                    photos = photos?.imported ?: 0,
                    missingPhotos = photos?.missing ?: 0
                )
            }
        } catch (t: Throwable) {
            photos?.rollback()
            throw t
        }
    }

    private fun prepareImages(): PreparedImages {
        fun map(refs: List<String>): String? {
            if (refs.isEmpty()) return null
            val mapped = if (photos != null) photos.map(refs)
            else refs.filter { LchPhotos.isRemote(it) }
            return LchPhotos.encode(mapped)
        }

        val details = HashMap<Long, String?>()
        for (rows in source.books.values) {
            for (row in rows) {
                val refs = LchPhotos.parse(row.text("img"))
                if (refs.isNotEmpty()) details[row.id] = map(refs)
            }
        }
        val cycleImages = HashMap<Long, String?>()
        for (row in source.rows["CycleEntity"].orEmpty()) {
            val refs = LchPhotos.parse(LchCycleDataConverter.image(row.text("data")))
            if (refs.isNotEmpty()) cycleImages[row.id] = map(refs)
        }
        return PreparedImages(details, cycleImages)
    }

    private suspend fun reusableDefaultBook(books: List<AccountBookEntity>): AccountBookEntity? {
        val default = books.firstOrNull { it.id == 1L } ?: books.firstOrNull { it.name == "日常账本" }
        return default?.takeIf {
            db.detailDao().count(it.id) == 0L && db.cycleDao().list(it.id).isEmpty()
        }
    }

    private suspend fun unusedDefaultAccount(): AccountEntity? {
        for (account in db.accountDao().all()) {
            if (account.name == "现金" && account.type == AccountEntity.TYPE_CASH &&
                account.icon == "Money" && account.books.isEmpty() &&
                account.balance == 0.0 && db.detailDao().countByAccount(account.id) == 0L
            ) return account
        }
        return null
    }

    private suspend fun account(oldId: Long, book: Long): Long {
        if (oldId <= 0) return 0
        val existing = accounts[oldId]
        if (existing != null) {
            accountBooks.getOrPut(existing) { mutableSetOf() }.add(book)
            return existing
        }
        val old = lookup("AccountEntity", oldId)
        val record = old.importedAccount(oldId).copy(
            cardNum = old?.text("cardNum"),
            remark = old?.text("remark"),
            otherInfo = old?.text("otherInfo"),
            currency = old?.int("currency") ?: 0,
            order = old?.long("order")?.takeIf { it != 0L } ?: (now + accounts.size),
            limit = old?.amount("limit") ?: 0.0,
            maxLimit = old?.amount("maxLimit") ?: 0.0,
            billingDate = (old?.int("billingDate") ?: 1).coerceIn(1, 31),
            repayDate = (old?.int("repayDate") ?: 10).coerceIn(1, 31),
            repayDayType = old?.int("repayDayType") ?: AccountEntity.REPAY_DAY_TYPE_FIX,
            repayMark = old?.long("repayMark") ?: 0,
            isHide = old?.flag("isHide") == true,
            hideType = old?.int("hideType") ?: AccountEntity.HIDE_TYPE_NORMAL,
            isInclude = old?.intOrNull("isInclude")?.let { it != 0 } ?: true,
            isRecordNetAssets = old?.intOrNull("isRecordNetAssets")?.let { it != 0 } ?: true,
            isNotRanking = old?.flag("isNotRanking") == true,
            expireDate = old?.long("expireDate") ?: 0,
            expireShowOnly = old?.flag("expireShowOnly") == true,
            notifyType = (old?.int("notifyType") ?: AccountEntity.NOTIFY_NONE).coerceIn(0, 3),
            canDelete = old?.intOrNull("canDelete")?.let { it != 0 } ?: true,
            deleteState = old?.int("deleteState") ?: AccountEntity.DELETE_STATE_NORMAL,
            shareId = old?.long("shareId") ?: 0,
            recentUseData = old?.long("recentUseData") ?: 0,
            bookId = book
        )
        val id = if (oldId == defaultAccountSourceId && defaultAccountId != null) {
            val existingDefault = requireNotNull(db.accountDao().find(defaultAccountId!!))
            db.accountDao().update(
                record.copy(
                    id = existingDefault.id,
                    books = existingDefault.books,
                    balance = existingDefault.balance,
                    isInclude = existingDefault.isInclude,
                    isRecordNetAssets = existingDefault.isRecordNetAssets,
                    canDelete = existingDefault.canDelete
                )
            )
            existingDefault.id
        } else {
            db.accountDao().insert(record)
        }
        accounts[oldId] = id
        accountBooks.getOrPut(id) { mutableSetOf() }.add(book)
        return id
    }

    private suspend fun importGroups() {
        for ((oldBook, target) in targets) {
            for (row in rowsOf("TagGroupEntity", oldBook)) {
                if (row.flag("isDelete")) continue
                val name = row.text("name") ?: continue
                tagGroups[row.id] = target.ensureTagGroup(name, row.long("order"))
            }
            for (row in rowsOf("ShopGroupEntity", oldBook)) {
                if (row.flag("isDelete")) continue
                val name = row.text("name") ?: continue
                shopGroups[row.id] = target.ensureShopGroup(name, row.long("order"))
            }
            for (row in rowsOf("TagEntity", oldBook)) {
                if (row.flag("isDelete")) continue
                val name = row.text("name") ?: continue
                tags[row.id] = target.ensureTag(
                    name = name,
                    color = row.int("color"),
                    order = row.long("order"),
                    groupId = tagGroups[row.long("groupId")] ?: 0L,
                    isMark = row.flag("isMark"),
                    markOrder = row.long("markOrder")
                )
            }
            for (row in rowsOf("ShopEntity", oldBook)) {
                if (row.flag("isDelete")) continue
                val name = row.text("name") ?: continue
                shops[row.id] = target.ensureShop(
                    name = name,
                    icon = row.text("icon"),
                    order = row.long("order"),
                    groupId = shopGroups[row.long("groupId")] ?: 0L
                )
            }
            for (row in rowsOf("MemberEntity", oldBook)) {
                if (row.flag("isDelete")) continue
                val name = row.text("name") ?: continue
                members[row.id] = target.ensureMember(
                    name = name,
                    icon = row.text("icon"),
                    order = row.long("order"),
                    isDefault = row.flag("isDefault")
                )
            }
        }
    }

    private suspend fun importCategories() {
        for ((oldBook, target) in targets) {
            for (row in rowsOf("TypeEntity", oldBook)) {
                if (row.flag("isDelete")) continue
                val name = row.text("name") ?: continue
                categories[row.id] = target.ensureCategory(
                    type = row.int("detailType"),
                    name = name,
                    icon = row.text("icon"),
                    tint = row.int("tint"),
                    order = row.long("order")
                )
            }
            for (row in rowsOf("ItemTypeEntity", oldBook)) {
                if (row.flag("isDelete")) continue
                val name = row.text("name") ?: continue
                val parent = categories[row.long("typeId")] ?: continue
                subCategories[row.id] = target.ensureSubCategory(
                    type = row.int("detailType"),
                    parent = parent,
                    name = name,
                    icon = row.text("icon"),
                    tint = row.int("tint"),
                    order = row.long("order"),
                    commonlyOrder = row.long("commonlyOrder"),
                    useCount = row.long("useCount")
                )
            }
        }
    }

    private suspend fun importAccounts() {
        for (row in source.rows["AccountEntity"].orEmpty()) {
            if (row.flag("isDelete")) continue
            val sourceBooks = (row.ids("books") + row.book).filter { it > 0 }.distinct()
            val targetBooks = if (sourceBooks.isEmpty()) {
                books.values.toList()
            } else {
                sourceBooks.mapNotNull { books[it] }
            }
            for (targetBook in targetBooks.distinct()) {
                account(row.id, targetBook)
            }
        }
    }

    private suspend fun importLocationsAndLinks() {
        for (row in source.rows["LocationEntity"].orEmpty()) {
            val id = db.locationDao().insert(
                LocationEntity(
                    address = row.text("address"),
                    addressDetail = row.text("addressDetail"),
                    latitude = row.amount("latitude"),
                    longitude = row.amount("longitude")
                )
            )
            locations[row.id] = id
        }
        for (row in source.rows["DetailLinkEntity"].orEmpty()) {
            val id = db.detailLinkDao().insert(DetailLinkEntity(name = row.text("name")))
            links[row.id] = id
        }
    }

    private suspend fun importCycles(images: PreparedImages) {
        for (row in source.rows["CycleEntity"].orEmpty()) {
            val targetBook = books[row.book] ?: continue
            val dataSource = row.text("data")
            for (oldAccount in (listOf(row.long("accountId")) + LchCycleDataConverter.accountIds(dataSource))) {
                account(oldAccount, targetBook)
            }
            val data = LchCycleDataConverter.convert(
                source = dataSource,
                bookId = targetBook,
                mapId = { kind, oldId -> mapCycleId(kind, oldId) },
                mapImage = { images.cycles[row.id] ?: it },
                fallbackTime = now
            ) ?: continue
            val id = db.cycleDao().insert(
                CycleEntity(
                    bookId = targetBook,
                    accountId = accounts[row.long("accountId")] ?: 0,
                    cycleType = row.int("cycleType"),
                    type = row.int("type"),
                    num = row.int("num").takeIf { it > 0 } ?: 1,
                    startTime = row.long("startTime"),
                    endTime = row.long("endTime"),
                    endMode = row.int("endMode"),
                    executeCount = row.int("executeCount"),
                    addCount = row.int("addCount"),
                    nextCreateTime = row.long("nextCreateTime"),
                    isPause = row.flag("isPause"),
                    error = row.flag("error"),
                    errorMsg = row.text("errorMsg"),
                    order = row.long("order"),
                    data = data,
                    customList = row.text("customList"),
                    handleFee = row.amount("handleFee"),
                    handleFeeType = row.int("handleFeeType"),
                    recentType = row.int("recentType"),
                    handleFeeInLimit = row.flag("handleFeeInLimit"),
                    notIncludeSum = row.flag("notIncludeSum")
                )
            )
            cycles[row.id] = id
        }
    }

    private fun mapCycleId(kind: String, oldId: Long): Long {
        if (oldId <= 0) return 0
        return when (kind) {
            "type" -> categories[oldId] ?: 0
            "itemType" -> subCategories[oldId] ?: 0
            "account" -> accounts[oldId] ?: 0
            "shop" -> shops[oldId] ?: 0
            "member" -> members[oldId] ?: 0
            "tag" -> tags[oldId] ?: 0
            else -> 0
        }
    }

    private suspend fun tagFor(oldId: Long, book: Long): Long {
        if (oldId <= 0) return 0
        tags[oldId]?.let { return it }
        val row = lookup("TagEntity", oldId) ?: return 0
        val name = row.text("name") ?: return 0
        val target = targets.values.firstOrNull { it.book == book } ?: return 0
        return target.ensureTag(
            name, row.int("color"), row.long("order"),
            tagGroups[row.long("groupId")] ?: 0, row.flag("isMark"), row.long("markOrder")
        ).also { tags[oldId] = it }
    }

    private suspend fun shopFor(oldId: Long, book: Long): Long {
        if (oldId <= 0) return 0
        shops[oldId]?.let { return it }
        val row = lookup("ShopEntity", oldId) ?: return 0
        val name = row.text("name") ?: return 0
        val target = targets.values.firstOrNull { it.book == book } ?: return 0
        return target.ensureShop(
            name, row.text("icon"), row.long("order"),
            shopGroups[row.long("groupId")] ?: 0
        ).also { shops[oldId] = it }
    }

    private suspend fun memberFor(oldId: Long, book: Long): Long {
        if (oldId <= 0) return 0
        members[oldId]?.let { return it }
        val row = lookup("MemberEntity", oldId) ?: return 0
        val name = row.text("name") ?: return 0
        val target = targets.values.firstOrNull { it.book == book } ?: return 0
        return target.ensureMember(
            name, row.text("icon"), row.long("order"), row.flag("isDefault")
        ).also { members[oldId] = it }
    }

    private suspend fun importDetails(images: PreparedImages, byAccount: MutableMap<Long, MutableList<DetailEntity>>) {
        for ((oldBook, rows) in source.books) {
            val target = targets[oldBook] ?: continue
            val ids = mutableListOf<Long>()
            for (row in rows) {
                val detail = target.convert(row, images.details[row.id])
                if (detail.accountId != 0L) {
                    byAccount.getOrPut(detail.accountId) { mutableListOf() }.add(detail)
                }
                if (detail.account2Id != 0L && detail.account2Id != detail.accountId) {
                    byAccount.getOrPut(detail.account2Id) { mutableListOf() }.add(detail)
                }
                ids.add(db.detailDao().insert(detail))
            }
            if (ids.isNotEmpty()) {
                val title = db.accountBookDao().find(target.book)?.name ?: source.name(oldBook)
                db.importBatchDao().put(
                    ImportBatchEntity(
                        id = "$imported:$oldBook",
                        title = "$title · .lch",
                        time = now,
                        sourceName = com.oentap.ledger.transfer.import.ImportSource.LCH.name,
                        count = ids.size,
                        bookId = target.book,
                        detailIds = ids.joinToString(",")
                    )
                )
            }
        }
    }

    private suspend fun importBudgets() {
        for ((oldBook, target) in targets) {
            val rows = rowsOf("BudgetItemEntity", oldBook)
            if (rows.isEmpty()) continue
            val existing = db.budgetDao().list(target.book)
            val targetDefault = existing.firstOrNull { it.isDefault }
            val sourceDefault = rows.firstOrNull { it.flag("isDefault") }
            if (targetDefault != null) {
                if (sourceDefault != null) {
                    db.budgetDao().update(convertBudget(sourceDefault, target.book).copy(id = targetDefault.id))
                } else {
                    db.budgetDao().delete(targetDefault.id)
                }
            }
            for (row in rows) {
                if (sourceDefault != null && row.id == sourceDefault.id) continue
                db.budgetDao().insert(convertBudget(row, target.book))
            }
        }
    }

    private suspend fun convertBudget(row: LchRow, book: Long): BudgetItemEntity = BudgetItemEntity(
        bookId = book,
        name = row.text("name").orEmpty(),
        icon = row.text("icon"),
        amount = row.amount("amount"),
        type = row.int("type"),
        startDate = row.long("startDate"),
        endDate = row.long("endDate"),
        isRepeat = row.flag("isRepeat"),
        isCarryOver = row.flag("isCarryOver"),
        carryOverAmount = row.amount("carryOverAmount"),
        transferAmount = row.amount("transferAmount"),
        transferValidTime = row.long("transferValidTime"),
        nextCarryOverTime = row.long("nextCarryOverTime"),
        order = row.long("order"),
        detailType = row.int("detailType"),
        isDefault = row.flag("isDefault"),
        isHide = row.flag("isHide"),
        showHome = row.flag("showHome"),
        accounts = row.ids("accounts").mapNotNull { accounts[it] },
        itemTypes = row.ids("itemTypes").mapNotNull { subCategories[it] },
        tags = row.ids("tags").mapNotNull { tagFor(it, book) },
        shops = row.ids("shops").mapNotNull { shopFor(it, book) },
        members = row.ids("members").mapNotNull { memberFor(it, book) }
    )

    private suspend fun importTemplates() {
        val models = mutableListOf<SchemeModel>()
        for (row in source.rows["TemplateEntity"].orEmpty()) {
            val targetBook = books[row.book] ?: continue
            val oldItemType = row.long("itemTypeId")
            val sourceItem = lookup("ItemTypeEntity", oldItemType)
            val sourceType = sourceItem?.let { lookup("TypeEntity", it.long("typeId")) }
            val targetItem = subCategories[oldItemType] ?: 0L
            val targetType = categories[sourceItem?.long("typeId") ?: 0L]
                ?: targetItem.takeIf { it > 0 }?.let { db.subCategoryDao().find(it)?.categoryId }
                ?: 0L
            val targetCategory = targetType.takeIf { it > 0 }?.let { db.categoryDao().find(it) }
            val targetSubCategory = targetItem.takeIf { it > 0 }?.let { db.subCategoryDao().find(it) }
            val targetAccount = account(row.long("accountId"), targetBook)
            val targetAccount2 = account(row.long("account2Id"), targetBook)
            val targetShop = shopFor(row.long("shopId"), targetBook)
            val targetTags = row.ids("tags").mapNotNull { tagFor(it, targetBook) }
            val targetMembers = row.ids("members").mapNotNull { memberFor(it, targetBook) }
            val tagName = targetTags.mapNotNull { db.tagDao().find(it)?.name }.joinToString(",")
            val memberName = targetMembers.mapNotNull { db.memberDao().find(it)?.name }.joinToString(",")
            val shopName = targetShop.takeIf { it > 0 }?.let { db.shopDao().find(it)?.name }
                ?: lookup("ShopEntity", row.long("shopId"))?.text("name").orEmpty()
            val currencyAmount = row.amount("currencyAmount")
            models.add(
                SchemeModel(
                    name = row.text("name") ?: sourceItem?.text("name") ?: "导入模板",
                    detailType = row.int("detailType"),
                    typeId = targetType,
                    itemTypeId = targetItem,
                    typeName = sourceType?.text("name") ?: targetCategory?.name.orEmpty(),
                    itemTypeName = sourceItem?.text("name") ?: targetSubCategory?.name.orEmpty(),
                    icon = sourceItem?.text("icon") ?: targetSubCategory?.icon,
                    accountId = targetAccount,
                    account2Id = targetAccount2,
                    currency = row.int("currency"),
                    amount = currencyAmount,
                    currencyAmount = currencyAmount,
                    preferentialAmount = row.amount("preferentialAmount"),
                    handlingFee = row.amount("handingFeeAmount"),
                    outIncludeHandlingFee = row.intOrNull("outIncludeHandlingFee")?.let { it != 0 } ?: true,
                    interest = row.amount("interest"),
                    remark = row.text("remark").orEmpty(),
                    shopId = targetShop,
                    shopName = shopName,
                    tagIds = targetTags,
                    tagName = tagName,
                    memberIds = targetMembers,
                    memberName = memberName,
                    isAuto = row.flag("isAuto"),
                    isNotInclude = row.flag("isNotInclude"),
                    budgetExclude = row.flag("isReimbursement"),
                    bx = row.int("bx") != 0,
                    isPre = row.flag("isPre"),
                    order = row.long("order"),
                    bookId = targetBook
                )
            )
        }
        SchemeStore.importModels(db, models)
    }

    private suspend fun importAutoMaps() {
        val auto = db.autoDao()
        for (row in source.rows["AutoTypeMapEntity"].orEmpty()) {
            val text = row.text("text") ?: continue
            val itemTypeId = subCategories[row.long("itemTypeId")] ?: continue
            auto.putTypeMap(AutoTypeMapEntity(text = text, itemTypeId = itemTypeId))
        }
        for (row in source.rows["AutoAccountMapEntity"].orEmpty()) {
            val text = row.text("text") ?: continue
            val accountId = accounts[row.long("accountId")] ?: continue
            auto.putAccountMap(AutoAccountMapEntity(text = text, accountId = accountId))
        }
        for (row in source.rows["AutoBookMapEntity"].orEmpty()) {
            val text = row.text("text") ?: continue
            val bookId = books[row.long("bookId")] ?: continue
            auto.putBookMap(AutoBookMapEntity(text = text, bookId = bookId))
        }
        for (row in source.rows["AutoMemberMapEntity"].orEmpty()) {
            val text = row.text("text") ?: continue
            val memberIds = row.ids("memberIds").mapNotNull { old ->
                val targetBook = lookup("MemberEntity", old)?.let { books[it.book] }
                    ?: books.values.firstOrNull() ?: 0L
                memberFor(old, targetBook)
            }
            if (memberIds.isNotEmpty()) auto.putMemberMap(AutoMemberMapEntity(text = text, memberIds = memberIds))
        }
        for (row in source.rows["AutoRemarkMapEntity"].orEmpty()) {
            val text = row.text("text") ?: continue
            val remark = row.text("remark") ?: continue
            auto.putRemarkMapForRestore(
                AutoRemarkMapEntity(text = text, remark = remark, useTime = row.long("useTime"))
            )
        }
        for (row in source.rows["AutoShopMapEntity"].orEmpty()) {
            val text = row.text("text") ?: continue
            val oldShop = row.long("shopId")
            val targetBook = lookup("ShopEntity", oldShop)?.let { books[it.book] }
                ?: books.values.firstOrNull() ?: 0L
            val shopId = shopFor(oldShop, targetBook).takeIf { it > 0 } ?: continue
            auto.putShopMap(AutoShopMapEntity(text = text, shopId = shopId))
        }
        for (row in source.rows["AutoTagMapEntity"].orEmpty()) {
            val text = row.text("text") ?: continue
            val tagIds = row.ids("tagIds").mapNotNull { old ->
                val targetBook = lookup("TagEntity", old)?.let { books[it.book] }
                    ?: books.values.firstOrNull() ?: 0L
                tagFor(old, targetBook)
            }
            if (tagIds.isNotEmpty()) auto.putTagMap(AutoTagMapEntity(text = text, tagIds = tagIds))
        }
    }

    private suspend fun importTypeMaps() {
        val existing = db.typeMapDao().all().associateBy { it.itemTypeId }.toMutableMap()
        for (row in source.rows["ItemTypeAccountMapEntity"].orEmpty()) {
            val targetItem = subCategories[row.id] ?: continue
            val targetAccount = accounts[row.long("accountId")] ?: continue
            val old = existing[targetItem] ?: TypeMapEntity(itemTypeId = targetItem)
            val typeId = old.typeId.takeIf { it > 0 }
                ?: db.subCategoryDao().find(targetItem)?.categoryId ?: 0
            existing[targetItem] = old.copy(typeId = typeId, accountId = targetAccount)
        }
        for (row in source.rows["ItemTypeMemberMapEntity"].orEmpty()) {
            val targetItem = subCategories[row.id] ?: continue
            val memberIds = row.ids("memberIds").mapNotNull { members[it] }
            if (memberIds.isEmpty()) continue
            val old = existing[targetItem] ?: TypeMapEntity(itemTypeId = targetItem)
            val typeId = old.typeId.takeIf { it > 0 }
                ?: db.subCategoryDao().find(targetItem)?.categoryId ?: 0
            existing[targetItem] = old.copy(
                typeId = typeId,
                memberIds = (old.memberIds.orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() } + memberIds)
                    .distinct().joinToString(",")
            )
        }
        existing.values.forEach { db.typeMapDao().put(it) }
    }

    private suspend fun importImportTypeMaps() {
        for (row in source.rows["ImportTypeMapEntity"].orEmpty()) {
            val targetBook = books[row.book] ?: continue
            val targetItem = subCategories[row.long("itemTypeId")] ?: continue
            val sub = db.subCategoryDao().find(targetItem) ?: continue
            val category = db.categoryDao().find(sub.categoryId)
            db.importTypeMapDao().put(
                ImportTypeMapEntity(
                    text = row.text("text").orEmpty(),
                    bookId = targetBook,
                    detailType = row.int("detailType"),
                    itemTypeId = sub.id,
                    typeId = sub.categoryId,
                    typeName = category?.name,
                    itemTypeName = sub.name,
                    updateTime = now
                )
            )
        }
    }

    private fun rowsOf(table: String, book: Long, includeGlobal: Boolean = false): List<LchRow> =
        source.rows[table].orEmpty().filter { it.book == book || (includeGlobal && it.book == 0L) }

    private inner class TargetBook(val book: Long) {
        private val categoryByName = mutableMapOf<Pair<Int, String>, Long>()
        private val subCategoryByName = mutableMapOf<Pair<Long, String>, Long>()
        private val tagGroupByName = mutableMapOf<String, Long>()
        private val shopGroupByName = mutableMapOf<String, Long>()
        private val tagByName = mutableMapOf<String, Long>()
        private val shopByName = mutableMapOf<String, Long>()
        private val memberByName = mutableMapOf<String, Long>()

        suspend fun prepare() {
            db.categoryDao().all().filter { it.bookId == book }.forEach {
                categoryByName.putIfAbsent(it.detailType to it.name, it.id)
            }
            db.subCategoryDao().all().filter { it.bookId == book }.forEach {
                subCategoryByName.putIfAbsent(it.categoryId to it.name, it.id)
            }
            db.tagGroupDao().all().filter { it.bookId == book }.forEach {
                tagGroupByName.putIfAbsent(it.name, it.id)
            }
            db.shopGroupDao().all().filter { it.bookId == book }.forEach {
                shopGroupByName.putIfAbsent(it.name, it.id)
            }
            db.tagDao().all().filter { it.bookId == book }.forEach {
                tagByName.putIfAbsent(it.name, it.id)
            }
            db.shopDao().all().filter { it.bookId == book }.forEach {
                shopByName.putIfAbsent(it.name, it.id)
            }
            db.memberDao().all().filter { it.bookId == book }.forEach {
                memberByName.putIfAbsent(it.name, it.id)
            }
        }

        suspend fun ensureTagGroup(name: String, order: Long): Long =
            tagGroupByName.getOrPut(name) {
                db.tagGroupDao().insert(TagGroupEntity(bookId = book, name = name, order = order))
            }

        suspend fun ensureShopGroup(name: String, order: Long): Long =
            shopGroupByName.getOrPut(name) {
                db.shopGroupDao().insert(ShopGroupEntity(bookId = book, name = name, order = order))
            }

        suspend fun ensureTag(
            name: String,
            color: Int,
            order: Long,
            groupId: Long,
            isMark: Boolean,
            markOrder: Long
        ): Long = tagByName.getOrPut(name) {
            db.tagDao().insert(
                TagEntity(
                    bookId = book,
                    groupId = groupId,
                    name = name,
                    color = color,
                    order = order,
                    isMark = isMark,
                    markOrder = markOrder
                )
            )
        }

        suspend fun ensureShop(name: String, icon: String?, order: Long, groupId: Long): Long =
            shopByName.getOrPut(name) {
                db.shopDao().insert(
                    ShopEntity(bookId = book, groupId = groupId, name = name, icon = icon, order = order)
                )
            }

        suspend fun ensureMember(name: String, icon: String?, order: Long, isDefault: Boolean): Long {
            val existing = memberByName[name]
            if (existing != null) {
                if (isDefault) setDefaultMember(existing)
                return existing
            }
            val id = db.memberDao().insert(
                MemberEntity(bookId = book, name = name, icon = icon, order = order, isDefault = isDefault)
            )
            memberByName[name] = id
            if (isDefault) setDefaultMember(id)
            return id
        }

        private suspend fun setDefaultMember(id: Long) {
            for (other in db.memberDao().all().filter { it.bookId == book && it.id != id && it.isDefault }) {
                db.memberDao().update(other.copy(isDefault = false))
            }
        }

        suspend fun ensureCategory(
            type: Int,
            name: String,
            icon: String?,
            tint: Int = 0,
            order: Long = 0
        ): Long = categoryByName.getOrPut(type to name) {
            db.categoryDao().insert(
                CategoryEntity(
                    bookId = book,
                    detailType = type,
                    name = name,
                    icon = icon ?: DefaultData.categoryDefs(listOf(name)).firstOrNull()?.icon,
                    tint = tint,
                    order = order
                )
            )
        }

        suspend fun ensureSubCategory(
            type: Int,
            parent: Long,
            name: String,
            icon: String?,
            tint: Int = 0,
            order: Long = 0,
            commonlyOrder: Long = 0,
            useCount: Long = 0
        ): Long = subCategoryByName.getOrPut(parent to name) {
            db.subCategoryDao().insert(
                SubCategoryEntity(
                    bookId = book,
                    categoryId = parent,
                    detailType = type,
                    name = name,
                    icon = icon ?: name,
                    tint = tint,
                    order = order,
                    commonlyOrder = commonlyOrder,
                    useCount = useCount
                )
            )
        }

        suspend fun seedCategories() {
            val defaults = DefaultData.defsOf(0) + DefaultData.defsOf(1) +
                DefaultData.categoryDefs(listOf("转账", "借贷", "系统"))
            for (def in defaults) {
                val parent = ensureCategory(def.detailType, def.name, def.icon)
                for ((name, _) in def.subs) {
                    ensureSubCategory(def.detailType, parent, name, name)
                }
            }
        }

        suspend fun convert(row: LchRow, img: String?): DetailEntity {
            val type = row.int("detailType")
            val oldType = row.long("typeId")
            val oldItem = row.long("itemTypeId")
            val parent = lookup("TypeEntity", oldType)
            val typeName = row.text("typeName") ?: parent?.text("name")
                ?: listOf("其他支出", "收入", "转账", "借贷", "系统")[type.coerceIn(0, 4)]
            val child = lookup("ItemTypeEntity", oldItem)
            val subName = row.text("itemTypeName") ?: child?.text("name") ?: typeName
            val parentId = categories[oldType] ?: ensureCategory(
                type, typeName, parent?.text("icon"),
                parent?.int("tint") ?: 0, parent?.long("order") ?: 0
            )
            val subId = subCategories[oldItem] ?: ensureSubCategory(
                type, parentId, subName, child?.text("icon"), child?.int("tint") ?: 0,
                child?.long("order") ?: 0, child?.long("commonlyOrder") ?: 0, child?.long("useCount") ?: 0
            )

            val oldShop = row.long("shopId")
            val shopName = row.text("shopName") ?: lookup("ShopEntity", oldShop)?.text("name")
            val shopId = if (shopName == null) 0L else shopFor(oldShop, book)
            val tagIds = row.ids("tagIds").mapNotNull { tagFor(it, book) }
            val memberIds = row.ids("memberIds").mapNotNull { memberFor(it, book) }
            val amount = row.amount("amount")
            return DetailEntity(
                bookId = book,
                time = row.long("time"),
                detailType = type,
                amount = amount,
                typeId = parentId,
                typeName = typeName,
                itemTypeId = subId,
                itemTypeName = subName,
                accountId = account(row.long("accountId"), book),
                account2Id = account(row.long("account2Id"), book),
                accountAmount = row.amount("accountAmount").takeUnless { it == 0.0 } ?: amount,
                accountAmount2 = row.amount("accountAmount2").takeUnless { it == 0.0 } ?: amount,
                currency = row.int("currency"),
                currencyAmount = row.amount("currencyAmount"),
                currencyRate = row.amount("currencyRate").toFloat(),
                baseCurrency = row.int("baseCurrency"),
                baseCurrencyAmount = row.amount("baseCurrencyAmount"),
                balanceAmount = row.amount("balanceAmount"),
                remark = row.text("remark"),
                img = img,
                tagName = tagIds.takeIf { it.isNotEmpty() }
                    ?.mapNotNull { db.tagDao().find(it)?.name }?.joinToString(",")
                    ?: row.text("tagName"),
                tagIds = tagIds,
                memberIds = memberIds,
                memberAmount = row.text("memberAmount"),
                shopName = shopName,
                shopId = shopId,
                linkId = links[row.long("linkId")] ?: 0,
                locationId = locations[row.long("locationId")] ?: 0,
                from = row.intOrNull("from")?.takeIf { it in 0..8 } ?: DetailEntity.FROM_IMPORT,
                isReimbursement = row.flag("isReimbursement"),
                bx = row.int("bx"),
                bxAmount = row.amount("bxAmount"),
                bxCurrencyAmount = row.amount("bxCurrencyAmount"),
                refundAmount = row.amount("refundAmount"),
                refundCurrencyAmount = row.amount("refundCurrencyAmount"),
                refundAccountId = account(row.long("refundAccountId"), book),
                preferentialAmount = row.amount("preferentialAmount"),
                installment = row.int("installment"),
                cycleId = cycles[row.long("cycleId")] ?: 0,
                borrowDate = row.long("borrowDate"),
                isPre = row.flag("isPre"),
                isNotInclude = row.flag("isNotInclude"),
                lastUpdateTime = row.long("lastUpdateTime").takeIf { it > 0 } ?: now
            )
        }
    }
}
