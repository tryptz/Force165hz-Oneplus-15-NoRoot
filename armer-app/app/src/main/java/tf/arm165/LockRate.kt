package tf.arm165

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.content.SharedPreferences
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.os.Binder
import android.os.Build
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.Display
import java.util.concurrent.Executors

/** Surface state lives on the main thread. Different surfaces must never fight over the panel. */
object LockRate {
    enum class Surface(val key: String, val initial: Int) {
        LOCK("display_lock", RateLock.RATE_165),
        CAMERA("display_camera", RateLock.RATE_120),
        SHADE("display_shade", RateLock.RATE_165)
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val token = Binder()
    private val vote = DisplayVote(
        { RateLock.releaseDisplayRate(token) },
        { RateLock.holdDisplayRate(it, token) }
    )

    @SuppressLint("StaticFieldLeak")
    private var app: Context? = null
    private var policy = DisplayPolicy(0, 0, 0)
    private val wakeGate = WakeGate()
    private var state = PanelState.OTHER
    private var panelOn = false
    private var interactive = false
    private var locked = false
    private var cameraTop: String? = null
    private var availability: CameraManager.AvailabilityCallback? = null
    private val busy = mutableSetOf<String>()
    private val camera get() = CameraFocus.canHold(cameraTop, busy.isNotEmpty())
    private var indicator: HoldOverlay? = null
    private var panelHz: (() -> Int)? = null
    private val session = HoldSession()
    private val motionGate = MotionGate()
    private var motionApps = emptySet<String>()
    private var motionTop: String? = null
    private var lastMotionLog = 0L
    private var presetCameras = emptySet<String>()
    private var fixed = emptySet<String>()
    private val watchingApps get() = fixed.isNotEmpty() || motionApps.isNotEmpty()
    private var fixedVisit: HoldVisit? = null
    private val fixedTop get() = fixedVisit?.pkg
    private val changed = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == ArmedStore.KEY_FIXED || key == ArmedStore.KEY_MOTION || key == PresetStore.MEMBERS) app?.let { sync(it) }
    }
    private var shade = false
    private var split = 0
    private var generation = 0L
    private var desired = 0
    @Volatile private var revision = 0L
    private var failures = 0

    fun selected(c: Context, surface: Surface): Int = selected(ArmedStore.open(c), surface)

    internal fun cameraSetting(prefs: android.content.SharedPreferences) = selected(prefs, Surface.CAMERA)

    private fun selected(prefs: android.content.SharedPreferences, surface: Surface): Int {
        // Keep an explicit opt-out from the old combined switch.
        val default = if (!prefs.getBoolean("lock120_on", true)) 0 else surface.initial
        val id = prefs.getInt(surface.key, default)
        return if (RateLock.isKnown(id)) RateLock.onPanel(id) else RateLock.RATE_NONE
    }

    private fun read(c: Context) = DisplayPolicy(
        selected(c, Surface.LOCK), selected(c, Surface.CAMERA), selected(c, Surface.SHADE)
    )

    fun enabled(c: Context) = read(c).enabled

    fun set(c: Context, surface: Surface, id: Int) {
        require(id == 0 || RateLock.isKnown(id))
        ArmedStore.open(c).edit().putInt(surface.key, RateLock.onPanel(id)).apply()
        if (app != null) sync(c)
        if (surface == Surface.CAMERA) {
            val prefs = ArmedStore.open(c)
            worker.execute {
                synchronized(RateLock) {
                    RateLock.bind(c.applicationContext)
                    ArmedStore.read(prefs).forEach { (pkg, rate) ->
                        if (CameraFocus.matches(pkg)) RateLock.arm(pkg, rate)
                    }
                }
            }
        }
        if (enabled(c)) {
            if (app == null) ArmWatchService.start(c)
        } else ArmWatchService.stopIfIdle(c)
    }

    fun watch(c: Context, sample: () -> Int) {
        if (app != null) return
        panelHz = sample
        indicator = HoldOverlay(c.applicationContext)
        app = c.applicationContext
        ArmedStore.open(c).registerOnSharedPreferenceChangeListener(changed)
        worker.execute { RateLock.bind(c.applicationContext) }
        val dm = c.getSystemService(DisplayManager::class.java)
        if (Build.VERSION.SDK_INT >= 36) {
            dm?.registerDisplayListener(
                c.mainExecutor,
                DisplayManager.EVENT_TYPE_DISPLAY_STATE or DisplayManager.EVENT_TYPE_DISPLAY_CHANGED or
                    DisplayManager.EVENT_TYPE_DISPLAY_REFRESH_RATE,
                displays
            )
        } else {
            dm?.registerDisplayListener(displays, main)
            dm?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate
        }
        sync(c)
    }

    fun sync(c: Context) {
        if (app == null) return
        policy = read(c)
        val prefs = ArmedStore.open(c)
        presetCameras = PresetStore.members(prefs).filterTo(hashSetOf(), CameraFocus::matches)
        fixed = ArmedStore.fixed(prefs)
        motionApps = ArmedStore.motion(prefs) - fixed
        if (motionGate.owner !in motionApps) stopMotion()
        if (fixedTop !in fixed) fixedVisit = null
        refresh(c, force = true)
    }

    private val displays = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) {
            if (id == Display.DEFAULT_DISPLAY) app?.let { refresh(it) }
        }
    }

    // Pre-arm OFF without a timer. On wake the first display callback can
    // arrive before SCREEN_ON, and the keyguard flag can lag both signals.
    private fun refresh(
        c: Context, force: Boolean = false, screenOff: Boolean = false, userPresent: Boolean = false,
    ) {
        val display = c.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
        val next = when (display?.state) {
            Display.STATE_ON -> PanelState.ON
            Display.STATE_OFF -> PanelState.OFF
            Display.STATE_DOZE, Display.STATE_DOZE_SUSPEND -> PanelState.DOZE
            else -> PanelState.OTHER
        }
        val active = !screenOff && c.getSystemService(PowerManager::class.java)?.isInteractive == true
        val keyguard = active && c.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        val now = SystemClock.uptimeMillis()
        val oldDelay = wakeGate.remaining(now)
        val wasUnlocking = wakeGate.unlocking(now)
        val wantLock = wakeGate.wantsLock(next, active, keyguard, now, userPresent)
        val unlocking = !wasUnlocking && wakeGate.unlocking(now)
        val changed = force || unlocking || oldDelay != wakeGate.remaining(now) ||
            next != state || active != interactive || wantLock != locked
        val previousTarget = desired
        val waking = active && !interactive
        if (changed) {
            state = next
            panelOn = next == PanelState.ON
            interactive = active
            locked = wantLock
            Log.i("Arm165", "wake: state=$state interactive=$active keyguard=$keyguard lock=$wantLock")
            resetChecks()
        }
        // A refresh-rate-only callback can reveal a late drop as System UI
        // hands over to the launcher. Do not restart the deadline on that event.
        if (wakeGate.unlocking(now) && desired != 0 && panelOn) {
            val reported = display?.refreshRate ?: 0f
            val targetHz = RateLock.hz(desired)
            val reassert = previousTarget == desired && wakeGate.shouldReassert(now, targetHz, reported)
            if (unlocking || reassert) {
                Log.i("Arm165", "unlock: hold=${wakeGate.remaining(now)}ms target=$targetHz Hz reported=$reported Hz reassert=$reassert")
            }
            if (reassert) send(reassert = true)
        }
        // Some builds discard a request made with the display powered down.
        // Retry a rejected pre-arm when waking, even if its target is unchanged.
        if (waking && locked && desired != 0 && failures > 0) {
            failures = 0
            main.removeCallbacks(retry)
            send()
        }
    }

    fun onScreenOff() {
        app?.let { refresh(it, force = true, screenOff = true) }
    }

    fun onUnlocked() {
        app?.let { refresh(it, force = true, userPresent = true) }
    }

    fun onShade(open: Boolean) {
        val show = open && panelOn && interactive && !locked
        if (shade == show) return
        shade = show
        if (show) stopMotion()
        apply()
    }

    fun onSplit(id: Int) {
        if (app == null || !panelOn || !interactive || locked || split == id) return
        split = id
        if (id != 0) stopMotion()
        apply()
    }

    private fun resetChecks() {
        generation++
        main.removeCallbacks(check)
        if (!panelOn || !interactive || locked) {
            stopCamera()
            fixedVisit = null
            stopMotion()
            shade = false
            split = 0
        }
        if (policy.camera == 0) stopCamera()
        apply()
        if (app != null && interactive && (policy.enabled || split != 0 || watchingApps)) {
            val remaining = wakeGate.remaining(SystemClock.uptimeMillis())
            if (locked) main.postDelayed(check, if (remaining > 0) remaining else 1000L)
            else if (panelOn && (policy.camera != 0 || watchingApps)) main.post(check)
        }
    }

    // Subscribe only during a camera activity. No CameraDevice is opened and
    // no frames are read. A missed Activity pause cannot keep the global
    // request alive after Android reports that the lenses are free again.
    private fun watchCamera(c: Context, pkg: String) {
        cameraTop = pkg
        if (availability != null) return
        val manager = c.getSystemService(CameraManager::class.java) ?: return
        val callback = object : CameraManager.AvailabilityCallback() {
            override fun onCameraUnavailable(cameraId: String) {
                if (availability !== this) return
                if (busy.add(cameraId)) apply()
            }

            override fun onCameraAvailable(cameraId: String) {
                if (availability !== this) return
                if (busy.remove(cameraId)) apply()
            }
        }
        availability = callback
        try {
            manager.registerAvailabilityCallback(callback, main)
        } catch (e: RuntimeException) {
            availability = null
            Log.w("Arm165", "camera status unavailable, using package rate only", e)
        }
    }

    private fun stopCamera() {
        val old = availability
        availability = null
        cameraTop = null
        busy.clear()
        if (old != null) runCatching {
            app?.getSystemService(CameraManager::class.java)?.unregisterAvailabilityCallback(old)
        }
    }

    // The deadline also runs when the next vendor read stalls. An old sample
    // must not keep the display pinned while waiting for a new one.
    private val expireMotion = Runnable {
        if (motionTop != null) {
            Log.i("Arm165", "motion: $motionTop expired")
            motionTop = null
            apply()
        }
    }

    private fun stopMotion() {
        main.removeCallbacks(expireMotion)
        motionGate.clear()
        motionTop = null
    }

    private fun updateMotion(pkg: String?, gpu: Float, fps: Int) {
        if (pkg == null || shade || split != 0 || !panelOn || locked || !interactive) {
            stopMotion()
            return
        }
        val now = SystemClock.uptimeMillis()
        val hz = panelHz?.invoke() ?: 0
        val active = motionGate.sample(pkg, now, hz, gpu, fps)
        val next = if (active) pkg else null
        if (next != motionTop || now - lastMotionLog >= 5000L) {
            Log.i("Arm165", "motion: $pkg hz=$hz gpu=$gpu fps=$fps source=${motionGate.reason} hold=$active")
            lastMotionLog = now
        }
        motionTop = next
        main.removeCallbacks(expireMotion)
        if (active) main.postAtTime(expireMotion, motionGate.until)
    }

    // A camera lookup can finish after screen-off, unlock or a settings change.
    private val check = object : Runnable {
        override fun run() {
            val c = app ?: return
            val pass = generation
            refresh(c)
            if (pass != generation || !panelOn) return
            if (locked || !interactive) {
                main.postDelayed(this, 1000)
                return
            }
            if (policy.camera == 0 && !watchingApps) return
            val eligible = if (shade || split != 0) emptySet() else motionApps
            worker.execute {
                val allowed = Foreground.hasAccess(c)
                val focus = if (allowed) runCatching { Foreground.displayFocus(c) }.getOrNull() else null
                val candidate = focus?.confirmed?.takeIf { it in eligible }
                val gpu = if (candidate != null) Oiface.gpuLoad() else -1f
                val fps = if (candidate != null) Oiface.fps(candidate) else 0
                main.post {
                    if (pass != generation) return@post
                    val top = focus?.top
                    val next = focus?.hold(fixed)?.takeIf { android.provider.Settings.canDrawOverlays(c) }
                    if (fixedVisit != next) {
                        Log.i("Arm165", "hold 165: $fixedTop -> ${next?.pkg} resume=${next?.sequence}")
                    }
                    fixedVisit = next
                    updateMotion(candidate, gpu, fps)
                    if (policy.camera != 0 && top != null && CameraFocus.matches(top)) {
                        if (top != cameraTop) Log.i("Arm165", "camera entered: $top")
                        watchCamera(c, top)
                    } else if (cameraTop != null) {
                        Log.i("Arm165", "camera exited: next=${top ?: "none"}")
                        stopCamera()
                    }
                    apply()
                    if (session.visit != null && desired == RateLock.RATE_165 && failures == 0) {
                        val now = SystemClock.uptimeMillis()
                        val hz = panelHz?.invoke() ?: 0
                        val stalled = indicator?.stalled(now) == true
                        if (session.repair(now, hz, stalled)) {
                            Log.i("Arm165", "hold recovery: $fixedTop panel=$hz Hz stalled=$stalled")
                            indicator?.hide()
                            indicator?.show()
                            send(reassert = true)
                        }
                    }
                    // Keep the existing camera cadence unless holds are configured.
                    val delay = when {
                        !allowed -> 3000L
                        fixedTop != null -> 150L
                        candidate != null -> 200L
                        cameraTop != null || watchingApps -> 250L
                        else -> 500L
                    }
                    if (allowed || watchingApps) main.postDelayed(this, delay)
                }
            }
        }
    }

    private fun apply() {
        // While fully off only the lock-screen request is eligible. Never
        // carry a camera, shade or split-screen request across sleep.
        // Indicator lifetime is independent of the rate ID. Two adjacent
        // surfaces may both choose 165 Hz but only one should produce frames.
        val active = Hold165.draw(fixedTop != null, panelOn && interactive, locked, shade)
        val changedVisit = session.change(if (active) fixedVisit else null)
        if (!active || changedVisit) indicator?.hide()
        if (active) indicator?.show()
        val target = policy.choose(panelOn || locked, locked, shade, camera && cameraTop !in presetCameras, split, active || motionTop != null)
        if (target == desired && !changedVisit) return
        desired = target
        revision++
        failures = 0
        main.removeCallbacks(retry)
        // A quick return can supersede a pending release. Reassert even
        // when the token still remembers the rate of the previous visit.
        send(reassert = active)
    }

    private val retry = Runnable { send(reassert = session.visit != null) }

    private fun send(reassert: Boolean = false) {
        val id = desired
        val version = revision
        val owner = session.visit?.pkg
        val reason = when {
            id == 0 -> "release"
            owner != null -> "hold 165 $owner"
            reassert -> "unlock refresh"
            locked && !panelOn -> "wake pre-arm"
            locked -> "lock"
            shade && policy.shade != 0 -> "shade"
            motionTop != null -> "motion $motionTop"
            camera -> "camera"
            else -> "multiwindow"
        }
        val context = app?.takeIf { panelOn && interactive && !locked }
        worker.execute {
            val ok = synchronized(RateLock) {
                if (version != revision) return@execute
                // Restore the foreground app before renewing the display token.
                // A preset edit may have disarmed it while this task waited.
                if (owner != null && context != null && id == RateLock.RATE_165) {
                    val prefs = ArmedStore.open(context)
                    if (owner !in ArmedStore.fixed(prefs) || ArmedStore.read(prefs)[owner] != id)
                        return@execute
                    RateLock.arm(owner, id, fixed = true)
                }
                if (version != revision) return@execute
                vote.change(id, refresh = reassert)
            }
            val hz = if (id == 0) 0 else RateLock.hz(id)
            Log.i("Arm165", "display: $reason request=$hz Hz accepted=$ok")
            if (ok && id == 0 && context != null && version == revision) {
                // Don't wait for the five-second sweep to restore the app
                // underneath. Never send a blanket 165 Hz vote on exit.
                val top = Foreground.current(context)
                if (top != null && !CameraFocus.matches(top)) synchronized(RateLock) {
                    if (version != revision) return@execute
                    ArmedStore.read(ArmedStore.open(context))[top]?.let {
                        RateLock.arm(top, it)
                    }
                }
            }
            if (ok) {
                main.post {
                    if (version == revision) {
                        failures = 0
                        main.removeCallbacks(retry)
                    }
                }
            } else {
                val cleanup = vote.needsRelease && owner == null
                main.post {
                    if (version != revision) return@post
                    failures++
                    if (failures <= 3) main.postDelayed(retry, 250L * failures)
                    else if (cleanup) main.postDelayed(retry, 5000L)
                }
            }
        }
    }

    fun release() {
        app?.let { ArmedStore.open(it).unregisterOnSharedPreferenceChangeListener(changed) }
        fixed = emptySet()
        motionApps = emptySet()
        stopMotion()
        indicator?.hide()
        indicator = null
        panelHz = null
        fixedVisit = null
        app?.getSystemService(DisplayManager::class.java)?.unregisterDisplayListener(displays)
        stopCamera()
        app = null
        wakeGate.reset()
        state = PanelState.OTHER
        locked = false
        interactive = false
        panelOn = false
        resetChecks()
    }
}
