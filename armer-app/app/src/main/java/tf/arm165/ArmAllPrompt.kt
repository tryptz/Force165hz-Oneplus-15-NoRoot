package tf.arm165

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle

internal fun Activity.confirmArmAll(
    rate: Int, cancelled: () -> Unit = {}, proceed: (String?) -> Unit,
) {
    val current = PresetStore.active(ArmedStore.open(this))
    if (current == null) {
        proceed(null)
        return
    }
    AlertDialog.Builder(this)
        .setTitle(R.string.p_arm_title)
        .setMessage(getString(R.string.p_arm_warning, current.name, RateLock.hz(rate)))
        .setNegativeButton(android.R.string.cancel) { _, _ -> cancelled() }
        .setOnCancelListener { cancelled() }
        .setPositiveButton(R.string.p_arm_continue) { _, _ -> proceed(current.id) }
        .show()
}

/** The home widget must ask before it can replace a preset as well. */
class ArmAllPrompt : Activity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val rate = ArmedStore.open(this).getInt(ArmedStore.KEY_RATE, RateLock.DEFAULT_RATE)
            .takeIf(RateLock::isKnown) ?: RateLock.DEFAULT_RATE
        confirmArmAll(rate, { finish() }) { confirmed ->
            startForegroundService(Intent(this, ArmWatchService::class.java)
                .setAction(ArmWidget.ACTION_ARM_ALL)
                .putExtra("confirmedPreset", confirmed)
                .putExtra(WidgetRate.EXTRA_RATE, rate))
            finish()
        }
    }
}
