package tf.arm165

internal data class CounterStyle(
    val size: Int = 18, val opacity: Int = 100, val background: Int = 60,
    val rgb: Int = 0x51ffac, val font: Int = 0, val corner: Int = 0,
    val speed: Int = 1
) {
    val delay get() = listOf(100L, 200L, 500L, 1000L)[speed]
    fun label(hz: Int): String = if (hz in 1..480) "$hz Hz" else "— Hz"
}
