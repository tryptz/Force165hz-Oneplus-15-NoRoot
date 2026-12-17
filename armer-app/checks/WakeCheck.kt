package tf.arm165

fun main() {
    val gate = WakeGate()
    val writes = mutableListOf<Int>()
    val vote = DisplayVote({ writes.add(0); true }, { writes.add(it); true })
    var policy = DisplayPolicy(7, 3, 4)
    fun step(state: PanelState, active: Boolean, keyguard: Boolean, at: Long, expected: Int, present: Boolean = false) {
        val lock = gate.wantsLock(state, active, keyguard, at, present)
        val target = policy.choose(state == PanelState.ON || lock, lock, false, false, 0)
        check(target == expected) { "state=$state at=$at expected=$expected got=$target" }
        check(vote.change(target))
    }
    step(PanelState.ON, true, false, 1, 0)
    step(PanelState.ON, false, false, 5, 7)
    step(PanelState.OFF, false, false, 20, 7)
    step(PanelState.OFF, false, false, 50000, 7)
    step(PanelState.ON, false, false, 51000, 7)
    step(PanelState.ON, true, false, 51010, 7)
    step(PanelState.ON, true, true, 51018, 7)

    // Keyguard disappears first. The broadcast and display events cannot
    // release the token early or keep postponing its release.
    step(PanelState.ON, true, false, 51050, 7)
    step(PanelState.ON, true, false, 51100, 7, present = true)
    for (at in 51101L..51949L step 6) step(PanelState.ON, true, false, at, 7)
    check(writes == listOf(7))
    step(PanelState.ON, true, false, 51950, 0)
    check(writes == listOf(7, 0))

    // Wake from AOD. No keyguard and no unlock broadcast.
    writes.clear()
    step(PanelState.OFF, false, false, 52000, 7)
    step(PanelState.DOZE, false, true, 53000, 0)
    step(PanelState.DOZE, false, true, 60000, 0)
    step(PanelState.DOZE, true, false, 65000, 7)
    step(PanelState.ON, true, false, 65040, 7)
    step(PanelState.ON, true, false, 65899, 7)
    step(PanelState.ON, true, false, 65900, 0)
    check(writes == listOf(7, 0, 7, 0))

    // Fast biometric unlock and a 60 Hz report during the handoff. Reassert
    // the same token exactly once without withdrawing it first.
    writes.clear()
    step(PanelState.OFF, false, false, 66000, 7)
    step(PanelState.ON, true, false, 67000, 7)
    step(PanelState.ON, true, false, 67100, 7, present = true)
    check(!gate.shouldReassert(67100, 165, 165f))
    check(!gate.shouldReassert(67106, 165, 164f))
    check(!gate.shouldReassert(67110, 165, 0f))
    step(PanelState.ON, true, false, 67150, 7)
    check(gate.shouldReassert(67150, 165, 60f))
    check(vote.change(7, refresh = true))
    check(!gate.shouldReassert(67165, 165, 60f))
    check(gate.remaining(67165) == 835L)
    check(writes == listOf(7, 7))
    step(PanelState.ON, true, false, 67999, 7)
    step(PanelState.ON, true, false, 68000, 0)
    check(writes == listOf(7, 7, 0))

    // Custom lock rate. Broadcast before dismissal and no keyguard event.
    policy = DisplayPolicy(3, 7, 4)
    step(PanelState.ON, true, true, 70000, 3)
    step(PanelState.ON, true, true, 71000, 3, present = true)
    check(gate.shouldReassert(71000, 120, 60f))
    step(PanelState.ON, true, false, 71100, 3)
    check(!gate.shouldReassert(71100, 120, 60f))
    step(PanelState.ON, true, false, 71899, 3)
    step(PanelState.ON, true, false, 71900, 0)
    step(PanelState.ON, true, true, 72000, 3)
    step(PanelState.ON, true, false, 72100, 3)
    step(PanelState.ON, true, false, 73000, 0)
    check(!gate.shouldReassert(73000, 120, 60f))

    // Sleep during an unlock cancels its timer. No unlock request during AOD.
    step(PanelState.ON, true, false, 74000, 3, present = true)
    step(PanelState.DOZE, false, false, 74010, 0)
    check(gate.remaining(74010) == 0L)
    step(PanelState.DOZE, false, false, 74020, 0, present = true)
    step(PanelState.OTHER, false, false, 75000, 0)
    gate.reset()
    policy = DisplayPolicy(0, 3, 4)
    step(PanelState.OFF, false, true, 76000, 0)
    step(PanelState.ON, true, true, 77000, 0)
    step(PanelState.ON, true, false, 77050, 0, present = true)
    println("Passed wake, unlock deadline, callback order, biometric, reassertion, AOD, Auto and custom rate tests")
}
