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
        val pdfSelect: () -> Unit,
        val tutorials: () -> Unit,
        val settings: () -> Unit,
        val report: () -> Unit,
        val syncStatus: () -> Unit,
        /** Lasso selection (P1-14), tool options: pencil, brush, eraser modes (P1-10/11), search (P1-32). */
        val lasso: () -> Unit = {},
        val toolOptions: () -> Unit = {},
        val search: () -> Unit = {},
        /** Virtual instruments (E2.10). */
        val instruments: () -> Unit = {},
        /** Layers dialog (E2.11). */
        val layers: () -> Unit = {},
        /** One of [EditingUi.widths] chosen on the bar (index); saved as the width preset. */
        val widthPreset: (Int) -> Unit = {},
        /** The width preset in use, to mark its button. */
        val currentWidthPreset: () -> Int = { -1 },
        /** Show or hide the page panel (wide screens), or open the page list. */
        val togglePanel: () -> Unit = {},
        /** Focus mode: hide the bars and keep only a small floating pill of tools. */
        val focus: () -> Unit = {},
    )

    companion object {
        const val PREF_MODE = "uiMode"            // "simple" | "advanced"
        const val PREF_POSITION = "toolbarPosition" // "top" | "side"
        const val PREF_LEFT_HANDED = "leftHanded"
        /** Thin, medium and thick on the bar: indices into [EditingUi.widths] (0.6, 1.0, 1.6). */
        private val BAR_WIDTHS = listOf(Triple(1, 7, R.string.width_thin), Triple(2, 11, R.string.width_medium), Triple(3, 16, R.string.width_thick))
        const val PREF_PRESSURE = "pressure"
        const val OPAQUE = 0xFF shl 24
        /** Page units per millimetre (A4 is 794 units across 210 mm). */
        const val UNITS_PER_MM = 794.0 / 210.0
        val PEN_FAMILY = setOf(InkView.Tool.PEN, InkView.Tool.PENCIL, InkView.Tool.BRUSH)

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
        panelBtn = null
        ink.pressure = prefs.getBoolean(PREF_PRESSURE, true)
        if (!side && !advanced) return buildTopBar()
        val touch = dimen(R.dimen.kahie_touch)
        val m = dimen(R.dimen.kahie_space_m)
        val dividerSpace = (2 * m + dp).toInt()
        itemW = if (side || advanced) touch
        else ((a.resources.displayMetrics.widthPixels - 2 * m - dividerSpace) / 7).coerceIn((36 * dp).toInt(), (52 * dp).toInt())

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
            if (wide && !side) tools += panelButton()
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
            tools += iconButton(R.drawable.ic_focus, R.string.focus_mode) { act.focus() }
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

    // ---------- focus mode ----------

    private val focusTools = HashMap<InkView.Tool, View>()
    private var focusUndo: View? = null
    private var focusRedo: View? = null

    /**
     * Focus mode's floating pill: pen, highlighter, eraser, lasso, undo, redo and the button that
     * brings the bars back. The activity shows it in the top corner on the free hand's side while
     * everything else is hidden. Tapping the selected pen, highlighter or eraser opens its settings,
     * as on the bar.
     */
    fun focusPill(exit: () -> Unit): View {
        // 44 dp buttons (48 dp tall) keep all seven on a 360 dp phone.
        val w = (44 * dp).toInt()
        focusTools.clear()
        val pill = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val p = (4 * dp).toInt()
            setPadding(p, p, p, p)
            background = GradientDrawable().apply {
                cornerRadius = 28 * dp
                setColor(color(R.color.kahie_surface_raised))
                setStroke(dp.toInt(), color(R.color.kahie_divider))
            }
            elevation = 8 * dp
            contentDescription = a.getString(R.string.focus_tools)
        }
        fun focusTool(t: InkView.Tool, icon: Int, label: Int, onSelect: (() -> Unit)? = null) {
            val b = configure(ToolButton(), icon, label, w) { v ->
                val again = ink.tool == t || (t == InkView.Tool.PEN && ink.tool in PEN_FAMILY)
                if (onSelect != null) onSelect() else {
                    ink.clearSelection()
                    if (!again) ink.tool = if (t == InkView.Tool.PEN) lastNib else t
                    else if (t != InkView.Tool.SELECT) showToolSettings(v)
                }
                Ui.pop(v)
                update()
                act.toolChosen(ink.tool)
            }
            focusTools[t] = b
            pill.addView(b)
        }
        focusTool(InkView.Tool.PEN, R.drawable.ic_pen, R.string.pen)
        focusTool(InkView.Tool.HIGHLIGHTER, R.drawable.ic_highlighter, R.string.highlighter)
        focusTool(InkView.Tool.ERASER, R.drawable.ic_eraser, R.string.eraser)
        focusTool(InkView.Tool.SELECT, R.drawable.ic_select, R.string.lasso_tool) { act.lasso() }
        pill.addView(View(a).apply {
            setBackgroundColor(color(R.color.kahie_divider))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp.toInt().coerceAtLeast(1), (24 * dp).toInt()).apply { setMargins((4 * dp).toInt(), 0, (4 * dp).toInt(), 0) })
        focusUndo = iconButton(R.drawable.ic_undo, R.string.undo, w) { act.undo() }.also { it.isEnabled = undoBtn.isEnabled; pill.addView(it) }
        focusRedo = iconButton(R.drawable.ic_redo, R.string.redo, w) { act.redo() }.also { it.isEnabled = redoBtn.isEnabled; pill.addView(it) }
        pill.addView(iconButton(R.drawable.ic_focus_exit, R.string.focus_exit, w) { exit() })
        if (leftHanded) {
            val kids = (0 until pill.childCount).map { pill.getChildAt(it) }.reversed()
            pill.removeAllViews()
            kids.forEach { pill.addView(it) }
        }
        update()
        return pill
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
        if (!soft) nav += iconButton(R.drawable.ic_plus, R.string.add_page, w) { act.addPage() }.apply {
            imageTintList = ColorStateList.valueOf(color(R.color.kahie_accent))
        }
        // Mirror the page number into the app bar's subtitle, and tell the page panel.
        pageLabel.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) {
                val parts = e.toString().split("/").map { it.trim().toIntOrNull() }
                subtitleView?.text = if (parts.size == 2 && parts[0] != null && parts[1] != null) a.getString(R.string.page_of, parts[0]!!, parts[1]!!) else e.toString()
                onPageChanged?.invoke()
            }
        })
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
                setColor(color(R.color.kahie_surface_raised))
                setStroke(dp.toInt(), color(R.color.kahie_divider))
            }
            elevation = 6 * dp
        }
        for (v in navItems) pill.addView(v)
        return pill
    }

    /** Refresh selected states, swatch rings and undo/redo. */
    fun update() {
        for ((t, b) in toolButtons) styleSelected(b, t == ink.tool || (t == InkView.Tool.PEN && ink.tool in PEN_FAMILY))
        for ((t, b) in focusTools) {
            styleSelected(b, t == ink.tool || (t == InkView.Tool.PEN && ink.tool in PEN_FAMILY))
            if (t == InkView.Tool.PEN) { (b as? ToolButton)?.let { it.dot = ink.penColor or OPAQUE; it.invalidate() } }
            if (t == InkView.Tool.HIGHLIGHTER) { (b as? ToolButton)?.let { it.dot = ink.highlighterColor or OPAQUE; it.invalidate() } }
        }
        if (ink.tool in PEN_FAMILY) lastNib = ink.tool
        refreshPalette()
        val preset = act.currentWidthPreset()
        for ((i, v) in widthViews) { styleSelected(v, i == preset); v.invalidate() }
        for ((i, v) in ctxWidths) { v.isSelected = i == preset; v.stateDescription = if (i == preset) a.getString(R.string.selected) else null; v.invalidate() }
        val hl = ink.tool == InkView.Tool.HIGHLIGHTER
        val palette = if (hl) HIGHLIGHTER_COLORS else PEN_COLORS
        val names = if (hl) HIGHLIGHTER_COLOR_NAMES else PEN_COLOR_NAMES
        val current = if (hl) ink.highlighterColor else ink.penColor
        for ((i, v) in swatches) ringSwatch(v, palette[i], palette[i] == current, names[i])
        shapesBtn?.let { styleSelected(it, ink.autoShapes) }
        // The pen and highlighter buttons carry a dot in their current colour.
        if (!soft) {
            (toolButtons[InkView.Tool.PEN] as? ToolButton)?.let { it.dot = ink.penColor or OPAQUE; it.invalidate() }
            (toolButtons[InkView.Tool.HIGHLIGHTER] as? ToolButton)?.let { it.dot = ink.highlighterColor or OPAQUE; it.invalidate() }
        }
    }

    fun updateHistory(canUndo: Boolean, canRedo: Boolean) {
        undoBtn.isEnabled = canUndo
        redoBtn.isEnabled = canRedo
        focusUndo?.isEnabled = canUndo
        focusRedo?.isEnabled = canRedo
    }

    // ---------- top bar (simple mode): app bar + tool row ----------

    /** The two-row top bar of simple mode: soft (tinted) selection instead of a filled square. */
    private val soft get() = !side && !advanced
    private val wide get() = a.resources.configuration.screenWidthDp >= 600
    private var titleView: TextView? = null
    private var subtitleView: TextView? = null
    private var paletteRow: LinearLayout? = null
    private var paletteKey = ""
    private var lastNib = InkView.Tool.PEN
    /** Called when the page shown changes (number or count): the activity refreshes its page panel. */
    var onPageChanged: (() -> Unit)? = null

    /** The notebook's name, at the top left. */
    fun setTitle(title: String) {
        titleView?.text = title.ifBlank { a.getString(R.string.untitled) }
    }

    /**
     * Simple mode's top bar. On a wide screen (900 dp and more, a tablet held sideways) it is one
     * slim row: back and the notebook's name on the left, the tools and the current tool's colours
     * and thicknesses in the middle, history and actions on the right. Narrower screens keep two
     * rows (app bar, then the tools centred under it).
     *
     * Tools: text, pen, highlighter, eraser, lasso, then for the current tool its colours (with
     * "more colours") and three thicknesses (the eraser shows its three sizes), so any change is
     * one tap. Tapping the selected pen, highlighter or eraser opens its full settings.
     */
    private fun buildTopBar(): View {
        itemW = (44 * dp).toInt()
        val s = dimen(R.dimen.kahie_space_s)
        val m = dimen(R.dimen.kahie_space_m)
        val oneRow = a.resources.configuration.screenWidthDp >= 900
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.kahie_surface))
            elevation = 2 * dp
        }
        undoBtn = iconButton(R.drawable.ic_undo, R.string.undo) { act.undo() }
        redoBtn = iconButton(R.drawable.ic_redo, R.string.redo) { act.redo() }

        val back = iconButton(R.drawable.ic_back, R.string.back_notebooks) { act.notebooks() }
        val titles = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(m, 0, m, 0)
            minimumHeight = dimen(R.dimen.kahie_touch)
            isClickable = true
            isFocusable = true
            background = pressable(12 * dp, (2 * dp).toInt(), selected = false)
            setOnClickListener { act.pages() }
        }
        titleView = TextView(a).apply {
            textSize = 16f
            typeface = Ui.MEDIUM
            setTextColor(color(R.color.kahie_on_surface))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            text = a.getString(R.string.untitled)
        }
        subtitleView = TextView(a).apply {
            textSize = 12f
            setTextColor(color(R.color.kahie_on_surface_muted))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        titles.addView(titleView)
        titles.addView(subtitleView)

        val right = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        if (wide) right.addView(panelButton())
        right.addView(undoBtn)
        right.addView(redoBtn)
        if (!oneRow) right.addView(iconButton(R.drawable.ic_plus, R.string.add_page) { act.addPage() })
        if (wide) right.addView(iconButton(R.drawable.ic_search, R.string.search) { act.search() })
        right.addView(iconButton(R.drawable.ic_focus, R.string.focus_mode) { act.focus() })
        right.addView(iconButton(R.drawable.ic_more, R.string.more) { showMore(it) })

        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(m, 0, m, 0)
        }
        row.addView(tool(InkView.Tool.TEXT, R.drawable.ic_keyboard, R.string.text_tool) { act.textTool() })
        row.addView(tool(InkView.Tool.PEN, R.drawable.ic_pen, R.string.pen))
        row.addView(tool(InkView.Tool.HIGHLIGHTER, R.drawable.ic_highlighter, R.string.highlighter))
        row.addView(tool(InkView.Tool.ERASER, R.drawable.ic_eraser, R.string.eraser))
        row.addView(tool(InkView.Tool.SELECT, R.drawable.ic_select, R.string.lasso_tool) { act.lasso() })
        row.addView(divider())
        paletteRow = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        paletteKey = ""
        row.addView(paletteRow)
        // Scrolls only when it does not fit; the faded edge shows there is more.
        val tools = HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength((32 * dp).toInt())
            isFillViewport = true
            // No layout gravity on the row: a centred child wider than the view would lose its start.
            // fillViewport plus the row's own centre gravity centres it only when it fits.
            addView(row, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        if (oneRow) {
            val line = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(s, s, s, s)
            }
            line.addView(back)
            titles.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            titleView?.maxWidth = (220 * dp).toInt()
            subtitleView?.maxWidth = (220 * dp).toInt()
            line.addView(titles)
            line.addView(tools, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            line.addView(right)
            col.addView(line)
        } else {
            val app = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(s, s, s, 0)
            }
            app.addView(back)
            app.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            app.addView(right)
            col.addView(app)
            col.addView(tools, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = s })
        }
        col.addView(View(a).apply { setBackgroundColor(color(R.color.kahie_divider)) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp.toInt().coerceAtLeast(1)))

        navItems = navViews()
        update()
        return col
    }

    /** Page panel button (wide screens): shows or hides the page panel; highlighted while it shows. */
    private var panelBtn: View? = null
    private var panelShown = true
    private fun panelButton(): View =
        iconButton(R.drawable.ic_panel, R.string.page_panel) { act.togglePanel() }.also { panelBtn = it; it.isSelected = panelShown }

    /** Called when the page panel is shown or hidden, so the button shows its state. */
    fun setPanelShown(shown: Boolean) {
        panelShown = shown
        panelBtn?.isSelected = shown
        panelBtn?.stateDescription = a.getString(if (shown) R.string.panel_shown else R.string.panel_hidden)
    }

    private fun recentKey(hl: Boolean) = if (hl) "recentHighlighterColors" else "recentPenColors"

    private fun recentColors(hl: Boolean): List<Int> =
        prefs.getString(recentKey(hl), "")!!.split(",").mapNotNull { it.toIntOrNull() }

    private fun addRecent(hl: Boolean, c: Int) {
        val list = (listOf(c) + recentColors(hl).filter { it != c }).take(3)
        prefs.edit().putString(recentKey(hl), list.joinToString(",")).apply()
    }

    /** The swatches of the current tool (pen colours, or highlighter colours), rebuilt when they change. */
    private fun refreshPalette() {
        val row = paletteRow ?: return
        val hl = ink.tool == InkView.Tool.HIGHLIGHTER
        val base = if (hl) HIGHLIGHTER_COLORS else PEN_COLORS
        val names = if (hl) HIGHLIGHTER_COLOR_NAMES else PEN_COLOR_NAMES
        val current = (if (hl) ink.highlighterColor else ink.penColor) or OPAQUE
        val colors = LinkedHashSet<Int>().apply {
            base.forEach { add(it or OPAQUE) }
            recentColors(hl).forEach { add(it or OPAQUE) }
            add(current)
        }.toList()
        val eraser = ink.tool == InkView.Tool.ERASER
        val key = "$hl|$eraser|${colors.joinToString(",")}|$current"
        if (key == paletteKey) return
        paletteKey = key
        row.removeAllViews()
        ctxWidths.clear()
        // The eraser has no colour: only its three sizes. Pen and highlighter: colours, then sizes.
        if (eraser) {
            for ((preset, dot, label) in BAR_WIDTHS) row.addView(widthButton(preset, dot, label, ctxWidths))
            val presetNow = act.currentWidthPreset()
            for ((i, v) in ctxWidths) v.isSelected = i == presetNow
            return
        }
        for (c in colors) {
            val i = base.indexOfFirst { (it or OPAQUE) == c }
            val name = if (i >= 0) a.getString(names[i]) else a.getString(R.string.color) + " #%06X".format(c and 0xFFFFFF)
            row.addView(SwatchView(c, c == current, name).apply { setOnClickListener { chooseColor(c, hl) } })
        }
        row.addView(iconButton(R.drawable.ic_plus, R.string.more_colors, (44 * dp).toInt()) {
            val palette = if (hl) EditingUi.highlighterPalette else EditingUi.penPalette
            EditingUi.pickColor(a, palette, R.string.more_colors, allowDefault = false) { c ->
                if (c != null) { addRecent(hl, c or OPAQUE); chooseColor(c or OPAQUE, hl) }
            }
        })
        row.addView(divider())
        for ((preset, dot, label) in BAR_WIDTHS) row.addView(widthButton(preset, dot, label, ctxWidths))
        val presetNow = act.currentWidthPreset()
        for ((i, v) in ctxWidths) v.isSelected = i == presetNow
    }

    /** The thickness buttons beside the palette (simple mode); rebuilt with it. */
    private val ctxWidths = ArrayList<Pair<Int, View>>()

    private fun chooseColor(c: Int, hl: Boolean) {
        if (hl) ink.highlighterColor = c
        else {
            ink.penColor = c
            if (ink.tool !in PEN_FAMILY) { ink.clearSelection(); ink.tool = lastNib }
        }
        update()
        act.toolChosen(ink.tool)
    }

    /** A colour dot; the selected one carries a check mark. */
    private inner class SwatchView(private val c: Int, sel: Boolean, name: String) : View(a) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val check = android.graphics.Path()
        init {
            isSelected = sel
            contentDescription = name
            tooltipText = name
            stateDescription = if (sel) a.getString(R.string.selected) else null
            isClickable = true
            isFocusable = true
            background = pressable(22 * dp, (2 * dp).toInt(), selected = false)
            layoutParams = LinearLayout.LayoutParams((40 * dp).toInt(), dimen(R.dimen.kahie_touch))
        }
        override fun onDraw(cv: Canvas) {
            super.onDraw(cv)
            val cx = width / 2f
            val cy = height / 2f
            val r = 13 * dp
            paint.style = Paint.Style.FILL
            paint.color = c
            cv.drawCircle(cx, cy, r, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp
            paint.color = color(R.color.kahie_divider)
            cv.drawCircle(cx, cy, r, paint)
            if (isSelected) {
                paint.strokeWidth = 2.4f * dp
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeJoin = Paint.Join.ROUND
                paint.color = if (Color.luminance(c) > 0.5f) 0xFF1D1D1F.toInt() else Color.WHITE
                check.reset()
                check.moveTo(cx - 5.5f * dp, cy + 0.5f * dp)
                check.lineTo(cx - 1.5f * dp, cy + 4.5f * dp)
                check.lineTo(cx + 6f * dp, cy - 4f * dp)
                cv.drawPath(check, paint)
            }
        }
    }

    /**
     * Settings of the selected pen, highlighter or eraser, under its button: the nib (pen, pencil,
     * brush), a live preview of the stroke, the width in millimetres, and pressure on or off.
     */
    private fun showToolSettings(anchor: View) {
        val pad = (16 * dp).toInt()
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (12 * dp).toInt(), pad, pad)
            background = GradientDrawable().apply {
                cornerRadius = 16 * dp
                setColor(color(R.color.kahie_surface_raised))
                setStroke(dp.toInt(), color(R.color.kahie_divider))
            }
            elevation = 10 * dp
        }
        val popup = PopupWindow(box, (300 * dp).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT, true)
        popup.animationStyle = R.style.Kahie_Animation_Popup
        popup.setOnDismissListener { update() }
        val penFamily = ink.tool in PEN_FAMILY
        val eraser = ink.tool == InkView.Tool.ERASER
        val preview = StrokePreview()

        if (penFamily) {
            val nibs = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            val chips = ArrayList<Pair<InkView.Tool, TextView>>()
            fun paintChips() = chips.forEach { (t, v) ->
                val on = ink.tool == t
                v.isSelected = on
                v.setTextColor(color(if (on) R.color.kahie_accent else R.color.kahie_on_surface))
                v.typeface = if (on) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
                v.stateDescription = if (on) a.getString(R.string.selected) else null
            }
            for ((t, label) in listOf(InkView.Tool.PEN to R.string.pen, InkView.Tool.PENCIL to R.string.pencil, InkView.Tool.BRUSH to R.string.brush)) {
                val v = TextView(a).apply {
                    text = a.getString(label)
                    gravity = Gravity.CENTER
                    textSize = 14f
                    isClickable = true
                    isFocusable = true
                    background = pressable(10 * dp, (2 * dp).toInt())
                    setOnClickListener { ink.tool = t; lastNib = t; paintChips(); preview.invalidate(); act.toolChosen(t) }
                }
                chips += t to v
                nibs.addView(v, LinearLayout.LayoutParams(0, dimen(R.dimen.kahie_touch), 1f))
            }
            paintChips()
            box.addView(nibs)
        }

        if (!eraser) box.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (72 * dp).toInt()).apply { topMargin = (8 * dp).toInt() })

        // Width in millimetres: pen 0.1–3 mm, highlighter 1–12 mm, eraser 1–20 mm across.
        val (minMm, maxMm) = when {
            eraser -> 1.0 to 20.0
            ink.tool == InkView.Tool.HIGHLIGHTER -> 1.0 to 12.0
            else -> 0.1 to 3.0
        }
        fun currentMm() = when {
            eraser -> ink.eraserRadius * 2 / UNITS_PER_MM
            ink.tool == InkView.Tool.HIGHLIGHTER -> ink.highlighterWidth / UNITS_PER_MM
            else -> ink.penWidth / UNITS_PER_MM
        }
        val valueView = TextView(a).apply {
            textSize = 14f
            setTextColor(color(R.color.kahie_on_surface_muted))
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            minWidth = (64 * dp).toInt()
        }
        val steps = ((maxMm - minMm) * 10).toInt()
        val slider = SeekBar(a).apply {
            max = steps
            progress = ((currentMm() - minMm) * 10).toInt().coerceIn(0, steps)
            contentDescription = a.getString(if (eraser) R.string.style_eraser_size else if (ink.tool == InkView.Tool.HIGHLIGHTER) R.string.style_highlighter_width else R.string.style_pen_width)
            progressTintList = ColorStateList.valueOf(color(R.color.kahie_accent))
            thumbTintList = ColorStateList.valueOf(color(R.color.kahie_accent))
        }
        fun show(mm: Double) { valueView.text = "%.1f mm".format(mm) }
        show(currentMm())
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                val mm = minMm + p / 10.0
                when {
                    eraser -> ink.eraserRadius = mm * UNITS_PER_MM / 2
                    ink.tool == InkView.Tool.HIGHLIGHTER -> ink.highlighterWidth = mm * UNITS_PER_MM
                    else -> ink.penWidth = mm * UNITS_PER_MM
                }
                show(mm)
                sb.stateDescription = valueView.text
                preview.invalidate()
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
        val widthRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(slider, LinearLayout.LayoutParams(0, dimen(R.dimen.kahie_touch), 1f))
            addView(valueView)
        }
        box.addView(widthRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (4 * dp).toInt() })

        if (penFamily) {
            box.addView(android.widget.CheckBox(a).apply {
                text = a.getString(R.string.pressure)
                textSize = 15f
                setTextColor(color(R.color.kahie_on_surface))
                buttonTintList = ColorStateList.valueOf(color(R.color.kahie_accent))
                isChecked = ink.pressure
                minHeight = dimen(R.dimen.kahie_touch)
                setOnCheckedChangeListener { _, on ->
                    ink.pressure = on
                    prefs.edit().putBoolean(PREF_PRESSURE, on).apply()
                    preview.invalidate()
                }
            })
        }
        popup.showAsDropDown(anchor, 0, (4 * dp).toInt())
    }

    /** A wave drawn with the current tool, colour and width, on a strip of paper. */
    private inner class StrokePreview : View(a) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val paper = GradientDrawable().apply {
            cornerRadius = 8 * dp
            setColor(color(R.color.kahie_paper))
            setStroke(dp.toInt(), color(R.color.kahie_divider))
        }
        init { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        override fun onDraw(cv: Canvas) {
            paper.setBounds(0, 0, width, height)
            paper.draw(cv)
            val hl = ink.tool == InkView.Tool.HIGHLIGHTER
            // On screen, a page unit is about a third of a millimetre: draw at roughly 1:1 with the page at 100 %.
            val scale = a.resources.displayMetrics.xdpi / 25.4f / UNITS_PER_MM.toFloat()
            val base = ((if (hl) ink.highlighterWidth else ink.penWidth) * scale).toFloat().coerceAtLeast(1f)
            paint.style = Paint.Style.FILL
            paint.color = if (hl) (ink.highlighterColor and 0xFFFFFF) or 0x80000000.toInt() else ink.penColor or OPAQUE
            val left = 16 * dp
            val right = width - 16 * dp
            val mid = height / 2f
            val amp = height * 0.22f
            val n = 80
            var px = left
            var py = mid
            for (k in 1..n) {
                val t = k / n.toFloat()
                val x = left + (right - left) * t
                val y = mid - amp * kotlin.math.sin(t * 2 * Math.PI).toFloat()
                // Pressure: thin at the ends, full in the middle, as a pen stroke would be.
                val p = if (!ink.pressure || hl) 1f else when (ink.tool) {
                    InkView.Tool.BRUSH -> 0.25f + 1.2f * kotlin.math.sin(t * Math.PI).toFloat()
                    InkView.Tool.PENCIL -> 0.7f + 0.3f * kotlin.math.sin(t * Math.PI).toFloat()
                    else -> 0.55f + 0.6f * kotlin.math.sin(t * Math.PI).toFloat()
                }
                paint.strokeWidth = base * p
                paint.style = Paint.Style.STROKE
                paint.strokeCap = if (hl) Paint.Cap.SQUARE else Paint.Cap.ROUND
                cv.drawLine(px, py, x, y, paint)
                px = x
                py = y
            }
        }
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
                MoreItem(R.drawable.ic_focus, R.string.focus_mode, action = act.focus),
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
        tools += MoreItem(R.drawable.ic_m_layers, R.string.layers, action = act.layers)
        if (ink.doc?.pdfSource() != null) {
            tools += MoreItem(R.drawable.ic_m_cursor, R.string.pdf_select, action = act.pdfSelect)
            tools += MoreItem(R.drawable.ic_m_paper, R.string.pdf_text, action = act.pdfText)
        }
        groups += MoreGroup(R.string.more_tools, tools)
        val last = ArrayList<MoreItem>()
        last += MoreItem(R.drawable.ic_m_settings, R.string.settings, action = act.settings)
        last += MoreItem(R.drawable.ic_m_help, R.string.tutorials, action = act.tutorials)
        last += MoreItem(R.drawable.ic_m_help, R.string.report_problem, action = act.report)
        last += MoreItem(R.drawable.ic_trash, R.string.clear, danger = true, action = act.clear)
        groups += MoreGroup(null, last)

        val dialog = Dialog(a)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val sheet = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * dp).toInt()
            setPadding(p, (8 * dp).toInt(), p, p)
            background = GradientDrawable().apply {
                val r = 28 * dp
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setColor(color(R.color.kahie_surface_raised))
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
            attributes = attributes.apply { windowAnimations = R.style.Kahie_Animation_Sheet }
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
        background = pressable(16 * dp, 0, selected = false)
        val tint = color(if (item.danger) R.color.kahie_error else R.color.kahie_on_surface)
        // The icon sits in a soft rounded square, as on a phone's home screen.
        addView(ImageView(a).apply {
            setImageResource(item.icon)
            imageTintList = ColorStateList.valueOf(if (item.danger) tint else color(R.color.kahie_accent))
            scaleType = android.widget.ImageView.ScaleType.CENTER
            background = GradientDrawable().apply {
                cornerRadius = 14 * dp
                setColor(if (item.danger) (tint and 0xFFFFFF) or 0x1F000000 else color(R.color.kahie_accent_soft))
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams((48 * dp).toInt(), (44 * dp).toInt()))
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
        popup.animationStyle = R.style.Kahie_Animation_Popup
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
            val on = if (soft) (color(R.color.kahie_accent) and 0xFFFFFF) or 0x2E000000 else color(R.color.kahie_accent)
            if (selected) addState(intArrayOf(android.R.attr.state_selected), GradientDrawable().apply { cornerRadius = radius; setColor(on) })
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
            intArrayOf(faded, color(if (soft) R.color.kahie_accent else R.color.kahie_on_accent), color(R.color.kahie_on_surface)),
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
            val again = ink.tool == t || (t == InkView.Tool.PEN && ink.tool in PEN_FAMILY)
            if (onSelect != null) {
                onSelect()
            } else {
                ink.clearSelection()
                if (!again) ink.tool = if (t == InkView.Tool.PEN) lastNib else t
                if (again && !advanced && (t == InkView.Tool.PEN || t == InkView.Tool.HIGHLIGHTER || t == InkView.Tool.ERASER)) {
                    if (soft) showToolSettings(v) else if (t != InkView.Tool.ERASER) showQuickStyle(v)
                }
            }
            Ui.pop(v)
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
                setColor(color(R.color.kahie_surface_raised))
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
