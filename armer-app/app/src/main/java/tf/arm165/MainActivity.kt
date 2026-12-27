package tf.arm165

import android.Manifest
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

class MainActivity : ShellActivity() {

    private var order = AppOrder.AZ

    private var all: List<AppEntry> = emptyList()
    private var shown: List<AppEntry> = emptyList()

    /** Package to vendor rateId, mirroring what [ArmedStore] has on disk. */
    private val armed = LinkedHashMap<String, Int>()
    private val fixed = mutableSetOf<String>()
    private val motion = mutableSetOf<String>()
    private var pendingMotion = false
    private var pendingHold: AppEntry? = null
    private var requestedOverlay = false

    /** The rate a plain row tap arms at, picked in the hero's selector. */
    private var activeRate = RateLock.DEFAULT_RATE

    private var filter = Filter.ALL

    private lateinit var armedCount: TextView
    private lateinit var armedSub: TextView
    private lateinit var armedBar: ProgressBar
    private lateinit var rateSegments: LinearLayout
    private lateinit var watchdogDot: View
    private lateinit var watchdogLabel: TextView
    private lateinit var chips: List<Pair<TextView, Filter>>
    private var segments: List<Pair<TextView, Int>> = emptyList()
    private lateinit var adapter: AppRowAdapter

    private val apps = LiveAppList(this) { entries ->
        all = entries
        // The widget's bar needs a denominator and cannot afford to list
        // every installed package itself.
        prefs.edit().putInt(ArmedStore.KEY_TOTAL, entries.size).apply()
        loading = false
        applyFilter()
        refreshStatus()
    }

    override val layoutRes = R.layout.activity_main
    override val actionIds = listOf(R.id.btn_rearm, R.id.btn_arm_all, R.id.btn_clear, R.id.btn_presets)

    // ------------------------------------------------------------------ setup

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getString("holdPackage")?.let { pkg ->
            pendingHold = AppEntry(pkg, savedInstanceState.getString("holdLabel") ?: pkg, false, false)
            pendingMotion = savedInstanceState.getBoolean("pendingMotion")
            requestedOverlay = savedInstanceState.getBoolean("holdOverlay")
        }
        // No-op after the first process start; makes the Settings log view work.
        LogRing // touch so the object is initialized early
        // Which build this is decides what the vendor call is numbered with, so
        // settle that first. On the worker, ahead of every withdrawal and
        // re-arm below: they all post to the same single thread, so this runs
        // before any of them sends anything.
        worker.execute { RateLock.bind(applicationContext) }
        // An armed set written by a build whose "Arm all" swept in the
        // framework and SystemUI still names them, and the watchdog would keep
        // voting for packages whose windows sit next to every app's. Drop them
        // and withdraw the votes they left live. Idempotent — the service does
        // the same on its own start, and a clean set gets nothing back.
        ArmedStore.dropUnvotable(prefs).takeIf { it.isNotEmpty() }?.let { unvotable ->
            worker.execute {
                synchronized(RateLock) {
                    unvotable.forEach { (pkg, rateId) -> RateLock.release(pkg, rateId) }
                }
            }
        }
        armed.putAll(ArmedStore.read(prefs))
        fixed.addAll(ArmedStore.fixed(prefs))
        motion.addAll(ArmedStore.motion(prefs))
        activeRate = prefs.getInt(ArmedStore.KEY_RATE, RateLock.DEFAULT_RATE)
            .takeIf { RateLock.isKnown(it) } ?: RateLock.DEFAULT_RATE
        armedCount = findViewById(R.id.armed_count)
        armedSub = findViewById(R.id.armed_sub)
        armedBar = findViewById(R.id.armed_bar)
        rateSegments = findViewById(R.id.rate_segments)
        watchdogDot = findViewById(R.id.watchdog_dot)
        watchdogLabel = findViewById(R.id.watchdog_label)
        val sort = findViewById<TextView>(R.id.btn_sort)
        order = readOrder(prefs, MAIN_SORT, homeOrders)
        fun updateSort() {
            sort.isSelected = order != AppOrder.AZ
            sort.contentDescription = getString(R.string.p_sort_desc, getString(order.caption()))
        }
        updateSort()
        sort.setOnClickListener {
            chooseOrder(prefs, MAIN_SORT, homeOrders, order) {
                order = it
                updateSort()
                applyFilter()
                list.setSelection(0)
            }
        }
        chips = listOf(
            findViewById<TextView>(R.id.chip_all) to Filter.ALL,
            findViewById<TextView>(R.id.chip_armed) to Filter.ARMED,
            findViewById<TextView>(R.id.chip_unarmed) to Filter.UNARMED,
            findViewById<TextView>(R.id.chip_games) to Filter.GAMES,
            findViewById<TextView>(R.id.chip_user) to Filter.USER,
            findViewById<TextView>(R.id.chip_system) to Filter.SYSTEM,
        )
        chips.forEach { (chip, value) ->
            chip.setOnClickListener {
                if (filter == value) return@setOnClickListener
                filter = value
                syncChips(chips, filter)
                applyFilter()
                list.setSelection(0)
            }
        }
        syncChips(chips, filter)
        wireRates()
        wireActions()

        adapter = AppRowAdapter(
            activity = this,
            items = { shown },
            armedRate = { armed[it] },
            isFixed = { it in fixed },
            onMotion = { it in motion },
            fallbackRate = { activeRate },
            onTap = ::onRowTapped,
            onDetails = ::showRatePicker,
        )
        list.adapter = adapter
        refreshStatus()
        updateState()

        reArmSavedQuietly() // covers a reboot the boot receiver missed
        apps.start()
        ArmWatchService.start(this) // watchdog: beat games that pin their own frame rate
        requestNotificationPermission()
    }

    // Wait for the notification permission sheet to close. Let the setup
    // prompt finish before showing a possible update dialog.
    private var setupChecked = false
    private var updatesChecked = false

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || isFinishing || isDestroyed) return
        if (!setupChecked) {
            setupChecked = true
            if (StandardSetup.promptOnce(this)) return
        }
        if (updatesChecked) return
        updatesChecked = true
        if (UpdateCheck.due(prefs)) {
            UpdateCheck.check(this, prefs) { release ->
                if (release != null && UpdateCheck.isNewer(release.version, UpdateCheck.installed(this))) {
                    UpdateCheck.offer(this, release)
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingHold?.let {
            outState.putString("holdPackage", it.pkg)
            outState.putString("holdLabel", it.label)
            outState.putBoolean("pendingMotion", pendingMotion)
            outState.putBoolean("holdOverlay", requestedOverlay)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        apps.stop()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        reloadArmed()
        pendingHold?.let { entry ->
            pendingHold = null
            if (pendingMotion) {
                pendingMotion = false
                if (Foreground.hasAccess(this)) setRate(entry, RateLock.RATE_165, moving = true)
                else snack(getString(R.string.motion_missing))
            } else if (!Foreground.hasAccess(this) || (requestedOverlay && !Settings.canDrawOverlays(this))) {
                snack(getString(R.string.hold_missing))
            } else finishHoldSetup(entry)
        }
    }

    private fun reloadArmed() {
        updatePresetLabel()
        val latest = ArmedStore.read(prefs)
        val latestFixed = ArmedStore.fixed(prefs)
        val latestMotion = ArmedStore.motion(prefs)
        if (latest != armed || latestFixed != fixed || latestMotion != motion) {
            motion.clear()
            motion.addAll(latestMotion)
            fixed.clear()
            fixed.addAll(latestFixed)
            armed.clear()
            armed.putAll(latest)
            applyFilter()
            refreshStatus()
        }
    }

    private fun updatePresetLabel() {
        val active = PresetStore.active(prefs)
        findViewById<TextView>(R.id.btn_presets).apply {
            isSelected = active != null
            text = if (active == null) getString(R.string.p_presets) else getString(R.string.p_active_name, active.name)
        }
    }

    private fun openMember(entry: AppEntry): Boolean {
        if (entry.pkg !in PresetStore.members(prefs)) return false
        startActivity(Intent(this, PresetsActivity::class.java).putExtra("editActive", true))
        return true
    }

    // --------------------------------------------------------------- controls

    /**
     * Builds the segmented rate selector from [RateLock.RATES]: every rate, on
     * every phone. One past this panel's ceiling is voted at the ceiling
     * ([RateLock.onPanel]), and [selectRate] says so when it is picked.
     */
    private fun wireRates() {
        segments = RateLock.RATES.map { (rateId, hz) ->
            val segment = TextView(this, null, 0, R.style.Segment).apply {
                // A style can't carry layout params onto a view built in code.
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                text = hz.toString()
                contentDescription = getString(R.string.rate_hz, hz)
                setOnClickListener { selectRate(rateId) }
            }
            rateSegments.addView(segment)
            segment to rateId
        }
        syncChips(segments, activeRate)
    }

    private fun selectRate(rateId: Int) {
        if (activeRate == rateId) return
        activeRate = rateId
        prefs.edit().putInt(ArmedStore.KEY_RATE, rateId).apply()
        syncChips(segments, activeRate)
        adapter.notifyDataSetChanged() // unarmed rows describe the rate they would use
        noteFallback(rateId)
    }

    /** Says so when [rateId] is past this panel and will run at its ceiling instead. */
    private fun noteFallback(rateId: Int): Boolean {
        if (!RateLock.fallsBack(rateId)) return false
        val runsAt = RateLock.hz(RateLock.onPanel(rateId))
        snack(getString(R.string.rate_unsupported, RateLock.hz(rateId), Build.MODEL, runsAt))
        return true
    }

    private fun wireActions() {
        findViewById<View>(R.id.btn_presets).setOnClickListener {
            if (!rejectWhileBusy()) startActivity(Intent(this, PresetsActivity::class.java))
        }
        findViewById<View>(R.id.btn_rearm).setOnClickListener { reArmSaved() }
        findViewById<View>(R.id.btn_arm_all).setOnClickListener { armAll() }
        findViewById<View>(R.id.btn_clear).setOnClickListener { clearAll() }
        findViewById<View>(R.id.btn_help).setOnClickListener {
            startActivity(Intent(this, HelpActivity::class.java))
        }
        findViewById<View>(R.id.btn_settings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<View>(R.id.btn_coffee).setOnClickListener {
            open(Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.coffee_url))))
        }
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (t: ActivityNotFoundException) {
            snack(getString(R.string.no_browser))
        }
    }

    // ------------------------------------------------------------------ state

    override fun onQueryChanged() = applyFilter()

    private fun applyFilter() {
        shown = appResults(all, query, filter, order, armed.keys) { pkg ->
            armed[pkg]?.let(RateLock::hz) ?: 0
        }
        adapter.notifyDataSetChanged()
        updateState()
    }

    private fun updateState() = renderState(
        empty = shown.isEmpty(),
        emptyTitle = R.string.empty_title,
        emptyBody = when {
            query.isNotEmpty() -> R.string.empty_body
            filter == Filter.ARMED -> R.string.empty_armed_body
            filter == Filter.UNARMED -> R.string.empty_unarmed_body
            else -> R.string.empty_body
        },
    )

    private fun refreshStatus() {
        val count = armed.size
        armedCount.text = count.toString()
        armedSub.text = when {
            loading -> getString(R.string.hero_loading)
            count == 0 -> getString(R.string.hero_of, all.size)
            else -> rateBreakdown()
        }
        armedBar.max = maxOf(all.size, 1)
        armedBar.setProgress(if (loading) 0 else count, true)

        val live = count > 0
        watchdogLabel.setText(if (live) R.string.watchdog_live else R.string.watchdog_idle)
        watchdogDot.backgroundTintList = ColorStateList.valueOf(
            getColor(if (live) R.color.accent else R.color.text_disabled)
        )
    }

    /** e.g. "165 Hz × 8  ·  120 Hz × 4", fastest first, skipping unused rates. */
    private fun rateBreakdown(): String =
        RateLock.RATES.asReversed().mapNotNull { (rateId, hz) ->
            val n = armed.count { it.value == rateId }
            if (n == 0) null else getString(R.string.rate_breakdown_part, hz, n)
        }.joinToString("  ·  ")

    /** Call after [armed] changes so the hero, the rows and the Armed and Unarmed filters agree again. */
    private fun onArmedChanged() {
        fixed.retainAll(armed.keys)
        motion.retainAll(armed.keys)
        ArmedStore.write(prefs, armed, fixed, motion)
        updatePresetLabel()
        ArmWidget.refresh(this)
        // Nothing left to hold: a watchdog that keeps ticking every few seconds
        // would only spend battery and show a notification about no apps.
        if (armed.isEmpty()) ArmWatchService.stopIfIdle(this)
        if (isFinishing || isDestroyed) return
        refreshStatus()
        val listsArmed = filter == Filter.ARMED || filter == Filter.UNARMED
        if (listsArmed || order == AppOrder.ARMED || order == AppOrder.HZ) applyFilter() else { adapter.notifyDataSetChanged(); updateState() }
    }

    // ---------------------------------------------------------------- actions

    private fun onRowTapped(entry: AppEntry, toggle: RateSwitch) {
        if (rejectWhileBusy()) return
        when {
            openMember(entry) -> return
            entry.pkg in armed -> disarm(entry, toggle)
            // Arming the shade is not like arming an app; say so once.
            entry.pkg == RateLock.SYSTEM_UI && !prefs.getBoolean(KEY_WARNED_SYSTEM_UI, false) ->
                confirmSystemUi { arm(entry, activeRate, null) }
            prefs.getBoolean(KEY_WARNED, false) -> arm(entry, activeRate, toggle)
            // behind the dialog the row repaints itself, so nothing to animate
            else -> confirmFirstTime { arm(entry, activeRate, null) }
        }
    }

    /**
     * The SystemUI-specific warning, shown once. The generic first-run dialog
     * is about the vendor IPC; this one is about what a vote on always-visible
     * windows does to the rest of the display.
     */
    private fun confirmSystemUi(onYes: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(R.string.systemui_title)
            .setMessage(R.string.systemui_body)
            .setPositiveButton(R.string.systemui_yes) { _, _ ->
                prefs.edit().putBoolean(KEY_WARNED_SYSTEM_UI, true).apply()
                onYes()
            }
            .setNegativeButton(R.string.risk_no, null)
            .show()
    }

    private fun arm(entry: AppEntry, rateId: Int, toggle: RateSwitch?) {
        if (rejectWhileBusy()) return
        toggle?.setChecked(true, animate = true)
        if (RateLock.arm(entry.pkg, rateId)) {
            armed[entry.pkg] = rateId
            ArmWatchService.start(this)
        } else {
            snack(getString(armFailure(), entry.label))
        }
        onArmedChanged()
    }

    /**
     * Why the vote did not land, in the one sentence a snackbar has room for.
     * A build with no vendor service, one that has closed it, and one that
     * takes a different call are three different answers — and only the last
     * of those is worth a bug report.
     */
    private fun armFailure(): Int = when (RateLock.lastFault) {
        RateLock.Fault.SHAPE -> R.string.arm_wrong_build
        RateLock.Fault.DENIED -> R.string.arm_denied
        RateLock.Fault.UNREACHABLE -> R.string.arm_no_service
        else -> R.string.arm_failed
    }

    private fun disarm(entry: AppEntry, toggle: RateSwitch?) {
        if (rejectWhileBusy()) return
        toggle?.setChecked(false, animate = true)
        val rateId = armed.remove(entry.pkg) ?: return
        // Drop it from the stored set before touching the vendor: the watchdog
        // reads that set inside the same lock the release takes, so a tick can
        // no longer land in between and pin the app straight back.
        onArmedChanged()
        worker.execute {
            val released = synchronized(RateLock) { RateLock.release(entry.pkg, rateId) }
            if (!released) ui { snack(getString(R.string.disarm_failed, entry.label)) }
        }
    }

    private fun setRate(entry: AppEntry, rateId: Int, hold: Boolean = false, moving: Boolean = false) {
        if (rejectWhileBusy()) return
        if (armed[entry.pkg] == rateId && (entry.pkg in fixed) == hold && (entry.pkg in motion) == moving) return
        if (!RateLock.arm(entry.pkg, rateId, fixed = hold)) {
            snack(getString(armFailure(), entry.label))
            return
        }
        armed[entry.pkg] = rateId
        if (moving) motion.add(entry.pkg) else motion.remove(entry.pkg)
        if (hold) fixed.add(entry.pkg) else fixed.remove(entry.pkg)
        onArmedChanged()
        ArmWatchService.start(this)
        if (moving) snack(getString(R.string.motion_set, entry.label))
        else if (hold) snack(getString(R.string.hold_set, entry.label))
        else if (!noteFallback(rateId)) snack(getString(R.string.rate_set, entry.label, RateLock.hz(rateId)))
    }

    private fun requestMotion(entry: AppEntry) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.motion_title, entry.label))
            .setMessage(R.string.motion_detail)
            .setPositiveButton(if (Foreground.hasAccess(this)) R.string.motion_enable else R.string.usage_title) { _, _ ->
                if (Foreground.hasAccess(this)) setRate(entry, RateLock.RATE_165, moving = true)
                else if (openUsageAccess()) {
                    pendingMotion = true
                    pendingHold = entry
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun requestHold(entry: AppEntry) {
        val needsAccess = !Foreground.hasAccess(this) || !Settings.canDrawOverlays(this)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.hold_title, entry.label))
            .setMessage(getString(R.string.hold_detail) +
                if (needsAccess) "\n\n" + getString(R.string.hold_usage) else "")
            .setPositiveButton(if (needsAccess) R.string.hold_setup else R.string.hold_165) { _, _ ->
                finishHoldSetup(entry)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun finishHoldSetup(entry: AppEntry) {
        requestedOverlay = false
        when {
            !Foreground.hasAccess(this) -> if (openUsageAccess()) pendingHold = entry
            !Settings.canDrawOverlays(this) -> {
                requestedOverlay = true
                val action = Settings.ACTION_MANAGE_OVERLAY_PERMISSION
                val direct = Intent(action, Uri.fromParts("package", packageName, null))
                for (intent in listOf(direct, Intent(action))) {
                    try {
                        startActivity(intent)
                        pendingHold = entry
                        return
                    } catch (_: ActivityNotFoundException) {
                    } catch (_: SecurityException) {
                    }
                }
                snack(getString(R.string.hold_missing))
            }
            else -> {
                setRate(entry, RateLock.RATE_165, hold = true)
                LockRate.sync(this)
            }
        }
    }

    private fun showRatePicker(entry: AppEntry) {
        if (rejectWhileBusy() || openMember(entry)) return
        val current = armed[entry.pkg]
        val rates = RateLock.RATES
        val labels = rates.map { getString(R.string.rate_hz, it.second) }.toMutableList()
        // System UI has dedicated lock and shade settings and no regular top activity.
        if (entry.pkg != RateLock.SYSTEM_UI) labels += getString(R.string.hold_165)
        if (entry.pkg != RateLock.SYSTEM_UI && !CameraFocus.matches(entry.pkg)) labels += getString(R.string.motion_165)
        val checked = when (entry.pkg) {
            in fixed -> rates.size
            in motion -> rates.size + 1
            else -> rates.indexOfFirst { it.first == (current ?: activeRate) }
        }
        val builder = AlertDialog.Builder(this)
            .setTitle(entry.label)
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                dialog.dismiss()
                confirmFirstTime {
                    if (which == rates.size) requestHold(entry)
                    else if (which == rates.size + 1) requestMotion(entry)
                    else setRate(entry, rates[which].first)
                }
            }
            .setNegativeButton(R.string.risk_no, null)
        if (current != null) {
            builder.setNeutralButton(R.string.rate_picker_disarm) { _, _ -> disarm(entry, null) }
        }
        builder.show()
    }

    private fun reArmSaved() {
        val saved = armed.toMap()
        if (saved.isEmpty()) {
            snack(getString(R.string.nothing_saved))
            return
        }
        runBusy(getString(R.string.rearming)) {
            // Foreground last, like every other sweep — see RateLock.armEach.
            val ok = synchronized(RateLock) {
                RateLock.armEach(saved, Oiface.currentGamePackage()).size
            }
            ui { snack(getString(R.string.rearmed, ok, saved.size)) }
        }
    }

    private fun armAll() {
        if (all.isEmpty() || rejectWhileBusy()) return
        val rate = activeRate
        confirmArmAll(rate) { confirmed ->
            confirmFirstTime {
                val n = all.count { it.pkg !in Sweeps.skip(packageName) }
                runBusy(getString(R.string.arming_all, n, RateLock.hz(rate))) {
                    val (done, total) = Sweeps.armAll(applicationContext, confirmed, rate)
                    ArmWidget.refresh(applicationContext)
                    ui {
                        reloadArmed()
                        if (armed.isNotEmpty()) ArmWatchService.start(this)
                        when {
                            total < 0 -> snack(getString(R.string.p_failed))
                            fixed.isEmpty() && motion.isEmpty() ->
                                snack(getString(R.string.armed_all, done, total, RateLock.hz(rate)))
                            else -> snack(getString(R.string.hold_sweep, done, total))
                        }
                    }
                }
            }
        }
    }

    private fun clearAll() {
        if (rejectWhileBusy()) return
        val saved = armed.toMap()
        if (saved.isEmpty()) {
            snack(getString(R.string.nothing_saved))
            return
        }
        // Emptied up front for the same reason as a single disarm: nothing the
        // watchdog can read may still name an app this sweep is releasing.
        armed.clear()
        onArmedChanged()
        runBusy(getString(R.string.clearing)) {
            val stuck = synchronized(RateLock) {
                saved.count { (pkg, rateId) -> !RateLock.release(pkg, rateId) }
            }
            ui {
                snack(
                    if (stuck == 0) resources.getQuantityString(R.plurals.cleared, saved.size, saved.size)
                    else resources.getQuantityString(R.plurals.clear_failed, stuck, stuck)
                )
            }
        }
    }

    private fun reArmSavedQuietly() {
        // Boot catch-up ONLY: when the watchdog service is alive in this
        // process it already holds the votes and — critically — its own park
        // state. Re-arming behind its back would land 165 votes right over
        // a parked 120 set and un-park everything, so a mere cold start of
        // the activity (task discard, debug reinstall, user revisit) must
        // not touch the votes.
        if (ArmWatchService.running) return
        val saved = armed.toMap()
        if (saved.isEmpty()) return
        worker.execute {
            synchronized(RateLock) { RateLock.armEach(saved, Oiface.currentGamePackage()) }
        }
    }

    private fun requestNotificationPermission() {
        // The watchdog runs as a foreground service; without this its silent
        // notification never shows and Android may not keep the service alive.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS)
        }
    }

    private companion object {
        const val REQ_NOTIFICATIONS = 165
    }
}
