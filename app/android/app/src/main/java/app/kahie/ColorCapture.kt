package app.kahie

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Take a colour from what is on the screen (the page, an image, a plot, a button): a hint shows,
 * the next tap anywhere gives the colour under the finger. Tapping the hint cancels.
 */
object ColorCapture {

    fun start(a: Activity, onPicked: (Int) -> Unit) {
        val content = a.findViewById<ViewGroup>(android.R.id.content) ?: return
        val dp = a.resources.displayMetrics.density
        val overlay = FrameLayout(a)
        fun close() { content.removeView(overlay) }

        val hint = TextView(a).apply {
            text = a.getString(R.string.color_capture_hint)
            setTextColor(a.getColor(R.color.kahie_on_surface))
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (10 * dp).toInt())
            background = GradientDrawable().apply { cornerRadius = 20 * dp; setColor(a.getColor(R.color.kahie_surface_raised)) }
            elevation = 12 * dp
            contentDescription = a.getString(R.string.color_capture_hint) + ". " + a.getString(android.R.string.cancel)
            setOnClickListener { close() }
        }
        overlay.addView(hint, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = (24 * dp).toInt()
        })
        overlay.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                val c = pixelAt(content, overlay, e.x.toInt(), e.y.toInt())
                close()
                onPicked(c)
            } else if (e.actionMasked == MotionEvent.ACTION_CANCEL) close()
            true
        }
        content.addView(overlay, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** The colour of the screen at ([x], [y]) in [content], drawn without the [overlay]. */
    private fun pixelAt(content: View, overlay: View, x: Int, y: Int): Int {
        val bmp = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        canvas.translate(-x.toFloat(), -y.toFloat())
        overlay.visibility = View.INVISIBLE
        content.draw(canvas)
        val c = bmp.getPixel(0, 0) or QuickColors.OPAQUE
        bmp.recycle()
        return c
    }
}
