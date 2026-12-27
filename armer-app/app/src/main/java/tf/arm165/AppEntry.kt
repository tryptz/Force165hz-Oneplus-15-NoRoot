package tf.arm165

/** One installed package, resolved once so the list can filter without touching PackageManager. */
class AppEntry(val pkg: String, val label: String, val system: Boolean, val game: Boolean) {
    /** Lower-cased label + package, so search is a single substring test per row. */
    val key: String = "$label $pkg".lowercase()
}
