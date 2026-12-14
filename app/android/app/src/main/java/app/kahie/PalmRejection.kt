package app.kahie

/** What a pointer on the page is taken to be. */
enum class PointerKind { STYLUS, FINGER, PALM }

/**
 * Palm rejection for the page (InkView). Each pointer is classified when it lands, and a finger
 * can still turn out to be a palm later (it grows, or Android cancels it); InkView then undoes
 * whatever that pointer started (strokes and erases are transactions in the core, so nothing is
 * left behind). Plain Kotlin, unit tested in `PalmRejectionTest`.
 *
 * A finger is a palm when:
 * - Android says so (a palm tool type, or `FLAG_CANCELED` on its up event, API 33+: [markPalm]);
 * - the stylus is on the page, or touched or hovered less than [GRACE_MS] ago (the writing hand
 *   rests while the pen is down or just above the page, as in Samsung Notes and similar apps);
 * - another palm is already down (one hand gives several contacts);
 * - its contact is wider than [PALM_MAJOR_MM] (a fingertip is about 7–12 mm, a palm 20 mm or more);
 * - less than [NEAR_MS] after the stylus, it lands in the writing hand's zone: below the pen tip and
 *   on the hand's side (right, or left for left-handed writers), so rubbing out the word just
 *   written, which is level with or above the tip, still works.
 *
 * Positions in pixels, times in milliseconds of `MotionEvent.eventTime`.
 * @param pxPerMm screen pixels per millimetre
 */
class PalmRejection(private val pxPerMm: Float) {
    companion object {
        const val GRACE_MS = 500L
        const val NEAR_MS = 1000L
        const val PALM_MAJOR_MM = 16f
        /** Above this, a reported contact size is nonsense and is not used. */
        const val MAX_SANE_MM = 250f
        /** `MotionEvent.TOOL_TYPE_PALM` (hidden in the SDK; some touch drivers report it). */
        const val TOOL_TYPE_PALM = 5
    }

    var leftHanded = false
    private val kinds = HashMap<Int, PointerKind>()
    private var lastStylusAt: Long? = null
    private var tipX = 0f
    private var tipY = 0f

    /** The stylus touched or hovered at (x, y) at time t. */
    fun stylus(x: Float, y: Float, t: Long) {
        lastStylusAt = t
        tipX = x
        tipY = y
    }

    fun kindOf(id: Int): PointerKind? = kinds[id]
    val stylusDown get() = kinds.containsValue(PointerKind.STYLUS)
    val palmDown get() = kinds.containsValue(PointerKind.PALM)
    val fingerCount get() = kinds.values.count { it == PointerKind.FINGER }

    private fun mm(v: Float) = v * pxPerMm
    private fun palmSized(major: Float) = major >= mm(PALM_MAJOR_MM) && major < mm(MAX_SANE_MM)

    private fun inHandZone(x: Float, y: Float): Boolean {
        val dy = y - tipY
        if (dy < mm(5f) || dy > mm(120f)) return false
        val dx = if (leftHanded) tipX - x else x - tipX
        return dx >= -mm(25f) && dx <= mm(120f)
    }

    /** A pointer went down; returns what it is taken to be. */
    fun down(id: Int, stylus: Boolean, palmTool: Boolean, x: Float, y: Float, major: Float, t: Long): PointerKind {
        if (stylus) {
            this.stylus(x, y, t)
            // Every finger already on the page belongs to the writing hand.
            for (k in kinds.keys.toList()) if (kinds[k] == PointerKind.FINGER) kinds[k] = PointerKind.PALM
            kinds[id] = PointerKind.STYLUS
            return PointerKind.STYLUS
        }
        val since = lastStylusAt?.let { t - it }
        val palm = palmTool || stylusDown || palmDown || palmSized(major) ||
            (since != null && since in 0 until GRACE_MS) ||
            (since != null && since in 0 until NEAR_MS && inHandZone(x, y))
        val k = if (palm) PointerKind.PALM else PointerKind.FINGER
        kinds[id] = k
        return k
    }

    /** A finger's contact size changed; true when it has just turned out to be a palm. */
    fun move(id: Int, major: Float): Boolean {
        if (kinds[id] != PointerKind.FINGER || !palmSized(major)) return false
        kinds[id] = PointerKind.PALM
        return true
    }

    /** Android cancelled this pointer (`FLAG_CANCELED`): it was a palm. */
    fun markPalm(id: Int) {
        if (kinds[id] != PointerKind.STYLUS) kinds[id] = PointerKind.PALM
    }

    fun up(id: Int) { kinds.remove(id) }

    /** Last pointer up or the gesture cancelled. */
    fun reset() = kinds.clear()
}
