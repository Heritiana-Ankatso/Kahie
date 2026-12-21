package app.kahie

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Where the pen will be about a frame and a half from now, to draw the stroke slightly ahead
 * and hide the time the screen takes to show it.
 *
 * Plain Kotlin (no Android types) so it can be tested on the JVM. Positions are page units,
 * times are milliseconds (`MotionEvent.getEventTime`, uptime). The predicted points are only
 * drawn, never stored: when the pen lifts, the stroke ends where the pen really was.
 *
 * The velocity is measured over the last [WINDOW_MS] of samples (not between the last two,
 * which jitter), and nothing is predicted when the pen is slow, has just turned sharply (a
 * hook or a reversal would overshoot), or when no sample has come for a while (the pen
 * stopped).
 */
class InkPredictor(
    /** How far ahead to predict, in ms (about a frame and a half, see [horizonFor]). */
    var horizonMs: Float = 16f,
    /** Longest predicted piece, in page units. */
    var maxDistance: Float = 24f,
) {
    private val xs = FloatArray(SIZE)
    private val ys = FloatArray(SIZE)
    private val ts = LongArray(SIZE)
    private var count = 0
    private var head = 0

    fun reset() {
        count = 0
        head = 0
    }

    fun add(x: Float, y: Float, timeMs: Long) {
        if (count > 0) {
            val last = (head - 1 + SIZE) % SIZE
            // Out-of-order or repeated samples carry no motion.
            if (timeMs < ts[last]) return
            if (timeMs == ts[last]) { xs[last] = x; ys[last] = y; return }
        }
        xs[head] = x
        ys[head] = y
        ts[head] = timeMs
        head = (head + 1) % SIZE
        if (count < SIZE) count++
    }

    private fun at(back: Int): Int = (head - 1 - back + 2 * SIZE) % SIZE

    /**
     * Predicted points after the last sample, as x0, y0, x1, y1 (half the horizon, then all
     * of it), or an empty array. `nowMs` is the current uptime: a pen that has sent nothing
     * for two horizons is taken as stopped.
     */
    fun predict(nowMs: Long, horizon: Float = horizonMs): DoubleArray {
        if (count < 3 || horizon <= 0f) return EMPTY
        val last = at(0)
        if (nowMs - ts[last] > 2 * horizon + 4) return EMPTY
        // The oldest sample within the window (at least two steps back).
        var k = 2
        while (k + 1 < count && ts[last] - ts[at(k)] < WINDOW_MS) k++
        val o = at(k)
        val dt = (ts[last] - ts[o]).toFloat()
        if (dt < 4f) return EMPTY
        val vx = (xs[last] - xs[o]) / dt
        val vy = (ys[last] - ys[o]) / dt
        val speed = hypot(vx, vy)
        if (speed < MIN_SPEED) return EMPTY
        // A sharp turn just now: the direction is not settled.
        val m = at(1)
        val ax = xs[m] - xs[o]
        val ay = ys[m] - ys[o]
        val bx = xs[last] - xs[m]
        val by = ys[last] - ys[m]
        if (hypot(ax, ay) > 0f && hypot(bx, by) > 0f) {
            var turn = abs(atan2(by, bx) - atan2(ay, ax))
            if (turn > Math.PI) turn = (2 * Math.PI - turn).toFloat()
            if (turn > MAX_TURN) return EMPTY
        }
        val reach = minOf(speed * horizon, maxDistance)
        val ux = vx / speed
        val uy = vy / speed
        val x = xs[last]
        val y = ys[last]
        return doubleArrayOf(
            (x + ux * reach / 2).toDouble(), (y + uy * reach / 2).toDouble(),
            (x + ux * reach).toDouble(), (y + uy * reach).toDouble(),
        )
    }

    companion object {
        private const val SIZE = 16
        /**
         * How far ahead to predict on a display of [refreshHz]: a frame and a half. A stroke
         * drawn in a normal view reaches the glass about two to three frames after the pen
         * moved, so one frame left the ink visibly behind the tip.
         */
        fun horizonFor(refreshHz: Float): Float = (1500f / refreshHz.coerceAtLeast(30f)).coerceIn(10f, 24f)
        /**
         * How far ahead to predict for ink drawn on the low-latency layer, which reaches the
         * glass within about a frame: half a frame, so the tip does not run ahead of the pen.
         */
        fun frontHorizonFor(refreshHz: Float): Float = (500f / refreshHz.coerceAtLeast(30f)).coerceIn(3f, 9f)
        /** Samples used for the velocity, in ms. */
        const val WINDOW_MS = 16L
        /** Slower than this (page units per ms) nothing is predicted. */
        const val MIN_SPEED = 0.05f
        /** Radians: a sharper turn in the last samples stops the prediction. */
        const val MAX_TURN = 0.6f
        private val EMPTY = DoubleArray(0)
    }
}
