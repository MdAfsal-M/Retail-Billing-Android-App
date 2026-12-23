package com.example.riceshopbilling

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Bundle
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity

class PrinterSettingsActivity : AppCompatActivity() {

    private lateinit var etWifiIp: EditText
    private lateinit var etWifiPort: EditText
    private lateinit var btnSaveWifi: Button
    private lateinit var etCopies: EditText
    private lateinit var btnSaveCopies: Button
    private lateinit var etPaperChars: EditText
    private lateinit var etCutFeed: EditText
    private lateinit var btnSavePaper: Button
    private lateinit var btnScanBluetooth: Button
    private lateinit var listBluetoothDevices: ListView
    private lateinit var tvSelectedBluetooth: TextView
    private lateinit var radioCreditInkjet: RadioButton
    private lateinit var radioCreditThermal: RadioButton
    private lateinit var btnInkjetSetup: Button
    private lateinit var spinnerPaper: Spinner
    private lateinit var etShopAddress: EditText
    private lateinit var etWatermark: EditText
    private lateinit var etBankDetails: EditText

    private lateinit var bluetoothAdapter: BluetoothAdapter
    private val foundDevices = mutableListOf<BluetoothDevice>()
    private lateinit var deviceArrayAdapter: ArrayAdapter<String>

    private lateinit var sharedPref: SharedPreferences

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_printer_settings)

        etWifiIp = findViewById(R.id.etWifiIp)
        etWifiPort = findViewById(R.id.etWifiPort)
        btnSaveWifi = findViewById(R.id.btnSaveWifi)
        etCopies = findViewById(R.id.etCopies)
        btnSaveCopies = findViewById(R.id.btnSaveCopies)
        etPaperChars = findViewById(R.id.etPaperChars)
        etCutFeed = findViewById(R.id.etCutFeed)
        btnSavePaper = findViewById(R.id.btnSavePaper)
        btnScanBluetooth = findViewById(R.id.btnScanBluetooth)
        listBluetoothDevices = findViewById(R.id.listBluetoothDevices)
        tvSelectedBluetooth = findViewById(R.id.tvSelectedBluetooth)

        radioCreditInkjet = findViewById(R.id.radioCreditInkjet)
        radioCreditThermal = findViewById(R.id.radioCreditThermal)
        btnInkjetSetup = findViewById(R.id.btnInkjetSetup)
        spinnerPaper = findViewById(R.id.spinnerPaper)
        etShopAddress = findViewById(R.id.etShopAddress)
        etWatermark = findViewById(R.id.etWatermark)
        etBankDetails = findViewById(R.id.etBankDetails)

        sharedPref = getSharedPreferences("printer_settings", Context.MODE_PRIVATE)

        // Printer 2: paper size, sender address, watermark, bank account details
        val paperAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, PageSpecs.all.map { it.label })
        paperAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinnerPaper.adapter = paperAdapter
        val savedPaper = sharedPref.getString("inkjet_paper", "A4")
        spinnerPaper.setSelection(PageSpecs.all.indexOfFirst { it.code == savedPaper }.coerceAtLeast(0))
        etShopAddress.setText(sharedPref.getString("shop_address", ReceiptPrinter.SHOP_CITY))
        etWatermark.setText(sharedPref.getString("watermark_text", "GANI ANBU"))
        etBankDetails.setText(sharedPref.getString("bank_details", ""))
        findViewById<Button>(R.id.btnSaveInkjet).setOnClickListener {
            sharedPref.edit()
                .putString("inkjet_paper", PageSpecs.all[spinnerPaper.selectedItemPosition].code)
                .putString("shop_address", etShopAddress.text.toString().trim())
                .putString("watermark_text", etWatermark.text.toString().trim())
                .putString("bank_details", etBankDetails.text.toString().trim())
                .apply()
            Toast.makeText(this, "Inkjet settings saved", Toast.LENGTH_SHORT).show()
        }

        // Printer 2: where credit bills go (default: the A4 inkjet)
        if (sharedPref.getString("credit_printer", "INKJET") == "THERMAL") {
            radioCreditThermal.isChecked = true
        } else {
            radioCreditInkjet.isChecked = true
        }
        findViewById<RadioGroup>(R.id.radioGroupCreditPrinter).setOnCheckedChangeListener { _, checkedId ->
            val value = if (checkedId == R.id.radioCreditThermal) "THERMAL" else "INKJET"
            sharedPref.edit().putString("credit_printer", value).apply()
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
        }
        btnInkjetSetup.setOnClickListener {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_PRINT_SETTINGS))
            } catch (e: Exception) {
                Toast.makeText(this, "Open your phone Settings and search for \"Printing\"", Toast.LENGTH_LONG).show()
            }
        }

        // Load saved WiFi settings
        etWifiIp.setText(sharedPref.getString("wifi_ip", ""))
        etWifiPort.setText(sharedPref.getString("wifi_port", "9100"))

        // Load saved copies setting (default 1)
        etCopies.setText(sharedPref.getString("copies", "1"))

        // Paper settings (3-inch printer: 42 characters, feed 8 lines before the cut)
        etPaperChars.setText(sharedPref.getString("paper_chars", "42"))
        etCutFeed.setText(sharedPref.getString("cut_feed", "8"))

        // Load saved Bluetooth MAC
        val savedMac = sharedPref.getString("bluetooth_mac", "")
        if (!savedMac.isNullOrEmpty()) {
            tvSelectedBluetooth.text = "Selected: $savedMac"
        }

        btnSaveWifi.setOnClickListener {
            saveWifiSettings()
        }

        btnSaveCopies.setOnClickListener {
            saveCopiesSetting()
        }

        btnSavePaper.setOnClickListener {
            savePaperSettings()
        }

        // Bluetooth setup
        bluetoothAdapter = BluetoothAdapter.getDefaultAdapter()
        if (bluetoothAdapter == null) {
            btnScanBluetooth.isEnabled = false
            Toast.makeText(this, "Bluetooth not supported", Toast.LENGTH_SHORT).show()
        }

        deviceArrayAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1)
        listBluetoothDevices.adapter = deviceArrayAdapter

        btnScanBluetooth.setOnClickListener {
            scanBluetoothDevices()
        }

        listBluetoothDevices.onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
            val device = foundDevices[position]
            val mac = device.address
            sharedPref.edit().putString("bluetooth_mac", mac).apply()
            tvSelectedBluetooth.text = "Selected: ${device.name} ($mac)"
            listBluetoothDevices.visibility = View.GONE
        }

        // Register receiver for found devices
        val filter = IntentFilter(BluetoothDevice.ACTION_FOUND)
        registerReceiver(receiver, filter)
    }

    private fun saveWifiSettings() {
        val ip = etWifiIp.text.toString().trim()
        val port = etWifiPort.text.toString().trim()
        if (ip.isEmpty() || port.isEmpty()) {
            Toast.makeText(this, "Enter IP and port", Toast.LENGTH_SHORT).show()
            return
        }
        sharedPref.edit()
            .putString("wifi_ip", ip)
            .putString("wifi_port", port)
            .apply()
        Toast.makeText(this, "WiFi settings saved", Toast.LENGTH_SHORT).show()
    }

    private fun saveCopiesSetting() {
        val copiesStr = etCopies.text.toString().trim()
        if (copiesStr.isEmpty()) {
            Toast.makeText(this, "Enter number of copies", Toast.LENGTH_SHORT).show()
            return
        }
        val copies = copiesStr.toIntOrNull()
        if (copies == null || copies < 1 || copies > 5) {
            Toast.makeText(this, "Please enter a number between 1 and 5", Toast.LENGTH_SHORT).show()
            return
        }
        sharedPref.edit()
            .putString("copies", copiesStr)
            .apply()
        Toast.makeText(this, "Copies setting saved", Toast.LENGTH_SHORT).show()
    }

    private fun savePaperSettings() {
        val chars = etPaperChars.text.toString().trim().toIntOrNull()
        val feed = etCutFeed.text.toString().trim().toIntOrNull()
        if (chars == null || chars < 24 || chars > 64) {
            Toast.makeText(this, "Characters per line must be 24 to 64 (3-inch printer: 42 or 48)", Toast.LENGTH_LONG).show()
            return
        }
        if (feed == null || feed < 0 || feed > 30) {
            Toast.makeText(this, "Feed lines must be 0 to 30", Toast.LENGTH_SHORT).show()
            return
        }
        sharedPref.edit()
            .putString("paper_chars", chars.toString())
            .putString("cut_feed", feed.toString())
            .apply()
        Toast.makeText(this, "Paper settings saved", Toast.LENGTH_SHORT).show()
    }

    private fun scanBluetoothDevices() {
        if (bluetoothAdapter.isDiscovering) {
            bluetoothAdapter.cancelDiscovery()
        }
        foundDevices.clear()
        deviceArrayAdapter.clear()
        listBluetoothDevices.visibility = View.VISIBLE
        bluetoothAdapter.startDiscovery()
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device: BluetoothDevice = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)!!
                    if (!foundDevices.contains(device)) {
                        foundDevices.add(device)
                        deviceArrayAdapter.add("${device.name}\n${device.address}")
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(receiver)
        if (bluetoothAdapter.isDiscovering) {
            bluetoothAdapter.cancelDiscovery()
        }
    }
}