package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class InstrumentGestureTest {
    private val eps = 1e-6
    private fun deg(d: Double) = Math.toRadians(d)

    /** Two fingers 200 units apart, centred on (cx, cy), along direction [a]. */
    private fun pair(cx: Double, cy: Double, a: Double, half: Double = 100.0) =
        FingerPair(cx - half * cos(a), cy - half * sin(a), cx + half * cos(a), cy + half * sin(a))

    @Test fun movingBothFingersMovesTheInstrument() {
        val start = InstrumentPose(100.0, 200.0, 0.0, 500.0)
        val p = InstrumentGesture.follow(start, pair(300.0, 300.0, 0.0), pair(340.0, 250.0, 0.0), scales = false)
        assertEquals(140.0, p.x, eps)
        assertEquals(150.0, p.y, eps)
        assertEquals(0.0, p.angle, eps)
        assertEquals(500.0, p.size, eps)
    }

    @Test fun turningTheFingersTurnsItAboutTheirMidpoint() {
        // The origin lies 200 units left of the midpoint; a quarter turn puts it 200 units above.
        val start = InstrumentPose(100.0, 300.0, 0.0, 500.0)
        val p = InstrumentGesture.follow(start, pair(300.0, 300.0, 0.0), pair(300.0, 300.0, deg(90.0)), scales = false)
        assertEquals(deg(90.0), p.angle, eps)
        assertEquals(300.0, p.x, eps)
        assertEquals(100.0, p.y, eps)
    }

    @Test fun theMidpointUnderTheFingersStaysUnderThem() {
        // A point of the ruler under the fingers' midpoint is still under it after a move and a turn.
        val start = InstrumentPose(0.0, 0.0, deg(10.0), 800.0)
        val from = pair(300.0, 120.0, deg(30.0))
        val to = pair(420.0, 260.0, deg(70.0))
        val p = InstrumentGesture.follow(start, from, to, scales = false)
        // Coordinates of the midpoint in the instrument's own frame, before and after.
        fun local(px: Double, py: Double, o: InstrumentPose): Pair<Double, Double> {
            val dx = px - o.x
            val dy = py - o.y
            return (dx * cos(o.angle) + dy * sin(o.angle)) to (-dx * sin(o.angle) + dy * cos(o.angle))
        }
        val (u0, v0) = local(from.midX, from.midY, start)
        val (u1, v1) = local(to.midX, to.midY, p)
        assertEquals(u0, u1, eps)
        assertEquals(v0, v1, eps)
        assertEquals(deg(50.0), p.angle, eps)
    }

    @Test fun turningSnapsToWholeDegreesAndHoldsAtMultiplesOf45() {
        assertEquals(deg(31.0), InstrumentGesture.snap(deg(30.6)), eps)
        assertEquals(deg(45.0), InstrumentGesture.snap(deg(46.9)), eps)
        assertEquals(deg(45.0), InstrumentGesture.snap(deg(43.2)), eps)
        assertEquals(deg(48.0), InstrumentGesture.snap(deg(47.6)), eps)
        assertEquals(deg(0.0), InstrumentGesture.snap(deg(-1.8)), eps)
        assertEquals(deg(-90.0), InstrumentGesture.snap(deg(-91.5)), eps)
        // The fingers turned by 88.4°: the ruler stops at 90°.
        val p = InstrumentGesture.follow(InstrumentPose(0.0, 0.0, 0.0, 400.0), pair(0.0, 0.0, 0.0), pair(0.0, 0.0, deg(88.4)), scales = false)
        assertEquals(deg(90.0), p.angle, eps)
    }

    @Test fun aTurnAcrossTheBackIsNotAFullTurn() {
        // From 170° to −170° is a 20° turn, not −340°.
        val p = InstrumentGesture.follow(InstrumentPose(0.0, 0.0, deg(20.0), 400.0), pair(0.0, 0.0, deg(170.0)), pair(0.0, 0.0, deg(-170.0)), scales = false)
        assertEquals(deg(40.0), p.angle, eps)
        assertEquals(0.5, InstrumentGesture.wrap(2 * PI + 0.5), eps)
        assertEquals(-0.5, InstrumentGesture.wrap(-2 * PI - 0.5), eps)
    }

    @Test fun onlyTheCompassOpensWithTheFingers() {
        val start = InstrumentPose(0.0, 0.0, 0.0, 120.0)
        val from = pair(0.0, 0.0, 0.0, half = 50.0)
        val to = pair(0.0, 0.0, 0.0, half = 100.0)
        assertEquals(240.0, InstrumentGesture.follow(start, from, to, scales = true).size, eps)
        assertEquals(120.0, InstrumentGesture.follow(start, from, to, scales = false).size, eps)
        // Never closed below the smallest opening.
        val tiny = InstrumentGesture.follow(start, to, pair(0.0, 0.0, 0.0, half = 1.0), scales = true)
        assertEquals(InstrumentGesture.MIN_RADIUS, tiny.size, eps)
    }

    @Test fun angleShownReadsCounterClockwise() {
        assertEquals(0, InstrumentGesture.degreesShown(0.0))
        // Screen y points down: turning to −30° (up and to the right) reads 30°.
        assertEquals(30, InstrumentGesture.degreesShown(deg(-30.0)))
        assertEquals(270, InstrumentGesture.degreesShown(deg(90.0)))
        assertEquals(0, InstrumentGesture.degreesShown(deg(360.0)))
    }
}
