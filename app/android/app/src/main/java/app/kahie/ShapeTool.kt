package app.kahie

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import uniffi.nb_ffi.FigureView
import uniffi.nb_ffi.InkTool
import uniffi.nb_ffi.PageDoc
import kotlin.math.hypot

/**
 * The shape tool (2026-12-17): a drag draws the chosen figure (segment, arrow, triangle, square,
 * regular polygon, circle, ellipse, Bézier curve, …); free polygons and polylines are placed
 * corner by corner. The last figure drawn, or one tapped, shows its points: dragging one changes
 * the figure (a triangle's vertex, a circle's radius, a curve's control point), and tapping the
 * figure again opens its measures ([onFigureTap]). Geometry, snapping and measures come from the
 * core (`shapes.rs`); this class keeps the gesture and draws the overlay in page units.
 */
class ShapeTool(private val ctx: Context, private val density: Float) {
    /** The kind drawn by the next drag (one of `shapeKinds()`). */
    var kind = "triangle"
    /** Sides of the next regular polygon. */
    var sides = 5
    /** Advanced shapes (conics' foci, directrices, equations) are turned on. */
    var advanced = false
    /** Line style of the next shape: `solid`, `dashed` or `dotted` (see [LineStyles]). */
    var lineStyle = ToolSettings.SOLID
    /** Advanced: stretch of the dashes and of the gaps (or the space between dots) of [lineStyle], 1 = usual. */
    var dashLength = 1f
    var dashGap = 1f
    /** The figure whose points show, and can be dragged. */
    var active: String? = null
        private set
    private var activeView: FigureView? = null
    /** The figure (being drawn, or as it will be after the drag) shown over the page. */
    private var preview: FigureView? = null
    /** Corners placed so far of a free polygon or polyline (x0, y0, x1, y1, …). */
    private val placed = ArrayList<Double>()

    /** The figure was tapped again: show its measures. */
    var onFigureTap: (String) -> Unit = {}
    /** A figure was added or changed (one undo step). */
    var onChanged: () -> Unit = {}

    private enum class Mode { NONE, DRAW, HANDLE, POINT }
    private var mode = Mode.NONE
    private var handle = -1
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false

    val byPoints get() = PointShape.byPoints(kind)

    /** Key of the stored figure to leave out while it is being dragged (its preview stands in). */
    val hiddenKey: String? get() = if (mode == Mode.HANDLE && moved) activeView?.item?.key else null

    private val accent = ctx.getColor(R.color.kahie_accent)
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent; style = Paint.Style.FILL }
    private val handleRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE }
    private val handleHollow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent; style = Paint.Style.STROKE }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC6B6F78.toInt(); style = Paint.Style.STROKE }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2B59C3.toInt() }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6FFFFFF.toInt() }
    private val pillText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1D1D1F.toInt() }

    /** Forget the gesture and the active figure (another page, another tool). */
    fun reset() {
        mode = Mode.NONE
        preview = null
        placed.clear()
        active = null
        activeView = null
    }

    /** Show the points of figure [id] (or none). */
    fun activate(d: PageDoc?, id: String?) {
        active = id
        activeView = id?.let { d?.figureView(it, advanced) }
        if (activeView == null) active = null
    }

    /** The page changed (undo, sync): read the active figure again. */
    fun sync(d: PageDoc?) {
        if (mode == Mode.HANDLE) return
        activate(d, active)
    }

    /** Snap radius in page units for the zoom [s] (screen px per page unit). */
    private fun radius(s: Float) = (12f * density / s).toDouble()

    /**
     * One pointer event at page point (x, y), zoom [s]. [snap]: snap to corners, the grid and 15°.
     * Returns true when the overlay changed.
     */
    fun touch(d: PageDoc, action: Int, x: Float, y: Float, s: Float, snap: Boolean, tool: InkTool, color: Int, width: Double): Boolean {
        val c = color.toUInt()
        // The core reads the style for the previews and the shape added (a pen stroke sets its own).
        LineStyles.apply(d, lineStyle, dashLength, dashGap)
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                downX = x; downY = y; lastX = x; lastY = y
                moved = false
                handle = activeView?.let { nearestHandle(it, x, y, 22f * density / s) } ?: -1
                mode = when {
                    handle >= 0 -> Mode.HANDLE
                    byPoints -> Mode.POINT
                    else -> Mode.DRAW
                }
                if (mode == Mode.POINT && placed.isNotEmpty()) preview = d.shapePreviewPoints(kind, placed + listOf(x.toDouble(), y.toDouble()), snap, radius(s), advanced, c, width)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                lastX = x; lastY = y
                if (!moved && hypot(x - downX, y - downY) * s < 6f * density) return false
                moved = true
                preview = when (mode) {
                    Mode.HANDLE -> d.figureDrag(active!!, handle.toUInt(), x.toDouble(), y.toDouble(), snap, radius(s), advanced)
                    Mode.DRAW -> d.shapePreview(kind, downX.toDouble(), downY.toDouble(), x.toDouble(), y.toDouble(), sides.toUInt(), snap, radius(s), advanced, c, width)
                    Mode.POINT -> if (placed.isEmpty()) preview
                        else d.shapePreviewPoints(kind, placed + listOf(x.toDouble(), y.toDouble()), snap, radius(s), advanced, c, width)
                    Mode.NONE -> null
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val m = mode
                mode = Mode.NONE
                when (m) {
                    Mode.HANDLE -> {
                        preview = null
                        val id = active!!
                        if (moved) {
                            if (d.figureDrop(id, handle.toUInt(), x.toDouble(), y.toDouble(), snap, radius(s))) onChanged()
                            activate(d, id)
                        } else {
                            onFigureTap(id)
                        }
                    }
                    Mode.DRAW -> {
                        preview = null
                        if (moved) {
                            val id = d.addShape(kind, downX.toDouble(), downY.toDouble(), x.toDouble(), y.toDouble(), sides.toUInt(), snap, radius(s), tool, c, width)
                            if (id != null) { activate(d, id); onChanged() }
                        } else {
                            tapFigure(d, x, y, s)
                        }
                    }
                    Mode.POINT -> placePoint(d, x, y, s, snap, tool, c, width)
                    Mode.NONE -> {}
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                mode = Mode.NONE
                preview = if (placed.isEmpty()) null else d.shapePreviewPoints(kind, placed.toList(), snap, radius(s), advanced, c, width)
                return true
            }
        }
        return false
    }

    /** A tap that drew nothing: the figure under it shows its points, or its measures if it already did. */
    private fun tapFigure(d: PageDoc, x: Float, y: Float, s: Float) {
        val id = d.figureAt(x.toDouble(), y.toDouble(), (10f * density / s).toDouble())
        if (id != null && id == active) onFigureTap(id) else activate(d, id)
    }

    private fun placePoint(d: PageDoc, x: Float, y: Float, s: Float, snap: Boolean, tool: InkTool, c: UInt, width: Double) {
        if (placed.isEmpty() && !moved) {
            // A tap on a figure with nothing placed yet shows that figure instead of starting one.
            val id = d.figureAt(x.toDouble(), y.toDouble(), (10f * density / s).toDouble())
            if (id != null) {
                tapFigure(d, x, y, s)
                return
            }
        }
        val p = if (snap) d.shapeSnapPoint(placed.toList(), x.toDouble(), y.toDouble(), radius(s)) else listOf(x, y)
        val px = p.getOrNull(0)?.toDouble() ?: x.toDouble()
        val py = p.getOrNull(1)?.toDouble() ?: y.toDouble()
        when (PointShape.next(kind, placed, px, py, (14f * density / s).toDouble())) {
            PointShape.Step.ADD -> {
                placed += listOf(px, py)
                activate(d, null)
                preview = d.shapePreviewPoints(kind, placed.toList(), false, 0.0, advanced, c, width)
            }
            PointShape.Step.FINISH -> finish(d, tool, c, width)
            PointShape.Step.IGNORE -> {}
        }
    }

    /** Add the free polygon or polyline placed so far, if it has enough corners. */
    fun finish(d: PageDoc?, tool: InkTool, color: UInt, width: Double) {
        val pts = placed.toList()
        placed.clear()
        preview = null
        if (d == null || pts.isEmpty()) return
        LineStyles.apply(d, lineStyle, dashLength, dashGap)
        val id = d.addShapePoints(kind, pts, false, 0.0, tool, color, width)
        if (id != null) { activate(d, id); onChanged() }
    }

    /** Corners are being placed (the bar can offer to finish). */
    val placing get() = placed.isNotEmpty()

    private fun nearestHandle(v: FigureView, x: Float, y: Float, r: Float): Int {
        var best = -1
        var bestD = r
        v.handles.forEachIndexed { i, h ->
            val dd = hypot(h.x - x, h.y - y)
            if (dd <= bestD) { best = i; bestD = dd }
        }
        return best
    }

    /** The overlay, on a canvas in page units at zoom [s]. */
    fun draw(canvas: Canvas, s: Float) {
        val u = density / s
        val shown = preview ?: activeView
        preview?.let { drawFigure(canvas, it) }
        if (shown != null) {
            drawGuides(canvas, shown, u)
            drawHandles(canvas, shown, u)
        }
        // Corners already placed of a polygon being drawn.
        var i = 0
        while (i + 1 < placed.size) {
            canvas.drawCircle(placed[i].toFloat(), placed[i + 1].toFloat(), 4f * u, handleFill)
            i += 2
        }
        if (preview != null && (mode == Mode.DRAW || mode == Mode.HANDLE || mode == Mode.POINT) && moved) {
            drawReading(canvas, preview!!, lastX, lastY, u)
        }
    }

    private fun drawFigure(canvas: Canvas, v: FigureView) {
        val g = v.item
        val path = Path()
        Coords.addTo(path, g.coords, g.closed)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = (g.color.toInt() and 0xFFFFFF) or (0xFF shl 24)
            style = Paint.Style.STROKE
            strokeWidth = g.width
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(path, paint)
    }

    private fun drawGuides(canvas: Canvas, v: FigureView, u: Float) {
        guidePaint.strokeWidth = 1.2f * u
        guidePaint.pathEffect = DashPathEffect(floatArrayOf(5f * u, 4f * u), 0f)
        labelPaint.textSize = 13f * u
        // Labels go outside the figure, away from the middle of its points.
        val hs = v.handles
        val mx = if (hs.isEmpty()) 0f else hs.map { it.x }.average().toFloat()
        val my = if (hs.isEmpty()) 0f else hs.map { it.y }.average().toFloat()
        for (g in v.info.guides) {
            if (g.line) {
                canvas.drawLine(g.x0, g.y0, g.x1, g.y1, guidePaint)
                if (g.label.isNotEmpty()) canvas.drawText(g.label, g.x1 + 4f * u, g.y1 - 4f * u, labelPaint)
            } else {
                canvas.drawCircle(g.x0, g.y0, 2.5f * u, labelPaint)
                if (g.label.isEmpty()) continue
                val dx = g.x0 - mx
                val dy = g.y0 - my
                val n = hypot(dx, dy).takeIf { it > 1e-3f } ?: 1f
                val off = 12f * u
                val w = labelPaint.measureText(g.label)
                val tx = g.x0 + dx / n * off - w / 2
                val ty = g.y0 + dy / n * off + labelPaint.textSize / 3
                canvas.drawText(g.label, tx, ty, labelPaint)
            }
        }
    }

    private fun drawHandles(canvas: Canvas, v: FigureView, u: Float) {
        handleRing.strokeWidth = 1.5f * u
        handleHollow.strokeWidth = 2f * u
        val r = 6f * u
        for (h in v.handles) {
            when (h.kind) {
                "control" -> {
                    canvas.drawCircle(h.x, h.y, r, handleRing.apply { style = Paint.Style.FILL })
                    handleRing.style = Paint.Style.STROKE
                    canvas.drawCircle(h.x, h.y, r, handleHollow)
                }
                "centre" -> {
                    canvas.drawRect(h.x - r, h.y - r, h.x + r, h.y + r, handleHollow)
                    canvas.drawCircle(h.x, h.y, 1.5f * u, handleFill)
                }
                "size" -> {
                    canvas.drawRect(h.x - r * 0.8f, h.y - r * 0.8f, h.x + r * 0.8f, h.y + r * 0.8f, handleFill)
                    canvas.drawRect(h.x - r * 0.8f, h.y - r * 0.8f, h.x + r * 0.8f, h.y + r * 0.8f, handleRing)
                }
                else -> {
                    canvas.drawCircle(h.x, h.y, r, handleFill)
                    canvas.drawCircle(h.x, h.y, r, handleRing)
                }
            }
        }
    }

    /** The main measures next to the pen while drawing or dragging (side, angle, radius…). */
    private fun drawReading(canvas: Canvas, v: FigureView, x: Float, y: Float, u: Float) {
        val text = FigureText.reading(v.info.kind, v.info.values.map { FigureText.Value(it.key, it.value, it.unit) }) ?: return
        pillText.textSize = 14f * u
        val w = pillText.measureText(text)
        val pad = 6f * u
        val left = x + 18f * u
        val top = y - 40f * u
        val rect = RectF(left, top, left + w + 2 * pad, top + pillText.textSize + 2 * pad)
        canvas.drawRoundRect(rect, 8f * u, 8f * u, pillPaint)
        canvas.drawText(text, left + pad, top + pad + pillText.textSize * 0.85f, pillText)
    }
}

/** Placing the corners of a free polygon or polyline, one tap each. Plain Kotlin (`PointShapeTest`). */
object PointShape {
    enum class Step { ADD, FINISH, IGNORE }

    fun byPoints(kind: String) = kind == "free_polygon" || kind == "polyline"

    /**
     * What a tap at (x, y) does with [placed] corners (x0, y0, …) within [near] page units: on the
     * first corner (3 or more placed) it closes a polygon; on the last corner it finishes (2 or more
     * for a polyline, 3 for a polygon); another tap on the last one with too few is ignored.
     */
    fun next(kind: String, placed: List<Double>, x: Double, y: Double, near: Double): Step {
        val n = placed.size / 2
        if (n == 0) return Step.ADD
        val min = if (kind == "polyline") 2 else 3
        val onLast = hypotD(placed[placed.size - 2] - x, placed[placed.size - 1] - y) <= near
        val onFirst = hypotD(placed[0] - x, placed[1] - y) <= near
        return when {
            onFirst && n >= 3 && kind == "free_polygon" -> Step.FINISH
            onLast && n >= min -> Step.FINISH
            onLast -> Step.IGNORE
            else -> Step.ADD
        }
    }

    private fun hypotD(a: Double, b: Double) = kotlin.math.sqrt(a * a + b * b)
}

/** How measures read: numbers, units and the short reading by the pen. Plain Kotlin (`PointShapeTest`). */
object FigureText {
    data class Value(val key: String, val value: Double, val unit: String)

    /** `3.5 cm`, `12 cm²`, `60°`, `5`; at most two decimals, a comma where the language uses one. */
    fun format(v: Double, unit: String, locale: java.util.Locale = java.util.Locale.getDefault()): String {
        val n = number(v, if (unit == "count") 0 else 2, locale)
        return when (unit) {
            "cm" -> "$n cm"
            "cm2" -> "$n cm²"
            "deg" -> "$n°"
            else -> n
        }
    }

    /** The unit written after a typed value: `cm`, `cm²`, `°` or nothing. */
    fun unit(unit: String) = when (unit) { "cm" -> "cm"; "cm2" -> "cm²"; "deg" -> "°"; else -> "" }

    fun number(v: Double, decimals: Int, locale: java.util.Locale = java.util.Locale.getDefault()): String {
        val f = java.text.NumberFormat.getNumberInstance(locale)
        f.maximumFractionDigits = decimals
        f.minimumFractionDigits = 0
        f.isGroupingUsed = false
        // A value that rounds to zero reads 0, not -0.
        val tiny = 0.5 * Math.pow(10.0, -decimals.toDouble())
        return f.format(if (kotlin.math.abs(v) < tiny) 0.0 else v)
    }

    /** A typed number: a comma or a point for the decimals, spaces ignored; null if not a number. */
    fun parse(text: String): Double? = text.trim().replace(" ", "").replace('\u00a0'.toString(), "").replace(',', '.')
        .takeIf { it.isNotEmpty() }?.toDoubleOrNull()?.takeIf { it.isFinite() }

    /** Which measures show by the pen for each kind. */
    private val live = mapOf(
        "segment" to listOf("length", "angle"),
        "arrow" to listOf("length", "angle"),
        "double_arrow" to listOf("length", "angle"),
        "triangle" to listOf("angle_a", "angle_b", "angle_c"),
        "rectangle" to listOf("width", "height"),
        "square" to listOf("side"),
        "polygon" to listOf("side", "radius"),
        "circle" to listOf("radius"),
        "ellipse" to listOf("axis_a", "axis_b"),
        "free_polygon" to listOf("perimeter"),
        "polyline" to listOf("length"),
        "bezier" to listOf("length"),
        "quadratic" to listOf("length"),
        "parabola" to listOf("p"),
        "hyperbola" to listOf("axis_a", "axis_b"),
    )

    /** The reading by the pen, such as `5 cm · 30°`, or null when the kind has none. */
    fun reading(kind: String, values: List<Value>, locale: java.util.Locale = java.util.Locale.getDefault()): String? {
        val keys = live[kind] ?: return null
        val parts = keys.mapNotNull { k -> values.firstOrNull { it.key == k }?.let { format(it.value, it.unit, locale) } }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }
}
