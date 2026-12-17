package tf.arm165

import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.graphics.*
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.*
import android.widget.*
import java.io.File

class CounterActivity : Activity() {
    override fun attachBaseContext(base:Context) = super.attachBaseContext(AppLanguage.wrap(base))
    private var s = CounterStyle()
    private lateinit var preview:TextView
    private lateinit var root:LinearLayout
    private lateinit var toggle:Switch
    private lateinit var scroll:ScrollView
    private var pending = false
    private var faceId = -1
    private var face = Typeface.MONOSPACE
    private val dp get() = resources.displayMetrics.density
    private fun px(n:Int) = (n*dp).toInt()
    private fun label(t:String) = TextView(this).apply {
        text=t; textSize=14f; setTextColor(getColor(R.color.text_primary))
        setPadding(px(8),px(12),px(8),px(4))
    }
    private fun action(t:String, click:()->Unit) = Button(this).apply {
        text=t; isAllCaps=false
        setTextColor(getColor(R.color.text_primary))
        setBackgroundResource(R.drawable.bg_btn_tonal)
        layoutParams = LinearLayout.LayoutParams(-1,-2).apply { topMargin=px(8) }
        setOnClickListener { click() }
    }
    private fun render() {
        if (faceId!=s.font) { faceId=s.font; face=this.face(faceId) }
        preview.paintCounter(s,face)
        preview.text=s.label(165)
    }
    private fun save() {
        counterPrefs().edit().putInt("size",s.size).putInt("opacity",s.opacity)
            .putInt("bg",s.background).putInt("font",s.font).putInt("rgb",s.rgb)
            .remove("mode").putInt("speed",s.speed).putInt("corner",s.corner).apply()
        if (CounterOverlay.enabled(this)) refresh()
    }
    private fun refresh() {
        if (CounterOverlay.enabled(this) || ArmWatchService.running)
            startForegroundService(Intent(this,ArmWatchService::class.java).setAction("tf.arm165.COUNTER"))
    }
    private fun enable(on:Boolean) {
        counterPrefs().edit().putBoolean("on",on).apply()
        toggle.isChecked=on
        refresh()
    }
    private fun open(intent:Intent) {
        try { startActivity(intent) } catch (_:RuntimeException) {
            pending=false
            Toast.makeText(this,R.string.access_unavailable,Toast.LENGTH_LONG).show()
        }
    }
    override fun onResume() {
        super.onResume()
        if (pending) { pending=false; enable(Settings.canDrawOverlays(this)) }
        toggle.isChecked=CounterOverlay.enabled(this)
    }
    override fun onSaveInstanceState(outState:Bundle) {
        outState.putBoolean("pending",pending)
        outState.putInt("scroll",scroll.scrollY)
        super.onSaveInstanceState(outState)
    }
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        pending=state?.getBoolean("pending") == true
        s=counterStyle()
        val base=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setBackgroundResource(R.color.bg)
            setOnApplyWindowInsetsListener { v,i ->
                @Suppress("DEPRECATION")
                v.setPadding(px(16)+i.systemWindowInsetLeft,i.systemWindowInsetTop,
                    px(16)+i.systemWindowInsetRight,i.systemWindowInsetBottom)
                i
            }
        }
        setContentView(base)
        val header=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
        header.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_back); setBackgroundResource(R.drawable.bg_icon_btn)
            setColorFilter(getColor(R.color.text_primary)); contentDescription=getString(R.string.back_desc)
            setOnClickListener { finish() }
        },px(44),px(44))
        toggle=Switch(this).apply {
            setText(R.string.counter_title); textSize=19f; setTextColor(getColor(R.color.text_primary))
            setPadding(px(12),0,px(4),0)
            setOnClickListener {
                if (!isChecked || Settings.canDrawOverlays(this@CounterActivity)) enable(isChecked)
                else {
                    isChecked=false
                    pending=true
                    open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:$packageName")))
                }
            }
        }
        header.addView(toggle,LinearLayout.LayoutParams(0,px(58),1f))
        base.addView(header)
        preview=TextView(this).apply { setSingleLine() }
        base.addView(FrameLayout(this).apply {
            background=android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xff252938.toInt(),0xff494356.toInt(),0xff24222c.toInt())
            ).apply { cornerRadius=px(18).toFloat() }
            addView(preview,FrameLayout.LayoutParams(-2,-2,Gravity.CENTER))
        },-1,px(100))
        scroll=ScrollView(this)
        if(state!=null) scroll.post { scroll.scrollTo(0,state.getInt("scroll")) }
        base.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(0,0,0,px(24)) }
        scroll.addView(root)
        root.addView(label(getString(R.string.counter_info)).apply { textSize=13f })
        choice(R.string.counter_speed,R.array.counter_times,{s.speed}) {s=s.copy(speed=it)}
        choice(R.string.counter_corner,R.array.counter_corners,{s.corner}) {s=s.copy(corner=it)}
        choice(R.string.counter_font,R.array.counter_fonts,{s.font}) {
            if (it==4) pickFont() else s=s.copy(font=it)
        }
        slider(R.string.counter_size,6,96,s.size," sp"){s=s.copy(size=it)}
        slider(R.string.counter_alpha,0,100,s.opacity,"%"){s=s.copy(opacity=it)}
        slider(R.string.counter_plate,0,100,s.background,"%"){s=s.copy(background=it)}
        val hex=action(""){ editHex() }
        fun showHex() { hex.text=getString(R.string.counter_color)+"   #"+ "%06X".format(s.rgb) }
        root.addView(hex); showHex()
        val palette=LinearLayout(this)
        for (color in intArrayOf(0xffffff,0x51ffac,0x68dbff,0xffcc45,0xff5060,0xc699ff,0x000000)) {
            palette.addView(Button(this).apply {
                backgroundTintList=android.content.res.ColorStateList.valueOf(color or Color.BLACK)
                contentDescription="#%06X".format(color)
                setOnClickListener { s=s.copy(rgb=color); save(); recreate() }
            },LinearLayout.LayoutParams(0,px(48),1f))
        }
        root.addView(palette)
        listOf(R.string.counter_red,R.string.counter_green,R.string.counter_blue).forEachIndexed { i,name ->
            val shift=(2-i)*8
            slider(name,0,255,(s.rgb shr shift) and 255,"") {
                s=s.copy(rgb=(s.rgb and (255 shl shift).inv()) or (it shl shift)); showHex()
            }
        }
        root.addView(action(getString(R.string.counter_reset)){s=CounterStyle(); save(); recreate()})
        render()
    }
    private fun choice(name:Int,values:Int,selected:()->Int,change:(Int)->Unit) {
        val choices=resources.getStringArray(values)
        val b=action(""){}
        fun update(){ b.text=getString(name)+"   ·   "+choices[selected()] }
        b.setOnClickListener {
            AlertDialog.Builder(this).setTitle(name).setSingleChoiceItems(choices,selected()){d,i->
                d.dismiss(); change(i); update(); render(); save()
            }.show()
        }
        update(); root.addView(b)
    }
    private fun slider(name:Int,low:Int,high:Int,value:Int,unit:String,change:(Int)->Unit) {
        fun title(v:Int)=getString(name)+"   "+v+unit
        val caption=label(title(value))
        root.addView(caption)
        root.addView(SeekBar(this).apply {
            max=high-low; progress=value-low; contentDescription=getString(name)
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar:SeekBar,p:Int,user:Boolean){
                    if(!user) return
                    caption.text=title(low+p); change(low+p); render()
                    bar.removeCallbacks(commit); bar.postDelayed(commit,180)
                }
                private val commit=Runnable { if(!isDestroyed) save() }
                override fun onStartTrackingTouch(bar:SeekBar){}
                override fun onStopTrackingTouch(bar:SeekBar){ bar.removeCallbacks(commit); save() }
            })
        },-1,px(44))
    }
    private fun editHex(){
        val edit=EditText(this).apply { setSingleLine(); setText("#%06X".format(s.rgb)); selectAll() }
        val dialog=AlertDialog.Builder(this).setTitle(R.string.counter_color).setView(edit)
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok,null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value=edit.text.toString().trim().removePrefix("#")
            if(!value.matches(Regex("[A-Fa-f0-9]{6}"))) edit.error="#RRGGBB"
            else { s=s.copy(rgb=value.toInt(16)); save(); dialog.dismiss(); recreate() }
        }
    }
    private fun pickFont(){
        try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type="*/*"
        },91) } catch (_:RuntimeException) { Toast.makeText(this,R.string.access_unavailable,1).show() }
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode!=91 || resultCode!=RESULT_OK) return
        val uri=data?.data ?: return
        Thread {
            val tmp=runCatching { File.createTempFile("font",".tmp",filesDir) }.getOrNull()
            if(tmp==null) {
                runOnUiThread { Toast.makeText(this,R.string.counter_invalid,1).show() }
                return@Thread
            }
            val ok=runCatching {
                contentResolver.openInputStream(uri)!!.use { input ->
                    tmp.outputStream().use { output ->
                        val buf=ByteArray(16384); var total=0
                        while(true){
                            val n=input.read(buf); if(n<0) break
                            total+=n; require(total<=16*1024*1024); output.write(buf,0,n)
                        }
                    }
                }
                require(Typeface.Builder(tmp).build()!=null)
                check(tmp.renameTo(counterFont()))
            }.isSuccess
            tmp.delete()
            runOnUiThread {
                if(!isDestroyed && !isFinishing) {
                    if(ok){ s=s.copy(font=4); save(); recreate() }
                    else Toast.makeText(this,R.string.counter_invalid,1).show()
                }
            }
        }.start()
    }
}
