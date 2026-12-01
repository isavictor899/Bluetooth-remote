package com.example.btremote

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

@SuppressLint("MissingPermission")
class MainActivity : Activity() {

    private val adapter: BluetoothAdapter? by lazy {
        (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
    }
    private var hid: BluetoothHidDevice? = null
    private var host: BluetoothDevice? = null
    private lateinit var status: TextView

    // Report 1 = keyboard, Report 2 = media keys (consumer control)
    private val descriptor = intArrayOf(
        0x05, 0x01, 0x09, 0x06, 0xA1, 0x01, 0x85, 0x01,
        0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01,
        0x75, 0x01, 0x95, 0x08, 0x81, 0x02,
        0x95, 0x01, 0x75, 0x08, 0x81, 0x01,
        0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65,
        0x05, 0x07, 0x19, 0x00, 0x29, 0x65, 0x81, 0x00,
        0xC0,
        0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01, 0x85, 0x02,
        0x15, 0x00, 0x26, 0xFF, 0x03, 0x19, 0x00, 0x2A, 0xFF, 0x03,
        0x75, 0x10, 0x95, 0x01, 0x81, 0x00,
        0xC0
    ).map { it.toByte() }.toByteArray()

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(device: BluetoothDevice?, registered: Boolean) {
            setStatus(if (registered) "Ready — tap Connect" else "Bluetooth remote not registered")
            if (registered && device != null) hid?.connect(device)
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    host = device
                    setStatus("✅ Connected to ${device.name}")
                }
                BluetoothProfile.STATE_CONNECTING -> setStatus("Connecting…")
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (host == device) host = null
                    setStatus("Disconnected — tap Connect")
                }
            }
        }
    }

    private val proxyListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            hid = proxy as BluetoothHidDevice
            val sdp = BluetoothHidDeviceAppSdpSettings(
                "Phone Remote", "Media remote", "Met",
                BluetoothHidDevice.SUBCLASS1_COMBO, descriptor
            )
            hid?.registerApp(sdp, null, null, Executors.newSingleThreadExecutor(), callback)
        }

        override fun onServiceDisconnected(profile: Int) {
            hid = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildUi()
        if (Build.VERSION.SDK_INT >= 31) {
            val perms = arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE
            )
            if (perms.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) {
                requestPermissions(perms, 1)
                return
            }
        }
        startHid()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (results.isNotEmpty() && results.all { it == PackageManager.PERMISSION_GRANTED }) startHid()
        else setStatus("Bluetooth permission needed — reopen the app")
    }

    private fun startHid() {
        val a = adapter
        if (a == null || !a.isEnabled) {
            setStatus("Turn on Bluetooth, then reopen the app")
            return
        }
        if (!a.getProfileProxy(this, proxyListener, BluetoothProfile.HID_DEVICE)) {
            setStatus("This phone doesn't support Bluetooth keyboard mode")
        }
    }

    override fun onDestroy() {
        hid?.unregisterApp()
        hid?.let { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, it) }
        super.onDestroy()
    }

    // ---- Sending keys ----
    private fun media(usage: Int) {
        val d = host ?: return notConnected()
        hid?.sendReport(d, 2, byteArrayOf((usage and 0xFF).toByte(), (usage shr 8).toByte()))
        hid?.sendReport(d, 2, byteArrayOf(0, 0))
    }

    private fun key(code: Int) {
        val d = host ?: return notConnected()
        hid?.sendReport(d, 1, byteArrayOf(0, 0, code.toByte(), 0, 0, 0, 0, 0))
        hid?.sendReport(d, 1, ByteArray(8))
    }

    private fun notConnected() {
        Toast.makeText(this, "Not connected — tap Connect", Toast.LENGTH_SHORT).show()
    }

    // ---- Pairing ----
    private fun makeDiscoverable() {
        startActivity(
            Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
        )
    }

    private fun pickHost() {
        if (hid == null) {
            Toast.makeText(this, "Bluetooth remote not ready yet", Toast.LENGTH_SHORT).show()
            return
        }
        val devices = adapter?.bondedDevices?.toList().orEmpty()
        if (devices.isEmpty()) {
            Toast.makeText(this, "Pair with your laptop first", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Connect to")
            .setItems(devices.map { it.name ?: it.address }.toTypedArray()) { _, i ->
                hid?.connect(devices[i])
            }
            .show()
    }

    // ---- UI ----
    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#111111"))
            setPadding(32, 64, 32, 32)
        }
        status = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
            text = "Starting…"
        }
        root.addView(status)
        root.addView(
            row(
                btn("Make visible", 16f) { makeDiscoverable() },
                btn("Connect", 16f) { pickHost() },
                weight = 0.5f
            )
        )
        root.addView(row(btn("⏮") { media(0xB6) }, btn("⏭") { media(0xB5) }))
        root.addView(row(btn("⏪") { key(0x50) }, btn("⏯", 44f) { media(0xCD) }, btn("⏩") { key(0x4F) }))
        root.addView(row(btn("🔉") { media(0xEA) }, btn("🔇") { media(0xE2) }, btn("🔊") { media(0xE9) }))
        root.addView(row(btn("⛶ Full", 20f) { key(0x09) }, btn("␣ Space", 20f) { key(0x2C) }))
        setContentView(root)
    }

    private fun row(vararg views: Button, weight: Float = 1f) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, weight).apply { topMargin = 24 }
        views.forEach {
            addView(it, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = 12
                marginEnd = 12
            })
        }
    }

    private fun btn(label: String, size: Float = 28f, action: () -> Unit) = Button(this).apply {
        text = label
        textSize = size
        isAllCaps = false
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#2A2A2A"))
            cornerRadius = 40f
        }
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            action()
        }
    }

    private fun setStatus(s: String) = runOnUiThread { status.text = s }
}
