package app.kahie.maths

import android.graphics.Canvas
import android.graphics.Paint
import app.kahie.MathRenderer

/**
 * Draws a maths block in its box (0, 0, w, h), on the page, in thumbnails and in exports. A
 * formula MathJax could not typeset is never drawn as nothing or as a red error box: its source
 * is shown instead, after a ⚠, so the teacher sees what to fix.
 */
object MathDraw {
    private val sourcePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFC0392B.toInt() }

    /** False while the formula is still being rendered (the caller draws a placeholder). */
    fun draw(canvas: Canvas, r: MathRenderer.Result?, latex: String, w: Float, h: Float): Boolean {
        if (r == null) return false
        val pic = r.picture
        if (!r.error && pic != null && pic.width > 0 && pic.height > 0 && w > 0f && h > 0f) {
            canvas.save()
            canvas.scale(w / pic.width, h / pic.height)
            canvas.drawPicture(pic)
            canvas.restore()
        } else {
            drawSource(canvas, latex, w, h)
        }
        return true
    }

    /** `⚠ source` in red, as large as fits the box. */
    fun drawSource(canvas: Canvas, latex: String, w: Float, h: Float) {
        val text = sourceText(latex)
        sourcePaint.textSize = 100f
        val natural = sourcePaint.measureText(text).coerceAtLeast(1f)
        val size = minOf(h.coerceAtLeast(12f) * 0.7f, 100f * w.coerceAtLeast(24f) / natural).coerceAtLeast(4f)
        sourcePaint.textSize = size
        canvas.drawText(text, 0f, h.coerceAtLeast(size) / 2f + size * 0.35f, sourcePaint)
    }

    /** What is shown for a formula that does not typeset. */
    fun sourceText(latex: String): String = "⚠ " + latex.trim().replace(Regex("\\s+"), " ").ifEmpty { "?" }
}
