package app.kahie

import android.content.Context
import java.io.File

/**
 * The formulas the writer typed for their own ink, kept on this device only (never uploaded) as
 * training pairs for a maths reader of our own: one JSON object per line in `formula-corrections.jsonl`.
 */
object FormulaCorrections {
    private const val FILE = "formula-corrections.jsonl"

    /** One JSON line: the strokes as `[[x,y],...]` lists (page units, 1 decimal) and the LaTeX the writer typed. */
    fun line(strokes: List<List<Pair<Double, Double>>>, latex: String): String {
        val s = strokes.joinToString(",", "[", "]") { st ->
            st.joinToString(",", "[", "]") { (x, y) -> "[${fmt(x)},${fmt(y)}]" }
        }
        return "{\"latex\":${quote(latex)},\"strokes\":$s}"
    }

    private fun fmt(v: Double): String = (Math.round(v * 10) / 10.0).toString().removeSuffix(".0")

    private fun quote(t: String): String {
        val b = StringBuilder("\"")
        for (c in t) when {
            c == '"' -> b.append("\\\"")
            c == '\\' -> b.append("\\\\")
            c == '\n' -> b.append("\\n")
            c < ' ' -> b.append(String.format("\\u%04x", c.code))
            else -> b.append(c)
        }
        return b.append('"').toString()
    }

    /** Adds a pair to the private file of the app. */
    fun add(context: Context, strokes: List<List<Pair<Double, Double>>>, latex: String) {
        if (strokes.isEmpty() || latex.isBlank()) return
        runCatching { File(context.filesDir, FILE).appendText(line(strokes, latex.trim()) + "\n") }
    }

    /** How many pairs are stored. */
    fun count(context: Context): Int =
        runCatching { File(context.filesDir, FILE).useLines { it.count() } }.getOrDefault(0)
}
