package com.oentap.ledger.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/** 类别到商家的记忆（小星 `ItemTypeShopMapEntity`）。 */
@Entity(tableName = "item_type_shop_map")
data class ItemTypeShopMapEntity(
    /** 小星表的 id 就是二级分类 id。 */
    @PrimaryKey var itemTypeId: Long = 0,
    var shopId: Long = 0
)
