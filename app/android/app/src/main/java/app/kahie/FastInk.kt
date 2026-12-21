package app.kahie

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.view.View
import androidx.graphics.lowlatency.LowLatencyCanvasView
import java.util.concurrent.atomic.AtomicReference

/**
 * The stroke in progress on Android's low-latency (front-buffered) layer, so the ink reaches
 * the screen within about a frame of the pen instead of going through the normal two to three
 * frame drawing queue.
 *
 * It draws exactly what [InkView] draws (the core's geometry for the stroke so far, see
 * [InkView.FrontInk]), so nothing changes when the overlay is hidden. [InkView] keeps drawing
 * the stroke underneath as well, so the ink still shows if this layer cannot be used.
 *
 * Each update clears the buffer and draws the whole list again: the tip of a stroke moves as
 * the smoothing settles, and some devices do not keep the buffer's contents between draws.
 */
class FastInk(context: Context) : InkView.FrontInk {
    private val strokes = AtomicReference<List<InkView.FrontStroke>>(emptyList())
    @Volatile private var drawn = false
    override val working: Boolean get() = drawn
    private val canvasView = LowLatencyCanvasView(context).apply {
        // Overlay only: touches fall through to the InkView underneath.
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** The view to stack exactly on top of the InkView (same size and position). */
    val view: View get() = canvasView

    init {
        canvasView.setRenderCallback(object : LowLatencyCanvasView.Callback {
            override fun onRedrawRequested(canvas: Canvas, width: Int, height: Int) = paint(canvas)
            override fun onDrawFrontBufferedLayer(canvas: Canvas, width: Int, height: Int) = paint(canvas)
        })
    }

    // On the layer's render thread: draws the latest list handed over by the UI thread.
    private fun paint(canvas: Canvas) {
        drawn = true
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        for (s in strokes.get()) {
            canvas.save()
            canvas.concat(s.matrix)
            canvas.drawPath(s.path, s.paint)
            canvas.restore()
        }
    }

    override fun show(strokes: List<InkView.FrontStroke>) {
        this.strokes.set(strokes)
        canvasView.renderFrontBufferedLayer()
    }

    override fun hide() {
        strokes.set(emptyList())
        canvasView.clear()
    }
}
