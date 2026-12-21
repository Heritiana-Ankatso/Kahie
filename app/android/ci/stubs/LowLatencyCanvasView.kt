// Compile-check stub only (app/android/ci/kt-check.sh): androidx.graphics is not on Maven Central.
package androidx.graphics.lowlatency
import android.content.Context
import android.graphics.Canvas
import android.view.ViewGroup
class LowLatencyCanvasView(context: Context) : ViewGroup(context) {
    interface Callback {
        fun onRedrawRequested(canvas: Canvas, width: Int, height: Int)
        fun onDrawFrontBufferedLayer(canvas: Canvas, width: Int, height: Int)
    }
    fun setRenderCallback(callback: Callback?) {}
    fun renderFrontBufferedLayer() {}
    fun commit() {}
    fun cancel() {}
    fun clear() {}
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {}
}
