package tf.arm165

import android.content.Context
import android.content.SharedPreferences

internal object PresetStore {
    private const val LIST = "presets_v1"
    private const val ACTIVE = "active_preset"
    const val MEMBERS = "preset_members"

    fun all(prefs: SharedPreferences): List<Preset> =
        prefs.getStringSet(LIST, emptySet()).orEmpty().mapNotNull(Preset::decode)
            .sortedBy { it.name.lowercase() }

    fun id(prefs: SharedPreferences) = prefs.getString(ACTIVE, null)
    fun active(prefs: SharedPreferences): Preset? =
        id(prefs)?.let { active -> all(prefs).firstOrNull { it.id == active } }

    fun members(prefs: SharedPreferences) = prefs.getStringSet(MEMBERS, emptySet()).orEmpty()

    fun clearActive(edit: SharedPreferences.Editor) {
        edit.remove(ACTIVE).remove(MEMBERS)
    }

    enum class Action { SAVE, USE, OFF, DELETE }
    enum class Result { OK, CHANGED, FAILED, RECOVERY }

    // Called on a worker, under the same lock as the watchdog and the widget.
    fun change(
        context: Context, action: Action, preset: Preset?, expected: String?,
    ): Result = synchronized(RateLock) {
        val prefs = ArmedStore.open(context)
        if (id(prefs) != expected) return Result.CHANGED
        val saved = all(prefs).associateByTo(linkedMapOf()) { it.id }
        val next = when (action) {
            Action.SAVE -> {
                val item = preset ?: return Result.FAILED
                if (item.name.isBlank() || item.apps.isEmpty() || item.apps.keys.any { it in Sweeps.skip(context.packageName) })
                    return Result.FAILED
                saved[item.id] = item
                if (item.id == expected) item else null
            }
            Action.DELETE -> {
                val item = preset ?: return Result.FAILED
                if (saved.remove(item.id) == null) return Result.CHANGED
                null
            }
            Action.USE -> saved[preset?.id] ?: return Result.CHANGED
            Action.OFF -> null
        }
        fun writeList(editor: SharedPreferences.Editor) {
            if (action == Action.SAVE || action == Action.DELETE)
                editor.putStringSet(LIST, saved.values.mapTo(hashSetOf()) { it.encode() })
        }
        if ((action == Action.SAVE || action == Action.DELETE) && preset?.id != expected) {
            prefs.edit().also(::writeList).apply()
            return Result.OK
        }
        val before = ArmedStore.read(prefs)
        val oldFixed = ArmedStore.fixed(prefs)
        val oldMembers = members(prefs)
        val plan = planPreset(before, oldFixed, ArmedStore.motion(prefs), oldMembers, next)
        RateLock.bind(context)
        val touched = mutableListOf<String>()
        fun undo(): Result {
            var restored = true
            for (pkg in touched.asReversed()) {
                val old = before[pkg]
                val ok = if (old == null) RateLock.release(pkg, RateLock.RATE_165)
                    else RateLock.arm(pkg, old, fixed = pkg in oldFixed, preset = pkg in oldMembers)
                if (!ok) restored = false
            }
            return if (restored) Result.FAILED else Result.RECOVERY
        }
        // Keep the outgoing configuration intact until all new votes are accepted.
        val focus = Oiface.currentGamePackage()
        for ((pkg, mode) in plan.apply.entries.sortedBy { it.key == focus }) {
            if (!RateLock.arm(pkg, mode.rate, fixed = mode == PresetMode.HOLD, preset = true)) return undo()
            touched += pkg
        }
        for (pkg in plan.release) {
            if (!RateLock.release(pkg, before.getValue(pkg))) return undo()
            touched += pkg
        }
        ArmedStore.write(prefs, plan.armed, plan.holds, plan.moving) { edit ->
            writeList(edit)
            if (next == null) clearActive(edit)
            else edit.putString(ACTIVE, next.id).putStringSet(MEMBERS, next.apps.keys.toSet())
        }
        Result.OK
    }
}
