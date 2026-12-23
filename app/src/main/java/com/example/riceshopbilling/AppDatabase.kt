package com.example.riceshopbilling

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        Product::class, Bill::class, StockMovement::class,
        Godown::class, BagStock::class, LooseStock::class,
        CreditPayment::class
    ],
    version = 6,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun productDao(): ProductDao
    abstract fun billDao(): BillDao
    abstract fun stockDao(): StockDao
    abstract fun creditDao(): CreditDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        /** v3 -> v4: adds the godown quantity and the stock movement ledger. */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE products ADD COLUMN stockKg REAL NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS stock_movements (" +
                            "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "productId INTEGER NOT NULL, " +
                            "productName TEXT NOT NULL, " +
                            "type TEXT NOT NULL, " +
                            "quantityKg REAL NOT NULL, " +
                            "note TEXT NOT NULL, " +
                            "billId INTEGER NOT NULL, " +
                            "date INTEGER NOT NULL, " +
                            "dateString TEXT NOT NULL)"
                )
            }
        }

        /**
         * v4 -> v5: godowns, bag stock and loose stock.
         *
         * Only adds things; nothing is deleted. Whatever kg you had in the
         * old single stock figure becomes loose stock, and the Shop (id 1)
         * is created. Old ledger rows stay valid as loose-kg history.
         */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS godowns (" +
                            "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "name TEXT NOT NULL, " +
                            "isShop INTEGER NOT NULL)"
                )
                db.execSQL("INSERT INTO godowns (id, name, isShop) VALUES (1, 'Shop', 1)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS bag_stock (" +
                            "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "productId INTEGER NOT NULL, " +
                            "locationId INTEGER NOT NULL, " +
                            "bagSize INTEGER NOT NULL, " +
                            "bags INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                            "index_bag_stock_productId_locationId_bagSize " +
                            "ON bag_stock (productId, locationId, bagSize)"
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS loose_stock (" +
                            "productId INTEGER PRIMARY KEY NOT NULL, " +
                            "kg REAL NOT NULL)"
                )
                db.execSQL(
                    "INSERT INTO loose_stock (productId, kg) " +
                            "SELECT id, stockKg FROM products WHERE stockKg != 0"
                )

                db.execSQL("ALTER TABLE stock_movements ADD COLUMN locationId INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE stock_movements ADD COLUMN bagSize INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE stock_movements ADD COLUMN bags INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE stock_movements ADD COLUMN bucket TEXT NOT NULL DEFAULT 'LOOSE'")
            }
        }

        /**
         * v5 -> v6: credit billing. Bills get a payment type and optional customer
         * details (existing bills become CASH), and credit payments get a table.
         */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE bills ADD COLUMN paymentType TEXT NOT NULL DEFAULT 'CASH'")
                db.execSQL("ALTER TABLE bills ADD COLUMN customerName TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE bills ADD COLUMN customerPhone TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE bills ADD COLUMN customerAddress TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS credit_payments (" +
                            "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "customerPhone TEXT NOT NULL, " +
                            "customerName TEXT NOT NULL, " +
                            "amount REAL NOT NULL, " +
                            "note TEXT NOT NULL, " +
                            "date INTEGER NOT NULL, " +
                            "dateString TEXT NOT NULL)"
                )
            }
        }

        /** Fresh installs skip the migrations, so the Shop is created here. */
        private val seedShop = object : RoomDatabase.Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("INSERT INTO godowns (id, name, isShop) VALUES (1, 'Shop', 1)")
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "rice_shop_db"
                )
                    .addMigrations(MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                    .addCallback(seedShop)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}