package tf.arm165

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeping the watchdog alive (issue #42).
 *
 * Everything this app holds lives in one process: the armed apps' re-votes,
 * and the lock-screen and camera vote ([LockRate]), whose token the vendor
 * drops the moment the process dies. On AOSP a foreground service outlives
 * its task being swiped out of Recents. ColorOS does not keep that promise:
 * clearing Recents kills the process, service and all, and the lock screen is
 * back at 60 until the app is opened again — which reads as "it only works
 * while the app is open".
 *
 * Nothing rootless can forbid that kill. What the user can do is lock the app
 * in Recents, and take it off battery optimization; this asks for the second
 * and says the first. [lastExit] is the evidence: the next start of the
 * watchdog logs why the previous process ended, so a shared log shows whether
 * the system closed the app.
 */
object KeepAlive {

    /** True where the phone runs this app without battery optimization. */
    fun exempt(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(context.packageName) == true

    /**
     * Not yet exempt: the system's own yes/no dialog for this app. Already
     * exempt, or no dialog on this build: the app's info page, where ColorOS
     * keeps its own Battery usage switches. Last, a word on where to look.
     */
    @SuppressLint("BatteryLife") // sideloaded, and holding the screen is the whole job
    fun ask(activity: Activity) {
        val pkg = Uri.fromParts("package", activity.packageName, null)
        val tries = buildList {
            if (!exempt(activity)) add(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg))
            add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg))
            add(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
        for (intent in tries) {
            try {
                activity.startActivity(intent)
                return
            } catch (t: ActivityNotFoundException) {
                // the next one
            } catch (t: SecurityException) {
                // the next one
            }
        }
        Toast.makeText(activity, R.string.background_no_screen, Toast.LENGTH_LONG).show()
    }

    /**
     * Why the previous process of this app ended, and when, in one line for
     * the log; null before Android 11 or where the system kept no record.
     */
    fun lastExit(context: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val info = try {
            context.getSystemService(ActivityManager::class.java)
                ?.getHistoricalProcessExitReasons(context.packageName, 0, 1)
                ?.firstOrNull()
        } catch (t: Throwable) {
            null
        } ?: return null
        val at = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(info.timestamp))
        val why = reason(info.reason)
        val detail = info.description?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
        return "$at: $why$detail"
    }

    private fun reason(code: Int): String = when (code) {
        ApplicationExitInfo.REASON_EXIT_SELF -> "exited by itself"
        ApplicationExitInfo.REASON_SIGNALED -> "killed by a signal"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
        ApplicationExitInfo.REASON_CRASH -> "crashed"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "crashed (native)"
        ApplicationExitInfo.REASON_ANR -> "not responding"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "a permission changed"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "closed for using too much"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "closed by the user or the system"
        ApplicationExitInfo.REASON_USER_STOPPED -> "user stopped"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "a dependency died"
        ApplicationExitInfo.REASON_OTHER -> "closed by the system"
        // Constants newer than the R floor this runs from, by number.
        14 -> "frozen"
        15 -> "package state changed"
        16 -> "app updated"
        else -> "reason $code"
    }
}
