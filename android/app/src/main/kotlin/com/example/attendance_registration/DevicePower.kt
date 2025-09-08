package com.example.attendance_registration

import java.io.BufferedReader
import java.io.InputStreamReader

object DevicePower {
    /** Try multiple root commands to power off. Returns true if any succeeded. */
    fun shutdownWithRoot(): Boolean {
        val attempts = listOf(
            arrayOf("su", "-c", "svc power shutdown"),
            arrayOf("su", "-c", "reboot -p"),
            arrayOf("su", "-c", "setprop sys.powerctl shutdown")
        )
        for (cmd in attempts) {
            if (runAndCheck(cmd)) return true
        }
        return false
    }

    private fun runAndCheck(cmd: Array<String>): Boolean {
        return try {
            val proc = Runtime.getRuntime().exec(cmd)
            val out = BufferedReader(InputStreamReader(proc.inputStream)).readText()
            val err = BufferedReader(InputStreamReader(proc.errorStream)).readText()
            val code = proc.waitFor()
            android.util.Log.d("DevicePower", "cmd=${cmd.joinToString(" ")} exit=$code out=$out err=$err")
            code == 0
        } catch (t: Throwable) {
            android.util.Log.e("DevicePower", "root exec failed: ${t.message}")
            false
        }
    }
}
