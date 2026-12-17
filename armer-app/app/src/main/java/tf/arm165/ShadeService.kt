package tf.arm165

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo

/** Optional. Android requires the retrieve-windows capability for window metadata.
 * Never request a node tree, inspect event text or perform input actions. */
class ShadeService : AccessibilityService() {
    companion object {
        var connected = false
            private set
    }

    override fun onServiceConnected() {
        connected = true
        update()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = update()

    private fun update() {
        if (LockRate.selected(this, LockRate.Surface.SHADE) == 0) {
            LockRate.onShade(false)
            return
        }
        val bounds = Rect()
        val height = resources.displayMetrics.heightPixels
        val open = runCatching {
            windows.any { window ->
                if (window.type != AccessibilityWindowInfo.TYPE_SYSTEM) return@any false
                if (!window.isFocused && !window.isActive) return@any false
                window.getBoundsInScreen(bounds)
                bounds.height() > height / 2 && shadeTitle(window.title?.toString().orEmpty())
            }
        }.getOrDefault(false)
        LockRate.onShade(open)
    }

    override fun onInterrupt() = LockRate.onShade(false)

    override fun onUnbind(intent: Intent?): Boolean {
        connected = false
        LockRate.onShade(false)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        connected = false
        LockRate.onShade(false)
        super.onDestroy()
    }
}
