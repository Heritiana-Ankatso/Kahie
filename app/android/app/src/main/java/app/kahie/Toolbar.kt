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
 * - **Simple mode** (default): the top bar ([buildTopBar]) shows every tool as an icon (pen,
 *   highlighter, eraser, lasso, text, maths, plot, insert, instruments), the current tool's four
 *   quick colours ([QuickColors]) with the colour wheel ([ColorPicker]), and three thicknesses.
 *   The page indicator (previous / page n of m / next / add a page) is navigation rather than a
 *   tool: it floats in the bottom corner of the page ([pageNav]). Tapping the selected pen,
 *   highlighter or eraser opens its settings; the rest is in the main menu, *More* ([showMore]).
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
        /** Optional modules (Modules.show). */
        val modules: () -> Unit = {},
        val syncStatus: () -> Unit,
        /** Lasso selection (P1-14), tool options: pencil, brush, eraser modes (P1-10/11), search (P1-32). */
        val lasso: () -> Unit = {},
        val toolOptions: () -> Unit = {},
        val search: () -> Unit = {},
        /** The shape tool: pick a shape to draw (2026-12-17). */
        val shapeTool: () -> Unit = {},
        /** Graph mode (the optional module "Graphs"): turn it on, or its menu when it is on. */
        val graphTool: () -> Unit = {},
        /** Virtual instruments (E2.10). */
        val instruments: () -> Unit = {},
        /** Layers dialog (E2.11). */
        val layers: () -> Unit = {},
        /** One of [EditingUi.widths] chosen on the bar (index), for the current tool only. */
        val widthPreset: (Int) -> Unit = {},
        /** The current tool's width preset, to mark its button (-1: an exact width). */
        val currentWidthPreset: () -> Int = { -1 },
        /** Show or hide the page panel (wide screens), or open the page list. */
        val togglePanel: () -> Unit = {},
        /** Focus mode: hide the bars and keep only a small floating pill of tools. */
        val focus: () -> Unit = {},
        /** Build the bars again (after *Customize toolbar*). */
        val relayout: () -> Unit = {},
        /** The notebook's new name, typed in place over the name at the top. */
        val rename: (String) -> Unit = {},
        /** Presenting (Kahie Extras): "laser", "curtain" or "timer". */
        val present: (String) -> Unit = {},
        /** System-bar full screen on or off. */
        val fullScreen: () -> Unit = {},
    )

    companion object {
        /** Height of a chip with its icon above its name (nib, eraser mode), in dp. */
        const val CHIP_H = 56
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

        /**
         * Width (dp) a one-row top bar needs: back and at least 120 dp of name; nine tools and two
         * dividers; four quick colours, the colour wheel, a divider and three thicknesses; six
         * actions; padding. Narrower screens get two rows.
         */
        const val ONE_ROW_DP = 44 + 120 + 9 * 44 + 2 * 17 + 4 * 40 + 44 + 17 + 3 * 40 + 6 * 44 + 24
        /** Width (dp) the tool row needs alone; below it the row scrolls and More lists the insert tools. */
        const val TOOL_ROW_DP = 9 * 44 + 2 * 17 + 4 * 40 + 44 + 17 + 3 * 40 + 16
    }

    private val quick = QuickColors(prefs)

    val advanced get() = prefs.getString(PREF_MODE, "simple") == "advanced"
    val side get() = prefs.getString(PREF_POSITION, "top") == "side"
    val leftHanded get() = prefs.getBoolean(PREF_LEFT_HANDED, false)

    private val dp = a.resources.displayMetrics.density
    private fun color(id: Int) = a.getColor(id)
    private fun dimen(id: Int) = a.resources.getDimensionPixelSize(id)

    private val toolButtons = HashMap<InkView.Tool, View>()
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
        shapesBtn = null
        panelBtn = null
        ink.pressure = prefs.getBoolean(PREF_PRESSURE, true)
        // The colours in use are among the quick colours (they may come from an older version).
        quick.ensure(false, ink.penColor)
        quick.ensure(true, ink.highlighterColor)
        paletteRow = null
        paletteKey = ""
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
            // Quick colours, the colour wheel and the thicknesses of the current tool.
            tools += LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }.also { paletteRow = it }
            tools += textButton(R.string.style) { showStyleEditor() }
            tools += divider()
            tools += undoBtn
            tools += redoBtn
            tools += divider()
            tools += tool(InkView.Tool.TEXT, R.drawable.ic_m_text, R.string.text_tool) { act.textTool() }
            tools += tool(InkView.Tool.MATH, R.drawable.ic_m_math, R.string.math_tool) { act.mathTool() }
            tools += tool(InkView.Tool.PLOT, R.drawable.ic_m_plot, R.string.plot_tool) { act.plotTool() }
            tools += tool(InkView.Tool.SHAPE, R.drawable.ic_s_triangle, R.string.shape_tool) { act.shapeTool() }
            tools += tool(InkView.Tool.GRAPH, R.drawable.ic_m_graph, R.string.graph_tool) { act.graphTool() }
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
            // Simple mode on the side rail: drawing tools | insert tools (as customized) | history | focus, more.
            tools += customTools(lasso = false)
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

    // ---------- quick toolbox ----------

    /** The floating quick toolbox ([QuickToolbox]), once [quickToolbox] made it. */
    var quickBox: QuickToolbox? = null
        private set

    /**
     * The quick toolbox, built on the bar's own buttons and actions. Tools of an optional module
     * that is not installed must not appear: [QuickToolbox.Host.available] is where that check goes.
     */
    fun quickToolbox(store: QuickToolStore): QuickToolbox {
        val box = QuickToolbox(a, store, object : QuickToolbox.Host {
            override fun look(t: QuickTool) = quickLook(t)
            override fun active(t: QuickTool) = when (t) {
                QuickTool.PEN -> ink.tool in PEN_FAMILY
                QuickTool.SHAPES -> ink.autoShapes
                else -> quickCurrent() == t
            }
            override fun dot(t: QuickTool) = when (t) {
                QuickTool.PEN -> ink.penColor or OPAQUE
                QuickTool.HIGHLIGHTER -> ink.highlighterColor or OPAQUE
                else -> null
            }
            override fun choose(t: QuickTool, anchor: View) = quickChoose(t, anchor)
            override fun current() = quickCurrent()
            override fun configure(b: ImageButton, icon: Int, label: Int, onClick: (View) -> Unit) {
                configure(b, icon, label, (44 * dp).toInt(), onClick)
            }
            override fun styleSelected(b: View, on: Boolean) = this@Toolbar.styleSelected(b, on)
            override val leftHanded get() = this@Toolbar.leftHanded
        })
        quickBox = box
        return box
    }

    /** Icon and spoken name of a quick toolbox tool. */
    private fun quickLook(t: QuickTool): Pair<Int, Int> = when (t) {
        QuickTool.PEN -> R.drawable.ic_pen to R.string.pen
        QuickTool.HIGHLIGHTER -> R.drawable.ic_highlighter to R.string.highlighter
        QuickTool.ERASER -> R.drawable.ic_eraser to R.string.eraser
        QuickTool.LASSO -> R.drawable.ic_select to R.string.lasso_tool
        QuickTool.SELECT -> R.drawable.ic_m_cursor to R.string.select_tool
        QuickTool.TEXT -> R.drawable.ic_m_text to R.string.text_tool
        QuickTool.MATH -> R.drawable.ic_m_math to R.string.math_tool
        QuickTool.PLOT -> R.drawable.ic_m_plot to R.string.plot_tool
        QuickTool.IMAGE -> R.drawable.ic_m_image to R.string.insert
        QuickTool.INSTRUMENTS -> R.drawable.ic_m_ruler to R.string.instruments
        QuickTool.SHAPES -> R.drawable.ic_m_shapes to R.string.shapes_title
        QuickTool.SHAPE -> R.drawable.ic_s_triangle to R.string.shape_tool
        QuickTool.GRAPH -> R.drawable.ic_m_graph to R.string.graph_tool
        QuickTool.LAYERS -> R.drawable.ic_m_layers to R.string.layers
        QuickTool.PAPER -> R.drawable.ic_m_paper to R.string.paper
    }

    /** The page tool in use, as a quick toolbox tool. */
    private fun quickCurrent(): QuickTool? = when (ink.tool) {
        InkView.Tool.PEN, InkView.Tool.PENCIL, InkView.Tool.BRUSH -> QuickTool.PEN
        InkView.Tool.HIGHLIGHTER -> QuickTool.HIGHLIGHTER
        InkView.Tool.ERASER -> QuickTool.ERASER
        InkView.Tool.SELECT -> if (ink.lasso) QuickTool.LASSO else QuickTool.SELECT
        InkView.Tool.TEXT -> QuickTool.TEXT
        InkView.Tool.MATH -> QuickTool.MATH
        InkView.Tool.PLOT -> QuickTool.PLOT
        InkView.Tool.SHAPE -> QuickTool.SHAPE
        InkView.Tool.GRAPH -> QuickTool.GRAPH
    }

    /** A tap in the quick toolbox: as on the bar (the selected pen, highlighter or eraser opens its settings). */
    private fun quickChoose(t: QuickTool, v: View) {
        when (t) {
            QuickTool.PEN, QuickTool.HIGHLIGHTER, QuickTool.ERASER -> {
                val tool = when (t) { QuickTool.PEN -> InkView.Tool.PEN; QuickTool.HIGHLIGHTER -> InkView.Tool.HIGHLIGHTER; else -> InkView.Tool.ERASER }
                val again = ink.tool == tool || (tool == InkView.Tool.PEN && ink.tool in PEN_FAMILY)
                ink.clearSelection()
                if (!again) ink.tool = if (tool == InkView.Tool.PEN) lastNib else tool else showToolSettings(v)
            }
            QuickTool.LASSO -> act.lasso()
            QuickTool.SELECT -> act.selectTool()
            QuickTool.TEXT -> act.textTool()
            QuickTool.MATH -> act.mathTool()
            QuickTool.PLOT -> act.plotTool()
            QuickTool.IMAGE -> act.image()
            QuickTool.INSTRUMENTS -> act.instruments()
            QuickTool.SHAPES -> act.toggleShapes()
            QuickTool.SHAPE -> act.shapeTool()
            QuickTool.GRAPH -> act.graphTool()
            QuickTool.LAYERS -> act.layers()
            QuickTool.PAPER -> act.paper()
        }
        update()
        act.toolChosen(ink.tool)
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
        for ((i, v) in ctxWidths) { v.isSelected = i == preset; v.stateDescription = if (i == preset) a.getString(R.string.selected) else null; v.invalidate() }
        shapesBtn?.let { styleSelected(it, ink.autoShapes) }
        // The pen and highlighter buttons carry a dot in their current colour.
        if (!soft) {
            (toolButtons[InkView.Tool.PEN] as? ToolButton)?.let { it.dot = ink.penColor or OPAQUE; it.invalidate() }
            (toolButtons[InkView.Tool.HIGHLIGHTER] as? ToolButton)?.let { it.dot = ink.highlighterColor or OPAQUE; it.invalidate() }
        }
        // The quick toolbox shows the tool in use and learns from every change of tool.
        quickBox?.refresh()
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
    /** The field that takes the name's place while it is being renamed ([startRename]). */
    private var titleEdit: TitleField? = null
    /** The notebook's name as set (blank for an untitled notebook; [titleView] then shows "Untitled"). */
    private var currentTitle = ""
    private var paletteRow: LinearLayout? = null
    private var paletteKey = ""
    private var lastNib = InkView.Tool.PEN
    /** Called when the page shown changes (number or count): the activity refreshes its page panel. */
    var onPageChanged: (() -> Unit)? = null

    /** The notebook's name, at the top left. */
    fun setTitle(title: String) {
        currentTitle = title
        titleView?.text = title.ifBlank { a.getString(R.string.untitled) }
    }

    /** The name at the top is being edited in place. */
    val renaming get() = titleEdit?.visibility == View.VISIBLE

    /** The field over the name, while [renaming] (the activity ends the edit on a tap elsewhere). */
    val renameField: View? get() = titleEdit?.takeIf { renaming }

    /**
     * Rename in place, as in other apps: the name becomes a field with its text selected and the
     * keyboard opens. Done, Enter or a tap elsewhere keeps the new name ([finishRename]); Back
     * keeps the old one. An empty name keeps the old one too.
     */
    fun startRename() {
        val field = titleEdit ?: return
        val shown = titleView ?: return
        if (renaming) return
        field.setText(currentTitle)
        field.minWidth = shown.width
        shown.visibility = View.GONE
        field.visibility = View.VISIBLE
        field.requestFocus()
        field.selectAll()
        field.post {
            (a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .showSoftInput(field, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
    }

    /** End the in-place rename: `keep` saves the typed name (when it is not empty and changed). */
    fun finishRename(keep: Boolean = true) {
        val field = titleEdit ?: return
        if (!renaming) return
        val typed = field.text.toString().trim().replace(Regex("\\s+"), " ")
        field.visibility = View.GONE
        titleView?.visibility = View.VISIBLE
        (a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
            .hideSoftInputFromWindow(field.windowToken, 0)
        field.clearFocus()
        if (keep && typed.isNotEmpty() && typed != currentTitle) {
            setTitle(typed)
            act.rename(typed)
            titleView?.announceForAccessibility(typed)
        }
    }

    /** The rename field: Back while the keyboard is open cancels instead of only closing the keyboard. */
    private inner class TitleField : android.widget.EditText(a) {
        override fun onKeyPreIme(keyCode: Int, event: android.view.KeyEvent?): Boolean {
            if (keyCode == android.view.KeyEvent.KEYCODE_BACK && event?.action == android.view.KeyEvent.ACTION_UP && renaming) {
                finishRename(keep = false)
                return true
            }
            return super.onKeyPreIme(keyCode, event)
        }
    }

    /**
     * Simple mode's top bar. On a wide screen ([ONE_ROW_DP] and more, a tablet held sideways) it is one
     * slim row: back and the notebook's name on the left, the tools and the current tool's colours
     * and thicknesses in the middle, history and actions on the right. Narrower screens keep two
     * rows (app bar, then the tools centred under it).
     *
     * Tools: pen, highlighter, eraser, lasso, text, maths, plot, insert and instruments, then for
     * the current tool its four quick colours, the colour wheel and three thicknesses (the eraser
     * shows its three sizes), so any change is one tap. Tapping the selected pen, highlighter or
     * eraser opens its full settings.
     */
    private fun buildTopBar(): View {
        itemW = (44 * dp).toInt()
        val s = dimen(R.dimen.kahie_space_s)
        val m = dimen(R.dimen.kahie_space_m)
        val oneRow = a.resources.configuration.screenWidthDp >= ONE_ROW_DP
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.kahie_surface))
            elevation = 2 * dp
        }
        undoBtn = iconButton(R.drawable.ic_undo, R.string.undo) { act.undo() }
        redoBtn = iconButton(R.drawable.ic_redo, R.string.redo) { act.redo() }

        val back = iconButton(R.drawable.ic_back, R.string.back_notebooks) { act.notebooks() }
        // The name and, under it, the page number. Tapping the name renames the notebook in
        // place; tapping the page number opens the pages.
        val titles = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(m - s, 0, m - s, 0)
            minimumHeight = dimen(R.dimen.kahie_touch)
        }
        val half = dimen(R.dimen.kahie_touch) / 2
        titleView = TextView(a).apply {
            textSize = 16f
            typeface = Ui.MEDIUM
            setTextColor(color(R.color.kahie_on_surface))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            text = a.getString(R.string.untitled)
            gravity = Gravity.CENTER_VERTICAL
            minHeight = half + half / 4
            setPadding(s, 0, s, 0)
            isClickable = true
            isFocusable = true
            background = pressable(8 * dp, 0, selected = false)
            tooltipText = a.getString(R.string.rename_notebook_hint)
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                        android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, a.getString(R.string.rename)))
                }
            }
            setOnClickListener { startRename() }
        }
        titleEdit = TitleField().apply {
            textSize = 16f
            typeface = Ui.MEDIUM
            setTextColor(color(R.color.kahie_on_surface))
            hint = a.getString(R.string.untitled)
            isSingleLine = true
            maxLines = 1
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE or android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
            minHeight = half + half / 4
            setPadding(s, 0, s, 0)
            // A tinted box with an accent outline shows the name can be typed in.
            background = GradientDrawable().apply {
                cornerRadius = 8 * dp
                setColor((color(R.color.kahie_accent) and 0xFFFFFF) or 0x1F000000)
                setStroke((1.5f * dp).toInt().coerceAtLeast(1), color(R.color.kahie_accent))
            }
            contentDescription = a.getString(R.string.rename)
            visibility = View.GONE
            setOnEditorActionListener { _, id, ev ->
                val enter = ev != null && ev.keyCode == android.view.KeyEvent.KEYCODE_ENTER && ev.action == android.view.KeyEvent.ACTION_DOWN
                if (id == android.view.inputmethod.EditorInfo.IME_ACTION_DONE || enter) { finishRename(); true } else false
            }
            setOnFocusChangeListener { _, has -> if (!has) finishRename() }
        }
        subtitleView = TextView(a).apply {
            textSize = 12f
            setTextColor(color(R.color.kahie_on_surface_muted))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            minHeight = half - half / 4
            setPadding(s, 0, s, 0)
            isClickable = true
            isFocusable = true
            background = pressable(8 * dp, 0, selected = false)
            tooltipText = a.getString(R.string.pages)
            setOnClickListener { act.pages() }
        }
        titles.addView(titleView)
        titles.addView(titleEdit)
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
        // Every tool is an icon on the bar, in the order and choice of *Customize toolbar*:
        // drawing tools, then what goes on the page (a divider where one kind ends).
        for (v in customTools(lasso = true)) row.addView(v)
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
            titleEdit?.maxWidth = (260 * dp).toInt()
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

    /** The simple bar's tools as saved by *Customize toolbar* ([ToolbarLayout]). */
    private val barLayout get() = ToolbarLayout.parse(prefs.getString(ToolbarLayout.PREF, null))

    /** Icon and spoken name of a bar tool ([lasso]: the top bar's lasso, else the rectangle select). */
    private fun barToolLook(t: BarTool, lasso: Boolean = true): Pair<Int, Int> = when (t) {
        BarTool.PEN -> R.drawable.ic_pen to R.string.pen
        BarTool.HIGHLIGHTER -> R.drawable.ic_highlighter to R.string.highlighter
        BarTool.ERASER -> R.drawable.ic_eraser to R.string.eraser
        BarTool.LASSO -> if (lasso) R.drawable.ic_select to R.string.lasso_tool else R.drawable.ic_select to R.string.select_tool
        BarTool.TEXT -> R.drawable.ic_m_text to R.string.text_tool
        BarTool.MATH -> R.drawable.ic_m_math to R.string.math_tool
        BarTool.PLOT -> R.drawable.ic_m_plot to R.string.plot_tool
        BarTool.SHAPES -> R.drawable.ic_s_triangle to R.string.shape_tool
        BarTool.GRAPH -> R.drawable.ic_m_graph to R.string.graph_tool
        BarTool.IMAGE -> R.drawable.ic_m_image to R.string.insert
        BarTool.INSTRUMENTS -> R.drawable.ic_m_ruler to R.string.instruments
    }

    /** The button of a bar tool. */
    private fun barToolView(t: BarTool, lasso: Boolean): View {
        val (icon, label) = barToolLook(t, lasso)
        return when (t) {
            BarTool.PEN -> tool(InkView.Tool.PEN, icon, label)
            BarTool.HIGHLIGHTER -> tool(InkView.Tool.HIGHLIGHTER, icon, label)
            BarTool.ERASER -> tool(InkView.Tool.ERASER, icon, label)
            BarTool.LASSO -> tool(InkView.Tool.SELECT, icon, label) { if (lasso) act.lasso() else act.selectTool() }
            BarTool.TEXT -> tool(InkView.Tool.TEXT, icon, label) { act.textTool() }
            BarTool.MATH -> tool(InkView.Tool.MATH, icon, label) { act.mathTool() }
            BarTool.PLOT -> tool(InkView.Tool.PLOT, icon, label) { act.plotTool() }
            BarTool.SHAPES -> tool(InkView.Tool.SHAPE, icon, label) { act.shapeTool() }
            BarTool.GRAPH -> tool(InkView.Tool.GRAPH, icon, label) { act.graphTool() }
            BarTool.IMAGE -> iconButton(icon, label) { act.image() }
            BarTool.INSTRUMENTS -> iconButton(icon, label) { act.instruments() }
        }
    }

    /** The tools that show, in their order, with a divider between drawing tools and inserts where the kind changes. */
    private fun customTools(lasso: Boolean): List<View> {
        val out = ArrayList<View>()
        var last: Boolean? = null
        for (t in ToolbarLayout.shown(barLayout)) {
            if (last != null && last != t.inserts) out += divider()
            out += barToolView(t, lasso)
            last = t.inserts
        }
        return out
    }

    /** What a hidden bar tool does, for *More*. */
    private fun barToolAction(t: BarTool): () -> Unit = when (t) {
        BarTool.PEN -> { -> ink.clearSelection(); ink.tool = lastNib; update(); act.toolChosen(ink.tool) }
        BarTool.HIGHLIGHTER -> { -> ink.clearSelection(); ink.tool = InkView.Tool.HIGHLIGHTER; update(); act.toolChosen(ink.tool) }
        BarTool.ERASER -> { -> ink.clearSelection(); ink.tool = InkView.Tool.ERASER; update(); act.toolChosen(ink.tool) }
        BarTool.LASSO -> act.lasso
        BarTool.TEXT -> act.textTool
        BarTool.MATH -> act.mathTool
        BarTool.PLOT -> act.plotTool
        BarTool.SHAPES -> act.shapeTool
        BarTool.GRAPH -> act.graphTool
        BarTool.IMAGE -> act.image
        BarTool.INSTRUMENTS -> act.instruments
    }

    /** Whether every tool shows on the bar without scrolling (else More lists the insert tools too). */
    private val toolsFit get() = side || advanced || a.resources.configuration.screenWidthDp >= TOOL_ROW_DP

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

    /** Spoken name of a colour: its name if it is one of the defaults, else its hex code. */
    private fun colorName(c: Int): String {
        val rgb = c and 0xFFFFFF
        PEN_COLORS.indexOfFirst { (it and 0xFFFFFF) == rgb }.takeIf { it >= 0 }?.let { return a.getString(PEN_COLOR_NAMES[it]) }
        HIGHLIGHTER_COLORS.indexOfFirst { (it and 0xFFFFFF) == rgb }.takeIf { it >= 0 }?.let { return a.getString(HIGHLIGHTER_COLOR_NAMES[it]) }
        return a.getString(R.string.color) + " #%06X".format(rgb)
    }

    /** The colour wheel button of the bar; kept across rebuilds of the palette, as a popup may hang from it. */
    private var wheelBtn: WheelButton? = null

    /**
     * The current tool's quick colours, the colour wheel, then its three thicknesses (the eraser
     * has only its sizes); rebuilt when any of them changes.
     */
    private fun refreshPalette() {
        val row = paletteRow ?: return
        val hl = ink.tool == InkView.Tool.HIGHLIGHTER
        val current = (if (hl) ink.highlighterColor else ink.penColor) or OPAQUE
        val colors = quick.colors(hl)
        val eraser = ink.tool == InkView.Tool.ERASER
        val key = "$hl|$eraser|${ink.partialEraser}|${colors.joinToString(",")}|$current"
        if (key == paletteKey) return
        paletteKey = key
        row.removeAllViews()
        ctxWidths.clear()
        if (!eraser) {
            colors.forEachIndexed { slot, c -> row.addView(quickSwatch(c, slot, hl, c == current) { refreshPalette() }) }
            val wheel = wheelBtn ?: WheelButton().also { wheelBtn = it }
            (wheel.parent as? ViewGroup)?.removeView(wheel)
            wheel.hl = hl
            wheel.custom = colors.none { it == current }
            wheel.invalidate()
            row.addView(wheel)
            row.addView(divider())
        } else {
            // The eraser's two modes, then its sizes.
            for (v in eraserModeChips { refreshPalette() }) row.addView(v)
            row.addView(divider())
        }
        for ((preset, dot, label) in BAR_WIDTHS) row.addView(widthButton(preset, dot, label, ctxWidths, w = (40 * dp).toInt()))
        val presetNow = act.currentWidthPreset()
        for ((i, v) in ctxWidths) { v.isSelected = i == presetNow; v.stateDescription = if (i == presetNow) a.getString(R.string.selected) else null }
    }

    /**
     * A chip's icon: 20 dp above its name in a popup ([tall], the chip [CHIP_H] dp high), 18 dp
     * before it on the bar. The chip tints it with its text.
     */
    private fun chipIcon(v: TextView, icon: Int, tall: Boolean) {
        val d = a.getDrawable(icon)?.mutate() ?: return
        val s = ((if (tall) 20 else 18) * dp).toInt()
        d.setBounds(0, 0, s, s)
        if (tall) {
            v.setCompoundDrawablesRelative(null, d, null, null)
            v.compoundDrawablePadding = (2 * dp).toInt()
            v.setPadding(v.paddingStart, (6 * dp).toInt(), v.paddingEnd, (4 * dp).toInt())
        } else {
            v.setCompoundDrawablesRelative(d, null, null, null)
            v.compoundDrawablePadding = (6 * dp).toInt()
        }
        v.maxLines = 1
        v.ellipsize = android.text.TextUtils.TruncateAt.END
    }

    private val chipH get() = (CHIP_H * dp).toInt()

    /**
     * The eraser's modes as two chips: *Stroke* erases whole strokes (and other objects) it
     * touches, *Area* erases only the part of the ink under it. A finger that erases (the default
     * once a stylus is used) erases the same way. Saved as the pref `partialEraser`, the same
     * switch as in *Tool options*. [after] runs once a mode was picked.
     */
    private fun eraserModeChips(tall: Boolean = false, after: () -> Unit): List<View> {
        val chips = ArrayList<TextView>()
        fun paint() = chips.forEachIndexed { i, v ->
            val on = (i == 1) == ink.partialEraser
            v.isSelected = on
            v.setTextColor(color(if (on) R.color.kahie_accent else R.color.kahie_on_surface))
            v.compoundDrawableTintList = ColorStateList.valueOf(color(if (on) R.color.kahie_accent else R.color.kahie_on_surface))
            v.typeface = if (on) Ui.MEDIUM else android.graphics.Typeface.DEFAULT
            v.stateDescription = if (on) a.getString(R.string.selected) else null
        }
        for ((partial, label, hint) in listOf(
            Triple(false, R.string.eraser_mode_stroke, R.string.eraser_mode_stroke_hint),
            Triple(true, R.string.eraser_mode_area, R.string.eraser_mode_area_hint),
        )) {
            chips += TextView(a).apply {
                text = a.getString(label)
                contentDescription = a.getString(hint)
                tooltipText = a.getString(hint)
                gravity = Gravity.CENTER
                textSize = 14f
                minWidth = (56 * dp).toInt()
                setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0)
                chipIcon(this, if (partial) R.drawable.ic_m_eraser_area else R.drawable.ic_m_eraser_stroke, tall)
                isClickable = true
                isFocusable = true
                // A soft accent pill behind the mode in use, a ripple for the press.
                val pill = GradientDrawable().apply { cornerRadius = 20 * dp; setColor((color(R.color.kahie_accent) and 0xFFFFFF) or 0x2E000000) }
                val fill = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_selected), InsetDrawable(pill, (4 * dp).toInt()))
                    addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
                }
                background = android.graphics.drawable.LayerDrawable(arrayOf(fill, pressable(20 * dp, (4 * dp).toInt(), selected = false)))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, if (tall) chipH else dimen(R.dimen.kahie_touch))
                setOnClickListener {
                    setPartialEraser(partial)
                    paint()
                    after()
                }
            }
        }
        paint()
        return chips
    }

    /**
     * The line styles (solid, dashed, dotted) as three chips with their icons, the one in use
     * ([current]) marked. [pick] gets the saved name of the style tapped. Returns the chips and a
     * function that marks them again (when [current] changed elsewhere).
     */
    private fun lineStyleChips(current: () -> String, pick: (String) -> Unit): Pair<List<View>, () -> Unit> {
        val chips = ArrayList<Pair<String, TextView>>()
        fun paint() = chips.forEach { (name, v) ->
            val on = name == current()
            v.isSelected = on
            v.setTextColor(color(if (on) R.color.kahie_accent else R.color.kahie_on_surface))
            v.compoundDrawableTintList = ColorStateList.valueOf(color(if (on) R.color.kahie_accent else R.color.kahie_on_surface))
            v.typeface = if (on) Ui.MEDIUM else android.graphics.Typeface.DEFAULT
            v.stateDescription = if (on) a.getString(R.string.selected) else null
        }
        for (e in LineStyles.ENTRIES) {
            chips += e.name to TextView(a).apply {
                text = a.getString(e.label)
                contentDescription = a.getString(R.string.line_style) + ": " + a.getString(e.label)
                gravity = Gravity.CENTER
                textSize = 13f
                setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), 0)
                chipIcon(this, e.icon, tall = true)
                isClickable = true
                isFocusable = true
                background = pressable(10 * dp, (2 * dp).toInt())
                setOnClickListener { pick(e.name); paint() }
            }
        }
        paint()
        return chips.map { it.second } to { paint() }
    }

    /** Erase whole strokes (false) or only the area under the eraser (true), and remember it. */
    private fun setPartialEraser(partial: Boolean) {
        ink.partialEraser = partial
        prefs.edit().putBoolean("partialEraser", partial).apply()
    }

    /**
     * Quick colour [slot]: a tap uses it, a long press opens the colour picker to change it.
     * [after] runs once the choice is made (the caller refreshes what shows it).
     */
    private fun quickSwatch(c: Int, slot: Int, hl: Boolean, selected: Boolean, after: () -> Unit): SwatchView =
        SwatchView(c, selected, colorName(c)).apply {
            setOnClickListener { quick.use(hl, c); chooseColor(c, hl); after() }
            setOnLongClickListener { v ->
                openPicker(v, c, hl) { picked -> quick.set(hl, slot, picked); chooseColor(picked, hl); after() }
                true
            }
            // TalkBack: "double-tap and hold to change".
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                        android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK, a.getString(R.string.quick_color_change)))
                }
            }
        }

    /**
     * The colour picker from [anchor], starting at [start]. While it is open the ink takes the
     * colour shown (the bar is not rebuilt, so the popup keeps its anchor); [done] gets the final one.
     */
    private fun openPicker(anchor: View, start: Int, hl: Boolean, live: () -> Unit = {}, done: (Int) -> Unit) {
        ColorPicker.show(
            a, anchor, start,
            if (hl) EditingUi.highlighterPalette else EditingUi.penPalette,
            a.getString(if (hl) R.string.highlighter_color else R.string.pen_color),
            onChange = { c ->
                // A selection takes the colour once it is chosen ([done]), as one undo step.
                if (ink.selection.isEmpty()) { if (hl) ink.highlighterColor = c else ink.penColor = c }
                wheelBtn?.invalidate()
                live()
                for ((t, b) in toolButtons) if (t == InkView.Tool.PEN || t == InkView.Tool.HIGHLIGHTER) b.invalidate()
            },
            onDone = { c -> done(c) },
        )
    }

    /**
     * The colour wheel: a small ring of hues, with the current colour in the middle when it is not
     * one of the quick colours. Opens the colour picker; the colour chosen there becomes a quick colour.
     */
    private inner class WheelButton : View(a) {
        var hl = false
        var custom = false
        /** Called after a colour was picked with this wheel, and while it changes. */
        var onPicked: (() -> Unit)? = null
        var onLive: (() -> Unit)? = null
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var shaderFor = -1f
        init {
            contentDescription = a.getString(R.string.color_picker)
            tooltipText = a.getString(R.string.color_picker)
            isClickable = true
            isFocusable = true
            background = pressable(22 * dp, (2 * dp).toInt(), selected = false)
            layoutParams = LinearLayout.LayoutParams((44 * dp).toInt(), dimen(R.dimen.kahie_touch))
            setOnClickListener { v ->
                val now = if (hl) ink.highlighterColor else ink.penColor
                val wasHl = hl
                openPicker(v, now, wasHl, live = { invalidate(); onLive?.invoke() }) { c -> quick.use(wasHl, c); chooseColor(c, wasHl); onPicked?.invoke() }
            }
        }
        override fun onDraw(cv: Canvas) {
            super.onDraw(cv)
            val cx = width / 2f
            val cy = height / 2f
            val r = 12 * dp
            if (shaderFor != cx) {
                shaderFor = cx
                val hues = IntArray(7) { Color.HSVToColor(floatArrayOf((it * 60f) % 360f, 0.85f, 0.95f)) }
                ring.shader = android.graphics.SweepGradient(cx, cy, hues, null)
            }
            ring.style = Paint.Style.STROKE
            ring.strokeWidth = 4.5f * dp
            cv.drawCircle(cx, cy, r, ring)
            if (custom) {
                paint.style = Paint.Style.FILL
                paint.color = (if (hl) ink.highlighterColor else ink.penColor) or OPAQUE
                cv.drawCircle(cx, cy, 6.5f * dp, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp
                paint.color = color(R.color.kahie_divider)
                cv.drawCircle(cx, cy, 6.5f * dp, paint)
            }
        }
    }

    /** The thickness buttons beside the palette (simple mode); rebuilt with it. */
    private val ctxWidths = ArrayList<Pair<Int, View>>()

    private fun chooseColor(c: Int, hl: Boolean) {
        // With something selected, the colour goes to the selection (the pen keeps its own).
        if (ink.recolorSelection(c)) { update(); return }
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
        // Each tool (and each eraser mode) has its own width and colour: picking another nib or
        // mode here shows that one's ([syncTool] is set once the rows below exist).
        var syncTool: () -> Unit = {}

        if (penFamily) {
            val nibs = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            val chips = ArrayList<Pair<InkView.Tool, TextView>>()
            fun paintChips() = chips.forEach { (t, v) ->
                val on = ink.tool == t
                v.isSelected = on
                v.setTextColor(color(if (on) R.color.kahie_accent else R.color.kahie_on_surface))
                v.compoundDrawableTintList = ColorStateList.valueOf(color(if (on) R.color.kahie_accent else R.color.kahie_on_surface))
                v.typeface = if (on) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
                v.stateDescription = if (on) a.getString(R.string.selected) else null
            }
            for ((t, icon, label) in listOf(
                Triple(InkView.Tool.PEN, R.drawable.ic_pen, R.string.pen),
                Triple(InkView.Tool.PENCIL, R.drawable.ic_m_pencil, R.string.pencil),
                Triple(InkView.Tool.BRUSH, R.drawable.ic_m_brush, R.string.brush),
            )) {
                val v = TextView(a).apply {
                    text = a.getString(label)
                    chipIcon(this, icon, tall = true)
                    gravity = Gravity.CENTER
                    textSize = 14f
                    isClickable = true
                    isFocusable = true
                    background = pressable(10 * dp, (2 * dp).toInt())
                    setOnClickListener { ink.tool = t; lastNib = t; paintChips(); syncTool(); preview.invalidate(); act.toolChosen(t) }
                }
                chips += t to v
                nibs.addView(v, LinearLayout.LayoutParams(0, chipH, 1f))
            }
            paintChips()
            box.addView(nibs)
        }

        if (eraser) {
            box.addView(TextView(a).apply {
                text = a.getString(R.string.eraser)
                textSize = 15f
                typeface = Ui.MEDIUM
                setTextColor(color(R.color.kahie_on_surface))
                setPadding(0, 0, 0, (4 * dp).toInt())
            })
            val modes = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            for (v in eraserModeChips(tall = true) { paletteKey = ""; refreshPalette(); syncTool() }) modes.addView(v, LinearLayout.LayoutParams(0, chipH, 1f))
            box.addView(modes)
        }

        // The quick colours and the colour wheel, here too (side rail, focus mode, any bar).
        var fillColors: () -> Unit = {}
        if (!eraser) {
            val hl = ink.tool == InkView.Tool.HIGHLIGHTER
            val colorsRow = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val wheel = WheelButton()
            fun fill() {
                colorsRow.removeAllViews()
                val cur = (if (hl) ink.highlighterColor else ink.penColor) or OPAQUE
                val colors = quick.colors(hl)
                colors.forEachIndexed { slot, c -> colorsRow.addView(quickSwatch(c, slot, hl, c == cur) { fill(); preview.invalidate() }) }
                wheel.hl = hl
                wheel.custom = colors.none { it == cur }
                wheel.invalidate()
                colorsRow.addView(wheel)
            }
            wheel.onPicked = { fill(); preview.invalidate() }
            wheel.onLive = { preview.invalidate() }
            fill()
            fillColors = { fill() }
            box.addView(colorsRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (4 * dp).toInt()
                gravity = Gravity.CENTER_HORIZONTAL
            })
        }

        if (!eraser) box.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (72 * dp).toInt()).apply { topMargin = (8 * dp).toInt() })

        // Width in millimetres, of the tool shown (each has its own): pen and pencil 0.1–3 mm,
        // brush 0.3–8 mm, highlighter 1–12 mm, eraser 1–40 mm across.
        fun range(): Pair<Double, Double> = when (ink.tool) {
            InkView.Tool.ERASER -> 1.0 to 40.0
            InkView.Tool.HIGHLIGHTER -> 1.0 to 12.0
            InkView.Tool.BRUSH -> 0.3 to 8.0
            else -> 0.1 to 3.0
        }
        fun currentMm() = when (ink.tool) {
            InkView.Tool.ERASER -> ink.eraserRadius * 2 / UNITS_PER_MM
            InkView.Tool.HIGHLIGHTER -> ink.highlighterWidth / UNITS_PER_MM
            else -> ink.penWidth / UNITS_PER_MM
        }
        val valueView = TextView(a).apply {
            textSize = 14f
            setTextColor(color(R.color.kahie_on_surface_muted))
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            minWidth = (64 * dp).toInt()
        }
        val slider = SeekBar(a).apply {
            contentDescription = a.getString(if (eraser) R.string.style_eraser_size else if (ink.tool == InkView.Tool.HIGHLIGHTER) R.string.style_highlighter_width else R.string.style_pen_width)
            progressTintList = ColorStateList.valueOf(color(R.color.kahie_accent))
            thumbTintList = ColorStateList.valueOf(color(R.color.kahie_accent))
        }
        fun show(mm: Double) { valueView.text = "%.1f mm".format(mm); slider.stateDescription = valueView.text }
        fun showSlider() {
            val (minMm, maxMm) = range()
            val steps = ((maxMm - minMm) * 10).toInt()
            slider.max = steps
            slider.progress = Math.round((currentMm() - minMm) * 10).toInt().coerceIn(0, steps)
            show(currentMm())
        }
        showSlider()
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                val mm = range().first + p / 10.0
                // Only the tool shown changes: the pen's width is not the eraser's, nor the pencil's.
                when (ink.tool) {
                    InkView.Tool.ERASER -> ink.eraserRadius = mm * UNITS_PER_MM / 2
                    InkView.Tool.HIGHLIGHTER -> ink.highlighterWidth = mm * UNITS_PER_MM
                    else -> ink.penWidth = mm * UNITS_PER_MM
                }
                show(mm)
                preview.invalidate()
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
        syncTool = { showSlider(); fillColors(); preview.invalidate() }
        val widthRow = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(slider, LinearLayout.LayoutParams(0, dimen(R.dimen.kahie_touch), 1f))
            addView(valueView)
        }
        box.addView(widthRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (4 * dp).toInt() })

        if (!eraser) {
            // Solid, dashed or dotted: each pen nib and the highlighter keeps its own.
            val styles = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            var refreshAdvanced: () -> Unit = {}
            val (chips, repaintStyles) = lineStyleChips({ ink.lineDash }) { ink.lineDash = it; refreshAdvanced(); preview.invalidate() }
            for (v in chips) styles.addView(v, LinearLayout.LayoutParams(0, chipH, 1f))
            box.addView(styles, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (4 * dp).toInt() })
            // Advanced (closed until opened): length of the dashes and space between them or the dots.
            val (advanced, refresh) = DashAdvanced.build(
                a,
                style = { ink.lineDash },
                length = { ink.lineDashLength },
                gap = { ink.lineDashGap },
                set = { l, g -> ink.setLineDashPattern(l, g) },
                changed = { preview.invalidate() },
            )
            box.addView(advanced, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            refreshAdvanced = refresh // picking a style shows or hides the advanced part
            val sync = syncTool
            syncTool = { sync(); repaintStyles(); refresh() }
        }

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
            val base = ((if (hl) ink.highlighterWidth else ink.penWidth) * scale).toFloat().coerceAtLeast(1f) // the nib's own width
            paint.style = Paint.Style.FILL
            paint.color = if (hl) (ink.highlighterColor and 0xFFFFFF) or 0x80000000.toInt() else ink.penColor or OPAQUE
            val left = 16 * dp
            val right = width - 16 * dp
            val mid = height / 2f
            val amp = height * 0.22f
            val n = 80
            val dash = ink.lineDash
            if (dash != ToolSettings.SOLID) {
                // Dashed or dotted: one even line, cut the way the core cuts it (see linestyle.rs).
                val path = android.graphics.Path()
                for (k in 0..n) {
                    val t = k / n.toFloat()
                    val x = left + (right - left) * t
                    val y = mid - amp * kotlin.math.sin(t * 2 * Math.PI).toFloat()
                    if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                val w = base * 0.9f
                val on = if (dash == "dotted") 0.01f else maxOf(3.5f * w, 4f * scale) * ink.lineDashLength
                val off = (if (dash == "dotted") maxOf(2f * w, 2.5f * scale) else maxOf(2.2f * w, 3f * scale)) * ink.lineDashGap
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = w
                paint.strokeCap = Paint.Cap.ROUND
                paint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(on, off), 0f)
                cv.drawPath(path, paint)
                paint.pathEffect = null
                return
            }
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

    // ---------- customize toolbar ----------

    /**
     * *Customize toolbar* (*More*, simple mode): every bar tool in a row with its icon and name,
     * an eye to show or hide it, and a handle to drag it to another place (TalkBack: *Move up* and
     * *Move down* actions on each row). Done saves the choice ([ToolbarLayout]) and builds the bars
     * again; Reset brings back every tool in the default order. Hidden tools stay in *More*.
     */
    private fun showCustomize() {
        val px = { v: Int -> (v * dp).toInt() }
        var list = barLayout
        val rows = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16), px(4), px(16), px(8)) }
        val scroll = ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(rows) }
        val marker = GradientDrawable().apply { cornerRadius = 2 * dp; setColor(color(R.color.kahie_accent)) }
        lateinit var render: () -> Unit

        fun row(i: Int, e: BarEntry): View {
            val (icon, label) = barToolLook(e.tool)
            val name = a.getString(label)
            val faded = if (e.shown) 1f else 0.45f
            val r = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = px(52)
                setPadding(px(12), 0, px(4), 0)
                background = GradientDrawable().apply { cornerRadius = 12 * dp; setColor(color(R.color.kahie_surface)) }
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(6) }
                contentDescription = a.getString(if (e.shown) R.string.tool_on_bar else R.string.tool_off_bar, name)
            }
            r.addView(ImageView(a).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(color(R.color.kahie_on_surface))
                alpha = faded
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(px(24), px(24)))
            r.addView(TextView(a).apply {
                text = name
                textSize = 15f
                setTextColor(color(R.color.kahie_on_surface))
                alpha = faded
                setPadding(px(14), 0, px(8), 0)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            r.addView(ImageButton(a).apply {
                val (eye, hint) = if (e.shown) R.drawable.ic_eye to R.string.tool_hide else R.drawable.ic_eye_off to R.string.tool_show
                setImageResource(eye)
                val what = a.getString(hint, name)
                contentDescription = what
                tooltipText = what
                scaleType = ImageView.ScaleType.CENTER
                imageTintList = ColorStateList.valueOf(color(if (e.shown) R.color.kahie_on_surface else R.color.kahie_on_surface_muted))
                background = pressable(12 * dp, px(2), selected = false)
                setOnClickListener {
                    val next = ToolbarLayout.toggle(list, e.tool)
                    if (next == list) android.widget.Toast.makeText(a, R.string.customize_keep_one, android.widget.Toast.LENGTH_SHORT).show()
                    else { list = next; render() }
                }
            }, LinearLayout.LayoutParams(dimen(R.dimen.kahie_touch), dimen(R.dimen.kahie_touch)))
            r.addView(ImageView(a).apply {
                val (grip, gripLabel) = R.drawable.ic_drag_handle to R.string.tool_drag
                setImageResource(grip)
                imageTintList = ColorStateList.valueOf(color(R.color.kahie_on_surface_muted))
                scaleType = ImageView.ScaleType.CENTER
                contentDescription = a.getString(gripLabel, name)
                // Touch the handle to pick the row up (no long press needed).
                setOnTouchListener { v, ev ->
                    if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
                        if (r.startDragAndDrop(android.content.ClipData.newPlainText("kahie-tool", e.tool.key), View.DragShadowBuilder(r), i, View.DRAG_FLAG_OPAQUE)) {
                            r.alpha = 0.35f
                            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                        }
                        true
                    } else false
                }
            }, LinearLayout.LayoutParams(dimen(R.dimen.kahie_touch), dimen(R.dimen.kahie_touch)))
            if (i > 0) A11yActions.add(r, A11yActions.MOVE_UP, a.getString(R.string.tool_move_up)) { list = ToolbarLayout.move(list, i, i - 1); render() }
            if (i < list.size - 1) A11yActions.add(r, A11yActions.MOVE_DOWN, a.getString(R.string.tool_move_down)) { list = ToolbarLayout.move(list, i, i + 2); render() }
            return r
        }
        render = {
            rows.removeAllViews()
            list.forEachIndexed { i, e -> rows.addView(row(i, e)) }
        }
        fun mids() = (0 until rows.childCount).map { rows.getChildAt(it).let { c -> (c.top + c.bottom) / 2f } }
        fun showMarker(gap: Int?) {
            rows.overlay.remove(marker)
            if (gap == null || rows.childCount == 0) return
            val y = when {
                gap == 0 -> rows.getChildAt(0).top - px(3)
                gap >= rows.childCount -> rows.getChildAt(rows.childCount - 1).bottom + px(3)
                else -> (rows.getChildAt(gap - 1).bottom + rows.getChildAt(gap).top) / 2
            }
            marker.setBounds(px(12), y - px(2), rows.width - px(12), y + px(2))
            rows.overlay.add(marker)
        }
        rows.setOnDragListener { _, ev ->
            val from = ev.localState as? Int ?: return@setOnDragListener false
            when (ev.action) {
                android.view.DragEvent.ACTION_DRAG_LOCATION -> {
                    val gap = PageDrop.gap(mids(), ev.y)
                    showMarker(if (PageDrop.moves(from, gap)) gap else null)
                    val inView = ev.y - scroll.scrollY
                    if (inView < px(48)) scroll.smoothScrollBy(0, -px(24))
                    if (inView > scroll.height - px(48)) scroll.smoothScrollBy(0, px(24))
                }
                android.view.DragEvent.ACTION_DRAG_EXITED -> showMarker(null)
                android.view.DragEvent.ACTION_DROP -> {
                    showMarker(null)
                    val next = ToolbarLayout.move(list, from, PageDrop.gap(mids(), ev.y))
                    if (next == list) return@setOnDragListener false
                    list = next
                    rows.post { render() }
                }
                android.view.DragEvent.ACTION_DRAG_ENDED -> {
                    showMarker(null)
                    rows.getChildAt(from)?.alpha = 1f
                }
            }
            true
        }
        render()

        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        // *Set up for*: one tap puts a way of working's tools on the bar (the others stay in More).
        box.addView(TextView(a).apply {
            text = a.getString(R.string.setup_for)
            textSize = 14f
            setTextColor(color(R.color.kahie_on_surface_muted))
            setPadding(px(20), px(4), px(20), px(0))
        })
        box.addView(android.widget.HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(px(16), px(4), px(16), px(4))
                for ((preset, label) in listOf(
                    ToolbarLayout.Preset.NOTES to R.string.preset_notes,
                    ToolbarLayout.Preset.MATHS to R.string.preset_maths,
                    ToolbarLayout.Preset.TEACHING to R.string.preset_teaching,
                    ToolbarLayout.Preset.SKETCHING to R.string.preset_sketching,
                )) addView(android.widget.Button(a).apply {
                    text = a.getString(label)
                    isAllCaps = false
                    setOnClickListener { list = ToolbarLayout.apply(list, preset); render() }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = px(8) })
            })
        })
        box.addView(TextView(a).apply {
            text = a.getString(R.string.customize_toolbar_hint)
            textSize = 14f
            setTextColor(color(R.color.kahie_on_surface_muted))
            setPadding(px(20), px(4), px(20), px(4))
        })
        box.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val before = ToolbarLayout.encode(barLayout)
        fun save(l: List<BarEntry>) {
            val text = ToolbarLayout.encode(l)
            if (text == before) return
            prefs.edit().putString(ToolbarLayout.PREF, text).apply()
            act.relayout()
        }
        AlertDialog.Builder(a)
            .setTitle(R.string.customize_toolbar)
            .setView(box)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.customize_reset) { _, _ -> save(ToolbarLayout.DEFAULT) }
            .setPositiveButton(R.string.customize_done) { _, _ -> save(list) }
            .show()
    }

    // ---------- all tools, by category ----------

    /** Icon and name of a [ToolCatalog] tool: a bar tool, or one of the presenting tools. */
    private fun catalogLook(id: String): Pair<Int, Int> =
        BarTool.entries.firstOrNull { it.key == id }?.let { barToolLook(it) } ?: when (id) {
            "laser" -> R.drawable.ic_m_laser to R.string.present_laser
            "curtain" -> R.drawable.ic_m_curtain to R.string.present_curtain
            "timer" -> R.drawable.ic_m_timer to R.string.present_timer
            else -> R.drawable.ic_m_replay to R.string.present_replay
        }

    private fun catalogAction(id: String): () -> Unit =
        BarTool.entries.firstOrNull { it.key == id }?.let { barToolAction(it) } ?: { act.present(id) }

    /**
     * *More → All tools*, the counterpart of Kahie Web's *Tools* panel: every tool by category (Write, Erase and select,
     * Insert, Maths and shapes, Geometry, and with Kahie Extras Presenting), whether or not it is on the bar, and with
     * Extras the writing comfort options (pen stabilisation, snapping of tidy shapes to the grid).
     */
    private fun showAllTools() {
        val extras = Extras.on(prefs)
        val px = { v: Int -> (v * dp).toInt() }
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(px(12), px(8), px(12), px(8)) }
        var dialog: AlertDialog? = null
        fun heading(text: Int) = TextView(a).apply {
            this.text = a.getString(text)
            setTextColor(color(R.color.kahie_on_surface_muted))
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, a.resources.getDimension(R.dimen.kahie_text_small))
            typeface = Ui.MEDIUM
            letterSpacing = 0.04f
            isAccessibilityHeading = true
            setPadding(px(12), px(14), 0, px(4))
        }
        fun card() = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { cornerRadius = 14 * dp; setColor(color(R.color.kahie_surface)) }
            clipToOutline = true
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        }
        for ((cat, entries) in ToolCatalog.byCategory(extras)) {
            box.addView(heading(when (cat) {
                ToolCatalog.Cat.WRITE -> R.string.tools_cat_write
                ToolCatalog.Cat.ERASE -> R.string.tools_cat_erase
                ToolCatalog.Cat.INSERT -> R.string.tools_cat_insert
                ToolCatalog.Cat.MATHS -> R.string.tools_cat_maths
                ToolCatalog.Cat.GEOMETRY -> R.string.tools_cat_geometry
                ToolCatalog.Cat.PRESENT -> R.string.tools_cat_present
            }))
            val c = card()
            entries.forEachIndexed { i, e ->
                if (i > 0) c.addView(View(a).apply { setBackgroundColor(color(R.color.kahie_divider)) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp.toInt().coerceAtLeast(1)).apply { marginStart = px(52) })
                val (icon, label) = catalogLook(e.id)
                val run = catalogAction(e.id)
                c.addView(menuRow(MoreItem(icon, label, action = run)) { dialog?.dismiss(); run() })
            }
            box.addView(c)
        }
        if (extras) {
            box.addView(heading(R.string.tools_comfort))
            val c = card()
            c.addView(android.widget.CheckBox(a).apply {
                text = a.getString(R.string.settings_stabilise)
                isChecked = prefs.getBoolean(Settings.PEN_STABILISE, false)
                minHeight = px(44)
                setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(Settings.PEN_STABILISE, on).apply() }
            })
            c.addView(android.widget.CheckBox(a).apply {
                text = a.getString(R.string.snap_toggle)
                isChecked = ink.snapping
                minHeight = px(44)
                setOnCheckedChangeListener { _, on ->
                    ink.snapping = on
                    prefs.edit().putBoolean(DrawingAidsUi.PREF_SNAP, on).apply()
                }
            })
            box.addView(c)
        }
        dialog = AlertDialog.Builder(a)
            .setTitle(R.string.all_tools)
            .setView(ScrollView(a).apply { addView(box) })
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---------- the main menu (More) ----------

    private class MoreItem(val icon: Int, val label: Int, val danger: Boolean = false, val action: () -> Unit)
    private class MoreGroup(val title: Int?, val items: List<MoreItem>)

    /**
     * *More*, the main menu. At the top, four large shortcuts to what is opened most (pages,
     * paper, layers, notebooks); under them short lists, one row per action (icon and name), in
     * titled groups, without repeating what is already on the bar. On a wide screen it opens as a
     * panel under the More button, where the hand already is; on a phone, as a sheet from the bottom.
     */
    private fun showMore(anchor: View) {
        val shortcuts = listOf(
            MoreItem(R.drawable.ic_m_pages, R.string.pages, action = act.pages),
            MoreItem(R.drawable.ic_m_paper, R.string.paper, action = act.paper),
            MoreItem(R.drawable.ic_m_layers, R.string.layers, action = act.layers),
            MoreItem(R.drawable.ic_m_notebooks, R.string.notebooks, action = act.notebooks),
        )
        val topBar = !side && !advanced
        val groups = ArrayList<MoreGroup>()
        // On a narrow screen the tool row scrolls: the insert tools are listed here as well.
        // Tools hidden with *Customize toolbar* are listed here too, so nothing is out of reach.
        val hidden = if (advanced) emptyList() else barLayout.filter { !it.shown }.map { it.tool }
        val addList = BarTool.entries.filter { it.inserts && (!toolsFit || it in hidden) }
        if (addList.isNotEmpty()) groups += MoreGroup(R.string.more_add, addList.map { t ->
            val (icon, label) = barToolLook(t)
            MoreItem(icon, label, action = barToolAction(t))
        })
        val select = ArrayList<MoreItem>()
        // The bar has one way to select (lasso on the top bar, rectangle elsewhere): the other one here.
        if (topBar) select += MoreItem(R.drawable.ic_m_cursor, R.string.select_tool, action = act.selectTool)
        else select += MoreItem(R.drawable.ic_select, R.string.lasso_tool, action = act.lasso)
        // The bar's own way to select, when it was hidden from the bar.
        if (BarTool.LASSO in hidden) {
            if (topBar) select += MoreItem(R.drawable.ic_select, R.string.lasso_tool, action = act.lasso)
            else select += MoreItem(R.drawable.ic_m_cursor, R.string.select_tool, action = act.selectTool)
        }
        select += MoreItem(R.drawable.ic_m_selection, R.string.selection, action = act.selection)
        if (!(topBar && wide) && !advanced) select += MoreItem(R.drawable.ic_m_search, R.string.search, action = act.search)
        groups += MoreGroup(R.string.more_select, select)
        val drawing = ArrayList<MoreItem>()
        for (t in hidden.filter { !it.inserts && it != BarTool.LASSO }) {
            val (icon, label) = barToolLook(t)
            drawing += MoreItem(icon, label, action = barToolAction(t))
        }
        if (!advanced) drawing += MoreItem(R.drawable.ic_m_shapes, R.string.shapes_title, action = act.toggleShapes)
        drawing += MoreItem(R.drawable.ic_m_toolbar, R.string.all_tools, action = { showAllTools() })
        drawing += MoreItem(R.drawable.ic_pen, R.string.menu_pen_touch, action = act.toolOptions)
        if (!advanced) drawing += MoreItem(R.drawable.ic_m_customize, R.string.customize_toolbar, action = { showCustomize() })
        drawing += MoreItem(R.drawable.ic_m_toolbar, R.string.quick_customize, action = { quickBox?.showEditor() })
        groups += MoreGroup(R.string.more_tools, drawing)
        // Kahie Extras (off by default): presenting tools, shown only once switched on in Settings.
        if (Extras.on(prefs)) groups += MoreGroup(R.string.more_present, listOf(
            MoreItem(R.drawable.ic_m_laser, R.string.present_laser, action = { act.present("laser") }),
            MoreItem(R.drawable.ic_m_curtain, R.string.present_curtain, action = { act.present("curtain") }),
            MoreItem(R.drawable.ic_m_timer, R.string.present_timer, action = { act.present("timer") }),
            MoreItem(R.drawable.ic_m_replay, R.string.present_replay, action = { act.present("replay") }),
        ))
        val page = ArrayList<MoreItem>()
        page += MoreItem(R.drawable.ic_fit, R.string.fit, action = act.fit)
        page += MoreItem(R.drawable.ic_m_fullscreen, R.string.full_screen, action = act.fullScreen)
        if (advanced) page += MoreItem(R.drawable.ic_focus, R.string.focus_mode, action = act.focus)
        if (ink.doc?.pdfSource() != null) {
            page += MoreItem(R.drawable.ic_m_cursor, R.string.pdf_select, action = act.pdfSelect)
            page += MoreItem(R.drawable.ic_m_pdf_text, R.string.pdf_text, action = act.pdfText)
        }
        page += MoreItem(R.drawable.ic_trash, R.string.clear, danger = true, action = act.clear)
        groups += MoreGroup(R.string.more_page, page)
        groups += MoreGroup(R.string.menu_app, listOf(
            MoreItem(R.drawable.ic_m_settings, R.string.settings, action = act.settings),
            MoreItem(R.drawable.ic_m_modules, R.string.modules, action = act.modules),
            MoreItem(R.drawable.ic_m_tutorial, R.string.tutorials, action = act.tutorials),
            MoreItem(R.drawable.ic_m_report, R.string.report_problem, action = act.report),
        ))

        var close: () -> Unit = {}
        val content = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * dp).toInt()
            setPadding(p, (12 * dp).toInt(), p, p)
        }
        val tiles = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        for (item in shortcuts) tiles.addView(tile(item) { close(); item.action() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            val m = (3 * dp).toInt()
            setMargins(m, 0, m, 0)
        })
        content.addView(tiles)
        for (group in groups) {
            if (group.items.isEmpty()) continue
            content.addView(TextView(a).apply {
                text = a.getString(group.title ?: R.string.more)
                setTextColor(color(R.color.kahie_on_surface_muted))
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, a.resources.getDimension(R.dimen.kahie_text_small))
                typeface = Ui.MEDIUM
                letterSpacing = 0.04f
                isAccessibilityHeading = true
                setPadding((12 * dp).toInt(), (14 * dp).toInt(), 0, (4 * dp).toInt())
            })
            val card = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    cornerRadius = 14 * dp
                    setColor(color(R.color.kahie_surface))
                }
                clipToOutline = true
                outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            }
            group.items.forEachIndexed { i, item ->
                if (i > 0) card.addView(View(a).apply {
                    setBackgroundColor(color(R.color.kahie_divider))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp.toInt().coerceAtLeast(1)).apply { marginStart = (52 * dp).toInt() })
                card.addView(menuRow(item) { close(); item.action() })
            }
            content.addView(card)
        }

        val scroll = ScrollView(a).apply {
            isVerticalScrollBarEnabled = false
            addView(content)
        }
        if (wide) {
            // A panel under the More button.
            val panel = android.widget.FrameLayout(a).apply {
                background = GradientDrawable().apply {
                    cornerRadius = 22 * dp
                    setColor(color(R.color.kahie_surface_raised))
                    setStroke(dp.toInt().coerceAtLeast(1), color(R.color.kahie_divider))
                }
                clipToOutline = true
                outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
                addView(scroll)
            }
            val w = (360 * dp).toInt()
            val loc = IntArray(2).also { anchor.getLocationOnScreen(it) }
            val avail = a.resources.displayMetrics.heightPixels - loc[1] - anchor.height - (24 * dp).toInt()
            panel.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            val h = if (panel.measuredHeight > avail) avail.coerceAtLeast((240 * dp).toInt()) else ViewGroup.LayoutParams.WRAP_CONTENT
            val popup = PopupWindow(panel, w, h, true)
            popup.animationStyle = R.style.Kahie_Animation_Popup
            popup.elevation = 16 * dp
            close = { popup.dismiss() }
            // The panel's edge lines up with the button's edge on the hand's side.
            if (leftHanded) popup.showAsDropDown(anchor, 0, (4 * dp).toInt(), Gravity.START)
            else popup.showAsDropDown(anchor, anchor.width - w, (4 * dp).toInt(), Gravity.START)
        } else {
            val dialog = Dialog(a)
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            val sheet = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, (8 * dp).toInt(), 0, 0)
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
            }, LinearLayout.LayoutParams((36 * dp).toInt(), (4 * dp).toInt()).apply { gravity = Gravity.CENTER_HORIZONTAL })
            sheet.addView(scroll)
            close = { dialog.dismiss() }
            dialog.setContentView(sheet)
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout(minOf(a.resources.displayMetrics.widthPixels, (520 * dp).toInt()), ViewGroup.LayoutParams.WRAP_CONTENT)
                setGravity(Gravity.BOTTOM)
                attributes = attributes.apply { windowAnimations = R.style.Kahie_Animation_Sheet }
            }
            dialog.show()
        }
    }

    /** A shortcut at the top of the menu: an icon in a soft rounded square, its name under it. */
    private fun tile(item: MoreItem, onClick: () -> Unit) = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding((2 * dp).toInt(), (10 * dp).toInt(), (2 * dp).toInt(), (8 * dp).toInt())
        minimumHeight = (76 * dp).toInt()
        isClickable = true
        isFocusable = true
        contentDescription = a.getString(item.label)
        background = android.graphics.drawable.RippleDrawable(
            ColorStateList.valueOf((color(R.color.kahie_on_surface) and 0xFFFFFF) or 0x22000000),
            GradientDrawable().apply { cornerRadius = 16 * dp; setColor(color(R.color.kahie_accent_soft)) },
            null,
        )
        addView(ImageView(a).apply {
            setImageResource(item.icon)
            imageTintList = ColorStateList.valueOf(color(R.color.kahie_accent))
            scaleType = android.widget.ImageView.ScaleType.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams((32 * dp).toInt(), (32 * dp).toInt()))
        addView(TextView(a).apply {
            text = a.getString(item.label)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, a.resources.getDimension(R.dimen.kahie_text_small))
            typeface = Ui.MEDIUM
            setTextColor(color(R.color.kahie_on_surface))
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setPadding(0, (4 * dp).toInt(), 0, 0)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setOnClickListener { onClick() }
    }

    /** A row of the menu: icon, then the action's name; red for the one that deletes. */
    private fun menuRow(item: MoreItem, onClick: () -> Unit) = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dimen(R.dimen.kahie_touch)
        setPadding((14 * dp).toInt(), 0, (14 * dp).toInt(), 0)
        isClickable = true
        isFocusable = true
        contentDescription = a.getString(item.label)
        background = android.graphics.drawable.RippleDrawable(
            ColorStateList.valueOf((color(R.color.kahie_on_surface) and 0xFFFFFF) or 0x22000000), null,
            ColorDrawable(Color.BLACK),
        )
        val tint = color(if (item.danger) R.color.kahie_error else R.color.kahie_on_surface)
        addView(ImageView(a).apply {
            setImageResource(item.icon)
            imageTintList = ColorStateList.valueOf(if (item.danger) tint else color(R.color.kahie_accent))
            scaleType = android.widget.ImageView.ScaleType.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams((24 * dp).toInt(), (24 * dp).toInt()).apply { marginEnd = (14 * dp).toInt() })
        addView(TextView(a).apply {
            text = a.getString(item.label)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, a.resources.getDimension(R.dimen.kahie_text_body))
            setTextColor(tint)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        setOnClickListener { onClick() }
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
        val eraser = slider(30, 760, ink.eraserRadius, R.string.style_eraser_size)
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
                if (again && (t == InkView.Tool.PEN || t == InkView.Tool.HIGHLIGHTER || t == InkView.Tool.ERASER)) showToolSettings(v)
            }
            Ui.pop(v)
            update()
            act.toolChosen(ink.tool)
        }
        toolButtons[t] = b
        return b
    }

    /**
     * A thickness preset ([EditingUi.widths] index): a dot of its size, ringed in the accent colour
     * when it is the preset in use. Picking it saves the preset (pen, highlighter and eraser together).
     */
    private fun widthButton(preset: Int, dotPx: Int, label: Int, into: MutableList<Pair<Int, View>>, w: Int = dimen(R.dimen.kahie_touch), after: () -> Unit = {}): View = View(a).apply {
        contentDescription = a.getString(label)
        tooltipText = a.getString(label)
        val size = dimen(R.dimen.kahie_touch)
        layoutParams = LinearLayout.LayoutParams(w, size)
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
                    c.drawCircle(cx, cy, minOf(bounds.width(), bounds.height()) / 2f - 3 * dp, paint)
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
