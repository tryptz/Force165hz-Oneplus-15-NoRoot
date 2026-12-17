package tf.arm165

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast

/** Reads the same OnePlus setting as the original 120 Hz setup row.
 * An unreadable mode is unknown. Never change the system preference. */
internal object StandardSetup {
    private const val MODE = "oplus_customize_screen_refresh_rate"
    private const val STANDARD = 2
    private const val SHOWN = "standard_setup_shown"

    fun isStandard(context: Context): Boolean? = runCatching {
        Settings.Secure.getString(context.contentResolver, MODE)?.toIntOrNull()?.let { it == STANDARD }
    }.getOrNull()

    fun promptOnce(activity: Activity): Boolean {
        val prefs = ArmedStore.open(activity)
        if (prefs.getBoolean(SHOWN, false) || isStandard(activity) == true) return false
        fun remember() { prefs.edit().putBoolean(SHOWN, true).apply() }
        AlertDialog.Builder(activity)
            .setTitle(R.string.standard_title)
            .setMessage(R.string.standard_instructions)
            .setPositiveButton(R.string.standard_open) { _, _ ->
                remember()
                open(activity)
            }
            .setNegativeButton(R.string.standard_later) { _, _ -> remember() }
            .setOnCancelListener { remember() }
            .show()
        return true
    }

    fun open(activity: Activity) {
        for (action in listOf(Settings.ACTION_DISPLAY_SETTINGS, Settings.ACTION_SETTINGS)) {
            try {
                activity.startActivity(Intent(action))
                return
            } catch (_: ActivityNotFoundException) {
                // Some vendor builds only provide the top-level Settings screen.
            } catch (_: SecurityException) {
                // Try the public Settings entry point.
            }
        }
        Toast.makeText(activity, R.string.standard_path, Toast.LENGTH_LONG).show()
    }
}
