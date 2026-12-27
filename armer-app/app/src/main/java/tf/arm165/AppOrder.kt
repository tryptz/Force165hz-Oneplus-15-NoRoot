package tf.arm165

internal enum class Filter { ALL, ARMED, UNARMED, GAMES, USER, SYSTEM }
internal enum class AppOrder { AZ, ZA, SELECTED, ARMED, USER, GAMES, PACKAGE, HZ }
internal val homeOrders = listOf(AppOrder.AZ, AppOrder.ZA, AppOrder.ARMED, AppOrder.HZ,
    AppOrder.USER, AppOrder.GAMES, AppOrder.PACKAGE)
internal val pickerOrders = listOf(AppOrder.SELECTED, AppOrder.AZ, AppOrder.ZA,
    AppOrder.USER, AppOrder.GAMES, AppOrder.PACKAGE)
internal val editorOrders = homeOrders - AppOrder.ARMED

/** Sort a copy of the visible rows. The caller supplies real Hz, never vendor mode IDs. */
internal fun appResults(
    apps: Collection<AppEntry>, search: String, filter: Filter, order: AppOrder,
    selected: Set<String>, hz: (String) -> Int = { 0 },
): List<AppEntry> {
    val q = search.trim().lowercase()
    val visible = apps.filter { app ->
        q in app.key && when (filter) {
            Filter.ALL -> true
            Filter.ARMED -> app.pkg in selected
            Filter.UNARMED -> app.pkg !in selected
            Filter.GAMES -> app.game
            Filter.USER -> !app.system
            Filter.SYSTEM -> app.system
        }
    }
    val name = compareBy<AppEntry, String>(String.CASE_INSENSITIVE_ORDER) { it.label }.thenBy { it.pkg }
    val comparator = when (order) {
        AppOrder.AZ -> name
        AppOrder.ZA -> name.reversed()
        AppOrder.SELECTED, AppOrder.ARMED -> compareByDescending<AppEntry> { it.pkg in selected }.then(name)
        AppOrder.USER -> compareBy<AppEntry> { it.system }.then(name)
        AppOrder.GAMES -> compareByDescending<AppEntry> { it.game }.then(name)
        AppOrder.PACKAGE -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.pkg }
        AppOrder.HZ -> compareByDescending<AppEntry> { hz(it.pkg) }.then(name)
    }
    return visible.sortedWith(comparator)
}

internal fun selectResults(chosen: MutableSet<String>, shown: List<AppEntry>, add: Boolean) {
    for (app in shown) if (add) chosen.add(app.pkg) else chosen.remove(app.pkg)
}

internal fun Preset.withSelection(chosen: Set<String>) =
    copy(apps = chosen.associateWith { apps[it] ?: global })
