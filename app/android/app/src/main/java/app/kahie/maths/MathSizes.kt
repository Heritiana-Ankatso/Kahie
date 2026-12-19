package app.kahie.maths

/** Formula sizes offered by A− / A+, in page units (the default, 24, sits on a lined or grid line). */
object MathSizes {
    val SIZES = listOf(14f, 16f, 18f, 20f, 24f, 28f, 32f, 40f, 48f, 60f, 72f)
    const val DEFAULT = 24f

    /** The next size up (`dir` > 0) or down; a size between two steps (after a resize) goes to the nearer one that way. */
    fun step(size: Float, dir: Int): Float {
        if (dir > 0) return SIZES.firstOrNull { it > size + 0.5f } ?: SIZES.last()
        return SIZES.lastOrNull { it < size - 0.5f } ?: SIZES.first()
    }
}
