package com.example.riceshopbilling

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.gson.Gson
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.*

/**
 * Daily report: sales for the selected date plus how stock moved.
 *
 * Stock is rebuilt from the movement ledger (all places together):
 *   opening = everything before this date
 *   closing = opening + received - sold + adjusted
 * Bags are shown as bag counts, loose rice as kg.
 */
class DailyReportActivity : AppCompatActivity() {

    private lateinit var tvReportDate: TextView
    private lateinit var tvTotalSales: TextView
    private lateinit var tvBillCount: TextView
    private lateinit var tvKgSold: TextView
    private lateinit var tvTaxDiscount: TextView
    private lateinit var recyclerViewStock: RecyclerView
    private lateinit var btnPreviousDay: Button
    private lateinit var btnNextDay: Button
    private lateinit var btnToday: Button
    private lateinit var btnShowBills: Button
    private lateinit var btnShareReport: Button
    private lateinit var spinnerLocation: Spinner

    private var places: List<Godown> = emptyList()
    private var selectedPlace: Godown? = null     // null = all places together

    private lateinit var db: AppDatabase
    private var currentDate = Calendar.getInstance()
    private val dateFormat = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
    private val dbDateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

    private var bills: List<Bill> = emptyList()
    private var stockRows: List<StockRow> = emptyList()
    private var totalSales = 0.0
    private var totalSubtotal = 0.0
    private var totalTax = 0.0
    private var totalDiscount = 0.0
    private var totalBagsSold = 0
    private var totalLooseKgSold = 0.0
    private var totalCash = 0.0
    private var totalCredit = 0.0
    private var totalCollected = 0.0
    private var reportDateLabel = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_daily_report)

        initViews()
        db = AppDatabase.getInstance(this)
        loadPlaces()
    }

    /** Fills the place drop-down (All places, Shop, each godown). Choosing one reloads the report. */
    private fun loadPlaces() {
        CoroutineScope(Dispatchers.IO).launch {
            val list = db.stockDao().getGodowns()
            withContext(Dispatchers.Main) {
                places = list
                val names = listOf("All places together") + list.map { it.name }
                val adapter = ArrayAdapter(this@DailyReportActivity, android.R.layout.simple_spinner_item, names)
                adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                spinnerLocation.adapter = adapter
                spinnerLocation.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                        selectedPlace = if (position == 0) null else places[position - 1]
                        updateReport()
                    }

                    override fun onNothingSelected(parent: AdapterView<*>?) {}
                }
            }
        }
    }

    private fun initViews() {
        tvReportDate = findViewById(R.id.tvReportDate)
        tvTotalSales = findViewById(R.id.tvTotalSales)
        tvBillCount = findViewById(R.id.tvBillCount)
        tvKgSold = findViewById(R.id.tvKgSold)
        tvTaxDiscount = findViewById(R.id.tvTaxDiscount)
        recyclerViewStock = findViewById(R.id.recyclerViewStock)
        btnPreviousDay = findViewById(R.id.btnPreviousDay)
        btnNextDay = findViewById(R.id.btnNextDay)
        btnToday = findViewById(R.id.btnToday)
        btnShowBills = findViewById(R.id.btnShowBills)
        btnShareReport = findViewById(R.id.btnShareReport)
        spinnerLocation = findViewById(R.id.spinnerLocation)

        recyclerViewStock.layoutManager = LinearLayoutManager(this)

        btnPreviousDay.setOnClickListener {
            currentDate.add(Calendar.DAY_OF_YEAR, -1)
            updateReport()
        }

        btnNextDay.setOnClickListener {
            currentDate.add(Calendar.DAY_OF_YEAR, 1)
            updateReport()
        }

        btnToday.setOnClickListener {
            currentDate = Calendar.getInstance()
            updateReport()
        }

        btnShowBills.setOnClickListener { showBillsDialog() }
        btnShareReport.setOnClickListener { shareReport() }
    }

    private fun updateReport() {
        val dateStr = dbDateFormat.format(currentDate.time)
        val displayDate = dateFormat.format(currentDate.time)
        reportDateLabel = displayDate
        tvReportDate.text = "📅 $displayDate"
        val place = selectedPlace

        CoroutineScope(Dispatchers.IO).launch {
            val dayBills = db.billDao().getBillsByDate(dateStr)
            val products = db.productDao().getAllProducts()
            val before = if (place == null) db.stockDao().stockBefore(dateStr)
            else db.stockDao().stockBeforeAt(dateStr, place.id)
            val allMovements = db.stockDao().movementsForDate(dateStr)
            val movements = if (place == null) allMovements
            else allMovements.filter { it.locationId == place.id }

            val rows = buildStockRows(products, before, movements)

            var sales = 0.0
            var subtotal = 0.0
            var tax = 0.0
            var discount = 0.0
            var bagsSold = 0
            var looseKg = 0.0
            var cash = 0.0
            var credit = 0.0
            val shownBills = ArrayList<Bill>()
            for (bill in dayBills) {
                val items = parseItems(bill.itemsJson)
                val isCreditBill = bill.paymentType == Bill.PAYMENT_CREDIT
                if (place == null) {
                    shownBills.add(bill)
                    if (isCreditBill) credit += bill.total else cash += bill.total
                    sales += bill.total
                    subtotal += bill.subtotal
                    tax += bill.tax
                    discount += bill.discount
                    for (item in items) {
                        if (item.unit == "bag") {
                            bagsSold += Math.round(item.quantity / (item.bagSize ?: 1.0)).toInt()
                        } else {
                            looseKg += item.quantity
                        }
                    }
                } else {
                    // one place only: count just the lines that came from that place
                    var touched = false
                    for (item in items) {
                        val itemPlace = if (item.unit == "bag") (item.locationId ?: StockOps.SHOP_ID) else StockOps.SHOP_ID
                        if (itemPlace != place.id) continue
                        touched = true
                        sales += item.amount
                        subtotal += item.amount
                        if (isCreditBill) credit += item.amount else cash += item.amount
                        if (item.unit == "bag") {
                            bagsSold += Math.round(item.quantity / (item.bagSize ?: 1.0)).toInt()
                        } else {
                            looseKg += item.quantity
                        }
                    }
                    if (touched) shownBills.add(bill)
                }
            }

            val collected = if (place == null) db.creditDao().collectedOn(dateStr) else 0.0

            withContext(Dispatchers.Main) {
                bills = shownBills
                stockRows = rows
                totalSales = sales
                totalSubtotal = subtotal
                totalTax = tax
                totalDiscount = discount
                totalBagsSold = bagsSold
                totalLooseKgSold = looseKg
                totalCash = cash
                totalCredit = credit
                totalCollected = collected

                tvTotalSales.text = "₹%.2f".format(sales)
                tvBillCount.text = shownBills.size.toString()
                tvKgSold.text = "$bagsSold bags\n%.2f kg".format(looseKg)
                tvTaxDiscount.text = if (place == null) {
                    ("Subtotal ₹%.2f   •   Tax ₹%.2f   •   Discount ₹%.2f\n" +
                            "Cash ₹%.2f   •   Credit ₹%.2f   •   Credit collected ₹%.2f")
                        .format(subtotal, tax, discount, cash, credit, collected)
                } else {
                    "Only items sold from this place (tax and discount are on the whole bill)\n" +
                            "Cash ₹%.2f   •   Credit ₹%.2f".format(cash, credit)
                }

                recyclerViewStock.adapter = StockReportAdapter(rows)
            }
        }
    }

    private fun parseItems(json: String?): List<BillItem> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            Gson().fromJson(json, Array<BillItem>::class.java)?.toList() ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    private data class StockKey(val productId: Int, val bucket: String, val bagSize: Int)

    private fun buildStockRows(
        products: List<Product>,
        before: List<QtyRow>,
        movements: List<StockMovement>
    ): List<StockRow> {
        val names = HashMap<Int, String>()
        products.forEach { names[it.id] = it.name }
        // products deleted from the catalogue still show if they moved today
        movements.forEach { if (!names.containsKey(it.productId)) names[it.productId] = it.productName }

        val opening = HashMap<StockKey, Double>()
        for (r in before) opening[StockKey(r.productId, r.bucket, r.bagSize)] = r.qty

        val byKey = movements.groupBy { StockKey(it.productId, it.bucket, it.bagSize) }
        val keys = LinkedHashSet<StockKey>()
        keys.addAll(opening.keys)
        keys.addAll(byKey.keys)

        val rows = ArrayList<StockRow>()
        for (key in keys) {
            val isBag = key.bucket == StockMovement.BUCKET_BAG
            fun q(m: StockMovement): Double = if (isBag) m.bags.toDouble() else m.quantityKg

            val list = byKey[key].orEmpty()
            val received = list.filter { it.type == StockMovement.TYPE_RECEIVE }.sumOf { q(it) }
            val sold = -list.filter { it.type == StockMovement.TYPE_SALE }.sumOf { q(it) }
            val adjusted = list.filter {
                it.type != StockMovement.TYPE_RECEIVE && it.type != StockMovement.TYPE_SALE
            }.sumOf { q(it) }
            val open = opening[key] ?: 0.0
            val close = open + received - sold + adjusted

            if (open == 0.0 && received == 0.0 && sold == 0.0 && adjusted == 0.0 && close == 0.0) continue

            val base = names[key.productId] ?: "Item #${key.productId}"
            val label = if (isBag) "$base ${key.bagSize}kg bag" else "$base (loose kg)"
            rows.add(StockRow(label, open, received, sold, adjusted, close, isLoose = !isBag))
        }
        return rows.sortedWith(compareBy({ it.name.lowercase() }))
    }

    private fun showBillsDialog() {
        if (bills.isEmpty()) {
            Toast.makeText(this, "No bills on this date", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = bills.map {
            val tag = if (it.paymentType == Bill.PAYMENT_CREDIT) "  (Credit: ${it.customerName})" else ""
            "Bill #${it.billNumber}    ₹%.2f".format(it.total) + tag
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Bills on $reportDateLabel")
            .setItems(labels) { _, which -> showBillDetails(bills[which]) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showBillDetails(bill: Bill) {
        val items = parseItems(bill.itemsJson)

        val sb = StringBuilder()
        sb.appendLine("Bill #${bill.billNumber}")
        sb.appendLine("Date: ${SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(bill.date))}")
        if (bill.paymentType == Bill.PAYMENT_CREDIT) sb.appendLine("CREDIT BILL")
        if (bill.customerName.isNotBlank()) sb.appendLine("Customer: ${bill.customerName}")
        if (bill.customerPhone.isNotBlank()) sb.appendLine("Phone: ${bill.customerPhone}")
        if (bill.customerAddress.isNotBlank()) sb.appendLine("Address: ${bill.customerAddress}")
        sb.appendLine("----------------------")
        sb.appendLine(String.format("%-14s %9s %8s", "Item", "Qty", "Amount"))
        sb.appendLine("----------------------")
        for (item in items) {
            val qty = if (item.unit == "bag") {
                "${Math.round(item.quantity / (item.bagSize ?: 1.0))} bags"
            } else {
                "%.2f kg".format(item.quantity)
            }
            sb.appendLine(String.format("%-14s %9s %8.2f", item.productName.take(14), qty, item.amount))
        }
        sb.appendLine("----------------------")
        sb.appendLine("Subtotal: ₹${String.format("%.2f", bill.subtotal)}")
        if (bill.tax > 0) sb.appendLine("Tax: ₹${String.format("%.2f", bill.tax)}")
        if (bill.discount > 0) sb.appendLine("Discount: ₹${String.format("%.2f", bill.discount)}")
        sb.appendLine("----------------------")
        sb.appendLine("Total: ₹${String.format("%.2f", bill.total)}")

        AlertDialog.Builder(this)
            .setTitle("Bill Details")
            .setMessage(sb.toString())
            .setPositiveButton("Close", null)
            .show()
    }

    private fun shareReport() {
        if (bills.isEmpty() && stockRows.isEmpty()) {
            Toast.makeText(this, "Nothing to share for this date", Toast.LENGTH_SHORT).show()
            return
        }

        val sb = StringBuilder()
        sb.appendLine("Gani Anbu Store — $reportDateLabel")
        selectedPlace?.let { sb.appendLine("Place: ${it.name}") }
        sb.appendLine("========== SALES ==========")
        sb.appendLine("Bills: ${bills.size}")
        sb.appendLine("Subtotal: ₹%.2f".format(totalSubtotal))
        sb.appendLine("Tax: ₹%.2f".format(totalTax))
        sb.appendLine("Discount: ₹%.2f".format(totalDiscount))
        sb.appendLine("Total sales: ₹%.2f".format(totalSales))
        sb.appendLine("  Cash: ₹%.2f".format(totalCash))
        sb.appendLine("  Credit: ₹%.2f".format(totalCredit))
        if (selectedPlace == null) sb.appendLine("Credit collected today: ₹%.2f".format(totalCollected))
        sb.appendLine("Sold: $totalBagsSold bags + %.2f kg loose".format(totalLooseKgSold))
        sb.appendLine()
        sb.appendLine("========== STOCK ==========")
        if (stockRows.isEmpty()) {
            sb.appendLine("No stock movements on this date")
        } else {
            for (row in stockRows) {
                sb.appendLine(row.name)
                sb.appendLine(
                    "  open ${row.fmt(row.opening)} | in ${row.fmt(row.received)} | " +
                            "sold ${row.fmt(row.sold)} | adj ${row.fmt(row.adjusted)} | " +
                            "close ${row.fmt(row.closing)}"
                )
            }
        }

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, sb.toString())
        }
        startActivity(Intent.createChooser(intent, "Share report"))
    }
}

/** One line of the stock table. Bag rows are whole bags, loose rows are kg. */
data class StockRow(
    val name: String,
    val opening: Double,
    val received: Double,
    val sold: Double,
    val adjusted: Double,
    val closing: Double,
    val isLoose: Boolean = false
) {
    fun fmt(v: Double): String =
        if (isLoose) "%.2f".format(v) else Math.round(v).toString()
}

class StockReportAdapter(
    private val rows: List<StockRow>
) : RecyclerView.Adapter<StockReportAdapter.ViewHolder>() {

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvName: TextView = itemView.findViewById(R.id.tvStockName)
        val tvOpening: TextView = itemView.findViewById(R.id.tvStockOpening)
        val tvIn: TextView = itemView.findViewById(R.id.tvStockIn)
        val tvSold: TextView = itemView.findViewById(R.id.tvStockSold)
        val tvAdj: TextView = itemView.findViewById(R.id.tvStockAdj)
        val tvClosing: TextView = itemView.findViewById(R.id.tvStockClosing)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_stock_report, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val row = rows[position]
        holder.tvName.text = row.name
        holder.tvOpening.text = row.fmt(row.opening)
        holder.tvIn.text = row.fmt(row.received)
        holder.tvSold.text = row.fmt(row.sold)
        holder.tvAdj.text = if (row.adjusted == 0.0) "0" else
            (if (row.adjusted > 0) "+" else "") + row.fmt(row.adjusted)
        holder.tvClosing.text = row.fmt(row.closing)
        holder.tvClosing.setTextColor(
            if (row.closing < 0) 0xFFF44336.toInt() else 0xFF333333.toInt()
        )
    }

    override fun getItemCount(): Int = rows.size
}