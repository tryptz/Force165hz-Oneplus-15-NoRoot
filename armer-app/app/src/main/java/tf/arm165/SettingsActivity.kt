package tf.arm165

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.widget.TextView
import android.widget.Toast

/**
 * The app's own switches, and the way into the live log.
 *
 * The console used to be this screen. It is its own page now ([LogActivity]):
 * a setting and a scrolling log were competing for the same room, and the log's
 * controls lost.
 */
class SettingsActivity : Activity() {

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        // Edge-to-edge: without this the header sits under the status bar
        // and its buttons cannot be pressed. Same treatment ShellActivity gives
        // the main screens, minus the furniture it manages.
        val root = findViewById<View>(R.id.settings_root)
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            } else {
                @Suppress("DEPRECATION")
                null
            }
            val top = bars?.top ?: @Suppress("DEPRECATION") insets.systemWindowInsetTop
            val bottom = bars?.bottom ?: @Suppress("DEPRECATION") insets.systemWindowInsetBottom
            root.setPadding(0, top, 0, bottom)
            insets
        }
        root.requestApplyInsets()

        findViewById<View>(R.id.btn_back).setOnClickListener { finish() }

        findViewById<View>(R.id.standard_open).setOnClickListener { StandardSetup.open(this) }

        // Usage access cannot be granted from here — only asked for. The
        // switch reports the state and the row opens the system page; onResume
        // re-reads it, which is how the switch follows a grant made there.
        findViewById<View>(R.id.row_usage).setOnClickListener { openUsageAccess() }

        val updateSub = findViewById<TextView>(R.id.update_sub)
        updateSub.text = getString(R.string.update_row_sub, UpdateCheck.installed(this))
        findViewById<View>(R.id.row_update).setOnClickListener { checkForUpdate(updateSub) }

        findViewById<View>(R.id.row_lock).setOnClickListener {
            pickRate(LockRate.Surface.LOCK, R.string.display_lock)
        }
        findViewById<View>(R.id.row_camera).setOnClickListener {
            pickRate(LockRate.Surface.CAMERA, R.string.display_camera)
        }
        findViewById<View>(R.id.row_shade).setOnClickListener {
            pickRate(LockRate.Surface.SHADE, R.string.display_shade)
        }
        findViewById<View>(R.id.shade_access).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.shade_service)
                .setMessage(R.string.shade_description)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.open_accessibility) { _, _ ->
                    try {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(this, R.string.access_unavailable, Toast.LENGTH_LONG).show()
                    }
                }.show()
        }

        findViewById<View>(R.id.row_language).setOnClickListener { pickLanguage() }
        findViewById<TextView>(R.id.language_sub).text = AppLanguage.label(this, AppLanguage.current(this))

        findViewById<View>(R.id.row_counter).setOnClickListener {
            startActivity(Intent(this, CounterActivity::class.java))
        }

        findViewById<View>(R.id.row_fps).setOnClickListener {
            startActivity(Intent(this, FpsTestActivity::class.java))
        }

        findViewById<View>(R.id.row_log).setOnClickListener {
            startActivity(Intent(this, LogActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        val standard = StandardSetup.isStandard(this)
        findViewById<TextView>(R.id.standard_title).setText(
            if (standard == true) R.string.standard_active else R.string.standard_title
        )
        findViewById<TextView>(R.id.standard_detail).setText(when (standard) {
            true -> R.string.standard_path
            false -> R.string.standard_instructions
            null -> R.string.standard_unknown
        })
        findViewById<View>(R.id.standard_open).visibility = if (standard == true) View.GONE else View.VISIBLE
        syncUsageRow()
        syncBindingRow()
        LockRate.sync(this)
        syncRates()
    }

    private fun label(id: Int) = if (id == 0) getString(R.string.display_auto)
        else getString(R.string.display_hz, RateLock.hz(id))

    private fun syncRates() {
        val lock = LockRate.selected(this, LockRate.Surface.LOCK)
        val camera = LockRate.selected(this, LockRate.Surface.CAMERA)
        val shade = LockRate.selected(this, LockRate.Surface.SHADE)
        findViewById<TextView>(R.id.lock_rate).text = label(lock)
        findViewById<TextView>(R.id.camera_rate).text = label(camera)
        findViewById<TextView>(R.id.shade_rate).text = label(shade)
        findViewById<TextView>(R.id.display_hint).text = buildString {
            append(getString(R.string.display_hint))
            if (camera != 0 && !Foreground.hasAccess(this@SettingsActivity)) {
                append("\n").append(getString(R.string.camera_needs_usage))
            }
        }
        findViewById<TextView>(R.id.shade_access).apply {
            visibility = if (shade == 0 && !ShadeService.connected) View.GONE else View.VISIBLE
            setText(if (ShadeService.connected) R.string.shade_manage else R.string.shade_enable)
        }
    }

    private fun pickRate(surface: LockRate.Surface, title: Int) {
        val ids = listOf(0) + RateLock.RATES_FOR_DEVICE.map { it.first }
        val current = LockRate.selected(this, surface)
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(ids.map(::label).toTypedArray(), ids.indexOf(current)) { dialog, index ->
                LockRate.set(this, surface, ids[index])
                syncRates()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * What the check at launch found. It is on the screen because on a build
     * this app was not written on it separates "the vendor closed the call"
     * from "this app is dialling the wrong number", and only the second is
     * something a report can fix. [RateLock.bind] has run by the time this
     * page can be opened — it is the first thing the main screen does.
     */
    private fun syncBindingRow() {
        val code = RateLock.voteCode
        findViewById<TextView>(R.id.binding_sub).text = when (RateLock.binding) {
            RateLock.Binding.STUB -> getString(R.string.binding_stub, code)
            RateLock.Binding.PROXY -> getString(R.string.binding_proxy)
            RateLock.Binding.PROBED -> getString(R.string.binding_probed, code)
            RateLock.Binding.SCANNED -> getString(R.string.binding_scanned, code)
            RateLock.Binding.ASSUMED -> getString(R.string.binding_assumed, code)
            RateLock.Binding.ABSENT -> getString(R.string.binding_absent)
            RateLock.Binding.NONE -> getString(R.string.binding_pending)
        }
    }

    /**
     * The grant only changes anything past [ArmWatchService.FULL_SWEEP_MAX]
     * armed apps: at or under it every armed app is voted on every pass, so a
     * single game needs nothing. The row says which of those two the user is
     * actually in rather than asking for a permission they may never need.
     */
    private fun syncUsageRow() {
        val granted = Foreground.hasAccess(this)
        val armed = ArmedStore.read(ArmedStore.open(this)).size
        val bound = ArmWatchService.FULL_SWEEP_MAX
        findViewById<RateSwitch>(R.id.usage_switch).setChecked(granted, animate = false)
        findViewById<TextView>(R.id.usage_sub).text = when {
            granted -> getString(R.string.usage_on, bound)
            armed > bound -> getString(R.string.usage_off_needed, armed, bound)
            else -> getString(R.string.usage_off, bound)
        }
    }

    /** The manual check: always asks, whatever the once-a-day gate says. */
    private fun checkForUpdate(sub: TextView) {
        val installed = UpdateCheck.installed(this)
        sub.setText(R.string.update_checking)
        UpdateCheck.check(this, ArmedStore.open(this)) { release ->
            sub.text = when {
                release == null -> getString(R.string.update_failed)
                UpdateCheck.isNewer(release.version, installed) -> {
                    UpdateCheck.offer(this, release)
                    getString(R.string.update_available_sub, release.version)
                }
                else -> getString(R.string.update_latest, installed)
            }
        }
    }

    private fun pickLanguage() {
        val tags = AppLanguage.TAGS
        val current = AppLanguage.current(this)
        AlertDialog.Builder(this)
            .setTitle(R.string.language_title)
            .setSingleChoiceItems(tags.map { AppLanguage.label(this, it) }.toTypedArray(), tags.indexOf(current)) { dialog, which ->
                dialog.dismiss()
                if (tags[which] != current) AppLanguage.set(this, tags[which])
            }
            .show()
    }

    private fun openUsageAccess() {
        // The per-app page is the one worth landing on; not every build
        // resolves it, so fall back to the list and then to saying so.
        val direct = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            .setData(android.net.Uri.fromParts("package", packageName, null))
        try {
            startActivity(direct)
            return
        } catch (t: ActivityNotFoundException) {
            // fall through to the undirected list
        }
        try {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        } catch (t: ActivityNotFoundException) {
            Toast.makeText(this, R.string.usage_no_screen, Toast.LENGTH_LONG).show()
        }
    }
}
