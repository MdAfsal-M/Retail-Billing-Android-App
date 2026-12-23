package com.example.riceshopbilling

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/** Net quantity of one stock line before a date (bags for BAG, kg for LOOSE). */
data class QtyRow(
    val productId: Int,
    val bucket: String,
    val bagSize: Int,
    val qty: Double
)

@Dao
interface StockDao {

    // ---------- ledger ----------

    @Insert
    suspend fun insertMovement(movement: StockMovement): Long

    @Query("SELECT * FROM stock_movements WHERE productId = :productId ORDER BY date DESC, id DESC LIMIT :limit")
    suspend fun movementsForProduct(productId: Int, limit: Int): List<StockMovement>

    @Query("SELECT * FROM stock_movements WHERE dateString = :dateString ORDER BY date DESC, id DESC")
    suspend fun movementsForDate(dateString: String): List<StockMovement>

    /** Net movement of every stock line on all days before [dateString]. */
    @Query(
        "SELECT productId, bucket, bagSize, " +
                "SUM(CASE WHEN bucket = 'BAG' THEN bags ELSE quantityKg END) AS qty " +
                "FROM stock_movements WHERE dateString < :dateString " +
                "GROUP BY productId, bucket, bagSize"
    )
    suspend fun stockBefore(dateString: String): List<QtyRow>

    /** Same as stockBefore, but for one place only (Shop or one godown). */
    @Query(
        "SELECT productId, bucket, bagSize, " +
                "SUM(CASE WHEN bucket = 'BAG' THEN bags ELSE quantityKg END) AS qty " +
                "FROM stock_movements WHERE dateString < :dateString AND locationId = :locationId " +
                "GROUP BY productId, bucket, bagSize"
    )
    suspend fun stockBeforeAt(dateString: String, locationId: Int): List<QtyRow>

    // ---------- godowns ----------

    @Query("SELECT * FROM godowns ORDER BY isShop DESC, name COLLATE NOCASE")
    suspend fun getGodowns(): List<Godown>

    @Insert
    suspend fun insertGodown(godown: Godown): Long

    @Query("UPDATE godowns SET name = :name WHERE id = :id")
    suspend fun renameGodown(id: Int, name: String)

    @Query("DELETE FROM godowns WHERE id = :id AND isShop = 0")
    suspend fun deleteGodown(id: Int)

    @Query("SELECT COALESCE(SUM(bags), 0) FROM bag_stock WHERE locationId = :id")
    suspend fun bagsInLocation(id: Int): Int

    // ---------- bag stock ----------

    @Query("SELECT * FROM bag_stock WHERE bags != 0")
    suspend fun allBagStock(): List<BagStock>

    @Query("SELECT bags FROM bag_stock WHERE productId = :productId AND locationId = :locationId AND bagSize = :bagSize")
    suspend fun bagsOf(productId: Int, locationId: Int, bagSize: Int): Int?

    /** Creates the row with 0 bags if it does not exist yet. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun ensureBagRow(row: BagStock): Long

    @Query("UPDATE bag_stock SET bags = bags + :delta WHERE productId = :productId AND locationId = :locationId AND bagSize = :bagSize")
    suspend fun addBags(productId: Int, locationId: Int, bagSize: Int, delta: Int)

    // ---------- loose stock ----------

    @Query("SELECT * FROM loose_stock")
    suspend fun allLoose(): List<LooseStock>

    @Query("SELECT kg FROM loose_stock WHERE productId = :productId")
    suspend fun looseOf(productId: Int): Double?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun ensureLoose(row: LooseStock): Long

    @Query("UPDATE loose_stock SET kg = kg + :delta WHERE productId = :productId")
    suspend fun addLoose(productId: Int, delta: Double)
}