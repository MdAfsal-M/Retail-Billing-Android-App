package com.example.riceshopbilling

import android.content.SharedPreferences
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Everything a printed bill or delivery slip needs. */
data class ReceiptData(
    val billNumber: Int,
    val date: Date,
    val items: List<BillItem>,
    val subtotal: Double,
    val taxPercent: Double,
    val taxAmount: Double,
    val discount: Double,
    val grandTotal: Double,
    val isCredit: Boolean,
    val customerName: String,
    val customerPhone: String,
    val customerAddress: String,
    val previousBalance: Double = 0.0     // credit bills: what the customer owed before this bill
)

/**
 * chars     = characters that fit on one line (3-inch / 72 mm printer: 42, or 48 on some)
 * feedLines = blank lines fed before the cutter, so the cut falls BELOW the last printed line
 */
class PrinterConfig(val chars: Int, val feedLines: Int)

/**
 * Builds the two paper documents and sends them to the printer.
 *
 *  - Bill           : items with price and amount, totals, payment type.
 *  - Delivery slip  : items, quantity and godown only. NO prices or amounts.
 */
object ReceiptPrinter {

    const val SHOP_NAME = "Gani Anbu Store"
    const val SHOP_CITY = "Dindigul"
    const val SHOP_PHONE = "Phone: 9842125936,8870430799"

    fun config(pref: SharedPreferences): PrinterConfig {
        val chars = (pref.getString("paper_chars", "42")?.toIntOrNull() ?: 42).coerceIn(24, 64)
        val feed = (pref.getString("cut_feed", "8")?.toIntOrNull() ?: 8).coerceIn(0, 30)
        return PrinterConfig(chars, feed)
    }

    // ------------------------------------------------------------ text helpers

    private fun f2(v: Double): String = String.format(Locale.US, "%.2f", v)

    private fun dashes(w: Int): String = "-".repeat(w)

    private fun center(s: String, w: Int): String {
        val t = s.take(w)
        return " ".repeat((w - t.length) / 2) + t
    }

    /** [left] at the left edge and [right] at the right edge of one line. */
    private fun lr(left: String, right: String, w: Int): String {
        val maxLeft = (w - right.length - 1).coerceAtLeast(1)
        val l = left.take(maxLeft)
        val gap = (w - l.length - right.length).coerceAtLeast(1)
        return l + " ".repeat(gap) + right
    }

    // Breaks text into lines of at most [width] characters, at spaces where possible.
    private fun wrapWords(text: String, width: Int): List<String> {
        val lines = ArrayList<String>()
        var cur = ""
        for (word in text.trim().split(' ').filter { it.isNotEmpty() }) {
            var w = word
            while (w.length > width) {            // a single very long word is cut
                if (cur.isNotEmpty()) { lines.add(cur); cur = "" }
                lines.add(w.take(width))
                w = w.drop(width)
            }
            cur = when {
                cur.isEmpty() -> w
                cur.length + 1 + w.length <= width -> cur + " " + w
                else -> { lines.add(cur); w }
            }
        }
        if (cur.isNotEmpty()) lines.add(cur)
        return lines
    }

    private fun bagsOf(i: BillItem): Int = Math.round(i.quantity / (i.bagSize ?: 1.0)).toInt()

    private fun qtyText(i: BillItem): String =
        if (i.unit == "bag") {
            val b = bagsOf(i)
            "$b ${if (b == 1) "bag" else "bags"}"
        } else {
            f2(i.quantity) + " kg"
        }

    private fun priceText(i: BillItem): String =
        if (i.unit == "bag") f2(i.bagPrice ?: (i.unitPrice * (i.bagSize ?: 1.0))) else f2(i.unitPrice)

    private fun customerLines(d: ReceiptData, w: Int, sb: StringBuilder) {
        if (d.customerName.isNotBlank()) {
            for (line in "Customer: ${d.customerName}".chunked(w)) sb.append(line).append('\n')
        }
        if (d.customerPhone.isNotBlank()) sb.append("Phone: ").append(d.customerPhone).append('\n')
        if (d.customerAddress.isNotBlank()) {
            for (line in "Address: ${d.customerAddress}".chunked(w)) sb.append(line).append('\n')
        }
    }

    private fun header(sb: StringBuilder, w: Int, withPhone: Boolean) {
        sb.append(center(SHOP_NAME, w)).append('\n')
        sb.append(center(SHOP_CITY, w)).append('\n')
        if (withPhone) sb.append(center(SHOP_PHONE, w)).append('\n')
    }

    // --------------------------------------------------------------- the bill

    fun billText(d: ReceiptData, w: Int): String {
        val dateStr = SimpleDateFormat("dd/MM/yyyy", Locale.US).format(d.date)
        val timeStr = SimpleDateFormat("HH:mm", Locale.US).format(d.date)
        val sb = StringBuilder()

        header(sb, w, true)
        sb.append(dashes(w)).append('\n')
        sb.append(lr("Date: $dateStr", "Time: $timeStr", w)).append('\n')
        sb.append(lr("Bill #${d.billNumber}", if (d.isCredit) "CREDIT BILL" else "CASH BILL", w)).append('\n')
        customerLines(d, w, sb)
        sb.append(dashes(w)).append('\n')

        for (i in d.items) {
            for (line in i.productName.ifBlank { "-" }.chunked(w)) sb.append(line).append('\n')
            sb.append(lr("  ${qtyText(i)} @ ${priceText(i)}", f2(i.amount), w)).append('\n')
        }

        sb.append(dashes(w)).append('\n')
        sb.append(lr("Subtotal:", f2(d.subtotal), w)).append('\n')
        if (d.taxAmount > 0.0) {
            sb.append(lr("Tax (${f2(d.taxPercent)}%):", f2(d.taxAmount), w)).append('\n')
        }
        if (d.discount > 0.0) {
            sb.append(lr("Discount:", f2(d.discount), w)).append('\n')
        }
        sb.append(dashes(w)).append('\n')
        sb.append(lr("GRAND TOTAL:", f2(d.grandTotal), w)).append('\n')

        if (d.isCredit) {
            sb.append(lr("Previous balance:", f2(d.previousBalance), w)).append('\n')
            sb.append(lr("TOTAL DUE:", f2(d.previousBalance + d.grandTotal), w)).append('\n')
        }

        sb.append(dashes(w)).append('\n')
        sb.append(center("Thank you, visit again!", w)).append('\n')
        return sb.toString()
    }

    // ---------------------------------------------------------- delivery slip

    fun slipText(d: ReceiptData, w: Int): String {
        val dateStr = SimpleDateFormat("dd/MM/yyyy", Locale.US).format(d.date)
        val timeStr = SimpleDateFormat("HH:mm", Locale.US).format(d.date)
        val sb = StringBuilder()

        header(sb, w, false)
        sb.append(center("DELIVERY SLIP", w)).append('\n')
        sb.append(dashes(w)).append('\n')
        sb.append(lr("Date: $dateStr", "Time: $timeStr", w)).append('\n')
        sb.append("Bill #").append(d.billNumber).append('\n')
        customerLines(d, w, sb)
        sb.append(dashes(w)).append('\n')
        // three columns: Item | Qty | Godown  (long text wraps inside its own column)
        val gw = (w * 0.26).toInt().coerceAtLeast(8)
        val qw = (w * 0.26).toInt().coerceAtLeast(9)
        val iw = (w - gw - qw - 2).coerceAtLeast(8)
        fun row(item: String, qty: String, place: String) {
            val a = wrapWords(item, iw)
            val q = wrapWords(qty, qw)
            val g = wrapWords(place, gw)
            val n = maxOf(a.size, q.size, g.size, 1)
            for (k in 0 until n) {
                sb.append(a.getOrElse(k) { "" }.padEnd(iw)).append(' ')
                sb.append(q.getOrElse(k) { "" }.padEnd(qw)).append(' ')
                sb.append(g.getOrElse(k) { "" }).append('\n')
            }
        }
        row("Item", "Qty", "Godown")
        sb.append(dashes(w)).append('\n')

        var totalBags = 0
        var looseKg = 0.0
        for (i in d.items) {
            val name = i.productName.ifBlank { "-" }
            if (i.unit == "bag") {
                totalBags += bagsOf(i)
                row(name, "${bagsOf(i)} x ${i.bagSize?.toInt() ?: 0}kg", i.locationName ?: "Shop")
            } else {
                looseKg += i.quantity
                row(name, f2(i.quantity) + " kg", "Shop")
            }
        }

        sb.append(dashes(w)).append('\n')
        if (totalBags > 0) sb.append(lr("Total bags:", totalBags.toString(), w)).append('\n')
        if (looseKg > 0.0) sb.append(lr("Loose rice:", f2(looseKg) + " kg", w)).append('\n')
        sb.append(dashes(w)).append('\n')
        sb.append(center("Thank you!", w)).append('\n')
        return sb.toString()
    }

    // --------------------------------------------------------------- printing

    /**
     * Sends one document: initialise, print, FEED PAPER, then cut.
     *
     * The cutter sits a few lines below the print head. Cutting straight after
     * the last line cuts through the middle of the receipt and leaves the end of
     * it for the next one. Feeding [PrinterConfig.feedLines] blank lines first
     * pushes the finished receipt past the cutter.
     */
    fun send(out: OutputStream, text: String, cfg: PrinterConfig) {
        out.write(byteArrayOf(0x1B, 0x40))            // ESC @   initialise
        out.write(byteArrayOf(0x1B, 0x61, 0x00))      // ESC a 0 left align

        val bytes = text.toByteArray(Charsets.UTF_8)
        var off = 0
        while (off < bytes.size) {                    // small chunks so cheap printers do not drop data
            val n = minOf(512, bytes.size - off)
            out.write(bytes, off, n)
            out.flush()
            off += n
            Thread.sleep(40)
        }

        if (cfg.feedLines > 0) {
            out.write(byteArrayOf(0x1B, 0x64, cfg.feedLines.toByte()))   // ESC d n  feed n lines
        }
        out.write(byteArrayOf(0x1D, 0x56, 0x01))      // GS V 1  cut
        out.flush()
        Thread.sleep(700)                             // let it finish before the next job / close
    }
}