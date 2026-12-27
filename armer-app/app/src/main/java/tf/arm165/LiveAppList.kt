package tf.arm165

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper

/**
 * The installed apps for one screen, loaded on [start] and again whenever an
 * app is installed or removed until [stop].
 *
 * Both screens used to list packages once, in onCreate. An app installed while
 * Armer was open then stayed missing from the list and from search until Armer
 * was restarted (issue #36).
 */
internal class LiveAppList(
    private val activity: Activity,
    private val onReady: (List<AppEntry>) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val reload = Runnable(::load)
    private var turn = 0
    private var delivered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // An update removes and adds the package again; the list is the same.
            if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
            // Restoring a phone installs apps in a burst: list them once at the end.
            main.removeCallbacks(reload)
            main.postDelayed(reload, SETTLE_MS)
        }
    }

    fun start() {
        activity.registerReceiver(receiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package") // without it no package broadcast matches
        })
        load()
    }

    fun stop() {
        main.removeCallbacks(reload)
        activity.unregisterReceiver(receiver)
    }

    private fun load() {
        val mine = ++turn
        AppCatalog.loadAsync(activity.packageManager) { entries ->
            // The catalog loads on several threads, so an older list can land last.
            if (mine != turn || activity.isFinishing || activity.isDestroyed) return@loadAsync
            // A listing that failed comes back empty. Keep the one on screen.
            if (entries.isEmpty() && delivered) return@loadAsync
            delivered = true
            onReady(entries)
        }
    }

    private companion object {
        const val SETTLE_MS = 400L
    }
}
