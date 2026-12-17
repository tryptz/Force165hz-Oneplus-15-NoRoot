package tf.arm165

/** Values are vendor ids. Zero leaves this surface to the normal display policy. */
internal data class DisplayPolicy(val lock: Int, val camera: Int, val shade: Int) {
    val enabled get() = lock != 0 || camera != 0 || shade != 0

    fun choose(
        awakePanel: Boolean, locking: Boolean, shadeOpen: Boolean, cameraVisible: Boolean, split: Int,
    ): Int = when {
        !awakePanel -> 0
        locking -> lock
        shadeOpen && shade != 0 -> shade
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
