package app.kahie

/**
 * The page replay's state (Kahie Extras, the counterpart of Kahie Web's *Replay the page*): the page's
 * items shown again one by one in the order they were made. Plain Kotlin so it is unit-tested on the JVM;
 * [Presenting] draws the controls and hides the items after [shown] in the ink view.
 */
class ReplayState(val total: Int) {
    /** How many items are shown now (0…[total]). */
    var shown = 0
        private set
    var playing = false
        private set

    fun show(n: Int) { shown = n.coerceIn(0, total) }

    /** One more item; false once everything shows (playing stops). */
    fun step(): Boolean {
        if (shown >= total) { playing = false; return false }
        shown++
        if (shown >= total) playing = false
        return true
    }

    fun back() = show(shown - 1)
    fun restart() { playing = false; show(0) }

    /** Play from where it is, or from the start when everything already shows. */
    fun play() {
        if (total == 0) return
        if (shown >= total) shown = 0
        playing = true
    }

    fun pause() { playing = false }
    fun toggle() { if (playing) pause() else play() }

    /** The keys that stay hidden at this point of the replay: every item after the first [shown]. */
    fun hiddenKeys(keys: List<String>): Set<String> = keys.drop(shown).toHashSet()
}
