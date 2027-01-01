package com.oentap.ledger.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.oentap.ledger.data.entity.BudgetItemEntity
import com.oentap.ledger.data.entity.BudgetGroupEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BudgetDao {

    @Insert
    suspend fun insert(entity: BudgetItemEntity): Long

    @Update
    suspend fun update(entity: BudgetItemEntity)

    @Query("SELECT * FROM budget_item WHERE bookId = :bookId ORDER BY \"order\", id")
    suspend fun list(bookId: Long): List<BudgetItemEntity>

    /** 供整库备份使用：不需要依赖账本列表，包含已删除账本里的预算。 */
    @Query("SELECT * FROM budget_item ORDER BY bookId, \"order\", id")
    suspend fun all(): List<BudgetItemEntity>

    @Query("SELECT * FROM budget_item WHERE bookId = :bookId ORDER BY \"order\", id")
    fun observe(bookId: Long): Flow<List<BudgetItemEntity>>

    @Query("SELECT * FROM budget_item WHERE id = :id")
    suspend fun find(id: Long): BudgetItemEntity?

    @Query("DELETE FROM budget_item WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface BudgetGroupDao {

    @Insert
    suspend fun insert(entity: BudgetGroupEntity): Long

    @Update
    suspend fun update(entity: BudgetGroupEntity)

    @Query("SELECT * FROM budget_group WHERE bookId = :bookId AND isDelete = 0 ORDER BY \"order\", id")
    suspend fun list(bookId: Long): List<BudgetGroupEntity>

    @Query("SELECT * FROM budget_group WHERE id = :id")
    suspend fun find(id: Long): BudgetGroupEntity?

    @Query("SELECT * FROM budget_group WHERE bookId = :bookId AND name = :name LIMIT 1")
    suspend fun findByName(bookId: Long, name: String): BudgetGroupEntity?

    @Query("SELECT * FROM budget_group ORDER BY bookId, \"order\", id")
    suspend fun all(): List<BudgetGroupEntity>
}
