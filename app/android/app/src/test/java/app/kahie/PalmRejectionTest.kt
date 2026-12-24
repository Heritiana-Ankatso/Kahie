package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PalmRejectionTest {
    // 10 px per mm keeps the numbers readable.
    private fun pr() = PalmRejection(10f)
    private val tip = 1000f
    private val fingertip = 90f // 9 mm
    private val palmSize = 250f // 25 mm

    private fun finger(p: PalmRejection, id: Int, t: Long, x: Float = 300f, y: Float = 300f, major: Float = fingertip) =
        p.down(id, stylus = false, palmTool = false, x = x, y = y, major = major, t = t)

    @Test fun aFingerOnItsOwnIsAFinger() {
        val p = pr()
        assertEquals(PointerKind.FINGER, finger(p, 0, t = 0))
        assertEquals(PointerKind.FINGER, p.kindOf(0))
    }

    @Test fun deliberateEraseAfterWritingWorks() {
        val p = pr()
        p.stylus(tip, tip, t = 1_000)
        // Rubbing out the word just written: level with the tip, to its left, after the grace time.
        assertEquals(PointerKind.FINGER, finger(p, 0, t = 1_000 + PalmRejection.GRACE_MS, x = tip - 150f, y = tip))
    }

    @Test fun fingerWhileTheStylusIsDownIsAPalm() {
        val p = pr()
        p.down(1, stylus = true, palmTool = false, x = tip, y = tip, major = 0f, t = 0)
        assertTrue(p.stylusDown)
        assertEquals(PointerKind.PALM, finger(p, 2, t = 5_000))
    }

    @Test fun fingerJustAfterTheStylusOrWhileItHoversIsAPalm() {
        val p = pr()
        p.stylus(tip, tip, t = 10_000) // a touch, or a hover event
        assertEquals(PointerKind.PALM, finger(p, 0, t = 10_000 + PalmRejection.GRACE_MS - 1))
    }

    @Test fun fingerFarFromTheStylusCanScrollAtOnce() {
        val p = pr()
        p.stylus(tip, tip, t = 10_000)
        assertEquals(PointerKind.FINGER, finger(p, 0, t = 10_050, x = tip - 1800f, y = tip))
    }

    @Test fun aHoveringPenDoesNotKeepFingersOutOutsideTheHandZone() {
        val p = pr()
        p.stylus(tip, tip, t = 10_000)
        p.stylus(tip, tip, t = 12_000, hover = true)
        // Above the tip (not the hand zone), long after the touch: a finger.
        assertEquals(PointerKind.FINGER, finger(p, 0, t = 12_050, x = tip, y = tip - 300f))
        // In the hand zone while the pen hovers: still the writing hand.
        assertEquals(PointerKind.PALM, finger(pr().apply { stylus(tip, tip, 10_000); stylus(tip, tip, 12_000, hover = true) }, 0, t = 12_050, x = tip + 300f, y = tip + 400f))
    }

    @Test fun fingersAlreadyDownBecomePalmsWhenTheStylusLands() {
        val p = pr()
        assertEquals(PointerKind.FINGER, finger(p, 0, t = 0))
        p.down(1, stylus = true, palmTool = false, x = tip, y = tip, major = 0f, t = 50)
        assertEquals(PointerKind.PALM, p.kindOf(0))
        assertEquals(PointerKind.STYLUS, p.kindOf(1))
    }

    @Test fun wideContactIsAPalmAtOnceOrWhenItGrows() {
        val p = pr()
        assertEquals(PointerKind.PALM, finger(p, 0, t = 0, major = palmSize))
        val q = pr()
        assertEquals(PointerKind.FINGER, finger(q, 0, t = 0))
        assertFalse(q.move(0, fingertip + 20f))
        assertTrue(q.move(0, palmSize))
        assertEquals(PointerKind.PALM, q.kindOf(0))
        assertFalse(q.move(0, palmSize)) // reported once
    }

    @Test fun nonsenseOrMissingSizesAreIgnored() {
        val p = pr()
        assertEquals(PointerKind.FINGER, finger(p, 0, t = 0, major = 0f))
        assertEquals(PointerKind.FINGER, finger(p, 1, t = 0, major = 10f * (PalmRejection.MAX_SANE_MM + 1)))
    }

    @Test fun oneHandGivesSeveralContacts() {
        val p = pr()
        finger(p, 0, t = 0, major = palmSize)
        assertTrue(p.palmDown)
        assertEquals(PointerKind.PALM, finger(p, 1, t = 10))
    }

    @Test fun androidCancelledOrPalmToolIsAPalm() {
        val p = pr()
        finger(p, 0, t = 0)
        p.markPalm(0)
        assertEquals(PointerKind.PALM, p.kindOf(0))
        assertEquals(PointerKind.PALM, pr().down(3, stylus = false, palmTool = true, x = 0f, y = 0f, major = 0f, t = 0))
    }

    @Test fun handZoneBelowTheTipOnTheHandSide() {
        val t0 = 20_000L
        val t = t0 + PalmRejection.GRACE_MS + 100 // past the grace time, within NEAR_MS
        val right = pr().apply { stylus(tip, tip, t0) }
        // 4 cm below and 3 cm right of the tip: the right hand's palm.
        assertEquals(PointerKind.PALM, finger(right, 0, t, x = tip + 300f, y = tip + 400f))
        // Same place for a left-handed writer is not their hand.
        val left = pr().apply { leftHanded = true; stylus(tip, tip, t0) }
        assertEquals(PointerKind.FINGER, finger(left, 0, t, x = tip + 300f, y = tip + 400f))
        assertEquals(PointerKind.PALM, finger(left, 1, t, x = tip - 300f, y = tip + 400f))
        // Above the tip (the line just written) is a finger.
        assertEquals(PointerKind.FINGER, finger(pr().apply { stylus(tip, tip, t0) }, 0, t, x = tip + 300f, y = tip - 50f))
        // After NEAR_MS the zone no longer applies.
        assertEquals(PointerKind.FINGER, finger(pr().apply { stylus(tip, tip, t0) }, 0, t0 + PalmRejection.NEAR_MS, x = tip + 300f, y = tip + 400f))
    }

    @Test fun twoFingersCountAndUpAndReset() {
        val p = pr()
        finger(p, 0, t = 0)
        finger(p, 1, t = 5)
        assertEquals(2, p.fingerCount)
        p.up(1)
        assertEquals(1, p.fingerCount)
        p.reset()
        assertEquals(null, p.kindOf(0))
    }

    private fun c(x: Float, y: Float, major: Float = fingertip) = PalmRejection.Contact(x, y, major)

    @Test fun twoSeparateFingertipsAreADeliberateTap() {
        assertFalse(pr().looksLikeHand(listOf(c(300f, 300f), c(500f, 300f)), t = 0))
    }

    @Test fun contactsTooCloseOrTooBigAreAHand() {
        assertTrue(pr().looksLikeHand(listOf(c(300f, 300f), c(380f, 320f)), t = 0))
        assertTrue(pr().looksLikeHand(listOf(c(300f, 300f), c(600f, 300f, major = 140f)), t = 0))
    }

    @Test fun contactsBesideTheJustUsedPenAreAHand() {
        val p = pr()
        p.stylus(tip, tip, t = 10_000)
        val pair = listOf(c(tip + 100f, tip + 300f), c(tip + 300f, tip + 300f))
        assertTrue(p.looksLikeHand(pair, t = 10_000 + PalmRejection.NEAR_MS - 1))
        assertFalse(p.looksLikeHand(pair, t = 10_000 + PalmRejection.NEAR_MS))
    }
}
