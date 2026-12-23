package app.kahie

/**
 * Which recognised lines the reader was unsure about, for the review step: lines where its best
 * readings differ in more than case or punctuation.
 */
object UnsureWords {
    /** At most this many lines are asked about at once. */
    const val MAX_LINES = 12

    private fun key(t: String) = t.lowercase().filter { it.isLetterOrDigit() }

    /** The distinct readings of one line (by letters and digits), best first, at most three. */
    fun choices(alts: List<String>): List<String> {
        val seen = HashSet<String>()
        return alts.filter { it.isNotBlank() && seen.add(key(it)) }.take(3)
    }

    /** Indexes of lines with more than one distinct reading, never those in `skip` (formulas). */
    fun unsure(alts: List<List<String>>, skip: List<Boolean>): List<Int> =
        alts.indices.filter { !skip.getOrElse(it) { false } && choices(alts[it]).size > 1 }.take(MAX_LINES)
}
