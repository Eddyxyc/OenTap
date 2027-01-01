package com.oentap.ledger.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/** 账户余额调整对话框的默认勾选状态。 */
@Entity(tableName = "account_balance_edit")
data class AccountBalanceEditEntity(
    @PrimaryKey var accountId: Long = 0,
    var isCheck: Boolean = false
)
