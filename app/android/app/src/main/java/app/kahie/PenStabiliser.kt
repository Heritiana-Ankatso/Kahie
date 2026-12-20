package app.kahie

/**
 * Pen stabilisation (Kahie Extras): each point of a stroke follows the pen with a delay, which
 * smooths a shaky hand. The pen's lift always lands exactly where the pen is, so the stroke never
 * ends short. Page units in, page units out; plain Kotlin, unit-tested on the JVM.
 */
class PenStabiliser(private val alpha: Float = 0.35f) {
    private var x = 0f
    private var y = 0f
    private var started = false

    fun reset() { started = false }

    /** The point to store for the raw point ([rx], [ry]); [last] is the pen lifting. */
    fun next(rx: Float, ry: Float, last: Boolean): Pair<Float, Float> {
        if (!started || last) { x = rx; y = ry; started = true; return rx to ry }
        x += alpha * (rx - x)
        y += alpha * (ry - y)
        return x to y
    }
}
