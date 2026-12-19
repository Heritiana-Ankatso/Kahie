package app.kahie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class IconSearchTest {
    private val tsv = """
        menu_book	ea19	Text
        book	e865	Actions
        book_2	f53e	Actions
        calculate	ea5f	Business
        functions	e24a	Text
        music_note	e405	Audio & Video
        school	e80c	Social
        local_library	e54b	Maps
        library_books	e02f	Audio & Video
        library_books_alt	e02f	Other
    """.trimIndent()
    private val fr = "# French\ncahier\tmenu_book book\nmathématiques\tcalculate functions\nmusique\tmusic_note\nécole\tschool\n"
    private val lib = IconSearch.parse(tsv, listOf(fr))

    @Test fun namesSharingAGlyphBecomeOneIcon() {
        val books = lib.icons.filter { it.codepoint == 0xe02f }
        assertEquals(1, books.size)
        assertEquals("library_books", books[0].name)
        assertEquals(listOf("library_books_alt"), books[0].aliases)
        assertEquals("Audio & Video", books[0].category)
        assertEquals(books[0], lib.find("library_books_alt"))
    }

    @Test fun searchFindsByPrefixOfEveryWordBestFirst() {
        assertEquals(listOf("book", "book_2", "menu_book"), lib.search("book").map { it.name }.take(3))
        assertEquals(listOf("library_books", "local_library"), lib.search("libr").map { it.name }.sorted())
        assertEquals(listOf("local_library"), lib.search("local lib").map { it.name })
        assertTrue(lib.search("zzz").isEmpty())
    }

    @Test fun frenchWordsFindIconsWithoutAccents() {
        assertEquals(setOf("calculate", "functions"), lib.search("mathematiques").map { it.name }.toSet())
        assertEquals(listOf("school"), lib.search("École").map { it.name })
        assertEquals(setOf("menu_book", "book"), lib.search("cahier").map { it.name }.toSet())
    }

    @Test fun categoriesFilterAndOtherComesLast() {
        assertEquals(listOf("book", "book_2"), lib.search("", "Actions").map { it.name })
        assertEquals(listOf("functions"), lib.search("fun", "Text").map { it.name })
        val withOther = IconSearch.parse("a\te000\tOther\nb\te001\tText\n")
        assertEquals(listOf("Text", "Other"), withOther.categories)
    }

    /** The library shipped in the app: thousands of icons, and every translated word points at one. */
    @Test fun theShippedLibraryIsComplete() {
        val dir = listOf("src/main/assets/icon-library", "app/src/main/assets/icon-library").map(::File).firstOrNull { it.isDirectory }
            ?: return
        val names = File(dir, "icons.tsv").readLines().map { it.substringBefore('\t') }.toSet()
        assertTrue(names.size > 3000)
        for (f in listOf("keywords-fr.tsv", "keywords-mg.tsv")) {
            for (line in File(dir, f).readLines()) {
                if (line.isBlank() || line.startsWith("#")) continue
                for (n in line.substringAfter('\t').split(' ').filter { it.isNotEmpty() }) assertTrue("$f: $n", n in names)
            }
        }
        val shipped = IconSearch.parse(File(dir, "icons.tsv").readText())
        assertNotNull(shipped.find("folder"))
        assertTrue(shipped.categories.size >= 15)
        assertTrue(File(dir, "material-symbols-outlined.ttf").length() > 500_000)
    }
}
