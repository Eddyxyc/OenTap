package com.oentap.ledger.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.oentap.ledger.data.dao.AccountBookDao
import com.oentap.ledger.data.dao.AccountDao
import com.oentap.ledger.data.dao.AppConfigDao
import com.oentap.ledger.data.dao.BudgetDao
import com.oentap.ledger.data.dao.BudgetGroupDao
import com.oentap.ledger.data.dao.ItemTypeShopMapDao
import com.oentap.ledger.data.dao.AccountBalanceEditDao
import com.oentap.ledger.data.dao.CategoryDao
import com.oentap.ledger.data.dao.ConfigDao
import com.oentap.ledger.auto.data.AutoDao
import com.oentap.ledger.data.dao.ChartSummaryDao
import com.oentap.ledger.data.dao.CurrencyDao
import com.oentap.ledger.data.dao.ImportBatchDao
import com.oentap.ledger.data.dao.ImportTypeMapDao
import com.oentap.ledger.data.dao.CycleDao
import com.oentap.ledger.data.dao.DetailDao
import com.oentap.ledger.data.dao.DetailLinkDao
import com.oentap.ledger.data.dao.LocationDao
import com.oentap.ledger.data.dao.MemberDao
import com.oentap.ledger.data.dao.ShopDao
import com.oentap.ledger.data.dao.ShopGroupDao
import com.oentap.ledger.data.dao.SubCategoryDao
import com.oentap.ledger.data.dao.TagDao
import com.oentap.ledger.data.dao.TagGroupDao
import com.oentap.ledger.data.dao.TypeMapDao
import com.oentap.ledger.data.entity.AccountBookEntity
import com.oentap.ledger.data.entity.AccountEntity
import com.oentap.ledger.data.entity.AppConfigEntity
import com.oentap.ledger.data.entity.BudgetItemEntity
import com.oentap.ledger.data.entity.BudgetGroupEntity
import com.oentap.ledger.data.entity.ItemTypeShopMapEntity
import com.oentap.ledger.data.entity.AccountBalanceEditEntity
import com.oentap.ledger.data.entity.AutoAccountMapEntity
import com.oentap.ledger.data.entity.AutoBookMapEntity
import com.oentap.ledger.data.entity.AutoDraftEntity
import com.oentap.ledger.data.entity.AutoMemberMapEntity
import com.oentap.ledger.data.entity.AutoRemarkMapEntity
import com.oentap.ledger.data.entity.AutoShopMapEntity
import com.oentap.ledger.data.entity.AutoTagMapEntity
import com.oentap.ledger.data.entity.AutoTypeMapEntity
import com.oentap.ledger.data.entity.CategoryEntity
import com.oentap.ledger.data.entity.ChartSummaryEntity
import com.oentap.ledger.data.entity.ConfigEntity
import com.oentap.ledger.data.entity.CurrencyEntity
import com.oentap.ledger.data.entity.CycleEntity
import com.oentap.ledger.data.entity.DetailEntity
import com.oentap.ledger.data.entity.DetailLinkEntity
import com.oentap.ledger.data.entity.ImportBatchEntity
import com.oentap.ledger.data.entity.ImportTypeMapEntity
import com.oentap.ledger.data.entity.LocationEntity
import com.oentap.ledger.data.entity.MemberEntity
import com.oentap.ledger.data.entity.ShopEntity
import com.oentap.ledger.data.entity.ShopGroupEntity
import com.oentap.ledger.data.entity.SubCategoryEntity
import com.oentap.ledger.data.entity.TagEntity
import com.oentap.ledger.data.entity.TagGroupEntity
import com.oentap.ledger.data.entity.TypeMapEntity

@Database(
    entities = [
        DetailEntity::class,
        AccountEntity::class,
        CategoryEntity::class,
        SubCategoryEntity::class,
        AccountBookEntity::class,
        TagEntity::class,
        TagGroupEntity::class,
        ShopEntity::class,
        ShopGroupEntity::class,
        MemberEntity::class,
        LocationEntity::class,
        DetailLinkEntity::class,
        BudgetItemEntity::class,
        BudgetGroupEntity::class,
        ChartSummaryEntity::class,
        ConfigEntity::class,
        AppConfigEntity::class,
        CurrencyEntity::class,
        CycleEntity::class,
        AutoDraftEntity::class,
        AutoTypeMapEntity::class,
        AutoAccountMapEntity::class,
        AutoBookMapEntity::class,
        AutoMemberMapEntity::class,
        AutoRemarkMapEntity::class,
        AutoShopMapEntity::class,
        AutoTagMapEntity::class,
        TypeMapEntity::class,
        ImportTypeMapEntity::class,
        ImportBatchEntity::class,
        ItemTypeShopMapEntity::class,
        AccountBalanceEditEntity::class
    ],
    version = 7,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun detailDao(): DetailDao
    abstract fun accountDao(): AccountDao
    abstract fun categoryDao(): CategoryDao
    abstract fun subCategoryDao(): SubCategoryDao
    abstract fun accountBookDao(): AccountBookDao
    abstract fun tagDao(): TagDao
    abstract fun tagGroupDao(): TagGroupDao
    abstract fun shopDao(): ShopDao
    abstract fun shopGroupDao(): ShopGroupDao
    abstract fun memberDao(): MemberDao
    abstract fun locationDao(): LocationDao
    abstract fun detailLinkDao(): DetailLinkDao
    abstract fun typeMapDao(): TypeMapDao
    abstract fun importTypeMapDao(): ImportTypeMapDao
    abstract fun importBatchDao(): ImportBatchDao
    abstract fun budgetDao(): BudgetDao
    abstract fun budgetGroupDao(): BudgetGroupDao
    abstract fun itemTypeShopMapDao(): ItemTypeShopMapDao
    abstract fun accountBalanceEditDao(): AccountBalanceEditDao
    abstract fun configDao(): ConfigDao
    abstract fun appConfigDao(): AppConfigDao
    abstract fun currencyDao(): CurrencyDao
    abstract fun chartSummaryDao(): ChartSummaryDao
    abstract fun cycleDao(): CycleDao
    abstract fun autoDao(): AutoDao

    companion object {
        private const val DB_NAME = "xxjz.db"

        /** v2 -> v3：新增「类别 → 上次账户/角色」映射表。 */
        private val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `type_map` (" +
                        "`itemTypeId` INTEGER NOT NULL, " +
                        "`typeId` INTEGER NOT NULL, " +
                        "`accountId` INTEGER NOT NULL, " +
                        "`memberIds` TEXT, " +
                        "PRIMARY KEY(`itemTypeId`))"
                )
            }
        }

        /** v3 -> v4：新增「报表小结」表（原版 ChartSummaryEntity，按 key + bookId 一条）。 */
        private val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `chart_summary` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`key` TEXT, " +
                        "`value` TEXT, " +
                        "`time` INTEGER NOT NULL, " +
                        "`bookId` INTEGER NOT NULL)"
                )
            }
        }

        /** v4 -> v5：新增「导入交易描述 → 分类」映射表（原版 ImportTypeMapEntity）。 */
        private val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `import_type_map` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`text` TEXT NOT NULL, " +
                        "`bookId` INTEGER NOT NULL, " +
                        "`detailType` INTEGER NOT NULL, " +
                        "`itemTypeId` INTEGER NOT NULL, " +
                        "`typeId` INTEGER NOT NULL, " +
                        "`typeName` TEXT, " +
                        "`itemTypeName` TEXT, " +
                        "`updateTime` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "`index_import_type_map_text_bookId_detailType` " +
                        "ON `import_type_map` (`text`, `bookId`, `detailType`)"
                )
            }
        }

        /** v5 -> v6：新增「导入批次」表（原版 ImportBillEntity，此前存 SharedPreferences）。 */
        private val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `import_batch` (" +
                        "`id` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`sourceName` TEXT NOT NULL, " +
                        "`time` INTEGER NOT NULL, " +
                        "`count` INTEGER NOT NULL, " +
                        "`bookId` INTEGER NOT NULL, " +
                        "`detailIds` TEXT NOT NULL, " +
                        "PRIMARY KEY(`id`))"
                )
            }
        }

        /** v6 -> v7：预算分组、类别到商家记忆和余额调整默认勾选状态。 */
        private val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `budget_group` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`bookId` INTEGER NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`isDelete` INTEGER NOT NULL, " +
                        "`order` INTEGER NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_budget_group_bookId` ON `budget_group` (`bookId`)")
                db.execSQL("ALTER TABLE `budget_item` ADD COLUMN `groupId` INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `item_type_shop_map` (" +
                        "`itemTypeId` INTEGER NOT NULL, `shopId` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`itemTypeId`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `account_balance_edit` (" +
                        "`accountId` INTEGER NOT NULL, `isCheck` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`accountId`))"
                )
            }
        }

        @Volatile
        private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DB_NAME
                ).addMigrations(
                    MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7
                )
            // v1 的 schema 已不可考（早期开发版），只对它保留破坏性升级；
            // v2 -> v3 是新增 type_map，走真实迁移，不丢用户数据。
            .fallbackToDestructiveMigrationFrom(1)
            .build().also { instance = it }
            }
        }
    }
}
