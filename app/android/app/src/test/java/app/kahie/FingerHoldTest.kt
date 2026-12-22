package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Finger-hold lasso rules in [PalmRejection]: which finger holds the page when the stylus lands. */
class FingerHoldTest {
    // 10 px per mm keeps the numbers readable.
    private fun pr() = PalmRejection(10f)
    private val tip = 1000f
    private val fingertip = 90f // 9 mm
    private val hold = PalmRejection.HOLD_MS

    private fun finger(p: PalmRejection, id: Int, t: Long, x: Float = 300f, y: Float = 300f, major: Float = fingertip) =
        p.down(id, stylus = false, palmTool = false, x = x, y = y, major = major, t = t)

    private fun pen(p: PalmRejection, id: Int, t: Long, x: Float = tip, y: Float = tip) =
        p.down(id, stylus = true, palmTool = false, x = x, y = y, major = 0f, t = t)

    @Test fun stillFingerAwayFromTheHandHoldsThePage() {
        val p = pr()
        // Left of the pen, as the other hand of a right-handed writer.
        finger(p, 0, t = 0, x = tip - 400f, y = tip + 100f)
        p.move(0, fingertip, tip - 390f, tip + 105f) // 1 mm of jitter
        pen(p, 1, t = hold)
        assertEquals(PointerKind.HOLD, p.kindOf(0))
        assertTrue(p.holdDown)
        assertEquals(0, p.holdId)
        // It keeps other fingers from navigating and counts as resting, not as a finger.
        assertTrue(p.palmDown)
        assertTrue(p.resting(0))
        assertEquals(0, p.fingerCount)
    }

    @Test fun holdStaysForASecondPenLandingAndEndsWhenItLifts() {
        val p = pr()
        finger(p, 0, t = 0)
        pen(p, 1, t = 1_000)
        p.up(1)
        // The pen lands again while the finger still holds.
        pen(p, 2, t = 2_000)
        assertEquals(PointerKind.HOLD, p.kindOf(0))
        p.up(0)
        assertFalse(p.holdDown)
    }

    @Test fun tooShortAHoldIsThePalmAsBefore() {
        val p = pr()
        finger(p, 0, t = 0)
        pen(p, 1, t = hold - 1)
        assertEquals(PointerKind.PALM, p.kindOf(0))
    }

    @Test fun aMovingFingerIsNotAHold() {
        val p = pr()
        finger(p, 0, t = 0)
        p.move(0, fingertip, 300f + PalmRejection.HOLD_STILL_MM * 10f + 1f, 300f)
        p.move(0, fingertip, 300f, 300f) // came back: it still moved
        pen(p, 1, t = 1_000)
        assertEquals(PointerKind.PALM, p.kindOf(0))
    }

    @Test fun aWideContactIsNotAHold() {
        val p = pr()
        finger(p, 0, t = 0, major = PalmRejection.HOLD_MAJOR_MM * 10f)
        pen(p, 1, t = 1_000)
        assertEquals(PointerKind.PALM, p.kindOf(0))
        // Also when it only grew wide after landing.
        val q = pr()
        finger(q, 0, t = 0)
        q.move(0, PalmRejection.HOLD_MAJOR_MM * 10f + 5f, 300f, 300f)
        pen(q, 1, t = 1_000)
        assertEquals(PointerKind.PALM, q.kindOf(0))
    }

    @Test fun unknownContactSizeIsAccepted() {
        val p = pr()
        finger(p, 0, t = 0, major = 0f)
        pen(p, 1, t = 1_000)
        assertEquals(PointerKind.HOLD, p.kindOf(0))
    }

    @Test fun fingerInTheWritingHandsZoneIsThePalm() {
        // Right-handed: 4 cm below and 3 cm right of where the pen lands.
        val p = pr()
        finger(p, 0, t = 0, x = tip + 300f, y = tip + 400f)
        pen(p, 1, t = 1_000)
        assertEquals(PointerKind.PALM, p.kindOf(0))
        // The same spot is the free hand's for a left-handed writer.
        val q = pr().apply { leftHanded = true }
        finger(q, 0, t = 0, x = tip + 300f, y = tip + 400f)
        pen(q, 1, t = 1_000)
        assertEquals(PointerKind.HOLD, q.kindOf(0))
    }

    @Test fun twoContactsAreTheHandNotAHold() {
        val p = pr()
        finger(p, 0, t = 0)
        finger(p, 1, t = 10, x = 200f)
        pen(p, 2, t = 1_000)
        assertEquals(PointerKind.PALM, p.kindOf(0))
        assertEquals(PointerKind.PALM, p.kindOf(1))
    }

    @Test fun fingerThatLandedWhileThePenHoveredCanHold() {
        val p = pr()
        p.stylus(tip, tip, t = 10_000) // the pen hovers over the page
        assertEquals(PointerKind.PALM, finger(p, 0, t = 10_100, x = tip - 400f, y = tip)) // does nothing meanwhile
        pen(p, 1, t = 10_100 + hold)
        assertEquals(PointerKind.HOLD, p.kindOf(0))
    }

    @Test fun aSurePalmNeverHolds() {
        val p = pr()
        p.down(0, stylus = false, palmTool = true, x = 300f, y = 300f, major = fingertip, t = 0)
        pen(p, 1, t = 1_000)
        assertEquals(PointerKind.PALM, p.kindOf(0))
        // Android cancelled the finger: a palm, not a hold.
        val q = pr()
        finger(q, 0, t = 0)
        q.markPalm(0)
        pen(q, 1, t = 1_000)
        assertEquals(PointerKind.PALM, q.kindOf(0))
    }

    @Test fun switchedOffOrDroppedItIsThePalm() {
        val p = pr().apply { holdEnabled = false }
        finger(p, 0, t = 0)
        pen(p, 1, t = 1_000)
        assertEquals(PointerKind.PALM, p.kindOf(0))
        val q = pr()
        finger(q, 0, t = 0)
        pen(q, 1, t = 1_000)
        q.dropHold()
        assertEquals(PointerKind.PALM, q.kindOf(0))
        assertFalse(q.holdDown)
    }

    @Test fun aFingerLandingWhileTheHoldStaysIsAPalm() {
        val p = pr()
        finger(p, 0, t = 0)
        pen(p, 1, t = 1_000)
        p.up(1)
        assertEquals(PointerKind.PALM, finger(p, 2, t = 5_000))
    }
}
