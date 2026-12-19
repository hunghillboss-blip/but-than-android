package com.butthan.sothuchi.model

enum class TxType {
    EXPENSE,
    INCOME
}

data class ExpenseItem(
    val type: TxType,
    val amount: Long,
    val category: String,
    val note: String
)

data class HistoryRecord(
    val timestampMillis: Long,
    val type: TxType,
    val amount: Long,
    val category: String,
    val note: String,
    val status: String
)
