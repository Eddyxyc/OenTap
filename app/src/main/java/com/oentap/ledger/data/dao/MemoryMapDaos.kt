package com.oentap.ledger.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.oentap.ledger.data.entity.AccountBalanceEditEntity
import com.oentap.ledger.data.entity.ItemTypeShopMapEntity

@Dao
interface ItemTypeShopMapDao {
    @Query("SELECT * FROM item_type_shop_map WHERE itemTypeId = :itemTypeId")
    suspend fun find(itemTypeId: Long): ItemTypeShopMapEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: ItemTypeShopMapEntity)

    @Query("DELETE FROM item_type_shop_map WHERE itemTypeId = :itemTypeId")
    suspend fun delete(itemTypeId: Long)

    @Query("SELECT * FROM item_type_shop_map")
    suspend fun all(): List<ItemTypeShopMapEntity>
}

@Dao
interface AccountBalanceEditDao {
    @Query("SELECT * FROM account_balance_edit WHERE accountId = :accountId")
    suspend fun find(accountId: Long): AccountBalanceEditEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: AccountBalanceEditEntity)

    @Query("SELECT * FROM account_balance_edit ORDER BY accountId")
    suspend fun all(): List<AccountBalanceEditEntity>
}
