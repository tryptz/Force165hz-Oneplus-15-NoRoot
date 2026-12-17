package tf.arm165

import android.content.Context

/** The vendor ignores per-app rates in split view. Share the same display token
 * with the keyguard, shade and camera, restoring this rate when they close. */
object MultiWindowRate {
    fun target(context: Context, armed: Map<String, Int>): Int {
        if (armed.isEmpty()) return RateLock.RATE_NONE
        // A lingering camera cannot turn a single app into a fake split view.
        val visible = Foreground.resumedPackages(context).filterNot(CameraFocus::matches)
        if (visible.size < 2) return RateLock.RATE_NONE
        return visible.mapNotNull { armed[it] }.maxByOrNull(RateLock::hz)
            ?.let(RateLock::onPanel) ?: RateLock.RATE_NONE
    }
}
