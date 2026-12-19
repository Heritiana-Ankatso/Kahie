package app.kahie

import android.app.Activity
import android.app.Dialog
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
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
 *
 * A screen may also put a panel at its side ([side], the home screen's sidebar on a wide screen)
 * and one floating action at the bottom end of its body ([floatingAction]). The title always
 * keeps at least [MIN_TITLE_DP] of the header: when the actions are wider, they scroll.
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
    /** The whole screen: the [side] panel and the main column, with overlays (a drawer) on top. */
    protected val root: FrameLayout = object : FrameLayout(activity) {
        private var lastW = 0
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w != lastW && oldw != 0) post { onWidthChanged() }
            lastW = w
        }
    }.apply { setBackgroundColor(BG) }
    /** The side panel (hidden unless a screen fills it and shows it). */
    protected val side = FrameLayout(activity).apply { visibility = View.GONE }
    /** The main column: top bar, optional row, body. */
    protected val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val titleKeep = (MIN_TITLE_DP * dp).toInt()
    private val bar = object : LinearLayout(activity) {
        // The title keeps its room: actions wider than what is left scroll instead of pushing it out.
        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            super.onMeasure(widthSpec, heightSpec)
            val lp = actionScroll.layoutParams ?: return
            if (titleView.measuredWidth >= titleKeep || actionScroll.measuredWidth == 0) return
            lp.width = maxOf(0, actionScroll.measuredWidth - (titleKeep - titleView.measuredWidth))
            super.onMeasure(widthSpec, heightSpec)
            lp.width = ViewGroup.LayoutParams.WRAP_CONTENT
        }
    }.apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(px(8), px(10), px(12), px(6))
    }
    private var navAction: () -> Unit = { onBack() }
    private val backButton: ImageButton = Ui.iconButton(activity, R.drawable.ic_back, activity.getString(R.string.lib_back)) { navAction() }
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
    private val actionScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; addView(actions) }
    protected val scroll = ScrollView(activity).apply { isVerticalScrollBarEnabled = false; clipToPadding = false }
    protected val body = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(16), px(8), px(16), px(32))
    }
    /** The body and, over its bottom end, the floating action. */
    private val content = FrameLayout(activity)
    private var fab: View? = null

    init {
        bar.addView(backButton, LinearLayout.LayoutParams(px(48), px(48)))
        bar.addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(actionScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        column.addView(bar)
        column.addView(header)
        scroll.addView(body)
        content.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        column.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val split = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        split.addView(side, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
        split.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        root.addView(split, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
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

    /** The screen's width changed (turned, split screen): subclasses may lay out again. */
    protected open fun onWidthChanged() {}

    /** The screen's width in dp (the display's until the screen is laid out). */
    protected fun widthDp(): Int {
        val w = root.width.takeIf { it > 0 }?.let { it - root.paddingLeft - root.paddingRight }
            ?: activity.resources.displayMetrics.widthPixels
        return (w / dp).toInt()
    }

    /** Show [w] dp of [side] at the start of the screen, or hide it (0). */
    protected fun setSideWidth(w: Int) {
        side.visibility = if (w > 0) View.VISIBLE else View.GONE
        side.layoutParams = (side.layoutParams as LinearLayout.LayoutParams).apply { width = px(w) }
    }

    /** The leading button of the header: [icon] with its spoken [label], doing [onClick]. */
    protected fun setNav(icon: Int, label: String, onClick: () -> Unit) {
        backButton.setImageResource(icon)
        backButton.contentDescription = label
        backButton.tooltipText = label
        navAction = onClick
    }

    /** The leading button back to a back arrow that calls [onBack]. */
    protected fun resetNav() = setNav(R.drawable.ic_back, activity.getString(R.string.lib_back)) { onBack() }

    /**
     * The screen's main action as a floating button at the bottom end of the body (Material's
     * extended floating action button: icon and label, 56 dp high), or none ([label] null).
     */
    protected fun floatingAction(label: String?, icon: Int = 0, onClick: () -> Unit = {}) {
        fab?.let { content.removeView(it) }
        fab = null
        if (label == null) return
        val b = Ui.fab(activity, label, icon) { onClick() }
        content.addView(b, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END).apply { setMargins(px(16), px(16), px(16), px(16)) })
        fab = b
    }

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
        /** The least width the header's title keeps, in dp. */
        const val MIN_TITLE_DP = 112
    }
}
