package tf.arm165

// Compile with DisplayPolicy.kt and CameraFocus.kt, then run tf.arm165.CameraExitCheckKt.
fun main() {
    val cam = "com.oplus.camera"
    val launcher = "com.android.launcher"
    val other = "com.example.reader"
    val history = ActivityHistory()
    val policy = DisplayPolicy(7, 3, 7)
    val writes = mutableListOf<Int>()
    var refuse = 0
    val vote = DisplayVote(
        { if (refuse > 0) { refuse--; false } else { writes.add(0); true } },
        { writes.add(it); true }
    )
    fun update(busy: Boolean, split: Int = 0, shade: Boolean = false, lock: Boolean = false, on: Boolean = true): Boolean =
        vote.change(policy.choose(on, lock, shade, CameraFocus.canHold(history.top, busy), split))
    fun resume(t: Long, p: String) = history.event(t, p, "A", true, 1)
    fun pause(t: Long, p: String) = history.event(t, p, "A", false, 2)

    // A 165 Hz Arm all must never overwrite the 120 Hz camera preference.
    check(CameraFocus.effectiveRate(cam, 7, 3) == 3)
    check(CameraFocus.effectiveRate(cam, 7, 0) == 7)
    check(CameraFocus.effectiveRate(cam, 0, 3) == 0)
    check(CameraFocus.effectiveRate(other, 7, 3) == 7)
    check(CameraFocus.resolve(cam, other) == cam)
    check(CameraFocus.resolve(launcher, cam) == launcher)
    check(CameraFocus.resolve(null, cam) == null)
    check(CameraFocus.resolve(other, "game") == "game")

    // Exit to home with no camera PAUSED/STOPPED. Then re-read the overlap.
    resume(10, cam)
    repeat(40) { check(update(true)) }
    resume(20, launcher)
    check(update(true))
    resume(10, cam)
    check(history.packages == setOf(launcher))
    check(update(true) && writes == listOf(3, 0))

    // Last lens closed before ANY usage event. Switching lenses can resume the vote.
    writes.clear()
    resume(30, cam)
    check(update(true) && update(false) && update(true))
    pause(31, cam)
    check(update(true) && !vote.needsRelease)
    check(writes == listOf(3, 0, 3, 0))

    // Equal timestamp, late replay of an old resume, unknown class on STOP.
    resume(40, cam)
    resume(40, other)
    resume(40, cam)
    check(history.top == other && cam !in history.packages)
    resume(50, cam)
    history.event(51, cam, null, false, 23)
    check(!CameraFocus.matches(history.top))

    // Camera over split, shade on top, return to split. No global 165 on exit.
    writes.clear()
    resume(60, cam)
    check(update(true, 4) && update(true, 4, shade = true) && update(true, 4))
    resume(61, other)
    check(update(true, 4) && update(false))
    check(writes == listOf(3, 0, 7, 0, 3, 0, 4, 0))

    // Screen off and resuming without a fresh camera event must never reapply 120.
    writes.clear()
    resume(70, cam)
    check(update(true) && update(true, lock = true) && update(true, on = false))
    history.clear(80)
    resume(70, cam)
    check(history.top == null && update(true))
    check(writes == listOf(3, 0, 7, 0))

    // Failure after the previous three-attempt cutoff must keep cleanup pending.
    writes.clear()
    resume(90, cam)
    check(update(true))
    refuse = 5
    repeat(5) { check(!update(false) && vote.needsRelease) }
    check(update(false) && !vote.needsRelease && writes == listOf(3, 0))
    println("Passed camera exit, focus, overlapping events, lens, split, shade, lock and failed-release checks")
}
