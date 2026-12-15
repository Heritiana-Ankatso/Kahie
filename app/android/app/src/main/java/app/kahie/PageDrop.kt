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
}
