package com.example.riceshopbilling

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query

/** Money a credit customer paid back. A customer is identified by phone number. */
@Entity(tableName = "credit_payments")
data class CreditPayment(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val customerPhone: String,
    val customerName: String,
    val amount: Double,
    val note: String = "",
    val date: Long,
    val dateString: String        // yyyy-MM-dd
)

/** One customer's total (billed or paid), as returned by the queries below. */
data class CustomerAmount(
    val phone: String,
    val name: String,
    val amount: Double
)

/** A customer seen on an earlier bill (name, phone, address from the latest bill). */
data class SavedCustomer(
    val phone: String,
    val name: String,
    val address: String,
    val lastDate: Long
)

@Dao
interface CreditDao {

    /** Everyone who gave a phone number on a bill, newest first. Feeds the customer search box. */
    @Query(
        "SELECT customerPhone AS phone, customerName AS name, customerAddress AS address, MAX(date) AS lastDate " +
                "FROM bills WHERE customerPhone != '' GROUP BY customerPhone ORDER BY lastDate DESC"
    )
    suspend fun savedCustomers(): List<SavedCustomer>


    @Insert
    suspend fun insertPayment(payment: CreditPayment): Long

    /** What each credit customer has been billed in total. */
    @Query(
        "SELECT customerPhone AS phone, MAX(customerName) AS name, SUM(total) AS amount " +
                "FROM bills WHERE paymentType = 'CREDIT' GROUP BY customerPhone"
    )
    suspend fun billedByCustomer(): List<CustomerAmount>

    /** What each credit customer has paid back in total. */
    @Query(
        "SELECT customerPhone AS phone, MAX(customerName) AS name, SUM(amount) AS amount " +
                "FROM credit_payments GROUP BY customerPhone"
    )
    suspend fun paidByCustomer(): List<CustomerAmount>

    @Query("SELECT COALESCE(SUM(total), 0) FROM bills WHERE paymentType = 'CREDIT' AND customerPhone = :phone")
    suspend fun billedTo(phone: String): Double

    @Query("SELECT COALESCE(SUM(amount), 0) FROM credit_payments WHERE customerPhone = :phone")
    suspend fun paidBy(phone: String): Double

    @Query("SELECT * FROM bills WHERE paymentType = 'CREDIT' AND customerPhone = :phone ORDER BY date DESC")
    suspend fun creditBillsFor(phone: String): List<Bill>

    @Query("SELECT * FROM credit_payments WHERE customerPhone = :phone ORDER BY date DESC")
    suspend fun paymentsFor(phone: String): List<CreditPayment>

    /** Credit money collected on one day (for the daily report). */
    @Query("SELECT COALESCE(SUM(amount), 0) FROM credit_payments WHERE dateString = :dateString")
    suspend fun collectedOn(dateString: String): Double
}