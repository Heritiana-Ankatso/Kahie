package app.kahie

/**
 * What a pointer on the page is taken to be. [HOLD] is a finger of the other hand holding the page
 * still when the stylus lands: while it stays down, the pen lassoes instead of writing.
 * [LINE_HOLD] is each of two fingers held still on the page when the stylus lands: while they stay
 * down, the pen draws straight lines ([PalmRejection.lineHoldDown]).
 */
enum class PointerKind { STYLUS, FINGER, PALM, HOLD, LINE_HOLD }

/**
 * Palm rejection for the page (InkView). Each pointer is classified when it lands, and a finger
 * can still turn out to be a palm later (it grows, or Android cancels it); InkView then undoes
 * whatever that pointer started (strokes and erases are transactions in the core, so nothing is
 * left behind). Plain Kotlin, unit tested in `PalmRejectionTest`.
 *
 * A finger is a palm when:
 * - Android says so (a palm tool type, or `FLAG_CANCELED` on its up event, API 33+: [markPalm]);
 * - the stylus is on the page, or touched less than [GRACE_MS] ago and it lands within [GRACE_RADIUS_MM] of the tip (the writing hand
 *   rests while the pen is down (a pen only hovering keeps out fingers in the hand zone, see below));
 * - another palm is already down (one hand gives several contacts);
 * - its contact is wider than [PALM_MAJOR_MM] (a fingertip is about 7–12 mm, a palm 20 mm or more);
 * - less than [NEAR_MS] after the stylus touched or hovered, it lands in the writing hand's zone: below the pen tip and
 *   on the hand's side (right, or left for left-handed writers), so rubbing out the word just
 *   written, which is level with or above the tip, still works.
 *
 * Finger hold (pen lasso): when the stylus lands, a finger already down is normally taken for the
 * writing hand. It is a [PointerKind.HOLD] instead when it is the only contact on the page (also
 * one taken for a palm only because the pen was hovering when it landed), has
 * been down at least [HOLD_MS], has moved less than [HOLD_STILL_MM], is fingertip-sized (under
 * [HOLD_MAJOR_MM]) and is not in the writing hand's zone of the stylus tip. A palm resting under
 * the pen fails the last test; a finger that erases, draws or scrolls fails the stillness test.
 * Switched off with [holdEnabled].
 *
 * Line hold (straight lines): when the stylus lands and exactly two fingers are down, both are
 * [PointerKind.LINE_HOLD] if each passes the same tests as a holding finger and they are at least
 * [TAP_MIN_GAP_MM] apart. Switched off with [lineEnabled].
 *
 * Positions in pixels, times in milliseconds of `MotionEvent.eventTime`.
 * @param pxPerMm screen pixels per millimetre
 */
class PalmRejection(private val pxPerMm: Float) {
    companion object {
        const val GRACE_MS = 300L
        /** A finger farther than this from the pen tip is not the writing hand: no grace time applies to it. */
        const val GRACE_RADIUS_MM = 150f
        const val NEAR_MS = 1000L
        const val PALM_MAJOR_MM = 16f
        /** Above this, a reported contact size is nonsense and is not used. */
        const val MAX_SANE_MM = 250f
        /** `MotionEvent.TOOL_TYPE_PALM` (hidden in the SDK; some touch drivers report it). */
        const val TOOL_TYPE_PALM = 5
        /** A holding finger has been down at least this long when the stylus lands. */
        const val HOLD_MS = 250L
        /** ... and has moved less than this since it went down. */
        const val HOLD_STILL_MM = 3f
        /** ... and its contact is smaller than this (a fingertip, not the side of a hand). */
        const val HOLD_MAJOR_MM = 13f
        /** A deliberate two- or three-finger tap has fingertip contacts at least this far apart (palm fragments are closer). */
        const val TAP_MIN_GAP_MM = 14f
        /** ... each smaller than this: a bigger contact is the side of a hand. */
        const val TAP_MAX_MAJOR_MM = 13f
    }

    /** One finger of a possible multi-finger tap. */
    class Contact(val x: Float, val y: Float, val major: Float)

    var leftHanded = false
    /** Diagnostics: every finger's classification and why (set by InkView). */
    var log: ((String) -> Unit)? = null
    /** A still finger can turn the pen into a lasso (preference `holdLasso`, on by default). */
    var holdEnabled = true
    /** Two still fingers can turn the pen into a straight-line tool (on by default). */
    var lineEnabled = true
    private val kinds = HashMap<Int, PointerKind>()

    /** Where and when each finger went down, how far it has moved since, and its last contact size. */
    private class Track(val x: Float, val y: Float, val t: Long, var moved: Float, var major: Float)
    private val tracks = HashMap<Int, Track>()
    /** When the stylus last touched the page, and when it last touched or hovered. */
    private var lastTouchAt: Long? = null
    private var lastStylusAt: Long? = null
    private var tipX = 0f
    private var tipY = 0f

    /**
     * The stylus touched (or, with [hover], hovered over) the page at (x, y) at time t. A pen held
     * just above the page by a hand that has moved on must not keep fingers out: a hover only
     * counts for the writing hand's zone ([inHandZone]), a touch also for the grace time.
     */
    fun stylus(x: Float, y: Float, t: Long, hover: Boolean = false) {
        if (!hover) lastTouchAt = t
        lastStylusAt = t
        tipX = x
        tipY = y
    }

    fun kindOf(id: Int): PointerKind? = kinds[id]
    val stylusDown get() = kinds.containsValue(PointerKind.STYLUS)
    /** A palm, or a holding finger, is on the page (both keep other fingers from navigating). */
    val palmDown get() = kinds.containsValue(PointerKind.PALM) || kinds.containsValue(PointerKind.HOLD) || lineHoldDown
    /** A finger is holding the page: the stylus lassoes. */
    val holdDown get() = kinds.containsValue(PointerKind.HOLD)
    /** Two fingers are holding the page: the stylus draws straight lines. */
    val lineHoldDown get() = kinds.containsValue(PointerKind.LINE_HOLD)
    /** The holding finger's pointer id, or null. */
    val holdId get() = kinds.entries.firstOrNull { it.value == PointerKind.HOLD }?.key
    /** The pointer rests on the page without acting (a palm or the holding finger). */
    fun resting(id: Int) = kinds[id] == PointerKind.PALM || kinds[id] == PointerKind.HOLD || kinds[id] == PointerKind.LINE_HOLD
    val fingerCount get() = kinds.values.count { it == PointerKind.FINGER }

    private fun mm(v: Float) = v * pxPerMm
    private fun palmSized(major: Float) = major >= mm(PALM_MAJOR_MM) && major < mm(MAX_SANE_MM)

    private fun nearTip(x: Float, y: Float) = kotlin.math.hypot(x - tipX, y - tipY) <= mm(GRACE_RADIUS_MM)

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
            // Every finger already on the page belongs to the writing hand, except a lone finger
            // held still away from it: that one holds the page, and the pen lassoes.
            val fingers = kinds.filterValues { it == PointerKind.FINGER }.keys
            val others = kinds.filterValues { it == PointerKind.FINGER || it == PointerKind.PALM }.keys
            val hold = others.singleOrNull()?.takeIf { f ->
                holdEnabled && !kinds.containsValue(PointerKind.STYLUS) && tracks[f]?.let { isHold(it, t) } == true
            }
            // Two fingers held still, apart, on the page: the pen draws straight lines.
            val line = others.takeIf { it.size == 2 && lineEnabled && !kinds.containsValue(PointerKind.STYLUS) }?.toList()
                ?.takeIf { l -> l.all { f -> tracks[f]?.let { isHold(it, t) } == true } }
                ?.takeIf { l -> tracks[l[0]]!!.let { a -> tracks[l[1]]!!.let { b -> kotlin.math.hypot(a.x - b.x, a.y - b.y) >= mm(TAP_MIN_GAP_MM) } } }
            if (line != null) {
                for (k in line) kinds[k] = PointerKind.LINE_HOLD
                kinds[id] = PointerKind.STYLUS
                return PointerKind.STYLUS
            }
            for (k in fingers) kinds[k] = PointerKind.PALM
            if (hold != null) kinds[hold] = PointerKind.HOLD
            kinds[id] = PointerKind.STYLUS
            return PointerKind.STYLUS
        }
        val since = lastStylusAt?.let { t - it }
        val sinceTouch = lastTouchAt?.let { t - it }
        val reason = when {
            palmTool -> "palm-tool"
            stylusDown -> "stylus-down"
            palmDown -> "other-palm-down"
            palmSized(major) -> "wide-contact"
            sinceTouch != null && sinceTouch in 0 until GRACE_MS && nearTip(x, y) -> "grace-after-touch"
            since != null && since in 0 until NEAR_MS && inHandZone(x, y) -> "hand-zone"
            else -> null
        }
        val sure = reason == "palm-tool" || reason == "stylus-down" || reason == "other-palm-down" || reason == "wide-contact"
        val palm = reason != null
        log?.invoke("finger down id=$id ${if (palm) "PALM($reason)" else "FINGER"} t=$t sinceTouch=$sinceTouch sinceStylus=$since " +
            "major=${"%.1f".format(major / pxPerMm)}mm tipDist=${"%.0f".format(kotlin.math.hypot(x - tipX, y - tipY) / pxPerMm)}mm zone=${inHandZone(x, y)}")
        val k = if (palm) PointerKind.PALM else PointerKind.FINGER
        kinds[id] = k
        // A finger, or one taken for a palm only because the pen is near (it hovers while the other
        // hand reaches for the page), may turn out to hold the page when the stylus lands.
        if (!sure) tracks[id] = Track(x, y, t, 0f, major)
        return k
    }

    private fun isHold(tr: Track, t: Long): Boolean =
        t - tr.t >= HOLD_MS && tr.moved < mm(HOLD_STILL_MM) &&
            (tr.major <= 0f || tr.major < mm(HOLD_MAJOR_MM) || tr.major >= mm(MAX_SANE_MM)) &&
            !inHandZone(tr.x, tr.y)

    /**
     * A finger moved to (x, y) (NaN when unknown) with this contact size; true when it has just
     * turned out to be a palm. A holding finger stays one whatever it does until it lifts.
     */
    fun move(id: Int, major: Float, x: Float = Float.NaN, y: Float = Float.NaN): Boolean {
        tracks[id]?.let { tr ->
            if (!x.isNaN() && !y.isNaN()) tr.moved = maxOf(tr.moved, kotlin.math.hypot(x - tr.x, y - tr.y))
            tr.major = maxOf(tr.major, major)
        }
        if (kinds[id] != PointerKind.FINGER || !palmSized(major)) return false
        kinds[id] = PointerKind.PALM
        return true
    }

    /**
     * True when these simultaneous contacts look like a resting hand, not two or three deliberate
     * fingers: one is too big for a fingertip, two are too close together, or they sit in the
     * writing hand's zone of the pen shortly after it was used. Such a "tap" must not undo.
     */
    fun looksLikeHand(contacts: List<Contact>, t: Long): Boolean {
        if (contacts.any { it.major >= mm(TAP_MAX_MAJOR_MM) && it.major < mm(MAX_SANE_MM) }) return true
        for (a in contacts.indices) for (b in a + 1 until contacts.size) {
            if (kotlin.math.hypot(contacts[a].x - contacts[b].x, contacts[a].y - contacts[b].y) < mm(TAP_MIN_GAP_MM)) return true
        }
        val since = lastStylusAt?.let { t - it }
        return since != null && since in 0 until NEAR_MS && contacts.any { inHandZone(it.x, it.y) }
    }

    /** The holding finger is not used (the tool cannot lasso, it is on an instrument…): it is a palm. */
    fun dropHold() {
        for (k in kinds.keys.toList()) if (kinds[k] == PointerKind.HOLD || kinds[k] == PointerKind.LINE_HOLD) kinds[k] = PointerKind.PALM
    }

    /** Android cancelled this pointer (`FLAG_CANCELED`): it was a palm. */
    fun markPalm(id: Int) {
        if (kinds[id] != PointerKind.STYLUS) kinds[id] = PointerKind.PALM
        tracks.remove(id)
    }

    fun up(id: Int) { kinds.remove(id); tracks.remove(id) }

    /** Last pointer up or the gesture cancelled. */
    fun reset() { kinds.clear(); tracks.clear() }
}
