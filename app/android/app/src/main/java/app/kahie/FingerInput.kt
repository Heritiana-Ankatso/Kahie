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

/** How a single pointer that starts on the page is handled (palms never get here: [PalmRejection]). */
enum class TouchUse { DRAW, ERASE, NAVIGATE }

/**
 * Stylus/finger routing for one pointer, kept free of Android types so it is unit-tested
 * (`FingerInputTest`). Two or more fingers always pan, zoom and tap undo/redo (InkView).
 */
object FingerInput {
    /**
     * @param finger the pointer is a finger (not a stylus, its eraser end or a mouse)
     * @param stylusSeen a stylus has been used on this tablet (stored, see `stylusSeen`)
     * @param inkTool the current tool writes or erases (pen, pencil, brush, highlighter, eraser);
     *   other tools (select, text, maths, plot) keep handling a finger as before unless it navigates
     */
    fun use(finger: Boolean, stylusSeen: Boolean, action: FingerAction, inkTool: Boolean): TouchUse {
        // Without a stylus the finger is the only way to write.
        if (!finger || !stylusSeen) return TouchUse.DRAW
        return when (action) {
            FingerAction.DRAW -> TouchUse.DRAW
            FingerAction.NAVIGATE -> TouchUse.NAVIGATE
            FingerAction.ERASE -> if (inkTool) TouchUse.ERASE else TouchUse.DRAW
        }
    }
}
