package app.kahie

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View

/**
 * A small writing area that records the strokes, in dp from its top-left corner, and draws them.
 * With `baseline` (0..1 of the height) a guide line is drawn there. Used by the symbol sheet.
 */
class HandwritingPad(context: Context, private val baseline: Float? = null) : View(context) {
    val strokes = ArrayList<List<Pair<Double, Double>>>()
    private var current: MutableList<Pair<Double, Double>>? = null
    private val d = resources.displayMetrics.density
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.kahie_on_surface)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2.5f * d
    }
    private val guide = Paint().apply { color = 0xFFC9D8F0.toInt(); strokeWidth = d }
    private val frame = Paint().apply { color = 0xFFC9D8F0.toInt(); style = Paint.Style.STROKE; strokeWidth = d }

    /** Called when a stroke is added or the pad is cleared. */
    var onChange: () -> Unit = {}

    /** The baseline height in dp, or 0 when there is none. */
    fun baselineDp(): Double = if (baseline == null) 0.0 else baseline * height / d.toDouble()

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                current = mutableListOf((e.x / d).toDouble() to (e.y / d).toDouble())
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.historySize) current?.add((e.getHistoricalX(i) / d).toDouble() to (e.getHistoricalY(i) / d).toDouble())
                current?.add((e.x / d).toDouble() to (e.y / d).toDouble())
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                current?.let { strokes.add(it) }
                current = null
                onChange()
            }
        }
        invalidate()
        return true
    }

    fun setStrokes(list: List<List<Pair<Double, Double>>>) { strokes.clear(); strokes.addAll(list); invalidate() }

    fun clear() { strokes.clear(); current = null; invalidate(); onChange() }

    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width - 1f, height - 1f, frame)
        if (baseline != null) c.drawLine(0f, baseline * height, width.toFloat(), baseline * height, guide)
        for (s in strokes + listOfNotNull(current)) {
            if (s.isEmpty()) continue
            if (s.size == 1) { c.drawPoint((s[0].first * d).toFloat(), (s[0].second * d).toFloat(), ink); continue }
            val p = Path().apply {
                moveTo((s[0].first * d).toFloat(), (s[0].second * d).toFloat())
                for (k in 1 until s.size) lineTo((s[k].first * d).toFloat(), (s[k].second * d).toFloat())
            }
            c.drawPath(p, ink)
        }
    }
}
