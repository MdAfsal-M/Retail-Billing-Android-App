package com.example.riceshopbilling

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query

@Dao
interface BillDao {
    @Insert
    suspend fun insertBill(bill: Bill): Long   // was: Unit

    @Query("SELECT * FROM bills ORDER BY date DESC")
    suspend fun getAllBills(): List<Bill>

    @Query("SELECT * FROM bills WHERE dateString = :dateString ORDER BY billNumber DESC")
    suspend fun getBillsByDate(dateString: String): List<Bill>

    @Query("SELECT SUM(total) FROM bills WHERE dateString = :dateString")
    suspend fun getTotalSalesByDate(dateString: String): Double?

    @Query("SELECT * FROM bills WHERE id = :billId")
    suspend fun getBillById(billId: Int): Bill?

    @Delete
    suspend fun deleteBill(bill: Bill)

    @Query("DELETE FROM bills WHERE dateString = :dateString")
    suspend fun deleteBillsByDate(dateString: String)
}