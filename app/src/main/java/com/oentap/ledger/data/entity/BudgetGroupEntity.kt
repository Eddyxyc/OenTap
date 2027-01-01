package com.oentap.ledger.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** 预算分组（小星 `BudgetGroupEntity`）。 */
@Entity(tableName = "budget_group", indices = [Index("bookId")])
data class BudgetGroupEntity(
    @PrimaryKey(autoGenerate = true) var id: Long = 0,
    var bookId: Long = 0,
    var name: String = "",
    var isDelete: Boolean = false,
    var order: Long = 0
)
