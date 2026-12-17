package tf.arm165

// Run with the Kotlin CLI from armer-app:
// kotlinc app/src/main/java/tf/arm165/DisplayPolicy.kt app/src/main/java/tf/arm165/CameraFocus.kt checks/*.kt -include-runtime -d checks.jar
// java -cp checks.jar tf.arm165.DisplayPolicyCheckKt
// java -cp checks.jar tf.arm165.CameraExitCheckKt
// java -cp checks.jar tf.arm165.WakeCheckKt
fun main() {
    val ids = listOf(0, 2, 1, 3, 4, 7, 8)
    var checked = 0
    for (lock in ids) for (cam in ids) for (shade in ids) for (split in ids) {
        val p = DisplayPolicy(lock, cam, shade)
        check(p.enabled == (lock + cam + shade != 0))
        for (bits in 0..7) {
            val locked = bits and 1 != 0
            val open = bits and 2 != 0
            val camera = bits and 4 != 0
            check(p.choose(false, locked, open, camera, split) == 0)
            var expected = split
            if (camera && cam > 0) expected = cam
            if (open && shade > 0) expected = shade
            if (locked) expected = lock
            check(p.choose(true, locked, open, camera, split) == expected)
            checked += 2
        }
    }
    val ops = mutableListOf<Int>()
    var canRelease = true
    var canHold = true
    val vote = DisplayVote({ ops.add(0); canRelease }, { ops.add(it); canHold })
    for (id in listOf(0, 3, 7, 7, 3, 0, 0)) check(vote.change(id))
    check(ops == listOf(3, 0, 7, 0, 3, 0))
    ops.clear()
    canHold = false
    check(!vote.change(7))
    canHold = true
    check(vote.change(7))
    canRelease = false
    check(!vote.change(3))
    canRelease = true
    check(vote.change(3))
    check(ops == listOf(7, 7, 0, 0, 3))
    for (name in listOf("NotificationShade", "Quick Settings", "通知栏", "Volet des notifications")) check(shadeTitle(name))
    for (name in listOf("System UI", "Volume", "Keyboard", "Notifications settings", "")) check(!shadeTitle(name))
    println("Passed $checked surface combinations, vote sequence, retry and title checks")
}
