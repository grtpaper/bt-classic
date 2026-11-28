package com.example.notifybridgeclassic

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.IOException

/**
 * E-reader side. Connects to the phone over classic Bluetooth, pulls every queued notification,
 * confirms receipt, and disconnects. Blocking: call it from a background thread.
 */
@SuppressLint("MissingPermission")
object Puller {

    /** Returns a short result text to show the user. */
    fun pull(context: Context, device: BluetoothDevice, name: String): String {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: return "Bluetooth is not available"
        if (!adapter.isEnabled) return "Turn Bluetooth on first"
        val main = Handler(Looper.getMainLooper())
        var lastError = "no answer"
        for (attempt in 1..2) {
            var socket: BluetoothSocket? = null
            val kill = Runnable {
                try {
                    socket?.close()
                } catch (e: IOException) {
                    // Already closed.
                }
            }
            try {
                adapter.cancelDiscovery()
                val s = device.createRfcommSocketToServiceRecord(BridgeService.SERVICE_UUID)
                socket = s
                main.postDelayed(kill, 25_000) // gives up if the phone never answers
                s.connect()
                return exchange(context, s, name)
            } catch (e: IOException) {
                lastError = e.message ?: "connection failed"
            } catch (e: SecurityException) {
                return "Bluetooth permission missing"
            } finally {
                main.removeCallbacks(kill)
                try {
                    socket?.close()
                } catch (e: IOException) {
                    // Already closed.
                }
            }
            try {
                Thread.sleep(1_500)
            } catch (e: InterruptedException) {
                return "Cancelled"
            }
        }
        return "Could not reach the phone ($lastError). Is Notify Bridge started on the phone?"
    }

    private fun exchange(context: Context, s: BluetoothSocket, name: String): String {
        val input = s.inputStream.bufferedReader(Charsets.UTF_8)
        val out = s.outputStream.bufferedWriter(Charsets.UTF_8)
        out.write("PULL\n")
        out.flush()
        val received = ArrayList<Message>()
        while (true) {
            val line = input.readLine() ?: throw IOException("the phone closed the connection early")
            if (line == "END") break
            Message.parse(line)?.let { received.add(it) }
        }
        val prefs = Prefs(context)
        val address = s.remoteDevice.address
        val last = prefs.lastId(address)
        val fresh = received.filter { it.id > last }.sortedBy { it.id }
        for (m in fresh) {
            val tagged = m.copy(source = name)
            History.add(context, tagged)
            show(context, tagged)
        }
        val newest = received.maxOfOrNull { it.id } ?: 0L
        if (newest > last) prefs.setLastId(address, newest)
        out.write("ACK $newest\n")
        out.flush()
        try {
            Thread.sleep(300) // let the confirmation leave before the link is closed
        } catch (e: InterruptedException) {
            // Closing anyway.
        }
        return if (fresh.isEmpty()) "No new notifications" else "Received ${fresh.size} new notification(s)"
    }

    private fun show(context: Context, m: Message) {
        val title = if (m.title.isBlank()) m.app else "${m.app}: ${m.title}"
        val builder = Notification.Builder(context, Channels.INCOMING)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setWhen(m.time)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_MESSAGE)
        if (m.text.isNotBlank()) {
            builder.setContentText(m.text)
            builder.setStyle(Notification.BigTextStyle().bigText(m.text))
        }
        if (m.source.isNotBlank()) builder.setSubText(m.source)
        val id = (m.id % 1_000_000L).toInt() + 1_000
        context.getSystemService(NotificationManager::class.java).notify(id, builder.build())
    }
}
