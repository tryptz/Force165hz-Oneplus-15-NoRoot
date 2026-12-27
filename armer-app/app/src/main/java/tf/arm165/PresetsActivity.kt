package tf.arm165

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.*
import java.util.concurrent.Executors
import tf.arm165.PresetStore.Action

class PresetsActivity : Activity() {
    private val prefs by lazy { ArmedStore.open(this) }
    private val worker = Executors.newSingleThreadExecutor()
    private var catalog = emptyMap<String, AppEntry>()
    private var loaded = false
    private var writing = false
    private var draft: Preset? = null
    private var original: Preset? = null
    private var picker: MutableSet<String>? = null
    private var pending: Pair<Action, Preset>? = null
    private var scroll = 0
    private var first = 0
    private var searchText = ""
    private var category = Filter.ALL
    private var editorList: ListView? = null
    private var pickerOrder = AppOrder.SELECTED
    private var editorOrder = AppOrder.AZ
    private lateinit var root: LinearLayout
    private lateinit var body: LinearLayout
    private lateinit var page: ScrollView
    private lateinit var footer: TextView
    private val fill = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    private fun dp(n: Int) = (n * resources.displayMetrics.density + .5f).toInt()
    private fun lp(w: Int = fill, h: Int = wrap, weight: Float = 0f) = LinearLayout.LayoutParams(w,h,weight)
    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun View.pad(x: Int, y: Int = x) = setPadding(dp(x),dp(y),dp(x),dp(y))
    private fun box(color: Int = R.color.surface, radius: Int = 20, stroke: Int = R.color.outline) =
        GradientDrawable().apply {
            cornerRadius = dp(radius).toFloat()
            setColor(getColor(color))
            setStroke(dp(1), getColor(stroke))
        }

    private fun label(value: CharSequence, size: Int = 15, bold: Boolean = false, color: Int = R.color.text_primary) =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(getColor(color))
            if (bold) setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
        }

    private fun button(text: String, primary: Boolean = false, click: () -> Unit) =
        label(text, if (primary) 16 else 14, true, if (primary) R.color.on_accent else R.color.text_primary).apply {
            gravity = Gravity.CENTER
            setBackgroundResource(if (primary) R.drawable.bg_btn_primary else R.drawable.bg_btn_tonal)
            pad(16, 9)
            minHeight = dp(if (primary) 52 else 42)
            setOnClickListener { if (!writing) click() }
        }

    private fun icon(res: Int, desc: String, click: () -> Unit) = ImageView(this).apply {
        setImageResource(res)
        contentDescription = desc
        setColorFilter(getColor(R.color.text_secondary))
        pad(11)
        setOnClickListener { if (!writing) click() }
    }

    private fun appIcon(pkg: String) = ImageView(this).apply {
        val cached = AppCatalog.cachedIcon(pkg)
        if (cached != null) setImageDrawable(cached)
        else {
            setImageResource(R.drawable.ic_presets)
            AppCatalog.loadIcon(packageManager, pkg) { _, drawable -> setImageDrawable(drawable) }
        }
    }

    private fun field(hintId: Int, initial: String, update: (String) -> Unit) = EditText(this).apply {
        setSingleLine()
        textSize = 16f
        setHint(hintId)
        setText(initial)
        background = box(R.color.surface, 15, R.color.outline_strong)
        pad(15, 11)
        minHeight = dp(50)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = update(s.toString())
        })
    }

    private fun note(text: String) = label(text, 14, false, R.color.text_secondary).apply {
        setLineSpacing(dp(2).toFloat(),1f)
        pad(2, 8)
    }

    private fun heading(text: String) = label(text, 14, true, R.color.text_secondary).apply {
        setPadding(dp(2),dp(17),dp(2),dp(9))
    }

    private fun toast(id: Int) = Toast.makeText(this, id, Toast.LENGTH_LONG).show()

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        pickerOrder = readOrder(prefs, PICK_SORT, pickerOrders)
        editorOrder = readOrder(prefs, EDIT_SORT, editorOrders)
        waitingForOverlay = state?.getBoolean("waitingOverlay") ?: false
        root = column().apply {
            setBackgroundColor(getColor(R.color.bg))
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                    v.setPadding(dp(18)+b.left,b.top,dp(18)+b.right,b.bottom)
                } else v.pad(18, 0)
                insets
            }
        }
        setContentView(root)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { goBack() }
        }
        if (state != null) {
            draft = state.getString("draft")?.let(Preset::decode)
            original = state.getString("original")?.let(Preset::decode)
            picker = state.getStringArrayList("pick")?.toMutableSet()
            scroll = state.getInt("scroll")
            first = state.getInt("first")
            searchText = state.getString("searchText").orEmpty()
            category = Filter.values().firstOrNull { it.name == state.getString("category") } ?: Filter.ALL
            state.getString("pending")?.let { encoded ->
                Preset.decode(encoded)?.let { pending = Action.valueOf(state.getString("operation")!!) to it }
            }
        } else if (intent.getBooleanExtra("editActive", false)) {
            original = PresetStore.active(prefs)
            draft = original
        }
        draw()
        AppCatalog.loadAsync(packageManager) { entries ->
            if (isFinishing || isDestroyed) return@loadAsync
            val skip = Sweeps.skip(packageName)
            catalog = entries.filterNot { it.pkg in skip }.associateBy { it.pkg }
            loaded = true
            if (!writing && picker == null && draft?.apps?.isNotEmpty() == true) redraw()
            else if (!writing && picker != null) draw()
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putBoolean("waitingOverlay",waitingForOverlay)
        out.putString("draft", draft?.encode())
        out.putString("original", original?.encode())
        picker?.let { out.putStringArrayList("pick", ArrayList(it)) }
        if (picker == null) rememberScroll()
        out.putInt("scroll", scroll)
        out.putInt("first", first)
        out.putString("searchText",searchText)
        out.putString("category",category.name)
        pending?.let {
            out.putString("pending",it.second.encode())
            out.putString("operation",it.first.name)
        }
        super.onSaveInstanceState(out)
    }

    override fun onResume() {
        super.onResume()
        pending?.let { (action, item) ->
            pending = null
            if (Foreground.hasAccess(this) && (!waitingForOverlay || Settings.canDrawOverlays(this)))
                submit(action, item)
            else toast(R.string.p_permission_missing)
        }
        if (!writing && draft == null) draw()
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    @Deprecated("For Android 12 and earlier")
    override fun onBackPressed() = goBack()

    private fun goBack() {
        if (writing) return
        if (picker != null) {
            picker = null
            draw()
        } else if (draft == null) finish()
        else if (draft == original) edit(null)
        else confirm(getString(R.string.p_discard), getString(R.string.p_discard_body),
            getString(R.string.p_discard_yes)) { edit(null) }
    }

    private fun confirm(title: String, message: String, yes: String, action: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(yes) { _, _ -> action() }.show()
    }

    private fun edit(item: Preset?) {
        original = item
        draft = item
        scroll = 0
        first = 0
        picker = null
        draw()
    }

    private fun rememberScroll() {
        val list = editorList
        if (list != null) {
            first = list.firstVisiblePosition.coerceAtLeast(0)
            scroll = list.getChildAt(0)?.top ?: 0
        } else if (::page.isInitialized) scroll = page.scrollY
    }

    private fun redraw() {
        rememberScroll()
        draw()
    }

    private fun draw() {
        val item = draft
        val selecting = picker != null
        editorList = null
        root.removeAllViews()
        val title = when {
            selecting -> R.string.p_add
            item == null -> R.string.p_presets
            PresetStore.all(prefs).any { it.id == item.id } -> R.string.p_edit
            else -> R.string.p_new
        }
        root.addView(row().apply {
            addView(icon(R.drawable.ic_back, getString(android.R.string.cancel), ::goBack),lp(dp(44),dp(48)))
            addView(label(getString(title), 25, true),lp(0,wrap,1f))
            if (!selecting && item != null && item.apps.size > 1) {
                addView(icon(R.drawable.ic_sort,getString(R.string.p_sort_desc,getString(editorOrder.caption()))) {
                    chooseOrder(prefs,EDIT_SORT,editorOrders,editorOrder) {
                        editorOrder = it
                        first = 0
                        scroll = 0
                        draw()
                    }
                },lp(dp(48),dp(48)))
            } else if (item == null && PresetStore.all(prefs).size > 1) {
                addView(icon(R.drawable.ic_sort,getString(R.string.p_sort),::sortCards),lp(dp(48),dp(48)))
            }
        },lp().apply { topMargin=dp(6); bottomMargin=dp(8) })
        if (selecting && item != null) {
            drawPicker(item)
            return
        }
        body = column()
        if (item != null) {
            drawEditor(item)
            return
        }
        page = ScrollView(this).apply { addView(body); isVerticalScrollBarEnabled = false }
        root.addView(page,lp(fill,0,1f))
        drawCards()
        val target = page
        val y = scroll
        target.post { target.scrollTo(0,y) }
    }

    private fun bottom(text: String, click: () -> Unit) {
        footer = button(text, true, click)
        root.addView(footer,lp().apply { topMargin=dp(10); bottomMargin=dp(12) })
    }

    private fun modeText(mode: PresetMode) = when (mode) {
        PresetMode.HOLD -> getString(R.string.hold_165)
        PresetMode.MOTION -> getString(R.string.motion_165)
        else -> getString(R.string.rate_hz, RateLock.hz(mode.rate))
    }

    private fun sortCards() {
        val choices = listOf(R.string.p_active_first,R.string.p_az,R.string.p_za,R.string.p_most)
        AlertDialog.Builder(this).setTitle(R.string.p_sort)
            .setSingleChoiceItems(choices.map { getString(it) }.toTypedArray(), prefs.getInt("card_sort",0)) { d,i ->
                d.dismiss()
                prefs.edit().putInt("card_sort",i).apply()
                scroll = 0
                draw()
            }.setNegativeButton(android.R.string.cancel,null).show()
    }

    private fun drawCards() {
        val items = PresetStore.all(prefs)
        val active = PresetStore.id(prefs)
        body.addView(note(getString(if (items.isEmpty()) R.string.p_empty else R.string.p_hint)))
        if (items.isEmpty()) {
            body.addView(column().apply {
                background = box()
                gravity = Gravity.CENTER
                pad(24,40)
                addView(ImageView(context).apply {
                    setImageResource(R.drawable.ic_presets)
                    setColorFilter(getColor(R.color.on_accent_container))
                    background = box(R.color.accent_container,20,R.color.accent_outline)
                    pad(16)
                },lp(dp(66),dp(66)))
                addView(label(getString(R.string.p_create),20,true).apply { pad(0,14) })
                addView(note(getString(R.string.p_example)).apply { gravity=Gravity.CENTER })
            },lp().apply { topMargin=dp(20) })
        }
        val ordered = when (prefs.getInt("card_sort",0)) {
            1 -> items
            2 -> items.asReversed()
            3 -> items.sortedByDescending { it.apps.size }
            else -> items.sortedByDescending { it.id == active }
        }
        ordered.forEach { item ->
            val on = item.id == active
            val card = column().apply {
                if (on) setBackgroundResource(R.drawable.bg_hero) else background = box()
                pad(15)
            }
            card.addView(row().apply {
                addView(ImageView(context).apply {
                    setImageResource(if (item.individual) R.drawable.ic_presets else R.drawable.ic_wave)
                    setColorFilter(getColor(R.color.on_accent_container))
                    background = box(R.color.accent_container,15,R.color.accent_outline)
                    pad(11)
                },lp(dp(46),dp(46)))
                addView(column().apply {
                    pad(11,0)
                    addView(label(item.name,19,true).apply { maxLines=2; ellipsize=TextUtils.TruncateAt.END })
                    addView(label(if (item.individual) getString(R.string.p_each) else modeText(item.global),
                        14,false,R.color.text_secondary))
                },lp(0,wrap,1f))
                addView(icon(R.drawable.ic_edit,getString(R.string.p_edit_named,item.name)) { edit(item) },lp(dp(44),dp(44)))
                setOnClickListener { if (!writing) edit(item) }
            })
            card.addView(View(this).apply { setBackgroundColor(getColor(R.color.outline)) },
                lp(fill,dp(1)).apply { topMargin=dp(13); bottomMargin=dp(10) })
            card.addView(row().apply {
                item.apps.keys.take(3).forEach { addView(appIcon(it),lp(dp(29),dp(29)).apply { marginEnd=dp(2) }) }
                val count = resources.getQuantityString(R.plurals.p_count, item.apps.size, item.apps.size)
                addView(label(count,13,false,R.color.text_secondary).apply { pad(6,0) },lp(0,wrap,1f))
                val toggle = button(getString(if (on) R.string.p_turn_off else R.string.p_use)) {
                    if (on) submit(Action.OFF,item) else submit(Action.USE,item)
                }
                if (on) {
                    toggle.background = box(R.color.accent_container,25,R.color.accent_outline)
                    toggle.setTextColor(getColor(R.color.on_accent_container))
                }
                addView(toggle,lp(wrap,wrap))
            })
            if (on) card.addView(label(getString(R.string.p_active),13,true,R.color.on_accent_container).apply {
                setPadding(0,dp(7),0,0)
            })
            body.addView(card,lp().apply { topMargin=dp(12) })
        }
        bottom(getString(R.string.p_new_button)) { edit(Preset()) }
    }

    private fun choose(current: PresetMode, change: (PresetMode) -> Unit) {
        val modes = PresetMode.values()
        AlertDialog.Builder(this).setTitle(R.string.p_behavior)
            .setSingleChoiceItems(modes.map(::modeText).toTypedArray(), modes.indexOf(current)) { dialog, n ->
                dialog.dismiss()
                change(modes[n])
            }.setNegativeButton(android.R.string.cancel,null).show()
    }

    private fun drawEditor(item: Preset) {
        val existing = PresetStore.all(prefs).any { it.id == item.id }
        val on = PresetStore.id(prefs) == item.id
        body.addView(heading(getString(R.string.p_name)))
        body.addView(field(R.string.p_name_hint, item.name) {
            draft = draft?.copy(name = it)
        }.apply { filters = arrayOf(InputFilter.LengthFilter(40)) })
        body.addView(heading(getString(R.string.p_behavior)))
        body.addView(row().apply {
            background = box(R.color.surface_variant,24)
            pad(4)
            listOf(R.string.p_global, R.string.p_each).forEachIndexed { i, text ->
                val each = i == 1
                val chosen = item.individual == each
                val tab = label(getString(text),14,true,if (chosen) R.color.on_accent else R.color.text_secondary).apply {
                    if (chosen) setBackgroundResource(R.drawable.bg_btn_primary)
                    gravity = Gravity.CENTER
                    minHeight = dp(42)
                    isSelected = chosen
                    setOnClickListener {
                        if (!writing && !chosen) {
                            draft = draft?.copy(individual = each)
                            redraw()
                        }
                    }
                }
                addView(tab,lp(0,wrap,1f))
            }
        })
        if (!item.individual) {
            body.addView(button(modeText(item.global) + "  ▾") {
                choose(item.global) { mode ->
                    draft = draft?.copy(global = mode)
                    redraw()
                }
            },lp().apply { topMargin = dp(10) })
        }
        body.addView(note(getString(if (item.individual) R.string.p_each_hint else R.string.p_global_hint)))
        body.addView(row().apply {
            addView(heading(getString(R.string.p_apps,item.apps.size)),lp(0,wrap,1f))
            addView(button(getString(R.string.p_add_button)) {
                rememberScroll()
                searchText = ""
                category = Filter.ALL
                picker = item.apps.keys.toMutableSet()
                draw()
            }.apply { setTextColor(getColor(R.color.on_accent_container)) },lp(wrap,wrap))
        },lp().apply { topMargin = dp(8); bottomMargin = dp(9) })
        if (item.apps.isEmpty()) body.addView(note(getString(R.string.p_no_apps)))
        // Use a list with a scrolling form header so a full-device preset only
        // inflates visible rows and never requests hundreds of icons at once.
        val rows = appResults(item.apps.keys.map { catalog[it] ?: AppEntry(it,it,false,false) },
            "",Filter.ALL,editorOrder,emptySet()) { pkg ->
            RateLock.hz((if (item.individual) item.apps.getValue(pkg) else item.global).rate)
        }
        val tail = column()
        val modes = item.rules().values
        if (PresetMode.HOLD in modes) tail.addView(note(getString(R.string.hold_detail)))
        if (PresetMode.MOTION in modes) tail.addView(note(getString(R.string.motion_detail)))
        if (existing) tail.addView(button(getString(R.string.p_delete)) {
            confirm(getString(R.string.p_delete), getString(if (on) R.string.p_delete_on else R.string.p_delete_body),
                getString(R.string.p_delete)) { submit(Action.DELETE, item) }
        }.apply { setTextColor(getColor(R.color.on_accent_container)) },lp().apply { topMargin = dp(20) })
        val members = ListView(this).apply {
            divider = null
            setItemsCanFocus(true)
            addHeaderView(body,null,false)
            if (tail.childCount > 0) addFooterView(tail,null,false)
            adapter = object : BaseAdapter() {
                override fun getCount() = rows.size
                override fun getItem(position: Int) = rows[position]
                override fun getItemId(position: Int) = position.toLong()
                override fun getView(position: Int, convert: View?, parent: ViewGroup): View {
                    val app = getItem(position)
                    val pkg = app.pkg
                    val rule = item.apps.getValue(pkg)
                    return row().apply {
                        pad(10,7)
                        addView(appIcon(pkg),lp(dp(36),dp(36)))
                        addView(column().apply {
                            pad(10,0)
                            addView(label(app.label,15,true).apply { maxLines=1; ellipsize=TextUtils.TruncateAt.END })
                            if (item.individual) addView(label(modeText(rule) + "  ▾",14,true,R.color.on_accent_container))
                            if (loaded && pkg !in catalog) addView(note(getString(R.string.p_missing)))
                        },lp(0,wrap,1f))
                        if (item.individual) setOnClickListener {
                            if (!writing) choose(rule) { mode ->
                                draft = draft?.copy(apps = item.apps + (pkg to mode))
                                redraw()
                            }
                        }
                        addView(icon(R.drawable.ic_close,getString(R.string.p_remove,app.label)) {
                            draft = draft?.copy(apps = item.apps - pkg)
                            redraw()
                        },lp(dp(44),dp(44)))
                    }
                }
            }
        }
        editorList = members
        root.addView(members,lp(fill,0,1f))
        members.setSelectionFromTop(first.coerceAtMost(rows.size),scroll)
        bottom(getString(if (on) R.string.p_save_apply else R.string.p_save)) {
            val updated = draft ?: return@bottom
            val final = updated.copy(name = updated.name.trim())
            when {
                final.name.isEmpty() -> toast(R.string.p_needs_name)
                final.apps.isEmpty() -> toast(R.string.p_no_apps)
                PresetStore.all(prefs).any { it.id != final.id && it.name.equals(final.name, true) } -> toast(R.string.p_duplicate)
                else -> submit(Action.SAVE, final)
            }
        }
    }

    private fun drawPicker(item: Preset) {
        val chosen = picker ?: return
        fun results() = appResults(catalog.values,searchText,category,pickerOrder,chosen)
        var shown = results()
        val adapter = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(position: Int) = shown[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convert: View?, parent: ViewGroup): View {
                val app = getItem(position)
                return row().apply {
                    pad(4,10)
                    addView(appIcon(app.pkg),lp(dp(40),dp(40)))
                    addView(column().apply {
                        pad(12,0)
                        addView(label(app.label,16,true).apply { maxLines=1;ellipsize=TextUtils.TruncateAt.END })
                        addView(label(app.pkg,12,false,R.color.text_secondary).apply {
                            maxLines=1;ellipsize=TextUtils.TruncateAt.MIDDLE
                        })
                    },lp(0,wrap,1f))
                    addView(CheckBox(context).apply {
                        isChecked = app.pkg in chosen
                        isClickable = false
                        isFocusable = false
                    },lp(wrap,wrap))
                }
            }
        }
        val bulk = button("") {}
        val sort = button(getString(R.string.p_sort) + "  ▾") {}
        val list = ListView(this)
        fun refresh(reset: Boolean) {
            shown = results()
            adapter.notifyDataSetChanged()
            if (reset) list.setSelection(0)
            val remaining = shown.count { it.pkg !in chosen }
            bulk.isEnabled = shown.isNotEmpty()
            bulk.alpha = if (bulk.isEnabled) 1f else .45f
            bulk.text = if (remaining == 0 && shown.isNotEmpty()) getString(R.string.p_deselect,shown.size)
                else getString(R.string.p_add_all,remaining)
            footer.text = getString(R.string.p_done,chosen.size)
            sort.contentDescription = getString(R.string.p_sort_desc,getString(pickerOrder.caption()))
        }
        val search = field(R.string.search_hint,searchText) { text ->
            searchText = text
            refresh(true)
        }
        root.addView(search)
        val filters = row()
        val chips = listOf(Filter.ALL to R.string.filter_all,Filter.USER to R.string.filter_user,
            Filter.GAMES to R.string.filter_games,Filter.SYSTEM to R.string.filter_system)
        fun sync() {
            chips.forEachIndexed { i, (group,_) ->
                val chip = filters.getChildAt(i) as TextView
                chip.isSelected = group == category
                chip.setTextColor(getColor(if (chip.isSelected) R.color.on_accent_container else R.color.text_secondary))
            }
        }
        for ((group,caption) in chips) {
            filters.addView(label(getString(caption),14,true).apply {
                setBackgroundResource(R.drawable.bg_chip)
                pad(14,8)
                minHeight = dp(38)
                setOnClickListener {
                    category = group
                    sync()
                    refresh(true)
                }
            },lp(wrap,wrap).apply { marginEnd=dp(7) })
        }
        sync()
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(filters)
        },lp().apply { topMargin=dp(10); bottomMargin=dp(8) })
        bulk.setTextColor(getColor(R.color.on_accent_container))
        bulk.setOnClickListener {
            selectResults(chosen,shown,shown.any { it.pkg !in chosen })
            refresh(false)
        }
        sort.setOnClickListener {
            chooseOrder(prefs,PICK_SORT,pickerOrders,pickerOrder) {
                pickerOrder = it
                refresh(true)
            }
        }
        root.addView(row().apply {
            addView(bulk,lp(0,wrap,1f).apply { marginEnd=dp(10) })
            addView(sort,lp(wrap,wrap))
        },lp().apply { bottomMargin=dp(6) })
        val empty = note(getString(if (loaded) R.string.empty_body else R.string.loading)).apply { gravity = Gravity.CENTER }
        list.apply {
            divider = null
            this.adapter = adapter
            setOnItemClickListener { _,_,index,_ ->
                val pkg = shown[index].pkg
                if (!chosen.add(pkg)) chosen.remove(pkg)
                refresh(false)
            }
        }
        root.addView(list,lp(fill,0,1f))
        root.addView(empty,lp(fill,0,1f))
        list.emptyView = empty
        bottom(getString(R.string.p_done,chosen.size)) {
            draft = item.withSelection(chosen)
            picker = null
            draw()
        }
        refresh(false)
    }

    private var waitingForOverlay = false

    private fun submit(action: Action, item: Preset) {
        if (writing) return
        val expected = PresetStore.id(prefs)
        val activating = action == Action.USE || (action == Action.SAVE && expected == item.id)
        if (activating) {
            if (!loaded) return toast(R.string.loading)
            if (item.apps.keys.any { it !in catalog }) return toast(R.string.p_missing_apps)
            if (!prefs.getBoolean("warned", false)) {
                confirm(getString(R.string.risk_title),getString(R.string.risk_body),getString(R.string.risk_yes)) {
                    prefs.edit().putBoolean("warned",true).apply()
                    submit(action,item)
                }
                return
            }
            val modes = item.rules().values
            val overlay = PresetMode.HOLD in modes
            val usage = (overlay || PresetMode.MOTION in modes) && !Foreground.hasAccess(this)
            if (usage || (overlay && !Settings.canDrawOverlays(this))) {
                confirm(getString(R.string.p_access),getString(if (overlay) R.string.hold_usage else R.string.motion_missing),
                    getString(R.string.hold_setup)) {
                    waitingForOverlay = !usage
                    val opened = if (usage) openUsageAccess() else runCatching {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.fromParts("package", packageName, null)))
                    }.isSuccess
                    if (opened) pending = action to item else toast(R.string.p_permission_missing)
                }
                return
            }
        }
        writing = true
        footer.text = getString(R.string.p_working)
        footer.isEnabled = false
        val context = applicationContext
        worker.execute {
            val result = runCatching { PresetStore.change(context, action, item, expected) }
                .onFailure { android.util.Log.w("Arm165","preset operation failed",it) }
                .getOrDefault(PresetStore.Result.FAILED)
            if (result == PresetStore.Result.OK) {
                ArmWidget.refresh(context)
                if (activating) ArmWatchService.start(context)
                else ArmWatchService.stopIfIdle(context)
            }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                writing = false
                when (result) {
                    PresetStore.Result.OK -> {
                        LockRate.sync(this)
                        edit(null)
                        toast(when (action) {
                            Action.SAVE -> if (activating) R.string.p_applied else R.string.p_saved
                            Action.USE -> R.string.p_applied
                            Action.OFF -> R.string.p_off
                            Action.DELETE -> R.string.p_deleted
                        })
                    }
                    else -> {
                        draw()
                        toast(when (result) {
                            PresetStore.Result.RECOVERY -> R.string.p_recovery
                            PresetStore.Result.CHANGED -> R.string.p_changed
                            else -> R.string.p_failed
                        })
                    }
                }
            }
        }
    }
}
