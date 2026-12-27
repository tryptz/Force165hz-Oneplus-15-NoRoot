package tf.arm165

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences

internal const val MAIN_SORT = "main_sort"
internal const val PICK_SORT = "picker_sort"
internal const val EDIT_SORT = "editor_sort"

internal fun AppOrder.caption() = when (this) {
    AppOrder.AZ -> R.string.p_az
    AppOrder.ZA -> R.string.p_za
    AppOrder.SELECTED -> R.string.p_first
    AppOrder.ARMED -> R.string.p_armed_first
    AppOrder.USER -> R.string.p_user_first
    AppOrder.GAMES -> R.string.p_games_first
    AppOrder.PACKAGE -> R.string.p_package
    AppOrder.HZ -> R.string.p_high_first
}

internal fun readOrder(prefs: SharedPreferences, key: String, options: List<AppOrder>): AppOrder {
    val saved = prefs.getString(key, null)
    return options.firstOrNull { it.name == saved } ?: options.first()
}

internal fun Activity.chooseOrder(
    prefs: SharedPreferences, key: String, options: List<AppOrder>,
    current: AppOrder, change: (AppOrder) -> Unit,
) {
    AlertDialog.Builder(this).setTitle(R.string.p_sort)
        .setSingleChoiceItems(options.map { getString(it.caption()) }.toTypedArray(),
            options.indexOf(current)) { dialog, index ->
            dialog.dismiss()
            val order = options[index]
            prefs.edit().putString(key, order.name).apply()
            change(order)
        }.setNegativeButton(android.R.string.cancel,null).show()
}
