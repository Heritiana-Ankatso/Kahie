package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Two fingers held on the page turn the pen into a straight-line tool ([PalmRejection.lineHoldDown]). */
class LineHoldTest {
    private fun pr() = PalmRejection(10f) // 10 px per mm
    private val tip = 1000f
    private val fingertip = 90f
    private val hold = PalmRejection.HOLD_MS

    private fun finger(p: PalmRejection, id: Int, t: Long, x: Float, y: Float = 300f, major: Float = fingertip) =
        p.down(id, stylus = false, palmTool = false, x = x, y = y, major = major, t = t)

    private fun pen(p: PalmRejection, id: Int, t: Long) =
        p.down(id, stylus = true, palmTool = false, x = tip, y = tip, major = 0f, t = t)

    @Test fun twoStillFingersApartHoldThePageForStraightLines() {
        val p = pr()
        finger(p, 0, 0, x = 200f)
        finger(p, 1, 20, x = 500f)
        pen(p, 2, t = hold + 100)
        assertEquals(PointerKind.LINE_HOLD, p.kindOf(0))
        assertEquals(PointerKind.LINE_HOLD, p.kindOf(1))
        assertEquals(PointerKind.STYLUS, p.kindOf(2))
        assertTrue(p.lineHoldDown)
        assertFalse(p.holdDown)
        // They rest: no navigating, no undo, no palm.
        assertTrue(p.palmDown)
        assertTrue(p.resting(0) && p.resting(1))
        assertEquals(0, p.fingerCount)
    }

    @Test fun theFingersStayHoldingForTheNextLine() {
        val p = pr()
        finger(p, 0, 0, x = 200f)
        finger(p, 1, 20, x = 500f)
        pen(p, 2, t = 1_000)
        p.up(2)
        pen(p, 3, t = 2_000)
        assertTrue(p.lineHoldDown)
        p.up(0)
        p.up(1)
        assertFalse(p.lineHoldDown)
    }

    @Test fun fingersThatMovedOrJustLandedAreThePalmAsBefore() {
        val moved = pr()
        finger(moved, 0, 0, x = 200f)
        finger(moved, 1, 20, x = 500f)
        moved.move(1, fingertip, 560f, 300f) // 6 cm: a scroll or pinch
        pen(moved, 2, t = 1_000)
        assertFalse(moved.lineHoldDown)
        assertEquals(PointerKind.PALM, moved.kindOf(0))

        val young = pr()
        finger(young, 0, 0, x = 200f)
        finger(young, 1, 20, x = 500f)
        pen(young, 2, t = hold - 100)
        assertFalse(young.lineHoldDown)
    }

    @Test fun twoFingersTooCloseTogetherAreAHand() {
        val p = pr()
        finger(p, 0, 0, x = 200f)
        finger(p, 1, 20, x = 250f) // 5 mm apart
        pen(p, 2, t = 1_000)
        assertFalse(p.lineHoldDown)
        assertEquals(PointerKind.PALM, p.kindOf(0))
    }

    @Test fun aBigContactOrAThirdFingerIsNoLineHold() {
        val big = pr()
        finger(big, 0, 0, x = 200f)
        finger(big, 1, 20, x = 500f, major = 200f) // the side of a hand
        pen(big, 2, t = 1_000)
        assertFalse(big.lineHoldDown)

        val three = pr()
        finger(three, 0, 0, x = 200f)
        finger(three, 1, 20, x = 500f)
        finger(three, 2, 30, x = 800f)
        pen(three, 3, t = 1_000)
        assertFalse(three.lineHoldDown)
    }

    @Test fun canBeSwitchedOffAndDropped() {
        val off = pr().apply { lineEnabled = false }
        finger(off, 0, 0, x = 200f)
        finger(off, 1, 20, x = 500f)
        pen(off, 2, t = 1_000)
        assertFalse(off.lineHoldDown)

        val p = pr()
        finger(p, 0, 0, x = 200f)
        finger(p, 1, 20, x = 500f)
        pen(p, 2, t = 1_000)
        p.dropHold()
        assertFalse(p.lineHoldDown)
        assertEquals(PointerKind.PALM, p.kindOf(0))
    }
}
