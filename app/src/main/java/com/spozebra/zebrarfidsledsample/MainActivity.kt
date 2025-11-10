package com.spozebra.zebrarfidsledsample

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.bumptech.glide.Glide
import com.spozebra.zebrarfidsledsample.auth.LoginActivity
import com.spozebra.zebrarfidsledsample.barcode.TerminalScanDWInterface
import com.spozebra.zebrarfidsledsample.config.ApiConfig
import com.spozebra.zebrarfidsledsample.rfid.IRFIDReaderListener
import com.spozebra.zebrarfidsledsample.rfid.Product
import com.spozebra.zebrarfidsledsample.rfid.RFIDReaderInterface
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.util.Collections

class MainActivity : AppCompatActivity(), IRFIDReaderListener {

    private val BLUETOOTH_PERMISSION_REQUEST_CODE = 100

    private lateinit var progressBar: ProgressBar
    private lateinit var textViewTotalProducts: TextView
    private lateinit var textViewTotalTags: TextView

    private lateinit var containerProducts: LinearLayout
    private lateinit var scrollViewProducts: ScrollView

    private var scanConnectionMode = ScanConnectionEnum.SledScan
    private var isDWRegistered = false

    // Variables pour la gestion des scans rapides
    private val productsList = Collections.synchronizedList(mutableListOf<Product>())
    private val tagsList = Collections.synchronizedList(mutableListOf<String>())
    private var token: String? = null
    private var lastTagProcessTime = 0L
    private val TAG_DEBOUNCE_DELAY = 500 // milliseconds
    private var isFetching = false
    private val pendingTags = Collections.synchronizedList(mutableListOf<String>())
    private val hexPattern = Regex("""\b[0-9A-Fa-f]{16,24}\b""")

    private val dataWedgeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == "com.spozebra.zebrarfidsledsample.ACTION") {
                val decodedData = intent.getStringExtra("com.symbol.datawedge.data_string")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val sharedPreferences = getSharedPreferences(LoginActivity.PREFS_NAME, MODE_PRIVATE)
        token = sharedPreferences.getString(LoginActivity.KEY_ACCESS_TOKEN, null)

        if (token.isNullOrEmpty()) {
            Toast.makeText(this, "Veuillez vous connecter", Toast.LENGTH_LONG).show()
            val intent = Intent(this, LoginActivity::class.java)
            intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            startActivity(intent)
            finish()
            return
        }

        setContentView(R.layout.activity_main)

        containerProducts = findViewById(R.id.containerProducts)
        scrollViewProducts = findViewById(R.id.scrollViewProducts)
        progressBar = findViewById(R.id.progressBar)
        textViewTotalProducts = findViewById(R.id.textViewTotalProducts)
        textViewTotalTags = findViewById(R.id.textViewTotalTags)

        val btnCreateInvoice: Button = findViewById(R.id.btnCreateInvoice)
        val discountInput: EditText = findViewById(R.id.discountInput)
        val rootLayout = findViewById<LinearLayout>(R.id.rootLayout)
        rootLayout.isFocusableInTouchMode = true
        rootLayout.requestFocus()

        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(rootLayout.windowToken, 0)

        btnCreateInvoice.setOnClickListener {
            if (productsList.isEmpty()) {
                Toast.makeText(this, "Aucun produit à facturer", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val userId = sharedPreferences.getInt(LoginActivity.KEY_USER_ID, -1)
            if (userId == -1) {
                Toast.makeText(this, "Utilisateur non connecté. Redirection...", Toast.LENGTH_LONG).show()
                finish()
                return@setOnClickListener
            }

            val discountValue = discountInput.text.toString().toDoubleOrNull() ?: 0.0
            val subTotal = productsList.sumOf { it.price }
            val tvaTotal = productsList.sumOf { it.price * it.taxRate / 100 }
            val total = subTotal + tvaTotal - discountValue

            val productsJson = JSONArray()
            productsList.forEach { product ->
                productsJson.put(JSONObject().apply {
                    put("epc", product.epc)
                    put("name", product.name)
                    put("price", product.price)
                    put("taxRate", product.taxRate)
                    put("reference", product.reference)
                    put("imageUrl", product.imageUrl)
                })
            }

            val previewJson = JSONObject().apply {
                put("subTotal", subTotal)
                put("tvaTotal", tvaTotal)
                put("discount", discountValue)
                put("total", total)
                put("products", productsJson)
            }

            val intent = Intent(this, InvoiceResultActivity::class.java).apply {
                putExtra(InvoiceResultActivity.EXTRA_INVOICE_RESULT, previewJson.toString())
                putExtra(InvoiceResultActivity.EXTRA_INVOICE_PRODUCTS, productsJson.toString())
                putExtra("userId", userId)
                putExtra("token", token)
            }
            startActivityForResult(intent, 1234)
        }

        checkPermissionsAndConfigure()
    }

    private fun resetTagsAndProducts() {
        synchronized(productsList) {
            productsList.clear()
        }
        synchronized(tagsList) {
            tagsList.clear()
        }
        pendingTags.clear()
        isFetching = false

        runOnUiThread {
            containerProducts.removeAllViews()
            textViewTotalProducts.text = "(0)"
            textViewTotalTags.text = "(0)"
            Toast.makeText(this, "Liste réinitialisée", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == 1234 && resultCode == RESULT_OK) {
            resetTagsAndProducts()
        }
    }

    private fun checkPermissionsAndConfigure() {
        val neededPermissions = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            neededPermissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                neededPermissions.add(Manifest.permission.BLUETOOTH_SCAN)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                neededPermissions.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }
        if (neededPermissions.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, neededPermissions.toTypedArray(), BLUETOOTH_PERMISSION_REQUEST_CODE)
        } else {
            configureDevice()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode == BLUETOOTH_PERMISSION_REQUEST_CODE) {
            if (grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                configureDevice()
            } else {
                Toast.makeText(this, "Permissions nécessaires non accordées", Toast.LENGTH_SHORT).show()
            }
        }
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    private fun configureDevice() {
        runOnUiThread { progressBar.visibility = ProgressBar.VISIBLE }

        Thread {
            var connectScannerResult = false

            if (scanConnectionMode == ScanConnectionEnum.TerminalScan) {
                TerminalScanDWInterface(applicationContext).configure()
                registerReceivers()
                connectScannerResult = true
            }

            if (rfidInterface == null) rfidInterface = RFIDReaderInterface(this)

            val connectRFIDResult = rfidInterface!!.connect(applicationContext, scanConnectionMode)

            runOnUiThread {
                progressBar.visibility = ProgressBar.GONE
                Toast.makeText(
                    applicationContext,
                    if (connectRFIDResult && (connectScannerResult || scanConnectionMode == ScanConnectionEnum.SledScan))
                        "Reader & Scanner are connected!"
                    else
                        "Connection ERROR!",
                    Toast.LENGTH_LONG
                ).show()
            }
        }.start()
    }

    private fun registerReceivers() {
        if (!isDWRegistered) {
            val filter = IntentFilter().apply {
                addAction("com.symbol.datawedge.api.NOTIFICATION_ACTION")
                addAction("com.symbol.datawedge.api.RESULT_ACTION")
                addCategory(Intent.CATEGORY_DEFAULT)
                addAction("$packageName.ACTION")
                addAction("$packageName.service.ACTION")
            }
            registerReceiver(dataWedgeReceiver, filter)
            isDWRegistered = true
        }
    }

    override fun newTagRead(epc: String?) {
        val currentTime = System.currentTimeMillis()
        if (currentTime - lastTagProcessTime < TAG_DEBOUNCE_DELAY) {
            return
        }
        lastTagProcessTime = currentTime

        epc?.let { tagData ->
            runOnUiThread {
                val foundTags = hexPattern.findAll(tagData).map { it.value }.toList()

                var newTagsAdded = false
                foundTags.forEach { tag ->
                    if (!tagsList.contains(tag)) {
                        tagsList.add(0, tag)
                        newTagsAdded = true
                        Log.d("RFID", "Nouveau tag détecté: $tag")
                    }
                }

                if (newTagsAdded) {
                    textViewTotalTags.text = "(${tagsList.size})"
                    fetchTagDetailsFromServer(tagsList, token)
                }
            }
        }
    }

    private fun fetchTagDetailsFromServer(tags: List<String>, token: String?) {
        if (isFetching) {
            pendingTags.addAll(tags)
            return
        }

        isFetching = true
        runOnUiThread { progressBar.visibility = ProgressBar.VISIBLE }

        Thread {
            try {
                val validTags = tags.distinct().filter { it.length >= 16 }
                if (validTags.isEmpty()) {
                    runOnUiThread {
                        progressBar.visibility = ProgressBar.GONE
                        Toast.makeText(this@MainActivity, "Aucun tag valide", Toast.LENGTH_SHORT).show()
                    }
                    isFetching = false
                    processPendingTags()
                    return@Thread
                }

                val url = ApiConfig.buildCompleteUrlWithQuery(
                    ApiConfig.PRODUCT_TAGS_ENDPOINT,
                    mapOf("tags" to validTags.joinToString(","))
                )
                Log.d("FetchTags", "Request URL: $url")

                val connection = url.openConnection() as HttpURLConnection
                connection.apply {
                    requestMethod = "GET"
                    connectTimeout = ApiConfig.CONNECT_TIMEOUT
                    readTimeout = ApiConfig.READ_TIMEOUT
                    setRequestProperty("Accept", ApiConfig.CONTENT_TYPE)
                    token?.let { setRequestProperty(ApiConfig.AUTHORIZATION_HEADER, "Bearer $it") }
                }

                val responseCode = connection.responseCode
                val responseText = if (responseCode == 200) {
                    connection.inputStream.bufferedReader().use { it.readText() }
                } else {
                    connection.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                }

                if (responseCode == 200) {
                    val tagDetailsJson = JSONArray(responseText)
                    val newProducts = mutableListOf<Product>()

                    for (i in 0 until tagDetailsJson.length()) {
                        val obj = tagDetailsJson.getJSONObject(i)
                        val epc = obj.getString("code")
                        val product = obj.getJSONObject("product")

                        // Vérifier si le produit existe déjà
                        if (!productsList.any { it.epc == epc }) {
                            newProducts.add(Product(
                                epc = epc,
                                name = product.getString("name"),
                                price = product.getDouble("price"),
                                taxRate = product.getDouble("taxRate"),
                                reference = product.getString("reference"),
                                imageUrl = product.optString("imageUrl", "")
                            ))
                        }
                    }

                    runOnUiThread {
                        // Ajouter seulement les nouveaux produits
                        productsList.addAll(newProducts)
                        displayProducts(productsList)
                        progressBar.visibility = ProgressBar.GONE
                    }

                } else if (responseCode == 401) {
                    runOnUiThread {
                        progressBar.visibility = ProgressBar.GONE
                        Toast.makeText(this@MainActivity, "Non autorisé (401). Veuillez vous reconnecter.", Toast.LENGTH_LONG).show()
                        startActivity(Intent(this@MainActivity, LoginActivity::class.java))
                        finish()
                    }
                } else {
                    runOnUiThread {
                        progressBar.visibility = ProgressBar.GONE
                        Toast.makeText(this@MainActivity, "Erreur serveur: $responseCode", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    progressBar.visibility = ProgressBar.GONE
                    Toast.makeText(this@MainActivity, "Erreur réseau: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                }
            } finally {
                isFetching = false
                processPendingTags()
            }
        }.start()
    }

    private fun processPendingTags() {
        if (pendingTags.isNotEmpty() && !isFetching) {
            val nextTags = pendingTags.toList()
            pendingTags.clear()
            fetchTagDetailsFromServer(nextTags, token)
        }
    }

    private fun displayProducts(products: List<Product>) {
        runOnUiThread {
            try {
                containerProducts.removeAllViews()

                if (products.isEmpty()) {
                    val emptyView = TextView(this@MainActivity).apply {
                        text = "Aucun produit scanné"
                        setTextColor(Color.GRAY)
                        textSize = 16f
                        gravity = Gravity.CENTER
                        setPadding(0, 32.dpToPx(), 0, 0)
                    }
                    containerProducts.addView(emptyView)
                } else {
                    products.forEach { product ->
                        val productView = layoutInflater.inflate(R.layout.item_product, containerProducts, false)

                        productView.findViewById<TextView>(R.id.tvName).text = product.name
                        productView.findViewById<TextView>(R.id.tvEpc).text = "EPC: ${product.epc}"
                        productView.findViewById<TextView>(R.id.tvReference).text = "Ref: ${product.reference}"
                        productView.findViewById<TextView>(R.id.tvPrice).text = "${"%.2f".format(product.price)} DT"
                        productView.findViewById<TextView>(R.id.tvTax).text = "TVA: ${"%.2f".format(product.taxRate)}%"

                        val imageView = productView.findViewById<ImageView>(R.id.ivProductImage)
                        if (product.imageUrl.isNotEmpty() && product.imageUrl != "null") {
                            Glide.with(this@MainActivity)
                                .load(product.imageUrl)
                                .placeholder(R.drawable.img)
                                .error(R.drawable.img)
                                .into(imageView)
                        } else {
                            imageView.setImageResource(R.drawable.img)
                        }

                        containerProducts.addView(productView)
                    }
                }
                textViewTotalProducts.text = "(${products.size})"

                scrollViewProducts.post {
                    scrollViewProducts.fullScroll(ScrollView.FOCUS_DOWN)
                }
            } catch (e: Exception) {
                Log.e("DisplayProducts", "Error displaying products: ${e.message}")
            }
        }
    }

    private fun Int.dpToPx(): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            this.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    override fun onDestroy() {
        super.onDestroy()
        dispose()
    }

    private fun dispose() {
        try {
            if (isDWRegistered) unregisterReceiver(dataWedgeReceiver)
            isDWRegistered = false
            rfidInterface?.onDestroy()
        } catch (ex: Exception) { }
    }

    override fun onCreateOptionsMenu(menu: Menu?): Boolean {
        menuInflater.inflate(R.menu.top_app_bar_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_reset -> {
                resetTagsAndProducts()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    companion object {
        private var rfidInterface: RFIDReaderInterface? = null
    }
}