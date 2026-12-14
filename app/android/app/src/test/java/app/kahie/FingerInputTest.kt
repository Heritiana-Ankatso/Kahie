package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Test

class FingerInputTest {
    private fun use(
        finger: Boolean = true,
        stylusSeen: Boolean = true,
        action: FingerAction = FingerAction.ERASE,
        inkTool: Boolean = true,
        msSinceStylus: Long? = 5_000,
    ) = FingerInput.use(finger, stylusSeen, action, inkTool, msSinceStylus)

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

    @Test fun palmRightAfterTheStylusDoesNothing() {
        assertEquals(TouchUse.IGNORE, use(msSinceStylus = 0))
        assertEquals(TouchUse.IGNORE, use(msSinceStylus = FingerInput.PALM_MS - 1))
        assertEquals(TouchUse.ERASE, use(msSinceStylus = FingerInput.PALM_MS))
        assertEquals(TouchUse.ERASE, use(msSinceStylus = null))
        // Only the eraser choice guards against palms; drawing with a finger is unchanged.
        assertEquals(TouchUse.DRAW, use(action = FingerAction.DRAW, msSinceStylus = 0))
    }
}
