package app.kahie.graphs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphGestureTest {
    @Test
    fun dragFromAVertexDrawsAnEdgeUnlessHeld() {
        assertEquals(GraphGesture.Mode.DRAW, GraphGesture.afterMove(GraphGesture.Mode.VERTEX, held = false, dragMoves = false))
        assertEquals(GraphGesture.Mode.MOVE, GraphGesture.afterMove(GraphGesture.Mode.VERTEX, held = true, dragMoves = false))
        // With "drag moves vertices" the two swap.
        assertEquals(GraphGesture.Mode.MOVE, GraphGesture.afterMove(GraphGesture.Mode.VERTEX, held = false, dragMoves = true))
        assertEquals(GraphGesture.Mode.DRAW, GraphGesture.afterMove(GraphGesture.Mode.VERTEX, held = true, dragMoves = true))
        assertEquals(GraphGesture.Mode.BEND, GraphGesture.afterMove(GraphGesture.Mode.EDGE, held = false, dragMoves = false))
        assertEquals(GraphGesture.Mode.NEW, GraphGesture.afterMove(GraphGesture.Mode.EMPTY, held = false, dragMoves = false))
    }

    @Test
    fun nearestHandleAndJoining() {
        val hs = listOf(0f to 0f, 10f to 0f, 30f to 0f)
        assertEquals(1, GraphGesture.nearestEdgeHandle(hs, 8f, 1f, 5f))
        assertEquals(-1, GraphGesture.nearestEdgeHandle(hs, 20f, 0f, 5f))
        val cm = GraphGesture.UNITS_PER_CM.toFloat()
        assertTrue(GraphGesture.joins(listOf(0f to 0f), 5f * cm, 0f))
        assertFalse(GraphGesture.joins(listOf(0f to 0f), 7f * cm, 0f))
        assertFalse(GraphGesture.joins(emptyList(), 0f, 0f))
    }

    @Test
    fun rubberBandBendsLikeTheCore() {
        // a→b to the right: a positive bend goes down the screen (y grows), as in the core.
        val (cx, cy) = GraphGesture.control(0f, 0f, 100f, 0f, 0.25f)
        assertEquals(50f, cx, 1e-4f)
        assertEquals(25f, cy, 1e-4f)
    }

    @Test
    fun readyGraphSizes() {
        val cm = GraphGesture.UNITS_PER_CM
        assertEquals(5.0 * cm, GraphGesture.presetSize("cycle", 5, 0), 1e-9)
        assertTrue(GraphGesture.presetSize("complete", 15, 0) > GraphGesture.presetSize("complete", 5, 0))
        assertEquals(3..30, GraphGesture.countRange("wheel"))
    }
}
