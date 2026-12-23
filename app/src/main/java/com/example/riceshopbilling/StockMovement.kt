package com.example.riceshopbilling

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One line of stock history (the ledger).
 *
 * There are two kinds of stock, told apart by [bucket]:
 *   BUCKET_BAG   -> whole bags.  [bags] is signed, [bagSize] says which bag,
 *                   [locationId] says where. quantityKg = bags x bagSize.
 *   BUCKET_LOOSE -> loose kg in the shop. [quantityKg] is signed.
 *
 * Signed means: + stock came in, - stock went out.
 * The daily report is built entirely from these rows.
 */
@Entity(tableName = "stock_movements")
data class StockMovement(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val productId: Int,
    val productName: String,
    val type: String,
    val quantityKg: Double,
    val note: String = "",
    val billId: Int = 0,
    val date: Long,
    val dateString: String,        // yyyy-MM-dd
    @ColumnInfo(defaultValue = "1") val locationId: Int = 1,
    @ColumnInfo(defaultValue = "0") val bagSize: Int = 0,
    @ColumnInfo(defaultValue = "0") val bags: Int = 0,
    @ColumnInfo(defaultValue = "'LOOSE'") val bucket: String = "LOOSE"
) {
    companion object {
        const val TYPE_RECEIVE = "RECEIVE"          // stock added
        const val TYPE_SALE = "SALE"                // taken out by a bill
        const val TYPE_ADJUST = "ADJUST"            // correction (stock taking)
        const val TYPE_TRANSFER_OUT = "TRANSFER_OUT"
        const val TYPE_TRANSFER_IN = "TRANSFER_IN"
        const val TYPE_OPEN = "OPEN"                // bags opened into loose rice

        const val BUCKET_BAG = "BAG"
        const val BUCKET_LOOSE = "LOOSE"
    }
}