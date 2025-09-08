package com.example.attendance_registration

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import java.nio.charset.Charset
import kotlin.concurrent.thread

class InputGuardService : Service() {
    companion object {
        private const val CHANNEL_ID = "input_guard"
        private const val NOTIF_ID = 42
        private const val TAG = "InputGuardService"
        private const val USB_PERMISSION_ACTION =
            "com.example.attendance_registration.USB_PERMISSION"
    }

    @Volatile private var running = false
    private var worker: Thread? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Input Guard", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Input guard running")
            .setContentText("Keeping SMART Board on the selected input")
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, notif)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (running) return START_STICKY

        val desiredInput = intent?.getStringExtra("desiredInput") ?: "OPS" // e.g., "OPS","HDMI1"
        val pollSeconds = intent?.getIntExtra("pollSeconds", 3) ?: 3

        running = true
        worker = thread(start = true, name = "InputGuard") {
            enforceInputLoop(desiredInput, pollSeconds)
        }
        return START_STICKY
    }

    private fun enforceInputLoop(desired: String, pollSeconds: Int) {
        val usb = getSystemService(Context.USB_SERVICE) as UsbManager

        while (running) {
            try {
                val driver: UsbSerialDriver? = findDriver(usb)
                if (driver == null) {
                    Log.w(TAG, "No USB-Serial device found")
                    Thread.sleep(2000)
                    continue
                }

                // Request/open device
                val permissionIntent = PendingIntent.getBroadcast(
                    this, 0, Intent(USB_PERMISSION_ACTION),
                    PendingIntent.FLAG_IMMUTABLE
                )
                usb.requestPermission(driver.device, permissionIntent)

                val conn = usb.openDevice(driver.device)
                if (conn == null) {
                    Log.w(TAG, "Permission denied or open failed")
                    Thread.sleep(2000)
                    continue
                }

                val port: UsbSerialPort = driver.ports.first()
                port.open(conn)
                // SMART MX typical RS-232 defaults: 19200 8N1
                port.setParameters(19200, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
                port.dtr = true
                port.rts = true

                try {
                    // Wake prompt
                    sendCmd(port, "")
                    readUntilPrompt(port)

                    // Main check loop
                    while (running) {
                        val current = queryInput(port)
                        if (!current.equals(desired, ignoreCase = true)) {
                            Log.i(TAG, "Input is $current → setting to $desired")
                            setInput(port, desired)
                        }
                        Thread.sleep((pollSeconds * 1000).toLong())
                    }
                } finally {
                    try { port.close() } catch (_: Throwable) {}
                    try { conn.close() } catch (_: Throwable) {}
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Serial error: ${t.message}", t)
                try { Thread.sleep(2000) } catch (_: Throwable) {}
            }
        }
    }

    private fun findDriver(usb: UsbManager): UsbSerialDriver? {
        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(usb)
        return if (drivers.isNotEmpty()) drivers.first() else null
    }

    private fun sendCmd(port: UsbSerialPort, cmd: String) {
        val line = (cmd + "\r").toByteArray(Charset.forName("US-ASCII"))
        port.write(line, 1000)
    }

    private fun readUntilPrompt(port: UsbSerialPort): String {
        val buf = ByteArray(1024)
        val sb = StringBuilder()
        val deadline = System.currentTimeMillis() + 1500
        while (System.currentTimeMillis() < deadline) {
            val n = try { port.read(buf, 200) } catch (_: Throwable) { 0 }
            if (n > 0) {
                sb.append(String(buf, 0, n, Charsets.US_ASCII))
                if (sb.contains("\n>") || sb.endsWith(">")) break
            }
        }
        return sb.toString()
    }

    private fun queryInput(port: UsbSerialPort): String {
        sendCmd(port, "get input")
        val resp = readUntilPrompt(port)
        // Expect: "input=OPS\r\n>"
        val line = resp.lineSequence().firstOrNull { it.trim().startsWith("input=") } ?: return ""
        return line.substringAfter("input=").trim()
    }

    private fun setInput(port: UsbSerialPort, value: String) {
        sendCmd(port, "set input=$value")
        readUntilPrompt(port)
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
