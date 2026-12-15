package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Test

class FingerInputTest {
    private fun use(
        finger: Boolean = true,
        stylusSeen: Boolean = true,
        action: FingerAction = FingerAction.ERASE,
        inkTool: Boolean = true,
    ) = FingerInput.use(finger, stylusSeen, action, inkTool)

    @Test fun defaultIsErase() {
        assertEquals(FingerAction.ERASE, FingerAction.fromPref(0))
        assertEquals(FingerAction.ERASE, FingerAction.fromPref(42))
    }

    @Test fun prefValuesRoundTrip() {
        for (a in FingerAction.entries) assertEquals(a, FingerAction.fromPref(a.pref))
    }

    @Test fun stylusDrawsAndFingerErasesByDefault() {
        assertEquals(TouchUse.DRAW, use(finger = false))
        assertEquals(TouchUse.ERASE, use())
    }

    @Test fun fingerDrawsUntilAStylusIsUsed() {
        assertEquals(TouchUse.DRAW, use(stylusSeen = false))
        assertEquals(TouchUse.DRAW, use(stylusSeen = false, action = FingerAction.NAVIGATE))
    }

    @Test fun otherChoices() {
        assertEquals(TouchUse.DRAW, use(action = FingerAction.DRAW))
        assertEquals(TouchUse.NAVIGATE, use(action = FingerAction.NAVIGATE))
        assertEquals(TouchUse.NAVIGATE, use(action = FingerAction.NAVIGATE, inkTool = false))
        assertEquals(TouchUse.DRAW, use(finger = false, action = FingerAction.NAVIGATE))
    }

    @Test fun nonInkToolsKeepTheirFingerBehaviour() {
        assertEquals(TouchUse.DRAW, use(inkTool = false))
    }

    @Test fun aTapSelects() {
        val t = TapOrDrag(slop = 10f)
        t.down(100f, 100f, 0)
        assertEquals(false, t.move(104f, 103f))
        assertEquals(true, t.up(180))
        assertEquals(false, t.pending)
    }

    @Test fun aDragErasesFromWhereItStarted() {
        val t = TapOrDrag(slop = 10f)
        t.down(100f, 100f, 0)
        assertEquals(false, t.move(106f, 100f))
        assertEquals(true, t.move(112f, 100f))
        assertEquals("decided only once", false, t.move(140f, 100f))
        assertEquals("a drag is not a tap", false, t.up(200))
        assertEquals(100f, t.downX, 0f)
    }

    @Test fun aLongStillPressIsNothing() {
        val t = TapOrDrag(slop = 10f, maxTapMs = 500)
        t.down(0f, 0f, 1000)
        assertEquals(false, t.up(1700))
    }

    @Test fun cancelledFingerDoesNothing() {
        val t = TapOrDrag(slop = 10f)
        t.down(0f, 0f, 0)
        t.cancel()
        assertEquals(false, t.move(50f, 0f))
        assertEquals(false, t.up(10))
    }
}
