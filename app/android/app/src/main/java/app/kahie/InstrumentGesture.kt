package app.kahie

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Two finger positions (page units): finger a, finger b. */
data class FingerPair(val ax: Double, val ay: Double, val bx: Double, val by: Double) {
    val midX get() = (ax + bx) / 2
    val midY get() = (ay + by) / 2
    /** Direction of the line from a to b (radians). */
    val angle get() = atan2(by - ay, bx - ax)
    val distance get() = hypot(bx - ax, by - ay)
}

/** Where an instrument lies: its origin, its angle (radians) and its size (page units). */
data class InstrumentPose(val x: Double, val y: Double, val angle: Double, val size: Double)

/**
 * Two fingers on an instrument (ruler, set squares, protractor, compass): it follows them as a
 * real one would under two fingers. The midpoint of the fingers moves it, the turn of the line
 * between them turns it about that midpoint, and for the compass alone the spread of the fingers
 * opens or closes it. Turning snaps to whole degrees and holds at every multiple of 45° for
 * [HOLD_DEG] on either side, so a horizontal, vertical or diagonal ruler is easy to get.
 *
 * Plain Kotlin (no Android classes), so it is unit-tested on the JVM (`InstrumentGestureTest`).
 */
object InstrumentGesture {
    /** Degrees on either side of a multiple of 45° where the instrument stays on it. */
    const val HOLD_DEG = 2.0
    /** Smallest compass opening (page units), as with one finger. */
    const val MIN_RADIUS = 8.0

    /**
     * The pose of an instrument that was at [start] when the fingers were at [from], now that
     * they are at [to]. [scales] (the compass) lets the finger spread change the size.
     */
    fun follow(start: InstrumentPose, from: FingerPair, to: FingerPair, scales: Boolean): InstrumentPose {
        val wanted = start.angle + wrap(to.angle - from.angle)
        val angle = snap(wanted)
        val turn = angle - start.angle
        // The origin turns about the fingers' first midpoint, then moves with the midpoint.
        val dx = start.x - from.midX
        val dy = start.y - from.midY
        val c = cos(turn)
        val s = sin(turn)
        val x = to.midX + dx * c - dy * s
        val y = to.midY + dx * s + dy * c
        val size = if (scales && from.distance > 1e-6) (start.size * to.distance / from.distance).coerceAtLeast(MIN_RADIUS) else start.size
        return InstrumentPose(x, y, angle, size)
    }

    /** Whole degrees, held at multiples of 45° within [HOLD_DEG]. */
    fun snap(angle: Double): Double {
        val deg = Math.toDegrees(angle)
        val near45 = (deg / 45.0).roundToInt() * 45.0
        val d = if (abs(deg - near45) <= HOLD_DEG) near45 else deg.roundToInt().toDouble()
        return Math.toRadians(d)
    }

    /** An angle brought into (−π, π], so a turn across ±180° is not taken for a full turn. */
    fun wrap(a: Double): Double {
        var r = a % (2 * PI)
        if (r > PI) r -= 2 * PI
        if (r <= -PI) r += 2 * PI
        return r
    }

    /**
     * The angle shown while turning, in degrees as read on paper (counter-clockwise from the
     * right, the screen's y axis pointing down), 0–359.
     */
    fun degreesShown(angle: Double): Int {
        val d = (-Math.toDegrees(angle)).roundToInt() % 360
        return if (d < 0) d + 360 else d
    }
}
