package app.kahie

import uniffi.nb_ffi.NotebookDoc
import uniffi.nb_ffi.OutlineEntry

/** Undo for a page or section dragged in the page panel or the page list. */
object OutlineUndo {
    /** Where [node] is in [outline] (the outline before the move), to put it back. */
    fun placeOf(outline: List<OutlineEntry>, node: String): OutlinePlace? =
        PageDrop.outlinePlace(outline.map { it.depth.toInt() }, outline.indexOfFirst { it.node == node })

    /** Put [node] back at [was], read in [before]; false if that place is gone. */
    fun putBack(notebook: NotebookDoc, node: String, was: OutlinePlace, before: List<OutlineEntry>): Boolean = when (was) {
        is OutlinePlace.Before -> before.getOrNull(was.next)?.let { notebook.moveNextTo(node, it.node, false) } ?: false
        is OutlinePlace.After -> before.getOrNull(was.previous)?.let { notebook.moveNextTo(node, it.node, true) } ?: false
        is OutlinePlace.FirstIn -> notebook.moveNode(node, before.getOrNull(was.section)?.node, 0u)
    }
}
