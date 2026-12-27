package tf.arm165

import java.util.Base64
import java.util.UUID

/** Vendor rate IDs. The enum names, never their ordinals, are saved. */
internal enum class PresetMode(val rate: Int) {
    HZ60(2), HZ90(1), HZ120(3), HZ144(4), HZ165(7), HZ185(8), MOTION(7), HOLD(7)
}

internal data class Preset(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val individual: Boolean = false,
    val global: PresetMode = PresetMode.HZ165,
    val apps: Map<String, PresetMode> = emptyMap(),
) {
    fun rules(): Map<String, PresetMode> = if (individual) apps else apps.mapValues { global }

    fun encode(): String {
        val label = Base64.getUrlEncoder().withoutPadding().encodeToString(name.toByteArray())
        val entries = apps.entries.joinToString(",") { it.key + "=" + it.value.name }
        return listOf(id, label, individual.toString(), global.name, entries).joinToString("|")
    }

    companion object {
        fun decode(encoded: String): Preset? = runCatching {
            val fields = encoded.split('|')
            require(fields.size == 5)
            val (id, label, each, mode, entries) = fields
            UUID.fromString(id)
            val apps = linkedMapOf<String, PresetMode>()
            if (entries.isNotEmpty()) entries.split(',').forEach {
                val pkg = it.substringBefore('=')
                require(pkg.isNotBlank() && pkg != "android" && pkg != "com.android.systemui")
                apps[pkg] = PresetMode.valueOf(it.substringAfter('='))
            }
            Preset(id, String(Base64.getUrlDecoder().decode(label), Charsets.UTF_8),
                each.toBooleanStrict(), PresetMode.valueOf(mode), apps)
        }.getOrNull()
    }
}

internal data class PresetPlan(
    val armed: Map<String, Int>,
    val holds: Set<String>,
    val moving: Set<String>,
    val release: Set<String>,
    val apply: Map<String, PresetMode>,
)

/** An active group owns its members. Removing a member disarms it.
 * Independent apps retain their original votes, including their special modes. */
internal fun planPreset(
    armed: Map<String, Int>, holds: Set<String>, moving: Set<String>,
    previous: Set<String>, next: Preset?,
): PresetPlan {
    val rules = next?.rules().orEmpty()
    val touched = previous + rules.keys
    return PresetPlan(
        (armed - previous) + rules.mapValues { it.value.rate },
        (holds - touched) + rules.filterValues { it == PresetMode.HOLD }.keys,
        (moving - touched) + rules.filterValues { it == PresetMode.MOTION }.keys,
        (previous - rules.keys).intersect(armed.keys),
        rules,
    )
}
