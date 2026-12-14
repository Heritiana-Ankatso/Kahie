package app.kahie

/**
 * What one finger does on the page once a stylus has been used on this tablet
 * (preference `fingerAction`, *Tool options → Finger*). Default: [ERASE].
 */
enum class FingerAction(val pref: Int) {
    ERASE(0), DRAW(1), NAVIGATE(2);

    companion object {
        /** A missing or unknown stored value is the default, [ERASE]. */
        fun fromPref(v: Int): FingerAction = entries.firstOrNull { it.pref == v } ?: ERASE
    }
}

/** How a single pointer that starts on the page is handled. */
enum class TouchUse { DRAW, ERASE, NAVIGATE, IGNORE }

/**
 * Stylus/finger routing for one pointer, kept free of Android types so it is unit-tested
 * (`FingerInputTest`). Two or more fingers always pan, zoom and tap undo/redo (InkView).
 */
object FingerInput {
    /**
     * A finger that lands this soon after the stylus last touched or hovered is taken for the
     * writing hand's palm and does nothing (only when a finger erases: a stray erase is costly).
     */
    const val PALM_MS = 300L

    /**
     * @param finger the pointer is a finger (not a stylus, its eraser end or a mouse)
     * @param stylusSeen a stylus has been used on this tablet (stored, see `stylusSeen`)
     * @param inkTool the current tool writes or erases (pen, pencil, brush, highlighter, eraser);
     *   other tools (select, text, maths, plot) keep handling a finger as before unless it navigates
     * @param msSinceStylus time since the stylus last touched or hovered, or null if never
     */
    fun use(finger: Boolean, stylusSeen: Boolean, action: FingerAction, inkTool: Boolean, msSinceStylus: Long?): TouchUse {
        // Without a stylus the finger is the only way to write.
        if (!finger || !stylusSeen) return TouchUse.DRAW
        return when (action) {
            FingerAction.DRAW -> TouchUse.DRAW
            FingerAction.NAVIGATE -> TouchUse.NAVIGATE
            FingerAction.ERASE -> when {
                !inkTool -> TouchUse.DRAW
                msSinceStylus != null && msSinceStylus in 0 until PALM_MS -> TouchUse.IGNORE
                else -> TouchUse.ERASE
            }
        }
    }
}
