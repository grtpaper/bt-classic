package com.example.notifybridgeclassic

import android.annotation.SuppressLint
import android.app.Notification
import android.app.Service
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import java.io.IOException
import java.util.UUID

/**
 * Phone side. Listens for the paired e-reader over classic Bluetooth (RFCOMM). When the e-reader
 * connects it asks "PULL"; the phone sends every queued notification, one JSON line each, then
 * "END". The e-reader answers "ACK <newest id>" and the phone deletes everything up to that id.
 */
@SuppressLint("MissingPermission")
class BridgeService : Service() {

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("7e1c1000-5b2a-4d2e-9c3f-2f6f1a9b0c01")
        private const val NOTIF_ID = 1
        private const val CONNECTION_TIMEOUT_MS = 30_000L
    }

    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var running = false

    @Volatile
    private var server: BluetoothServerSocket? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Channels.ensure(this)
        val n = Notification.Builder(this, Channels.STATUS)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Notify Bridge Classic")
            .setContentText("Keeping notifications for your e-reader")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!running) {
            running = true
            Thread { loop() }.start()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        closeServer()
        super.onDestroy()
    }

    private fun closeServer() {
        try {
            server?.close()
        } catch (e: IOException) {
            // Already closed.
        }
        server = null
    }

    private fun pause(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (e: InterruptedException) {
            // Stopping.
        }
    }

    /** Keeps a listening socket open; reopens it if Bluetooth is switched off and on. */
    private fun loop() {
        while (running) {
            try {
                val adapter = getSystemService(BluetoothManager::class.java)?.adapter
                if (adapter == null || !adapter.isEnabled) {
                    pause(5_000)
                    continue
                }
                val srv = adapter.listenUsingRfcommWithServiceRecord("NotifyBridge", SERVICE_UUID)
                server = srv
                while (running) handle(srv.accept())
            } catch (e: IOException) {
                // Socket closed (stopping, or Bluetooth toggled): open it again shortly.
            } catch (e: SecurityException) {
                pause(10_000)
            }
            closeServer()
            if (running) pause(3_000)
        }
    }

    private fun handle(socket: BluetoothSocket) {
        val watchdog = Runnable {
            try {
                socket.close()
            } catch (e: IOException) {
                // Already closed.
            }
        }
        main.postDelayed(watchdog, CONNECTION_TIMEOUT_MS)
        try {
            val input = socket.inputStream.bufferedReader(Charsets.UTF_8)
            val out = socket.outputStream.bufferedWriter(Charsets.UTF_8)
            if (input.readLine() != "PULL") return
            for (m in Queue.all(this)) {
                out.write(m.toJson().toString())
                out.write("\n")
            }
            out.write("END\n")
            out.flush()
            val ack = input.readLine()
            if (ack != null && ack.startsWith("ACK ")) {
                ack.substring(4).trim().toLongOrNull()?.let { Queue.removeUpTo(this, it) }
            }
        } catch (e: IOException) {
            // The e-reader went away mid-transfer; nothing is deleted, so it will pull again.
        } finally {
            main.removeCallbacks(watchdog)
            try {
                socket.close()
            } catch (e: IOException) {
                // Already closed.
            }
        }
    }
}
