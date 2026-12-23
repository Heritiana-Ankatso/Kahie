package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Test

class UnsureWordsTest {
    @Test fun caseAndPunctuationAreNotDifferences() {
        assertEquals(listOf("Soit f."), UnsureWords.choices(listOf("Soit f.", "soit f", "Soit f,")))
    }

    @Test fun differentWordsAreChoices() {
        assertEquals(listOf("le chat", "le chap", "le chai"), UnsureWords.choices(listOf("le chat", "le chap", "le chai", "le cha")))
    }

    @Test fun unsureLinesSkipFormulasAndSingleReadings() {
        val alts = listOf(listOf("a b", "a d"), listOf("x"), listOf("3x=1", "3x=7"), listOf("", "ok"))
        assertEquals(listOf(0), UnsureWords.unsure(alts, listOf(false, false, true, false)))
    }
}
