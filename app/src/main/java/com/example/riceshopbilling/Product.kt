package com.example.riceshopbilling

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.ColumnInfo   // add this import

@Entity(tableName = "products")
data class Product(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val name: String,
    val price: Double,
    @ColumnInfo(defaultValue = "0") val stockKg: Double = 0.0   // add
)
