package app.kahie

/**
 * What happens to an erase in progress when something interrupts it: a second finger lands, the
 * finger turns out to be a palm, the stylus lands, or Android cancels the touch.
 *
 * Erasing hides what it touches at once. If the gesture is then given up, all of it comes back,
 * which the user sees as erased ink reappearing by itself. So an erase that has lasted
 * [KEEP_AFTER_MS] or more is kept as it is on screen (one undo step, like any erase), and only a
 * younger one, the start of a pinch or a palm settling, is given up.
 * Free of Android types for `InkInterruptTest`.
 */
object InkInterrupt {
    /** From the finger or stylus going down (pinches put the second finger down sooner). */
    const val KEEP_AFTER_MS = 300L

    /** Keep the erase that was interrupted [elapsedMs] after its pointer went down. */
    fun keepErase(elapsedMs: Long): Boolean = elapsedMs >= KEEP_AFTER_MS
}
