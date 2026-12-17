package tf.arm165

fun main() {
    val s = CounterStyle()
    check(s.label(0) == "— Hz")
    check(s.label(-1) == "— Hz")
    check(s.label(481) == "— Hz")
    for (hz in 1..480) check(s.label(hz) == "$hz Hz")
    check((0..3).map { s.copy(speed=it).delay } == listOf(100L,200L,500L,1000L))
    check(s.copy(font=4, size=50, opacity=67, rgb=0xaaeeff).label(165) == "165 Hz")
    println("Passed Hz labels, unavailable readings, style and update intervals")
}
