package com.spozebra.zebrarfidsledsample.rfid

data class Product(
    val epc: String,
    val name: String,
    val price: Double,
    val taxRate: Double,
    val reference: String,
    val imageUrl: String = ""
)