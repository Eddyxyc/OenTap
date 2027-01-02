package com.oentap.ledger.transfer.lch

import android.content.Context
import androidx.room.withTransaction
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.oentap.ledger.account.AccountCredit
import com.oentap.ledger.account.AccountRepository
import com.oentap.ledger.account.AccountTypes
import com.oentap.ledger.auto.data.AutoSettings
import com.oentap.ledger.auto.parser.AutoDraftModel
import com.oentap.ledger.core.Settings
import com.oentap.ledger.data.AppDatabase
import com.oentap.ledger.data.DefaultData
import com.oentap.ledger.data.entity.*
import com.oentap.ledger.extra.CommonRemark
import com.oentap.ledger.extra.ExtraKeys
import com.oentap.ledger.extra.ExtraAccountIcons
import com.oentap.ledger.extra.ExtraPrefs
import com.oentap.ledger.extra.SavedFilter
import com.oentap.ledger.setting.SettingExtras
import com.oentap.ledger.sms.SmsStore
import com.oentap.ledger.sms.SmsRecord
import com.oentap.ledger.scheme.SchemeModel
import com.oentap.ledger.scheme.SchemeStore
import com.oentap.ledger.transfer.import.BillAccount
import com.oentap.ledger.transfer.import.suggestAccount
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

internal fun LchRow?.importedAccount(oldId: Long): AccountEntity {
    val name = this?.text("name") ?: "导入账户 $oldId"
    val type = this?.intOrNull("type")
    val account = BillAccount(name, type == AccountEntity.TYPE_BORROW).suggestAccount(type)
    val sourceIcon = this?.text("icon")
    val supportedIcon = sourceIcon?.takeIf {
        ExtraAccountIcons.drawableOfKey(it) != 0 ||
            it.startsWith("ic_") || it.startsWith("ot_") || it.startsWith("bank_") || it.startsWith("home") ||
            it.endsWith(".jpg", true) || it.endsWith(".png", true)
    }
    val icon = supportedIcon
        ?: this?.let { ExtraAccountIcons.bankKey(it.int("iconRes")) }
    return if (icon == null) account else account.copy(icon = icon)
}

/** 选择用来复用默认现金账户的备份账户：优先同名“现金”，其次任意现金类型账户。 */
internal fun LchPreview.defaultCashSourceId(): Long? {
    val liveBooks = rows["AccountBookEntity"].orEmpty()
        .filterNot { it.flag("isDelete") }
        .mapTo(mutableSetOf()) { it.id }
        .ifEmpty { sourceBookIds.toMutableSet() }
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
    private val photos: LchPhotoSink? = null,
    /** Optional context is used only for settings backed by SharedPreferences. */
    private val context: Context? = null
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
    private val currencies = mutableMapOf<Long, Long>()
    private val budgetGroups = mutableMapOf<Long, Long>()
    private val cycles = mutableMapOf<Long, Long>()
    private val locations = mutableMapOf<Long, Long>()
    private val links = mutableMapOf<Long, Long>()
    private val smsIds = mutableMapOf<Long, Long>()
    /** Source ImportBill ids are kept so imported rows can be managed as a batch. */
    private val importDetailIds = mutableMapOf<Long, MutableList<Long>>()
    private val importDetailBooks = mutableMapOf<Long, Long>()
    private val targets = mutableMapOf<Long, TargetBook>()
    private val sourceIndex by lazy { source.rows.mapValues { (_, rows) -> rows.associateBy { it.id } } }
    private var defaultAccountId: Long? = null
    private var defaultAccountSourceId: Long? = null
    /** 源 ConfigEntity.defaultBookId 映射后的账本；导入结束用它作当前账本。 */
    private var preferredTargetBookId: Long = 0L
    /** 源明细 id -> 导入后 Room 明细 id（退款明细的 cycleId 指向原明细）。 */
    private val detailIds = mutableMapOf<Long, Long>()
    /** (newDetailId, from, oldCycleId)：cycleId 在源里可能是周期 id / 明细 id / ImportBill id。 */
    private val pendingCycleLinks = mutableListOf<Triple<Long, Int, Long>>()
    private val sourceAppConfigKeys = mutableSetOf<String>()
    /** 源自定义账户组 id -> 目标自定义类型 id。 */
    private val accountGroupIds = mutableMapOf<Long, Int>()
    /** 源 books 为空的账户应保持「全部账本通用」（目标 books 为空列表）。 */
    private val globalAccountIds = mutableSetOf<Long>()
    /** 源里以本地图片文件保存的账户/分类自定义图标（映射为一点记可读路径）。 */
    private var accountIconOverrides: Map<Long, String> = emptyMap()
    private var categoryIconOverrides: Map<Long, String> = emptyMap()
    private var subCategoryIconOverrides: Map<Long, String> = emptyMap()
    /** 源账本 id -> 复制到一点记 photo 目录后的自定义封面文件名（或网络地址）。 */
    private var bookIconOverrides: Map<Long, String> = emptyMap()

    private fun lookup(table: String, id: Long) = sourceIndex[table]?.get(id)

    suspend fun ensureNew() {
        if (isAlreadyImported()) throw ImportProblem("这份备份已经导入过了。")
    }

    /** 同一份备份是否已导入过（用于预览页提示可再次导入）。 */
    suspend fun isAlreadyImported(): Boolean = db.appConfigDao().get(imported) != null

    suspend fun save(allowDuplicate: Boolean = false): LchImportResult {
        try {
            if (!allowDuplicate) ensureNew()
            val images = prepareImages()
            return db.withTransaction {
                if (!allowDuplicate) ensureNew()
                val currentBooks = db.accountBookDao().all()
                val names = currentBooks.mapTo(mutableListOf()) { it.name }
                var reusableBook = reusableDefaultBook(currentBooks)
                defaultAccountSourceId = source.defaultCashSourceId()
                defaultAccountId = defaultAccountSourceId?.let { unusedDefaultAccount()?.id }
                importCurrencies()

                for (oldBook in source.sourceBookIds) {
                    val old = lookup("AccountBookEntity", oldBook)
                    val original = source.name(oldBook)
                    // A source book marked deleted must stay deleted. Reusing the empty
                    // active default book for it would hide the live imported book.
                    val reuse = if (old?.flag("isDelete") == true) null else reusableBook
                    if (reuse != null) {
                        reusableBook = null
                        names.remove(reuse.name)
                    }
                    var name = original
                    var number = 1
                    while (name in names) name = "$original · 导入 ${number++}"
                    names.add(name)
                    val detailRows = source.books[oldBook].orEmpty()
                    val sourceIcon = bookIconOverrides[oldBook] ?: old?.text("icon") ?: "home0"
                    val sourceUseCount = old?.long("useCount") ?: 1L
                    val sourceOrder = old?.long("order") ?: (now + books.size)
                    val sourceIsDelete = old?.flag("isDelete") == true
                    val sourceIsHide = old?.flag("isHide") == true
                    val bookId = if (reuse == null) {
                        db.accountBookDao().insert(
                            AccountBookEntity(
                                name = name,
                                icon = sourceIcon,
                                theme = old?.int("theme") ?: 0,
                                useCount = sourceUseCount,
                                order = sourceOrder,
                                currency = currencyId(old?.int("currency") ?: 0),
                                monthStart = (old?.int("monthStart") ?: 1).coerceIn(1, 28),
                                detailCount = detailRows.size.toLong(),
                                isDelete = sourceIsDelete,
                                isHide = sourceIsHide,
                                dataConfig = old?.text("dataConfig")
                            )
                        )
                    } else {
                        db.accountBookDao().update(
                            reuse.copy(
                                name = name,
                                icon = sourceIcon,
                                theme = old?.int("theme") ?: 0,
                                useCount = sourceUseCount,
                                order = sourceOrder,
                                currency = currencyId(old?.int("currency") ?: 0),
                                monthStart = (old?.int("monthStart") ?: 1).coerceIn(1, 28),
                                detailCount = detailRows.size.toLong(),
                                isDelete = sourceIsDelete,
                                isHide = sourceIsHide,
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
                        db.accountBookDao().findAny(newBook)?.let {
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
                importBookDefaults()
                importAccountGroups()
                importAccounts()
                importAppConfigRows()
                importConfig()
                importChartSummaries()
                importLocationsAndLinks()
                importCycles(images)
                val byAccount = mutableMapOf<Long, MutableList<DetailEntity>>()
                importDetails(images, byAccount)
                resolveCycleLinks()
                importBudgetGroups()
                importBudgets()
                importLegacyBudgets()
                importImportBills()
                importTemplates()
                importAutoMaps()
                importTypeMaps()
                importItemTypeShopMaps()
                importImportTypeMaps()
                importCommonData()
                restoreAccountBookRelations()

                for ((oldAccountId, id) in accounts) {
                    val entity = requireNotNull(db.accountDao().find(id))
                    val oldAccount = lookup("AccountEntity", oldAccountId)
                    entity.books = if (oldAccountId in globalAccountIds) emptyList()
                    else accountBooks[id].orEmpty().toList()
                    val detailBalance = AccountRepository.balanceOf(id, byAccount[id].orEmpty())
                    val installment = if (AccountTypes.isCredit(entity.type)) {
                        AccountCredit.installmentRemaining(entity, db.cycleDao().listByAccount(id))
                    } else 0.0
                    val balance = AccountCredit.balanceWithInstallments(entity, detailBalance, installment)
                    entity.installment = installment
                    entity.balance = balance
                    entity.balanceCurrency = balance
                    val oldShare = oldAccount?.long("shareId") ?: 0L
                    entity.shareId = if (oldShare > 0L) accounts[oldShare] ?: 0L else 0L
                    db.accountDao().update(entity)
                }
                db.appConfigDao().put(AppConfigEntity(imported, books.values.joinToString(",")))
                LchImportResult(
                    bookId = preferredTargetBookId.takeIf { it > 0L } ?: activeTargetBookId(),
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

        val details = source.detailPhotos.mapValues { map(it.value) }
        val cycleImages = source.cyclePhotos.mapValues { map(it.value) }
        fun mapIcon(raw: String?, account: Boolean): String? {
            if (raw == null || !LchPhotos.isLocalImage(raw)) return null
            val entry = raw.trim().removePrefix("file:")
            val mapped = if (photos != null) photos.map(listOf(entry)).firstOrNull() else null
            return when {
                !account -> if (mapped == null) entry
                    else if (LchPhotos.isRemote(mapped)) mapped else photos!!.absolute(mapped)
                mapped == null -> com.oentap.ledger.core.util.AccountIconBinder.FILE_PREFIX + entry
                LchPhotos.isRemote(mapped) -> mapped
                else -> com.oentap.ledger.core.util.AccountIconBinder.FILE_PREFIX + photos!!.absolute(mapped)
            }
        }
        val accountIcons = HashMap<Long, String>()
        for (row in source.rows["AccountEntity"].orEmpty()) {
            mapIcon(row.text("icon"), account = true)?.let { accountIcons[row.id] = it }
        }
        accountIconOverrides = accountIcons
        val typeIcons = HashMap<Long, String>()
        for (row in source.rows["TypeEntity"].orEmpty()) {
            mapIcon(row.text("icon"), account = false)?.let { typeIcons[row.id] = it }
        }
        categoryIconOverrides = typeIcons
        val subIcons = HashMap<Long, String>()
        for (row in source.rows["ItemTypeEntity"].orEmpty()) {
            mapIcon(row.text("icon"), account = false)?.let { subIcons[row.id] = it }
        }
        subCategoryIconOverrides = subIcons
        // 账本自定义封面与小星一致保存在 images/ 中，icon 字段只存文件名。
        // 复制后账本图标改为 photo 目录中的映射文件名，界面即可按自定义图片封面加载。
        val bookIcons = HashMap<Long, String>()
        for (row in source.rows["AccountBookEntity"].orEmpty()) {
            val raw = row.text("icon") ?: continue
            if (!LchPhotos.isLocalImage(raw)) continue
            val mapped = if (photos != null) photos.map(listOf(raw)).firstOrNull() else null
            bookIcons[row.id] = LchPhotos.mappedBookIcon(raw, mapped)
        }
        bookIconOverrides = bookIcons
        return PreparedImages(details, cycleImages)
    }

    private suspend fun reusableDefaultBook(books: List<AccountBookEntity>): AccountBookEntity? {
        val default = books.firstOrNull { it.id == 1L } ?: books.firstOrNull { it.name == "日常账本" }
        return default?.takeIf {
            db.detailDao().count(it.id) == 0L && db.cycleDao().list(it.id).isEmpty()
        }
    }

    private suspend fun unusedDefaultAccount(): AccountEntity? {
        val candidates = db.accountDao().all().filter { account ->
            account.type == AccountEntity.TYPE_CASH && account.books.isEmpty() &&
                account.balance == 0.0 && db.detailDao().countByAccount(account.id) == 0L
        }
        // 兼容用户把初始「现金」改过名字：默认账户仍可按 id=1 或初始位置（order=0 + Money 图标）识别复用；
        // 只有没有明细/余额/账本归属的空账户才会被复用，已有数据的现金账户不会被覆盖。
        return candidates.firstOrNull { it.name == "现金" }
            ?: candidates.firstOrNull { it.id == 1L }
            ?: candidates.firstOrNull { it.order == 0L && it.icon == "Money" }
    }

    /**
     * Restore the source currency table before accounts and details are converted.
     * Built-in currencies are matched by code/name so a user's custom currency id
     * collision cannot silently change an existing account.
     */
    private suspend fun importCurrencies() {
        currencies[0L] = 0L
        val rows = source.rows["CurrencyEntity"].orEmpty()
        if (rows.isEmpty()) return
        val dao = db.currencyDao()
        val existing = dao.all().toMutableList()
        val byCode = existing.filter { it.code.isNotBlank() }.associateBy { it.code.uppercase() }.toMutableMap()
        val byName = existing.filter { it.name.isNotBlank() }.associateBy { it.name }.toMutableMap()
        val usedIds = existing.mapTo(mutableSetOf()) { it.id }
        var nextId = maxOf(100L, (usedIds.maxOrNull() ?: 0L) + 1L)
        for (row in rows) {
            val oldId = row.long("id")
            if (oldId == 0L) {
                currencies[oldId] = 0L
                continue
            }
            val code = row.text("code").orEmpty()
            val name = row.text("name").orEmpty()
            val match = byCode[code.uppercase()] ?: byName[name]
            val targetId = if (match != null) {
                match.id
            } else if (oldId !in usedIds) {
                oldId
            } else {
                while (nextId in usedIds) nextId++
                nextId++
                nextId - 1L
            }
            val entity = LchSupplementConverters.currency(row).copy(
                id = targetId,
                order = row.long("order").takeIf { it != 0L } ?: oldId
            )
            val inserted = dao.insert(entity)
            val actualId = if (targetId > 0L) targetId else inserted
            usedIds.add(actualId)
            currencies[oldId] = actualId
            val saved = entity.copy(id = actualId)
            if (saved.code.isNotBlank()) byCode[saved.code.uppercase()] = saved
            if (saved.name.isNotBlank()) byName[saved.name] = saved
        }
    }

    private val hasCurrencyRows by lazy { source.rows["CurrencyEntity"].orEmpty().isNotEmpty() }

    private fun currencyId(oldId: Int): Int =
        currencies[oldId.toLong()]?.toInt() ?: if (hasCurrencyRows) 0 else oldId

    /** Pick an active imported book for post-import navigation and defaults. */
    private fun activeTargetBookId(preferredSourceId: Long = 0L): Long {
        val preferred = books[preferredSourceId]
        if (preferred != null && lookup("AccountBookEntity", preferredSourceId)?.flag("isDelete") != true) {
            return preferred
        }
        return books.entries.firstOrNull {
            lookup("AccountBookEntity", it.key)?.flag("isDelete") != true
        }?.value ?: books.values.firstOrNull() ?: 0L
    }

    /** Restore the original key/value settings before applying mapped defaults below. */
    private suspend fun importAppConfigRows() {
        for (row in source.rows["AppConfigEntity"].orEmpty()) {
            val key = row.text("key") ?: continue
            if (key == imported) continue
            val raw = row.text("value") ?: ""
            sourceAppConfigKeys.add(key)
            val value = when (key) {
                "auto_book", "auto_notify_book", "default_book_id" -> remapStoredId(raw, books)
                "refund_account_income", "refund_account_speeding", "default_account_id",
                "auto_default_account" -> remapStoredId(raw, accounts)
                "home_quick_entry" -> LchSupplementConverters.quickEntries(raw) ?: raw
                else -> raw
            }
            db.appConfigDao().put(AppConfigEntity(key = key, value = value))
            applyImportedAppConfig(key, value)
        }
    }

    private fun applyImportedAppConfig(key: String, value: String) {
        val ctx = context ?: return
        val bool = value.equals("true", true) || value == "1"
        val int = value.toIntOrNull()
        val long = value.toLongOrNull()
        val auto = AutoSettings.get(ctx)
        val settings = Settings.get(ctx)
        val extra = ExtraPrefs(ctx)
        when (key) {
            "default_book_id" -> long?.let { settings.currentBookId = it }
            "default_account_id" -> long?.let { auto.defaultAccountId = it }
            "auto_book" -> long?.let { auto.bookMode = it }
            "auto_notify_book" -> long?.let { auto.notifyBookId = it }
            "auto_default_account" -> long?.let { auto.defaultAccountId = it }
            "auto_repeat" -> auto.showRepeat = bool
            "auto_notify_text" -> int?.let { auto.notifyData1 = it }
            "auto_notify_text2" -> int?.let { auto.notifyData2 = it }
            "auto_notify_style" -> int?.let { auto.notifyStyle = it }
            "auto_notify_action" -> int?.let { auto.notifyAction = it }
            "auto_hide_create" -> auto.notifyHideCreate = bool
            "auto_hide_logo" -> auto.notifyHideLogo = bool
            "auto_hide_template" -> auto.notifyHideTemplate = bool
            "auto_notify_only_show_title" -> auto.notifyOnlyTitle = bool
            "auto_channel_tag" -> auto.channelTag = bool
            "auto_remark_mode" -> int?.let { auto.remarkMode = it }
            "auto_tag_mode" -> int?.let { auto.tagMode = it }
            "auto_shop_mode" -> int?.let { auto.shopMode = it }
            "auto_member_mode" -> int?.let { auto.memberMode = it }
            "auto_show_common_type", "auto_common_type" -> auto.commonType = bool
            "auto_show_balance_tip" -> auto.balanceTip = bool
            "auto_create_account" -> auto.autoCreateAccount = bool
            "auto_setting", "auto_check_on_launch" -> auto.checkOnLaunch = bool
            "auto_direct_save" -> auto.directSave = bool
            "auto_confirm_panel" -> auto.confirmPanel = bool
            "remark_link" -> extra.remarkLink = bool
            "remark_link_empty" -> extra.remarkLinkEmpty = bool
            "remark_common" -> extra.remarkCommon = bool
            // ---- 原版 AppConfig 全局显示/记账设置（一点记存于 Settings SharedPreferences）----
            "bottom_bar_style" -> int?.let { settings.bottomBarStyle = it }
            "remove_recent" -> settings.removeRecent = bool
            "theme_amount" -> settings.amountColorRed = bool
            "haptic" -> settings.keyboardHaptic = bool
            "keyboard_show_calculate" -> settings.showCalculator = bool
            "keyboard_desc" -> settings.keyboardDesc = bool
            "keyboard_large" -> settings.keyboardLarge = bool
            "date_format" -> settings.shortDateFormat = bool
            "create_default_tab" -> int?.let { settings.defaultTab = it }
            "image_quality_low" -> settings.imageQuality = if (bool) 0 else 1
            "image_auto_delete" -> settings.imageAutoDelete = bool
            "copy_save_time" -> settings.copySaveTime = bool
            "tag_multi" -> settings.tagMulti = bool
            "voice_remark" -> settings.voiceRemark = bool
            "fab_position" -> int?.let { settings.fabPosition = it }
            "long_click_action" -> int?.let { settings.longClickAction = it }
            "click_detail_to_link" -> settings.linkPriority = bool
            "hide_book" -> settings.hideBook = bool
            "hide_system_type" -> settings.hideSystemType = bool
            "hide_time" -> settings.showTime = !bool
            "hide_member" -> settings.showMember = !bool
            "hide_tag" -> settings.showTag = !bool
            "hide_shop" -> settings.showShop = !bool
            "hide_preferential" -> settings.showPreferential = !bool
            "hide_currency" -> settings.showCurrency = !bool
            "income_type" -> settings.showIncomeBig = bool
            "hide_budget" -> settings.showBudget = !bool
            "hide_budget_more" -> settings.homeBudgetHideMore = bool
            "hide_quick_entry" -> settings.homeShowQuickEntry = !bool
            "home_show_quick_entry" -> settings.homeShowQuickEntry = bool
            "home_detail_count" -> int?.let { settings.homeDetailCount = it.coerceIn(0, 6) }
            "home_refresh" -> int?.let { settings.homeRefresh = it }
            "click_cover_to_book" -> settings.clickCoverToBook = bool
            "calendar_show_lunar" -> settings.calendarLunar = bool
            "calendar_heat_map" -> int?.let { settings.calendarHeatMap = it }
            "chart_summary" -> settings.chartSummary = bool
            // chartTagEmpty / chartShopEmpty 的 setter 会同步 hide_tag_none / hide_shop_none flag。
            "hide_shop_none" -> settings.chartShopEmpty = !bool
            "hide_tag_none" -> settings.chartTagEmpty = !bool
            "hide_home_bottom_tab" -> settings.showBottomBar = !bool
            "icon_round" -> {
                settings.roundAccountIcon = bool
                settings.roundCategoryIcon = bool
            }
            "icon_round_account" -> settings.roundAccountIcon = bool
            "icon_round_type" -> settings.roundCategoryIcon = bool
            "change_account_by_type" -> settings.changeAccountByType = bool
            "change_member_by_type" -> settings.changeMemberByType = bool
            "item_show_account" -> settings.itemShowAccount = bool
            "item_show_rec" -> settings.itemShowRec = bool
            "item_show_remark" -> settings.itemShowRemark = bool
            "item_show_image" -> settings.itemShowImage = bool
            "item_show_tag" -> settings.itemShowTag = bool
            "item_show_shop" -> settings.itemShowShop = bool
            "item_show_member" -> settings.itemShowMember = bool
            "item_show_type" -> settings.itemShowType = bool
            "item_remark_single" -> settings.itemRemarkSingle = bool
            "item_show_micrometer" -> settings.itemShowMicrometer = bool
            "notify_create" -> settings.notifyCreate = bool
            "notify_create_time" -> int?.let { settings.notifyCreateTime = it.coerceIn(0, 23) }
            "notify_credit" -> settings.notifyCredit = bool
            "notify_credit_time" -> int?.let { settings.notifyCreditTime = it.coerceIn(0, 23) }
            "notify_borrow" -> settings.notifyBorrow = bool
            "notify_borrow_time" -> int?.let { settings.notifyBorrowTime = it.coerceIn(0, 23) }
            "type_count" -> int?.let { settings.typeCount = it }
            "backup_max_count" -> int?.let {
                com.oentap.ledger.transfer.TransferPrefs.get(ctx).backupMaxCount = it.coerceAtLeast(1)
            }
            "export_img_mode" -> int?.let {
                com.oentap.ledger.transfer.TransferPrefs.get(ctx).exportImageMode = it.coerceIn(0, 2)
            }
        }
    }

    private fun remapStoredId(raw: String, mapping: Map<Long, Long>): String {
        val old = raw.trim().toLongOrNull() ?: return raw
        if (old <= 0L) return raw
        // 源 id 已被硬删除时不能保留旧数字，否则会静默指向目标中另一个新记录。
        return mapping[old]?.toString() ?: "0"
    }

    /** Restore per-book chart notes, replacing an existing note with the same key/book. */
    private suspend fun importChartSummaries() {
        for (row in source.rows["ChartSummaryEntity"].orEmpty()) {
            val key = row.text("key") ?: continue
            val targetBook = books[row.long("bookId")] ?: activeTargetBookId(row.long("bookId"))
            if (targetBook <= 0L) continue
            val existing = db.chartSummaryDao().findByKey(key, targetBook)
            db.chartSummaryDao().put(
                ChartSummaryEntity(
                    id = existing?.id ?: 0L,
                    key = key,
                    value = row.text("value"),
                    time = row.long("time").takeIf { it > 0L } ?: now,
                    bookId = targetBook
                )
            )
        }
    }

    /** Import global display settings and map the source default book/account. */
    private suspend fun importConfig() {
        val row = source.rows["ConfigEntity"].orEmpty().firstOrNull() ?: return
        val current = db.configDao().get() ?: ConfigEntity(id = 1L)
        val converted = LchSupplementConverters.config(row)
        val config = current.copy(
            id = 1L,
            monthStart = converted.monthStart,
            accountSort = converted.accountSort,
            homeOrder = converted.homeOrder,
            chartOrder = converted.chartOrder,
            detailAction = converted.detailAction,
            hideBudget = converted.hideBudget,
            hideBudgetItem = converted.hideBudgetItem,
            hideQuickEntry = converted.hideQuickEntry,
            showPraise = converted.showPraise,
            bxNotInclude = converted.bxNotInclude,
            bxNotShow = converted.bxNotShow,
            voiceMapData = converted.voiceMapData,
            smsFilter = converted.smsFilter,
            headUrl = converted.headUrl,
            firstStart = converted.firstStart.takeIf { it > 0L } ?: current.firstStart,
            useDayCache = converted.useDayCache,
            homeRefresh = converted.homeRefresh
        )
        db.configDao().save(config)
        // 原版 ConfigEntity.accountStyle：0=列表 / 1=双栏；一点记账户选择器读取 app_config 的 account_style。
        db.appConfigDao().put(
            AppConfigEntity("account_style", if (row.int("accountStyle") != 0) "1" else "0")
        )

        val sourceBook = row.long("defaultBookId")
        val sourceAccount = row.long("defaultAccountId")
        val targetBook = activeTargetBookId(sourceBook)
        preferredTargetBookId = targetBook
        val targetAccount = accounts[sourceAccount] ?: 0L
        if (targetBook > 0L) {
            db.appConfigDao().put(AppConfigEntity("default_book_id", targetBook.toString()))
        }
        if (targetAccount > 0L) {
            db.appConfigDao().put(AppConfigEntity("default_account_id", targetAccount.toString()))
        }
        context?.let { ctx ->
            val settings = Settings.get(ctx)
            val extra = ExtraPrefs(ctx)
            if (targetBook > 0L) settings.currentBookId = targetBook
            settings.monthStartDay = config.monthStart
            row.intOrNull("weekStart")?.let { settings.weekStartDay = it.coerceIn(0, 6) + 1 }
            if (config.firstStart > 0L) settings.firstStart = config.firstStart
            if (targetAccount > 0L) AutoSettings.get(ctx).defaultAccountId = targetAccount
            // 原版把首页/图表顺序保存为 {"list":[{type,order}]}；一点记实际读取的是逗号串。
            LchSupplementConverters.homeOrder(converted.homeOrder)?.let { settings.homeOrder = it }
            LchSupplementConverters.chartCards(converted.chartOrder)?.let { cards ->
                extra.setChartCardOrder(cards.split(",").mapNotNull { it.trim().toIntOrNull() })
            }
            converted.homeRefresh?.let { settings.homeRefresh = it }
            if ("hide_budget" !in sourceAppConfigKeys) settings.showBudget = !converted.hideBudget
            if ("home_show_quick_entry" !in sourceAppConfigKeys && "hide_quick_entry" !in sourceAppConfigKeys) {
                settings.homeShowQuickEntry = !converted.hideQuickEntry
            }
            settings.homeBudgetItem = !converted.hideBudgetItem
            // 原版 ConfigEntity.notAutoBackupManage=true 表示关闭自动清理旧备份。
            com.oentap.ledger.transfer.TransferPrefs.get(ctx).autoManageBackups =
                !row.flag("notAutoBackupManage")
            // 小组件配置：4.0.x 存在 ConfigEntity.voiceMapData；旧版默认账本的 dataConfig 也带这些字段。
            val sourceDefaultBook = lookup("AccountBookEntity", sourceBook)
            val widgetRaw = converted.voiceMapData ?: sourceDefaultBook?.text("dataConfig")
            LchSupplementConverters.widgetData(widgetRaw)?.let { widget ->
                com.oentap.ledger.appwidget.WidgetPrefs.save(
                    ctx,
                    com.oentap.ledger.appwidget.WidgetConfig(
                        a1 = widget.a1,
                        a2 = widget.a2,
                        a3 = widget.a3,
                        style = widget.style,
                        action = widget.action,
                        color = widget.color,
                        alpha = widget.alpha,
                        match = widget.match,
                        book = if (widget.book > 0L) books[widget.book] ?: 0L else 0L
                    )
                )
            }
        }
    }

    /** Account groups are represented by the existing app_config projection. */
    private suspend fun importAccountGroups() {
        val rows = source.rows["AccountGroupEntity"].orEmpty()
        if (rows.isEmpty()) return
        // 合并已有自定义类型：按名称复用，否则分配不与现有 id 冲突的新 id。
        val merged = ArrayList<JSONObject>()
        val usedIds = mutableSetOf<Long>()
        runCatching {
            val existing = JSONArray(db.appConfigDao().get(ExtraKeys.CUSTOM_TYPES).orEmpty())
            for (i in 0 until existing.length()) {
                val obj = existing.optJSONObject(i) ?: continue
                val id = obj.optLong("id", 0L)
                val name = obj.optString("name", "")
                if (id < 100L || name.isBlank()) continue
                if (usedIds.add(id)) merged.add(JSONObject(obj.toString()))
            }
        }
        var nextId = maxOf(100L, (usedIds.maxOrNull() ?: 99L) + 1L)
        val order = rows.sortedWith(compareBy<LchRow> { it.long("order") }.thenBy { it.id })
        order.forEach { row ->
            if (row.id >= 100L && !row.text("name").isNullOrBlank()) {
                val name = row.text("name").orEmpty()
                val existing = merged.firstOrNull { it.optString("name") == name }
                val targetId = if (existing != null) {
                    existing.optLong("id")
                } else {
                    while (nextId in usedIds) nextId++
                    val id = nextId++
                    usedIds.add(id)
                    merged.add(
                        JSONObject()
                            .put("id", id)
                            .put("name", name)
                            .put("remark", row.text("remark").orEmpty())
                            .put("order", row.long("order").takeIf { it != 0L } ?: id)
                    )
                    id
                }
                accountGroupIds[row.id] = targetId.toInt()
            }
        }
        if (merged.isNotEmpty()) {
            val array = JSONArray()
            merged.forEach { array.put(it) }
            db.appConfigDao().put(AppConfigEntity(ExtraKeys.CUSTOM_TYPES, array.toString()))
        }
        if (order.isNotEmpty()) {
            val expand = order.joinToString(",") { row ->
                (accountGroupIds[row.id] ?: row.id.toInt()).toString() + ":" +
                    if (row.flag("close")) "0" else "1"
            }
            val groupOrder = order.joinToString(",") { row ->
                (accountGroupIds[row.id] ?: row.id.toInt()).toString()
            }
            db.appConfigDao().put(AppConfigEntity(ExtraKeys.GROUP_ORDER, groupOrder))
            db.appConfigDao().put(AppConfigEntity(ExtraKeys.GROUP_EXPAND, expand))
        }
    }

    private suspend fun account(oldId: Long, book: Long): Long {
        if (oldId <= 0) return 0
        val attachToBook = accountBelongsToBook(oldId, book)
        val existing = accounts[oldId]
        if (existing != null) {
            if (attachToBook && oldId !in globalAccountIds) {
                accountBooks.getOrPut(existing) { mutableSetOf() }.add(book)
            }
            return existing
        }
        val old = lookup("AccountEntity", oldId)
        val baseImported = old.importedAccount(oldId)
        val imported = accountIconOverrides[oldId]?.let { baseImported.copy(icon = it) } ?: baseImported
        val sourceType = old?.intOrNull("type")
        val mappedType = when {
            sourceType == null -> imported.type
            sourceType in 0..7 -> imported.type
            sourceType >= 100 -> accountGroupIds[sourceType.toLong()] ?: sourceType
            else -> imported.type
        }
        val record = imported.copy(
            type = mappedType,
            cardNum = old?.text("cardNum"),
            remark = old?.text("remark"),
            otherInfo = old?.text("otherInfo"),
            currency = currencyId(old?.int("currency") ?: 0),
            order = old?.long("order")?.takeIf { it != 0L } ?: (now + accounts.size),
            limit = if (old?.has("limit") == true) old.amount("limit") else 10000.0,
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
            notifyType = (old?.intOrNull("notifyType") ?: AccountEntity.NOTIFY_CURRENT_AND_3).coerceIn(0, 3),
            canDelete = old?.intOrNull("canDelete")?.let { it != 0 } ?: true,
            isDelete = old?.flag("isDelete") == true,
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
        if (attachToBook && oldId !in globalAccountIds) {
            accountBooks.getOrPut(id) { mutableSetOf() }.add(book)
        }
        return id
    }

    /** A detail in a deleted source book may still reference a shared account.
     * Preserve the source account-book relation instead of attaching that
     * deleted book merely because the detail was imported. */
    private fun accountBelongsToBook(oldId: Long, targetBook: Long): Boolean {
        val sourceBook = books.entries.firstOrNull { it.value == targetBook }?.key ?: return true
        val source = lookup("AccountEntity", oldId) ?: return true
        val sourceBooks = (source.ids("books") + source.book).filter { it > 0L }.distinct()
        return sourceBooks.isEmpty() || sourceBook in sourceBooks
    }

    private suspend fun importGroups() {
        for ((oldBook, target) in targets) {
            for (row in rowsOf("TagGroupEntity", oldBook)) {
                val name = row.text("name") ?: continue
                tagGroups[row.id] = target.ensureTagGroup(
                    name = name,
                    order = row.long("order").takeIf { it != 0L } ?: row.id,
                    isDelete = row.flag("isDelete")
                )
            }
            for (row in rowsOf("ShopGroupEntity", oldBook)) {
                val name = row.text("name") ?: continue
                shopGroups[row.id] = target.ensureShopGroup(
                    name = name,
                    order = row.long("order").takeIf { it != 0L } ?: row.id,
                    isDelete = row.flag("isDelete")
                )
            }
            for (row in rowsOf("TagEntity", oldBook)) {
                val name = row.text("name") ?: continue
                tags[row.id] = target.ensureTag(
                    name = name,
                    color = row.int("color"),
                    order = row.long("order").takeIf { it != 0L } ?: row.id,
                    groupId = tagGroups[row.long("groupId")] ?: 0L,
                    isMark = row.flag("isMark"),
                    markOrder = row.long("markOrder"),
                    isDelete = row.flag("isDelete")
                )
            }
            for (row in rowsOf("ShopEntity", oldBook)) {
                val name = row.text("name") ?: continue
                shops[row.id] = target.ensureShop(
                    name = name,
                    icon = row.text("icon"),
                    order = row.long("order").takeIf { it != 0L } ?: row.id,
                    groupId = shopGroups[row.long("groupId")] ?: 0L,
                    isDelete = row.flag("isDelete")
                )
            }
            for (row in rowsOf("MemberEntity", oldBook)) {
                val name = row.text("name") ?: continue
                members[row.id] = target.ensureMember(
                    name = name,
                    icon = row.text("icon"),
                    order = row.long("order").takeIf { it != 0L } ?: row.id,
                    isDefault = row.flag("isDefault"),
                    isDelete = row.flag("isDelete")
                )
            }
        }
    }

    private suspend fun importCategories() {
        for ((oldBook, target) in targets) {
            for (row in rowsOf("TypeEntity", oldBook)) {
                val name = row.text("name") ?: continue
                categories[row.id] = target.ensureCategory(
                    type = row.int("detailType"),
                    name = name,
                    icon = categoryIconOverrides[row.id] ?: row.text("icon"),
                    tint = row.int("tint"),
                    order = row.long("order").takeIf { it != 0L } ?: row.id,
                    isDelete = row.flag("isDelete")
                )
            }
            for (row in rowsOf("ItemTypeEntity", oldBook)) {
                val name = row.text("name") ?: continue
                val parent = categories[row.long("typeId")] ?: continue
                subCategories[row.id] = target.ensureSubCategory(
                    type = row.int("detailType"),
                    parent = parent,
                    name = name,
                    icon = subCategoryIconOverrides[row.id] ?: row.text("icon"),
                    tint = row.int("tint"),
                    order = row.long("order").takeIf { it != 0L } ?: row.id,
                    commonlyOrder = row.long("commonlyOrder"),
                    useCount = row.long("useCount"),
                    isDelete = row.flag("isDelete")
                )
            }
        }
    }

    /** Restore each book's default expense/income sub-category after category ids are mapped. */
    private suspend fun importBookDefaults() {
        for ((oldBook, newBook) in books) {
            val old = lookup("AccountBookEntity", oldBook) ?: continue
            val speeding = subCategories[old.long("defSpeedingId").takeIf { it > 0L }
                ?: old.long("defSpeeding")] ?: 0L
            val income = subCategories[old.long("defIncomeId").takeIf { it > 0L }
                ?: old.long("defIncome")] ?: 0L
            val current = db.accountBookDao().findAny(newBook) ?: continue
            db.accountBookDao().update(current.copy(defSpeeding = speeding, defIncome = income))
        }
    }

    private suspend fun importAccounts() {
        for (row in source.rows["AccountEntity"].orEmpty()) {
            val sourceBooks = (row.ids("books") + row.book).filter { it > 0 }.distinct()
            if (sourceBooks.isEmpty()) {
                // 源账户属于全部账本（含 3.6 旧备份没有 books 字段）：目标保持 books 为空。
                globalAccountIds.add(row.id)
                val fallbackBook = activeTargetBookId()
                if (fallbackBook > 0L) account(row.id, fallbackBook)
                continue
            }
            for (targetBook in sourceBooks.mapNotNull { books[it] }.distinct()) {
                account(row.id, targetBook)
            }
        }
    }

    /**
     * Detail rows can reference an account after its book was deleted. Rebuilding
     * the relation from the source account row prevents those recycle-bin rows
     * from re-attaching a shared account to a deleted book.
     */
    private fun restoreAccountBookRelations() {
        for (row in source.rows["AccountEntity"].orEmpty()) {
            val targetAccount = accounts[row.id] ?: continue
            val sourceBooks = (row.ids("books") + row.book).filter { it > 0 }.distinct()
            if (sourceBooks.isEmpty()) {
                globalAccountIds.add(row.id)
                accountBooks.remove(targetAccount)
                continue
            }
            val targetBooks = sourceBooks.mapNotNull { books[it] }.distinct()
            // Keep a best-effort relation created from a detail when a malformed
            // source row points to an unknown book.
            if (targetBooks.isNotEmpty()) {
                accountBooks[targetAccount] = targetBooks.toMutableSet()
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
            val dataSource = row.text("data")
            val dataBook = books[LchCycleDataConverter.bookId(dataSource)] ?: 0L
            val targetBook = books[row.book] ?: dataBook.takeIf { it > 0L } ?: activeTargetBookId()
            if (targetBook <= 0L) continue
            for (oldAccount in (listOf(row.long("accountId")) + LchCycleDataConverter.accountIds(dataSource))) {
                account(oldAccount, targetBook)
            }
            val mappedAccount = accounts[row.long("accountId")]
                ?: LchCycleDataConverter.accountIds(dataSource).firstNotNullOfOrNull { accounts[it] }
                ?: 0L
            val converted = LchCycleDataConverter.convert(
                source = dataSource,
                bookId = targetBook,
                mapId = { kind, oldId -> mapCycleId(kind, oldId) },
                mapCurrency = { currencyId(it) },
                mapImage = { images.cycles[row.id] ?: it },
                fallbackTime = row.long("startTime").takeIf { it > 0L } ?: now
            )
            // 小星解析失败只会标 error 并把 errorMsg 写成「明细解析失败」，任务行仍然保留显示；
            // 这里同样不丢弃：data 为空也保留任务壳，避免历史/已结束任务整条消失。
            val data = converted ?: LchCycleDataConverter.fallback(
                targetBook, mappedAccount, row.long("startTime")
            )
            val failed = converted == null
            val id = db.cycleDao().insert(
                CycleEntity(
                    bookId = targetBook,
                    accountId = mappedAccount,
                    cycleType = row.intOrNull("cycleType") ?: CycleEntity.KIND_NORMAL,
                    type = row.intOrNull("type") ?: CycleEntity.EVERY_MONTH,
                    num = row.int("num").takeIf { it > 0 } ?: 1,
                    startTime = row.long("startTime"),
                    endTime = row.long("endTime"),
                    endMode = row.intOrNull("endMode") ?: CycleEntity.END_NEVER,
                    executeCount = row.intOrNull("executeCount") ?: 1,
                    addCount = row.int("addCount"),
                    nextCreateTime = row.long("nextCreateTime"),
                    isPause = row.flag("isPause"),
                    error = row.flag("error") || failed,
                    errorMsg = row.text("errorMsg") ?: if (failed) "明细模板解析失败" else null,
                    order = row.long("order").takeIf { it != 0L } ?: row.id,
                    data = data,
                    customList = row.text("customList"),
                    handleFee = row.amount("handleFee"),
                    handleFeeType = row.intOrNull("handleFeeType") ?: CycleEntity.HANDLE_FEE_TYPE_AVG,
                    recentType = row.intOrNull("recentType") ?: CycleEntity.RECENT_TYPE_FIRST,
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
            "book" -> books[oldId] ?: 0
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
        val detailBooks = LinkedHashMap<Long, List<LchRow>>()
        detailBooks.putAll(source.books)
        source.deletedBooks.forEach { (book, rows) ->
            detailBooks[book] = (detailBooks[book].orEmpty() + rows)
        }
        val fallbackTarget = targets.values.firstOrNull { it.book == preferredTargetBookId }
            ?: targets.values.firstOrNull()
        val sourceImportBillIds = source.rows["ImportBillEntity"].orEmpty().map { it.id }.toSet()
        for ((oldBook, rows) in detailBooks) {
            // 极老的备份可能把明细 accountBookId 写成 0：归入默认/首个导入账本而不是丢弃。
            val target = targets[oldBook] ?: fallbackTarget ?: continue
            val ids = mutableListOf<Long>()
            for (row in rows) {
                val detail = target.convert(row, images.details[row.id])
                if (!detail.isDelete && detail.accountId != 0L) {
                    byAccount.getOrPut(detail.accountId) { mutableListOf() }.add(detail)
                }
                if (!detail.isDelete && detail.account2Id != 0L && detail.account2Id != detail.accountId) {
                    byAccount.getOrPut(detail.account2Id) { mutableListOf() }.add(detail)
                }
                val insertedId = db.detailDao().insert(detail)
                detailIds[row.id] = insertedId
                val oldCycle = row.long("cycleId")
                if (oldCycle > 0L) pendingCycleLinks.add(Triple(insertedId, row.int("from"), oldCycle))
                // In the original app an imported row keeps its ImportBill id in
                // cycleId while from=4. Record the fresh Room id for the batch.
                val sourceImportId = row.long("cycleId")
                if (!detail.isDelete && row.int("from") == 4 && sourceImportId > 0L) {
                    importDetailIds.getOrPut(sourceImportId) { mutableListOf() }.add(insertedId)
                    importDetailBooks.putIfAbsent(sourceImportId, target.book)
                }
                // 属于源 ImportBill 批次的明细只归到该账单批次，避免与整本 .lch 批次重复。
                val coveredByImportBill = !detail.isDelete && row.int("from") == 4 &&
                    sourceImportId in sourceImportBillIds
                if (!detail.isDelete && !coveredByImportBill) ids.add(insertedId)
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

    /**
     * 源 DetailEntity.cycleId 是多态字段：from=3 指向周期任务；from=4 指向 ImportBill；
     * from=5 的退款/差额明细（以及部分报销关联）指向原明细 id；其余也可能指向明细。
     */
    private suspend fun resolveCycleLinks() {
        if (pendingCycleLinks.isEmpty()) return
        for ((newId, from, oldTarget) in pendingCycleLinks) {
            val target = when {
                from == DetailEntity.FROM_IMPORT -> 0L
                from == DetailEntity.FROM_CYCLE -> cycles[oldTarget] ?: 0L
                else -> cycles[oldTarget] ?: detailIds[oldTarget] ?: 0L
            }
            val row = db.detailDao().findById(newId) ?: continue
            if (row.cycleId != target) db.detailDao().update(row.copy(cycleId = target))
        }
    }

    private suspend fun importBudgets() {
        for ((oldBook, target) in targets) {
            val rows = rowsOf("BudgetItemEntity", oldBook)
            if (rows.isEmpty()) continue
            val defaultGroup = ensureBudgetGroup(target.book)
            val existing = db.budgetDao().list(target.book)
            val targetDefault = existing.firstOrNull { it.isDefault }
            val sourceDefault = rows.filter { it.flag("isDefault") }
                .minWithOrNull(compareBy<LchRow> { it.long("order") }.thenBy { it.id })
            if (targetDefault != null) {
                if (sourceDefault != null) {
                    db.budgetDao().update(convertBudget(sourceDefault, target.book, defaultGroup).copy(id = targetDefault.id))
                }
            } else if (sourceDefault != null) {
                db.budgetDao().insert(convertBudget(sourceDefault, target.book, defaultGroup))
            }
            for (row in rows) {
                if (sourceDefault != null && row.id == sourceDefault.id) continue
                // 源数据若意外出现多条默认预算，只保留一条默认，其余降为普通预算。
                val converted = convertBudget(row, target.book, defaultGroup)
                db.budgetDao().insert(if (row.flag("isDefault")) converted.copy(isDefault = false) else converted)
            }
        }
    }

    /**
     * 4.0.x kept an older monthly budget table alongside BudgetItemEntity.
     * Convert it only when the source book has no modern budget rows, avoiding
     * duplicate budgets when a backup contains both representations.
     */
    private suspend fun importLegacyBudgets() {
        for ((oldBook, target) in targets) {
            if (rowsOf("BudgetItemEntity", oldBook).isNotEmpty()) continue
            val rows = rowsOf("BudgetEntity", oldBook)
            if (rows.isEmpty()) continue
            val fallbackGroup = ensureBudgetGroup(target.book)
            val existing = db.budgetDao().list(target.book)
            val existingDefault = existing.firstOrNull { it.isDefault }
            // 原版 4.0.8 只把 type=0 的旧预算当作「本月预算」的默认金额来源
            // （BudgetItemEntity.c 按 id 倒序取最新一条）；type=1/2 旧分类预算已不再展示。
            val legacyDefault = rows.filter { it.int("type") == 0 }
                .maxWithOrNull(compareBy<LchRow> { it.text("date").orEmpty() }
                    .thenBy { it.long("order") }.thenBy { it.id })
                ?: continue
            val converted = convertLegacyBudget(legacyDefault, target.book, fallbackGroup)
            if (existingDefault != null) {
                db.budgetDao().update(converted.copy(id = existingDefault.id))
            } else {
                db.budgetDao().insert(converted)
            }
        }
    }

    private suspend fun convertLegacyBudget(row: LchRow, book: Long, groupId: Long): BudgetItemEntity {
        val calendar = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val start = calendar.timeInMillis
        calendar.add(Calendar.MONTH, 1)
        val end = calendar.timeInMillis - 1
        return BudgetItemEntity(
            bookId = book,
            name = "本月预算",
            amount = row.amount("limit"),
            speeding = row.amount("speeding"),
            type = BudgetItemEntity.TYPE_MONTH,
            startDate = start,
            endDate = end,
            isRepeat = true,
            order = row.long("order"),
            groupId = groupId,
            detailType = 0,
            isDefault = true,
            showHome = true
        )
    }

    private fun legacyBudgetRange(raw: String?): Pair<Long, Long> {
        val parsed = runCatching {
            SimpleDateFormat("yyyy-MM", Locale.US).apply { isLenient = false }.parse(raw.orEmpty())
        }.getOrNull()
        val calendar = Calendar.getInstance()
        if (parsed != null) calendar.time = parsed
        else calendar.set(Calendar.DAY_OF_MONTH, 1)
        calendar.set(Calendar.DAY_OF_MONTH, 1)
        val start = calendar.timeInMillis
        calendar.add(Calendar.MONTH, 1)
        calendar.add(Calendar.MILLISECOND, -1)
        return start to calendar.timeInMillis
    }

    /** Preserve old import-management records even though they lack detail ids. */
    private suspend fun importImportBills() {
        val rows = source.rows["ImportBillEntity"].orEmpty()
        if (rows.isEmpty()) return
        val defaultBook = activeTargetBookId()
        for ((index, row) in rows.withIndex()) {
            // ImportBillEntity.id is the cycleId assigned to rows imported from
            // a statement. Preserve it as the stable key for this batch.
            val sourceId = row.long("id").takeIf { it > 0L } ?: (index + 1L)
            val ids = importDetailIds[sourceId].orEmpty()
            val title = row.text("remark") ?: "小星导入记录"
            val sourceCount = row.long("count").toInt().takeIf { it > 0 } ?: 0
            val count = ids.size.takeIf { it > 0 } ?: sourceCount
            if (ids.isEmpty() && sourceCount <= 0) continue
            val bookId = importDetailBooks[sourceId] ?: defaultBook
            db.importBatchDao().put(
                ImportBatchEntity(
                    id = imported + ":import-bill:" + sourceId,
                    title = title,
                    time = sourceId.takeIf { it > 0L } ?: now,
                    sourceName = importSourceName(row.int("type")),
                    count = count,
                    bookId = bookId,
                    detailIds = ids.joinToString(",")
                )
            )
        }
    }

    private fun importSourceName(type: Int): String = when (type) {
        1 -> com.oentap.ledger.transfer.import.ImportSource.WECHAT.name
        2 -> com.oentap.ledger.transfer.import.ImportSource.ALIPAY.name
        83 -> com.oentap.ledger.transfer.import.ImportSource.XIAOXING_XLS.name
        else -> com.oentap.ledger.transfer.import.ImportSource.OTHER.name
    }

    private suspend fun ensureBudgetGroup(book: Long): Long {
        val existing = db.budgetGroupDao().findByName(book, "默认")
        if (existing != null && !existing.isDelete) return existing.id
        return db.budgetGroupDao().insert(BudgetGroupEntity(bookId = book, name = "默认", order = 0))
    }

    private suspend fun importBudgetGroups() {
        for (row in source.rows["BudgetGroupEntity"].orEmpty()) {
            val book = books[row.book] ?: continue
            val name = row.text("name").orEmpty().ifBlank { "默认" }
            val existing = db.budgetGroupDao().findByName(book, name)
            val target = if (existing != null) {
                val updated = existing.copy(
                    isDelete = row.flag("isDelete"),
                    order = row.long("order")
                )
                db.budgetGroupDao().update(updated)
                updated
            } else {
                val id = db.budgetGroupDao().insert(
                    BudgetGroupEntity(
                        bookId = book,
                        name = name,
                        isDelete = row.flag("isDelete"),
                        order = row.long("order")
                    )
                )
                BudgetGroupEntity(id, book, name, row.flag("isDelete"), row.long("order"))
            }
            budgetGroups[row.id] = target.id
        }
    }

    private suspend fun convertBudget(row: LchRow, book: Long, fallbackGroup: Long): BudgetItemEntity = BudgetItemEntity(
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
        groupId = budgetGroups[row.long("groupId")] ?: fallbackGroup,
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
                currency = currencyId(row.int("currency")),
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
            auto.putTypeMap(AutoTypeMapEntity(text = text, itemTypeId = itemTypeId, useTime = row.long("useTime")))
        }
        for (row in source.rows["AutoAccountMapEntity"].orEmpty()) {
            val text = row.text("text") ?: continue
            val accountId = accounts[row.long("accountId")] ?: continue
            auto.putAccountMap(AutoAccountMapEntity(text = text, accountId = accountId, useTime = row.long("useTime")))
        }
        for (row in source.rows["AutoBookMapEntity"].orEmpty()) {
            val text = row.text("text") ?: continue
            val bookId = books[row.long("bookId")] ?: continue
            auto.putBookMap(AutoBookMapEntity(text = text, bookId = bookId, useTime = row.long("useTime")))
        }
        for (row in source.rows["AutoMemberMapEntity"].orEmpty()) {
            val text = row.text("text") ?: continue
            val memberIds = row.ids("memberIds").mapNotNull { old ->
                val targetBook = lookup("MemberEntity", old)?.let { books[it.book] }
                    ?: books.values.firstOrNull() ?: 0L
                memberFor(old, targetBook)
            }
            if (memberIds.isNotEmpty()) auto.putMemberMap(
                AutoMemberMapEntity(text = text, memberIds = memberIds, useTime = row.long("useTime"))
            )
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
            auto.putShopMap(AutoShopMapEntity(text = text, shopId = shopId, useTime = row.long("useTime")))
        }
        for (row in source.rows["AutoTagMapEntity"].orEmpty()) {
            val text = row.text("text") ?: continue
            val tagIds = row.ids("tagIds").mapNotNull { old ->
                val targetBook = lookup("TagEntity", old)?.let { books[it.book] }
                    ?: books.values.firstOrNull() ?: 0L
                tagFor(old, targetBook)
            }
            if (tagIds.isNotEmpty()) auto.putTagMap(
                AutoTagMapEntity(text = text, tagIds = tagIds, useTime = row.long("useTime"))
            )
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

    private suspend fun importItemTypeShopMaps() {
        for (row in source.rows["ItemTypeShopMapEntity"].orEmpty()) {
            val itemType = subCategories[row.id] ?: continue
            val targetBook = lookup("ItemTypeEntity", row.id)?.book?.let { books[it] }
                ?: books.values.firstOrNull() ?: continue
            val shop = shopFor(row.long("shopId"), targetBook)
            if (shop > 0L) {
                db.itemTypeShopMapDao().put(ItemTypeShopMapEntity(itemType, shop))
            }
        }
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

    /** Import data that is stored by OneTap in app_config or preferences. */
    private suspend fun importCommonData() {
        importRemarks()
        importFilters()
        importSearchHistory()
        importSms()
        importAutoDrafts()
        importBalanceSettings()
        importRestartConfig()
    }

    /**
     * Search history was an ObjectBox table in the source app (scoped by bookId)
     * and is a small SharedPreferences list in OneTap. Keep per-book lists and
     * also a legacy merged list for old callers/tests.
     */
    private suspend fun importSearchHistory() {
        val rows = source.rows["SearchHistoryEntity"].orEmpty()
        if (rows.isEmpty()) return
        val prefs = context?.getSharedPreferences("search_history", Context.MODE_PRIVATE)
        val fallbackBook = preferredTargetBookId.takeIf { it > 0L } ?: activeTargetBookId()
        val byBook = rows.groupBy { row ->
            books[row.long("bookId")] ?: fallbackBook
        }
        var legacyImported = emptyList<String>()
        for ((targetBook, group) in byBook) {
            val imported = group.mapNotNull { row ->
                row.text("text")?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { it to row.long("order") }
            }.sortedByDescending { it.second }.map { it.first }
            legacyImported = legacyImported + imported
            val key = "items_$targetBook"
            val existing = (prefs?.getString(key, null) ?: db.appConfigDao().get("search_history_$targetBook").orEmpty())
                .lines().filter { it.isNotBlank() }
            val merged = (imported + existing).distinct().take(20)
            val value = merged.joinToString("\n")
            db.appConfigDao().put(AppConfigEntity("search_history_$targetBook", value))
            prefs?.edit()?.putString(key, value)?.apply()
        }
        // 兼容旧版全局键：旧版本一点记搜索页只读 items。
        val existingGlobal = prefs?.getString("items", "")?.lines()?.filter { it.isNotBlank() }.orEmpty()
        val mergedGlobal = (legacyImported.distinct() + existingGlobal).distinct().take(20)
        val globalValue = mergedGlobal.joinToString("\n")
        db.appConfigDao().put(AppConfigEntity("search_history", globalValue))
        prefs?.edit()?.putString("items", globalValue)?.apply()
    }

    private suspend fun importRemarks() {
        val rows = source.rows["CommonRemarkEntity"].orEmpty()
        if (rows.isEmpty()) return
        val gson = Gson()
        val type = object : TypeToken<List<CommonRemark>>() {}.type
        val existing = db.appConfigDao().get("common_remark")?.let {
            runCatching { gson.fromJson<List<CommonRemark>>(it, type) }.getOrNull()
        }.orEmpty()
        val imported = runCatching {
            gson.fromJson<List<CommonRemark>>(LchSupplementConverters.commonRemarks(rows), type)
        }.getOrNull().orEmpty()
        val merged = (existing + imported)
            .groupBy { it.remark }
            .mapNotNull { (remark, values) ->
                if (remark.isBlank()) null else CommonRemark(remark, values.minOf { it.order })
            }
            .sortedWith(compareBy<CommonRemark> { it.order }.thenBy { it.remark })
        db.appConfigDao().put(AppConfigEntity("common_remark", gson.toJson(merged, type)))
    }

    private suspend fun importFilters() {
        val rows = source.rows["CommonFilterEntity"].orEmpty()
        if (rows.isEmpty()) return
        val importedJson = LchSupplementConverters.commonFilters(
            rows,
            mapId = { kind, oldId ->
                when (kind) {
                    "book" -> books[oldId] ?: 0L
                    "itemType" -> subCategories[oldId] ?: 0L
                    "account" -> accounts[oldId] ?: 0L
                    "tag" -> tags[oldId] ?: 0L
                    "member" -> members[oldId] ?: 0L
                    "shop" -> shops[oldId] ?: 0L
                    else -> oldId
                }
            },
            mapCurrency = { currencyId(it) },
            mapBook = { oldBook -> books[oldBook] ?: 0L }
        )
        val imported = SavedFilter.listFromJson(importedJson)
        if (imported.isEmpty()) return
        val existingRaw = context?.let { ExtraPrefs(it).commonFilters }
            ?: db.appConfigDao().get("search_filter_common")
            ?: ""
        val existing = SavedFilter.listFromJson(existingRaw)
        val merged = (existing + imported).distinctBy { Triple(it.name, it.bookId, it.from) }
        val json = SavedFilter.listToJson(merged)
        // Keep a Room copy for backup/import flows and update the live preferences when possible.
        db.appConfigDao().put(AppConfigEntity("search_filter_common", json))
        context?.let { ExtraPrefs(it).commonFilters = json }
    }

    private suspend fun importSms() {
        val rows = source.rows["SmsEntity"].orEmpty()
        if (rows.isEmpty()) return
        val gson = Gson()
        val type = object : TypeToken<List<SmsRecord>>() {}.type
        val existing = db.appConfigDao().get("sms_list")?.let {
            runCatching { gson.fromJson<List<SmsRecord>>(it, type) }.getOrNull()
        }.orEmpty()
        val usedIds = existing.mapNotNull { it.id.takeIf { id -> id > 0L } }.toMutableSet()
        var nextId = maxOf(System.currentTimeMillis(), (usedIds.maxOrNull() ?: 0L) + 1L)
        val imported = rows.withIndex().mapNotNull { (index, row) ->
            val content = row.text("content") ?: return@mapNotNull null
            val sourceId = row.long("id")
            val id = if (sourceId > 0L && usedIds.add(sourceId)) sourceId else {
                while (!usedIds.add(nextId)) nextId++
                nextId++
                nextId - 1L
            }
            if (sourceId > 0L) smsIds[sourceId] = id
            SmsRecord(
                id = id,
                content = content,
                // 小星 3.6 的 SmsEntity 没有 time 列；给旧短信一个可排序的近似时间。
                time = row.long("time").takeIf { it > 0L } ?: (now - (rows.size - index)),
                read = row.flag("read")
            ).also { SmsStore.fillParseState(it) }
        }
        val merged = (existing + imported)
            .distinctBy { it.content + "\u0000" + it.time }
            .sortedByDescending { it.time }
            .take(300)
        db.appConfigDao().put(AppConfigEntity("sms_list", gson.toJson(merged, type)))
    }

    private suspend fun importAutoDrafts() {
        val rows = source.rows["AutoDraftEntity"].orEmpty()
        for (row in rows) {
            val model = row.text("model") ?: continue
            val remapped = remapDraftModel(model) ?: continue
            db.autoDao().putDraft(
                AutoDraftEntity(
                    read = row.flag("read"),
                    time = row.long("time"),
                    model = remapped,
                    packageName = row.text("packageName")
                )
            )
        }
    }

    /** Remap ids embedded in an automatic-accounting draft before it is stored. */
    private suspend fun remapDraftModel(raw: String): String? {
        val normalized = normalizeDraftMultiAccount(raw)
        val draft = runCatching { Gson().fromJson(normalized, AutoDraftModel::class.java) }.getOrNull()
            ?: return null
        val parser = draft.data
        val sourceSelection = parser?.selection ?: draft.selection
        val targetSelection = sourceSelection?.let { remapDraftSelection(it) }
        if (parser != null) {
            parser.selection = targetSelection
            parser.selectedCurrency = parser.selectedCurrency?.let(::currencyId)
            parser.selectedAccounts = parser.selectedAccounts?.mapNotNull { item ->
                val account = accounts[item.accountId] ?: return@mapNotNull null
                item.copy(accountId = account)
            }
            parser.draftId = 0L
            parser.acceptedDuplicateId = 0L
            parser.replaceVersions = null
            parser.smsId = smsIds[parser.smsId] ?: 0L
            if (parser.smsId == 0L) parser.smsReceivedAt = 0L
        }
        val converted = AutoDraftModel(
            amount = draft.amount,
            detailType = draft.detailType,
            time = draft.time,
            remark = draft.remark,
            preferentialAmount = draft.preferentialAmount,
            data = parser,
            selection = targetSelection
        )
        return Gson().toJson(converted)
    }

    /** 源 a4.g 的字段被混淆为 f39a/f40b，目标 MultiAccountItem 使用 name/amount。 */
    private fun normalizeDraftMultiAccount(raw: String): String {
        val root = runCatching { com.google.gson.JsonParser.parseString(raw) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: return raw
        val data = root.get("data")?.takeIf { it.isJsonObject }?.asJsonObject ?: return raw
        val multi = data.get("multiAccount")?.takeIf { it.isJsonArray }?.asJsonArray ?: return raw
        val converted = com.google.gson.JsonArray()
        for (element in multi) {
            val item = element.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val copy = com.google.gson.JsonObject()
            val name = item.get("name") ?: item.get("f39a") ?: item.get("a")
            val amount = item.get("amount") ?: item.get("f40b") ?: item.get("b")
            copy.addProperty("name", name?.takeIf { it.isJsonPrimitive }?.asString.orEmpty())
            copy.addProperty(
                "amount",
                amount?.takeIf { it.isJsonPrimitive }?.let {
                    runCatching { it.asDouble }.getOrNull() ?: 0.0
                } ?: 0.0
            )
            converted.add(copy)
        }
        data.add("multiAccount", converted)
        return root.toString()
    }

    private suspend fun remapDraftSelection(source: DetailEntity): DetailEntity {
        val book = books[source.bookId] ?: books.values.firstOrNull() ?: 0L
        return source.copy(
            id = 0L,
            bookId = book,
            typeId = categories[source.typeId] ?: 0L,
            itemTypeId = subCategories[source.itemTypeId] ?: 0L,
            accountId = accounts[source.accountId] ?: 0L,
            account2Id = accounts[source.account2Id] ?: 0L,
            currency = currencyId(source.currency),
            baseCurrency = currencyId(source.baseCurrency),
            tagIds = source.tagIds.mapNotNull { tags[it] },
            memberIds = source.memberIds.mapNotNull { members[it] },
            shopId = shopFor(source.shopId, book),
            linkId = links[source.linkId] ?: 0L,
            locationId = locations[source.locationId] ?: 0L,
            refundAccountId = if (source.refundAccountId == -100L) -100L
                else accounts[source.refundAccountId] ?: 0L,
            memberAmount = LchSupplementConverters.remapMemberAmount(source.memberAmount) {
                members[it] ?: 0L
            },
            cycleId = when (source.from) {
                DetailEntity.FROM_IMPORT -> 0L
                DetailEntity.FROM_CYCLE -> cycles[source.cycleId] ?: 0L
                else -> cycles[source.cycleId] ?: detailIds[source.cycleId] ?: 0L
            },
            isDelete = false
        )
    }

    private suspend fun importBalanceSettings() {
        for (row in source.rows["AccountBalanceNotifyEntity"].orEmpty()) {
            val account = accounts[row.id] ?: continue
            db.appConfigDao().put(
                AppConfigEntity(
                    ExtraKeys.balanceNotify(account),
                    JSONObject()
                        .put("isGreater", row.flag("isGreater"))
                        .put("amount", row.amount("amount"))
                        .toString()
                )
            )
        }
        for (row in source.rows["AccountBalanceEditEntity"].orEmpty()) {
            val account = accounts[row.id] ?: continue
            db.accountBalanceEditDao().put(AccountBalanceEditEntity(account, row.flag("isCheck")))
        }
        for (row in source.rows["CreditManageFeeEntity"].orEmpty()) {
            val oldAccount = row.long("accountId")
            val account = accounts[oldAccount] ?: continue
            db.appConfigDao().put(
                AppConfigEntity(
                    ExtraKeys.creditFee(account),
                    JSONObject()
                        .put("startTime", row.long("startTime"))
                        .put("type", row.int("type"))
                        .put("value", row.amount("value"))
                        .toString()
                )
            )
        }
    }

    private suspend fun importRestartConfig() {
        val row = source.rows["DetailRestartConfig"].orEmpty().firstOrNull()
        val values = if (row != null) {
            // 一点记 arrays.restart_config 顺序：金额、备注、图片、日期、标签、角色、商家。
            booleanArrayOf(
                row.flag("clearAmount"), row.flag("clearRemark"), row.flag("clearImage"),
                row.flag("clearDate"), row.flag("clearTag"), row.flag("clearMember"), row.flag("clearShop")
            )
        } else {
            // 兼容旧备份：重置项只存在 ConfigEntity.detailRestart 的 JSON 里。
            val configRow = source.rows["ConfigEntity"].orEmpty().firstOrNull()
            LchSupplementConverters.restartFlagsFromConfig(configRow?.text("detailRestart")) ?: return
        }
        // The setting page still uses SharedPreferences. Keep a Room copy as a fallback
        // so the value is present even when this importer is used without an Activity context.
        db.appConfigDao().put(AppConfigEntity("detail_restart_config", values.joinToString(",")))
        context?.let { ctx -> values.forEachIndexed { index, value -> SettingExtras.setRestartConfig(ctx, index, value) } }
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
            db.categoryDao().allIncludingDeleted().filter { it.bookId == book }.forEach {
                categoryByName.putIfAbsent(it.detailType to it.name, it.id)
            }
            db.subCategoryDao().allIncludingDeleted().filter { it.bookId == book }.forEach {
                subCategoryByName.putIfAbsent(it.categoryId to it.name, it.id)
            }
            db.tagGroupDao().allIncludingDeleted().filter { it.bookId == book }.forEach {
                tagGroupByName.putIfAbsent(it.name, it.id)
            }
            db.shopGroupDao().allIncludingDeleted().filter { it.bookId == book }.forEach {
                shopGroupByName.putIfAbsent(it.name, it.id)
            }
            db.tagDao().allIncludingDeleted().filter { it.bookId == book }.forEach {
                tagByName.putIfAbsent(it.name, it.id)
            }
            db.shopDao().allIncludingDeleted().filter { it.bookId == book }.forEach {
                shopByName.putIfAbsent(it.name, it.id)
            }
            db.memberDao().allIncludingDeleted().filter { it.bookId == book }.forEach {
                memberByName.putIfAbsent(it.name, it.id)
            }
        }

        suspend fun ensureTagGroup(name: String, order: Long, isDelete: Boolean? = null): Long {
            val existing = tagGroupByName[name]
            if (existing != null) {
                db.tagGroupDao().find(existing)?.let { current ->
                    val updated = current.copy(order = order, isDelete = isDelete ?: current.isDelete)
                    if (updated != current) db.tagGroupDao().update(updated)
                }
                return existing
            }
            val id = db.tagGroupDao().insert(
                TagGroupEntity(bookId = book, name = name, order = order, isDelete = isDelete ?: false)
            )
            tagGroupByName[name] = id
            return id
        }

        suspend fun ensureShopGroup(name: String, order: Long, isDelete: Boolean? = null): Long {
            val existing = shopGroupByName[name]
            if (existing != null) {
                db.shopGroupDao().find(existing)?.let { current ->
                    val updated = current.copy(order = order, isDelete = isDelete ?: current.isDelete)
                    if (updated != current) db.shopGroupDao().update(updated)
                }
                return existing
            }
            val id = db.shopGroupDao().insert(
                ShopGroupEntity(bookId = book, name = name, order = order, isDelete = isDelete ?: false)
            )
            shopGroupByName[name] = id
            return id
        }

        suspend fun ensureTag(
            name: String,
            color: Int,
            order: Long,
            groupId: Long,
            isMark: Boolean,
            markOrder: Long,
            isDelete: Boolean? = null
        ): Long {
            val existing = tagByName[name]
            if (existing != null) {
                db.tagDao().find(existing)?.let { current ->
                    val updated = current.copy(
                        color = color,
                        order = order,
                        groupId = groupId,
                        isMark = isMark,
                        markOrder = markOrder,
                        isDelete = isDelete ?: current.isDelete
                    )
                    if (updated != current) db.tagDao().update(updated)
                }
                return existing
            }
            val id = db.tagDao().insert(
                TagEntity(
                    bookId = book,
                    groupId = groupId,
                    name = name,
                    color = color,
                    order = order,
                    isMark = isMark,
                    markOrder = markOrder,
                    isDelete = isDelete ?: false
                )
            )
            tagByName[name] = id
            return id
        }

        suspend fun ensureShop(
            name: String,
            icon: String?,
            order: Long,
            groupId: Long,
            isDelete: Boolean? = null
        ): Long {
            val existing = shopByName[name]
            if (existing != null) {
                db.shopDao().find(existing)?.let { current ->
                    val updated = current.copy(
                        icon = icon ?: current.icon,
                        order = order,
                        groupId = groupId,
                        isDelete = isDelete ?: current.isDelete
                    )
                    if (updated != current) db.shopDao().update(updated)
                }
                return existing
            }
            val id = db.shopDao().insert(
                ShopEntity(
                    bookId = book,
                    groupId = groupId,
                    name = name,
                    icon = icon,
                    order = order,
                    isDelete = isDelete ?: false
                )
            )
            shopByName[name] = id
            return id
        }

        suspend fun ensureMember(
            name: String,
            icon: String?,
            order: Long,
            isDefault: Boolean,
            isDelete: Boolean? = null
        ): Long {
            val existing = memberByName[name]
            if (existing != null) {
                db.memberDao().find(existing)?.let { current ->
                    val updated = current.copy(
                        icon = icon ?: current.icon,
                        order = order,
                        isDelete = isDelete ?: current.isDelete
                    )
                    if (updated != current) db.memberDao().update(updated)
                }
                if (isDefault) setDefaultMember(existing)
                return existing
            }
            val id = db.memberDao().insert(
                MemberEntity(
                    bookId = book, name = name, icon = icon, order = order,
                    isDefault = isDefault, isDelete = isDelete ?: false
                )
            )
            memberByName[name] = id
            if (isDefault) setDefaultMember(id)
            return id
        }

        private suspend fun setDefaultMember(id: Long) {
            for (other in db.memberDao().allIncludingDeleted().filter { it.bookId == book && it.id != id && it.isDefault }) {
                db.memberDao().update(other.copy(isDefault = false))
            }
        }

        suspend fun ensureCategory(
            type: Int,
            name: String,
            icon: String?,
            tint: Int = 0,
            order: Long = 0,
            isDelete: Boolean? = null
        ): Long {
            val key = type to name
            val existing = categoryByName[key]
            if (existing != null) {
                db.categoryDao().find(existing)?.let { current ->
                    val updated = current.copy(
                        icon = LchSupplementConverters.categoryIcon(icon) ?: current.icon,
                        tint = tint,
                        order = order,
                        isDelete = isDelete ?: current.isDelete
                    )
                    if (updated != current) db.categoryDao().update(updated)
                }
                return existing
            }
            val id = db.categoryDao().insert(
                CategoryEntity(
                    bookId = book,
                    detailType = type,
                    name = name,
                    icon = LchSupplementConverters.categoryIcon(icon)
                        ?: DefaultData.categoryDefs(listOf(name)).firstOrNull()?.icon,
                    tint = tint,
                    order = order,
                    isDelete = isDelete ?: false
                )
            )
            categoryByName[key] = id
            return id
        }

        suspend fun ensureSubCategory(
            type: Int,
            parent: Long,
            name: String,
            icon: String?,
            tint: Int = 0,
            order: Long = 0,
            commonlyOrder: Long = 0,
            useCount: Long = 0,
            isDelete: Boolean? = null
        ): Long {
            val key = parent to name
            val existing = subCategoryByName[key]
            if (existing != null) {
                db.subCategoryDao().find(existing)?.let { current ->
                    val updated = current.copy(
                        icon = LchSupplementConverters.categoryIcon(icon) ?: current.icon,
                        tint = tint,
                        order = order,
                        commonlyOrder = commonlyOrder,
                        useCount = useCount,
                        isDelete = isDelete ?: current.isDelete
                    )
                    if (updated != current) db.subCategoryDao().update(updated)
                }
                return existing
            }
            val id = db.subCategoryDao().insert(
                SubCategoryEntity(
                    bookId = book,
                    categoryId = parent,
                    detailType = type,
                    name = name,
                    icon = LchSupplementConverters.categoryIcon(icon) ?: name,
                    tint = tint,
                    order = order,
                    commonlyOrder = commonlyOrder,
                    useCount = useCount,
                    isDelete = isDelete ?: false
                )
            )
            subCategoryByName[key] = id
            return id
        }

        suspend fun seedCategories() {
            val defaults = DefaultData.defsOf(0) + DefaultData.defsOf(1) +
                DefaultData.categoryDefs(listOf("转账", "借贷", "系统"))
            for (def in defaults) {
                val existingParent = categoryByName[def.detailType to def.name]
                val parent = existingParent ?: ensureCategory(def.detailType, def.name, def.icon)
                for ((name, _) in def.subs) {
                    if (subCategoryByName[parent to name] == null) {
                        ensureSubCategory(def.detailType, parent, name, name)
                    }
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
            val from = row.intOrNull("from")?.takeIf { it in 0..8 } ?: DetailEntity.FROM_NORMAL
            val accountId = account(row.long("accountId"), book)
            val account2Id = account(row.long("account2Id"), book)
            val currency = currencyId(row.int("currency"))
            val baseCurrency = currencyId(row.int("baseCurrency"))
            val currencyAmount = row.amount("currencyAmount")
                .takeUnless { it == 0.0 && amount != 0.0 } ?: amount
            val baseCurrencyAmount = row.amount("baseCurrencyAmount")
                .takeUnless { it == 0.0 && amount != 0.0 } ?: amount
            val accountCurrency = if (accountId > 0L) db.accountDao().find(accountId)?.currency else null
            val account2Currency = if (account2Id > 0L) db.accountDao().find(account2Id)?.currency else null
            fun accountAmount(raw: Double, accountCur: Int?): Double {
                if (raw != 0.0) return raw
                return when (accountCur) {
                    null -> currencyAmount
                    currency -> currencyAmount
                    baseCurrency -> baseCurrencyAmount
                    else -> currencyAmount
                }
            }
            val rawRefundAccount = row.long("refundAccountId")
            val refundAccountId = if (rawRefundAccount == -100L) -100L
                else account(rawRefundAccount, book)
            return DetailEntity(
                bookId = book,
                time = row.long("time"),
                detailType = type,
                amount = amount,
                typeId = parentId,
                typeName = typeName,
                itemTypeId = subId,
                itemTypeName = subName,
                accountId = accountId,
                account2Id = account2Id,
                accountAmount = accountAmount(row.amount("accountAmount"), accountCurrency),
                accountAmount2 = accountAmount(row.amount("accountAmount2"), account2Currency),
                currency = currency,
                currencyAmount = currencyAmount,
                currencyRate = row.amount("currencyRate").toFloat(),
                baseCurrency = baseCurrency,
                baseCurrencyAmount = baseCurrencyAmount,
                balanceAmount = row.amount("balanceAmount"),
                remark = row.text("remark"),
                img = img,
                tagName = tagIds.takeIf { it.isNotEmpty() }
                    ?.mapNotNull { db.tagDao().find(it)?.name }?.joinToString(",")
                    ?: row.text("tagName"),
                tagIds = tagIds,
                memberIds = memberIds,
                memberAmount = LchSupplementConverters.remapMemberAmount(row.text("memberAmount")) {
                    members[it] ?: 0L
                },
                shopName = shopName,
                shopId = shopId,
                linkId = links[row.long("linkId")] ?: 0,
                locationId = locations[row.long("locationId")] ?: 0,
                from = from,
                isReimbursement = row.flag("isReimbursement"),
                bx = row.int("bx"),
                bxAmount = row.amount("bxAmount"),
                bxCurrencyAmount = row.amount("bxCurrencyAmount"),
                refundAmount = row.amount("refundAmount"),
                refundCurrencyAmount = row.amount("refundCurrencyAmount"),
                refundAccountId = refundAccountId,
                preferentialAmount = row.amount("preferentialAmount"),
                installment = row.int("installment"),
                // 源 cycleId 是多态字段，待全部明细插入后由 resolveCycleLinks() 回填。
                cycleId = 0,
                borrowDate = row.long("borrowDate"),
                isPre = row.flag("isPre"),
                isNotInclude = row.flag("isNotInclude"),
                isDelete = row.flag("isDelete"),
                lastUpdateTime = row.long("lastUpdateTime").takeIf { it > 0 } ?: now
            )
        }
    }
}
