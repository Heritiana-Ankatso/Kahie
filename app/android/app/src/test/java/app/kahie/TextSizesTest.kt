package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Test

class TextSizesTest {
    @Test fun nearestStepIsByRatio() {
        assertEquals(16f, TextSizes.nearest(15f))
        assertEquals(20f, TextSizes.nearest(19f))
        assertEquals(48f, TextSizes.nearest(90f))
        assertEquals(12f, TextSizes.nearest(0f))
    }

    @Test fun stepsStopAtTheEnds() {
        assertEquals(24f, TextSizes.step(20f, 1))
        assertEquals(18f, TextSizes.step(19f, -1))
        assertEquals(48f, TextSizes.step(48f, 1))
        assertEquals(12f, TextSizes.step(12f, -1))
    }

    @Test fun sizesShowInPoints() {
        assertEquals("12 pt", TextSizes.label(16f))
        assertEquals("15 pt", TextSizes.label(20f))
    }

    @Test fun handwritingSizeIsSnappedAndKeptInRange() {
        assertEquals(20f, TextSizes.forHandwriting(0f, listOf(33f, 30f, 36f), emptyList()))
        assertEquals(14f, TextSizes.forHandwriting(0f, listOf(10f), emptyList()))
        assertEquals(40f, TextSizes.forHandwriting(0f, listOf(200f), emptyList()))
        assertEquals(20f, TextSizes.forHandwriting(0f, emptyList(), emptyList()))
    }

    @Test fun aCloseSizeOnThePageIsReused() {
        // 40 / 1.65 ≈ 24, close to the page's 20: the page's size wins, so blocks match.
        assertEquals(20f, TextSizes.forHandwriting(0f, listOf(40f), listOf(20f, 20f, 24f)))
        // Much larger writing (a title written apart) keeps its own size.
        assertEquals(40f, TextSizes.forHandwriting(0f, listOf(80f), listOf(20f)))
    }

    @Test fun aFixedSizeWins() {
        assertEquals(24f, TextSizes.forHandwriting(24f, listOf(80f), listOf(20f)))
    }
}
