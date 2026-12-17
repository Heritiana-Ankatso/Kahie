package app.kahie

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InkInterruptTest {
    @Test
    fun anEraseThatWentOnIsKept() {
        // Erasing for a second, then a palm or a second finger: what vanished stays erased.
        assertTrue(InkInterrupt.keepErase(1000))
        assertTrue(InkInterrupt.keepErase(InkInterrupt.KEEP_AFTER_MS))
    }

    @Test
    fun theStartOfAPinchIsGivenUp() {
        // The second finger of a pinch lands within a few tens of milliseconds.
        assertFalse(InkInterrupt.keepErase(0))
        assertFalse(InkInterrupt.keepErase(120))
        assertFalse(InkInterrupt.keepErase(InkInterrupt.KEEP_AFTER_MS - 1))
    }
}
