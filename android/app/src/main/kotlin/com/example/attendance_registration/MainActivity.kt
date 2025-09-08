// android/app/src/main/kotlin/com/example/attendance_registration/MainActivity.kt
package com.example.attendance_registration

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.os.Handler
import android.os.Looper
import android.content.pm.PackageManager
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterActivity() {
    private val CHANNEL = "com.attendance/lock"

    // ---------- helpers (defined once at class scope) ----------
//    private fun scheduleKioskReenable(seconds: Int) {
//        val alarm = getSystemService(Context.ALARM_SERVICE) as AlarmManager
//        val pi = PendingIntent.getBroadcast(
//            this, 1001,
//            Intent(this, KioskReenableReceiver::class.java),
//            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT
//        )
//        val triggerAt = System.currentTimeMillis() + (seconds * 1000L)
//        try {
//            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
//                if (alarm.canScheduleExactAlarms()) {
//                    alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
//                } else {
//                    alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
//                }
//            } else {
//                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
//            }
//        } catch (t: Throwable) {
//            Log.e("MainActivity", "Exact alarm failed: ${t.message}; fallback to inexact")
//            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
//        }
//    }

    private fun tryStart(intent: Intent): Boolean {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            startActivity(intent)
            true
        } catch (t: Throwable) {
            Log.e("MainActivity", "startActivity failed: ${t.message}")
            false
        }
    }
    private fun scheduleKioskReenable(seconds: Int) {
        val alarm = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            this, 1001,
            Intent(this, KioskReenableReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT
        )
        val at = System.currentTimeMillis() + seconds * 1000L
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarm.canScheduleExactAlarms()) {
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } else {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        } catch (_: Throwable) {
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    // Replace only this function in MainActivity.kt
    private fun setHomeEnabled(enabled: Boolean) {
        val pm = packageManager

        fun toggle(component: ComponentName, enable: Boolean) {
            pm.setComponentEnabledSetting(
                component,
                if (enable) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
        }

        // Prefer an activity-alias called ".KioskHome" if you have it in the manifest.
        val alias = ComponentName(packageName, "$packageName.KioskHome")
        val hasAlias = try {
            pm.getActivityInfo(alias, 0); true
        } catch (_: Throwable) { false }

        val target = if (hasAlias) alias else ComponentName(this, MainActivity::class.java)

        if (enabled) {
            // Re-enable target; also ensure MainActivity is never left disabled.
            toggle(target, true)
            if (!hasAlias) toggle(ComponentName(this, MainActivity::class.java), true)
            return
        }

        // Disable target so HOME won't resolve back to us…
        toggle(target, false)

        // …but if we're disabling MainActivity (no alias present), auto re-enable soon
        // so the launcher icon returns and you don't "lose" the app.
        if (!hasAlias) {
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                try {
                    toggle(target, true)
                } catch (_: Throwable) { /* no-op */ }
            }, 1500L) // adjust if you need a longer window
        }
    }

    // -----------------------------------------------------------

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL)
            .setMethodCallHandler { call, result ->
                val dpm = getSystemService(DevicePolicyManager::class.java)
                val admin = ComponentName(this, MyDeviceAdminReceiver::class.java)

                when (call.method) {
                    "isDeviceOwner" -> result.success(dpm.isDeviceOwnerApp(packageName))

                    "isLockTaskPermitted" -> result.success(dpm.isLockTaskPermitted(packageName))



                    "rebootDevice" -> {
                        try {
                            runOnUiThread { try { stopLockTask() } catch (_: Throwable) {} }
                            val dpm = getSystemService(android.app.admin.DevicePolicyManager::class.java)
                            val admin = android.content.ComponentName(this, MyDeviceAdminReceiver::class.java)
                            if (dpm.isDeviceOwnerApp(packageName)) {
                                dpm.reboot(admin)
                                result.success(true)
                            } else {
                                result.error("REBOOT_UNAVAILABLE", "Requires Device Owner.", null)
                            }
                        } catch (e: Throwable) {
                            result.error("REBOOT_FAIL", e.message, null)
                        }
                    }
                    "provisionKioskPolicies" -> {
                        if (!dpm.isDeviceOwnerApp(packageName)) {
                            result.error("NOT_OWNER", "App is not Device Owner", null)
                            return@setMethodCallHandler
                        }
                        val filter = IntentFilter(Intent.ACTION_MAIN).apply {
                            addCategory(Intent.CATEGORY_HOME)
                            addCategory(Intent.CATEGORY_DEFAULT)
                        }
                        dpm.addPersistentPreferredActivity(
                            admin,
                            filter,
                            ComponentName(this, MainActivity::class.java)
                        )
                        dpm.setLockTaskPackages(admin, arrayOf(packageName))
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            dpm.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_NONE)
                        }
                        result.success(true)
                    }

                    "startLockTask" -> {
                        runOnUiThread { try { startLockTask() } catch (_: Throwable) {} }
                        result.success(true)
                    }

                    "stopLockTask" -> {
                        runOnUiThread { try { stopLockTask() } catch (_: Throwable) {} }
                        result.success(true)
                    }

                    "lockScreen" -> {
                        if (dpm.isAdminActive(admin)) {
                            dpm.lockNow()
                            result.success(true)
                        } else {
                            result.error("NOT_ADMIN", "Device admin not active", null)
                        }
                    }

                    "startLockService" -> {
                        val seconds = call.argument<Int>("interval")?.takeIf { it > 0 }
                            ?: return@setMethodCallHandler result.error(
                                "INVALID_INTERVAL",
                                "Provide a positive 'interval' (seconds).",
                                null
                            )

                        val intent = Intent(applicationContext, AutoLockService::class.java).apply {
                            putExtra("interval", seconds)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            applicationContext.startForegroundService(intent)
                        } else {
                            @Suppress("DEPRECATION")
                            applicationContext.startService(intent)
                        }
                        result.success(true)
                    }

                    "stopLockService" -> {
                        stopService(Intent(this, AutoLockService::class.java))
                        result.success(true)
                    }

                    // Go to launcher HOME for N seconds, then re-apply kiosk
                    "releaseHomeForAndGoHome" -> {
                        try {
                            val seconds = call.argument<Int>("seconds") ?: 0

                            // leave pin if any
                            runOnUiThread { try { stopLockTask() } catch (_: Throwable) {} }

                            // remove our persistent HOME so OEM launcher can take over
                            if (dpm.isDeviceOwnerApp(packageName)) {
                                dpm.clearPackagePersistentPreferredActivities(admin, packageName)
                            }
print("gggggggggggggggggggggg");
                            // 🔴 Temporarily disable our HOME/LAUNCHER activity so HOME doesn't resolve back to us
                            setHomeEnabled(false)
                            KioskHome.scheduleReapplyDefaultHome(applicationContext, seconds)
                            // jump to OEM home
                            val launched = tryStart(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
                            if (!launched) {
                                // last resort: open general settings
                                if (!tryStart(Intent(Settings.ACTION_SETTINGS))) {
                                    result.error("NO_HOME", "No HOME or Settings activity available", null)
                                    // re-enable if we failed to leave
                                    setHomeEnabled(true)
                                    return@setMethodCallHandler
                                }
                            }


                            // finish our activity shortly after switching away
                            Handler(Looper.getMainLooper()).postDelayed({
                                try { finishAndRemoveTask() } catch (_: Throwable) { finish() }
                            }, 500)

                            result.success(true)
                        } catch (e: Throwable) {
                            // make sure we don't stay disabled on failure
                            setHomeEnabled(true)
                            result.error("RELEASE_HOME_FAIL", e.message, null)
                        }
                    }


                    // Open Settings → Apps list (or fallback) for N seconds, then re-apply kiosk
                    "releaseHomeForAndOpenApps" -> {
                        try {
                            val seconds = call.argument<Int>("seconds") ?: 0
                            runOnUiThread { try { stopLockTask() } catch (_: Throwable) {} }

                            if (dpm.isDeviceOwnerApp(packageName)) {
                                dpm.clearPackagePersistentPreferredActivities(admin, packageName)
                            }

                            val launched =
                                tryStart(Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS)) ||
                                        tryStart(Intent(Settings.ACTION_APPLICATION_SETTINGS)) ||
                                        tryStart(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))

                            if (!launched) {
                                result.error("OPEN_APPS_FAIL", "No settings or home activity available", null)
                                return@setMethodCallHandler
                            }

                            scheduleKioskReenable(seconds)
                            result.success(true)
                        } catch (e: Throwable) {
                            result.error("OPEN_APPS_FAIL", e.message, null)
                        }
                    }

                    // Open NFC settings (with fallbacks) for N seconds, then re-apply kiosk
                    "releaseHomeForAndOpenNfcSettings" -> {
                        try {
                            val seconds = call.argument<Int>("seconds") ?: 120
                            runOnUiThread { try { stopLockTask() } catch (_: Throwable) {} }

                            if (dpm.isDeviceOwnerApp(packageName)) {
                                dpm.clearPackagePersistentPreferredActivities(admin, packageName)
                            }

                            val launched =
                                tryStart(Intent(Settings.ACTION_NFC_SETTINGS)) ||
                                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                                                tryStart(Intent(Settings.Panel.ACTION_NFC))) ||
                                        tryStart(Intent(Settings.ACTION_WIRELESS_SETTINGS)) ||
                                        tryStart(Intent(Settings.ACTION_SETTINGS))

                            if (!launched) {
                                result.error("NO_SETTINGS", "No settings activity available", null)
                                return@setMethodCallHandler
                            }

                            scheduleKioskReenable(seconds)
                            result.success(true)
                        } catch (e: Throwable) {
                            result.error("OPEN_NFC_SETTINGS_FAIL", e.message, null)
                        }
                    }

                    // Ensure this app is whitelisted for lock task and report state
                    "ensureLockTaskWhitelisted" -> {
                        try {
                            if (!dpm.isDeviceOwnerApp(packageName)) {
                                result.error("NOT_OWNER", "App is not Device Owner", null)
                                return@setMethodCallHandler
                            }
                            dpm.setLockTaskPackages(admin, arrayOf(packageName))
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                dpm.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_NONE)
                            }
                            result.success(dpm.isLockTaskPermitted(packageName))
                        } catch (e: Throwable) {
                            result.error("WHITELIST_FAIL", e.message, null)
                        }
                    }

                    else -> result.notImplemented()
                }
            }
    }
}
