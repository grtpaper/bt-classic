package com.example.notifybridgeclassic

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * One screen for both roles. The phone keeps notifications and waits; on the e-reader you tap
 * Refresh to pull them over classic Bluetooth. Plain black-on-white for e-ink screens.
 */
@SuppressLint("MissingPermission")
class MainActivity : Activity() {

    private companion object {
        const val REQ_PERMS = 1
    }

    private lateinit var prefs: Prefs
    private lateinit var root: LinearLayout
    private var statusView: TextView? = null
    private var startStopButton: Button? = null
    private var refreshButton: Button? = null
    private var messagesAdapter: ArrayAdapter<String>? = null
    private var shownVersion = -1
    private var pendingAction: (() -> Unit)? = null
    private var busy = false
    private var lastResult = ""
    private val ui = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() {
            updateStatus()
            if (messagesAdapter != null && History.version != shownVersion) refreshMessages()
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            val pad = dp(16)
            setPadding(pad, pad, pad, pad)
        }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        render()
        ui.post(tick)
    }

    override fun onPause() {
        ui.removeCallbacks(tick)
        super.onPause()
    }

    // ---- screens ----

    private fun render() {
        root.removeAllViews()
        statusView = null
        startStopButton = null
        refreshButton = null
        messagesAdapter = null
        root.addView(label("Notify Bridge Classic", 24f, bold = true))
        when (prefs.mode) {
            Prefs.PHONE -> renderPhone()
            Prefs.READER -> renderReader()
            else -> renderChooser()
        }
        updateStatus()
    }

    private fun renderChooser() {
        root.addView(label("Install this app on both devices, then choose the role of this one."))
        root.addView(button("This is my PHONE (keeps notifications)") {
            prefs.mode = Prefs.PHONE
            render()
        })
        root.addView(button("This is my E-READER (pulls notifications)") {
            prefs.mode = Prefs.READER
            render()
        })
    }

    private fun renderPhone() {
        root.addView(label("Role: phone", bold = true))
        statusView = label("").also { root.addView(it) }
        root.addView(label("First pair the phone and the e-reader in Android's Bluetooth settings (once)."))
        root.addView(button("1. Allow notification access") { openListenerSettings() })
        root.addView(button("2. Allow background running") { openBatterySettings() })
        startStopButton = button("3. Start") { toggleBridge() }.also { root.addView(it) }
        root.addView(CheckBox(this).apply {
            text = "Keep message text (off = app name and title only)"
            setTextColor(Color.BLACK)
            isChecked = prefs.includeText
            setOnCheckedChangeListener { _, checked -> prefs.includeText = checked }
        })
        root.addView(button("Add test notification") {
            val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(Date())
            Queue.add(this, "Notify Bridge", "Test notification", "Added on the phone at $time", System.currentTimeMillis())
            toast("Test notification is waiting for the e-reader")
        })
        root.addView(label("Apps to keep notifications from (tap to choose):", bold = true))
        addAppList()
        root.addView(button("Change role") { changeRole() })
    }

    private fun renderReader() {
        root.addView(label("Role: e-reader", bold = true))
        statusView = label("").also { root.addView(it) }
        refreshButton = button("Refresh") { refresh() }.also { root.addView(it) }
        root.addView(
            buttonRow(
                "Phones" to { choosePhones() },
                "Clear all" to { confirmClear() },
                "Change role" to { changeRole() }
            )
        )
        val adapter = ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, ArrayList<String>())
        messagesAdapter = adapter
        val list = ListView(this)
        list.adapter = adapter
        root.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        refreshMessages()
    }

    private fun addAppList() {
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .filter { it.first != packageName }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
        val list = ListView(this)
        list.choiceMode = ListView.CHOICE_MODE_MULTIPLE
        list.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_list_item_multiple_choice,
            apps.map { it.second }
        )
        val allowed = prefs.allowed
        apps.forEachIndexed { i, app -> list.setItemChecked(i, app.first in allowed) }
        list.setOnItemClickListener { _, _, position, _ ->
            val set = prefs.allowed.toMutableSet()
            if (list.isItemChecked(position)) set.add(apps[position].first) else set.remove(apps[position].first)
            prefs.allowed = set
        }
        root.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    // ---- phone: start / stop ----

    private fun toggleBridge() {
        if (prefs.running) {
            prefs.running = false
            stopService(Intent(this, BridgeService::class.java))
            updateStatus()
        } else {
            withPermissions {
                prefs.running = true
                try {
                    startForegroundService(Intent(this, BridgeService::class.java))
                } catch (e: Exception) {
                    toast("Could not start: ${e.message}")
                }
                updateStatus()
            }
        }
    }

    private fun changeRole() {
        prefs.running = false
        stopService(Intent(this, BridgeService::class.java))
        prefs.mode = null
        render()
    }

    // ---- e-reader: choose the phone and refresh ----

    private fun choosePhones() {
        withPermissions {
            val bonded = (getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices
                ?: emptySet<BluetoothDevice>()).toList()
            if (bonded.isEmpty()) {
                toast("No paired devices. Pair your phones in Android's Bluetooth settings first.")
                return@withPermissions
            }
            val saved = prefs.peers.map { it.address }.toSet()
            val checked = BooleanArray(bonded.size) { bonded[it].address in saved }
            val names = bonded.map { "${it.name ?: "Unknown"}  (${it.address})" }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("Tick every phone to pull from")
                .setMultiChoiceItems(names, checked) { _, i, isChecked -> checked[i] = isChecked }
                .setPositiveButton("Save") { _, _ ->
                    prefs.peers = bonded.filterIndexed { i, _ -> checked[i] }
                        .map { Peer(it.address, it.name ?: it.address) }
                    lastResult = ""
                    render()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun refresh() {
        if (busy) return
        val peers = prefs.peers
        if (peers.isEmpty()) {
            choosePhones()
            return
        }
        withPermissions {
            val adapter = getSystemService(BluetoothManager::class.java)?.adapter
            if (adapter == null || !adapter.isEnabled) {
                lastResult = "Turn Bluetooth on first"
                updateStatus()
                return@withPermissions
            }
            busy = true
            lastResult = "Starting..."
            updateStatus()
            val appContext = applicationContext
            Thread {
                val lines = ArrayList<String>()
                for ((i, peer) in peers.withIndex()) {
                    val progress = (lines + "Connecting to ${peer.name} (${i + 1} of ${peers.size})...")
                        .joinToString("\n")
                    runOnUiThread {
                        lastResult = progress
                        updateStatus()
                    }
                    val device = try {
                        adapter.getRemoteDevice(peer.address)
                    } catch (e: IllegalArgumentException) {
                        lines.add("${peer.name}: saved address is invalid - tap Phones and choose again")
                        continue
                    }
                    lines.add("${peer.name}: ${Puller.pull(appContext, device, peer.name)}")
                }
                val summary = lines.joinToString("\n")
                runOnUiThread {
                    busy = false
                    lastResult = summary
                    updateStatus()
                    refreshMessages()
                }
            }.start()
        }
    }

    // ---- permissions and settings screens ----

    private fun requiredPermissions(): List<String> {
        val list = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 31) list.add(Manifest.permission.BLUETOOTH_CONNECT)
        if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
        return list
    }

    private fun missingPermissions(): List<String> =
        requiredPermissions().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    /** Runs [action] once the needed permissions are granted (asking first if necessary). */
    private fun withPermissions(action: () -> Unit) {
        val missing = missingPermissions()
        if (missing.isEmpty()) {
            action()
        } else {
            pendingAction = action
            requestPermissions(missing.toTypedArray(), REQ_PERMS)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERMS) return
        val action = pendingAction
        pendingAction = null
        // Missing notification permission is not a blocker; Bluetooth permission is.
        val blocking = missingPermissions().filter { it != Manifest.permission.POST_NOTIFICATIONS }
        if (blocking.isEmpty()) action?.invoke() else toast("Bluetooth permission is required")
    }

    private fun openListenerSettings() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (e: Exception) {
            toast("Open Settings > Notifications > Notification access")
        }
    }

    private fun openBatterySettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (e2: Exception) {
                toast("Open Settings > Battery and let this app run in the background")
            }
        }
    }

    private fun isListenerEnabled(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return flat.split(":").any { ComponentName.unflattenFromString(it)?.packageName == packageName }
    }

    // ---- status ----

    private fun updateStatus() {
        startStopButton?.text = if (prefs.running) "3. Stop" else "3. Start"
        refreshButton?.isEnabled = !busy
        val view = statusView ?: return
        val sb = StringBuilder()
        when (prefs.mode) {
            Prefs.PHONE -> {
                sb.append("Notification access: ")
                    .append(if (isListenerEnabled()) "on" else "OFF - do step 1")
                    .append("\nBridge: ")
                    .append(if (prefs.running) "running" else "stopped - do step 3")
                    .append("\nWaiting for the e-reader: ")
                    .append(Queue.all(this).size)
                if (prefs.allowed.isEmpty()) sb.append("\nNo apps chosen yet - pick apps below")
            }
            Prefs.READER -> {
                val phones = prefs.peers
                sb.append(
                    if (phones.isEmpty()) "Phones: none chosen - pair them in Android's Bluetooth settings, then tap Phones"
                    else "Phones: " + phones.joinToString(", ") { it.name }
                )
                if (lastResult.isNotEmpty()) sb.append("\n").append(lastResult)
            }
        }
        view.text = sb.toString()
    }

    // ---- e-reader: saved messages ----

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setMessage("Delete all saved messages?")
            .setPositiveButton("Delete") { _, _ ->
                History.clear(this)
                refreshMessages()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun refreshMessages() {
        val a = messagesAdapter ?: return
        val items = History.all(this)
        shownVersion = History.version
        a.clear()
        if (items.isEmpty()) a.add("No messages yet. Tap Refresh.") else a.addAll(items.map { formatMessage(it) })
        a.notifyDataSetChanged()
    }

    private fun formatMessage(m: Message): String {
        val head = if (m.title.isBlank()) m.app else "${m.app}: ${m.title}"
        val tag = if (m.source.isNotBlank() && prefs.peers.size > 1) "[${m.source}] " else ""
        val first = "${formatTime(m.time)}  $tag$head"
        return if (m.text.isBlank()) first else "$first\n${m.text}"
    }

    private fun formatTime(millis: Long): String {
        val now = Calendar.getInstance()
        val then = Calendar.getInstance()
        then.timeInMillis = millis
        val sameDay = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
            now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
        val pattern = if (sameDay) "HH:mm" else "d MMM HH:mm"
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(millis))
    }

    // ---- small view helpers ----

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun label(text: String, size: Float = 16f, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(Color.BLACK)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(4))
        }

    private fun button(text: String, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            isAllCaps = false
            setOnClickListener { onClick() }
        }

    /** Buttons side by side, sharing the width equally. */
    private fun buttonRow(vararg items: Pair<String, () -> Unit>): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        for ((text, action) in items) {
            row.addView(button(text, action), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        return row
    }
}
