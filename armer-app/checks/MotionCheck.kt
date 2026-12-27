package tf.arm165

// Synthetic 200 ms samples. These test display policy, not physical panel Hz.
fun main() {
    val gate = MotionGate()
    val app = "tf.monochrome.android"
    var t = 0L
    fun tick(hz: Int, gpu: Float = 0f, fps: Int = 0, pkg: String? = app): Boolean {
        val result = gate.sample(pkg, t, hz, gpu, fps)
        t += 200L
        return result
    }
    for (floor in listOf(33, 55)) {
        gate.clear()
        repeat(100) { check(!tick(floor + it % 3 - 1)) }
        check(!tick(165))
        check(!tick(floor))
        check(!tick(120))
        check(tick(166) && gate.reason == "panel rise")
        val expiry = gate.until
        // The display request itself causes a stream of high readings.
        repeat(100) {
            val active = tick(165)
            check(active == (t - 200 < expiry))
            check(gate.until == expiry)
        }
        check(!tick(floor) && !tick(floor) && !tick(165) && tick(165))
        check(!tick(165, pkg = null))
        check(!tick(165, pkg = "other"))
    }
    gate.clear()
    repeat(100) { check(!tick(165)) } // high from launch, no observed transition
    repeat(100) { check(!tick(33, -1f, 0)) }
    check(!tick(33, .7f))
    check(!tick(33))
    check(!tick(33, .18f))
    check(tick(33, .22f) && gate.reason == "gpu")
    val start = t - 200
    repeat(200) {
        val active = tick(165, .5f)
        check(active == (t - 200 < start + 5000L))
    }
    // Fresh quiet readings are required before a new GPU-only hold.
    check(!tick(55) && !tick(55))
    check(!tick(55, .4f) && tick(55, .4f))
    check(!tick(165, .8f, 60, "other"))
    gate.clear()
    check(!tick(33, fps = 33))
    repeat(180) { check(tick(33, fps = 33) && gate.reason == "app frames") }
    val lastFrame = t - 200
    repeat(40) {
        val active = tick(165)
        check(active == (t - 200 < lastFrame + 1500))
    }
    check(!tick(33, fps = 60) && tick(33, fps = 60))
    t += 2000
    check(!tick(165, fps = 60))
    check(tick(165, fps = 60))
    gate.clear()
    check(!tick(120, Float.NaN, 999))
    val bulk = Hold165.sweep(listOf("normal", app, "fixed"), 3, setOf(app) + setOf("fixed"))
    check(bulk == mapOf("normal" to 3, app to 7, "fixed" to 7))
    check(Hold165.retained(bulk - app, setOf(app)).isEmpty())
    val p = DisplayPolicy(3, 3, 4)
    val ops = mutableListOf<Int>()
    val vote = DisplayVote({ ops += 0; true }, { ops += it; true })
    for (hz in listOf(33, 33, 166, 165) + List(15) { 165 }) {
        val active = tick(hz)
        check(vote.change(p.choose(true, false, false, false, 0, active)))
    }
    check(ops == listOf(7, 0))
    println("Motion passed: two idle floors, panel feedback, missing data, GPU cap, app FPS, expiry, app switch, Arm all")
}
