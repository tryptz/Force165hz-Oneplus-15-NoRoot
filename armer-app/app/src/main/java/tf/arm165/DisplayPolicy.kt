package tf.arm165

/** Values are vendor ids. Zero leaves this surface to the normal display policy. */
internal data class DisplayPolicy(val lock: Int, val camera: Int, val shade: Int) {
    val enabled get() = lock != 0 || camera != 0 || shade != 0

    fun choose(
        awakePanel: Boolean, locking: Boolean, shadeOpen: Boolean, cameraVisible: Boolean, split: Int,
        fixedApp: Boolean = false,
    ): Int = when {
        !awakePanel -> 0
        locking -> lock
        shadeOpen && shade != 0 -> shade
        fixedApp -> Hold165.RATE
        cameraVisible && camera != 0 -> camera
        else -> split
    }
}

/** One token for all display-wide requests. Only touched by the serial Binder worker. */
internal class DisplayVote(private val release: () -> Boolean, private val hold: (Int) -> Boolean) {
    private var held = 0
    val needsRelease get() = held != 0

    fun change(target: Int, refresh: Boolean = false): Boolean {
        // The server may reset the mode during unlock. Reassert the same
        // token without a release in between, retaining it for later cleanup.
        if (target == held) return !refresh || held == 0 || hold(held)
        if (held != 0) {
            if (!release()) return false
            held = 0
        }
        if (target == 0) return true
        if (!hold(target)) return false
        held = target
        return true
    }
}

/** Never infer the shade from a generic System UI window (keyboard, volume, etc.). */
internal fun shadeTitle(title: String): Boolean {
    val name = title.lowercase().filter(Char::isLetter)
    return name in setOf(
        "notificationshade", "notificationpanel", "notificationcenter", "notificationcentre",
        "quicksettings", "quicksettingspanel", "controlcenter", "controlcentre",
        "voletdesnotifications", "panneaudesnotifications", "centredenotifications",
        "paramètresrapides", "réglagesrapides", "centredecontrôle",
        "通知栏", "通知面板", "通知中心", "快捷设置", "控制中心", "通知欄", "快捷設定"
    )
}

/** OFF has no visible panel but can already carry the next lock request.
 * A non-interactive doze surface belongs to Always-On Display. */
internal enum class PanelState { OFF, DOZE, ON, OTHER }

internal class WakeGate {
    private var asleep = false
    private var sawKeyguard = false
    private var wakeUntil = 0L
    private var unlockUntil = 0L
    private var reasserted = false

    // The rate can fall after the dismissal callback. Consume at most one
    // correction per unlock, even if the vendor keeps reporting a low rate.
    fun shouldReassert(now: Long, targetHz: Int, reportedHz: Float): Boolean {
        if (!unlocking(now) || reasserted || !(reportedHz > 0f && reportedHz + 2f < targetHz)) return false
        reasserted = true
        return true
    }

    fun remaining(now: Long) = (maxOf(wakeUntil, unlockUntil) - now).coerceAtLeast(0L)
    fun unlocking(now: Long) = now < unlockUntil

    fun reset() {
        asleep = false
        sawKeyguard = false
        wakeUntil = 0L
        unlockUntil = 0L
    }

    fun wantsLock(
        state: PanelState, active: Boolean, keyguard: Boolean, now: Long, userPresent: Boolean = false,
    ): Boolean {
        if (state == PanelState.OTHER) {
            reset()
            return false
        }
        if (!active) {
            reset()
            asleep = true
            return state != PanelState.DOZE
        }
        if (asleep) {
            // A fast biometric unlock can skip the visible keyguard entirely.
            wakeUntil = now + ANIMATION_MS
            asleep = false
        }
        if (keyguard) wakeUntil = 0L

        // Either event can arrive first. Keep one deadline through duplicate
        // display callbacks and a late USER_PRESENT. Don't extend it per frame.
        val dismissed = sawKeyguard && !keyguard
        if ((userPresent || dismissed) && !unlocking(now)) {
            reasserted = false
            unlockUntil = now + ANIMATION_MS
            wakeUntil = 0L
        }
        sawKeyguard = keyguard && !unlocking(now)
        return state == PanelState.OFF || keyguard || remaining(now) > 0L
    }

    private companion object {
        const val ANIMATION_MS = 900L
    }
}

/** A separate opt-in. An ordinary 165 Hz selection stays adaptive. */
internal object Hold165 {
    const val RATE = 7

    fun sweep(packages: Collection<String>, rate: Int, fixed: Set<String>) =
        packages.associateWith { if (it in fixed) RATE else rate }

    fun retained(armed: Map<String, Int>, fixed: Set<String>) =
        fixed.filterTo(hashSetOf()) { armed[it] == RATE }

    fun foreground(top: String?, fixed: Set<String>): String? = top?.takeIf { it in fixed }

    fun draw(active: Boolean, awake: Boolean, locked: Boolean, shade: Boolean) =
        active && awake && !locked && !shade

    fun dotAlpha(frame: Int): Int = 240 - kotlin.math.abs((frame and 255) - 128)
}

/** Never infer a hold from an old split-window activity alone. */
internal data class DisplayFocus(val top: String?, val confirmed: String?, val sequence: Long) {
    fun hold(fixed: Set<String>): HoldVisit? =
        Hold165.foreground(confirmed, fixed)?.let { HoldVisit(it, sequence) }
}

internal data class HoldVisit(val pkg: String, val sequence: Long)

/** Track the app resume independently of the requested rate. */
internal class HoldSession {
    var visit: HoldVisit? = null
        private set
    private val recovery = HoldRecovery()

    fun change(next: HoldVisit?): Boolean {
        if (next == visit) return false
        visit = next
        recovery.reset()
        return true
    }

    fun repair(now: Long, hz: Int, stalled: Boolean): Boolean =
        visit != null && recovery.retry(now, hz, stalled)
}

/** A sustained drop, a stalled indicator or repeated dips to the LTPO floor
 * can warrant a repair. A single high reading cannot re-enable retries. */
internal class HoldRecovery {
    private var belowSince: Long? = null
    private var floorSince: Long? = null
    private var floorSamples = 0
    private var healthySince: Long? = null
    private var corrected = false
    private var lastRetry: Long? = null

    fun reset() {
        belowSince = null
        floorSince = null
        floorSamples = 0
        healthySince = null
        corrected = false
        lastRetry = null
    }

    fun retry(now: Long, measuredHz: Int, stalled: Boolean = false): Boolean {
        if (measuredHz >= 160 && !stalled) {
            val since = healthySince ?: now.also { healthySince = it }
            if (now - since >= 900L) corrected = false
        } else healthySince = null
        if (measuredHz in 1..159) {
            if (belowSince == null) belowSince = now
        } else belowSince = null
        if (floorSince?.let { now - it > 1200L } == true) {
            floorSince = null
            floorSamples = 0
        }
        if (measuredHz in 1..60) {
            if (floorSince == null) floorSince = now
            floorSamples++
        }
        val oscillating = floorSamples >= 3 && measuredHz in 1..60 &&
            floorSince?.let { now - it >= 450L } == true
        val low = belowSince?.let { now - it >= 450L } == true
        if (!stalled && !low && !oscillating) return false
        if (corrected || lastRetry?.let { now - it < 3000L } == true) return false
        corrected = true
        lastRetry = now
        return true
    }
}
