package app.kahie

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Paper patterns, drawn in one place for the screen, PNG/PDF/SVG export and the picker's
 * thumbnails. Page units are 1/96 inch, so 1 mm = [MM] units on every paper size.
 * Dimensions follow common school paper: Seyès (8 mm squares divided in 2 mm lines), small
 * squares (5 mm) with a red margin, wide ruled (8 mm) with a pink margin, millimetre paper
 * in red or grey (1/5/10 mm), as well as the older blue millimetre, grid, dots, Cornell and music.
 */
object Paper {
    const val MM = 794f / 210f

    /**
     * [extra] papers are offered in the picker only with Kahie Extras on; a page that uses one always draws it. The
     * basic ones (blank, lined, squared, dotted, Seyès, Cornell) are the same as Kahie Web's default papers, and the
     * extra ones are the same as the web Extras' (`app/web/src/extras/papers.js`).
     */
    class Type(val id: String, val name: Int, val extra: Boolean = false)

    /** Patterns in picker order. */
    val types = listOf(
        Type("blank", R.string.paper_blank),
        Type("lined", R.string.paper_lined),
        Type("wide", R.string.paper_wide, extra = true),
        Type("seyes", R.string.paper_seyes),
        Type("squares5", R.string.paper_squares5, extra = true),
        Type("grid", R.string.paper_grid),
        Type("dots", R.string.paper_dots),
        Type("axes", R.string.paper_axes),
        Type("graph", R.string.paper_graph_blue, extra = true),
        Type("graph_red", R.string.paper_graph_red, extra = true),
        Type("graph_grey", R.string.paper_graph_grey, extra = true),
        Type("cornell", R.string.paper_cornell),
        Type("chalk_black", R.string.paper_chalk_black),
        Type("chalk_green", R.string.paper_chalk_green),
        Type("chalk_grey", R.string.paper_chalk_grey),
        Type("music", R.string.paper_music, extra = true),
        Type("planner", R.string.paper_planner, extra = true),
        Type("checklist", R.string.paper_checklist, extra = true),
        Type("meeting", R.string.paper_meeting, extra = true),
    )

    /** What the picker lists: the basic papers, plus the extra ones when [extras] is on or one of them is [current]. */
    fun offered(extras: Boolean, current: String): List<Type> = types.filter { !it.extra || extras || it.id == current }

    /** Words printed on the papers that have some (planner, checklist, meeting), in the app's language; set by [setLabels]. */
    @Volatile private var labels: Map<String, String> = emptyMap()
    @Volatile private var days: List<String> = emptyList()

    fun setLabels(a: Activity) {
        labels = mapOf(
            "todo" to a.getString(R.string.paper_lbl_todo),
            "planner" to a.getString(R.string.paper_lbl_planner),
            "meeting" to a.getString(R.string.paper_lbl_meeting),
            "date" to a.getString(R.string.paper_lbl_date),
            "people" to a.getString(R.string.paper_lbl_people),
            "agenda" to a.getString(R.string.paper_lbl_agenda),
            "notes" to a.getString(R.string.paper_lbl_notes),
            "actions" to a.getString(R.string.paper_lbl_actions),
        )
        val loc = a.resources.configuration.locales[0]
        days = java.time.DayOfWeek.entries.map { d ->
            d.getDisplayName(java.time.format.TextStyle.FULL, loc).replaceFirstChar { it.titlecase(loc) }
        }
    }

    /** Colour of the sheet itself: white, except on the chalkboards. */
    fun background(template: String): Int = when (template) {
        "chalk_black" -> 0xFF1C1F1D.toInt()
        "chalk_green" -> 0xFF2B5A43.toInt()
        "chalk_grey" -> 0xFF3D4348.toInt()
        else -> Color.WHITE
    }

    val ids: List<String> get() = types.map { it.id }

    /** Draws the pattern on a page of `w` × `h` units with `p` (its strokeWidth is the hairline width). */
    fun draw(canvas: Canvas, template: String, w: Float, h: Float, p: Paint) {
        val hair = p.strokeWidth
        val style0 = p.style
        fun hline(y: Float, x0: Float = 0f, x1: Float = w) = canvas.drawLine(x0, y, x1, y, p)
        fun vline(x: Float, y0: Float = 0f, y1: Float = h) = canvas.drawLine(x, y0, x, y1, p)
        fun square(x: Float, y: Float, n: Float) { p.style = Paint.Style.STROKE; canvas.drawRect(x, y, x + n, y + n, p); p.style = style0 }
        fun colour(c: Long, width: Float = 1f) { p.color = c.toInt(); p.strokeWidth = hair * width }
        /** Lines every `step` from `from` while below `to`; `every(i)` picks the style of line i. */
        fun repeat(from: Float, to: Float, step: Float, each: (Int, Float) -> Unit) {
            var i = 0
            var v = from
            while (v <= to + 0.01f) { each(i, v); v += step; i++ }
        }
        when (template) {
            "lined" -> {
                colour(0xFFC9D8F0)
                repeat(96f, h, 32f) { _, y -> hline(y) }
                colour(0xFFF0B4B4)
                vline(80f)
            }
            "wide" -> {
                // Wide ruled, 8 mm, blank header, pink margin.
                colour(0xFF9ED8F0)
                repeat(32 * MM, h - 6 * MM, 8 * MM) { _, y -> hline(y) }
                colour(0xFFF08CC8, 1.3f)
                vline(24 * MM)
            }
            "seyes" -> {
                // Seyès, as on a real cahier: 8 mm squares divided into 2 mm lines. The ruling
                // opens with the three thin lines of a square above the first heavy line and closes
                // with a heavy line and two thin lines, about one square above the bottom edge. The
                // vertical lines run the full height, edge to edge, and start at the red margin
                // line four squares in: the margin itself has only the horizontal ruling. Heavy
                // lines stay at 16 mm + 8 mm × k, where they have always been, so ink already
                // written on Seyès pages still sits on its lines.
                val firstHeavy = 16 * MM
                val margin = 32 * MM
                val square = 8 * MM
                val top = firstHeavy - 6 * MM
                // Last line: two thin lines below a heavy line, as close as can be to 8 mm from the edge.
                val squares = Math.round((h - 8 * MM - (firstHeavy + 4 * MM)) / square).coerceAtLeast(0)
                val bottom = firstHeavy + 4 * MM + squares * square
                colour(0xFFD3DBF0)
                repeat(top, bottom, 2 * MM) { i, y -> if (i % 4 != 3) hline(y) }
                colour(0xFF9FAFD9, 1.2f)
                repeat(firstHeavy, bottom, square) { _, y -> hline(y) }
                repeat(margin + square, w, square) { _, x -> vline(x) }
                colour(0xFFE0707A, 1.4f)
                vline(margin)
            }
            "squares5" -> {
                colour(0xFFB4C6E6)
                repeat(0f, w, 5 * MM) { _, x -> vline(x) }
                repeat(0f, h, 5 * MM) { _, y -> hline(y) }
                colour(0xFFE0707A, 1.4f)
                vline(25 * MM)
            }
            "grid" -> {
                colour(0xFFDDE3EE)
                repeat(24f, w, 24f) { _, x -> vline(x) }
                repeat(24f, h, 24f) { _, y -> hline(y) }
            }
            "axes" -> {
                // Squared paper with a centred pair of axes on the grid lines (the same paper as on the web).
                colour(0xFFDDE3EE)
                repeat(24f, w, 24f) { _, x -> vline(x) }
                repeat(24f, h, 24f) { _, y -> hline(y) }
                colour(0xFF6B7280, 1.5f)
                vline(Math.round(w / 2 / 24f) * 24f)
                hline(Math.round(h / 2 / 24f) * 24f)
            }
            "graph" -> {
                repeat(0f, w, MM) { i, x -> colour(if (i % 10 == 0) 0xFFB9CBE4 else 0xFFE4ECF6); vline(x) }
                repeat(0f, h, MM) { i, y -> colour(if (i % 10 == 0) 0xFFB9CBE4 else 0xFFE4ECF6); hline(y) }
            }
            "graph_red" -> {
                // Millimetre paper: 1 mm, 5 mm and 10 mm lines.
                fun style(i: Int) = when {
                    i % 10 == 0 -> colour(0xFFE86A6A, 1.7f)
                    i % 5 == 0 -> colour(0xFFF09A9A, 1.2f)
                    else -> colour(0xFFF8CBCB)
                }
                repeat(0f, w, MM) { i, x -> style(i); vline(x) }
                repeat(0f, h, MM) { i, y -> style(i); hline(y) }
            }
            "graph_grey" -> {
                // Engineering paper: 2 mm lines, bold every 10 mm, white margin.
                val m = 15 * MM
                fun style(i: Int) = if (i % 5 == 0) colour(0xFF7D838D, 1.4f) else colour(0xFFCDD1D8)
                repeat(m, w - m, 2 * MM) { i, x -> style(i); vline(x, m, h - m) }
                repeat(m, h - m, 2 * MM) { i, y -> style(i); hline(y, m, w - m) }
            }
            "music" -> {
                colour(0xFF9AA3B2)
                var top = 80f
                while (top + 40f < h - 40f) {
                    for (k in 0 until 5) hline(top + k * 10f, 40f, w - 40f)
                    top += 90f
                }
            }
            "cornell" -> {
                colour(0xFFC9D8F0)
                repeat(120f, h - 220f, 32f) { _, y -> hline(y) }
                colour(0xFF9AA3B2)
                vline(220f, 0f, h - 220f)
                hline(h - 220f)
            }
            "planner" -> {
                // Weekly planner: a title line, then seven rows with the day's name.
                val m = 48f; val top = 110f; val rows = 7
                val rh = (h - m - top) / rows
                val labelW = 128f
                colour(0xFFA9B4C9, 1.2f); hline(68f, m + 100f, w - m)
                colour(0xFF8AA0C8, 1.5f); hline(top, m, w - m); vline(m + labelW, top, h - m)
                colour(0xFFCFD8E8)
                for (i in 1..rows) hline(top + i * rh, m, w - m)
                label(canvas, labels["planner"], m, 72f, 18f, 0xFF5D6677)
                for (i in 0 until rows) label(canvas, days.getOrNull(i), m + 8f, top + i * rh + 24f, 14f)
            }
            "checklist" -> {
                val m = 56f; val top = 100f; val step = 44f
                colour(0xFFA9B4C9, 1.2f); hline(76f, m, w - m)
                var y = top
                while (y < h - m) {
                    colour(0xFFA9B4C9, 1.2f)
                    square(m, y + 8f, 18f)
                    colour(0xFFCFD8E8); hline(y + 26f, m + 34f, w - m)
                    y += step
                }
                label(canvas, labels["todo"], m, 66f, 20f, 0xFF5D6677)
            }
            "meeting" -> {
                val m = 48f; val col = Math.round(w * 0.36f).toFloat(); val lab = 120f
                for ((k, y) in listOf("meeting" to 70f, "date" to 106f, "people" to 142f)) {
                    label(canvas, labels[k], m, y - 6f, 13f)
                    colour(0xFFA9B4C9, 1.2f); hline(y, m + lab, w - m)
                }
                val top = 180f; val split = Math.round(h * 0.72f).toFloat()
                colour(0xFF8AA0C8, 1.5f); hline(top, m, w - m); hline(split, m, w - m)
                colour(0xFF8AA0C8, 1.2f); vline(col, top, split)
                label(canvas, labels["agenda"], m + 4f, top + 22f, 13f)
                label(canvas, labels["notes"], col + 12f, top + 22f, 13f)
                label(canvas, labels["actions"], m + 4f, split + 22f, 13f)
                var y = split + 52f
                while (y < h - m) {
                    colour(0xFFA9B4C9, 1.2f)
                    square(m + 4f, y - 16f, 16f)
                    colour(0xFFCFD8E8); hline(y, m + 30f, w - m)
                    y += 38f
                }
            }
            "dots" -> {
                colour(0xFFB8C0CC)
                repeat(24f, w, 24f) { _, x -> repeat(24f, h, 24f) { _, y -> canvas.drawCircle(x, y, 1.3f, p) } }
            }
        }
        p.strokeWidth = hair
        p.style = style0
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** A quiet printed word on the paper (never in the way of writing). */
    private fun label(canvas: Canvas, text: String?, x: Float, y: Float, size: Float, colour: Long = 0xFF8B93A3) {
        if (text.isNullOrEmpty()) return
        labelPaint.color = colour.toInt()
        labelPaint.textSize = size
        canvas.drawText(text, x, y, labelPaint)
    }

    /** Spacing (page units) to snap to on this paper; null without a grid (mirrors `nb_recog::snap::grid_step`). */
    fun gridStep(template: String): Float? = when (template) {
        "grid", "dots", "axes" -> 24f
        "graph" -> 5 * MM
        "graph_red", "graph_grey" -> 5 * MM
        "squares5" -> 5 * MM
        "seyes" -> 8 * MM
        else -> null
    }

    /** A small picture of the pattern on an A4 portrait page, for the picker. */
    fun thumbnail(template: String, widthPx: Int): Bitmap {
        val h = (widthPx * 297f / 210f).toInt()
        val bmp = Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(background(template))
        val s = widthPx / 794f
        c.scale(s, s)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1f / s * 0.7f }
        draw(c, template, 794f, 1123f, p)
        return bmp
    }

    /** The paper picker: every pattern as a thumbnail with its name; tapping one applies it. */
    fun pick(a: Activity, current: String, extras: Boolean, onPick: (String) -> Unit, onSize: () -> Unit) {
        val dp = a.resources.displayMetrics.density
        val cols = if (a.resources.displayMetrics.widthPixels / dp >= 600f) 4 else 3
        val pad = (12 * dp).toInt()
        val avail = a.resources.displayMetrics.widthPixels - 2 * pad - (24 * dp).toInt()
        val cell = avail / cols
        val grid = GridLayout(a).apply { columnCount = cols }
        var dlg: AlertDialog? = null
        for (t in offered(extras, current)) {
            val sel = t.id == current
            val item = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(pad / 3, pad / 3, pad / 3, pad / 3)
                isClickable = true
                isFocusable = true
                contentDescription = a.getString(t.name)
                setOnClickListener { dlg?.dismiss(); onPick(t.id) }
            }
            val thumbW = cell - pad
            item.addView(ImageView(a).apply {
                setImageBitmap(thumbnail(t.id, thumbW))
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = GradientDrawable().apply {
                    setColor(background(t.id))
                    setStroke(((if (sel) 3 else 1) * dp).toInt(), a.getColor(if (sel) R.color.kahie_accent else R.color.kahie_divider))
                    cornerRadius = 4 * dp
                }
                setPadding(2, 2, 2, 2)
            }, LinearLayout.LayoutParams(thumbW, (thumbW * 297f / 210f).toInt()))
            item.addView(TextView(a).apply {
                text = a.getString(t.name)
                gravity = Gravity.CENTER
                textSize = 12f
                maxLines = 2
                setTextColor(a.getColor(if (sel) R.color.kahie_accent else R.color.kahie_on_surface))
                setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
            }, LinearLayout.LayoutParams(thumbW, ViewGroup.LayoutParams.WRAP_CONTENT))
            grid.addView(item, GridLayout.LayoutParams().apply { width = cell })
        }
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, 0)
            addView(grid)
        }
        dlg = AlertDialog.Builder(a)
            .setTitle(R.string.paper)
            .setView(ScrollView(a).apply { addView(box) })
            .setNeutralButton(R.string.paper_size) { _, _ -> onSize() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
