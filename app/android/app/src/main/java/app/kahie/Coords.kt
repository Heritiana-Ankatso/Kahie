package app.kahie

import android.graphics.Path

/**
 * The core's geometry (`RenderItem.coords`: x0, y0, x1, y1, …). A drawn figure can have several
 * pieces (a hyperbola's two branches, an arrow and its head): a NaN pair between two pieces lifts
 * the pen. [pieces] is plain Kotlin, unit-tested on the JVM (`CoordsTest`).
 */
object Coords {
    /** Index ranges (into the coordinate list, even starts) of the pieces, each at least one point. */
    fun pieces(c: List<Float>): List<IntRange> {
        val out = ArrayList<IntRange>()
        var start = -1
        var i = 0
        while (i + 1 < c.size) {
            val gap = c[i].isNaN() || c[i + 1].isNaN()
            if (gap) {
                if (start >= 0) out += start until i
                start = -1
            } else if (start < 0) {
                start = i
            }
            i += 2
        }
        if (start >= 0) out += start until (c.size - c.size % 2)
        return out
    }

    /** Add the coordinates to [path], one sub-path per piece; [closed] closes a single piece. */
    fun addTo(path: Path, c: List<Float>, closed: Boolean) {
        if (c.size < 2) return
        val parts = pieces(c)
        for (r in parts) {
            path.moveTo(c[r.first], c[r.first + 1])
            var i = r.first + 2
            while (i + 1 <= r.last) { path.lineTo(c[i], c[i + 1]); i += 2 }
        }
        if (closed && parts.size == 1) path.close()
    }
}
