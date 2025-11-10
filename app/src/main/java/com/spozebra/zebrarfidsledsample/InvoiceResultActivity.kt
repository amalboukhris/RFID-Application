package com.spozebra.zebrarfidsledsample

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.spozebra.zebrarfidsledsample.auth.LoginActivity
import com.spozebra.zebrarfidsledsample.config.ApiConfig
import com.spozebra.zebrarfidsledsample.rfid.Product
import com.zebra.sdk.comm.BluetoothConnection
import com.zebra.sdk.printer.PrinterStatus
import com.zebra.sdk.printer.ZebraPrinterFactory
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection

class InvoiceResultActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_INVOICE_RESULT = "extra_invoice_result"
        const val EXTRA_INVOICE_PRODUCTS = "invoiceProducts"
        const val ZEBRA_BT_MAC = "60:77:71:8C:59:75"
    }

    private var token: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_invoice_result)

        val sharedPreferences = getSharedPreferences(LoginActivity.PREFS_NAME, MODE_PRIVATE)
        token = sharedPreferences.getString(LoginActivity.KEY_ACCESS_TOKEN, null)

        val tvInvoiceResult = findViewById<TextView>(R.id.tvInvoiceResult)
        val btnClose = findViewById<MaterialButton>(R.id.btnClose)

        val invoiceResult = intent.getStringExtra(EXTRA_INVOICE_RESULT) ?: "Aucune donnée reçue."

        val displayText = try {
            val json = JSONObject(invoiceResult)
            val subTotal = json.optDouble("subTotal", 0.0)
            val tvaTotal = json.optDouble("tvaTotal", 0.0)
            val discount = json.optDouble("discount", 0.0)
            val total = json.optDouble("total", 0.0)

            """
            Sous-total : $subTotal DT
            TVA       : $tvaTotal DT
            Remise    : $discount DT
            Total     : $total DT
            """.trimIndent()
        } catch (e: Exception) {
            invoiceResult
        }

        tvInvoiceResult.text = displayText

        btnClose.setOnClickListener {
            val jsonStr = intent.getStringExtra(EXTRA_INVOICE_RESULT) ?: return@setOnClickListener
            val userId = intent.getIntExtra("userId", -1)

            val productsJsonStr = intent.getStringExtra(EXTRA_INVOICE_PRODUCTS) ?: "[]"
            val productsArray = JSONArray(productsJsonStr)

            val invoiceProducts = mutableListOf<Product>()
            for (i in 0 until productsArray.length()) {
                val obj = productsArray.getJSONObject(i)
                invoiceProducts.add(
                    Product(
                        epc = obj.getString("epc"),
                        name = obj.getString("name"),
                        price = obj.getDouble("price"),
                        taxRate = obj.getDouble("taxRate"),
                        reference = obj.getString("reference")
                    )
                )
            }

            if (token.isNullOrEmpty()) {
                Toast.makeText(this, "Token manquant, veuillez vous reconnecter", Toast.LENGTH_LONG).show()
                finish()
                return@setOnClickListener
            }

            Thread {
                try {
                    val tagIdsJsonArray = JSONArray()
                    invoiceProducts.forEach { tagIdsJsonArray.put(it.epc) }

                    val productsJson = JSONArray()
                    invoiceProducts.forEach { product ->
                        productsJson.put(JSONObject().apply {
                            put("epc", product.epc)
                            put("name", product.name)
                            put("price", product.price)
                            put("taxRate", product.taxRate)
                            put("reference", product.reference)
                        })
                    }

                    val invoiceJson = JSONObject().apply {
                        put("rfidTagIdList", tagIdsJsonArray)
                        put("products", productsJson)
                        put("subTotal", JSONObject(jsonStr).getDouble("subTotal"))
                        put("tvaTotal", JSONObject(jsonStr).getDouble("tvaTotal"))
                        put("discount", JSONObject(jsonStr).getDouble("discount"))
                        put("total", JSONObject(jsonStr).getDouble("total"))
                        put("userId", userId)
                    }

                    val url = ApiConfig.buildCompleteUrl(ApiConfig.INVOICES_ENDPOINT)
                    val connection = url.openConnection() as HttpURLConnection
                    connection.apply {
                        requestMethod = "POST"
                        setRequestProperty("Content-Type", ApiConfig.CONTENT_TYPE)
                        setRequestProperty("Authorization", "Bearer $token")
                        doOutput = true
                        connectTimeout = 10000
                        readTimeout = 10000
                    }

                    connection.outputStream.use {
                        it.write(invoiceJson.toString().toByteArray(Charsets.UTF_8))
                    }

                    val responseCode = connection.responseCode
                    val responseBody = if (responseCode in 200..299) {
                        connection.inputStream.bufferedReader().use { it.readText() }
                    } else {
                        connection.errorStream?.bufferedReader()?.use { it.readText() } ?: "Erreur inconnue"
                    }

                    runOnUiThread {
                        when {
                            responseCode in 200..299 -> {
                                Toast.makeText(this, "Facture envoyée !", Toast.LENGTH_LONG).show()
                                printInvoice(invoiceProducts, jsonStr)
                                setResult(RESULT_OK)
                                finish()
                            }
                            responseCode == 401 -> {
                                Toast.makeText(this, "Non autorisé. Veuillez vous reconnecter.", Toast.LENGTH_LONG).show()
                                startActivity(Intent(this, LoginActivity::class.java))
                                finish()
                            }
                            else -> {
                                Toast.makeText(this, "Erreur serveur: $responseCode\n$responseBody", Toast.LENGTH_LONG).show()
                            }
                        }
                    }

                } catch (e: Exception) {
                    runOnUiThread {
                        Toast.makeText(this, "Erreur: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
        }
    }

    private fun printInvoice(products: List<Product>, invoiceJsonStr: String) {
        Thread {
            var connection: BluetoothConnection? = null
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                    runOnUiThread {
                        Toast.makeText(this, "Permission Bluetooth manquante", Toast.LENGTH_LONG).show()
                    }
                    return@Thread
                }

                // Connexion
                var connected = false
                var attempts = 0
                while (!connected && attempts < 3) {
                    try {
                        connection = BluetoothConnection(ZEBRA_BT_MAC)
                        connection.open()
                        connected = true
                    } catch (e: Exception) {
                        attempts++
                        Thread.sleep(1000)
                    }
                }

                if (!connected || connection == null || !connection.isConnected) {
                    runOnUiThread {
                        Toast.makeText(this, "Impossible de se connecter à l’imprimante ❌", Toast.LENGTH_LONG).show()
                    }
                    return@Thread
                }

                val json = JSONObject(invoiceJsonStr)
                val subTotal = json.optDouble("subTotal")
                val tvaTotal = json.optDouble("tvaTotal")
                val discount = json.optDouble("discount")
                val total = json.optDouble("total")

                val sb = StringBuilder()
                sb.appendLine("! 0 200 200 ${products.size * 25 + 300} 1")
                sb.appendLine("TEXT 7 0 30 30 -------- FACTURE --------")
                var y = 50
                products.forEach {
                    sb.appendLine("TEXT 7 0 30 $y ${it.name}  : ${it.price} DT")
                    y += 25
                }
                sb.appendLine("TEXT 7 0 30 $y ------------------------")
                y += 25
                sb.appendLine("TEXT 7 0 30 $y Sous-total : $subTotal DT")
                y += 25
                sb.appendLine("TEXT 7 0 30 $y TVA       : $tvaTotal DT")
                y += 25
                sb.appendLine("TEXT 7 0 30 $y Remise    : $discount DT")
                y += 25
                sb.appendLine("TEXT 7 0 30 $y ------------------------")
                y += 25
                sb.appendLine("TEXT 7 0 30 $y Total     : $total DT")
                y += 25
                sb.appendLine("TEXT 7 0 30 $y ------------------------")
                sb.appendLine("FORM")
                sb.appendLine("PRINT")

                connection.write(sb.toString().toByteArray(Charsets.UTF_8))

                runOnUiThread {
                    Toast.makeText(this, "Facture imprimée ✅", Toast.LENGTH_LONG).show()
                }

            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Erreur impression: ${e.message}", Toast.LENGTH_LONG).show()
                }
            } finally {
                try { connection?.close() } catch (_: Exception) {}
            }
        }.start()
    }
}
