package com.example.riceshopbilling

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "bills")
data class Bill(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val billNumber: Int,
    val date: Long,
    val dateString: String,
    val total: Double,
    val subtotal: Double,
    val tax: Double,
    val discount: Double,
    val itemsJson: String,
    val bagItemsJson: String? = null,
    /** "CASH" or "CREDIT" */
    @ColumnInfo(defaultValue = "'CASH'") val paymentType: String = "CASH",
    @ColumnInfo(defaultValue = "''") val customerName: String = "",
    @ColumnInfo(defaultValue = "''") val customerPhone: String = "",
    @ColumnInfo(defaultValue = "''") val customerAddress: String = ""
) {
    companion object {
        const val PAYMENT_CASH = "CASH"
        const val PAYMENT_CREDIT = "CREDIT"
    }
}