package app.kahie

/**
 * Where a folder or notebook dragged in the library lands, and how fast the list scrolls near
 * its ends. Plain Kotlin, unit-tested on the JVM (`LibraryDropTest`).
 *
 * Folders always list before notebooks, so a folder can be put before or after another folder
 * (its edges) or inside it (its middle); a notebook dropped on a folder goes inside it; a
 * notebook dropped on a notebook goes before or after it only when the library shows the
 * user's own order (with *Recent first* the date decides the order).
 */
object LibraryDrop {
    enum class Zone { BEFORE, INTO, AFTER }

    /**
     * The drop place for an item of kind [draggedFolder] over an item of kind [targetFolder],
     * [f] being how far along the target the finger is (0 at its start, 1 at its end: left to
     * right in the grid, top to bottom in the list). Null when nothing would happen.
     */
    fun zone(draggedFolder: Boolean, targetFolder: Boolean, f: Float, customOrder: Boolean, same: Boolean = false): Zone? {
        if (same) return null
        return when {
            targetFolder && !draggedFolder -> Zone.INTO
            targetFolder -> when {
                f < 0.25f -> Zone.BEFORE
                f > 0.75f -> Zone.AFTER
                else -> Zone.INTO
            }
            draggedFolder || !customOrder -> null
            f < 0.5f -> Zone.BEFORE
            else -> Zone.AFTER
        }
    }

    /**
     * How many pixels to scroll this frame with the finger at [pos] in a list [size] pixels
     * long: up to [max] (negative: back) inside the [edge]-pixel bands at both ends, faster the
     * nearer the end, 0 elsewhere. Keeps scrolling while the finger rests in a band.
     */
    fun edgeScroll(pos: Float, size: Float, edge: Float, max: Float): Int {
        if (size <= 0f || edge <= 0f) return 0
        val e = minOf(edge, size / 3f)
        return when {
            pos < e -> -(max * (1f - pos.coerceAtLeast(0f) / e)).toInt().coerceAtLeast(1)
            pos > size - e -> (max * (1f - (size - pos).coerceAtLeast(0f) / e)).toInt().coerceAtLeast(1)
            else -> 0
        }
    }

    /** Milliseconds a dragged item has to rest on a folder before the folder opens. */
    const val SPRING_MS = 900L
}
