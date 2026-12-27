package tf.arm165

fun main() {
    val apps = listOf(
        AppEntry("com.cam", "Camera", true, false),
        AppEntry("tf.monochrome.android", "Tryptify", false, false),
        AppEntry("com.g2", "Beat", false, true),
        AppEntry("com.sys", "Alarm", true, false),
        AppEntry("com.g1", "beat", true, true),
    )
    val chosen = linkedSetOf("tf.monochrome.android")
    val rates = mapOf("com.cam" to 120, "tf.monochrome.android" to 165, "com.g1" to 60)
    fun visible(f: Filter = Filter.ALL, sort: AppOrder = AppOrder.AZ, q: String = "") =
        appResults(apps,q,f,sort,chosen) { rates[it] ?: 0 }
    val az = listOf("com.sys","com.g1","com.g2","com.cam","tf.monochrome.android")
    check(visible().map { it.pkg } == az)
    check(visible(sort=AppOrder.ZA).map { it.pkg } == az.reversed())
    check(visible(sort=AppOrder.HZ).take(3).map { rates[it.pkg] } == listOf(165,120,60))
    check(visible(sort=AppOrder.PACKAGE).map { it.pkg } == az.sorted())
    check(visible(sort=AppOrder.GAMES).take(2).all { it.game })
    check(visible(sort=AppOrder.USER).take(2).none { it.system })
    check(visible(sort=AppOrder.ARMED).first().pkg == chosen.first())
    check(visible(Filter.ARMED).size == 1)
    check(visible(Filter.UNARMED).map { it.pkg } == az - chosen)
    check(visible(Filter.UNARMED,q="beat").map { it.pkg } == listOf("com.g1","com.g2"))
    check(appResults(apps,"",Filter.UNARMED,AppOrder.AZ,apps.map { it.pkg }.toSet()).isEmpty())
    check(visible(Filter.USER,q=" MONOChrOME ").single().label == "Tryptify")
    check(visible(Filter.SYSTEM,q="BEAT").single().pkg == "com.g1")
    check(visible(Filter.USER,q="camera").isEmpty())
    val original = Preset(name="Mix", individual=true, global=PresetMode.HZ120,
        apps=mapOf("tf.monochrome.android" to PresetMode.MOTION))
    val games = visible(Filter.GAMES)
    repeat(2) { selectResults(chosen,games,true) }
    check(chosen == setOf("tf.monochrome.android","com.g1","com.g2"))
    check(visible(sort=AppOrder.SELECTED).take(3).all { it.pkg in chosen })
    selectResults(chosen,visible(Filter.SYSTEM,q="Beat"),false)
    check(chosen == setOf("tf.monochrome.android","com.g2"))
    selectResults(chosen,visible(q="xxx"),true)
    check(original.withSelection(chosen).apps == original.apps + ("com.g2" to PresetMode.HZ120))
    check(original.apps.size == 1)
    val many = apps + (1..1000).map { AppEntry("pkg.$it","App $it", it%2==0,it%7==0) }
    selectResults(chosen,many,true)
    val large = original.withSelection(chosen)
    check(large.apps.size == 1005 && Preset.decode(large.encode()) == large)
    for (order in AppOrder.values()) for (filter in Filter.values()) {
        val result = appResults(many,"",filter,order,chosen)
        check(result.map { it.pkg }.toSet() == appResults(many,"",filter,AppOrder.AZ,chosen).map { it.pkg }.toSet())
    }
    selectResults(chosen,many,false)
    check(chosen.isEmpty())
    println("Passed Add all, filtered deselect, hidden selections, 8 orders, 6 filters, 1005 apps and preserved overrides")
}
