package app.kahie

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import uniffi.nb_ffi.PageDoc
import uniffi.nb_ffi.shapeKinds

/**
 * The shape tool's menus (2026-12-17): which shape to draw (with the regular polygon's sides and
 * the advanced shapes switch) and a figure's measures, which can be typed to change it.
 * Advanced shapes (parabola, hyperbola, foci and equations) stay hidden until switched on here;
 * they are the part meant to become a separate download (see docs/STATUS.md).
 */
class ShapeUi(
    private val activity: Activity,
    private val ink: InkView,
    private val prefs: SharedPreferences,
    private val doc: () -> PageDoc?,
    private val changed: () -> Unit,
) {
    private val tool get() = ink.shapes

    fun load() {
        tool.kind = prefs.getString(PREF_KIND, "triangle") ?: "triangle"
        tool.sides = prefs.getInt(PREF_SIDES, 5).coerceIn(3, 24)
        tool.advanced = prefs.getBoolean(PREF_ADVANCED, false)
        tool.lineStyle = LineStyles.entry(prefs.getString(PREF_LINE_STYLE, ToolSettings.SOLID) ?: ToolSettings.SOLID).name
        tool.dashLength = ToolSettings.clampScale(prefs.getFloat(PREF_DASH_LEN, 1f))
        tool.dashGap = ToolSettings.clampScale(prefs.getFloat(PREF_DASH_GAP, 1f))
        tool.onFigureTap = { showMeasures(it) }
        if (!tool.advanced && kindIsAdvanced(tool.kind)) tool.kind = "triangle"
    }

    private fun kindIsAdvanced(k: String) = shapeKinds().any { it.key == k && it.advanced }

    /** The shapes to pick from; picking one turns the shape tool on. */
    fun pick(onPicked: () -> Unit) {
        val kinds = shapeKinds().filter { tool.advanced || !it.advanced }
        val entries = ArrayList<MenuEntry>()
        if (ink.tool == InkView.Tool.SHAPE && tool.placing) {
            entries += MenuEntry(R.drawable.ic_m_check, activity.getString(R.string.shape_finish)) { ink.finishShape() }
        }
        val first = entries.size
        for (k in kinds) {
            val label = activity.getString(LABELS[k.key] ?: continue) +
                if (k.key == "polygon") "\n" + activity.getString(R.string.shape_sides_value, tool.sides) else ""
            entries += MenuEntry(ICONS[k.key] ?: R.drawable.ic_m_shapes, label) {
                choose(k.key)
                onPicked()
                if (k.key == "polygon") pickSides(onPicked)
            }
        }
        val style = LineStyles.entry(tool.lineStyle)
        entries += MenuEntry(style.icon, activity.getString(R.string.line_style) + "\n" + activity.getString(style.label)) {
            pickLineStyle(onPicked)
        }
        entries += MenuEntry(R.drawable.ic_m_shapes, activity.getString(R.string.shape_advanced) + "\n" + activity.getString(R.string.shape_advanced_hint)) {
            toggleAdvanced(onPicked)
        }
        val checked = if (ink.tool == InkView.Tool.SHAPE) kinds.indexOfFirst { it.key == tool.kind }.let { if (it < 0) -1 else it + first } else -1
        AlertDialog.Builder(activity)
            .setTitle(R.string.shape_pick_title)
            .setAdapter(IconMenu.adapter(activity, entries, checked)) { _, i -> entries[i].action() }
            .show()
    }

    private fun choose(kind: String) {
        if (ink.tool == InkView.Tool.SHAPE && kind != tool.kind) ink.finishShape()
        tool.kind = kind
        prefs.edit().putString(PREF_KIND, kind).apply()
        ink.tool = InkView.Tool.SHAPE
        val hint = if (PointShape.byPoints(kind)) R.string.shape_points_hint else R.string.shape_tool_hint
        Toast.makeText(activity, hint, Toast.LENGTH_LONG).show()
        ink.invalidate()
    }

    /** Solid, dashed or dotted, for the shapes drawn next (the pen keeps its own style). */
    private fun pickLineStyle(onPicked: () -> Unit) {
        val entries = LineStyles.ENTRIES.map { e ->
            MenuEntry(e.icon, activity.getString(e.label)) {
                tool.lineStyle = e.name
                prefs.edit().putString(PREF_LINE_STYLE, e.name).apply()
                if (ink.tool != InkView.Tool.SHAPE) choose(tool.kind)
                onPicked()
            }
        }
        // Advanced (one more line, only for dashed and dotted): length of the dashes and space between them.
        val all = if (tool.lineStyle == ToolSettings.SOLID) entries
        else entries + MenuEntry(R.drawable.ic_m_customize, activity.getString(R.string.dash_advanced)) { pickDashPattern() }
        AlertDialog.Builder(activity)
            .setTitle(R.string.line_style)
            .setAdapter(IconMenu.adapter(activity, all, LineStyles.ENTRIES.indexOfFirst { it.name == tool.lineStyle })) { _, i -> all[i].action() }
            .show()
    }

    /** Advanced: how long the dashes are and how far apart they (or the dots) are, for the shapes drawn next. */
    private fun pickDashPattern() {
        val (view, _) = DashAdvanced.build(
            activity,
            style = { tool.lineStyle },
            length = { tool.dashLength },
            gap = { tool.dashGap },
            set = { l, g ->
                tool.dashLength = l
                tool.dashGap = g
                prefs.edit().putFloat(PREF_DASH_LEN, l).putFloat(PREF_DASH_GAP, g).apply()
            },
            changed = {},
        )
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(view)
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.line_style)
            .setView(wrap)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun pickSides(onPicked: () -> Unit) {
        val counts = (3..12).toList()
        val labels = counts.map { activity.getString(R.string.shape_sides_value, it) }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle(R.string.shape_sides_title)
            .setSingleChoiceItems(labels, counts.indexOf(tool.sides)) { d, i ->
                tool.sides = counts[i]
                prefs.edit().putInt(PREF_SIDES, tool.sides).apply()
                d.dismiss()
                onPicked()
            }
            .show()
    }

    private fun toggleAdvanced(onPicked: () -> Unit) {
        val box = CheckBox(activity).apply {
            text = activity.getString(R.string.shape_advanced)
            isChecked = tool.advanced
        }
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(box)
            addView(TextView(activity).apply { text = activity.getString(R.string.shape_advanced_hint) })
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.shape_advanced)
            .setView(wrap)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                tool.advanced = box.isChecked
                prefs.edit().putBoolean(PREF_ADVANCED, tool.advanced).apply()
                if (!tool.advanced && kindIsAdvanced(tool.kind)) tool.kind = "triangle"
                tool.activate(doc(), tool.active)
                ink.invalidate()
                pick(onPicked)
            }
            .show()
    }

    /** The figure's measures; the editable ones can be typed (one undo step each). */
    fun showMeasures(id: String) {
        val d = doc() ?: return
        val info = d.figureInfo(id, tool.advanced) ?: return
        val dp = activity.resources.displayMetrics.density
        val list = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0)
        }
        val fields = ArrayList<Triple<String, EditText, Double>>()
        for (v in info.values) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = (48 * dp).toInt()
            }
            row.addView(TextView(activity).apply {
                text = FIELD_LABELS[v.key]?.let { activity.getString(it) } ?: v.key
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (v.editable) {
                val e = EditText(activity).apply {
                    setText(FigureText.number(v.value, if (v.unit == "count") 0 else 2))
                    inputType = if (v.unit == "count") InputType.TYPE_CLASS_NUMBER
                        else InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                    // Accept the comma as well as the point, whatever the keyboard offers.
                    keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789.,")
                    minEms = 4
                    gravity = Gravity.END
                    contentDescription = FIELD_LABELS[v.key]?.let { activity.getString(it) } ?: v.key
                }
                row.addView(e)
                row.addView(TextView(activity).apply { text = FigureText.unit(v.unit); setPadding((6 * dp).toInt(), 0, 0, 0) })
                fields += Triple(v.key, e, v.value)
            } else {
                row.addView(TextView(activity).apply {
                    text = FigureText.format(v.value, v.unit)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                })
            }
            list.addView(row)
        }
        if (info.equation.isNotEmpty()) {
            list.addView(TextView(activity).apply {
                text = activity.getString(R.string.shape_equation, info.equation)
                setPadding(0, (12 * dp).toInt(), 0, 0)
                setTextIsSelectable(true)
            })
        }
        val title = LABELS[info.kind]?.let { activity.getString(it) } ?: activity.getString(R.string.shape_values_title)
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(ScrollView(activity).apply { addView(list) })
            .setNeutralButton(R.string.shape_delete) { _, _ ->
                if (d.deleteItems(listOf(id))) {
                    tool.activate(d, null)
                    ink.refresh()
                    changed()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                var bad = false
                var any = false
                for ((key, e, old) in fields) {
                    val n = FigureText.parse(e.text.toString())
                    if (n == null) { bad = true; continue }
                    if (kotlin.math.abs(n - old) < 0.005) continue
                    if (d.setFigureValue(id, key, n)) any = true else bad = true
                }
                if (bad) Toast.makeText(activity, R.string.shape_value_invalid, Toast.LENGTH_LONG).show()
                if (any) {
                    tool.activate(d, id)
                    ink.refresh()
                    changed()
                }
            }
            .show()
    }

    companion object {
        const val PREF_KIND = "shapeKind"
        const val PREF_SIDES = "shapeSides"
        /** Advanced shapes switched on (off by default; to become a separate download). */
        const val PREF_ADVANCED = "advancedShapes"
        /** Line style of the shapes drawn next (`solid`, `dashed`, `dotted`). */
        const val PREF_LINE_STYLE = "shapeLineStyle"
        /** Advanced: stretch of the dashes and of the gaps of the shapes' line style. */
        const val PREF_DASH_LEN = "shapeDashLength"
        const val PREF_DASH_GAP = "shapeDashGap"

        /** Each shape's icon and name. */
        private val KINDS: Map<String, Pair<Int, Int>> = mapOf(
            "segment" to (R.drawable.ic_s_segment to R.string.shape_segment),
            "arrow" to (R.drawable.ic_s_arrow to R.string.shape_arrow),
            "double_arrow" to (R.drawable.ic_s_double_arrow to R.string.shape_double_arrow),
            "triangle" to (R.drawable.ic_s_triangle to R.string.shape_triangle),
            "right_triangle" to (R.drawable.ic_s_right_triangle to R.string.shape_right_triangle),
            "square" to (R.drawable.ic_s_square to R.string.shape_square),
            "rectangle" to (R.drawable.ic_s_rectangle to R.string.shape_rectangle),
            "polygon" to (R.drawable.ic_s_polygon to R.string.shape_polygon),
            "free_polygon" to (R.drawable.ic_s_free_polygon to R.string.shape_free_polygon),
            "polyline" to (R.drawable.ic_s_polyline to R.string.shape_polyline),
            "circle" to (R.drawable.ic_s_circle to R.string.shape_circle),
            "ellipse" to (R.drawable.ic_s_ellipse to R.string.shape_ellipse),
            "bezier" to (R.drawable.ic_s_bezier to R.string.shape_bezier),
            "quadratic" to (R.drawable.ic_s_quadratic to R.string.shape_quadratic),
            "parabola" to (R.drawable.ic_s_parabola to R.string.shape_parabola),
            "hyperbola" to (R.drawable.ic_s_hyperbola to R.string.shape_hyperbola),
        )
        val LABELS = KINDS.mapValues { it.value.second }
        val ICONS = KINDS.mapValues { it.value.first }

        val FIELD_LABELS = mapOf(
            "length" to R.string.fig_length,
            "angle" to R.string.fig_angle,
            "side_a" to R.string.fig_side_a,
            "side_b" to R.string.fig_side_b,
            "side_c" to R.string.fig_side_c,
            "angle_a" to R.string.fig_angle_a,
            "angle_b" to R.string.fig_angle_b,
            "angle_c" to R.string.fig_angle_c,
            "perimeter" to R.string.fig_perimeter,
            "area" to R.string.fig_area,
            "side" to R.string.fig_side,
            "width" to R.string.fig_width,
            "height" to R.string.fig_height,
            "diagonal" to R.string.fig_diagonal,
            "sides" to R.string.fig_sides,
            "radius" to R.string.fig_radius,
            "apothem" to R.string.fig_apothem,
            "interior_angle" to R.string.fig_interior_angle,
            "diameter" to R.string.fig_diameter,
            "circumference" to R.string.fig_circumference,
            "eccentricity" to R.string.fig_eccentricity,
            "axis_a" to R.string.fig_axis_a,
            "axis_b" to R.string.fig_axis_b,
            "segments" to R.string.fig_segments,
            "p" to R.string.fig_p,
            "focal" to R.string.fig_focal,
        )
    }
}
