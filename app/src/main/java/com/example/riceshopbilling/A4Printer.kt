package com.example.riceshopbilling

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.print.PrintAttributes
import android.print.PrintJob
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient

// Sends an HTML page to a normal (inkjet / laser) printer through Android's own
// print system. Android shows its print screen: pick the printer and press Print.
// Any WiFi printer set up in the phone's print settings works.
object A4Printer {

    // keeps the WebView alive while the print screen is open
    private var keep: WebView? = null

    // How the page looks, read from Settings (paper size, address, bank details, watermark).
    fun style(pref: SharedPreferences): A4Style = A4Style(
        PageSpecs.byCode(pref.getString("inkjet_paper", "A4")),
        pref.getString("shop_address", ReceiptPrinter.SHOP_CITY) ?: ReceiptPrinter.SHOP_CITY,
        pref.getString("bank_details", "") ?: "",
        pref.getString("watermark_text", "GANI ANBU") ?: ""
    )

    fun mediaFor(code: String): PrintAttributes.MediaSize = when (code) {
        "A5" -> PrintAttributes.MediaSize.ISO_A5
        "5X8" -> PrintAttributes.MediaSize("IN_5X8", "5 x 8 in", 5000, 8000)
        "8X13" -> PrintAttributes.MediaSize("IN_8X13", "8 x 13 in", 8000, 13000)
        else -> PrintAttributes.MediaSize.ISO_A4
    }

    // [onJob] gets the print job, or null if the print screen could not be opened.
    fun printHtml(
        activity: Activity,
        html: String,
        jobName: String,
        media: PrintAttributes.MediaSize,
        onJob: (PrintJob?) -> Unit
    ) {
        val web = WebView(activity)
        web.settings.javaScriptEnabled = false
        web.webViewClient = object : WebViewClient() {
            private var started = false

            override fun onPageFinished(view: WebView, url: String?) {
                if (started) return
                started = true
                try {
                    val pm = activity.getSystemService(Context.PRINT_SERVICE) as PrintManager
                    val adapter = view.createPrintDocumentAdapter(jobName)
                    val attrs = PrintAttributes.Builder()
                        .setMediaSize(media)
                        .build()
                    onJob(pm.print(jobName, adapter, attrs))
                } catch (e: Exception) {
                    e.printStackTrace()
                    onJob(null)
                }
            }
        }
        keep = web
        web.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
    }
}