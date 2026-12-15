package app.kahie

/**
 * What one finger does on the page once a stylus has been used on this tablet
 * (preference `fingerAction`, *Tool options → Finger*). Default: [ERASE], which erases when the
 * finger is dragged and selects what is under it when it taps ([TapOrDrag]).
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

/**
 * One finger that erases ([TouchUse.ERASE]): a drag erases, a tap selects. Until the finger has
 * moved more than [slop] (screen px) from where it went down, nothing happens; past that it
 * erases, starting from the down point. Lifted before that and within [maxTapMs], it was a tap.
 * Free of Android types for `FingerInputTest`.
 */
class TapOrDrag(private val slop: Float, private val maxTapMs: Long = 500) {
    /** A finger is down and has not yet been decided. */
    var pending = false
        private set
    var downX = 0f
        private set
    var downY = 0f
        private set
    private var downT = 0L

    fun down(x: Float, y: Float, t: Long) {
        pending = true
        downX = x
        downY = y
        downT = t
    }

    /** True once, when the finger has moved past the slop: start erasing from [downX], [downY]. */
    fun move(x: Float, y: Float): Boolean {
        if (!pending) return false
        if (kotlin.math.hypot(x - downX, y - downY) <= slop) return false
        pending = false
        return true
    }

    /** The finger lifted at time [t]: true when that was a tap (a still press held too long is nothing). */
    fun up(t: Long): Boolean {
        if (!pending) return false
        pending = false
        return t - downT <= maxTapMs
    }

    /** A second finger, a palm or a stylus took over: the finger does nothing. */
    fun cancel() {
        pending = false
    }
}
