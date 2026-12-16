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

    class Type(val id: String, val name: Int)

    /** Patterns in picker order. */
    val types = listOf(
        Type("blank", R.string.paper_blank),
        Type("lined", R.string.paper_lined),
        Type("wide", R.string.paper_wide),
        Type("seyes", R.string.paper_seyes),
        Type("squares5", R.string.paper_squares5),
        Type("grid", R.string.paper_grid),
        Type("dots", R.string.paper_dots),
        Type("graph", R.string.paper_graph_blue),
        Type("graph_red", R.string.paper_graph_red),
        Type("graph_grey", R.string.paper_graph_grey),
        Type("cornell", R.string.paper_cornell),
        Type("music", R.string.paper_music),
    )

    val ids: List<String> get() = types.map { it.id }

    /** Draws the pattern on a page of `w` × `h` units with `p` (its strokeWidth is the hairline width). */
    fun draw(canvas: Canvas, template: String, w: Float, h: Float, p: Paint) {
        val hair = p.strokeWidth
        fun hline(y: Float, x0: Float = 0f, x1: Float = w) = canvas.drawLine(x0, y, x1, y, p)
        fun vline(x: Float, y0: Float = 0f, y1: Float = h) = canvas.drawLine(x, y0, x, y1, p)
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
            "dots" -> {
                colour(0xFFB8C0CC)
                repeat(24f, w, 24f) { _, x -> repeat(24f, h, 24f) { _, y -> canvas.drawCircle(x, y, 1.3f, p) } }
            }
        }
        p.strokeWidth = hair
    }

    /** Spacing (page units) to snap to on this paper; null without a grid (mirrors `nb_recog::snap::grid_step`). */
    fun gridStep(template: String): Float? = when (template) {
        "grid", "dots" -> 24f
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
        c.drawColor(Color.WHITE)
        val s = widthPx / 794f
        c.scale(s, s)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1f / s * 0.7f }
        draw(c, template, 794f, 1123f, p)
        return bmp
    }

    /** The paper picker: every pattern as a thumbnail with its name; tapping one applies it. */
    fun pick(a: Activity, current: String, onPick: (String) -> Unit, onSize: () -> Unit) {
        val dp = a.resources.displayMetrics.density
        val cols = if (a.resources.displayMetrics.widthPixels / dp >= 600f) 4 else 3
        val pad = (12 * dp).toInt()
        val avail = a.resources.displayMetrics.widthPixels - 2 * pad - (24 * dp).toInt()
        val cell = avail / cols
        val grid = GridLayout(a).apply { columnCount = cols }
        var dlg: AlertDialog? = null
        for (t in types) {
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
                    setColor(Color.WHITE)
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
