package com.oentap.ledger.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.oentap.ledger.data.entity.DetailEntity
import kotlinx.coroutines.flow.Flow

data class HomeTotals(val count: Int, val expense: Double, val income: Double) {
    val balance: Double get() = income - expense
}

data class BalanceEntry(
    val detailType: Int,
    val accountId: Long,
    val account2Id: Long,
    val amount: Double,
    val accountAmount: Double,
    val accountAmount2: Double
)

// 与 DetailVisibility 一致。先按可见性过滤再截取最近明细，避免隐藏的系统记录挤掉正常账单。
private const val HOME_FILTER = "bookId = :bookId AND isDelete = 0 AND isPre = 0 " +
    "AND (detailType != 4 OR (:hideSystemType = 0 AND itemTypeName = '余额变更')) "

@Dao
interface DetailDao {

    @Insert
    suspend fun insert(detail: DetailEntity): Long

    @Update
    suspend fun update(detail: DetailEntity)

    @Query("SELECT * FROM detail WHERE id = :id")
    suspend fun findById(id: Long): DetailEntity?

    /** 供整库备份使用：包含所有明细与各账本回收站/软删除明细。 */
    @Query("SELECT * FROM detail ORDER BY time DESC, id DESC")
    suspend fun allIncludingDeleted(): List<DetailEntity>

    @Query("SELECT * FROM detail WHERE id = :id")
    fun observeById(id: Long): Flow<DetailEntity?>

    @Query("SELECT * FROM detail WHERE bookId = :bookId AND isDelete = 0 AND time >= :start AND time < :end ORDER BY time DESC, id DESC")
    fun observeRange(bookId: Long, start: Long, end: Long): Flow<List<DetailEntity>>

    @Query("SELECT * FROM detail WHERE bookId = :bookId AND isDelete = 0 AND time >= :start AND time < :end ORDER BY time DESC, id DESC")
    suspend fun listRange(bookId: Long, start: Long, end: Long): List<DetailEntity>

    @Query("SELECT * FROM detail WHERE " + HOME_FILTER +
        "AND time >= 0 AND time < 9223372036854775807 ORDER BY time DESC, id DESC LIMIT 6")
    suspend fun recentForHome(bookId: Long, hideSystemType: Boolean): List<DetailEntity>

    @Query("SELECT COUNT(*) AS count, " +
        "TOTAL(CASE WHEN detailType = 0 THEN amount - refundAmount ELSE 0 END) AS expense, " +
        "TOTAL(CASE WHEN detailType = 1 THEN amount - refundAmount ELSE 0 END) AS income " +
        "FROM detail WHERE " + HOME_FILTER +
        "AND isNotInclude = 0 AND bx = 0 AND time >= :start AND time < :end")
    suspend fun homeTotals(bookId: Long, hideSystemType: Boolean, start: Long, end: Long): HomeTotals

    @Query("SELECT COUNT(*) FROM detail WHERE bookId = :bookId AND isDelete = 1")
    suspend fun countDeleted(bookId: Long): Int

    // 账户余额跨账本汇总。只读计算需要的列，避免为每一笔反序列化标签、成员和图片。
    @Query("SELECT detailType, accountId, account2Id, amount, accountAmount, accountAmount2 " +
        "FROM detail WHERE bookId = :bookId AND isDelete = 0 AND isPre = 0 " +
        "AND time >= 0 AND time < 9223372036854775807 ORDER BY time DESC, id DESC")
    suspend fun balanceEntries(bookId: Long): List<BalanceEntry>

    // 待报销、信用卡账期和年费需要原始明细，包括关联退款的原单。
    @Query("""
        WITH credit AS (SELECT id FROM account WHERE type = :creditType AND isDelete = 0)
        SELECT * FROM detail WHERE bookId = :bookId AND isDelete = 0
        AND time >= 0 AND time < 9223372036854775807 AND (
            (detailType = 0 AND bx = 1 AND isPre = 0)
            OR accountId IN (SELECT id FROM credit) OR account2Id IN (SELECT id FROM credit)
        ) ORDER BY time DESC, id DESC
    """)
    suspend fun accountExtras(bookId: Long, creditType: Int?): List<DetailEntity>

    /** 跨账本区间查询（报表「全部账本 / 合并统计」用，原版 h3.b.a(query, long[] books)）。 */
    @Query("SELECT * FROM detail WHERE bookId IN (:bookIds) AND isDelete = 0 AND time >= :start AND time < :end ORDER BY time DESC, id DESC")
    suspend fun listRangeBooks(bookIds: List<Long>, start: Long, end: Long): List<DetailEntity>

    @Query("SELECT COUNT(*) FROM detail WHERE bookId = :bookId AND isDelete = 0")
    suspend fun count(bookId: Long): Long

    @Query("SELECT COUNT(*) FROM detail WHERE accountId = :accountId OR account2Id = :accountId OR refundAccountId = :accountId")
    suspend fun countByAccount(accountId: Long): Long

    @Query("SELECT COUNT(*) FROM detail WHERE bookId = :bookId AND isDelete = 0 AND time >= :start AND time < :end")
    suspend fun countRange(bookId: Long, start: Long, end: Long): Long

    @Query("SELECT COUNT(*) FROM detail WHERE linkId = :linkId AND isDelete = 0")
    suspend fun countByLink(linkId: Long): Long

    /** 关联组里的全部明细（原版 DetailLinkActivity 用 DetailLinkEntity 关联明细，跨账本）。 */
    @Query("SELECT * FROM detail WHERE linkId = :linkId AND isDelete = 0 ORDER BY time DESC, id DESC")
    suspend fun listByLink(linkId: Long): List<DetailEntity>

    /** 退款子明细（原版 c3.q.A(detailId,false)）：detailType=4, from=5, cycleId=主明细, isPre=false, time/id 升序。 */
    @Query("SELECT * FROM detail WHERE `from` = 5 AND cycleId = :cycleId AND isDelete = 0 AND isPre = 0 " +
        "AND (detailType = 4 OR (:includeDiff = 1 AND currencyRate = -4)) ORDER BY time ASC, id ASC")
    suspend fun listRefundChildren(cycleId: Long, includeDiff: Boolean = false): List<DetailEntity>

    /** 上次用过的同类衍生行（currencyRate 标记位：-1 手续费/补贴、-2 利息），用于复用分类。 */
    @Query(
        "SELECT * FROM detail WHERE bookId = :bookId AND isDelete = 0 AND currencyRate = :mark AND detailType = :detailType " +
            "ORDER BY time DESC, id DESC LIMIT 1"
    )
    suspend fun lastByMark(bookId: Long, mark: Float, detailType: Int): DetailEntity?

    /**
     * 最近一条「报销差额」明细的分类来源（原版 BxConfirmViewModel.java:197-215：
     * QueryBuilder 按 detailType + accountBookId + currencyRate == -3 取 time 倒序第一条）。
     * 差额明细只有在「非同分类」时才会打 -3 标记，所以这里拿到的就是上次用过的差额分类。
     * 刻意不过滤 isDelete：原版 QueryBuilder 没有 isDelete 条件，而撤销报销会软删差额行，
     * 加了过滤反而拿不到「上次用过的分类」。
     */
    @Query(
        "SELECT * FROM detail WHERE currencyRate = -3.0 AND detailType = :detailType " +
            "AND bookId = :bookId ORDER BY time DESC, id DESC LIMIT 1"
    )
    suspend fun lastBxDiff(bookId: Long, detailType: Int): DetailEntity?

    /** 最近一笔「报销款」收入明细（bx=2、收入、未删除、未预收），用于报销确认页默认账户（原版 BxConfirmViewModel）。 */
    @Query(
        "SELECT * FROM detail WHERE bookId = :bookId AND isDelete = 0 AND isPre = 0 AND bx = 2 " +
            "AND detailType = 1 ORDER BY time DESC, id DESC LIMIT 1"
    )
    suspend fun lastBxIncome(bookId: Long): DetailEntity?

    @Query("SELECT MAX(time) FROM detail WHERE accountId = :accountId AND isDelete = 0")
    suspend fun latestTimeOfAccount(accountId: Long): Long?

    /** 待报销笔数（原版 t3/d.java:94-103：未删除、非预收预支、支出、bx=1、当前账本）。 */
    @Query(
        "SELECT COUNT(*) FROM detail WHERE bookId = :bookId AND isDelete = 0 AND isPre = 0 " +
            "AND detailType = 0 AND bx = 1"
    )
    suspend fun countBxWait(bookId: Long): Long

    /** 应收/应付笔数（原版 t3/i.java:35-42 / t3/j.java:34-41：未删除、isPre=1、按收支区分）。 */
    @Query("SELECT COUNT(*) FROM detail WHERE bookId = :bookId AND isDelete = 0 AND isPre = 1 AND detailType = :type")
    suspend fun countPre(bookId: Long, type: Int): Long

    @Query("SELECT SUM(amount) FROM detail WHERE bookId = :bookId AND isDelete = 0 AND detailType = :type AND time >= :start AND time < :end AND isNotInclude = 0")
    suspend fun sumAmount(bookId: Long, type: Int, start: Long, end: Long): Double?

    // 改名回写：原版明细通过 ToOne 关联实时读分类/商家名称（DetailEntity.A()），
    // 本工程明细里存了冗余名称，改名时必须同步刷新，否则旧明细还显示旧名字。
    @Query("UPDATE detail SET typeName = :name WHERE typeId = :typeId")
    suspend fun updateTypeName(typeId: Long, name: String)

    @Query("UPDATE detail SET itemTypeName = :name WHERE itemTypeId = :itemTypeId")
    suspend fun updateItemTypeName(itemTypeId: Long, name: String)

    /**
     * 二级分类「换所属大类」时回写明细的大类冗余字段（原版 h5/a.java:33-62 同时写 typeName 与
     * itemTypeName；本工程换组只改子分类实体，不刷这里的话旧明细还挂着上一个大类）。
     */
    @Query("UPDATE detail SET typeId = :typeId, typeName = :typeName WHERE itemTypeId = :itemTypeId")
    suspend fun updateItemTypeParent(itemTypeId: Long, typeId: Long, typeName: String)

    @Query("UPDATE detail SET shopName = :name WHERE shopId = :shopId")
    suspend fun updateShopName(shopId: Long, name: String)

    /**
     * 「重置类别」把旧二级分类上的明细迁移到新分类（原版 TypeManageViewModel.resetType →
     * a4.d case4：明细的 typeId/itemTypeId 与两个冗余名称一起换成新分类）。
     */
    @Query(
        "UPDATE detail SET typeId = :typeId, itemTypeId = :itemTypeId, typeName = :typeName, " +
            "itemTypeName = :itemTypeName, lastUpdateTime = :time " +
            "WHERE isDelete = 0 AND bookId = :bookId AND itemTypeId = :oldSubId"
    )
    suspend fun remapItemType(
        bookId: Long,
        oldSubId: Long,
        typeId: Long,
        itemTypeId: Long,
        typeName: String,
        itemTypeName: String,
        time: Long
    )

    /** 某账本全部未删除明细（管理页「查看明细」「转移明细」用，原版按 bookId + 条件查出后逐条改）。 */
    @Query("SELECT * FROM detail WHERE bookId = :bookId AND isDelete = 0")
    suspend fun listAlive(bookId: Long): List<DetailEntity>

    /** 某账本全部明细（含回收站里的软删行），改本位币后重算历史金额用（原版 n4.a 取全库明细）。 */
    @Query("SELECT * FROM detail WHERE bookId = :bookId")
    suspend fun listByBook(bookId: Long): List<DetailEntity>

    /** 商家转移明细：原版 a4.d case2 直接改明细的 shopId/shopName。 */
    @Query("UPDATE detail SET shopId = :toId, shopName = :toName WHERE bookId = :bookId AND isDelete = 0 AND shopId = :fromId")
    suspend fun updateShopTarget(bookId: Long, fromId: Long, toId: Long, toName: String)

    @Update
    suspend fun updateAll(list: List<DetailEntity>)

    @Query("SELECT * FROM detail WHERE isDelete = 0 AND tagIds LIKE :like")
    suspend fun listByTagLike(like: String): List<DetailEntity>

    @Query("UPDATE detail SET isDelete = 1, lastUpdateTime = :time WHERE id = :id")
    suspend fun softDelete(id: Long, time: Long)

    @Query("UPDATE detail SET isDelete = 1, lastUpdateTime = :time WHERE bookId = :bookId")
    suspend fun softDeleteAll(bookId: Long, time: Long)

    @Query("DELETE FROM detail WHERE isDelete = 1 AND lastUpdateTime < :before")
    suspend fun purgeDeleted(before: Long): Int

    @Query("SELECT * FROM detail WHERE bookId = :bookId AND isDelete = 1 ORDER BY lastUpdateTime DESC")
    fun observeRecycleBin(bookId: Long): Flow<List<DetailEntity>>

    @Query("UPDATE detail SET isDelete = 0 WHERE id = :id")
    suspend fun restore(id: Long)

    @Query("DELETE FROM detail WHERE id = :id")
    suspend fun deleteForever(id: Long)

    /** 历史备注（去重，最近优先），用于记一笔页「显示历史备注」。 */
    @Query(
        "SELECT DISTINCT remark FROM detail WHERE isDelete = 0 AND remark IS NOT NULL AND remark != '' " +
            "ORDER BY time DESC LIMIT 60"
    )
    suspend fun recentRemarks(): List<String>

    @Query("""
        SELECT * FROM detail WHERE bookId IN (:bookIds) AND isDelete = 0 AND time >= :start AND time < :end
        AND (remark LIKE :kw OR typeName LIKE :kw OR itemTypeName LIKE :kw
             OR shopName LIKE :kw OR amount LIKE :kw OR amount = :exactAmount OR tagName LIKE :kw)
        ORDER BY time DESC, id DESC LIMIT 500
    """)
    suspend fun search(bookIds: List<Long>, kw: String, exactAmount: Double?, start: Long, end: Long): List<DetailEntity>
}
