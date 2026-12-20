package app.kahie

/**
 * The presenting timer's state (Kahie Extras): minutes to set, then a countdown in seconds.
 * Plain Kotlin so it is unit-tested on the JVM; [Presenting] draws it and calls [tick] each second.
 */
class PresentTimer(minutes: Int = 5) {
    var total = minutes.coerceIn(MIN, MAX) * 60
        private set
    var left = total
        private set
    var running = false
        private set

    val done get() = left == 0

    /** Set or change the length by [delta] minutes (1…180); changing it stops the clock and resets it. */
    fun addMinutes(delta: Int) {
        total = (total / 60 + delta).coerceIn(MIN, MAX) * 60
        left = total
        running = false
    }

    /** Start or pause; starting from 0:00 starts again from the full length. */
    fun toggle() {
        if (running) { running = false; return }
        if (left == 0) left = total
        running = true
    }

    /** One second passed. True when this tick reached 0:00 (the beep). */
    fun tick(): Boolean {
        if (!running || left == 0) return false
        left--
        if (left == 0) { running = false; return true }
        return false
    }

    fun text(): String = "%d:%02d".format(left / 60, left % 60)

    companion object {
        const val MIN = 1
        const val MAX = 180
    }
}
