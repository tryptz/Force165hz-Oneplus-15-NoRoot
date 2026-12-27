package tf.arm165

fun main() {
    val game = "com.example.game"
    val camera = "com.oplus.camera"
    val home = "com.android.launcher"
    val fixed = setOf(game, camera)
    val targets = listOf(game, camera, home) + (1..470).map { "com.app$it" }
    for (id in listOf(2, 1, 3, 4, 7, 8)) {
        val rates = Hold165.sweep(targets, id, fixed)
        check(rates.size == targets.size)
        check(rates.all { (p, r) -> r == if (p in fixed) 7 else id })
        check(Hold165.retained(rates, fixed) == fixed)
        check(Hold165.retained(rates - game, fixed) == setOf(camera))
        check(Hold165.retained(rates + (game to 3), fixed) == setOf(camera))
        check(Hold165.retained(emptyMap(), fixed).isEmpty())
        check(Hold165.retained(rates, emptySet()).isEmpty())
    }
    val events = ActivityHistory()
    val policy = DisplayPolicy(3, 3, 4)
    val ops = mutableListOf<Int>()
    val vote = DisplayVote({ ops += 0; true }, { ops += it; true })
    fun active() = Hold165.foreground(events.confirmedTop, fixed) != null
    fun update() = check(vote.change(policy.choose(true, false, false, false, 0, active())))
    events.event(1, game, "Game", true, 1)
    update()
    update()
    check(active())
    events.event(2, home, "Home", true, 1)
    update()
    events.event(3, home, "Home", false, 2)
    // Game never paused. Falling back to it would leak a hold across app exits.
    check(events.top == game && !active())
    update()
    events.event(4, camera, "Cam", true, 1)
    check(active())
    check(policy.choose(true, false, false, true, 3, active()) == 7)
    check(policy.choose(true, false, false, true, 3, false) == 3)
    check(policy.choose(true, false, true, true, 3, active()) == 4)
    check(policy.choose(true, true, false, false, 7, active()) == 3)
    check(policy.choose(false, false, false, false, 7, active()) == 0)
    check(DisplayPolicy(0,0,0).choose(true, false, false, false, 0, active()) == 7)
    update()
    events.clear(5)
    events.event(4, camera, "Cam", true, 1)
    update()
    check(ops == listOf(7, 0, 7, 0))
    check(Hold165.foreground(null, fixed) == null)
    // Neither a normal 165 Hz vote nor a lock screen at the same rate
    // keeps the animated layer running.
    for (flags in 0..15) {
        val active = flags and 1 != 0
        val awake = flags and 2 != 0
        val locked = flags and 4 != 0
        val shade = flags and 8 != 0
        check(Hold165.draw(active, awake, locked, shade) == (flags == 3))
    }
    for (frame in 0..1650) {
        check(Hold165.dotAlpha(frame) in 1..255)
        check(Hold165.dotAlpha(frame) != Hold165.dotAlpha(frame + 1))
    }
    val r = HoldRecovery()
    check(!r.retry(0, 0) && !r.retry(100, 55) && !r.retry(450, 120))
    check(r.retry(550, 120) && !r.retry(5000, 120))
    check(!r.retry(5100, 165) && !r.retry(5200, 120) && !r.retry(5650, 120))
    check(!r.retry(5700, 166) && !r.retry(5800, 55) && !r.retry(6300, 55))
    check(!r.retry(6500, 165) && !r.retry(7500, 165))
    check(!r.retry(7600, 55) && r.retry(8100, 55))
    r.reset()
    check(!r.retry(7000, 60) && r.retry(7500, 60))
    println("Passed 165 Hz holds, bulk rates, clear, stale focus, camera, shade, lock, indicator, frame changes and bounded recovery")
}
