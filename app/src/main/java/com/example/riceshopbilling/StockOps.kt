package com.example.riceshopbilling

import androidx.room.withTransaction
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Every stock change goes through here. Each function changes the stock
 * AND writes the ledger line inside one transaction, so the two can never
 * disagree. They return null on success, or a message to show the user.
 */
object StockOps {

    const val SHOP_ID = 1
    val BAG_SIZES = intArrayOf(5, 10, 25, 26, 30, 50)

    private fun day(now: Date): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(now)

    private fun bagMove(
        p: Product, type: String, locationId: Int, bagSize: Int, bags: Int,
        note: String, now: Date
    ) = StockMovement(
        productId = p.id, productName = p.name, type = type,
        quantityKg = (bags * bagSize).toDouble(), note = note,
        date = now.time, dateString = day(now),
        locationId = locationId, bagSize = bagSize, bags = bags,
        bucket = StockMovement.BUCKET_BAG
    )

    private fun looseMove(p: Product, type: String, kg: Double, note: String, now: Date) =
        StockMovement(
            productId = p.id, productName = p.name, type = type,
            quantityKg = kg, note = note,
            date = now.time, dateString = day(now),
            locationId = SHOP_ID, bagSize = 0, bags = 0,
            bucket = StockMovement.BUCKET_LOOSE
        )

    /** Bags arrive (from the mill) into a place. */
    suspend fun receiveBags(
        db: AppDatabase, product: Product, locationId: Int,
        bagSize: Int, bags: Int, note: String
    ): String? {
        if (bags <= 0) return "Enter the number of bags"
        return db.withTransaction<String?> {
            val dao = db.stockDao()
            dao.ensureBagRow(BagStock(productId = product.id, locationId = locationId, bagSize = bagSize, bags = 0))
            dao.addBags(product.id, locationId, bagSize, bags)
            dao.insertMovement(bagMove(product, StockMovement.TYPE_RECEIVE, locationId, bagSize, bags, note, Date()))
            null
        }
    }

    /** Move bags from one place to another. */
    suspend fun transferBags(
        db: AppDatabase, product: Product, fromId: Int, toId: Int,
        bagSize: Int, bags: Int, note: String
    ): String? {
        if (bags <= 0) return "Enter the number of bags"
        if (fromId == toId) return "Choose two different places"
        return db.withTransaction<String?> {
            val dao = db.stockDao()
            val have = dao.bagsOf(product.id, fromId, bagSize) ?: 0
            if (have < bags) return@withTransaction "Only $have bags of $bagSize kg there"
            val now = Date()
            dao.addBags(product.id, fromId, bagSize, -bags)
            dao.ensureBagRow(BagStock(productId = product.id, locationId = toId, bagSize = bagSize, bags = 0))
            dao.addBags(product.id, toId, bagSize, bags)
            dao.insertMovement(bagMove(product, StockMovement.TYPE_TRANSFER_OUT, fromId, bagSize, -bags, note, now))
            dao.insertMovement(bagMove(product, StockMovement.TYPE_TRANSFER_IN, toId, bagSize, bags, note, now))
            null
        }
    }

    /** Open bags: they leave the bag stock and become loose kg in the shop. */
    suspend fun openBags(
        db: AppDatabase, product: Product, locationId: Int,
        bagSize: Int, bags: Int, note: String
    ): String? {
        if (bags <= 0) return "Enter the number of bags"
        return db.withTransaction<String?> {
            val dao = db.stockDao()
            val have = dao.bagsOf(product.id, locationId, bagSize) ?: 0
            if (have < bags) return@withTransaction "Only $have bags of $bagSize kg there"
            val now = Date()
            val kg = (bags * bagSize).toDouble()
            dao.addBags(product.id, locationId, bagSize, -bags)
            dao.ensureLoose(LooseStock(product.id, 0.0))
            dao.addLoose(product.id, kg)
            dao.insertMovement(bagMove(product, StockMovement.TYPE_OPEN, locationId, bagSize, -bags, note, now))
            dao.insertMovement(looseMove(product, StockMovement.TYPE_OPEN, kg, note, now))
            null
        }
    }

    /** Stock taking: set the bag count to what you actually counted. */
    suspend fun setBagCount(
        db: AppDatabase, product: Product, locationId: Int,
        bagSize: Int, counted: Int, note: String
    ): String? {
        if (counted < 0) return "Count cannot be negative"
        return db.withTransaction<String?> {
            val dao = db.stockDao()
            val have = dao.bagsOf(product.id, locationId, bagSize) ?: 0
            val delta = counted - have
            if (delta == 0) return@withTransaction "Already $have bags"
            dao.ensureBagRow(BagStock(productId = product.id, locationId = locationId, bagSize = bagSize, bags = 0))
            dao.addBags(product.id, locationId, bagSize, delta)
            dao.insertMovement(
                bagMove(product, StockMovement.TYPE_ADJUST, locationId, bagSize, delta,
                    if (note.isBlank()) "Stock taking" else note, Date())
            )
            null
        }
    }

    /**
     * Saves a printed bill and takes its items out of stock, in ONE transaction:
     * either the bill and all its stock movements are saved, or none are.
     *
     * Bag items come off the chosen godown's bags; kg items come off loose stock.
     * Stock is checked when the item is added to the bill, so this never blocks a
     * bill that has already been printed (it can go below zero if you chose
     * "Sell anyway").
     */
    suspend fun saveBillWithStock(db: AppDatabase, bill: Bill, items: List<BillItem>) {
        db.withTransaction {
            val dao = db.stockDao()
            val billId = db.billDao().insertBill(bill).toInt()
            val note = "Bill #${bill.billNumber}"

            for (item in items) {
                val pid = item.productId ?: continue

                if (item.unit == "bag") {
                    val size = (item.bagSize ?: continue).toInt()
                    if (size <= 0) continue
                    val bags = Math.round(item.quantity / size).toInt()
                    if (bags <= 0) continue
                    val loc = item.locationId ?: SHOP_ID

                    dao.ensureBagRow(BagStock(productId = pid, locationId = loc, bagSize = size, bags = 0))
                    dao.addBags(pid, loc, size, -bags)
                    dao.insertMovement(
                        StockMovement(
                            productId = pid, productName = item.productName,
                            type = StockMovement.TYPE_SALE,
                            quantityKg = -(bags * size).toDouble(),
                            note = note, billId = billId,
                            date = bill.date, dateString = bill.dateString,
                            locationId = loc, bagSize = size, bags = -bags,
                            bucket = StockMovement.BUCKET_BAG
                        )
                    )
                } else {
                    val kg = item.quantity
                    if (kg <= 0) continue
                    dao.ensureLoose(LooseStock(pid, 0.0))
                    dao.addLoose(pid, -kg)
                    dao.insertMovement(
                        StockMovement(
                            productId = pid, productName = item.productName,
                            type = StockMovement.TYPE_SALE,
                            quantityKg = -kg,
                            note = note, billId = billId,
                            date = bill.date, dateString = bill.dateString,
                            locationId = SHOP_ID, bagSize = 0, bags = 0,
                            bucket = StockMovement.BUCKET_LOOSE
                        )
                    )
                }
            }
        }
    }

    /** Stock taking for loose rice: set the loose kg to what you measured. */
    suspend fun setLoose(
        db: AppDatabase, product: Product, counted: Double, note: String
    ): String? {
        if (counted < 0) return "Quantity cannot be negative"
        return db.withTransaction<String?> {
            val dao = db.stockDao()
            val have = dao.looseOf(product.id) ?: 0.0
            val delta = counted - have
            if (kotlin.math.abs(delta) < 0.0001) return@withTransaction "Already %.2f kg".format(have)
            dao.ensureLoose(LooseStock(product.id, 0.0))
            dao.addLoose(product.id, delta)
            dao.insertMovement(
                looseMove(product, StockMovement.TYPE_ADJUST, delta,
                    if (note.isBlank()) "Stock taking" else note, Date())
            )
            null
        }
    }
}