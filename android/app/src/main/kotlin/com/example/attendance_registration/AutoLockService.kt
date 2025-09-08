// android/app/src/main/kotlin/com/example/attendance_registration/AutoLockService.kt
package com.example.attendance_registration

import android.app.*
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.media.RingtoneManager
import android.os.*
import android.provider.Settings
import android.view.LayoutInflater
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.core.app.NotificationCompat

class AutoLockService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var runnable: Runnable
    private var cancelLock = false
    private var overlayShownCount = 0
    private var isOverlayAttached = false
    private val CANCEL_DELAY_MS = 2 * 60 * 1000L // 2 minutes

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Read interval (in seconds) from intent
        val interval = intent?.getIntExtra("interval", -1) ?: -1

        // ✅ Do NOT run if interval is invalid OR equals 30 (sentinel/default)
        if (interval <= 0 || interval == 30) {
            android.util.Log.w("AutoLockService", "Skipping: invalid/sentinel interval = $interval sec")
            stopForeground(true)
            stopSelf()
            return START_NOT_STICKY
        }

        createNotificationChannel()

        val minutes = interval / 60
        val initialNotification = NotificationCompat.Builder(this, "lock_channel")
            .setContentTitle("وقت الدرس")
            .setContentText("المتبقي: $minutes دقيقة")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        startForeground(1, initialNotification)

        handler.removeCallbacksAndMessages(null)
        overlayShownCount = 0

        val policyManager = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val adminReceiver = ComponentName(this, MyDeviceAdminReceiver::class.java)

        android.util.Log.d("AutoLockService", "Lock interval: $interval seconds")

        runnable = object : Runnable {
            override fun run() {
                cancelLock = false
                android.util.Log.d("AutoLockService", "Running with interval $interval")

                if (policyManager.isAdminActive(adminReceiver)) {
                    if (overlayShownCount <= 2) {

                        showOverlayDialog { canceled ->
                            showPreLockNotification()
                            if (canceled) {
                                try {
                                    KioskHome.scheduleReapplyDefaultHome(
                                        this@AutoLockService,
                                        (CANCEL_DELAY_MS / 1000L).toInt()
                                    )
                                } catch (_: Throwable) {}
                                // User tapped Cancel → push the next overlay by +2 minutes
                                android.util.Log.d("AutoLockService", "Cancel tapped; delaying overlay by 120s")
                                handler.removeCallbacks(this) // remove previously scheduled next run
                                handler.postDelayed(this, CANCEL_DELAY_MS)
                                // NOTE: do NOT increment overlayShownCount on cancel,
                                // so we can show the dialog again later.
                            }
                            if (!canceled) {
                                handler.postDelayed({
                                    if (!cancelLock) {
                                        scheduleKioskReenable(1)
                                        policyManager.lockNow()
                                        android.util.Log.d("AutoLockService", "Device locked")

                                    }
                                }, 1000)
                            }
                        }
                        overlayShownCount++
                    }
                }

                // schedule next run after `interval` seconds
                handler.postDelayed(this, interval * 1000L)
            }
        }

        handler.post(runnable)
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::runnable.isInitialized) handler.removeCallbacks(runnable)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "lock_channel",
                "Lock Service Channel",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                enableLights(true)
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                description = "Notifications for auto-lock warnings"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun showPreLockNotification() {
        val notification = NotificationCompat.Builder(this, "lock_channel")
            .setContentTitle("⚠️ وقت انتهاء الدرس قريباً")
            .setContentText("سيتم قفل الجهاز خلال 10 ثوانٍ")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
            .setAutoCancel(true)
            .build()
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify((System.currentTimeMillis() % 10000).toInt(), notification)
    }

    private fun showOverlayDialog(onComplete: (canceled: Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            android.util.Log.e("OverlayDialog", "Overlay permission not granted")
            return
        }
        if (isAppInForeground()) {
            android.util.Log.d("OverlayDialog", "App in foreground, skipping overlay")
            return
        }

        val windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val inflater = getSystemService(LAYOUT_INFLATER_SERVICE) as LayoutInflater
        val overlayView = inflater.inflate(R.layout.overlay_dialog, null)
        val textView = overlayView.findViewById<TextView>(R.id.overlay_message)
        val cancelButton = overlayView.findViewById<Button>(R.id.cancel_button)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
            PixelFormat.TRANSLUCENT
        )

        try {
            windowManager.addView(overlayView, params)
            isOverlayAttached = true
        } catch (e: Exception) {
            e.printStackTrace()
            return
        }

        cancelButton.setOnClickListener {
            cancelLock = true
            if (isOverlayAttached) {
                try {
                    windowManager.removeView(overlayView)
                    isOverlayAttached = false
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
            onComplete(true)
        }

        var count = 10
        val countdownHandler = Handler(Looper.getMainLooper())
        val countdownRunnable = object : Runnable {
            override fun run() {
                if (count > 0) {
                    textView.text = "🔒 القفل خلال $count ثانية..."
                    count--
                    countdownHandler.postDelayed(this, 1000)
                } else {
                    if (isOverlayAttached) {
                        try {
                            windowManager.removeView(overlayView)
                            isOverlayAttached = false
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                    }
                    onComplete(false)
                }
            }
        }

        countdownHandler.post(countdownRunnable)
    }
    // ---- exact/inexact alarm to fire KioskReenableReceiver soon after lock ----
    private fun scheduleKioskReenable(seconds: Int) {
        val alarm = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            this, 1001,
            Intent(this, KioskReenableReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT
        )
        val triggerAt = System.currentTimeMillis() + seconds * 1000L
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (alarm.canScheduleExactAlarms()) {
                    alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                } else {
                    alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                }
            } else {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        } catch (t: Throwable) {
            android.util.Log.e("AutoLockService","Exact alarm failed: ${t.message}; fallback inexact")
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }
    private fun isAppInForeground(): Boolean {
        val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val appProcesses = activityManager.runningAppProcesses ?: return false
        val pkg = packageName
        return appProcesses.any {
            it.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND &&
                    it.processName == pkg
        }
    }
}
