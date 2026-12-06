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
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.TextView
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

@SuppressLint("MissingPermission")
class MainActivity : Activity() {

    private val adapter: BluetoothAdapter? by lazy {
        (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
    }
    private var hid: BluetoothHidDevice? = null
    private var host: BluetoothDevice? = null
    private lateinit var status: TextView

    // PAN / network mode: laptop running laptop/server.js
    private val port = 3000
    private var server: String? = null
    private val io = Executors.newSingleThreadExecutor()
    private val prefs by lazy { getSharedPreferences("remote", Context.MODE_PRIVATE) }

    // action -> (report id, HID code). 2 = media key, 1 = keyboard key
    private val hidCodes = mapOf(
        "playpause" to (2 to 0xCD), "next" to (2 to 0xB5), "prev" to (2 to 0xB6),
        "volup" to (2 to 0xE9), "voldown" to (2 to 0xEA), "mute" to (2 to 0xE2),
        "back" to (1 to 0x50), "fwd" to (1 to 0x4F), "full" to (1 to 0x09), "space" to (1 to 0x2C),
        "enter" to (1 to 0x28), "faster" to (1 to 0x30), "slower" to (1 to 0x2F), "normal" to (1 to 0x2E),
        "subs" to (1 to 0x19), "subearly" to (1 to 0x0A), "sublate" to (1 to 0x0B)
    )

    // ---- Player profiles: same button, different key per player ----
    private val players = listOf("VLC", "5KPlayer")
    private var player: String
        get() = prefs.getString("player", "VLC") ?: "VLC"
        set(v) { prefs.edit().putString("player", v).apply() }
    private lateinit var playerBtn: Button

    // 5KPlayer speed menu order (index = arrow presses inside the submenu)
    private val speeds = listOf("2.0x", "1.5x", "1.2x", "1.0x", "0.8x", "0.7x", "0.5x")
    private var speedIdx = 3

    private fun press(button: String) {
        when (player) {
            "5KPlayer" -> when (button) {
                "full" -> act("enter")
                "faster" -> setSpeed((speedIdx - 1).coerceAtLeast(0))
                "slower" -> setSpeed((speedIdx + 1).coerceAtMost(speeds.size - 1))
                "normal" -> setSpeed(3)
                "subs" -> pickSubs()
                "subearly", "sublate" ->
                    toast("5KPlayer only syncs subtitles in its Synchronization window — use VLC for this")
                else -> act(button)
            }
            else -> act(button) // VLC: F fullscreen, ] [ = speed, V subtitles, G/H subtitle delay
        }
    }

    // Drives 5KPlayer's right-click menu through server.js
    private fun fiveK(kind: String, i: Int, label: String) {
        if (server == null) return toast("5KPlayer menu control needs PAN mode — tap Find laptop")
        setStatus("$label…")
        io.execute {
            val ok = httpCall("/5k/$kind?i=$i", "POST") != null
            setStatus(if (ok) "✅ $label" else "⚠️ Failed — update server.js and keep 5KPlayer open")
        }
    }

    private fun setSpeed(i: Int) {
        speedIdx = i
        fiveK("speed", i, "Speed ${speeds[i]}")
    }

    private fun pickSpeed() {
        if (player != "5KPlayer") return toast("Exact speeds are for 5KPlayer — VLC uses Slower/Faster")
        AlertDialog.Builder(this)
            .setTitle("5KPlayer speed")
            .setSingleChoiceItems(speeds.toTypedArray(), speedIdx) { d, i -> setSpeed(i); d.dismiss() }
            .show()
    }

    private fun pickSubs() {
        val items = arrayOf("Subtitles off") + (1..8).map { "Track $it" + if (it == 1) " (usually the default)" else "" }
        AlertDialog.Builder(this)
            .setTitle("5KPlayer subtitles")
            .setItems(items) { _, i -> fiveK("subs", i, if (i == 0) "Subtitles off" else "Subtitle track $i") }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pickPlayer() {
        AlertDialog.Builder(this)
            .setTitle("Which video player?")
            .setSingleChoiceItems(players.toTypedArray(), players.indexOf(player)) { d, i ->
                player = players[i]
                playerBtn.text = "🎬 Player: ${players[i]}"
                d.dismiss()
            }
            .show()
    }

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
            if (server == null)
                setStatus(if (registered) "Ready — tap Connect BT or Find laptop" else "Keyboard mode unavailable — use Find laptop (PAN)")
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
                    if (server == null) setStatus("Disconnected")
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
        prefs.getString("server", null)?.let { saved ->
            io.execute {
                if (ping(saved)) { server = saved; setStatus("📶 PAN: connected to $saved") }
            }
        }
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
        else if (server == null) setStatus("Bluetooth permission denied — use Find laptop (PAN)")
    }

    private fun startHid() {
        val a = adapter
        if (a == null || !a.isEnabled) {
            if (server == null) setStatus("Bluetooth off — keyboard mode unavailable")
            return
        }
        if (!a.getProfileProxy(this, proxyListener, BluetoothProfile.HID_DEVICE)) {
            setStatus("Keyboard mode unsupported — use Find laptop (PAN)")
        }
    }

    override fun onDestroy() {
        hid?.unregisterApp()
        hid?.let { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, it) }
        super.onDestroy()
    }

    // ---- Sending keys ----
    private fun act(action: String) {
        val d = host
        if (d != null) {
            val (id, code) = hidCodes.getValue(action)
            if (id == 2) {
                hid?.sendReport(d, 2, byteArrayOf((code and 0xFF).toByte(), (code shr 8).toByte()))
                hid?.sendReport(d, 2, byteArrayOf(0, 0))
            } else {
                hid?.sendReport(d, 1, byteArrayOf(0, 0, code.toByte(), 0, 0, 0, 0, 0))
                hid?.sendReport(d, 1, ByteArray(8))
            }
            return
        }
        val url = server ?: return toast("Not connected — tap Find laptop")
        io.execute {
            try {
                (URL("http://$url/k/$action").openConnection() as HttpURLConnection).run {
                    requestMethod = "POST"; connectTimeout = 1500; readTimeout = 1500
                    responseCode; disconnect()
                }
            } catch (e: Exception) {
                setStatus("⚠️ Laptop not reachable — is server.js running?")
            }
        }
    }

    private fun toast(msg: String) = runOnUiThread {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    // ---- PAN / network mode ----
    private fun ping(addr: String): Boolean = try {
        (URL("http://$addr/ping").openConnection() as HttpURLConnection).run {
            connectTimeout = 500; readTimeout = 500
            val ok = responseCode == 200 && inputStream.bufferedReader().readText() == "phone-remote"
            disconnect(); ok
        }
    } catch (e: Exception) { false }

    private fun useServer(addr: String) {
        server = addr
        prefs.edit().putString("server", addr).apply()
        setStatus("📶 PAN: connected to $addr")
    }

    // Scans every local /24 network (Bluetooth PAN, hotspot, Wi-Fi) for the laptop server
    private fun findLaptop() {
        setStatus("Searching for laptop…")
        Thread {
            val prefixes = NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .mapNotNull { it.hostAddress?.substringBeforeLast('.') }
                .distinct()
            val found = AtomicReference<String?>()
            val pool = Executors.newFixedThreadPool(64)
            prefixes.flatMap { p -> (1..254).map { "$p.$it:$port" } }
                .map { addr -> pool.submit { if (found.get() == null && ping(addr)) found.compareAndSet(null, addr) } }
                .forEach { runCatching { it.get() } }
            pool.shutdown()
            val addr = found.get()
            if (addr != null) useServer(addr)
            else setStatus("Laptop not found. Is server.js running and PAN connected? Long-press Find laptop to type the IP.")
        }.start()
    }

    private fun enterIp() {
        val input = EditText(this).apply {
            hint = "e.g. 192.168.44.20"
            inputType = InputType.TYPE_CLASS_TEXT
            setText(server?.substringBefore(':') ?: "")
        }
        AlertDialog.Builder(this)
            .setTitle("Laptop IP (shown by server.js)")
            .setView(input)
            .setPositiveButton("Connect") { _, _ ->
                val ip = input.text.toString().trim()
                val addr = if (ip.contains(':')) ip else "$ip:$port"
                setStatus("Checking $addr…")
                io.execute {
                    if (ping(addr)) useServer(addr) else setStatus("No server at $addr")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- Files on the laptop ----
    private fun enc(v: String) = URLEncoder.encode(v, "UTF-8")

    private fun httpCall(path: String, method: String = "GET"): String? = try {
        (URL("http://$server$path").openConnection() as HttpURLConnection).run {
            requestMethod = method; connectTimeout = 2000; readTimeout = 5000
            val ok = responseCode == 200
            val body = (if (ok) inputStream else errorStream)?.bufferedReader()?.readText()
            disconnect()
            if (ok) body ?: "" else null
        }
    } catch (e: Exception) { null }

    // path == null shows the drive list (C:\, D:\ ...)
    private fun browse(path: String?) {
        if (server == null) return toast("Files work in PAN mode — tap Find laptop first")
        io.execute {
            val body = httpCall(if (path == null) "/drives" else "/list?path=" + enc(path))
            if (body == null) {
                toast("Can't open that folder")
                if (path != null) prefs.edit().remove("folder").apply()
                return@execute
            }
            val labels = mutableListOf<String>()
            val actions = mutableListOf<() -> Unit>()
            val title: String
            if (path == null) {
                title = "Choose a drive"
                val arr = JSONArray(body)
                for (i in 0 until arr.length()) {
                    val d = arr.getString(i)
                    labels += "💾  $d"; actions += { browse(d) }
                }
            } else {
                val o = JSONObject(body)
                title = o.getString("path")
                prefs.edit().putString("folder", title).apply()
                labels += "💾  Drives"; actions += { browse(null) }
                if (!o.isNull("parent")) {
                    val parent = o.getString("parent")
                    labels += "⬆  Up"; actions += { browse(parent) }
                }
                val dirs = o.getJSONArray("dirs")
                for (i in 0 until dirs.length()) {
                    val d = dirs.getJSONObject(i)
                    val p = d.getString("path")
                    labels += "📁  " + d.getString("name"); actions += { browse(p) }
                }
                val files = o.getJSONArray("files")
                for (i in 0 until files.length()) {
                    val f = files.getJSONObject(i)
                    val p = f.getString("path"); val n = f.getString("name")
                    labels += "🎬  $n"; actions += { play(p, n) }
                }
            }
            runOnUiThread {
                AlertDialog.Builder(this)
                    .setTitle(title)
                    .setItems(labels.toTypedArray()) { _, i -> actions[i]() }
                    .setNegativeButton("Close", null)
                    .show()
            }
        }
    }

    // Ask which player to open the video with
    private fun play(path: String, name: String) {
        io.execute {
            val opts = mutableListOf<Pair<String, String>>()
            try {
                val arr = JSONArray(httpCall("/players") ?: "[]")
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    opts += o.getString("id") to o.getString("name")
                }
            } catch (e: Exception) { /* older server */ }
            if (opts.isEmpty()) opts += "default" to "Default player"
            runOnUiThread {
                AlertDialog.Builder(this)
                    .setTitle("Open \"$name\" with")
                    .setItems(opts.map { it.second }.toTypedArray()) { _, i -> openWith(path, name, opts[i]) }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
    }

    private fun openWith(path: String, name: String, opt: Pair<String, String>) {
        when (opt.first) {
            "vlc" -> switchPlayer("VLC")
            "5kplayer" -> { switchPlayer("5KPlayer"); speedIdx = 3 }
        }
        setStatus("Opening $name…")
        io.execute {
            val ok = httpCall("/open?path=${enc(path)}&player=${enc(opt.first)}", "POST") != null
            setStatus(if (ok) "▶ $name — ${opt.second}" else "⚠️ Couldn't open $name")
        }
    }

    private fun switchPlayer(p: String) {
        player = p
        runOnUiThread { playerBtn.text = "🎬 Player: $p" }
    }

    // ---- Pairing ----
    private fun makeDiscoverable() {
        startActivity(
            Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
        )
    }

    private fun pickHost() {
        if (hid == null) return toast("Keyboard mode not available — use Find laptop")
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
        val find = btn("Find laptop (PAN)", 15f) { findLaptop() }
        find.setOnLongClickListener { enterIp(); true }
        root.addView(
            row(
                btn("Make visible", 15f) { makeDiscoverable() },
                btn("Connect BT", 15f) { pickHost() },
                find,
                weight = 0.5f
            )
        )
        playerBtn = btn("🎬 Player: $player", 15f) { pickPlayer() }
        root.addView(row(playerBtn, weight = 0.45f))
        root.addView(row(btn("⏮") { press("prev") }, btn("⏭") { press("next") }))
        root.addView(row(btn("⏪") { press("back") }, btn("⏯", 44f) { press("playpause") }, btn("⏩") { press("fwd") }))
        val oneX = btn("1x", 22f) { press("normal") }
        oneX.setOnLongClickListener { pickSpeed(); true }
        root.addView(row(btn("🐢 Slower", 18f) { press("slower") }, oneX, btn("🐇 Faster", 18f) { press("faster") }))
        root.addView(row(btn("💬 Earlier", 16f) { press("subearly") }, btn("💬 Subs", 18f) { press("subs") }, btn("💬 Later", 16f) { press("sublate") }))
        root.addView(row(btn("🔉") { press("voldown") }, btn("🔇") { press("mute") }, btn("🔊") { press("volup") }))
        val files = btn("📁 Files", 20f) { browse(prefs.getString("folder", null)) }
        files.setOnLongClickListener { browse(null); true }
        root.addView(row(btn("⛶ Full", 20f) { press("full") }, btn("␣ Space", 20f) { press("space") }, files))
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
