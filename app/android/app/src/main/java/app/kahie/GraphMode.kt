package app.kahie

import android.app.Activity
import android.content.SharedPreferences
import android.graphics.Canvas
import uniffi.nb_ffi.InkTool
import uniffi.nb_ffi.PageDoc

/**
 * Graph mode (graph theory: vertices and edges), the optional module "Graphs"
 * (docs/adr/0008-optional-modules.md). The module's class `app.kahie.graphs.GraphTool` is made
 * by name ([Modules.create]) when the module is installed; the basic app only knows this
 * interface. Graphs already on a page need no module: the core draws, moves and exports them
 * like any figure.
 */
interface GraphMode {
    /** Called once, before anything else. */
    fun attach(host: Host)

    /**
     * One pointer event at page point (x, y), zoom [s] (screen px per page unit). [snap]: snap
     * vertices to the grid and other shapes. The pen's [tool], [color] and [width] draw new
     * graphs. Returns true when the overlay changed.
     */
    fun touch(d: PageDoc, action: Int, x: Float, y: Float, s: Float, snap: Boolean, tool: InkTool, color: Int, width: Double): Boolean

    /** The overlay (handles, the edge being drawn, a graph being dragged), in page units. */
    fun draw(canvas: Canvas, s: Float)

    /** Key of the stored graph to leave out while its preview stands in for it. */
    val hiddenKey: String?

    /** Forget the gesture and the active graph (another page, another tool). */
    fun reset()

    /** The page changed (undo, sync): read the active graph again. */
    fun sync(d: PageDoc?)

    /** The graph mode's menu (vertices, edges, ready graphs, layouts, TikZ); [done] after a choice. */
    fun options(done: () -> Unit)

    /** A short hint for the first use. */
    fun hint(): String

    /** What graph mode needs from the app. */
    interface Host {
        val activity: Activity
        val prefs: SharedPreferences
        val density: Float
        fun doc(): PageDoc?
        /** The page changed (one undo step): redraw and save. */
        fun changed()
        fun invalidate()
        /** The pen in use: tool, colour and width, for graphs inserted from the menu. */
        fun pen(): Triple<InkTool, Int, Double>
        /** The middle of what the screen shows, in page units, and the zoom. */
        fun viewCentre(): FloatArray
        fun postDelayed(r: Runnable, ms: Long)
        fun removeCallbacks(r: Runnable)
        fun haptic()
    }
}
