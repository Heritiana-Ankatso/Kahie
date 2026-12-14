package app.kahie

import android.app.Activity
import android.app.Dialog
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.kahie.Ui.medium

/**
 * A full-screen panel over the notebook (library, page list, search): a header with a back button,
 * a large title and actions (tonal pills, icon buttons, one filled primary action), an optional
 * row under it, and a scrolling body. Built from plain framework views like the rest of the app,
 * on the Kahie screen theme, so it follows light and dark and slides in softly.
 */
open class Screen(protected val activity: Activity) {
    protected val dp = activity.resources.displayMetrics.density
    protected fun px(v: Int) = (v * dp).toInt()

    // Colours from the design tokens (light or dark).
    protected val BG = activity.getColor(R.color.kahie_surface)
    protected val INK = activity.getColor(R.color.kahie_on_surface)
    protected val MUTED = activity.getColor(R.color.kahie_on_surface_muted)
    protected val ACCENT = activity.getColor(R.color.kahie_accent)
    protected val RAISED = activity.getColor(R.color.kahie_surface_raised)
    protected val DIVIDER = activity.getColor(R.color.kahie_divider)
    protected val ACCENT_SOFT = activity.getColor(R.color.kahie_accent_soft)

    protected val dialog = Dialog(activity, R.style.Theme_Kahie_Screen)
    protected val root = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(BG)
    }
    private val bar = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(px(8), px(10), px(12), px(6))
    }
    private val backButton: ImageButton = Ui.iconButton(activity, R.drawable.ic_back, activity.getString(R.string.lib_back)) { onBack() }
    protected val titleView = TextView(activity).apply {
        medium(24f)
        setTextColor(INK)
        setPadding(px(8), 0, px(8), 0)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        isAccessibilityHeading = true
    }
    private val actions = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    /** Optional row under the top bar (search field, breadcrumb…). */
    protected val header = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(20), 0, px(20), px(4))
    }
    protected val scroll = ScrollView(activity).apply { isVerticalScrollBarEnabled = false; clipToPadding = false }
    protected val body = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(16), px(8), px(16), px(32))
    }

    init {
        bar.addView(backButton, LinearLayout.LayoutParams(px(48), px(48)))
        bar.addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val actionScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; addView(actions) }
        bar.addView(actionScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(bar)
        root.addView(header)
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.setOnApplyWindowInsetsListener { v, insets ->
            val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        dialog.setContentView(root)
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    /** The header's back button: closes the screen unless a subclass steps back inside it first. */
    protected open fun onBack() = dismiss()

    /** A secondary action in the header: a tonal pill with its label. */
    protected fun action(label: String, onClick: () -> Unit): TextView =
        Ui.pill(activity, label) { onClick() }.also { addAction(it) }

    /** The screen's main action: a filled pill, with an optional leading icon. */
    protected fun primaryAction(label: String, icon: Int = 0, onClick: () -> Unit): TextView =
        Ui.pill(activity, label, primary = true, icon = icon) { onClick() }.also { addAction(it) }

    /** An action shown as an icon (its label is spoken and shown as a tooltip). */
    protected fun iconAction(icon: Int, label: String, onClick: () -> Unit): ImageButton =
        Ui.iconButton(activity, icon, label) { onClick() }.also { addAction(it, px(48)) }

    private fun addAction(v: View, w: Int = ViewGroup.LayoutParams.WRAP_CONTENT) {
        actions.addView(v, LinearLayout.LayoutParams(w, px(48)).apply { marginStart = px(6) })
    }

    protected fun clearActions() = actions.removeAllViews()

    protected fun label(text: CharSequence, size: Float = 15f, color: Int = INK, bold: Boolean = false) = TextView(activity).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) typeface = Ui.MEDIUM
    }

    /** A section heading inside the body (small, muted, medium weight). */
    protected fun sectionLabel(text: CharSequence) = label(text, 13f, MUTED).apply {
        typeface = Ui.MEDIUM
        isAccessibilityHeading = true
        setPadding(px(4), px(16), 0, px(6))
    }

    protected fun divider() = View(activity).apply {
        setBackgroundColor(DIVIDER)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(1, px(1) / 2))
    }

    /** A friendly empty state: an icon in a soft circle, a line of text, centred. */
    protected fun emptyState(icon: Int, text: CharSequence): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(px(24), px(56), px(24), px(24))
        addView(android.widget.ImageView(activity).apply {
            setImageResource(icon)
            imageTintList = android.content.res.ColorStateList.valueOf(ACCENT)
            background = Ui.rounded(activity, 36f, ACCENT_SOFT)
            scaleType = android.widget.ImageView.ScaleType.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(px(72), px(72)))
        addView(label(text, 15f, MUTED).apply { gravity = Gravity.CENTER; setPadding(0, px(16), 0, 0) })
    }

    open fun show() = dialog.show()

    fun dismiss() = dialog.dismiss()

    companion object {
        /** Search hits: a highlighter yellow, the same in both themes. */
        const val HIGHLIGHT = 0x66FFE066
    }
}
