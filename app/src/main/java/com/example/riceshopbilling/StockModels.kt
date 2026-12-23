package com.example.riceshopbilling

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A place that holds stock: the Shop (id 1, always present) or a godown.
 */
@Entity(tableName = "godowns")
data class Godown(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val name: String,
    val isShop: Boolean = false
)

/**
 * Whole bags of one product, of one bag size, in one place.
 * Example: Ponni, 25 kg bags, Godown 1 -> 12 bags.
 */
@Entity(
    tableName = "bag_stock",
    indices = [Index(value = ["productId", "locationId", "bagSize"], unique = true)]
)
data class BagStock(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val productId: Int,
    val locationId: Int,
    val bagSize: Int,     // kg in one bag
    val bags: Int
)

/**
 * Loose rice (sold by the kg). Kept only in the Shop, one row per product.
 */
@Entity(tableName = "loose_stock")
data class LooseStock(
    @PrimaryKey val productId: Int,
    val kg: Double
)