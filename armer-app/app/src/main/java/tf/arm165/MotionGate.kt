package tf.arm165

/**
 * One foreground app at a time. The panel estimate belongs to Armer and GPU
 * load covers the device. Neither proves that this app is producing frames.
 * Use only fresh, consecutive readings and bound both indirect signals.
 */
internal class MotionGate {
    var owner: String? = null
        private set
    var until = 0L
        private set
    var reason = "idle"
        private set
    private var previous = -1L
    private var fpsRun = 0
    private var gpuRun = 0
    private var lowRun = 0
    private var highRun = 0
    private var quietGpu = 0
    private var riseReady = false
    private var gpuReady = true
    private var gpuLimit = 0L

    fun clear() {
        owner = null
        previous = -1L
        until = 0L
        gpuLimit = 0L
        fpsRun = 0
        gpuRun = 0
        lowRun = 0
        highRun = 0
        quietGpu = 0
        riseReady = false
        gpuReady = true
        reason = "idle"
    }

    fun sample(pkg: String?, now: Long, hz: Int, gpu: Float, fps: Int): Boolean {
        if (pkg != owner || (previous >= 0 && (now < previous || now - previous > 1000))) clear()
        if (pkg == null) return false
        owner = pkg
        previous = now
        val wasActive = now < until
        fpsRun = if (fps in 20..480) fpsRun + 1 else 0
        gpuRun = if (gpu in 0.15f..1f && hz > 0) gpuRun + 1 else 0

        // Never infer sustained demand from a high panel rate we requested.
        // Require a fresh idle floor followed by a rise outside the hold.
        if (!wasActive) {
            lowRun = if (hz in 1..58) lowRun + 1 else 0
            if (lowRun >= 2) riseReady = true
            highRun = if (riseReady && hz >= 70) highRun + 1 else 0
            quietGpu = if (gpu in 0f..0.06f) quietGpu + 1 else 0
            if (quietGpu >= 2) gpuReady = true
        }
        when {
            fpsRun >= 2 -> {
                // This is the only package-specific signal.
                until = now + TAIL_MS
                reason = "app frames"
            }
            gpuRun >= 2 && ((gpuReady && !wasActive) || now < gpuLimit) -> {
                if (now >= gpuLimit) gpuLimit = now + GPU_MAX_MS
                until = maxOf(until, minOf(gpuLimit, now + TAIL_MS))
                reason = "gpu"
            }
            !wasActive && highRun >= 2 -> {
                until = now + TAIL_MS
                reason = "panel rise"
            }
        }
        if (now >= until) {
            reason = "idle"
            return false
        }
        riseReady = false
        lowRun = 0
        highRun = 0
        quietGpu = 0
        gpuReady = false
        return true
    }

    private companion object {
        const val TAIL_MS = 1500L
        const val GPU_MAX_MS = 5000L
    }
}
