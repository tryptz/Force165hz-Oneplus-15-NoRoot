package tf.arm165

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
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

    fun watch(c: Context) {
        if (app != null) return
        app = c.applicationContext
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
        apply()
    }

    fun onSplit(id: Int) {
        if (app == null || !panelOn || !interactive || locked || split == id) return
        split = id
        apply()
    }

    private fun resetChecks() {
        generation++
        main.removeCallbacks(check)
        if (!panelOn || !interactive || locked) {
            stopCamera()
            shade = false
            split = 0
        }
        if (policy.camera == 0) stopCamera()
        apply()
        if (app != null && interactive && (policy.enabled || split != 0)) {
            val remaining = wakeGate.remaining(SystemClock.uptimeMillis())
            if (locked) main.postDelayed(check, if (remaining > 0) remaining else 1000L)
            else if (panelOn && policy.camera != 0) main.post(check)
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
            if (policy.camera == 0) return
            if (!Foreground.hasAccess(c)) {
                stopCamera()
                apply()
                return
            }
            worker.execute {
                val top = runCatching { Foreground.current(c) }.getOrNull()
                main.post {
                    if (pass != generation) return@post
                    if (top != null && CameraFocus.matches(top)) {
                        if (top != cameraTop) Log.i("Arm165", "camera entered: $top")
                        watchCamera(c, top)
                    } else if (cameraTop != null) {
                        Log.i("Arm165", "camera exited: next=${top ?: "none"}")
                        stopCamera()
                    }
                    apply()
                    main.postDelayed(this, if (cameraTop != null) 250L else 500L)
                }
            }
        }
    }

    private fun apply() {
        // While fully off only the lock-screen request is eligible. Never
        // carry a camera, shade or split-screen request across sleep.
        val target = policy.choose(panelOn || locked, locked, shade, camera, split)
        if (target == desired) return
        desired = target
        revision++
        failures = 0
        main.removeCallbacks(retry)
        send()
    }

    private val retry = Runnable { send() }

    private fun send(reassert: Boolean = false) {
        val id = desired
        val version = revision
        val reason = when {
            id == 0 -> "release"
            reassert -> "unlock refresh"
            locked && !panelOn -> "wake pre-arm"
            locked -> "lock"
            shade && policy.shade != 0 -> "shade"
            camera -> "camera"
            else -> "multiwindow"
        }
        val context = app?.takeIf { panelOn && interactive && !locked }
        worker.execute {
            val ok = synchronized(RateLock) {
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
            if (!ok) {
                val cleanup = vote.needsRelease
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
