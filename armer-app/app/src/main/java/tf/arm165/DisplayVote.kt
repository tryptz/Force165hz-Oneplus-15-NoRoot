package tf.arm165

import android.os.Binder

/**
 * The one display-wide vote this app has (issue #45).
 *
 * [RateLock.holdDisplayRate] does not add a vote of its own. The vendor keeps
 * one per priority (`OplusRefreshRateCore.mVotes`, keyed by the priority and
 * nothing else), and the token sent with the call is only what gets linked to
 * the caller's death. Whoever writes last has the slot, and a release empties
 * it whoever filled it.
 *
 * [LockRate] and [MultiWindowRate] used to send one each, with a token each,
 * as if the two could be taken back separately. They could not. The screen
 * going off released the split's vote after the lock screen's was already in
 * the slot, and took it out; [LockRate] still counted it as held and never
 * sent it again. That was the lock screen at 60 Hz some of the time: whenever
 * two apps were counted on screen as the phone was locked, and leaving an app
 * for the launcher counts as two for a moment. The other way round, the
 * camera closing took a split's vote with it.
 *
 * So both give their reason here and one vote goes out. The lock screen's or
 * the camera's comes first: nothing is split behind a keyguard, and the
 * camera's 120 is the whole point of holding it. The split's otherwise. The
 * vendor hears about it only when the answer changes.
 *
 * The slot is not this app's alone either. The vendor's MEMC path and the
 * Battery app's thermal control write the same priority, so [again] sends the
 * current vote once more; [LockRate] asks for that when the screen comes on
 * locked.
 *
 * Every call takes the [RateLock] monitor, which most callers already hold.
 */
object DisplayVote {
    private const val NONE = RateLock.RATE_NONE

    /** The vote's identity: the vendor drops the vote when this process dies. */
    private val token = Binder()

    /** What each one asks for: a rateId, or [NONE]. Guarded by [RateLock]. */
    private var lock = NONE
    private var split = NONE

    /** What the vendor was last given, and whether it took it. */
    private var sent = NONE
    private var taken = true

    /** True while the lock screen or the camera has the vote, and a split waits. */
    val lockFirst: Boolean
        get() = synchronized(RateLock) { lock != NONE }

    /**
     * The lock screen's and the camera's reason: a rateId, or
     * [RateLock.RATE_NONE] to let it go. False when the vendor did not take
     * the vote.
     */
    fun lock(rateId: Int): Boolean = synchronized(RateLock) {
        lock = rateId
        land()
    }

    /** The split's reason, the same way. It waits while [lock] has one. */
    fun split(rateId: Int): Boolean = synchronized(RateLock) {
        split = rateId
        land()
    }

    /**
     * Sends the vote that should be there once more, in case something else
     * wrote the slot since. Nothing to do, and true, when none is held.
     */
    fun again(): Boolean = synchronized(RateLock) {
        if (sent != NONE) taken = RateLock.holdDisplayRate(sent, token)
        taken
    }

    private fun land(): Boolean {
        val want = if (lock != NONE) lock else split
        if (want != sent) {
            sent = want
            taken = if (want == NONE) {
                RateLock.releaseDisplayRate(token)
                true
            } else {
                RateLock.holdDisplayRate(want, token)
            }
        }
        return taken
    }
}
