package tf.arm165

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.Toast

/**
 * The vendor request selects a mode whose LTPO floor may still be 33/55 Hz.
 * Produce a small changing layer on each vsync while the selected app is visible.
 * No input handling and no dependency on the optional counter or its sample rate.
 */
internal class HoldOverlay(private val context: Context) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private var dot: FrameDot? = null
    private var failed = false

    // Check draw progress from the existing focus poll, without a new timer.
    private var lastFrame = 0
    private var lastProgress = 0L

    fun stalled(now: Long): Boolean {
        val view = dot ?: return false
        if (lastFrame != view.frame) {
            lastFrame = view.frame
            lastProgress = now
            return false
        }
        if (now - lastProgress < 450L) return false
        lastProgress = now
        view.postInvalidateOnAnimation()
        return true
    }

    fun show() {
        if (dot != null || failed || windows == null || !Settings.canDrawOverlays(context)) return
        val size = (3 * context.resources.displayMetrics.density).toInt().coerceAtLeast(3)
        val params = LayoutParams(
            size, size, LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_NOT_FOCUSABLE or
                LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
            alpha = 0.45f
            preferredRefreshRate = 165f
            title = "165 Armer · Hold 165 Hz"
        }
        val view = FrameDot(context)
        try {
            windows.addView(view, params)
            dot = view
            lastFrame = 0
            lastProgress = android.os.SystemClock.uptimeMillis()
            Log.i("Arm165", "hold indicator started")
        } catch (e: RuntimeException) {
            failed = true
            view.stop()
            Log.w("Arm165", "could not start hold indicator", e)
            Toast.makeText(context, R.string.hold_failed, Toast.LENGTH_LONG).show()
        }
    }

    fun hide() {
        failed = false
        val view = dot ?: return
        dot = null
        view.stop()
        runCatching { windows?.removeViewImmediate(view) }
            .onFailure { Log.w("Arm165", "hold indicator removal failed", it) }
        Log.i("Arm165", "hold indicator stopped")
    }

    private class FrameDot(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        var frame = 0
            private set
        private var running = true

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            if (Build.VERSION.SDK_INT >= 35) requestedFrameRate = 165f
        }

        override fun onWindowVisibilityChanged(visibility: Int) {
            super.onWindowVisibilityChanged(visibility)
            if (running && visibility == VISIBLE) postInvalidateOnAnimation()
        }

        override fun onDraw(canvas: Canvas) {
            if (!running) return
            val radius = width * 0.5f
            // A slow pulse with actual pixel changes, including on a static page.
            paint.setARGB(Hold165.dotAlpha(frame++), 81, 255, 172)
            canvas.drawCircle(radius, radius, radius, paint)
            postInvalidateOnAnimation()
        }

        fun stop() {
            running = false
        }
    }
}
