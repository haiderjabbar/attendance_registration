// path: android/app/src/main/kotlin/com/example/attendance_registration/KioskHome.kt
package com.example.attendance_registration

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper

object KioskHome {
    private val handler = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null
    /** Re-apply THIS APP as the default HOME.
     *  Uses .KioskHome alias if present; falls back to MainActivity otherwise.
     *  No-ops if not Device Owner. */
    fun reapplyDefaultHome(context: Context) {
        val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return
        if (!dpm.isDeviceOwnerApp(context.packageName)) return

        val admin = ComponentName(context, MyDeviceAdminReceiver::class.java)
        val pm = context.packageManager

        val alias = ComponentName(context.packageName, "${context.packageName}.KioskHome")
        val hasAlias = try { pm.getActivityInfo(alias, 0); true } catch (_: Throwable) { false }

        val homeComponent = if (hasAlias) alias else ComponentName(context, MainActivity::class.java)

        pm.setComponentEnabledSetting(
            homeComponent,
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP
        )
        // keep MainActivity enabled as a safety net
        try {
            pm.setComponentEnabledSetting(
                ComponentName(context, MainActivity::class.java),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
        } catch (_: Throwable) {}

        dpm.clearPackagePersistentPreferredActivities(admin, context.packageName)
        val filter = IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addCategory(Intent.CATEGORY_DEFAULT)
        }
        dpm.addPersistentPreferredActivity(admin, filter, homeComponent)
    }

    /** Schedule re-applying default HOME after [seconds]. Use 0 for immediate. */
//    fun scheduleReapplyDefaultHome(context: Context, seconds: Int) {
//        print("rrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrr");
//        val delay = (seconds.coerceAtLeast(0)) * 1000L
//        Handler(Looper.getMainLooper()).postDelayed(
//            { reapplyDefaultHome(context.applicationContext) },
//            delay
//        )
//    }

    fun scheduleReapplyDefaultHome(context: Context, seconds: Int) {
        // cancel any existing pending runnable
        pending?.let { handler.removeCallbacks(it) }

        val appCtx = context.applicationContext
        val delayMs = (seconds.coerceAtLeast(0)) * 1000L

        pending = Runnable {
            reapplyDefaultHome(appCtx)
            // clear reference once executed
            pending = null
        }
        handler.postDelayed(pending!!, delayMs)
    }

    /** Cancel any scheduled reapplyDefaultHome call. */
    fun cancel() {
        pending?.let { handler.removeCallbacks(it) }
        pending = null
    }
}
