package app.kahie

import kotlin.math.ceil
import kotlin.math.roundToInt

/** Horizontal ruling of a paper: the first writing line (page units, y down) and the distance between lines. */
class Ruling(val first: Float, val pitch: Float) {
    /** The ruling line nearest to `y`, never above the first line. */
    fun nearest(y: Float): Float = first + ((y - first) / pitch).coerceAtLeast(0f).roundToInt() * pitch

    /** Top for a text block whose first baseline (`ascent` below the top) sits on the ruling line nearest to the written baseline `y`. */
    fun topFor(y: Float, ascent: Float): Float = nearest(y) - ascent

    /** A height rounded up to whole lines, so what follows a tall block (an equation) starts on a line. */
    fun wholeLines(height: Float): Float = ceil((height / pitch - 0.02f).toDouble()).coerceAtLeast(1.0).toFloat() * pitch

    companion object {
        private const val MM = 794f / 210f

        /** The writing lines of a paper (see `Paper.draw`), or null when it has none to follow. */
        fun of(template: String): Ruling? = when (template) {
            "lined" -> Ruling(96f, 32f)
            "cornell" -> Ruling(120f, 32f)
            "wide" -> Ruling(32 * MM, 8 * MM)
            "seyes" -> Ruling(16 * MM, 8 * MM)
            "squares5" -> Ruling(5 * MM, 5 * MM)
            else -> null
        }
    }
}
