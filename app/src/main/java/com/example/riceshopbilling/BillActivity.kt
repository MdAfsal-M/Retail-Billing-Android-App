package com.example.riceshopbilling

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.print.PrintJob
import android.text.InputType
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.gson.Gson
import kotlinx.coroutines.*
import java.io.OutputStream
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.*

class BillActivity : AppCompatActivity() {

    private lateinit var sharedPref: SharedPreferences
    private lateinit var productGrid: RecyclerView
    private lateinit var recyclerView: RecyclerView
    private lateinit var tvSubtotal: TextView
    private lateinit var etTaxPercent: EditText
    private lateinit var etDiscount: EditText
    private lateinit var tvGrandTotal: TextView
    private lateinit var tvDate: TextView
    private lateinit var tvBillNumber: TextView
    private lateinit var btnPrint: Button
    private lateinit var btnPreview: Button
    private lateinit var btnSearch: Button
    private lateinit var radioCredit: RadioButton
    private lateinit var cbPrintBill: CheckBox
    private lateinit var cbPrintSlip: CheckBox
    private lateinit var tvToggleCustomer: TextView
    private lateinit var layoutCustomer: LinearLayout
    private lateinit var etCustomerName: EditText
    private lateinit var etCustomerPhone: EditText
    private lateinit var etCustomerAddress: EditText
    private var savedCustomers: List<SavedCustomer> = emptyList()
    private var slipTouched = false     // true once the user ticks/unticks "Delivery slip" themselves

    private val billItems = mutableListOf<BillItem>()
    private lateinit var billAdapter: BillAdapter
    private var subtotal = 0.0
    private var taxPercent = 0.0
    private var discount = 0.0

    private lateinit var db: AppDatabase
    private lateinit var products: List<Product>
    private var allProducts: List<Product> = listOf()

    // stock snapshot used to show availability while billing
    private var locations: List<Godown> = emptyList()
    private var bagRows: List<BagStock> = emptyList()
    private var looseKg: Map<Int, Double> = emptyMap()

    private val REQUEST_BLUETOOTH_PERMISSION = 100
    private val REQUEST_SEARCH = 200
    private val bagSizes = arrayOf(5, 10, 25, 26, 30, 50)

    private var currentBillNumber = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        sharedPref = getSharedPreferences("printer_settings", Context.MODE_PRIVATE)

        initViews()
        setupDate()
        setupBillNumber()
        setupRecyclerView()
        setupTaxDiscountListeners()

        db = AppDatabase.getInstance(this)
        loadProducts()

        btnPrint.setOnClickListener { showPrintOptions() }
        btnPreview.setOnClickListener { showBillPreview() }
        btnSearch.setOnClickListener {
            val intent = Intent(this, SearchActivity::class.java)
            startActivityForResult(intent, REQUEST_SEARCH)
        }

        requestBluetoothPermissions()
    }

    override fun onResume() {
        super.onResume()
        loadProducts()
    }

    private fun initViews() {
        productGrid = findViewById(R.id.productGrid)
        recyclerView = findViewById(R.id.recyclerView)
        tvSubtotal = findViewById(R.id.tvSubtotal)
        etTaxPercent = findViewById(R.id.etTaxPercent)
        etDiscount = findViewById(R.id.etDiscount)
        tvGrandTotal = findViewById(R.id.tvGrandTotal)
        tvDate = findViewById(R.id.tvDate)
        tvBillNumber = findViewById(R.id.tvBillNumber)
        btnPrint = findViewById(R.id.btnPrint)
        btnPreview = findViewById(R.id.btnPreview)
        btnSearch = findViewById(R.id.btnSearch)
        radioCredit = findViewById(R.id.radioCredit)
        cbPrintBill = findViewById(R.id.cbPrintBill)
        cbPrintSlip = findViewById(R.id.cbPrintSlip)
        tvToggleCustomer = findViewById(R.id.tvToggleCustomer)
        layoutCustomer = findViewById(R.id.layoutCustomer)
        etCustomerName = findViewById(R.id.etCustomerName)
        etCustomerPhone = findViewById(R.id.etCustomerPhone)
        etCustomerAddress = findViewById(R.id.etCustomerAddress)

        findViewById<RadioGroup>(R.id.radioGroupPayment).setOnCheckedChangeListener { _, checkedId ->
            updateCustomerSummary()
            if (checkedId == R.id.radioCredit && !customerIsFilled()) showCustomerDialog()
        }
        // the customer boxes are typed into a pop-up that sits above the keyboard
        tvToggleCustomer.setOnClickListener { showCustomerDialog() }
        updateCustomerSummary()
        cbPrintSlip.setOnClickListener { slipTouched = true }

        productGrid.layoutManager = GridLayoutManager(this, 2)
    }

    private fun setupDate() {
        val date = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date())
        tvDate.text = "Date: $date"
    }

    private fun setupBillNumber() {
        val today = SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(Date())
        val lastDate = sharedPref.getString("last_bill_date", "")
        val nextNumber = sharedPref.getInt("next_bill_number", 1)

        currentBillNumber = if (today == lastDate) {
            nextNumber
        } else {
            sharedPref.edit().apply {
                putString("last_bill_date", today)
                putInt("next_bill_number", 1)
                apply()
            }
            1
        }
        tvBillNumber.text = "Bill #$currentBillNumber"
    }

    private fun incrementBillNumber() {
        val today = SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(Date())
        val next = sharedPref.getInt("next_bill_number", 1) + 1
        sharedPref.edit().apply {
            putString("last_bill_date", today)
            putInt("next_bill_number", next)
            apply()
        }
    }

    private fun setupRecyclerView() {
        recyclerView.layoutManager = LinearLayoutManager(this)
        billAdapter = BillAdapter(billItems) { position ->
            billItems.removeAt(position)
            billAdapter.notifyItemRemoved(position)
            calculateTotals()
        }
        recyclerView.adapter = billAdapter
    }

    private fun setupTaxDiscountListeners() {
        val listener = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                calculateGrandTotal()
            }
        }
        etTaxPercent.addTextChangedListener(listener)
        etDiscount.addTextChangedListener(listener)
    }

    private fun loadProducts() {
        CoroutineScope(Dispatchers.IO).launch {
            var productList = db.productDao().getAllProducts()
            if (productList.isEmpty()) {
                db.productDao().insertProduct(Product(name = "Basmati Rice", price = 80.0))
                db.productDao().insertProduct(Product(name = "Ponni Rice", price = 50.0))
                db.productDao().insertProduct(Product(name = "Idly Rice", price = 40.0))
                productList = db.productDao().getAllProducts()
            }
            val locs = db.stockDao().getGodowns()
            val bags = db.stockDao().allBagStock()
            val loose = db.stockDao().allLoose().associate { it.productId to it.kg }
            withContext(Dispatchers.Main) {
                allProducts = productList
                products = productList
                locations = locs
                bagRows = bags
                looseKg = loose
                setupProductGrid()
            }
        }
    }

    /** Re-reads stock after something changed it (for example opening a bag). */
    private suspend fun reloadStock() {
        val locs = db.stockDao().getGodowns()
        val bags = db.stockDao().allBagStock()
        val loose = db.stockDao().allLoose().associate { it.productId to it.kg }
        withContext(Dispatchers.Main) {
            locations = locs
            bagRows = bags
            looseKg = loose
            if (::products.isInitialized) setupProductGrid()
        }
    }

    private fun setupProductGrid() {
        val labels = products.associate { it.id to stockLabel(it) }
        val adapter = ProductGridAdapter(products, labels) { product ->
            showProductDialog(product)
        }
        productGrid.adapter = adapter
    }

    // ---------------- stock helpers ----------------

    /** Small stock text for a product card, e.g. "Bags: 25kg×16, 50kg×3" / "Loose: 42.0 kg". */
    private fun stockLabel(p: Product): String {
        val lines = ArrayList<String>()
        val mine = bagRows.filter { it.productId == p.id }
        if (mine.isNotEmpty()) {
            val parts = mine.groupBy { it.bagSize }.toSortedMap()
                .map { (size, list) -> "${size}kg×${list.sumOf { it.bags }}" }
            lines.add("Bags: " + parts.joinToString(", "))
        }
        val kg = looseKg[p.id] ?: 0.0
        if (kg > 0) lines.add("Loose: %.1f kg".format(kg))
        return if (lines.isEmpty()) "Out of stock" else lines.joinToString("\n")
    }

    /** Bags of this size already put on the current bill from this place. */
    private fun pendingBags(productId: Int, locationId: Int, size: Int): Int =
        billItems.filter {
            it.unit == "bag" && it.productId == productId &&
                    it.locationId == locationId && it.bagSize?.toInt() == size
        }.sumOf { Math.round(it.quantity / (it.bagSize ?: 1.0)).toInt() }

    /** Bags in stock minus what is already on this bill. */
    private fun bagsAvailable(productId: Int, locationId: Int, size: Int): Int {
        val have = bagRows.firstOrNull {
            it.productId == productId && it.locationId == locationId && it.bagSize == size
        }?.bags ?: 0
        return have - pendingBags(productId, locationId, size)
    }

    /** Loose kg in the shop minus what is already on this bill. */
    private fun looseAvailable(productId: Int): Double {
        val used = billItems.filter { it.unit == "kg" && it.productId == productId }.sumOf { it.quantity }
        return (looseKg[productId] ?: 0.0) - used
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_SEARCH && resultCode == RESULT_OK) {
            val productId = data?.getIntExtra("product_id", -1) ?: -1
            if (productId != -1) {
                val product = allProducts.find { it.id == productId }
                if (product != null) {
                    showProductDialog(product)
                }
            }
        }
    }

    private fun showProductDialog(product: Product) {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_product_input, null)
        val tvProductName = dialogView.findViewById<TextView>(R.id.tvProductName)
        val radioGroup = dialogView.findViewById<RadioGroup>(R.id.radioGroupUnit)
        val radioKg = dialogView.findViewById<RadioButton>(R.id.radioKg)
        val layoutKg = dialogView.findViewById<LinearLayout>(R.id.layoutKg)
        val layoutBag = dialogView.findViewById<LinearLayout>(R.id.layoutBag)
        val etKgQuantity = dialogView.findViewById<EditText>(R.id.etKgQuantity)
        val etBagCount = dialogView.findViewById<EditText>(R.id.etBagCount)
        val spinnerBagSize = dialogView.findViewById<Spinner>(R.id.spinnerBagSize)
        val spinnerBagLocation = dialogView.findViewById<Spinner>(R.id.spinnerBagLocation)
        val tvBagAvailable = dialogView.findViewById<TextView>(R.id.tvBagAvailable)
        val tvKgAvailable = dialogView.findViewById<TextView>(R.id.tvKgAvailable)
        val tvPriceLabel = dialogView.findViewById<TextView>(R.id.tvPriceLabel)
        val etPrice = dialogView.findViewById<EditText>(R.id.etPrice)
        val btnAdd = dialogView.findViewById<Button>(R.id.btnAddToBill)

        tvProductName.text = product.name

        val bagSizeAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, bagSizes.map { "$it kg" })
        bagSizeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinnerBagSize.adapter = bagSizeAdapter

        // start on the bag size this product has most of (25 kg if it has none)
        val bestSize = bagRows.filter { it.productId == product.id }
            .groupBy { it.bagSize }
            .maxByOrNull { e -> e.value.sumOf { it.bags } }?.key
        val startIdx = bagSizes.indexOf(bestSize ?: 25)
        spinnerBagSize.setSelection(if (startIdx >= 0) startIdx else 0)

        val gray = 0xFF666666.toInt()
        val red = 0xFFF44336.toInt()

        fun selectedSize(): Int = bagSizes[spinnerBagSize.selectedItemPosition]

        fun refreshKgAvailable() {
            val avail = looseAvailable(product.id)
            if (avail > 0) {
                tvKgAvailable.text = "Loose in shop: %.2f kg".format(avail)
                tvKgAvailable.setTextColor(gray)
            } else {
                tvKgAvailable.text = "No loose rice in shop. You can open a bag when you add."
                tvKgAvailable.setTextColor(red)
            }
        }

        fun refreshBagAvailable() {
            val loc = locations.getOrNull(spinnerBagLocation.selectedItemPosition)
            val avail = if (loc == null) 0 else bagsAvailable(product.id, loc.id, selectedSize())
            tvBagAvailable.text = "Available: $avail bags of ${selectedSize()} kg"
            tvBagAvailable.setTextColor(if (avail > 0) gray else red)
        }

        fun rebuildLocations() {
            val size = selectedSize()
            val prevId = locations.getOrNull(spinnerBagLocation.selectedItemPosition)?.id
            val labels = locations.map { "${it.name}  (${bagsAvailable(product.id, it.id, size)} bags)" }
            val ad = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
            ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            spinnerBagLocation.adapter = ad

            var idx = locations.indexOfFirst { it.id == prevId }
            if (idx < 0 || bagsAvailable(product.id, locations[idx].id, size) <= 0) {
                val withStock = locations.indexOfFirst { bagsAvailable(product.id, it.id, size) > 0 }
                if (withStock >= 0) idx = withStock
            }
            if (idx >= 0) spinnerBagLocation.setSelection(idx)
            refreshBagAvailable()
        }

        radioGroup.setOnCheckedChangeListener { _, checkedId ->
            when (checkedId) {
                R.id.radioKg -> {
                    layoutKg.visibility = View.VISIBLE
                    layoutBag.visibility = View.GONE
                    tvPriceLabel.text = "Price per kg (₹)"
                }
                R.id.radioBag -> {
                    layoutKg.visibility = View.GONE
                    layoutBag.visibility = View.VISIBLE
                    tvPriceLabel.text = "Price per bag (₹)"
                }
            }
            updateCalculatedAmount(dialogView)
        }

        val textWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateCalculatedAmount(dialogView)
            }
        }
        etKgQuantity.addTextChangedListener(textWatcher)
        etBagCount.addTextChangedListener(textWatcher)
        etPrice.addTextChangedListener(textWatcher)
        spinnerBagSize.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                updateCalculatedAmount(dialogView)
                rebuildLocations()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        spinnerBagLocation.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                refreshBagAvailable()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        rebuildLocations()
        refreshKgAvailable()

        val dialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        btnAdd.setOnClickListener {
            val unit = if (radioKg.isChecked) "kg" else "bag"
            val priceInput = etPrice.text.toString().toDoubleOrNull()
            if (priceInput == null || priceInput <= 0) {
                Toast.makeText(this, "Invalid price", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val quantityKg: Double
            val unitPrice: Double
            var bagSize: Double? = null
            var bagPrice: Double? = null
            var bagCount = 0
            var location: Godown? = null

            if (unit == "kg") {
                val qty = etKgQuantity.text.toString().toDoubleOrNull()
                if (qty == null || qty <= 0) {
                    Toast.makeText(this, "Enter valid quantity", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                quantityKg = qty
                unitPrice = priceInput
            } else {
                val bags = etBagCount.text.toString().toIntOrNull()
                if (bags == null || bags <= 0) {
                    Toast.makeText(this, "Enter valid number of bags", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val size = selectedSize()
                bagSize = size.toDouble()
                bagPrice = priceInput
                bagCount = bags
                quantityKg = bags * size.toDouble()
                unitPrice = priceInput / size
                location = locations.getOrNull(spinnerBagLocation.selectedItemPosition)
            }

            val commit = {
                val isBag = unit == "bag"
                val billItem = BillItem(
                    productName = product.name,
                    quantity = quantityKg,
                    unitPrice = unitPrice,
                    amount = quantityKg * unitPrice,
                    unit = unit,
                    bagSize = bagSize,
                    bagPrice = bagPrice,
                    productId = product.id,
                    locationId = if (isBag) (location?.id ?: StockOps.SHOP_ID) else null,
                    locationName = if (isBag) (location?.name ?: "Shop") else null
                )
                billItems.add(billItem)
                billAdapter.notifyItemInserted(billItems.size - 1)
                calculateTotals()
                dialog.dismiss()
            }

            if (unit == "kg") {
                val avail = looseAvailable(product.id)
                if (quantityKg > avail + 0.0001) {
                    showOpenBagPrompt(product, quantityKg - maxOf(avail, 0.0), { refreshKgAvailable() }, commit)
                    return@setOnClickListener
                }
            } else {
                val avail = bagsAvailable(product.id, location?.id ?: StockOps.SHOP_ID, bagSize!!.toInt())
                if (bagCount > avail) {
                    AlertDialog.Builder(this)
                        .setTitle("Not enough bags")
                        .setMessage(
                            "${location?.name ?: "Shop"} has only $avail bags of ${bagSize!!.toInt()} kg " +
                                    "available. Sell anyway? Its stock will go below zero."
                        )
                        .setPositiveButton("Sell anyway") { _, _ -> commit() }
                        .setNegativeButton("Cancel", null)
                        .show()
                    return@setOnClickListener
                }
            }

            commit()
        }

        dialog.show()
    }

    /**
     * Not enough loose rice for a kg sale: offer to open one bag (from any place
     * that has bags), or sell anyway, or cancel.
     */
    private fun showOpenBagPrompt(
        product: Product,
        shortKg: Double,
        onOpened: () -> Unit,
        sellAnyway: () -> Unit
    ) {
        data class Option(val loc: Godown, val size: Int, val left: Int)

        val options = ArrayList<Option>()
        val rows = bagRows.filter { it.productId == product.id }
            .sortedWith(compareBy({ it.bagSize }, { it.locationId }))
        for (row in rows) {
            val loc = locations.firstOrNull { it.id == row.locationId } ?: continue
            val left = bagsAvailable(product.id, loc.id, row.bagSize)
            if (left > 0) options.add(Option(loc, row.bagSize, left))
        }

        val labels = ArrayList<String>()
        for (o in options) labels.add("Open 1 × ${o.size} kg bag — ${o.loc.name} (${o.left} left)")
        labels.add("Sell anyway (loose stock goes below zero)")

        AlertDialog.Builder(this)
            .setTitle("Loose rice short by %.2f kg".format(shortKg))
            .setItems(labels.toTypedArray()) { _, which ->
                if (which < options.size) {
                    val o = options[which]
                    openBagNow(product, o.loc.id, o.size, onOpened)
                } else {
                    sellAnyway()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openBagNow(product: Product, locationId: Int, size: Int, onOpened: () -> Unit) {
        CoroutineScope(Dispatchers.IO).launch {
            val error: String? = try {
                StockOps.openBags(db, product, locationId, size, 1, "Opened while billing")
            } catch (e: Exception) {
                e.printStackTrace()
                e.message ?: "Could not open the bag"
            }
            if (error == null) reloadStock()
            withContext(Dispatchers.Main) {
                if (error != null) {
                    Toast.makeText(this@BillActivity, error, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(
                        this@BillActivity,
                        "Opened 1 × $size kg bag. Tap Add to Bill again.",
                        Toast.LENGTH_LONG
                    ).show()
                    onOpened()
                }
            }
        }
    }

    private fun updateCalculatedAmount(dialogView: View) {
        val radioKg = dialogView.findViewById<RadioButton>(R.id.radioKg)
        val etKgQuantity = dialogView.findViewById<EditText>(R.id.etKgQuantity)
        val etBagCount = dialogView.findViewById<EditText>(R.id.etBagCount)
        val etPrice = dialogView.findViewById<EditText>(R.id.etPrice)
        val tvCalculatedAmount = dialogView.findViewById<TextView>(R.id.tvCalculatedAmount)

        val price = etPrice.text.toString().toDoubleOrNull() ?: 0.0
        var total = 0.0

        if (radioKg.isChecked) {
            val qty = etKgQuantity.text.toString().toDoubleOrNull() ?: 0.0
            total = qty * price
        } else {
            val bags = etBagCount.text.toString().toIntOrNull() ?: 0
            total = bags * price
        }

        tvCalculatedAmount.text = "₹%.2f".format(total)
    }

    private fun calculateTotals() {
        subtotal = billItems.sumOf { it.amount }
        tvSubtotal.text = "₹%.2f".format(subtotal)
        // delivery slip is ticked automatically when the bill has bags (until you change it yourself)
        if (!slipTouched) cbPrintSlip.isChecked = billItems.any { it.unit == "bag" }
        calculateGrandTotal()
    }

    private fun calculateGrandTotal() {
        val taxStr = etTaxPercent.text.toString()
        val discountStr = etDiscount.text.toString()
        taxPercent = taxStr.toDoubleOrNull() ?: 0.0
        discount = discountStr.toDoubleOrNull() ?: 0.0

        val taxAmount = subtotal * taxPercent / 100
        val grandTotal = subtotal + taxAmount - discount
        tvGrandTotal.text = "₹%.2f".format(grandTotal)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun isCredit(): Boolean = radioCredit.isChecked

    /** Digits only, last 10 digits, so +91 98421 25936 and 9842125936 are the same customer. */
    private fun normalizePhone(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        return if (digits.length > 10) digits.takeLast(10) else digits
    }

    private fun customerIsFilled(): Boolean =
        etCustomerName.text.toString().trim().isNotEmpty() &&
                normalizePhone(etCustomerPhone.text.toString()).length >= 10

    /** One line under Cash/Credit: what is filled in, or what to do. */
    private fun updateCustomerSummary() {
        val n = etCustomerName.text.toString().trim()
        val p = etCustomerPhone.text.toString().trim()
        tvToggleCustomer.text = when {
            n.isNotEmpty() || p.isNotEmpty() ->
                "👤 " + listOf(n, p).filter { it.isNotEmpty() }.joinToString("  •  ") + "    (tap to edit)"
            isCredit() -> "👤 Add customer details (required for credit)"
            else -> "+ Customer / delivery details (optional)"
        }
    }

    /**
     * Customer name, phone and address in a pop-up. A pop-up is lifted above the
     * keyboard, so you can always see what you type. Saved values are kept in the
     * (hidden) boxes on the bill screen.
     */
    private fun showCustomerDialog() {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(12), dp(20), dp(4))

        fun addField(hint: String, type: Int, text: String): EditText {
            val et = EditText(this)
            et.hint = hint
            et.inputType = type
            et.setText(text)
            et.setSingleLine(false)
            et.maxLines = 3
            box.addView(
                et,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
            )
            return et
        }

        val note = TextView(this)
        note.text = if (isCredit()) "Name and phone are required for a credit bill."
        else "Optional. Printed on the bill and delivery slip if given."
        note.textSize = 13f
        box.addView(note)

        // search saved customers: type a name or phone, tap the one you want
        val search = EditText(this)
        search.hint = "🔍 Search saved customer (name or phone)"
        search.inputType = InputType.TYPE_CLASS_TEXT
        search.setSingleLine(true)
        box.addView(
            search,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )
        val results = LinearLayout(this)
        results.orientation = LinearLayout.VERTICAL
        box.addView(results)

        val divider = TextView(this)
        divider.text = "New customer? Type the details below."
        divider.textSize = 12f
        divider.setPadding(0, dp(10), 0, 0)
        box.addView(divider)

        val name = addField(
            "Customer name",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS,
            etCustomerName.text.toString()
        )
        val phone = addField("Phone number (10 digits)", InputType.TYPE_CLASS_PHONE, etCustomerPhone.text.toString())
        val address = addField(
            "Address / delivery location",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
            etCustomerAddress.text.toString()
        )

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim() ?: ""
                results.removeAllViews()
                if (q.isEmpty()) return
                val hits = savedCustomers.filter {
                    it.name.contains(q, ignoreCase = true) || it.phone.contains(q)
                }.take(4)
                if (hits.isEmpty()) {
                    val none = TextView(this@BillActivity)
                    none.text = "No saved customer found. Type the details below."
                    none.textSize = 13f
                    none.setPadding(0, dp(6), 0, dp(6))
                    results.addView(none)
                }
                for (c in hits) {
                    val row = TextView(this@BillActivity)
                    row.text = c.name.ifBlank { "(no name)" } + "   •   " + c.phone
                    row.textSize = 15f
                    row.setPadding(dp(8), dp(10), dp(8), dp(10))
                    row.setBackgroundColor(0xFFE3F2FD.toInt())
                    row.setOnClickListener {
                        name.setText(c.name)
                        phone.setText(c.phone)
                        address.setText(c.address)
                        name.error = null
                        phone.error = null
                        search.setText("")
                        results.removeAllViews()
                    }
                    results.addView(
                        row,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(4) }
                    )
                }
            }
        })

        // load the saved customers for the search box
        CoroutineScope(Dispatchers.IO).launch {
            val list = try { db.creditDao().savedCustomers() } catch (e: Exception) { emptyList() }
            withContext(Dispatchers.Main) { savedCustomers = list }
        }

        val scroll = ScrollView(this)
        scroll.addView(box)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Customer details")
            .setView(scroll)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        // lift the pop-up above the keyboard and open the keyboard straight away
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        )
        dialog.show()

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (isCredit()) {
                if (name.text.toString().trim().isEmpty()) {
                    name.error = "Customer name is required for credit"
                    name.requestFocus()
                    return@setOnClickListener
                }
                if (normalizePhone(phone.text.toString()).length < 10) {
                    phone.error = "Enter the 10-digit phone number"
                    phone.requestFocus()
                    return@setOnClickListener
                }
            }
            etCustomerName.setText(name.text.toString().trim())
            etCustomerPhone.setText(phone.text.toString().trim())
            etCustomerAddress.setText(address.text.toString().trim())
            updateCustomerSummary()
            dialog.dismiss()
        }

        // the cursor starts in the search bar when nothing is filled in, else in the first empty box
        val first = if (name.text.isNullOrEmpty() && phone.text.isNullOrEmpty()) search
        else listOf(name, phone, address).firstOrNull { it.text.isNullOrEmpty() } ?: name
        first.requestFocus()
    }

    /** Credit bills must have a customer name and phone. */
    private fun customerIsValid(): Boolean {
        if (!isCredit()) return true
        if (!customerIsFilled()) {
            Toast.makeText(this, "Enter the customer name and phone for a credit bill", Toast.LENGTH_SHORT).show()
            showCustomerDialog()
            return false
        }
        return true
    }

    /** Credit bill goes to the A4 inkjet (Printer 2) unless Settings says thermal. */
    private fun creditBillToInkjet(): Boolean =
        isCredit() && cbPrintBill.isChecked &&
                (sharedPref.getString("credit_printer", "INKJET") ?: "INKJET") == "INKJET"

    private fun showPrintOptions() {
        if (billItems.isEmpty()) {
            Toast.makeText(this, "No items to print", Toast.LENGTH_SHORT).show()
            return
        }
        if (!cbPrintBill.isChecked && !cbPrintSlip.isChecked) {
            Toast.makeText(this, "Tick Bill and/or Delivery slip", Toast.LENGTH_SHORT).show()
            return
        }
        if (!customerIsValid()) return

        // is the thermal printer needed at all?
        val needThermal = cbPrintSlip.isChecked || (cbPrintBill.isChecked && !creditBillToInkjet())
        if (!needThermal) {
            printJob(null)
            return
        }

        val options = arrayOf("Bluetooth", "WiFi")
        AlertDialog.Builder(this)
            .setTitle(if (creditBillToInkjet()) "Delivery slip: thermal printer" else "Select Printer Type")
            .setItems(options) { _, which -> printJob(useBluetooth = which == 0) }
            .show()
    }

    private fun getCopiesCount(): Int {
        val copiesStr = sharedPref.getString("copies", "1") ?: "1"
        return copiesStr.toIntOrNull() ?: 1
    }

    /** Builds the Bill record from what is on screen (not saved yet). */
    private fun buildBill(
        date: Date, credit: Boolean, name: String, phone: String, address: String,
        items: List<BillItem>
    ): Bill {
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(date)
        val bagItems = items.filter { it.unit == "bag" }
        val taxAmount = subtotal * taxPercent / 100
        val grandTotal = subtotal + taxAmount - discount

        return Bill(
            billNumber = currentBillNumber,
            date = date.time,
            dateString = dateStr,
            total = grandTotal,
            subtotal = subtotal,
            tax = taxAmount,
            discount = discount,
            itemsJson = Gson().toJson(items),
            bagItemsJson = if (bagItems.isNotEmpty()) Gson().toJson(bagItems) else null,
            paymentType = if (credit) Bill.PAYMENT_CREDIT else Bill.PAYMENT_CASH,
            customerName = name,
            customerPhone = phone,
            customerAddress = address
        )
    }

    private fun receiptFor(bill: Bill, items: List<BillItem>, previousBalance: Double) = ReceiptData(
        billNumber = bill.billNumber,
        date = Date(bill.date),
        items = items,
        subtotal = bill.subtotal,
        taxPercent = taxPercent,
        taxAmount = bill.tax,
        discount = bill.discount,
        grandTotal = bill.total,
        isCredit = bill.paymentType == Bill.PAYMENT_CREDIT,
        customerName = bill.customerName,
        customerPhone = bill.customerPhone,
        customerAddress = bill.customerAddress,
        previousBalance = previousBalance
    )

    /** What this customer owed before the bill being made now. */
    private suspend fun balanceBefore(phone: String): Double =
        if (phone.length < 10) 0.0 else db.creditDao().billedTo(phone) - db.creditDao().paidBy(phone)

    /** Saves the bill and takes its items out of stock. Returns an error text, or null. */
    private suspend fun saveBillAndStock(bill: Bill, items: List<BillItem>): String? {
        return try {
            StockOps.saveBillWithStock(db, bill, items)
            null
        } catch (e: Exception) {
            e.printStackTrace()
            e.message ?: "unknown error"
        }
    }

    private fun closeQuietly(c: java.io.Closeable?) {
        try { c?.close() } catch (_: Exception) {}
    }

    /** Everything one print job needs, collected once when PRINT is pressed. */
    private class PrintPlan(
        val bill: Bill,
        val items: List<BillItem>,
        val cfg: PrinterConfig,
        val copies: Int,
        val wantBill: Boolean,
        val wantSlip: Boolean,
        val credit: Boolean,
        val phone: String,
        val inkjetBill: Boolean,         // the bill goes to the A4 inkjet
        val useBluetooth: Boolean?,      // thermal printer: true = Bluetooth, false = WiFi, null = not used
        val mac: String,
        val ip: String,
        val port: Int
    ) {
        lateinit var data: ReceiptData
    }

    /**
     * PRINT pressed.
     *  - Cash:   bill and/or slip on the thermal printer.
     *  - Credit: bill (original + copy) on the A4 inkjet, slip on the thermal printer.
     * [useBluetooth] is null when nothing goes to the thermal printer.
     */
    private fun printJob(useBluetooth: Boolean?) {
        val credit = isCredit()
        val name = etCustomerName.text.toString().trim()
        val phone = normalizePhone(etCustomerPhone.text.toString())
        val address = etCustomerAddress.text.toString().trim()
        val itemsSnapshot = billItems.toList()
        val bill = buildBill(Date(), credit, name, phone, address, itemsSnapshot)

        var mac = ""
        var ip = ""
        var port = 9100

        if (useBluetooth == true) {
            mac = sharedPref.getString("bluetooth_mac", "") ?: ""
            if (mac.isEmpty()) {
                Toast.makeText(this, "No Bluetooth printer selected. Go to Settings.", Toast.LENGTH_LONG).show()
                return
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.BLUETOOTH_CONNECT)
                    != PackageManager.PERMISSION_GRANTED) {
                    ActivityCompat.requestPermissions(
                        this,
                        arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT),
                        REQUEST_BLUETOOTH_PERMISSION
                    )
                    return
                }
            }
            if (BluetoothAdapter.getDefaultAdapter() == null) {
                Toast.makeText(this, "Bluetooth not supported", Toast.LENGTH_SHORT).show()
                return
            }
        } else if (useBluetooth == false) {
            ip = sharedPref.getString("wifi_ip", "") ?: ""
            if (ip.isEmpty()) {
                Toast.makeText(this, "No WiFi printer IP set. Go to Settings.", Toast.LENGTH_LONG).show()
                return
            }
            port = (sharedPref.getString("wifi_port", "9100") ?: "9100").toIntOrNull() ?: 9100
        }

        val plan = PrintPlan(
            bill, itemsSnapshot, ReceiptPrinter.config(sharedPref), getCopiesCount(),
            cbPrintBill.isChecked, cbPrintSlip.isChecked, credit, phone,
            creditBillToInkjet(), useBluetooth, mac, ip, port
        )

        btnPrint.isEnabled = false      // no double taps while printing
        CoroutineScope(Dispatchers.IO).launch {
            val previous = if (credit) balanceBefore(phone) else 0.0
            plan.data = receiptFor(bill, itemsSnapshot, previous)
            withContext(Dispatchers.Main) {
                if (plan.inkjetBill) printOnInkjet(plan) else printThermalAndSave(plan)
            }
        }
    }

    /** Sends the bill and/or slip to the thermal printer. Blocking: run it off the main thread. Throws on failure. */
    private fun sendThermal(plan: PrintPlan, withBill: Boolean, withSlip: Boolean) {
        var btSocket: BluetoothSocket? = null
        var tcpSocket: Socket? = null
        var out: OutputStream? = null
        try {
            val billText = ReceiptPrinter.billText(plan.data, plan.cfg.chars)
            val slipText = ReceiptPrinter.slipText(plan.data, plan.cfg.chars)

            if (plan.useBluetooth == true) {
                val device = BluetoothAdapter.getDefaultAdapter().getRemoteDevice(plan.mac)
                btSocket = device.createRfcommSocketToServiceRecord(
                    UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
                )
                btSocket.connect()
                out = btSocket.outputStream
            } else {
                tcpSocket = Socket(plan.ip, plan.port)
                out = tcpSocket.getOutputStream()
            }

            if (withBill) {
                for (i in 1..plan.copies) {
                    ReceiptPrinter.send(out!!, billText, plan.cfg)
                    if (i < plan.copies) Thread.sleep(500)
                }
            }
            if (withSlip) {
                if (withBill) Thread.sleep(300)
                ReceiptPrinter.send(out!!, slipText, plan.cfg)
            }
        } finally {
            closeQuietly(out)
            closeQuietly(btSocket)
            closeQuietly(tcpSocket)
        }
    }

    /** Cash path: print on the thermal printer, then save the bill and take the stock out. */
    private fun printThermalAndSave(plan: PrintPlan) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                sendThermal(plan, plan.wantBill, plan.wantSlip)
                val saveError = saveBillAndStock(plan.bill, plan.items)
                withContext(Dispatchers.Main) {
                    val what = when {
                        plan.wantBill && plan.wantSlip -> "Bill (${plan.copies} copies) + Delivery slip printed"
                        plan.wantBill -> "Bill printed (${plan.copies} copies)"
                        else -> "Delivery slip printed"
                    }
                    Toast.makeText(this@BillActivity, what, Toast.LENGTH_SHORT).show()
                    if (saveError != null) {
                        Toast.makeText(
                            this@BillActivity,
                            "Printed, but the bill/stock was NOT saved: $saveError",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    incrementBillNumber()
                    goToHome()
                }
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    btnPrint.isEnabled = true
                    Toast.makeText(this@BillActivity, "Print failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** Credit path, step 1: open Android's print screen with the A4 bill (original + copy). */
    private fun printOnInkjet(plan: PrintPlan) {
        val style = A4Printer.style(sharedPref)
        val html = A4Html.billPages(plan.data, listOf("ORIGINAL", "COPY"), style)
        A4Printer.printHtml(
            this, html, "Bill " + plan.bill.billNumber, A4Printer.mediaFor(style.page.code)
        ) { job ->
            if (job == null) {
                btnPrint.isEnabled = true
                Toast.makeText(this, "Could not open the print screen", Toast.LENGTH_LONG).show()
            } else {
                watchPrintJob(
                    job,
                    onSent = { afterInkjetSent(plan) },
                    onStopped = { askInkjetStopped(plan) }
                )
            }
        }
    }

    /** Waits until the print job is sent to the printer (onSent) or cancelled/failed (onStopped). */
    private fun watchPrintJob(job: PrintJob, onSent: () -> Unit, onStopped: () -> Unit) {
        val handler = Handler(Looper.getMainLooper())
        var ticks = 0
        val check = object : Runnable {
            override fun run() {
                when {
                    job.isQueued || job.isStarted || job.isCompleted -> onSent()
                    job.isCancelled || job.isFailed -> onStopped()
                    else -> {
                        ticks++
                        if (ticks < 1200) handler.postDelayed(this, 500) else onStopped()
                    }
                }
            }
        }
        handler.postDelayed(check, 500)
    }

    private fun askInkjetStopped(plan: PrintPlan) {
        AlertDialog.Builder(this)
            .setTitle("Bill was not printed")
            .setMessage("The print was cancelled or failed. This bill is not saved yet.")
            .setCancelable(false)
            .setPositiveButton("Print again") { _, _ -> printOnInkjet(plan) }
            .setNeutralButton("Save without printing") { _, _ -> afterInkjetSent(plan) }
            .setNegativeButton("Back to bill") { _, _ -> btnPrint.isEnabled = true }
            .show()
    }

    /** Credit path, step 2: save the bill and stock, then the delivery slip on the thermal printer. */
    private fun afterInkjetSent(plan: PrintPlan) {
        CoroutineScope(Dispatchers.IO).launch {
            val saveError = saveBillAndStock(plan.bill, plan.items)
            withContext(Dispatchers.Main) {
                if (saveError != null) {
                    Toast.makeText(
                        this@BillActivity,
                        "Printed, but the bill/stock was NOT saved: $saveError",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    Toast.makeText(this@BillActivity, "Credit bill sent to the inkjet printer", Toast.LENGTH_SHORT).show()
                }
                incrementBillNumber()
                if (plan.wantSlip && plan.useBluetooth != null) printSlipWithRetry(plan) else goToHome()
            }
        }
    }

    /** The bill is already saved here, so a failed slip is retried instead of starting over. */
    private fun printSlipWithRetry(plan: PrintPlan) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                sendThermal(plan, false, true)
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@BillActivity, "Delivery slip printed", Toast.LENGTH_SHORT).show()
                    goToHome()
                }
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    AlertDialog.Builder(this@BillActivity)
                        .setTitle("Delivery slip not printed")
                        .setMessage((e.message ?: "Printer not reachable") + "\n\nThe credit bill is already saved.")
                        .setCancelable(false)
                        .setPositiveButton("Try again") { _, _ -> printSlipWithRetry(plan) }
                        .setNegativeButton("Skip slip") { _, _ -> goToHome() }
                        .show()
                }
            }
        }
    }

    private fun goToHome() {
        val intent = Intent(this, HomeActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        finish()
    }

    private fun showBillPreview() {
        if (billItems.isEmpty()) {
            Toast.makeText(this, "No items to preview", Toast.LENGTH_SHORT).show()
            return
        }

        val cfg = ReceiptPrinter.config(sharedPref)
        val credit = isCredit()
        val name = etCustomerName.text.toString().trim()
        val phone = normalizePhone(etCustomerPhone.text.toString())
        val address = etCustomerAddress.text.toString().trim()
        val itemsSnapshot = billItems.toList()
        val bill = buildBill(Date(), credit, name, phone, address, itemsSnapshot)
        val showSlip = cbPrintSlip.isChecked
        val showBill = cbPrintBill.isChecked || !showSlip

        CoroutineScope(Dispatchers.IO).launch {
            val previous = if (credit) balanceBefore(phone) else 0.0
            val data = receiptFor(bill, itemsSnapshot, previous)
            val sb = StringBuilder()
            if (showBill) sb.append(ReceiptPrinter.billText(data, cfg.chars))
            if (showSlip) {
                if (sb.isNotEmpty()) sb.append("\n- - - - - - - cut - - - - - - -\n\n")
                sb.append(ReceiptPrinter.slipText(data, cfg.chars))
            }
            withContext(Dispatchers.Main) { showMonospaceDialog("Preview", sb.toString()) }
        }
    }

    private fun showMonospaceDialog(title: String, text: String) {
        val tv = TextView(this)
        tv.typeface = android.graphics.Typeface.MONOSPACE
        tv.textSize = 11f
        tv.text = text
        tv.setPadding(dp(12), dp(8), dp(12), dp(8))
        val scroll = ScrollView(this)
        scroll.addView(tv)
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(scroll)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun requestBluetoothPermissions() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT),
                    REQUEST_BLUETOOTH_PERMISSION
                )
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_BLUETOOTH_PERMISSION) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Bluetooth permission granted", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Bluetooth permission denied", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

// BillAdapter
class BillAdapter(
    private val items: MutableList<BillItem>,
    private val onDelete: (Int) -> Unit
) : RecyclerView.Adapter<BillAdapter.ViewHolder>() {

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvProductName: TextView = itemView.findViewById(R.id.tvProductName)
        val tvQuantity: TextView = itemView.findViewById(R.id.tvQuantity)
        val tvPrice: TextView = itemView.findViewById(R.id.tvPrice)
        val btnDelete: ImageButton = itemView.findViewById(R.id.btnDelete)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_bill_row, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        holder.tvProductName.text = if (item.unit == "bag" && item.locationName != null) {
            "${item.productName} • ${item.locationName}"
        } else {
            item.productName
        }
        val qtyStr = if (item.unit == "kg") {
            "%.2f kg".format(item.quantity)
        } else {
            val bags = (item.quantity / (item.bagSize ?: 1.0)).toInt()
            val bagPrice = item.bagPrice ?: (item.unitPrice * (item.bagSize ?: 1.0))
            "$bags bags @ ₹%.2f".format(bagPrice)
        }
        holder.tvQuantity.text = qtyStr
        holder.tvPrice.text = "₹%.2f".format(item.amount)
        holder.btnDelete.setOnClickListener {
            onDelete(position)
        }
    }

    override fun getItemCount(): Int = items.size
}