package app.kahie

import kotlin.math.hypot

/**
 * Frantic-rubbing detector for the eraser: when the pointer keeps reversing direction in a short time the
 * eraser grows (so a few quick scrubs clear the area) and shrinks back once the rubbing calms down.
 * Same rules as the web app's `scribble.js`. Positions are screen pixels, times are milliseconds.
 */
class ScribbleGrow {
    var scale = 1.0
        private set
    private val flips = ArrayDeque<Long>()
    private var dx = 0f
    private var dy = 0f
    private var hasDir = false
    private var lx = 0f
    private var ly = 0f
    private var hasLast = false

    fun reset() { scale = 1.0; flips.clear(); hasDir = false; hasLast = false }

    /** Feed one pointer position; returns the current size factor. */
    fun move(x: Float, y: Float, now: Long): Double {
        if (hasLast) {
            val mx = x - lx
            val my = y - ly
            if (hypot(mx.toDouble(), my.toDouble()) >= MIN_STEP) {
                if (hasDir && mx * dx + my * dy < 0) flips.addLast(now)
                dx = mx; dy = my; hasDir = true
                lx = x; ly = y
            }
        } else { lx = x; ly = y; hasLast = true }
        while (flips.isNotEmpty() && now - flips.first() > WINDOW_MS) flips.removeFirst()
        scale = if (flips.size >= REVERSALS) minOf(MAX, scale * GROW) else maxOf(1.0, scale * SHRINK)
        return scale
    }

    companion object {
        const val MAX = 2.5
        const val PREF = "eraserGrow"
        private const val WINDOW_MS = 600L
        private const val REVERSALS = 4
        private const val MIN_STEP = 4.0
        private const val GROW = 1.04
        private const val SHRINK = 0.97
    }
}
