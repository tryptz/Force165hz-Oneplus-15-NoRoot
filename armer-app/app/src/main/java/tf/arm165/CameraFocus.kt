package tf.arm165

internal object CameraFocus {
    private val packages = setOf("com.oplus.camera", "com.oneplus.camera", "com.android.camera", "com.android.camera2")
    fun matches(pkg: String?) = pkg in packages

    // A game service can keep returning its last game long after it disappeared.
    fun resolve(top: String?, game: String?): String? =
        if (matches(top) || matches(game)) top else game ?: top

    fun effectiveRate(pkg: String, armed: Int, camera: Int): Int =
        if (armed != 0 && camera != 0 && matches(pkg)) camera else armed

    fun canHold(top: String?, hardwareBusy: Boolean) = matches(top) && hardwareBusy
}

/** Usage queries overlap. Never revive a previous camera session by replaying
 * an older resume after an exit or a screen-off boundary. */
internal class ActivityHistory {
    private val active = linkedMapOf<String, String>()
    private var lastTime = Long.MIN_VALUE
    private val atLastTime = mutableSetOf<Pair<String, Int>>()
    private var topKey: String? = null
    val top: String? get() = topKey?.let(active::get)
    // An old resumed activity can remain in the split-view set. Never use
    // that fallback alone to start a display-wide hold after another app exits.
    private var latest: String? = null
    val confirmedTop: String? get() = latest?.let(active::get)
    // A round trip can fit entirely between polls. Count fresh resumes
    // after rejecting duplicates from overlapping usage-event windows.
    var resumeSequence = 0L
        private set
    val packages: Set<String> get() = active.values.toSet()

    fun event(time: Long, pkg: String, activity: String?, resumed: Boolean, kind: Int) {
        if (time < lastTime) return
        if (time > lastTime) {
            atLastTime.clear()
            lastTime = time
        }
        val key = "$pkg/$activity"
        if (!atLastTime.add(key to kind)) return
        if (resumed) {
            resumeSequence++
            // A camera activity may never receive a matching pause. It must
            // not count as a second window once another package takes focus.
            if (!CameraFocus.matches(pkg)) active.values.removeAll { CameraFocus.matches(it) }
            active.remove(key)
            active[key] = pkg
            topKey = key
            latest = key
        } else {
            if (activity == null) active.values.removeAll { it == pkg }
            else active.remove(key)
            if (topKey !in active) {
                topKey = active.entries.lastOrNull { !CameraFocus.matches(it.value) }?.key
            }
        }
    }

    fun clear(now: Long) {
        active.clear()
        topKey = null
        latest = null
        lastTime = now
        atLastTime.clear()
    }
}
