package app.kahie

import app.kahie.LibraryDrop.Zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryDropTest {
    @Test fun aNotebookOnAFolderGoesInside() {
        assertEquals(Zone.INTO, LibraryDrop.zone(draggedFolder = false, targetFolder = true, f = 0.05f, customOrder = false))
        assertEquals(Zone.INTO, LibraryDrop.zone(false, true, 0.95f, true))
    }

    @Test fun aFolderOnAFolderGoesBeforeInsideOrAfter() {
        assertEquals(Zone.BEFORE, LibraryDrop.zone(true, true, 0.1f, false))
        assertEquals(Zone.INTO, LibraryDrop.zone(true, true, 0.5f, false))
        assertEquals(Zone.AFTER, LibraryDrop.zone(true, true, 0.9f, false))
    }

    @Test fun notebooksArrangeOnlyInTheUsersOwnOrder() {
        assertNull(LibraryDrop.zone(false, false, 0.2f, customOrder = false))
        assertEquals(Zone.BEFORE, LibraryDrop.zone(false, false, 0.2f, customOrder = true))
        assertEquals(Zone.AFTER, LibraryDrop.zone(false, false, 0.7f, customOrder = true))
        // Folders always list first, so a folder never goes between notebooks.
        assertNull(LibraryDrop.zone(true, false, 0.2f, customOrder = true))
    }

    @Test fun nothingHappensOnItself() {
        assertNull(LibraryDrop.zone(true, true, 0.5f, true, same = true))
        assertNull(LibraryDrop.zone(false, false, 0.2f, true, same = true))
    }

    @Test fun edgeScrollSpeedsUpTowardTheEnds() {
        assertEquals(0, LibraryDrop.edgeScroll(500f, 1000f, 100f, 20f))
        val nearTop = LibraryDrop.edgeScroll(10f, 1000f, 100f, 20f)
        val lessNearTop = LibraryDrop.edgeScroll(80f, 1000f, 100f, 20f)
        assertTrue(nearTop < lessNearTop && lessNearTop < 0)
        assertEquals(-20, LibraryDrop.edgeScroll(-30f, 1000f, 100f, 20f))
        assertTrue(LibraryDrop.edgeScroll(995f, 1000f, 100f, 20f) > LibraryDrop.edgeScroll(920f, 1000f, 100f, 20f))
        assertEquals(20, LibraryDrop.edgeScroll(1040f, 1000f, 100f, 20f))
        assertEquals(0, LibraryDrop.edgeScroll(10f, 0f, 100f, 20f))
    }
}
