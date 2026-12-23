package com.example.riceshopbilling

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.*

/**
 * Stock screen: Shop + godowns.
 *
 *  - Rice in bags is counted in whole bags, per bag size, per place.
 *  - Loose rice (sold by the kg) is counted in kg, in the Shop only.
 *  - "Open bags" moves bags into loose kg.
 */
class GodownActivity : AppCompatActivity() {

    private enum class Action { RECEIVE, TRANSFER, OPEN, COUNT, LOOSE }

    private lateinit var db: AppDatabase
    private lateinit var tvSummary: TextView
    private lateinit var etSearch: EditText
    private lateinit var tabs: LinearLayout
    private lateinit var recyclerView: RecyclerView

    private var locations: List<Godown> = emptyList()
    private var products: List<Product> = emptyList()
    private var bagRows: List<BagStock> = emptyList()
    private var looseKg: Map<Int, Double> = emptyMap()

    private var selectedLocationId: Int? = null   // null = All
    private var query = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_godown)

        db = AppDatabase.getInstance(this)
        tvSummary = findViewById(R.id.tvGodownSummary)
        etSearch = findViewById(R.id.etGodownSearch)
        tabs = findViewById(R.id.layoutLocationTabs)
        recyclerView = findViewById(R.id.recyclerViewGodown)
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
        loadAll()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    // ---------------------------------------------------------------- loading

    private fun loadAll() {
        CoroutineScope(Dispatchers.IO).launch {
            val locs = db.stockDao().getGodowns()
            val prods = db.productDao().getAllProducts().sortedBy { it.name.lowercase() }
            val bags = db.stockDao().allBagStock()
            val loose = db.stockDao().allLoose().associate { it.productId to it.kg }
            withContext(Dispatchers.Main) {
                locations = locs
                products = prods
                bagRows = bags
                looseKg = loose
                val sel = selectedLocationId
                if (sel != null && locs.none { it.id == sel }) selectedLocationId = null
                buildTabs()
                render()
            }
        }
    }

    // ------------------------------------------------------------------- tabs

    private fun buildTabs() {
        tabs.removeAllViews()
        addTab("All", selectedLocationId == null, {
            selectedLocationId = null
            buildTabs(); render()
        }, null)
        for (g in locations) {
            addTab(g.name, selectedLocationId == g.id, {
                selectedLocationId = g.id
                buildTabs(); render()
            }, { showGodownMenu(g) })
        }
        addTab("+ Add godown", false, { showAddGodownDialog() }, null)
    }

    private fun addTab(label: String, selected: Boolean, onClick: () -> Unit, onLong: (() -> Unit)?) {
        val tv = TextView(this)
        tv.text = label
        tv.textSize = 15f
        tv.setPadding(dp(16), dp(8), dp(16), dp(8))
        tv.setTextColor(if (selected) Color.WHITE else Color.parseColor("#333333"))
        val bg = GradientDrawable()
        bg.cornerRadius = dp(20).toFloat()
        bg.setColor(Color.parseColor(if (selected) "#1976D2" else "#E0E0E0"))
        tv.background = bg
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.marginEnd = dp(8)
        tv.layoutParams = lp
        tv.setOnClickListener { onClick() }
        if (onLong != null) {
            tv.setOnLongClickListener { onLong(); true }
        }
        tabs.addView(tv)
    }

    private fun showAddGodownDialog() {
        val et = EditText(this)
        et.hint = "Godown name"
        et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        val box = FrameLayout(this)
        box.setPadding(dp(20), dp(8), dp(20), 0)
        box.addView(et)

        AlertDialog.Builder(this)
            .setTitle("Add godown")
            .setView(box)
            .setPositiveButton("Add") { _, _ ->
                val name = et.text.toString().trim()
                if (name.isEmpty()) {
                    toast("Enter a name"); return@setPositiveButton
                }
                if (locations.any { it.name.equals(name, ignoreCase = true) }) {
                    toast("That name already exists"); return@setPositiveButton
                }
                CoroutineScope(Dispatchers.IO).launch {
                    val id = db.stockDao().insertGodown(Godown(name = name))
                    withContext(Dispatchers.Main) {
                        selectedLocationId = id.toInt()
                        loadAll()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showGodownMenu(g: Godown) {
        if (g.isShop) {
            toast("The Shop cannot be renamed or deleted")
            return
        }
        AlertDialog.Builder(this)
            .setTitle(g.name)
            .setItems(arrayOf("Rename", "Delete")) { _, which ->
                if (which == 0) showRenameGodownDialog(g) else confirmDeleteGodown(g)
            }
            .show()
    }

    private fun showRenameGodownDialog(g: Godown) {
        val et = EditText(this)
        et.setText(g.name)
        et.setSelection(et.text.length)
        et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        val box = FrameLayout(this)
        box.setPadding(dp(20), dp(8), dp(20), 0)
        box.addView(et)

        AlertDialog.Builder(this)
            .setTitle("Rename godown")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val name = et.text.toString().trim()
                if (name.isEmpty()) {
                    toast("Enter a name"); return@setPositiveButton
                }
                if (locations.any { it.id != g.id && it.name.equals(name, ignoreCase = true) }) {
                    toast("That name already exists"); return@setPositiveButton
                }
                CoroutineScope(Dispatchers.IO).launch {
                    db.stockDao().renameGodown(g.id, name)
                    withContext(Dispatchers.Main) { loadAll() }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDeleteGodown(g: Godown) {
        CoroutineScope(Dispatchers.IO).launch {
            val bags = db.stockDao().bagsInLocation(g.id)
            withContext(Dispatchers.Main) {
                if (bags > 0) {
                    toast("${g.name} still has $bags bags. Transfer them out first.")
                } else {
                    AlertDialog.Builder(this@GodownActivity)
                        .setTitle("Delete ${g.name}?")
                        .setMessage("It has no stock. Its past history stays in reports.")
                        .setPositiveButton("Delete") { _, _ ->
                            CoroutineScope(Dispatchers.IO).launch {
                                db.stockDao().deleteGodown(g.id)
                                withContext(Dispatchers.Main) { loadAll() }
                            }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }
        }
    }

    // ------------------------------------------------------------------- list

    private fun render() {
        val q = query.trim()
        val sel = selectedLocationId
        val showLoose = sel == null || locations.firstOrNull { it.id == sel }?.isShop == true
        val locName = locations.associate { it.id to it.name }

        val rows = ArrayList<GodownRow>()
        var totalBags = 0
        var totalLoose = 0.0

        for (p in products) {
            if (q.isNotEmpty() && !p.name.contains(q, ignoreCase = true)) continue

            val mine = bagRows.filter { it.productId == p.id && (sel == null || it.locationId == sel) }
            val lines = ArrayList<String>()

            for ((size, list) in mine.groupBy { it.bagSize }.toSortedMap()) {
                val total = list.sumOf { it.bags }
                totalBags += total
                var line = "$size kg bag:  $total bags"
                if (sel == null && locations.size > 1) {
                    val parts = list.sortedBy { it.locationId }
                        .joinToString(", ") { "${locName[it.locationId] ?: "?"} ${it.bags}" }
                    line += "   ($parts)"
                }
                lines.add(line)
            }

            if (showLoose) {
                val kg = looseKg[p.id] ?: 0.0
                if (kg != 0.0) {
                    totalLoose += kg
                    lines.add("Loose:  %.2f kg".format(kg))
                }
            }
            rows.add(GodownRow(p, lines))
        }

        // items that have stock first
        rows.sortWith(compareBy({ it.lines.isEmpty() }, { it.product.name.lowercase() }))

        val scope = if (sel == null) "All places" else (locName[sel] ?: "")
        val loosePart = if (showLoose) "  •  loose %.2f kg".format(totalLoose) else ""
        tvSummary.text = "$scope:  $totalBags bags$loosePart"

        recyclerView.adapter = GodownStockAdapter(rows) { row -> openActionMenu(row.product) }
    }

    // ---------------------------------------------------------------- actions

    private fun openActionMenu(product: Product) {
        val actions = arrayOf(
            "Receive bags",
            "Transfer bags",
            "Open bags → loose",
            "Count bags (stock taking)",
            "Set loose kg (stock taking)",
            "History"
        )
        AlertDialog.Builder(this)
            .setTitle(product.name)
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> showEntryDialog(product, Action.RECEIVE)
                    1 -> if (locations.size < 2) toast("Add a godown first")
                    else showEntryDialog(product, Action.TRANSFER)
                    2 -> showEntryDialog(product, Action.OPEN)
                    3 -> showEntryDialog(product, Action.COUNT)
                    4 -> showEntryDialog(product, Action.LOOSE)
                    5 -> showHistory(product)
                }
            }
            .show()
    }

    private fun bagsAt(productId: Int, locationId: Int, size: Int): Int =
        bagRows.firstOrNull {
            it.productId == productId && it.locationId == locationId && it.bagSize == size
        }?.bags ?: 0

    private fun locName(id: Int): String = locations.firstOrNull { it.id == id }?.name ?: "?"

    private fun showEntryDialog(product: Product, action: Action) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_stock_entry, null)

        val tvName = view.findViewById<TextView>(R.id.tvStockProductName)
        val tvCurrent = view.findViewById<TextView>(R.id.tvCurrentStock)
        val tvFromLabel = view.findViewById<TextView>(R.id.tvStockFromLabel)
        val spinnerFrom = view.findViewById<Spinner>(R.id.spinnerStockLocation)
        val layoutTo = view.findViewById<LinearLayout>(R.id.layoutStockTo)
        val spinnerTo = view.findViewById<Spinner>(R.id.spinnerStockToLocation)
        val layoutSize = view.findViewById<LinearLayout>(R.id.layoutStockBagSize)
        val spinnerSize = view.findViewById<Spinner>(R.id.spinnerStockBagSize)
        val etQty = view.findViewById<EditText>(R.id.etStockQty)
        val etNote = view.findViewById<EditText>(R.id.etStockNote)
        val tvPreview = view.findViewById<TextView>(R.id.tvStockPreview)

        tvName.text = product.name

        // ---- spinners
        val names = locations.map { it.name }
        fun spinnerAdapter(items: List<String>) =
            ArrayAdapter(this, android.R.layout.simple_spinner_item, items).also {
                it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }

        spinnerFrom.adapter = spinnerAdapter(names)
        spinnerTo.adapter = spinnerAdapter(names)
        spinnerSize.adapter = spinnerAdapter(StockOps.BAG_SIZES.map { "$it kg bag" })

        val startId = selectedLocationId ?: StockOps.SHOP_ID
        val startIndex = locations.indexOfFirst { it.id == startId }.coerceAtLeast(0)
        spinnerFrom.setSelection(startIndex)
        spinnerTo.setSelection(if (locations.size > 1 && startIndex == 0) 1 else 0)
        spinnerSize.setSelection(StockOps.BAG_SIZES.indexOf(25).coerceAtLeast(0))

        // ---- which controls this action needs
        when (action) {
            Action.RECEIVE -> {
                tvFromLabel.text = "Receive into"
                etQty.hint = "Number of bags"
            }
            Action.TRANSFER -> {
                tvFromLabel.text = "From"
                etQty.hint = "Number of bags to move"
            }
            Action.OPEN -> {
                tvFromLabel.text = "Open bags in"
                etQty.hint = "Number of bags to open"
            }
            Action.COUNT -> {
                tvFromLabel.text = "Location"
                etQty.hint = "Bags you counted"
            }
            Action.LOOSE -> {
                etQty.hint = "Loose kg you measured"
            }
        }
        if (action == Action.LOOSE) {
            tvFromLabel.visibility = View.GONE
            spinnerFrom.visibility = View.GONE
            layoutSize.visibility = View.GONE
            etQty.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        } else {
            etQty.inputType = InputType.TYPE_CLASS_NUMBER
        }
        layoutTo.visibility = if (action == Action.TRANSFER) View.VISIBLE else View.GONE

        fun fromId() = locations[spinnerFrom.selectedItemPosition].id
        fun toId() = locations[spinnerTo.selectedItemPosition].id
        fun size() = StockOps.BAG_SIZES[spinnerSize.selectedItemPosition]

        fun refresh() {
            val s = size()
            val from = fromId()
            val to = toId()
            val txt = etQty.text.toString()
            val qi = txt.toIntOrNull() ?: 0
            val qd = txt.toDoubleOrNull() ?: 0.0
            val loose = looseKg[product.id] ?: 0.0
            when (action) {
                Action.RECEIVE -> {
                    val have = bagsAt(product.id, from, s)
                    tvCurrent.text = "Now in ${locName(from)}: $have bags of $s kg"
                    tvPreview.text = "After receiving: ${have + qi} bags"
                }
                Action.TRANSFER -> {
                    val a = bagsAt(product.id, from, s)
                    val b = bagsAt(product.id, to, s)
                    tvCurrent.text = "${locName(from)}: $a bags  •  ${locName(to)}: $b bags  ($s kg bags)"
                    tvPreview.text = "After: ${locName(from)} ${a - qi}  •  ${locName(to)} ${b + qi}"
                }
                Action.OPEN -> {
                    val a = bagsAt(product.id, from, s)
                    tvCurrent.text = "${locName(from)}: $a bags of $s kg  •  Loose now: %.2f kg".format(loose)
                    tvPreview.text = "After: ${a - qi} bags left, loose %.2f kg".format(loose + qi * s)
                }
                Action.COUNT -> {
                    val a = bagsAt(product.id, from, s)
                    tvCurrent.text = "App shows ${locName(from)}: $a bags of $s kg"
                    tvPreview.text = if (txt.isBlank()) "" else "Change: %+d bags".format(qi - a)
                }
                Action.LOOSE -> {
                    tvCurrent.text = "Loose now: %.2f kg".format(loose)
                    tvPreview.text = if (txt.isBlank()) "" else "Change: %+.2f kg".format(qd - loose)
                }
            }
        }

        val selListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) = refresh()
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        spinnerFrom.onItemSelectedListener = selListener
        spinnerTo.onItemSelectedListener = selListener
        spinnerSize.onItemSelectedListener = selListener
        etQty.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = refresh()
        })
        refresh()

        val title = when (action) {
            Action.RECEIVE -> "Receive bags"
            Action.TRANSFER -> "Transfer bags"
            Action.OPEN -> "Open bags → loose"
            Action.COUNT -> "Count bags"
            Action.LOOSE -> "Set loose kg"
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(view)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.show()

        // set here so the dialog stays open when the input is wrong
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { saveBtn ->
            val txt = etQty.text.toString().trim()
            val note = etNote.text.toString().trim()
            val from = fromId()
            val to = toId()
            val s = size()

            val bags = txt.toIntOrNull()
            val kg = txt.toDoubleOrNull()

            when (action) {
                Action.COUNT -> if (bags == null || bags < 0) {
                    toast("Enter a whole number of bags"); return@setOnClickListener
                }
                Action.LOOSE -> if (kg == null || kg < 0) {
                    toast("Enter the loose kg"); return@setOnClickListener
                }
                else -> if (bags == null || bags <= 0) {
                    toast("Enter a whole number of bags"); return@setOnClickListener
                }
            }

            saveBtn.isEnabled = false
            CoroutineScope(Dispatchers.IO).launch {
                val error: String? = try {
                    when (action) {
                        Action.RECEIVE -> StockOps.receiveBags(db, product, from, s, bags!!, note)
                        Action.TRANSFER -> StockOps.transferBags(db, product, from, to, s, bags!!, note)
                        Action.OPEN -> StockOps.openBags(db, product, from, s, bags!!, note)
                        Action.COUNT -> StockOps.setBagCount(db, product, from, s, bags!!, note)
                        Action.LOOSE -> StockOps.setLoose(db, product, kg!!, note)
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    e.message ?: "Could not save"
                }
                withContext(Dispatchers.Main) {
                    if (error != null) {
                        toast(error)
                        saveBtn.isEnabled = true
                    } else {
                        toast("Saved")
                        dialog.dismiss()
                        loadAll()
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- history

    private fun showHistory(product: Product) {
        CoroutineScope(Dispatchers.IO).launch {
            val moves = db.stockDao().movementsForProduct(product.id, 50)
            val sb = StringBuilder()
            if (moves.isEmpty()) {
                sb.append("No stock movements yet.")
            } else {
                val fmt = SimpleDateFormat("dd/MM/yy HH:mm", Locale.getDefault())
                for (m in moves) {
                    val what = when (m.type) {
                        StockMovement.TYPE_RECEIVE -> "Received"
                        StockMovement.TYPE_SALE -> "Sold"
                        StockMovement.TYPE_ADJUST -> "Adjusted"
                        StockMovement.TYPE_TRANSFER_OUT -> "Moved out"
                        StockMovement.TYPE_TRANSFER_IN -> "Moved in"
                        StockMovement.TYPE_OPEN -> "Opened"
                        else -> m.type
                    }
                    val qty = if (m.bucket == StockMovement.BUCKET_BAG) {
                        "%+d × %d kg bag (%s)".format(m.bags, m.bagSize, locName(m.locationId))
                    } else {
                        "%+.2f kg loose".format(m.quantityKg)
                    }
                    sb.append(fmt.format(Date(m.date))).append("\n  ")
                        .append(what).append(": ").append(qty)
                    if (m.note.isNotBlank()) sb.append("  — ").append(m.note)
                    sb.append("\n")
                }
            }
            withContext(Dispatchers.Main) {
                AlertDialog.Builder(this@GodownActivity)
                    .setTitle("${product.name} — last movements")
                    .setMessage(sb.toString())
                    .setPositiveButton("Close", null)
                    .show()
            }
        }
    }
}

/** One product on the stock screen, with its already-formatted stock lines. */
data class GodownRow(val product: Product, val lines: List<String>)

class GodownStockAdapter(
    private val rows: List<GodownRow>,
    private val onItemClick: (GodownRow) -> Unit
) : RecyclerView.Adapter<GodownStockAdapter.ViewHolder>() {

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvName: TextView = itemView.findViewById(R.id.tvGodownName)
        val tvDetail: TextView = itemView.findViewById(R.id.tvGodownBags)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_godown_stock, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val row = rows[position]
        holder.tvName.text = row.product.name
        if (row.lines.isEmpty()) {
            holder.tvDetail.text = "No stock — tap to receive"
            holder.tvDetail.setTextColor(0xFFF44336.toInt())
        } else {
            holder.tvDetail.text = row.lines.joinToString("\n")
            holder.tvDetail.setTextColor(0xFF333333.toInt())
        }
        holder.itemView.setOnClickListener { onItemClick(row) }
    }

    override fun getItemCount(): Int = rows.size
}