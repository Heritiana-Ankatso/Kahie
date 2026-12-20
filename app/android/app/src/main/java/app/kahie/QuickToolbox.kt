package app.kahie

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

/** Where the quick toolbox keeps its choices (SharedPreferences); the choices themselves are in [QuickTools]. */
class QuickToolStore(private val prefs: SharedPreferences) {
    companion object {
        const val PREF_ON = "quickToolbox"
        const val PREF_USAGE = "quickUsage"
        const val PREF_PINS = "quickPins"
        const val PREF_SLOTS = "quickSlots"
        const val PREF_SUGGEST = "quickSuggest"
        const val PREF_FOLDED = "quickFolded"
        const val PREF_SIDE = "quickSide" // "left" | "right"
        const val PREF_Y = "quickY"       // 0..1 down the page
    }

    var enabled: Boolean
        get() = prefs.getBoolean(PREF_ON, false) // off by default: the bar already has these tools
        set(v) { prefs.edit().putBoolean(PREF_ON, v).apply() }
    var usage: Map<QuickTool, Double>
        get() = QuickTools.parseUsage(prefs.getString(PREF_USAGE, null))
        set(v) { prefs.edit().putString(PREF_USAGE, QuickTools.encodeUsage(v)).apply() }
    var pins: List<QuickTool>
        get() = QuickTools.parsePins(prefs.getString(PREF_PINS, null))
        set(v) { prefs.edit().putString(PREF_PINS, QuickTools.encodePins(v)).apply() }
    var slots: Int
        get() = QuickTools.clampSlots(prefs.getInt(PREF_SLOTS, QuickTools.DEFAULT_SLOTS))
        set(v) { prefs.edit().putInt(PREF_SLOTS, QuickTools.clampSlots(v)).apply() }
    var suggest: Boolean
        get() = prefs.getBoolean(PREF_SUGGEST, true)
        set(v) { prefs.edit().putBoolean(PREF_SUGGEST, v).apply() }
    var folded: Boolean
        get() = prefs.getBoolean(PREF_FOLDED, false)
        set(v) { prefs.edit().putBoolean(PREF_FOLDED, v).apply() }
    fun side(default: String): String = prefs.getString(PREF_SIDE, null) ?: default
    var y: Float
        get() = prefs.getFloat(PREF_Y, 0.3f).coerceIn(0f, 1f)
        set(v) { prefs.edit().putFloat(PREF_Y, v.coerceIn(0f, 1f)).apply() }
    fun setSide(side: String) { prefs.edit().putString(PREF_SIDE, side).apply() }

    /** One more use of [tool] (from the bar, More, the focus pill or the toolbox itself). */
    fun note(tool: QuickTool) { usage = QuickTools.record(usage, tool) }

    /** Back to a fresh install: off, no pins, nothing learned, default size. Position and folding stay. */
    fun reset() {
        prefs.edit().remove(PREF_USAGE).remove(PREF_PINS).remove(PREF_SLOTS).remove(PREF_SUGGEST).apply()
    }
}

/**
 * The quick toolbox: a narrow floating column on the edge of the page with the pinned tools and
 * the tools used most ([QuickTools.shown]), learned as the user works. It starts on the free
 * hand's side, a third of the way down; dragging its handle moves it anywhere along either edge
 * (it snaps to the nearer side), and tapping the handle folds it to a single button. Long-press
 * a tool to pin or unpin it; the last button opens *Customize quick toolbox* (also in *More*),
 * where pins are ordered, suggestions switched off, the number of places set and the toolbox
 * hidden. Tapping the selected pen, highlighter or eraser opens its own settings, as on the bar.
 * Everything is remembered across restarts ([QuickToolStore]).
 *
 * The toolbar provides the look and the actions ([Host]), so the buttons look and behave exactly
 * like the bar's. [Host.available] leaves out tools whose optional module is not installed.
 */
class QuickToolbox(private val a: Activity, private val store: QuickToolStore, private val host: Host) {
    interface Host {
        /** Icon and spoken name. */
        fun look(t: QuickTool): Pair<Int, Int>
        /** Whether the tool is the one in use (or switched on, for shapes). */
        fun active(t: QuickTool): Boolean
        /** A dot in the tool's current colour (pen, highlighter), or null. */
        fun dot(t: QuickTool): Int?
        /** Pick the tool (or open its settings when it is already in use). */
        fun choose(t: QuickTool, anchor: View)
        /** The page tool in use, to learn from (null for none of the quick tools). */
        fun current(): QuickTool?
        /** Style [b] as a bar button. */
        fun configure(b: ImageButton, icon: Int, label: Int, onClick: (View) -> Unit)
        fun styleSelected(b: View, on: Boolean)
        fun available(t: QuickTool): Boolean = true
        val leftHanded: Boolean
    }

    private val dp = a.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()
    private fun color(id: Int) = a.getColor(id)

    private val buttons = LinkedHashMap<QuickTool, QuickButton>()
    private var slotsShown: List<QuickSlot> = emptyList()
    private var lastTool: QuickTool? = host.current()

    private val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
    private val scroll = ScrollView(a).apply {
        isVerticalScrollBarEnabled = false
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(px(24))
        addView(list)
    }
    private val handle = ImageButton(a)

    /** The view to add over the page ([attach] does it). */
    val view: LinearLayout = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val p = px(4)
        setPadding(p, p, p, p)
        background = GradientDrawable().apply {
            cornerRadius = 26 * dp
            setColor(color(R.color.kahie_surface_raised))
            setStroke(dp.toInt().coerceAtLeast(1), color(R.color.kahie_divider))
        }
        elevation = 6 * dp
        contentDescription = a.getString(R.string.quick_toolbox)
    }

    init {
        host.configure(handle, R.drawable.ic_drag_handle, R.string.quick_toolbox_handle) { toggleFold() }
        handle.layoutParams = LinearLayout.LayoutParams(px(44), px(30))
        handleTouch()
        view.addView(handle)
        view.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        rebuild()
        applyFold()
    }

    // ---------- placement ----------

    private var parent: FrameLayout? = null
    private val defaultSide get() = if (host.leftHanded) "right" else "left"

    /** Add the toolbox over [page], where it was left (or on the free hand's side). */
    fun attach(page: FrameLayout) {
        parent = page
        val m = px(12)
        page.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or gravityOf(store.side(defaultSide))).apply { setMargins(m, m, m, m) })
        page.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
        view.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom -> if (bottom - top != oldBottom - oldTop) place() }
        view.visibility = if (store.enabled) View.VISIBLE else View.GONE
    }

    private fun gravityOf(side: String) = if (side == "right") Gravity.RIGHT else Gravity.LEFT

    /** Free height above and below the toolbox, so a stored fraction maps to a place on any screen. */
    private fun room(): Int {
        val p = parent ?: return 0
        return (p.height - view.height - 2 * px(12)).coerceAtLeast(0)
    }

    private fun place() {
        if (dragging) return
        view.translationX = 0f
        view.translationY = store.y * room()
    }

    /** Hidden in focus mode and while the user hid it; shown otherwise. */
    fun setShown(show: Boolean) {
        view.visibility = if (show && store.enabled) View.VISIBLE else View.GONE
    }

    private var dragging = false

    /** The handle: drag to move (snaps to the nearer edge), tap to fold or unfold. */
    private fun handleTouch() {
        val slop = ViewConfiguration.get(a).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startY = 0f
        handle.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX; downY = ev.rawY; startY = view.translationY; dragging = false
                    v.isPressed = true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (!dragging && dx * dx + dy * dy > slop * slop) { dragging = true; v.isPressed = false; v.parent?.requestDisallowInterceptTouchEvent(true) }
                    if (dragging) {
                        view.translationX = dx
                        view.translationY = (startY + dy).coerceIn(0f, room().toFloat())
                    }
                }
                MotionEvent.ACTION_UP -> {
                    v.isPressed = false
                    if (dragging) drop() else v.performClick()
                }
                MotionEvent.ACTION_CANCEL -> { v.isPressed = false; if (dragging) drop() }
            }
            true
        }
    }

    private fun drop() {
        val p = parent
        dragging = false
        if (p != null) {
            val centre = view.left + view.translationX + view.width / 2f
            val side = if (centre > p.width / 2f) "right" else "left"
            store.setSide(side)
            val r = room()
            store.y = if (r > 0) view.translationY / r else 0f
            (view.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                lp.gravity = Gravity.TOP or gravityOf(side)
                view.layoutParams = lp
            }
        }
        place()
    }

    private fun toggleFold() {
        store.folded = !store.folded
        applyFold()
        view.announceForAccessibility(a.getString(if (store.folded) R.string.quick_toolbox_folded else R.string.quick_toolbox))
    }

    private fun applyFold() {
        val folded = store.folded
        scroll.visibility = if (folded) View.GONE else View.VISIBLE
        handle.setImageResource(if (folded) R.drawable.ic_m_toolbar else R.drawable.ic_drag_handle) // decorative: labelled by quick_toolbox_handle / quick_toolbox_show below
        val label = a.getString(if (folded) R.string.quick_toolbox_show else R.string.quick_toolbox_handle)
        handle.contentDescription = label
        handle.tooltipText = label
        handle.layoutParams = (handle.layoutParams as LinearLayout.LayoutParams).apply { height = if (folded) px(44) else px(30) }
    }

    // ---------- the tools ----------

    private fun compute(): List<QuickSlot> = QuickTools.shown(
        store.pins, store.usage, store.slots, store.suggest, host::available,
        current = slotsShown.filter { !it.pinned }.map { it.tool }.toSet(),
    )

    /** Build the buttons again (after a change of pins or settings). */
    fun rebuild() {
        slotsShown = compute()
        list.removeAllViews()
        buttons.clear()
        var pinnedDone = false
        for (s in slotsShown) {
            if (!s.pinned && !pinnedDone && slotsShown.any { it.pinned }) {
                list.addView(rule())
                pinnedDone = true
            }
            val (icon, label) = host.look(s.tool)
            val b = QuickButton(s.pinned)
            host.configure(b, icon, label) { v -> choose(s.tool, v) }
            b.layoutParams = LinearLayout.LayoutParams(px(44), px(44)).apply { setMargins(0, px(1), 0, px(1)) }
            b.setOnLongClickListener { v -> toolMenu(s.tool, v); true }
            buttons[s.tool] = b
            list.addView(b)
        }
        if (slotsShown.isNotEmpty()) list.addView(rule())
        val edit = ImageButton(a)
        host.configure(edit, R.drawable.ic_m_customize, R.string.quick_customize) { showEditor() }
        edit.layoutParams = LinearLayout.LayoutParams(px(44), px(40))
        list.addView(edit)
        refresh(learn = false)
    }

    private fun rule() = View(a).apply {
        setBackgroundColor(color(R.color.kahie_divider))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = LinearLayout.LayoutParams(px(24), dp.toInt().coerceAtLeast(1)).apply { setMargins(0, px(4), 0, px(4)) }
    }

    private fun choose(t: QuickTool, v: View) {
        host.choose(t, v)
        Ui.pop(v)
    }

    /**
     * After any change of tool: learn the new tool, show which one is in use and, when the
     * suggestions changed, build the buttons again (on the next frame, not under the finger).
     */
    fun refresh(learn: Boolean = true) {
        val cur = host.current()
        if (learn && cur != null && cur != lastTool) store.note(cur)
        lastTool = cur
        for ((t, b) in buttons) {
            val on = host.active(t)
            host.styleSelected(b, on)
            b.dot = host.dot(t)
            b.stateDescription = listOfNotNull(
                if (on) a.getString(R.string.selected) else null,
                if (b.pinned) a.getString(R.string.quick_pinned_state) else null,
            ).joinToString(", ").ifEmpty { null }
            b.invalidate()
        }
        if (learn && compute() != slotsShown) view.post { rebuild() }
    }

    private fun toolMenu(t: QuickTool, anchor: View) {
        val pinned = t in store.pins
        PopupMenu(a, anchor).apply {
            menu.add(0, 1, 0, if (pinned) R.string.quick_unpin_menu else R.string.quick_pin_menu)
            menu.add(0, 2, 1, R.string.quick_customize)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> { store.pins = QuickTools.togglePin(store.pins, t); rebuild() }
                    2 -> showEditor()
                }
                true
            }
            show()
        }
    }

    /** A bar-style button with a pin mark (top corner) and, for pen and highlighter, a colour dot. */
    private inner class QuickButton(val pinned: Boolean) : ImageButton(a) {
        var dot: Int? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            if (pinned) {
                paint.style = Paint.Style.FILL
                paint.color = color(R.color.kahie_accent)
                c.drawCircle(width - 8 * dp, 8 * dp, 3f * dp, paint)
            }
            val col = dot ?: return
            val cx = width - 10 * dp
            val cy = height - 10 * dp
            paint.style = Paint.Style.FILL
            paint.color = color(R.color.kahie_surface); c.drawCircle(cx, cy, 5.5f * dp, paint)
            paint.color = col; c.drawCircle(cx, cy, 3.8f * dp, paint)
        }
    }

    // ---------- customize ----------

    /**
     * *Customize quick toolbox*: show it or not, suggest the most used tools or not, how many
     * places, and the pins (in order, moved with the arrows; pinned from the list of the other
     * tools). Done saves; Reset forgets the pins and what was learned.
     */
    fun showEditor() {
        var on = store.enabled
        var suggest = store.suggest
        var slots = store.slots
        var pins = store.pins.filter(host::available)
        val suggested = slotsShown.filter { !it.pinned }.map { it.tool }.toSet()

        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(px(20), px(4), px(20), px(8)) }
        fun text(id: Int, size: Float = 14f, muted: Boolean = true) = TextView(a).apply {
            text = a.getString(id)
            textSize = size
            setTextColor(color(if (muted) R.color.kahie_on_surface_muted else R.color.kahie_on_surface))
            setPadding(0, px(8), 0, px(4))
        }
        box.addView(text(R.string.quick_hint))
        box.addView(Switch(a).apply {
            text = a.getString(R.string.quick_toolbox_on)
            textSize = 15f
            isChecked = on
            minHeight = px(48)
            setOnCheckedChangeListener { _, c -> on = c }
        })
        box.addView(Switch(a).apply {
            text = a.getString(R.string.quick_suggest)
            textSize = 15f
            isChecked = suggest
            minHeight = px(48)
            setOnCheckedChangeListener { _, c -> suggest = c }
        })
        val slotsLabel = TextView(a).apply {
            textSize = 15f
            setTextColor(color(R.color.kahie_on_surface))
            setPadding(0, px(8), 0, 0)
            text = a.getString(R.string.quick_slots, slots)
        }
        box.addView(slotsLabel)
        box.addView(SeekBar(a).apply {
            max = QuickTools.MAX_SLOTS - QuickTools.MIN_SLOTS
            progress = slots - QuickTools.MIN_SLOTS
            contentDescription = a.getString(R.string.quick_slots_label)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    slots = p + QuickTools.MIN_SLOTS
                    slotsLabel.text = a.getString(R.string.quick_slots, slots)
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(48)))

        val rows = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        box.addView(rows)
        lateinit var render: () -> Unit

        fun row(t: QuickTool, tag: String?): LinearLayout {
            val (icon, label) = host.look(t)
            val name = a.getString(label)
            val r = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = px(52)
                setPadding(px(12), 0, px(4), 0)
                background = GradientDrawable().apply { cornerRadius = 12 * dp; setColor(color(R.color.kahie_surface)) }
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(6) }
                contentDescription = if (tag != null) "$name, $tag" else name
            }
            r.addView(ImageView(a).apply {
                setImageResource(icon) // decorative: the row's contentDescription names the tool
                imageTintList = ColorStateList.valueOf(color(R.color.kahie_on_surface))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(px(24), px(24)))
            r.addView(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(14), px(4), px(8), px(4))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                addView(TextView(a).apply { text = name; textSize = 15f; setTextColor(color(R.color.kahie_on_surface)) })
                if (tag != null) addView(TextView(a).apply { text = tag; textSize = 12f; setTextColor(color(R.color.kahie_on_surface_muted)) })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            return r
        }
        fun action(r: LinearLayout, icon: Int, label: String, run: () -> Unit) {
            r.addView(ImageButton(a).apply {
                setImageResource(icon) // decorative: labelled by the label passed in (quick_pin / quick_unpin / tool_move_up / tool_move_down)
                contentDescription = label
                tooltipText = label
                scaleType = ImageView.ScaleType.CENTER
                imageTintList = ColorStateList.valueOf(color(R.color.kahie_on_surface))
                background = GradientDrawable().apply { cornerRadius = 12 * dp; setColor(android.graphics.Color.TRANSPARENT) }
                setOnClickListener { run(); render() }
            }, LinearLayout.LayoutParams(px(48), px(48)))
        }
        render = {
            rows.removeAllViews()
            rows.addView(text(R.string.quick_pinned, 13f))
            if (pins.isEmpty()) rows.addView(text(R.string.quick_pinned_none))
            pins.forEachIndexed { i, t ->
                val r = row(t, null)
                val name = a.getString(host.look(t).second)
                if (i > 0) {
                    action(r, R.drawable.ic_m_move_up, a.getString(R.string.tool_move_up)) { pins = QuickTools.movePin(pins, i, -1) }
                    A11yActions.add(r, A11yActions.MOVE_UP, a.getString(R.string.tool_move_up)) { pins = QuickTools.movePin(pins, i, -1); render() }
                }
                if (i < pins.size - 1) {
                    action(r, R.drawable.ic_m_move_down, a.getString(R.string.tool_move_down)) { pins = QuickTools.movePin(pins, i, 1) }
                    A11yActions.add(r, A11yActions.MOVE_DOWN, a.getString(R.string.tool_move_down)) { pins = QuickTools.movePin(pins, i, 1); render() }
                }
                action(r, R.drawable.ic_pin_off, a.getString(R.string.quick_unpin, name)) { pins = QuickTools.togglePin(pins, t) }
                rows.addView(r)
            }
            rows.addView(text(R.string.quick_others, 13f))
            for (t in QuickTool.entries.filter { it !in pins && host.available(it) }) {
                val r = row(t, if (t in suggested) a.getString(R.string.quick_suggested_tag) else null)
                action(r, R.drawable.ic_pin, a.getString(R.string.quick_pin, a.getString(host.look(t).second))) { pins = QuickTools.togglePin(pins, t) }
                rows.addView(r)
            }
        }
        render()

        AlertDialog.Builder(a)
            .setTitle(R.string.quick_customize)
            .setView(ScrollView(a).apply { addView(box) })
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.customize_reset) { _, _ ->
                store.reset()
                slotsShown = emptyList()
                rebuild()
                setShown(true)
            }
            .setPositiveButton(R.string.customize_done) { _, _ ->
                store.enabled = on
                store.suggest = suggest
                store.slots = slots
                // Keep pins of tools that are not installed now, after the visible ones.
                store.pins = pins + store.pins.filter { !host.available(it) && it !in pins }
                rebuild()
                setShown(on)
            }
            .show()
    }
}
