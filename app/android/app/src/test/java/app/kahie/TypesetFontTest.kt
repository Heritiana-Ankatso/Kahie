package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TypesetFontTest {
    @Test fun unknownOrMissingKeyGivesTheDefault() {
        assertEquals(TypesetFont.DEFAULT, TypesetFont.choiceFor(null).key)
        assertEquals(TypesetFont.DEFAULT, TypesetFont.choiceFor("comic").key)
        assertEquals("serif", TypesetFont.choiceFor("serif").key)
    }

    @Test fun keysAreUniqueAndOnlyTheSystemFontHasNoFile() {
        val keys = TypesetFont.CHOICES.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertNull(TypesetFont.choiceFor("system").asset)
        assertTrue(TypesetFont.CHOICES.filter { it.key != "system" }.all { it.asset != null })
    }

    @Test fun everyBundledFontShipsWithItsLicence() {
        val dir = listOf("src/main/assets/fonts", "app/src/main/assets/fonts").map(::File).first { it.isDirectory }
        for (c in TypesetFont.CHOICES) {
            val asset = c.asset ?: continue
            assertTrue("$asset missing", File(dir, asset).isFile)
            val licence = asset.substringBefore('-') + "-OFL.txt"
            assertTrue("$licence missing", File(dir, licence).isFile)
        }
    }
}
