package com.example.riceshopbilling

import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.*

/** One credit customer with what they have been billed and have paid. */
data class CreditCustomer(
    val phone: String,
    val name: String,
    val billed: Double,
    val paid: Double
) {
    val balance: Double get() = billed - paid
}

/**
 * Credit customers: who owes how much, record payments, see history.
 * Credit bills are made on the normal billing screen (choose "Credit").
 */
class CreditActivity : AppCompatActivity() {

    private lateinit var db: AppDatabase
    private lateinit var etSearch: EditText
    private lateinit var tvTotal: TextView
    private lateinit var recyclerView: RecyclerView

    private var customers: List<CreditCustomer> = emptyList()
    private var query = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_credit)

        db = AppDatabase.getInstance(this)
        etSearch = findViewById(R.id.etCreditSearch)
        tvTotal = findViewById(R.id.tvCreditTotal)
        recyclerView = findViewById(R.id.recyclerViewCredit)
        recyclerView.layoutManager = LinearLayoutManager(this)

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString() ?: ""
                render()
            }
        })
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun load() {
        CoroutineScope(Dispatchers.IO).launch {
            val billed = db.creditDao().billedByCustomer()
            val paid = db.creditDao().paidByCustomer().associateBy { it.phone }
            val list = billed.map {
                CreditCustomer(it.phone, it.name, it.amount, paid[it.phone]?.amount ?: 0.0)
            }
            withContext(Dispatchers.Main) {
                customers = list.sortedByDescending { it.balance }
                render()
            }
        }
    }

    private fun render() {
        val q = query.trim()
        val shown = customers.filter {
            q.isEmpty() || it.name.contains(q, ignoreCase = true) || it.phone.contains(q)
        }
        val owing = customers.filter { it.balance > 0.004 }
        tvTotal.text = "To collect: ₹%.2f  (%d customers)".format(owing.sumOf { it.balance }, owing.size)
        recyclerView.adapter = CreditAdapter(shown) { showMenu(it) }
    }

    private fun showMenu(c: CreditCustomer) {
        AlertDialog.Builder(this)
            .setTitle("${c.name}  •  ₹%.2f due".format(c.balance))
            .setItems(arrayOf("Record payment", "View bills & payments", "Print statement (A4)")) { _, which ->
                when (which) {
                    0 -> showPaymentDialog(c)
                    1 -> showHistory(c)
                    else -> printStatement(c)
                }
            }
            .show()
    }

    private fun showPaymentDialog(c: CreditCustomer) {
        if (c.balance <= 0.004) {
            Toast.makeText(this, "${c.name} has nothing due", Toast.LENGTH_SHORT).show()
            return
        }

        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)

        val tvInfo = TextView(this)
        tvInfo.text = "Balance due: ₹%.2f".format(c.balance)
        val etAmount = EditText(this)
        etAmount.hint = "Amount received (₹)"
        etAmount.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        val etNote = EditText(this)
        etNote.hint = "Note (optional), e.g. cash / UPI"
        etNote.inputType = InputType.TYPE_CLASS_TEXT
        box.addView(tvInfo)
        box.addView(etAmount)
        box.addView(etNote)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Payment from ${c.name}")
            .setView(box)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.show()

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { btn ->
            val raw = etAmount.text.toString().toDoubleOrNull()
            if (raw == null || raw <= 0) {
                Toast.makeText(this, "Enter the amount received", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val amount = Math.round(raw * 100) / 100.0
            if (amount > c.balance + 0.005) {
                Toast.makeText(this, "More than the balance (₹%.2f)".format(c.balance), Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            btn.isEnabled = false
            val now = Date()
            val payment = CreditPayment(
                customerPhone = c.phone,
                customerName = c.name,
                amount = amount,
                note = etNote.text.toString().trim(),
                date = now.time,
                dateString = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(now)
            )
            CoroutineScope(Dispatchers.IO).launch {
                db.creditDao().insertPayment(payment)
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@CreditActivity, "Payment saved", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                    load()
                }
            }
        }
    }

    /** Account statement on A4 paper: all bills and payments with a running balance. */
    private fun printStatement(c: CreditCustomer) {
        CoroutineScope(Dispatchers.IO).launch {
            val bills = db.creditDao().creditBillsFor(c.phone)
            val pays = db.creditDao().paymentsFor(c.phone)

            val rows = ArrayList<StatementRow>()
            for (b in bills) rows.add(StatementRow(b.date, "Bill #${b.billNumber}", b.total, 0.0))
            for (p in pays) {
                val text = if (p.note.isBlank()) "Payment received" else "Payment received (" + p.note + ")"
                rows.add(StatementRow(p.date, text, 0.0, p.amount))
            }
            rows.sortBy { it.date }
            // bills come newest first, so this is the address from the latest bill
            val address = bills.firstOrNull { it.customerAddress.isNotBlank() }?.customerAddress ?: ""
            val pref = getSharedPreferences("printer_settings", MODE_PRIVATE)
            val style = A4Style(
                PageSpecs.byCode(pref.getString("inkjet_paper", "A4")),
                pref.getString("shop_address", ReceiptPrinter.SHOP_CITY) ?: "",
                pref.getString("bank_details", "") ?: "",
                ""
            )
            val html = A4Html.statementPage(c.name, c.phone, address, rows, Date(), style)

            withContext(Dispatchers.Main) {
                A4Printer.printHtml(
                    this@CreditActivity, html, "Statement " + c.name, A4Printer.mediaFor(style.page.code)
                ) { job ->
                    if (job == null) {
                        Toast.makeText(this@CreditActivity, "Could not open the print screen", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private data class Event(val time: Long, val text: String)

    private fun showHistory(c: CreditCustomer) {
        CoroutineScope(Dispatchers.IO).launch {
            val bills = db.creditDao().creditBillsFor(c.phone)
            val pays = db.creditDao().paymentsFor(c.phone)

            val events = ArrayList<Event>()
            for (b in bills) events.add(Event(b.date, "Bill #${b.billNumber}      +₹%.2f".format(b.total)))
            for (p in pays) {
                val note = if (p.note.isBlank()) "" else "  (${p.note})"
                events.add(Event(p.date, "Payment        -₹%.2f".format(p.amount) + note))
            }
            events.sortByDescending { it.time }

            val fmt = SimpleDateFormat("dd/MM/yy HH:mm", Locale.getDefault())
            val sb = StringBuilder()
            sb.append("Phone: ").append(c.phone).append('\n')
            sb.append("Billed: ₹%.2f   Paid: ₹%.2f\n".format(c.billed, c.paid))
            sb.append("Balance due: ₹%.2f\n\n".format(c.balance))
            if (events.isEmpty()) sb.append("Nothing yet.")
            for (e in events) {
                sb.append(fmt.format(Date(e.time))).append('\n').append("  ").append(e.text).append('\n')
            }

            withContext(Dispatchers.Main) {
                AlertDialog.Builder(this@CreditActivity)
                    .setTitle(c.name)
                    .setMessage(sb.toString())
                    .setPositiveButton("Close", null)
                    .show()
            }
        }
    }
}

class CreditAdapter(
    private val rows: List<CreditCustomer>,
    private val onItemClick: (CreditCustomer) -> Unit
) : RecyclerView.Adapter<CreditAdapter.ViewHolder>() {

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvName: TextView = itemView.findViewById(R.id.tvCreditName)
        val tvPhone: TextView = itemView.findViewById(R.id.tvCreditPhone)
        val tvBalance: TextView = itemView.findViewById(R.id.tvCreditBalance)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_credit_customer, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val c = rows[position]
        holder.tvName.text = c.name
        holder.tvPhone.text = c.phone
        if (c.balance > 0.004) {
            holder.tvBalance.text = "₹%.2f".format(c.balance)
            holder.tvBalance.setTextColor(0xFFC62828.toInt())
        } else {
            holder.tvBalance.text = "Settled"
            holder.tvBalance.setTextColor(0xFF2E7D32.toInt())
        }
        holder.itemView.setOnClickListener { onItemClick(c) }
    }

    override fun getItemCount(): Int = rows.size
}