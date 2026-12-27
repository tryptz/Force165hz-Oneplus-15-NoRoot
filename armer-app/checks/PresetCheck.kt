package tf.arm165

// Host-side checks for the persisted format and the membership transition rules.
fun main() {
    val a = Preset(name="Mix | Écran, 可视化 🎧", global=PresetMode.MOTION,
        apps=mapOf("a" to PresetMode.HOLD, "shared" to PresetMode.HZ60))
    check(Preset.decode(a.encode()) == a)
    check(Preset.decode("broken") == null)
    check(Preset.decode(Preset().encode())?.name == "")
    val initial = mapOf("other" to 7, "a" to 3)
    val first = planPreset(initial,setOf("other"),emptySet(), emptySet(),a)
    check(first.armed == mapOf("a" to 7, "shared" to 7, "other" to 7))
    check(first.holds == setOf("other") && first.moving == a.apps.keys)
    val b = Preset(name="Gaming", individual=true,
        apps=mapOf("shared" to PresetMode.HOLD, "b" to PresetMode.HZ144))
    val second = planPreset(first.armed,first.holds,first.moving,a.apps.keys,b)
    check(second.release == setOf("a"))
    check(second.armed == mapOf("shared" to 7,"b" to 4,"other" to 7))
    check(second.holds == setOf("shared","other") && second.moving.isEmpty())
    val off = planPreset(second.armed,second.holds,second.moving,b.apps.keys,null)
    check(off.release == b.apps.keys && off.armed == mapOf("other" to 7))
    check(off.holds == setOf("other") && off.moving.isEmpty())
    for (g in PresetMode.values()) for (m in PresetMode.values()) {
        val p = a.copy(global=g,apps=mapOf("a" to m))
        check(Preset.decode(p.encode())!!.rules()["a"] == g)
        check(Preset.decode(p.copy(individual=true).encode())!!.rules()["a"] == m)
    }
    println("Preset checks passed: serialization, all 64 global/individual pairs, overlaps, unrelated apps and disarm")
}
