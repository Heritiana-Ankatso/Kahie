package app.kahie

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import app.kahie.Ui.medium
import uniffi.nb_ffi.PageDoc
import uniffi.nb_ffi.PlotBlock

/**
 * The plot dialog: a live preview of the plot on the page's own paper, the lines (one per
 * function, point or construction), quick window presets, and two switches (grid and axes,
 * white background). Plots are transparent by default and drawn under the ink, so the
 * teacher can write over them.
 *
 * The switches are stored as ordinary plot lines (`axes off`, `background white`), so the
 * core stays the only parser and old notebooks open as before; the dialog hides those lines
 * from the text field and adds them back on OK.
 */
class PlotDialog(
    private val activity: Activity,
    private val doc: PageDoc,
    private val done: () -> Unit,
) {
    private val dp = activity.resources.displayMetrics.density
    private fun px(v: Float) = (v * dp).toInt()

    /** Create a plot at (x, y) page units, or edit `existing`. */
    fun show(x: Float, y: Float, existing: PlotBlock?) {
        val boxW = existing?.width ?: DEFAULT_W
        val boxH = existing?.height ?: DEFAULT_H
        val boxX = existing?.x ?: x
        val boxY = existing?.y ?: y
        val lines = existing?.exprs ?: emptyList()
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20f), px(4f), px(20f), px(4f))
        }

        // ---- preview ----
        val preview = Preview(activity, doc, RectF(boxX, boxY, boxX + boxW, boxY + boxH))
        content.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val status = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, activity.resources.getDimension(R.dimen.kahie_text_small))
            setPadding(0, px(6f), 0, 0)
        }
        content.addView(status)

        // ---- lines ----
        val exprs = EditText(activity).apply {
            hint = "y = x^2 - 2\n2sin(x)"
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            typeface = Typeface.MONOSPACE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setText(lines.filter { !isAxesOff(it) && backgroundLine(it) == null }.joinToString("\n"))
            background = Ui.rounded(activity, 12f, activity.getColor(R.color.kahie_surface), activity.getColor(R.color.kahie_divider))
            setPadding(px(12f), px(10f), px(12f), px(10f))
            contentDescription = activity.getString(R.string.plot_lines)
        }
        content.addView(label(R.string.plot_lines))
        content.addView(exprs, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val help = TextView(activity).apply {
            text = activity.getString(R.string.plot_syntax_help) + "\n\n" + activity.getString(R.string.plot_geo_help)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, activity.resources.getDimension(R.dimen.kahie_text_small))
            setTextColor(activity.getColor(R.color.kahie_on_surface_muted))
            setTextIsSelectable(true)
            setPadding(0, px(8f), 0, 0)
            visibility = View.GONE
        }
        content.addView(chipRow(
            Ui.pill(activity, icon = R.drawable.ic_wand, label = activity.getString(R.string.plot_analyse)) { addAnalysis(exprs) },
            Ui.pill(activity, icon = R.drawable.ic_m_help, label = activity.getString(R.string.plot_syntax)) {
                help.visibility = if (help.visibility == View.GONE) View.VISIBLE else View.GONE
            },
        ))
        content.addView(help)

        // ---- window ----
        fun num(v: Double) = EditText(activity).apply {
            setText(fmt(v))
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL
            gravity = Gravity.CENTER
            setSelectAllOnFocus(true)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val x0 = num(existing?.x0 ?: -5.0).apply { hint = "x min" }
        val x1 = num(existing?.x1 ?: 5.0).apply { hint = "x max" }
        // Same scale on both axes by default (the box is 4:3), so circles look round.
        val y0 = num(existing?.y0 ?: -3.75).apply { hint = "y min" }
        val y1 = num(existing?.y1 ?: 3.75).apply { hint = "y max" }
        content.addView(label(R.string.plot_window))
        content.addView(rangeRow("x", x0, x1))
        content.addView(rangeRow("y", y0, y1))
        fun window(a: Double, b: Double, c: Double, d: Double) {
            x0.setText(fmt(a)); x1.setText(fmt(b)); y0.setText(fmt(c)); y1.setText(fmt(d))
        }
        val ratio = (boxH / boxW).toDouble()
        content.addView(chipRow(
            Ui.pill(activity, "−5 … 5") { window(-5.0, 5.0, -5.0 * ratio, 5.0 * ratio) },
            Ui.pill(activity, "−10 … 10") { window(-10.0, 10.0, -10.0 * ratio, 10.0 * ratio) },
            Ui.pill(activity, "0 … 10") { window(0.0, 10.0, -1.0, 10.0 * ratio - 1.0) },
            Ui.pill(activity, "−2π … 2π") { window(-2 * Math.PI, 2 * Math.PI, -2.0, 2.0) },
            // Same scale on both axes around the current centre of y.
            Ui.pill(activity, activity.getString(R.string.plot_same_scale)) {
                val a = value(x0) ?: return@pill
                val b = value(x1) ?: return@pill
                val mid = ((value(y0) ?: 0.0) + (value(y1) ?: 0.0)) / 2
                val half = (b - a) * ratio / 2
                y0.setText(fmt(mid - half)); y1.setText(fmt(mid + half))
            },
        ))

        // ---- switches ----
        val axes = switch(R.string.plot_grid_axes, lines.none(::isAxesOff))
        val white = switch(R.string.plot_white_background, lines.lastOrNull { backgroundLine(it) != null }?.let(::backgroundLine) ?: false)
        content.addView(axes)
        content.addView(white)

        fun plainLines(): List<String> = exprs.text.toString().lines().map { it.trim() }
            .filter { it.isNotEmpty() && !isAxesOff(it) && backgroundLine(it) == null }
        // No function gives an empty frame (grid, axes, ticks) to write on. The core deletes a
        // plot with no lines at all, so an empty frame keeps one settings line: `background
        // none` is the default look, and the dialog hides it like the other settings lines.
        fun allLines(): List<String> {
            val settings = listOfNotNull(if (axes.isChecked) null else "axes off", if (white.isChecked) "background white" else null)
            val plain = plainLines()
            return if (plain.isEmpty() && settings.isEmpty()) listOf(EMPTY_FRAME) else plain + settings
        }
        fun windowValues(): List<Double>? = listOf(x0, x1, y0, y1).map { value(it) ?: return null }

        // ---- live preview ----
        val handler = Handler(Looper.getMainLooper())
        val update = Runnable {
            val w = windowValues()
            val l = allLines()
            val p = if (w != null) runCatching { doc.plotPreview(boxW.toDouble(), boxH.toDouble(), l, w[0], w[1], w[2], w[3]) }.getOrNull() else null
            preview.plot = p
            val err = p?.errors?.withIndex()?.firstOrNull { it.value.isNotEmpty() }
            when {
                w == null || (w[0] >= w[1] || w[2] >= w[3]) -> status(status, activity.getString(R.string.plot_bad_window), true)
                plainLines().isEmpty() -> status(status, activity.getString(R.string.plot_empty_hint), false)
                err != null -> status(status, activity.getString(R.string.plot_line_error, err.index + 1, err.value), true)
                else -> status(status, "", false)
            }
        }
        fun schedule() { handler.removeCallbacks(update); handler.postDelayed(update, 150) }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { schedule() }
        }
        for (f in listOf(exprs, x0, x1, y0, y1)) f.addTextChangedListener(watcher)
        // A typed `axes off` / `background white` line moves the switch.
        exprs.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val typed = s.toString().lines()
                if (typed.any(::isAxesOff)) axes.isChecked = false
                typed.lastOrNull { backgroundLine(it) != null }?.let { white.isChecked = backgroundLine(it)!! }
            }
        })
        axes.setOnCheckedChangeListener { _, _ -> schedule() }
        white.setOnCheckedChangeListener { _, _ -> schedule() }
        update.run()

        val builder = AlertDialog.Builder(activity)
            .setTitle(if (existing == null) R.string.add_plot else R.string.plot_edit_title)
            .setView(ScrollView(activity).apply { addView(content) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null)
        if (existing != null) builder.setNeutralButton(R.string.delete, null)
        val dialog = builder.create()
        dialog.setOnDismissListener {
            handler.removeCallbacks(update)
            // Close the keyboard with the dialog, so it does not cover the page.
            activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(exprs.windowToken, 0)
        }
        // The dialog shrinks above the keyboard (its content scrolls), so OK and Cancel stay
        // visible and tappable while typing, also on a phone.
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.show()
        exprs.requestFocus()
        exprs.setSelection(exprs.text.length)
        // OK checks first and keeps the dialog open on a bad window.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val w = windowValues()
            if (w == null || w[0] >= w[1] || w[2] >= w[3]) { toast(activity.getString(R.string.plot_bad_window)); return@setOnClickListener }
            val list = allLines()
            val result = runCatching {
                when {
                    existing != null -> { doc.setPlot(existing.id, list, w[0], w[1], w[2], w[3]); existing.id }
                    else -> doc.addPlot(x.toDouble(), y.toDouble(), boxW.toDouble(), boxH.toDouble(), list, w[0], w[1], w[2], w[3])
                }
            }
            if (result.isFailure) { toast(activity.getString(R.string.plot_bad_window)); return@setOnClickListener }
            dialog.dismiss()
            done()
        }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
            if (existing != null) runCatching { doc.setPlot(existing.id, emptyList(), existing.x0, existing.x1, existing.y0, existing.y1) }
            dialog.dismiss()
            done()
        }
    }

    private fun status(v: TextView, text: String, error: Boolean) {
        v.text = text
        v.setTextColor(activity.getColor(if (error) R.color.kahie_error else R.color.kahie_on_surface_muted))
    }

    private fun label(res: Int) = TextView(activity).apply {
        text = activity.getString(res)
        medium(13f)
        setTextColor(activity.getColor(R.color.kahie_on_surface_muted))
        setPadding(0, px(14f), 0, px(6f))
    }

    private fun chipRow(vararg chips: View): View {
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, px(4f), 0, 0) }
        for (c in chips) {
            row.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = px(8f) })
        }
        return HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    }

    private fun rangeRow(axis: String, from: EditText, to: EditText) = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(TextView(activity).apply {
            text = axis
            medium(16f)
            typeface = Typeface.create("serif", Typeface.ITALIC)
            minWidth = px(28f)
        })
        addView(from)
        addView(TextView(activity).apply { text = "…"; setPadding(px(8f), 0, px(8f), 0) })
        addView(to)
    }

    private fun switch(res: Int, on: Boolean) = Switch(activity).apply {
        text = activity.getString(res)
        isChecked = on
        minHeight = activity.resources.getDimensionPixelSize(R.dimen.kahie_touch)
    }

    /** Append an analysis line (E2.5) for function 1; the teacher can edit it. */
    private fun addAnalysis(field: EditText) {
        val items = listOf(
            R.drawable.ic_m_roots to R.string.plot_an_roots, R.drawable.ic_m_extrema to R.string.plot_an_extrema,
            R.drawable.ic_m_inflections to R.string.plot_an_inflections, R.drawable.ic_m_asymptotes to R.string.plot_an_asymptotes,
            R.drawable.ic_m_intersections to R.string.plot_an_intersections, R.drawable.ic_m_tangent to R.string.plot_an_tangent,
            R.drawable.ic_m_area to R.string.plot_an_area,
        ).map { (icon, label) -> MenuEntry(icon, activity.getString(label)) }
        val lines = arrayOf(
            R.string.plot_line_roots, R.string.plot_line_extrema, R.string.plot_line_inflections, R.string.plot_line_asymptotes,
            R.string.plot_line_intersections, R.string.plot_line_tangent, R.string.plot_line_area,
        )
        AlertDialog.Builder(activity)
            .setTitle(R.string.plot_analyse)
            .setAdapter(IconMenu.adapter(activity, items)) { _, which ->
                val cur = field.text.toString().trimEnd()
                field.setText(if (cur.isEmpty()) activity.getString(lines[which]) else cur + "\n" + activity.getString(lines[which]))
                field.setSelection(field.text.length)
            }
            .show()
    }

    private fun toast(msg: String) = Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()

    /**
     * The plot as it will look on the page: the paper pattern that lies under the box (it
     * shows through, as plots are transparent unless they ask for a white background).
     */
    private class Preview(ctx: Context, private val doc: PageDoc, private val box: RectF) : View(ctx) {
        var plot: PlotBlock? = null
            set(v) { field = v; invalidate() }
        private val paper = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG)
        private val corner = 12f * resources.displayMetrics.density
        private val clip = android.graphics.Path()
        private val template = runCatching { if (doc.isInfinite()) "blank" else doc.template() }.getOrDefault("blank")
        private val dims = runCatching { doc.pageDims() }.getOrNull()

        init {
            contentDescription = ctx.getString(R.string.plot_preview)
            elevation = 2f * resources.displayMetrics.density
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, corner)
                }
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            // The box's own proportions, at most 260 dp high (phones in landscape).
            val h = minOf((w * box.height() / box.width()).toInt(), (260 * resources.displayMetrics.density).toInt())
            setMeasuredDimension(w, h)
        }

        override fun onDraw(canvas: Canvas) {
            clip.reset()
            clip.addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), corner, corner, android.graphics.Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clip)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paper)
            // Fit the box into the view, centred.
            val s = minOf(width / box.width(), height / box.height())
            canvas.translate((width - box.width() * s) / 2, (height - box.height() * s) / 2)
            canvas.scale(s, s)
            canvas.save()
            canvas.clipRect(0f, 0f, box.width(), box.height())
            canvas.translate(-box.left, -box.top)
            line.strokeWidth = 0.75f
            if (dims != null && dims.size >= 2) Paper.draw(canvas, template, dims[0], dims[1], line)
            canvas.restore()
            plot?.let { PageRenderer.drawPlot(canvas, it, 1f / s) }
            canvas.restore()
        }
    }

    companion object {
        const val DEFAULT_W = 360f
        const val DEFAULT_H = 270f
        /** The one line of an empty frame (see `allLines`). */
        const val EMPTY_FRAME = "background none"

        private fun fmt(v: Double) = if (v == Math.rint(v)) v.toLong().toString() else "%.4f".format(java.util.Locale.ROOT, v).trimEnd('0').trimEnd('.')
        private fun value(f: EditText) = f.text.toString().trim().replace(',', '.').replace('−', '-').toDoubleOrNull()

        /** Same words as the core's `axes off` line (`nb_math::plot::parse_line`). */
        fun isAxesOff(line: String) = line.trim().lowercase().split(Regex("\\s+")).joinToString(" ") in setOf("axes off", "no axes", "sans axes", "hide axes")

        /** Same words as `nb_math::plot::background_line`: true = white, false = transparent, null = not such a line. */
        fun backgroundLine(line: String): Boolean? = when (line.trim().lowercase().split(Regex("\\s+")).joinToString(" ")) {
            "background white", "white background", "fond blanc", "opaque" -> true
            "background none", "background transparent", "transparent", "sans fond", "fond transparent" -> false
            else -> null
        }
    }
}
