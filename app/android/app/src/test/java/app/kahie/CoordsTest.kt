package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Test

class CoordsTest {
    @Test fun oneLineIsOnePiece() {
        assertEquals(listOf(0 until 6), Coords.pieces(listOf(0f, 0f, 1f, 1f, 2f, 0f)))
    }

    @Test fun nanLiftsThePen() {
        val n = Float.NaN
        val c = listOf(0f, 0f, 1f, 0f, n, n, 5f, 5f, 6f, 5f, 7f, 5f)
        assertEquals(listOf(0 until 4, 6 until 12), Coords.pieces(c))
    }

    @Test fun leadingTrailingAndDoubleGapsAreSkipped() {
        val n = Float.NaN
        val c = listOf(n, n, 1f, 1f, 2f, 2f, n, n, n, n, 3f, 3f, n, n)
        assertEquals(listOf(2 until 6, 10 until 12), Coords.pieces(c))
        assertEquals(emptyList<IntRange>(), Coords.pieces(listOf(n, n)))
    }
}
