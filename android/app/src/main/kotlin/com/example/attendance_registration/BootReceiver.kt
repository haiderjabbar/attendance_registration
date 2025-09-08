package com.example.attendance_registration


import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED) return

        Log.i("BootReceiver", "Boot completed → starting AutoLockService")

        // Load a saved interval if you have one; otherwise use a safe default (>30)
        val prefs = context.getSharedPreferences("kiosk_prefs", Context.MODE_PRIVATE)
        var interval = prefs.getInt("next_lock_interval_sec", -1)

        // Avoid the 30s sentinel/invalid values so the service won’t self-stop.
        if (interval <= 30) interval = 1800 // 30 minutes

        val svc = Intent(context, AutoLockService::class.java)
            .putExtra("interval", interval)

        // Foreground service start (required on Android O+)
        ContextCompat.startForegroundService(context, svc)
    }
}
