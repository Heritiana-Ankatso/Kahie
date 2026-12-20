package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class InkPredictorTest {
    /** A pen moving at (vx, vy) page units per ms, one sample every 4 ms (240 Hz). */
    private fun moving(vx: Float, vy: Float, n: Int = 10, p: InkPredictor = InkPredictor(horizonMs = 10f, maxDistance = 100f)): InkPredictor {
        for (i in 0 until n) p.add(i * 4 * vx, i * 4 * vy, 1000L + i * 4)
        return p
    }

    @Test
    fun aSteadyStrokeIsExtendedAlongItsDirection() {
        val p = moving(0.5f, 0f)
        val last = 9 * 4 * 0.5f
        val out = p.predict(1000L + 36)
        assertEquals(4, out.size)
        assertEquals(last + 2.5, out[0], 1e-4)
        assertEquals(last + 5.0, out[2], 1e-4)
        assertEquals(0.0, out[1], 1e-6)
        assertEquals(0.0, out[3], 1e-6)
    }

    @Test
    fun thePredictionIsCapped() {
        val p = moving(3f, 4f, p = InkPredictor(horizonMs = 10f, maxDistance = 8f))
        val out = p.predict(1036L)
        val lastX = 9 * 4 * 3f
        val lastY = 9 * 4 * 4f
        assertEquals(8.0, hypot(out[2] - lastX, out[3] - lastY), 1e-3)
    }

    @Test
    fun nothingIsPredictedWhenSlowStoppedOrJustStarted() {
        assertEquals(0, moving(0.01f, 0f).predict(1036L).size)
        // No sample for a while: the pen stopped there.
        assertEquals(0, moving(0.5f, 0f).predict(1036L + 40).size)
        val p = InkPredictor()
        p.add(0f, 0f, 1000L)
        p.add(2f, 0f, 1004L)
        assertEquals(0, p.predict(1004L).size)
        p.reset()
        assertEquals(0, p.predict(1004L).size)
    }

    @Test
    fun aSharpTurnStopsThePrediction() {
        val p = moving(0.5f, 0f, n = 8)
        // Straight back: a reversal at the end of the stroke.
        p.add(7 * 4 * 0.5f - 2f, 0f, 1000L + 32)
        p.add(7 * 4 * 0.5f - 4f, 0f, 1000L + 36)
        assertEquals(0, p.predict(1036L).size)
    }

    @Test
    fun repeatedAndOutOfOrderSamplesAreHarmless() {
        val p = moving(0.5f, 0f)
        p.add(18f, 0f, 1036L)
        p.add(0f, 50f, 1000L)
        val out = p.predict(1036L)
        assertTrue(out.size == 4 && out[2] > 18.0 && out[3] == 0.0)
    }

    @Test
    fun horizonIsAFrameAndAHalf() {
        assertEquals(24f, InkPredictor.horizonFor(60f), 0.01f)
        assertEquals(12.5f, InkPredictor.horizonFor(120f), 0.01f)
        assertEquals(10f, InkPredictor.horizonFor(240f), 0.01f)
    }
}
