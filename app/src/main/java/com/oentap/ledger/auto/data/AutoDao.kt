package com.oentap.ledger.auto.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.oentap.ledger.data.entity.AutoAccountMapEntity
import com.oentap.ledger.data.entity.AutoBookMapEntity
import com.oentap.ledger.data.entity.AutoDraftEntity
import com.oentap.ledger.data.entity.AutoMemberMapEntity
import com.oentap.ledger.data.entity.AutoRemarkMapEntity
import com.oentap.ledger.data.entity.AutoShopMapEntity
import com.oentap.ledger.data.entity.AutoTagMapEntity
import com.oentap.ledger.data.entity.AutoTypeMapEntity
import com.oentap.ledger.data.entity.DetailEntity

/**
 * 自动记账数据访问（原版走 ObjectBox 的 c3.h.n(...) 泛型查询）。
 *
 * 放在 auto 包内，AppDatabase 只需要加一行 `abstract fun autoDao(): AutoDao`。
 * 同一识别文本可在不同账本中关联不同对象，按目标所属账本匹配。
 */
@Dao
interface AutoDao {

    // ---- 文本 → 二级分类 ----

    @Query("""
        SELECT m.* FROM auto_type_map m JOIN sub_category s ON s.id = m.itemTypeId
        WHERE m.text = :text AND s.detailType = :detailType AND s.isDelete = 0
          AND (s.bookId = :bookId OR (:bookId <= 1 AND s.bookId = 0))
        ORDER BY m.useTime DESC, m.id DESC LIMIT 1
    """)
    suspend fun typeMap(text: String, bookId: Long, detailType: Int): AutoTypeMapEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveTypeMap(entity: AutoTypeMapEntity): Long

    @Query("DELETE FROM auto_type_map WHERE id = :id")
    suspend fun deleteTypeMap(id: Long)

    @Query("SELECT * FROM auto_type_map ORDER BY id")
    suspend fun allTypeMaps(): List<AutoTypeMapEntity>

    // ---- 文本 → 账户 ----

    // 导入账单只复用旧版通用映射和导入时手选的映射，避免采用其它账本的自动记账选择。
    @Query("""
        SELECT m.* FROM auto_account_map m
        LEFT JOIN app_config c ON c.`key` = 'auto_account_book_' || m.id
        WHERE m.text = :text AND c.`key` IS NULL
        ORDER BY m.useTime DESC, m.id DESC LIMIT 1
    """)
    suspend fun accountMap(text: String): AutoAccountMapEntity?

    @Query("SELECT * FROM auto_account_map WHERE text = :text ORDER BY useTime DESC, id DESC")
    suspend fun accountMaps(text: String): List<AutoAccountMapEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveAccountMap(entity: AutoAccountMapEntity): Long

    @Query("DELETE FROM auto_account_map WHERE text = :text")
    suspend fun deleteAccountMap(text: String)

    @Query("SELECT * FROM auto_account_map ORDER BY id")
    suspend fun allAccountMaps(): List<AutoAccountMapEntity>

    // ---- 文本 → 账本 ----

    @Query("SELECT * FROM auto_book_map WHERE text = :text LIMIT 1")
    suspend fun bookMap(text: String): AutoBookMapEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveBookMap(entity: AutoBookMapEntity): Long

    @Query("DELETE FROM auto_book_map WHERE text = :text")
    suspend fun deleteBookMap(text: String)

    @Query("SELECT * FROM auto_book_map ORDER BY id")
    suspend fun allBookMaps(): List<AutoBookMapEntity>

    // ---- 文本 → 角色 ----

    @Query("SELECT * FROM auto_member_map WHERE text = :text ORDER BY useTime DESC, id DESC")
    suspend fun memberMaps(text: String): List<AutoMemberMapEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveMemberMap(entity: AutoMemberMapEntity): Long

    @Query("DELETE FROM auto_member_map WHERE id = :id")
    suspend fun deleteMemberMap(id: Long)

    @Query("SELECT * FROM auto_member_map ORDER BY id")
    suspend fun allMemberMaps(): List<AutoMemberMapEntity>

    // ---- 文本 → 备注 ----

    @Query("SELECT * FROM auto_remark_map WHERE text = :text ORDER BY useTime DESC LIMIT :limit")
    suspend fun remarkMaps(text: String, limit: Int): List<AutoRemarkMapEntity>

    @Query("SELECT * FROM auto_remark_map WHERE text = :text AND remark = :remark LIMIT 1")
    suspend fun remarkMap(text: String, remark: String): AutoRemarkMapEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveRemarkMap(entity: AutoRemarkMapEntity): Long

    @Query("DELETE FROM auto_remark_map WHERE id = :id")
    suspend fun deleteRemarkMap(id: Long)

    @Query("SELECT * FROM auto_remark_map WHERE text = :text ORDER BY useTime DESC")
    suspend fun allRemarkMaps(text: String): List<AutoRemarkMapEntity>

    @Query("SELECT * FROM auto_remark_map ORDER BY id")
    suspend fun allRemarkMapsAll(): List<AutoRemarkMapEntity>

    // ---- 文本 → 商家 ----

    @Query("""
        SELECT m.* FROM auto_shop_map m JOIN shop s ON s.id = m.shopId
        WHERE m.text = :text AND s.isDelete = 0
          AND (s.bookId = :bookId OR (:bookId <= 1 AND s.bookId = 0))
        ORDER BY m.useTime DESC, m.id DESC LIMIT 1
    """)
    suspend fun shopMap(text: String, bookId: Long): AutoShopMapEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveShopMap(entity: AutoShopMapEntity): Long

    @Query("DELETE FROM auto_shop_map WHERE id = :id")
    suspend fun deleteShopMap(id: Long)

    @Query("SELECT * FROM auto_shop_map ORDER BY id")
    suspend fun allShopMaps(): List<AutoShopMapEntity>

    // ---- 文本 → 标签 ----

    @Query("SELECT * FROM auto_tag_map WHERE text = :text ORDER BY useTime DESC, id DESC")
    suspend fun tagMaps(text: String): List<AutoTagMapEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveTagMap(entity: AutoTagMapEntity): Long

    @Query("DELETE FROM auto_tag_map WHERE id = :id")
    suspend fun deleteTagMap(id: Long)

    @Query("SELECT * FROM auto_tag_map ORDER BY id")
    suspend fun allTagMaps(): List<AutoTagMapEntity>

    @Query("SELECT * FROM detail WHERE bookId = :bookId AND isDelete = 0 AND isPre = 0 AND time BETWEEN :start AND :end AND detailType = :type AND currencyRate >= 0 ORDER BY id DESC")
    suspend fun detailsInWindow(bookId: Long, start: Long, end: Long, type: Int): List<DetailEntity>

    // ---- 草稿 ----

    @Insert
    suspend fun insertDraft(draft: AutoDraftEntity): Long

    @Update
    suspend fun updateDraft(draft: AutoDraftEntity)

    @Query("DELETE FROM auto_draft WHERE id = :id")
    suspend fun deleteDraft(id: Long)

    @Query("SELECT * FROM auto_draft ORDER BY id DESC")
    suspend fun drafts(): List<AutoDraftEntity>

    @Query("SELECT * FROM auto_draft WHERE id = :id")
    suspend fun draft(id: Long): AutoDraftEntity?

    @Query("SELECT * FROM auto_draft WHERE \"read\" = 0 ORDER BY id DESC")
    suspend fun unreadDrafts(): List<AutoDraftEntity>

    @Query("SELECT COUNT(*) FROM auto_draft WHERE \"read\" = 0")
    suspend fun unreadCount(): Int

    @Query("SELECT COUNT(*) FROM auto_draft")
    suspend fun draftCount(): Int

    @Query("UPDATE auto_draft SET \"read\" = 1 WHERE id = :id")
    suspend fun markDraftRead(id: Long)

    @Query("UPDATE auto_draft SET \"read\" = 1")
    suspend fun markAllDraftsRead()

    @Query("DELETE FROM auto_draft")
    suspend fun clearDrafts()

    // ---- 备份/恢复用的显式 id 回写（0.0.94 起；REPLACE 保证重复恢复幂等）----

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putTypeMap(entity: AutoTypeMapEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAccountMap(entity: AutoAccountMapEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putBookMap(entity: AutoBookMapEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMemberMap(entity: AutoMemberMapEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putRemarkMapForRestore(entity: AutoRemarkMapEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putShopMap(entity: AutoShopMapEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putTagMap(entity: AutoTagMapEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putDraft(draft: AutoDraftEntity)
}
