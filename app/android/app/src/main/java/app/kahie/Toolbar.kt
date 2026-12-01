package app.kahie

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

/**
 * The page toolbar (P1-38, P1-41), built from the design tokens (P1-39).
 *
 * - **Simple mode** (default): 7 items — pen, highlighter, eraser, select (lasso), undo,
 *   redo, more — sized to fill the screen width (no hidden scrolling). The page indicator
 *   (previous / page n of m / next / add a page) is navigation rather than a tool: it floats
 *   in the bottom corner of the page ([pageNav]). The pen and highlighter show a dot in their
 *   current colour; tapping the selected one again opens its colours and thicknesses;
 *   everything else is in the *More* sheet.
 * - **Advanced mode**: the frequent tools and actions on the bar as icons, in groups (draw |
 *   colours | widths | history | insert | drawing aids | page and notebook | view), and a full
 *   style editor (any colour, exact widths, eraser size). Rarer actions (lasso, selection,
 *   tool options, clear page) stay in *More*.
 * - **Position**: top bar, or side rail. **Left-handed**: the rail goes to the right and the
 *   top bar's order is mirrored, so the tools sit under the free hand.
 *
 * Every control has a spoken label (contentDescription) and a tooltip (P1-46).
 */
class Toolbar(private val a: Activity, private val ink: InkView, private val prefs: SharedPreferences, private val act: Actions) {

    /** What the toolbar's controls do; provided by the activity. */
    class Actions(
        val undo: () -> Unit,
        val redo: () -> Unit,
        val toolChosen: (InkView.Tool) -> Unit,
        val textTool: () -> Unit,
        val mathTool: () -> Unit,
        val plotTool: () -> Unit,
        val selectTool: () -> Unit,
        val selection: () -> Unit,
        val image: () -> Unit,
        val paper: () -> Unit,
        val notebooks: () -> Unit,
        val pages: () -> Unit,
        val fit: () -> Unit,
        val clear: () -> Unit,
        val prevPage: () -> Unit,
        val nextPage: () -> Unit,
        val addPage: () -> Unit,
        val toggleShapes: () -> Unit,
        val pdfText: () -> Unit,
        val tutorials: () -> Unit,
        val settings: () -> Unit,
        val syncStatus: () -> Unit,
        /** Lasso selection (P1-14), tool options: pencil, brush, eraser modes (P1-10/11), search (P1-32). */
        val lasso: () -> Unit = {},
        val toolOptions: () -> Unit = {},
        val search: () -> Unit = {},
        /** Virtual instruments (E2.10). */
        val instruments: () -> Unit = {},
        /** One of [EditingUi.widths] chosen on the bar (index); saved as the width preset. */
        val widthPreset: (Int) -> Unit = {},
        /** The width preset in use, to mark its button. */
        val currentWidthPreset: () -> Int = { -1 },
    )

    companion object {
        const val PREF_MODE = "uiMode"            // "simple" | "advanced"
        const val PREF_POSITION = "toolbarPosition" // "top" | "side"
        const val PREF_LEFT_HANDED = "leftHanded"
        /** Thin, medium and thick on the bar: indices into [EditingUi.widths] (0.6, 1.0, 1.6). */
        private val BAR_WIDTHS = listOf(Triple(1, 7, R.string.width_thin), Triple(2, 11, R.string.width_medium), Triple(3, 16, R.string.width_thick))

        val PEN_COLORS = intArrayOf(0xFF1D1D1F.toInt(), 0xFF2B59C3.toInt(), 0xFFD1495B.toInt(), 0xFF2A9D8F.toInt(), 0xFFE09F3E.toInt())
        val HIGHLIGHTER_COLORS = intArrayOf(0xFFFFE066.toInt(), 0xFF9BE564.toInt(), 0xFF7CC6FE.toInt(), 0xFFFF99C8.toInt(), 0xFFFFB86B.toInt())
        /** Spoken names of the palette colours (pen; highlighter) for TalkBack. */
        val PEN_COLOR_NAMES = intArrayOf(R.string.color_black, R.string.color_blue, R.string.color_red, R.string.color_green, R.string.color_orange)
        val HIGHLIGHTER_COLOR_NAMES = intArrayOf(R.string.color_yellow, R.string.color_green, R.string.color_blue, R.string.color_pink, R.string.color_orange)
    }

    val advanced get() = prefs.getString(PREF_MODE, "simple") == "advanced"
    val side get() = prefs.getString(PREF_POSITION, "top") == "side"
    val leftHanded get() = prefs.getBoolean(PREF_LEFT_HANDED, false)

    private val dp = a.resources.displayMetrics.density
    private fun color(id: Int) = a.getColor(id)
    private fun dimen(id: Int) = a.resources.getDimensionPixelSize(id)

    private val toolButtons = HashMap<InkView.Tool, View>()
    private val swatches = ArrayList<Pair<Int, View>>()
    private val widthViews = ArrayList<Pair<Int, View>>()
    private var shapesBtn: View? = null
    private lateinit var undoBtn: ImageButton
    private lateinit var redoBtn: ImageButton
    private var navItems: List<View> = emptyList()
    /** Width of a bar button: fills a phone's width exactly (no hidden scrolling), capped on tablets. */
    private var itemW = 0

    lateinit var pageLabel: TextView
        private set
    lateinit var syncDot: TextView
        private set

    /**
     * The toolbar view, to add next to the page. Simple mode on a top bar never scrolls: the 7
     * buttons are sized to the screen width, and the page navigation floats over the page
     * ([pageNav]) instead of hiding off the end of the bar.
     */
    fun build(): View {
        toolButtons.clear()
        swatches.clear()
        widthViews.clear()
        shapesBtn = null
        val touch = dimen(R.dimen.kahie_touch)
        val m = dimen(R.dimen.kahie_space_m)
        val dividerSpace = (2 * m + dp).toInt()
        itemW = if (side || advanced) touch
        else ((a.resources.displayMetrics.widthPixels - 2 * m - dividerSpace) / 7).coerceIn((44 * dp).toInt(), (52 * dp).toInt())

        val bar = LinearLayout(a).apply {
            orientation = if (side) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (side) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
            setBackgroundColor(color(R.color.kahie_surface))
            val p = dimen(R.dimen.kahie_space_s)
            setPadding(if (side) p else m, p, if (side) p else m, p)
        }
        val tools = ArrayList<View>()
        undoBtn = iconButton(R.drawable.ic_undo, R.string.undo) { act.undo() }
        redoBtn = iconButton(R.drawable.ic_redo, R.string.redo) { act.redo() }
        if (advanced) {
            // Draw | colours | widths, style | history | insert | drawing aids | page and notebook | view.
            tools += tool(InkView.Tool.PEN, R.drawable.ic_pen, R.string.pen)
            tools += tool(InkView.Tool.HIGHLIGHTER, R.drawable.ic_highlighter, R.string.highlighter)
            tools += tool(InkView.Tool.ERASER, R.drawable.ic_eraser, R.string.eraser)
            tools += tool(InkView.Tool.SELECT, R.drawable.ic_select, R.string.select_tool) { act.selectTool() }
            tools += divider()
            for (i in PEN_COLORS.indices) tools += swatch(i, swatches)
            tools += divider()
            for ((preset, dot, label) in BAR_WIDTHS) tools += widthButton(preset, dot, label, widthViews)
            tools += textButton(R.string.style) { showStyleEditor() }
            tools += divider()
            tools += undoBtn
            tools += redoBtn
            tools += divider()
            tools += tool(InkView.Tool.TEXT, R.drawable.ic_m_text, R.string.text_tool) { act.textTool() }
            tools += tool(InkView.Tool.MATH, R.drawable.ic_m_math, R.string.math_tool) { act.mathTool() }
            tools += tool(InkView.Tool.PLOT, R.drawable.ic_m_plot, R.string.plot_tool) { act.plotTool() }
            tools += iconButton(R.drawable.ic_m_image, R.string.insert) { act.image() }
            tools += divider()
            shapesBtn = iconButton(R.drawable.ic_wand, R.string.shapes) { act.toggleShapes() }
            tools += shapesBtn!!
            tools += iconButton(R.drawable.ic_m_ruler, R.string.instruments) { act.instruments() }
            tools += divider()
            tools += iconButton(R.drawable.ic_m_paper, R.string.paper) { act.paper() }
            tools += iconButton(R.drawable.ic_m_pages, R.string.pages) { act.pages() }
            tools += iconButton(R.drawable.ic_m_notebooks, R.string.notebooks) { act.notebooks() }
            tools += iconButton(R.drawable.ic_m_search, R.string.search) { act.search() }
            tools += divider()
            tools += iconButton(R.drawable.ic_fit, R.string.fit) { act.fit() }
            tools += iconButton(R.drawable.ic_more, R.string.more) { showMore(it) }
        } else {
            // Simple mode: exactly 7 items (WS8 principle 3): drawing tools | history | spacer | more.
            tools += tool(InkView.Tool.PEN, R.drawable.ic_pen, R.string.pen)
            tools += tool(InkView.Tool.HIGHLIGHTER, R.drawable.ic_highlighter, R.string.highlighter)
            tools += tool(InkView.Tool.ERASER, R.drawable.ic_eraser, R.string.eraser)
            tools += tool(InkView.Tool.SELECT, R.drawable.ic_select, R.string.select_tool) { act.selectTool() }
            tools += divider()
            tools += undoBtn
            tools += redoBtn
            if (!side) tools += View(a).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            tools += iconButton(R.drawable.ic_more, R.string.more) { showMore(it) }
        }
        navItems = navViews()

        // Mirror for left-handed use on a top bar: tools at the right, under the free hand.
        val items = if (side) tools + listOf(divider()) + navItems else if (leftHanded) tools.reversed() else tools
        for (v in items) bar.addView(v)
        update()
        return if (side) {
            ScrollView(a).apply {
                isVerticalScrollBarEnabled = false
                setBackgroundColor(color(R.color.kahie_surface))
                addView(bar, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                elevation = 4 * dp
            }
        } else if (advanced) {
            HorizontalScrollView(a).apply {
                isHorizontalScrollBarEnabled = false
                setBackgroundColor(color(R.color.kahie_surface))
                addView(bar)
                elevation = 4 * dp
            }
        } else {
            bar.apply { elevation = 4 * dp }
        }
    }

    /** ‹ n / m › + : page navigation (not a tool). On a side rail it is part of the rail. */
    private fun navViews(): List<View> {
        val nav = ArrayList<View>()
        val w = (44 * dp).toInt()
        nav += iconButton(R.drawable.ic_prev, R.string.prev_page, w) { act.prevPage() }
        pageLabel = TextView(a).apply {
            setTextColor(color(R.color.kahie_on_surface))
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, a.resources.getDimension(R.dimen.kahie_text_label))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minWidth = (40 * dp).toInt()
            val p = dimen(R.dimen.kahie_space_s)
            setPadding(p, 0, p, 0)
            // Read out when it changes ("page 3 of 12").
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        nav += pageLabel
        syncDot = TextView(a).apply {
            text = "●"
            textSize = 14f
            visibility = View.GONE
            gravity = Gravity.CENTER
            minWidth = dimen(R.dimen.kahie_touch) / 2
            minHeight = dimen(R.dimen.kahie_touch)
            contentDescription = a.getString(R.string.sync_status)
            setOnClickListener { act.syncStatus() }
        }
        nav += syncDot
        nav += iconButton(R.drawable.ic_next, R.string.next_page, w) { act.nextPage() }
        nav += iconButton(R.drawable.ic_plus, R.string.add_page, w) { act.addPage() }.apply {
            imageTintList = ColorStateList.valueOf(color(R.color.kahie_accent))
        }
        return nav
    }

    /**
     * The page navigation as a floating pill for the bottom corner of the page (the corner of the
     * free hand), or null when the navigation lives in the side rail. Add it over the page.
     */
    fun pageNav(): View? {
        if (side) return null
        val pill = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val p = (4 * dp).toInt()
            setPadding(p, p, p, p)
            background = GradientDrawable().apply {
                cornerRadius = 28 * dp
                setColor(color(R.color.kahie_surface))
                setStroke(dp.toInt(), color(R.color.kahie_divider))
            }
            elevation = 6 * dp
        }
        for (v in navItems) pill.addView(v)
        return pill
    }

    /** Refresh selected states, swatch rings and undo/redo. */
    fun update() {
        for ((t, b) in toolButtons) styleSelected(b, t == ink.tool)
        val preset = act.currentWidthPreset()
        for ((i, v) in widthViews) { styleSelected(v, i == preset); v.invalidate() }
        val hl = ink.tool == InkView.Tool.HIGHLIGHTER
        val palette = if (hl) HIGHLIGHTER_COLORS else PEN_COLORS
        val names = if (hl) HIGHLIGHTER_COLOR_NAMES else PEN_COLOR_NAMES
        val current = if (hl) ink.highlighterColor else ink.penColor
        for ((i, v) in swatches) ringSwatch(v, palette[i], palette[i] == current, names[i])
        shapesBtn?.let { styleSelected(it, ink.autoShapes) }
        // The pen and highlighter buttons carry a dot in their current colour.
        (toolButtons[InkView.Tool.PEN] as? ToolButton)?.let { it.dot = ink.penColor or (0xFF shl 24); it.invalidate() }
        (toolButtons[InkView.Tool.HIGHLIGHTER] as? ToolButton)?.let { it.dot = ink.highlighterColor or (0xFF shl 24); it.invalidate() }
    }

    fun updateHistory(canUndo: Boolean, canRedo: Boolean) {
        undoBtn.isEnabled = canUndo
        redoBtn.isEnabled = canRedo
    }

    // ---------- menus ----------

    private class MoreItem(val icon: Int, val label: Int, val danger: Boolean = false, val action: () -> Unit)
    private class MoreGroup(val title: Int?, val items: List<MoreItem>)

    /**
     * *More*: a bottom sheet of actions in titled groups, each a tile with an icon above its
     * name (four to a row), most used first: add, find, page, tools, then settings.
     */
    private fun showMore(anchor: View) {
        val groups = ArrayList<MoreGroup>()
        if (!advanced) {
            groups += MoreGroup(R.string.more_add, listOf(
                MoreItem(R.drawable.ic_m_text, R.string.text_tool, action = act.textTool),
                MoreItem(R.drawable.ic_m_math, R.string.math_tool, action = act.mathTool),
                MoreItem(R.drawable.ic_m_plot, R.string.plot_tool, action = act.plotTool),
                MoreItem(R.drawable.ic_m_image, R.string.insert, action = act.image),
            ))
            groups += MoreGroup(R.string.more_select, listOf(
                MoreItem(R.drawable.ic_select, R.string.lasso_tool, action = act.lasso),
                MoreItem(R.drawable.ic_m_cursor, R.string.selection, action = act.selection),
                MoreItem(R.drawable.ic_m_search, R.string.search, action = act.search),
            ))
            groups += MoreGroup(R.string.more_page, listOf(
                MoreItem(R.drawable.ic_m_paper, R.string.paper, action = act.paper),
                MoreItem(R.drawable.ic_m_pages, R.string.pages, action = act.pages),
                MoreItem(R.drawable.ic_m_notebooks, R.string.notebooks, action = act.notebooks),
                MoreItem(R.drawable.ic_fit, R.string.fit, action = act.fit),
            ))
        }
        if (advanced) {
            // The bar has everything else; these are the rarer actions.
            groups += MoreGroup(R.string.more_select, listOf(
                MoreItem(R.drawable.ic_select, R.string.lasso_tool, action = act.lasso),
                MoreItem(R.drawable.ic_m_cursor, R.string.selection, action = act.selection),
            ))
        }
        val tools = ArrayList<MoreItem>()
        if (!advanced) tools += MoreItem(R.drawable.ic_m_shapes, R.string.shapes_title, action = act.toggleShapes)
        if (!advanced) tools += MoreItem(R.drawable.ic_m_ruler, R.string.instruments, action = act.instruments)
        tools += MoreItem(R.drawable.ic_pen, R.string.tool_options, action = act.toolOptions)
        if (ink.doc?.pdfSource() != null) tools += MoreItem(R.drawable.ic_m_paper, R.string.pdf_text, action = act.pdfText)
        groups += MoreGroup(R.string.more_tools, tools)
        val last = ArrayList<MoreItem>()
        last += MoreItem(R.drawable.ic_m_settings, R.string.settings, action = act.settings)
        last += MoreItem(R.drawable.ic_m_help, R.string.tutorials, action = act.tutorials)
        last += MoreItem(R.drawable.ic_trash, R.string.clear, danger = true, action = act.clear)
        groups += MoreGroup(null, last)

        val dialog = Dialog(a)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val sheet = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * dp).toInt()
            setPadding(p, (8 * dp).toInt(), p, p)
            background = GradientDrawable().apply {
                val r = 20 * dp
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setColor(color(R.color.kahie_surface))
            }
        }
        // Grab handle.
        sheet.addView(View(a).apply {
            background = GradientDrawable().apply { cornerRadius = 2 * dp; setColor(color(R.color.kahie_divider)) }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams((36 * dp).toInt(), (4 * dp).toInt()).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = (4 * dp).toInt() })
        groups.forEachIndexed { gi, group ->
            if (group.title != null) {
                sheet.addView(TextView(a).apply {
                    text = a.getString(group.title)
                    setTextColor(color(R.color.kahie_on_surface_muted))
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, a.resources.getDimension(R.dimen.kahie_text_small))
                    isAllCaps = true
                    isAccessibilityHeading = true
                    setPadding((8 * dp).toInt(), (10 * dp).toInt(), 0, (2 * dp).toInt())
                })
            } else if (gi > 0) {
                sheet.addView(View(a).apply {
                    setBackgroundColor(color(R.color.kahie_divider))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp.toInt()).apply { setMargins(0, (10 * dp).toInt(), 0, (4 * dp).toInt()) })
            }
            for (row4 in group.items.chunked(4)) {
                val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
                for (item in row4) row.addView(tile(item) { dialog.dismiss(); item.action() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                for (k in row4.size until 4) row.addView(View(a), LinearLayout.LayoutParams(0, 1, 1f))
                sheet.addView(row)
            }
        }
        dialog.setContentView(ScrollView(a).apply { addView(sheet) })
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(minOf(a.resources.displayMetrics.widthPixels, (520 * dp).toInt()), ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            attributes = attributes.apply { windowAnimations = android.R.style.Animation_InputMethod }
        }
        dialog.show()
    }

    /** An icon above its name, at least a touch target high. */
    private fun tile(item: MoreItem, onClick: () -> Unit) = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding((2 * dp).toInt(), (8 * dp).toInt(), (2 * dp).toInt(), (6 * dp).toInt())
        minimumHeight = (72 * dp).toInt()
        isClickable = true
        isFocusable = true
        contentDescription = a.getString(item.label)
        background = pressable(10 * dp, 0, selected = false)
        val tint = color(if (item.danger) R.color.kahie_error else R.color.kahie_on_surface)
        addView(ImageView(a).apply {
            setImageResource(item.icon)
            imageTintList = ColorStateList.valueOf(tint)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams((28 * dp).toInt(), (28 * dp).toInt()))
        addView(TextView(a).apply {
            text = a.getString(item.label)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, a.resources.getDimension(R.dimen.kahie_text_small))
            setTextColor(tint)
            gravity = Gravity.CENTER
            maxLines = 2
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setPadding(0, (4 * dp).toInt(), 0, 0)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setOnClickListener { onClick() }
    }

    /** Colours and thicknesses of the pen or highlighter (simple mode: tap the tool again). */
    private fun showQuickStyle(anchor: View) {
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val p = dimen(R.dimen.kahie_space_m)
            setPadding(p, p, p, p)
            background = GradientDrawable().apply {
                cornerRadius = a.resources.getDimension(R.dimen.kahie_radius)
                setColor(color(R.color.kahie_surface))
                setStroke(dp.toInt(), color(R.color.kahie_divider))
            }
            elevation = 8 * dp
        }
        val popup = PopupWindow(box, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        val local = ArrayList<Pair<Int, View>>()
        for (i in PEN_COLORS.indices) box.addView(swatch(i, local) { popup.dismiss() })
        box.addView(divider())
        val localWidths = ArrayList<Pair<Int, View>>()
        for ((preset, dot, label) in BAR_WIDTHS) box.addView(widthButton(preset, dot, label, localWidths) { popup.dismiss() })
        val preset = act.currentWidthPreset()
        for ((i, v) in localWidths) styleSelected(v, i == preset)
        val hl = ink.tool == InkView.Tool.HIGHLIGHTER
        val palette = if (hl) HIGHLIGHTER_COLORS else PEN_COLORS
        val names = if (hl) HIGHLIGHTER_COLOR_NAMES else PEN_COLOR_NAMES
        val current = if (hl) ink.highlighterColor else ink.penColor
        for ((i, v) in local) ringSwatch(v, palette[i], palette[i] == current, names[i])
        popup.showAsDropDown(anchor)
    }

    /** Advanced mode: full style editor (any colour, exact widths, eraser size, shapes). */
    private fun showStyleEditor() {
        val pad = dimen(R.dimen.kahie_space_l)
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        val hex = android.widget.EditText(a).apply {
            hint = "#1D1D1F"
            setText("#%06X".format(ink.penColor and 0xFFFFFF))
            setSingleLine()
            contentDescription = a.getString(R.string.style_color)
        }
        fun label(id: Int) = TextView(a).apply { text = a.getString(id); setPadding(0, pad / 2, 0, 0) }
        fun slider(min: Int, max: Int, value: Double, desc: Int) = SeekBar(a).apply {
            this.max = max - min
            progress = (value * 10).toInt().coerceIn(min, max) - min
            contentDescription = a.getString(desc)
            tag = min
        }
        val pen = slider(5, 120, ink.penWidth, R.string.style_pen_width)
        val hl = slider(50, 400, ink.highlighterWidth, R.string.style_highlighter_width)
        val eraser = slider(30, 300, ink.eraserRadius, R.string.style_eraser_size)
        box.addView(label(R.string.style_color)); box.addView(hex)
        box.addView(label(R.string.style_pen_width)); box.addView(pen)
        box.addView(label(R.string.style_highlighter_width)); box.addView(hl)
        box.addView(label(R.string.style_eraser_size)); box.addView(eraser)
        fun value(s: SeekBar) = (s.progress + s.tag as Int) / 10.0
        AlertDialog.Builder(a)
            .setTitle(R.string.style)
            .setView(ScrollView(a).apply { addView(box) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                runCatching { Color.parseColor(hex.text.toString().trim()) }.getOrNull()?.let { ink.penColor = it or (0xFF shl 24) }
                ink.penWidth = value(pen)
                ink.highlighterWidth = value(hl)
                ink.eraserRadius = value(eraser)
                update()
            }
            .show()
    }

    // ---------- controls ----------

    private fun styleSelected(b: View, on: Boolean) {
        b.isSelected = on
        b.stateDescription = if (on) a.getString(R.string.selected) else null
    }

    /**
     * A rounded highlight that fills with the accent colour when the view is selected, with a
     * ripple for the press. [inset] keeps the highlight inside the 48dp touch target.
     */
    private fun pressable(radius: Float, inset: Int, selected: Boolean = true): Drawable {
        val fill = StateListDrawable().apply {
            if (selected) addState(intArrayOf(android.R.attr.state_selected), GradientDrawable().apply { cornerRadius = radius; setColor(color(R.color.kahie_accent)) })
            addState(intArrayOf(), GradientDrawable().apply { cornerRadius = radius; setColor(Color.TRANSPARENT) })
        }
        val mask = GradientDrawable().apply { cornerRadius = radius; setColor(Color.BLACK) }
        val ripple = (color(R.color.kahie_on_surface) and 0xFFFFFF) or 0x26000000
        return RippleDrawable(ColorStateList.valueOf(ripple), InsetDrawable(fill, inset), InsetDrawable(mask, inset))
    }

    /** Icon colour by state: normal, on the accent when selected, faded when disabled. */
    private fun iconTint(): ColorStateList {
        val faded = (color(R.color.kahie_on_surface) and 0xFFFFFF) or 0x59000000
        return ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf(android.R.attr.state_selected), intArrayOf()),
            intArrayOf(faded, color(R.color.kahie_on_accent), color(R.color.kahie_on_surface)),
        )
    }

    /** An image button that can show a small dot in the current ink colour (pen, highlighter). */
    private inner class ToolButton : ImageButton(a) {
        var dot: Int? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            val col = dot ?: return
            val cx = width - 13 * dp
            val cy = height - 13 * dp
            paint.style = Paint.Style.FILL
            paint.color = color(R.color.kahie_surface); c.drawCircle(cx, cy, 6.5f * dp, paint)
            paint.color = col; c.drawCircle(cx, cy, 4.5f * dp, paint)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = dp
            paint.color = (color(R.color.kahie_on_surface) and 0xFFFFFF) or 0x66000000; c.drawCircle(cx, cy, 5f * dp, paint)
        }
    }

    private fun iconButton(icon: Int, label: Int, w: Int = itemW, onClick: (View) -> Unit): ImageButton =
        configure(ImageButton(a), icon, label, w, onClick)

    private fun configure(b: ImageButton, icon: Int, label: Int, w: Int, onClick: (View) -> Unit): ImageButton = b.apply {
        setImageResource(icon)
        contentDescription = a.getString(label)
        tooltipText = a.getString(label)
        scaleType = android.widget.ImageView.ScaleType.CENTER
        imageTintList = iconTint()
        background = pressable(a.resources.getDimension(R.dimen.kahie_radius) + 2 * dp, (2 * dp).toInt())
        val h = dimen(R.dimen.kahie_touch)
        val m = if (side) dimen(R.dimen.kahie_space_xs) else 0
        layoutParams = LinearLayout.LayoutParams(w, h).apply { setMargins(m, m, m, m) }
        setOnClickListener { onClick(it) }
    }

    /** A tool button; tapping the selected pen or highlighter opens its style (simple mode). */
    private fun tool(t: InkView.Tool, icon: Int, label: Int, onSelect: (() -> Unit)? = null): View {
        val b = configure(ToolButton(), icon, label, itemW) { v ->
            val again = ink.tool == t
            if (onSelect != null) {
                onSelect()
            } else {
                ink.clearSelection()
                ink.tool = t
                if (again && !advanced && (t == InkView.Tool.PEN || t == InkView.Tool.HIGHLIGHTER)) showQuickStyle(v)
            }
            update()
            act.toolChosen(ink.tool)
        }
        toolButtons[t] = b
        return b
    }

    private fun ringSwatch(v: View, c: Int, selected: Boolean, name: Int) {
        (v.background as GradientDrawable).apply {
            setColor(c)
            setStroke(((if (selected) 3 else 1) * dp).toInt(), color(if (selected) R.color.kahie_accent else R.color.kahie_divider))
        }
        v.contentDescription = a.getString(name)
        v.isSelected = selected
        v.stateDescription = if (selected) a.getString(R.string.selected) else null
    }

    private fun swatch(i: Int, into: MutableList<Pair<Int, View>>, after: () -> Unit = {}): View {
        val v = View(a).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
            val size = dimen(R.dimen.kahie_swatch)
            // 30dp dot inside a 48dp touch target.
            val m = (dimen(R.dimen.kahie_touch) - size) / 2
            layoutParams = LinearLayout.LayoutParams(size, size).apply { setMargins(m / 2, m, m / 2, m) }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (ink.tool == InkView.Tool.HIGHLIGHTER) ink.highlighterColor = HIGHLIGHTER_COLORS[i]
                else { ink.penColor = PEN_COLORS[i]; if (ink.tool != InkView.Tool.PEN) ink.tool = InkView.Tool.PEN }
                update()
                act.toolChosen(ink.tool)
                after()
            }
        }
        into.add(i to v)
        return v
    }

    /**
     * A thickness preset ([EditingUi.widths] index): a dot of its size, ringed in the accent colour
     * when it is the preset in use. Picking it saves the preset (pen, highlighter and eraser together).
     */
    private fun widthButton(preset: Int, dotPx: Int, label: Int, into: MutableList<Pair<Int, View>>, after: () -> Unit = {}): View = View(a).apply {
        contentDescription = a.getString(label)
        tooltipText = a.getString(label)
        val size = dimen(R.dimen.kahie_touch)
        layoutParams = LinearLayout.LayoutParams(size, size)
        val dot = dotPx * dp
        val fg = color(R.color.kahie_on_surface)
        val ring = color(R.color.kahie_accent)
        val view = this
        background = object : Drawable() {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun draw(c: Canvas) {
                val cx = bounds.exactCenterX()
                val cy = bounds.exactCenterY()
                if (view.isSelected) {
                    paint.style = Paint.Style.STROKE; paint.strokeWidth = 2 * dp; paint.color = ring
                    c.drawCircle(cx, cy, minOf(bounds.width(), bounds.height()) / 2f - 5 * dp, paint)
                }
                paint.style = Paint.Style.FILL; paint.color = fg
                c.drawCircle(cx, cy, dot / 2, paint)
            }
            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(f: android.graphics.ColorFilter?) {}
            @Deprecated("Deprecated in Java")
            override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
        }
        isClickable = true
        isFocusable = true
        setOnClickListener {
            act.widthPreset(preset)
            update()
            after()
        }
        into.add(preset to this)
    }

    /**
     * Actions on the current selection as a floating pill (duplicate, delete, more), so they are one
     * tap away instead of behind *More → Selection*. The activity shows it while something is selected.
     */
    fun selectionBar(duplicate: () -> Unit, delete: () -> Unit, more: () -> Unit): View {
        val w = dimen(R.dimen.kahie_touch)
        return LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val p = (4 * dp).toInt()
            setPadding(p, p, p, p)
            background = GradientDrawable().apply {
                cornerRadius = 28 * dp
                setColor(color(R.color.kahie_surface))
                setStroke(dp.toInt(), color(R.color.kahie_divider))
            }
            elevation = 6 * dp
            contentDescription = a.getString(R.string.selection_actions)
            addView(iconButton(R.drawable.ic_copy, R.string.duplicate, w) { duplicate() })
            addView(iconButton(R.drawable.ic_trash, R.string.delete, w) { delete() }.apply {
                imageTintList = ColorStateList.valueOf(color(R.color.kahie_error))
            })
            addView(iconButton(R.drawable.ic_more, R.string.more, w) { more() })
            visibility = View.GONE
        }
    }

    private fun textButton(label: Int, onClick: () -> Unit) = TextView(a).apply {
        text = a.getString(label)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, a.resources.getDimension(R.dimen.kahie_text_label))
        setTextColor(color(R.color.kahie_on_surface))
        gravity = Gravity.CENTER
        val p = dimen(R.dimen.kahie_space_m)
        setPadding(p, 0, p, 0)
        minHeight = dimen(R.dimen.kahie_touch)
        minWidth = dimen(R.dimen.kahie_touch)
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun divider() = View(a).apply {
        setBackgroundColor(color(R.color.kahie_divider))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val len = dimen(R.dimen.kahie_divider_len)
        val m = dimen(R.dimen.kahie_space_m)
        layoutParams = if (side) {
            LinearLayout.LayoutParams(len, dp.toInt()).apply { setMargins(0, m, 0, m) }
        } else {
            LinearLayout.LayoutParams(dp.toInt(), len).apply { setMargins(m, 0, m, 0) }
        }
    }
}
