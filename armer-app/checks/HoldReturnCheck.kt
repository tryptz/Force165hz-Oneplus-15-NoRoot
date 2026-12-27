package tf.arm165

// Reproduce both a normal return and one hidden within a single usage poll.
fun main() {
    val app = "tf.monochrome.android"
    val other = "com.example.browser"
    val held = setOf(app, "another.held")
    val history = ActivityHistory()
    val session = HoldSession()
    val ops = mutableListOf<Int>()
    val vote = DisplayVote({ ops.add(0) }, { ops.add(it) })
    fun focus() = DisplayFocus(history.top,history.confirmedTop,history.resumeSequence)
    fun update() {
        val visit = focus().hold(held)
        val changed = session.change(visit)
        check(vote.change(if (visit != null) 7 else 0, refresh = changed && visit != null))
    }
    fun enter(time: Long, pkg: String) = history.event(time,pkg,"Main",true,1)
    fun exit(time: Long, pkg: String) = history.event(time,pkg,"Main",false,2)

    enter(1, app)
    update()
    enter(1, app) // duplicate from overlap
    update()
    check(ops == listOf(7))
    exit(2,app)
    enter(3,other)
    update()
    check(session.visit == null && !session.repair(900,33,true))
    exit(4,other)
    enter(5,app)
    update()
    check(ops == listOf(7,0,7))
    val old = session.visit
    exit(6,app)
    enter(7,other)
    exit(8,other)
    enter(9,app)
    update()
    check(old != session.visit && session.visit?.pkg == app)
    check(ops == listOf(7,0,7,7))
    enter(9,app)
    repeat(50) { update() }
    check(ops.size == 4)
    // An unheld activity going away cannot turn on a stale held activity.
    enter(10,other)
    update()
    exit(11,other)
    update()
    check(history.top == app && session.visit == null && !vote.needsRelease)
    enter(12,app)
    update()
    check(session.visit?.pkg == app)
    check(focus().hold(emptySet()) == null)
    enter(13,"another.held")
    update()
    check(ops.takeLast(3) == listOf(0,7,7))
    history.clear(14)
    update()
    check(!vote.needsRelease && session.visit == null)

    for (floor in listOf(33,55)) {
        val live = HoldSession()
        repeat(10) { round ->
            val start = round * 20000L
            check(live.change(HoldVisit(app,round.toLong())))
            var repairs = 0
            repeat(110) { i ->
                val hz = if (i%2==0) floor else 165
                if (live.repair(start + i*150L,hz,false)) repairs++
            }
            check(repairs == 1)
            repeat(10) { check(!live.repair(start+16500+it*150L,165,false)) }
            check(live.repair(start+18200,0,true))
            check(!live.repair(start+18800,0,true))
            check(live.change(null))
            check(!live.repair(start+19500,floor,true))
        }
    }
    println("Hold return passed: normal, rapid, duplicate and stale events, held-to-held, sleep, 33/165 and 55/165 oscillation, bounded stall recovery")
}
