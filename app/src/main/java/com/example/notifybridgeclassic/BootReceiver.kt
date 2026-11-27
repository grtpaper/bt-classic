package com.example.notifybridgeclassic

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/** Phone: restarts the bridge after a reboot or app update if it was running before. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = Prefs(context)
        if (!prefs.running || prefs.mode != Prefs.PHONE) return
        // Android 14 crashes a connected-device service that starts without this permission.
        if (Build.VERSION.SDK_INT >= 31 &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) return
        try {
            context.startForegroundService(Intent(context, BridgeService::class.java))
        } catch (e: Exception) {
            // Not allowed right now; the user can press Start in the app.
        }
    }
}
