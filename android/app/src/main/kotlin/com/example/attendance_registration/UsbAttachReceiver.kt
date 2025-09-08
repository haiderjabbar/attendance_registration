package com.example.attendance_registration

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class UsbAttachReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Log.i("UsbAttachReceiver", "USB device attached: ${intent.action}")
        // If you want to start/notify a service when a USB serial adapter is attached,
        // you can start your service here (requires foreground service on Android 8+).
        // val svc = Intent(context, InputGuardService::class.java)
        // context.startForegroundService(svc)
    }
}
