package app.kahie

/**
 * Where a page dragged in the page panel lands. Pages are numbered 0 until n; a *gap* is a place
 * between them: gap 0 is before the first page, gap n after the last. Plain Kotlin, unit-tested
 * on the JVM (`PageDropTest`).
 */
object PageDrop {
    /**
     * The gap for a finger at [y], given the vertical middle of each page's thumbnail, top to
     * bottom: above a page's middle is before it, below the last middle is after the last page.
     */
    fun gap(mids: List<Float>, y: Float): Int {
        for ((i, m) in mids.withIndex()) if (y < m) return i
        return mids.size
    }

    /** Whether dropping page [from] into [gap] changes the order (the two gaps beside it do not). */
    fun moves(from: Int, gap: Int): Boolean = gap != from && gap != from + 1

    /** The page's index once it was dropped into [gap]. */
    fun newIndex(from: Int, gap: Int): Int = if (gap > from) gap - 1 else gap

    /**
     * How to ask the notebook for the move: next to which page (index) and whether after it.
     * Null when the order does not change.
     */
    fun anchor(from: Int, gap: Int, count: Int): Pair<Int, Boolean>? {
        if (count < 2 || from !in 0 until count || gap !in 0..count || !moves(from, gap)) return null
        return if (gap < count) gap to false else (count - 1) to true
    }


    /**
     * Where an outline entry is, to put it back after a drag (undo), from the depth of every
     * entry (pages and sections, depth-first) and the entry's index [i]: the index of its next
     * sibling (put it before), else of its previous sibling (put it after), else of its section
     * (put it first inside; -1 for the top level).
     */
    fun outlinePlace(depths: List<Int>, i: Int): OutlinePlace? {
        if (i !in depths.indices) return null
        val d = depths[i]
        // The entry's own children (a section's pages) come right after it, deeper.
        var j = i + 1
        while (j < depths.size && depths[j] > d) j++
        if (j < depths.size && depths[j] == d) return OutlinePlace.Before(j)
        for (k in i - 1 downTo 0) {
            if (depths[k] == d) return OutlinePlace.After(k)
            if (depths[k] < d) return OutlinePlace.FirstIn(k)
        }
        return OutlinePlace.FirstIn(-1)
    }
}

/** A place in the page outline, as [PageDrop.outlinePlace] gives it (entry indices). */
sealed class OutlinePlace {
    data class Before(val next: Int) : OutlinePlace()
    data class After(val previous: Int) : OutlinePlace()
    data class FirstIn(val section: Int) : OutlinePlace()
}
