package tf.arm165

import android.app.KeyguardManager
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.provider.Settings
import android.view.*
import android.view.WindowManager.LayoutParams
import android.widget.TextView
import java.io.File

internal fun Context.counterPrefs() = getSharedPreferences("counter", Context.MODE_PRIVATE)
internal fun Context.counterStyle() = counterPrefs().run {
    CounterStyle(getInt("size",18).coerceIn(6,96),getInt("opacity",100).coerceIn(0,100),
        getInt("bg",60).coerceIn(0,100), getInt("rgb",0x51ffac) and 0xffffff,
        getInt("font",0).coerceIn(0,4),getInt("corner",0).coerceIn(0,3),
        getInt("speed",1).coerceIn(0,3))
}
internal fun Context.counterFont() = File(filesDir, "counter.font")
internal fun Context.face(index:Int): Typeface = when(index) {
    1 -> Typeface.DEFAULT_BOLD
    2 -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
    3 -> Typeface.SERIF
    4 -> runCatching { Typeface.Builder(counterFont()).build() }.getOrNull() ?: Typeface.MONOSPACE
    else -> Typeface.MONOSPACE
}
internal fun TextView.paintCounter(s: CounterStyle, face:Typeface) {
    val d = resources.displayMetrics.density
    typeface = face
    textSize = s.size.toFloat()
    // Reserve enough room for three-digit values even when the sample is missing.
    val sample = s.label(888)
    val width = paint.measureText(sample).coerceAtLeast(1f)
    val limit = (resources.displayMetrics.widthPixels - 64*d).coerceAtLeast(1f)
    val height = (paint.descent() - paint.ascent()).coerceAtLeast(1f)
    val scale = minOf(1f, limit / width, 84*d / height)
    if (scale < 1f) setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, textSize * scale)
    setTextColor(0xff000000.toInt() or s.rgb)
    alpha = s.opacity / 100f
    setShadowLayer(d,0f,d,0xaa000000.toInt())
    setPadding((7*d).toInt(),(3*d).toInt(),(7*d).toInt(),(3*d).toInt())
    background = GradientDrawable().apply {
        cornerRadius = 8*d
        setColor((s.background*255/100) shl 24)
    }
}

internal class CounterOverlay(private val c:Context, private val panel:()->Int) {
    companion object {
        fun enabled(c:Context) = c.counterPrefs().getBoolean("on",false) && Settings.canDrawOverlays(c)
    }
    private val wm = c.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var view:TextView? = null

    private fun awake() = c.getSystemService(PowerManager::class.java)?.isInteractive == true &&
        c.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != true

    fun sync() {
        hide()
        if (!enabled(c) || wm == null) return
        val style = c.counterStyle()
        if (style.opacity == 0) return
        val v = TextView(c).apply {
            paintCounter(style,c.face(style.font))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setSingleLine()
        }
        val lp = LayoutParams(LayoutParams.WRAP_CONTENT,LayoutParams.WRAP_CONTENT,
            LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT).apply {
            gravity = (if(style.corner<2) Gravity.TOP else Gravity.BOTTOM) or
                (if(style.corner%2==0) Gravity.LEFT else Gravity.RIGHT)
            x = (10*c.resources.displayMetrics.density).toInt()
            y = x
            // Keep the non-touchable window below Android's touch obscuring limit.
            if (Build.VERSION.SDK_INT >= 31) {
                alpha = c.getSystemService(android.hardware.input.InputManager::class.java)
                    ?.maximumObscuringOpacityForTouch ?: 0.8f
            }
        }
        var attached = false
        var wakeRetries = 0
        val sample = object:Runnable {
            override fun run() {
                if (!awake()) {
                    if (attached) { hide(); return }
                    if (wakeRetries++ < 5) main.postDelayed(this, 250)
                    return
                }
                if (!Settings.canDrawOverlays(c)) { hide(); return }
                val label = style.label(panel())
                if (v.text.toString() != label) v.text = label
                if (!attached) {
                    try { wm.addView(v,lp) } catch (_:RuntimeException) {
                        c.counterPrefs().edit().putBoolean("on",false).apply()
                        android.widget.Toast.makeText(c,R.string.counter_error,1).show()
                        return
                    }
                    view = v
                    attached = true
                }
                main.postDelayed(this,style.delay)
            }
        }
        main.post(sample)
    }
    fun hide() {
        main.removeCallbacksAndMessages(null)
        view?.let { runCatching { wm?.removeViewImmediate(it) } }
        view=null
    }
    fun close() = hide()
}
