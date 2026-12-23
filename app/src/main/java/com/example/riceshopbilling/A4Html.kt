package com.example.riceshopbilling

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// One line of a customer statement.
// debit  = a credit bill (the customer owes more)
// credit = a payment received (the customer owes less)
data class StatementRow(val date: Long, val text: String, val debit: Double, val credit: Double)

// A paper size for the inkjet printer. [scale] shrinks or grows the text to suit the paper.
class PageSpec(
    val code: String,
    val label: String,
    val widthMm: Double,
    val heightMm: Double,
    val scale: Double
)

object PageSpecs {
    val all: List<PageSpec> = listOf(
        PageSpec("A4", "A4  (210 x 297 mm)", 210.0, 297.0, 1.0),
        PageSpec("A5", "A5  (148 x 210 mm)", 148.0, 210.0, 0.8),
        PageSpec("5X8", "5 x 8 inch", 127.0, 203.2, 0.75),
        PageSpec("8X13", "8 x 13 inch", 203.2, 330.2, 1.0)
    )

    fun byCode(code: String?): PageSpec = all.firstOrNull { it.code == code } ?: all[0]
}

// Everything that decides how the inkjet page looks.
class A4Style(
    val page: PageSpec,
    val shopAddress: String,      // printed under the shop name as the sender's address
    val bankDetails: String,      // printed at the bottom, several lines
    val watermark: String         // short shop name behind the credit bill, blank = none
)

// Builds the HTML for the inkjet printer: the credit bill (original + copy) and the
// customer statement. Pure Kotlin, no Android classes, so it is easy to test.
object A4Html {

    private fun esc(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun escLines(s: String): String = esc(s.trim()).replace("\r\n", "\n").replace("\n", "<br>")

    private fun money(v: Double): String = String.format(Locale.US, "%.2f", v)

    private fun bagsOf(i: BillItem): Int = Math.round(i.quantity / (i.bagSize ?: 1.0)).toInt()

    private fun qtyText(i: BillItem): String =
        if (i.unit == "bag") {
            val b = bagsOf(i)
            "$b " + (if (b == 1) "bag" else "bags") + " x " + (i.bagSize ?: 0.0).toInt() + " kg"
        } else {
            money(i.quantity) + " kg"
        }

    private fun rateText(i: BillItem): String =
        if (i.unit == "bag") money(i.bagPrice ?: (i.unitPrice * (i.bagSize ?: 1.0))) + " / bag"
        else money(i.unitPrice) + " / kg"

    // --------------------------------------------------------------- styling

    private fun pt(base: Double, k: Double): String = String.format(Locale.US, "%.1fpt", base * k)

    private fun css(p: PageSpec): String {
        val k = p.scale
        val pad = 7.0                                   // mm of white space round the page
        val bodyMin = p.heightMm - 2 * pad - 3.0        // 3 mm spare so a page never spills over
        val ps = StringBuilder()
        ps.append("body{font-family:Arial,Helvetica,sans-serif;font-size:").append(pt(11.0, k))
            .append(";color:#000;margin:0;padding:0;}")
        ps.append(".page{position:relative;box-sizing:border-box;padding:").append(pad).append("mm;overflow:hidden;}")
        ps.append(".brk{page-break-after:always;}")
        ps.append(".body{position:relative;z-index:1;display:flex;flex-direction:column;min-height:")
            .append(String.format(Locale.US, "%.1f", bodyMin)).append("mm;}")
        ps.append(".grow{flex-grow:1;}")
        ps.append(".wm{position:absolute;left:0;right:0;top:42%;text-align:center;font-weight:bold;")
            .append("color:rgba(0,0,0,0.07);transform:rotate(-30deg);white-space:nowrap;z-index:0;}")
        ps.append("table{width:100%;border-collapse:collapse;}")
        ps.append("td,th{padding:4px 5px;vertical-align:top;}")
        ps.append(".title{text-align:center;font-size:").append(pt(14.0, k))
            .append(";font-weight:bold;margin:0 0 8px 0;border-top:2px solid #000;border-bottom:2px solid #000;padding:5px 0;}")
        ps.append(".tag{float:right;font-size:").append(pt(10.0, k))
            .append(";font-weight:bold;border:1px solid #000;padding:1px 8px;}")
        ps.append(".shop{font-size:").append(pt(13.0, k)).append(";font-weight:bold;}")
        ps.append(".box{border:1px solid #000;width:49%;}")
        ps.append(".lbl{font-size:").append(pt(8.5, k)).append(";font-weight:bold;color:#444;margin-bottom:2px;letter-spacing:1px;}")
        ps.append(".gap{width:2%;border:0;}")
        ps.append(".meta td{padding:6px 0 4px 0;}")
        ps.append(".items th{border:1px solid #000;background:#e6e6e6;text-align:left;font-size:").append(pt(10.0, k)).append(";}")
        ps.append(".items td{border:1px solid #000;font-size:").append(pt(10.5, k)).append(";}")
        ps.append(".items tr{page-break-inside:avoid;}")
        ps.append(".items thead{display:table-header-group;}")
        ps.append(".r{text-align:right;}")
        ps.append(".tot{width:55%;margin-left:45%;margin-top:8px;}")
        ps.append(".tot td{padding:3px 5px;}")
        ps.append(".big td{font-size:").append(pt(13.0, k)).append(";font-weight:bold;border-top:2px solid #000;}")
        ps.append(".bank{border:1px solid #000;padding:6px 8px;margin-top:14px;font-size:").append(pt(10.0, k)).append(";}")
        ps.append(".sign{margin-top:8px;}")
        ps.append(".sign td{width:50%;padding-top:26px;font-size:").append(pt(10.0, k)).append(";}")
        ps.append(".thanks{text-align:center;margin:10px 0 0 0;font-size:").append(pt(10.0, k)).append(";}")
        return ps.toString()
    }

    private fun wrap(p: PageSpec, body: String): String =
        "<!DOCTYPE html><html><head><meta charset=\"utf-8\">" +
                "<style>" + css(p) + "</style></head><body>" + body + "</body></html>"

    private fun watermarkDiv(p: PageSpec, text: String): String {
        val t = text.trim()
        if (t.isEmpty()) return ""
        // size the letters so the word spans about 80% of the page width
        val mm = (p.widthMm * 0.7 / (t.length * 0.65)).coerceAtMost(40.0)
        return "<div class=\"wm\" style=\"font-size:" + String.format(Locale.US, "%.1f", mm) + "mm\">" + esc(t) + "</div>"
    }

    private fun senderBox(sb: StringBuilder, style: A4Style) {
        sb.append("<td class=\"box\"><div class=\"lbl\">FROM (SENDER)</div>")
        sb.append("<span class=\"shop\">").append(esc(ReceiptPrinter.SHOP_NAME)).append("</span><br>")
        if (style.shopAddress.isNotBlank()) sb.append(escLines(style.shopAddress)).append("<br>")
        sb.append(esc(ReceiptPrinter.SHOP_PHONE)).append("</td>")
    }

    private fun receiverBox(sb: StringBuilder, name: String, phone: String, address: String) {
        sb.append("<td class=\"box\"><div class=\"lbl\">TO (RECEIVER)</div>")
        sb.append("<span class=\"shop\">").append(esc(name.ifBlank { "-" })).append("</span><br>")
        if (phone.isNotBlank()) sb.append("Phone: ").append(esc(phone)).append("<br>")
        if (address.isNotBlank()) sb.append(escLines(address))
        sb.append("</td>")
    }

    private fun fromTo(sb: StringBuilder, style: A4Style, name: String, phone: String, address: String) {
        sb.append("<table><tr>")
        senderBox(sb, style)
        sb.append("<td class=\"gap\"></td>")
        receiverBox(sb, name, phone, address)
        sb.append("</tr></table>")
    }

    private fun bottomBlock(sb: StringBuilder, style: A4Style, rightText: String) {
        sb.append("<div class=\"grow\"></div>")
        if (style.bankDetails.isNotBlank()) {
            sb.append("<div class=\"bank\"><b>Bank account details</b><br>")
                .append(escLines(style.bankDetails)).append("</div>")
        }
        sb.append("<table class=\"sign\"><tr><td>").append(rightText).append("</td>")
        sb.append("<td class=\"r\">For ").append(esc(ReceiptPrinter.SHOP_NAME)).append("</td></tr></table>")
    }

    // ------------------------------------------------------------ credit bill

    // The credit bill. One page per label, e.g. listOf("ORIGINAL", "COPY").
    fun billPages(d: ReceiptData, labels: List<String>, style: A4Style): String {
        val dateStr = SimpleDateFormat("dd/MM/yyyy", Locale.US).format(d.date)
        val timeStr = SimpleDateFormat("hh:mm a", Locale.US).format(d.date)
        val sb = StringBuilder()

        for ((index, label) in labels.withIndex()) {
            val last = index == labels.size - 1
            sb.append("<div class=\"page").append(if (last) "" else " brk").append("\">")
            if (d.isCredit) sb.append(watermarkDiv(style.page, style.watermark))
            sb.append("<div class=\"body\">")

            sb.append("<div class=\"title\">").append(if (d.isCredit) "CREDIT BILL" else "BILL")
            sb.append("<span class=\"tag\">").append(esc(label)).append("</span></div>")

            fromTo(sb, style, d.customerName, d.customerPhone, d.customerAddress)

            sb.append("<table class=\"meta\"><tr>")
            sb.append("<td><b>Bill No</b> : ").append(d.billNumber).append("</td>")
            sb.append("<td class=\"r\"><b>Date</b> : ").append(dateStr).append("&nbsp;&nbsp; ").append(timeStr).append("</td>")
            sb.append("</tr></table>")

            sb.append("<table class=\"items\"><thead><tr>")
            sb.append("<th style=\"width:6%\">#</th><th>Item</th><th>Quantity</th>")
            sb.append("<th class=\"r\">Rate</th><th class=\"r\">Amount</th></tr></thead><tbody>")
            for ((n, i) in d.items.withIndex()) {
                sb.append("<tr><td>").append(n + 1).append("</td>")
                sb.append("<td>").append(esc(i.productName.ifBlank { "-" })).append("</td>")
                sb.append("<td>").append(esc(qtyText(i))).append("</td>")
                sb.append("<td class=\"r\">").append(esc(rateText(i))).append("</td>")
                sb.append("<td class=\"r\">").append(money(i.amount)).append("</td></tr>")
            }
            sb.append("</tbody></table>")

            sb.append("<table class=\"tot\">")
            sb.append("<tr><td>Subtotal</td><td class=\"r\">").append(money(d.subtotal)).append("</td></tr>")
            if (d.taxAmount > 0.0) {
                sb.append("<tr><td>Tax (").append(money(d.taxPercent)).append("%)</td><td class=\"r\">")
                    .append(money(d.taxAmount)).append("</td></tr>")
            }
            if (d.discount > 0.0) {
                sb.append("<tr><td>Discount</td><td class=\"r\">- ").append(money(d.discount)).append("</td></tr>")
            }
            sb.append("<tr class=\"big\"><td>TOTAL AMOUNT</td><td class=\"r\">Rs. ").append(money(d.grandTotal)).append("</td></tr>")
            if (d.isCredit) {
                sb.append("<tr><td>Previous due</td><td class=\"r\">").append(money(d.previousBalance)).append("</td></tr>")
                sb.append("<tr class=\"big\"><td>DUE AMOUNT</td><td class=\"r\">Rs. ")
                    .append(money(d.previousBalance + d.grandTotal)).append("</td></tr>")
            }
            sb.append("</table>")

            bottomBlock(sb, style, "Receiver signature")
            sb.append("<p class=\"thanks\">Thank you, visit again!</p>")
            sb.append("</div></div>")
        }
        return wrap(style.page, sb.toString())
    }

    // -------------------------------------------------------------- statement

    // Account statement: every credit bill and payment, oldest first, with a running balance.
    fun statementPage(
        name: String, phone: String, address: String,
        rows: List<StatementRow>, printedOn: Date, style: A4Style
    ): String {
        val fmt = SimpleDateFormat("dd/MM/yyyy", Locale.US)
        val sb = StringBuilder()
        sb.append("<div class=\"page\"><div class=\"body\">")
        sb.append("<div class=\"title\">ACCOUNT STATEMENT")
        sb.append("<span class=\"tag\">").append(fmt.format(printedOn)).append("</span></div>")
        fromTo(sb, style, name, phone, address)

        sb.append("<table class=\"items\" style=\"margin-top:10px\"><thead><tr>")
        sb.append("<th style=\"width:16%\">Date</th><th>Particulars</th>")
        sb.append("<th class=\"r\">Bill amount</th><th class=\"r\">Received</th><th class=\"r\">Balance</th>")
        sb.append("</tr></thead><tbody>")

        var balance = 0.0
        var billed = 0.0
        var paid = 0.0
        for (r in rows) {
            balance += r.debit - r.credit
            billed += r.debit
            paid += r.credit
            sb.append("<tr><td>").append(fmt.format(Date(r.date))).append("</td>")
            sb.append("<td>").append(esc(r.text)).append("</td>")
            sb.append("<td class=\"r\">").append(if (r.debit > 0.0) money(r.debit) else "").append("</td>")
            sb.append("<td class=\"r\">").append(if (r.credit > 0.0) money(r.credit) else "").append("</td>")
            sb.append("<td class=\"r\">").append(money(balance)).append("</td></tr>")
        }
        if (rows.isEmpty()) {
            sb.append("<tr><td colspan=\"5\">No bills or payments yet.</td></tr>")
        }
        sb.append("</tbody></table>")

        sb.append("<table class=\"tot\">")
        sb.append("<tr><td>Total billed</td><td class=\"r\">").append(money(billed)).append("</td></tr>")
        sb.append("<tr><td>Total received</td><td class=\"r\">").append(money(paid)).append("</td></tr>")
        sb.append("<tr class=\"big\"><td>DUE AMOUNT</td><td class=\"r\">Rs. ").append(money(billed - paid)).append("</td></tr>")
        sb.append("</table>")

        bottomBlock(sb, style, "&nbsp;")
        sb.append("<p class=\"thanks\">Please clear the due amount at your earliest. Thank you!</p>")
        sb.append("</div></div>")
        return wrap(style.page, sb.toString())
    }
}