package app.kahie

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A short note at the bottom of the screen after a drag moved something ("Moved to Maths"),
 * with an *Undo* button, gone after a few seconds or at the next move. TalkBack reads the note.
 * Lives in [container], a FrameLayout over everything (a window's `android.R.id.content`).
 */
class UndoBar(private val container: FrameLayout) {
    private val ctx = container.context
    private val dp = ctx.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()
    private val message = TextView(ctx).apply {
        setTextColor(ctx.getColor(R.color.kahie_on_surface))
        textSize = 14f
        maxLines = 2
        setPadding(px(18), px(12), px(8), px(12))
    }
    private var onUndo: (() -> Unit)? = null
    private val undo = TextView(ctx).apply {
        text = ctx.getString(R.string.undo)
        setTextColor(ctx.getColor(R.color.kahie_accent))
        textSize = 14f
        typeface = Ui.MEDIUM
        gravity = Gravity.CENTER
        minWidth = px(64)
        minHeight = px(48)
        setPadding(px(14), 0, px(14), 0)
        background = Ui.ripple(ctx, 20f)
        isClickable = true
        isFocusable = true
        setOnClickListener {
            val run = onUndo
            hide()
            run?.invoke()
        }
    }
    private val bar = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = Ui.floating(ctx, 24f)
        elevation = 8 * dp
        setPadding(0, 0, px(6), 0)
        addView(message, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(undo)
        visibility = View.GONE
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val hideLater = Runnable { hide() }

    init {
        container.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
    }

    /** Show [text] with *Undo* running [undoIt]; replaces a note still showing. */
    fun show(text: String, undoIt: () -> Unit) {
        onUndo = undoIt
        message.text = text
        val inset = container.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())?.bottom ?: 0
        (bar.layoutParams as FrameLayout.LayoutParams).apply {
            bottomMargin = inset + px(24)
            width = minOf(px(560), container.width - px(32)).takeIf { it > 0 } ?: ViewGroup.LayoutParams.WRAP_CONTENT
        }
        bar.requestLayout()
        bar.removeCallbacks(hideLater)
        if (bar.visibility != View.VISIBLE) {
            bar.alpha = 0f
            bar.translationY = px(16).toFloat()
            bar.visibility = View.VISIBLE
            bar.animate().alpha(1f).translationY(0f).setDuration(180L).start()
        }
        bar.bringToFront()
        bar.postDelayed(hideLater, 6_000)
    }

    fun hide() {
        bar.removeCallbacks(hideLater)
        onUndo = null
        if (bar.visibility == View.VISIBLE) {
            bar.animate().alpha(0f).setDuration(150L).withEndAction { bar.visibility = View.GONE }.start()
        }
    }
}
