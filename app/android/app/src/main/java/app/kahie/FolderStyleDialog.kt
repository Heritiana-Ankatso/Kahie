package app.kahie

import android.app.Activity
import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A folder's colour and icon: a live preview, the ready-made colours, the theme's own colour,
 * any other colour (the visual picker), and an optional icon from the icon library.
 * [onSave] gets the colour (null = the theme's folder colour) and the icon (null = none).
 */
object FolderStyleDialog {
    /** Icons for study folders, shown in the dialog itself; the full library is one tap further. */
    private val QUICK_ICONS = listOf(
        "folder", "menu_book", "calculate", "function", "science", "biotech", "public",
        "translate", "history_edu", "school", "architecture", "psychology", "code", "language",
        "palette", "music_note", "draw", "edit_note", "lightbulb", "bookmark", "star",
        "favorite", "home", "work", "fitness_center", "flight", "rocket_launch",
    )

    fun show(a: Activity, name: String, color: Int?, icon: String?, onSave: (Int?, String?) -> Unit) {
        val dp = a.resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val ink = a.getColor(R.color.kahie_on_surface)
        val muted = a.getColor(R.color.kahie_on_surface_muted)
        val accent = a.getColor(R.color.kahie_accent)
        val divider = a.getColor(R.color.kahie_divider)

        var chosenColor = color
        var chosenIcon = icon

        val preview = View(a).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        val previewLabel = TextView(a).apply {
            text = name
            textSize = 15f
            typeface = Ui.MEDIUM
            setTextColor(ink)
            gravity = Gravity.CENTER
            setPadding(0, px(6), 0, 0)
        }
        val swatches = mutableListOf<Pair<View, Int?>>()
        val quickViews = mutableListOf<Pair<TextView, String>>()
        val iconLabel = TextView(a).apply { textSize = 14f; setTextColor(muted) }
        lateinit var removeIcon: TextView

        fun refresh() {
            preview.background = FolderDrawable(a, chosenColor, chosenIcon)
            for ((v, c) in swatches) {
                val on = c == chosenColor
                v.isSelected = on
                v.foreground = if (on) Ui.rounded(a, 20f, 0, accent).apply { setStroke(px(3), accent) } else null
            }
            for ((v, _) in quickViews) {
                val on = IconLibrary.glyph(a, chosenIcon) == v.text.toString()
                v.setTextColor(if (on) a.getColor(R.color.kahie_on_accent) else ink)
                v.fontVariationSettings = if (on) "'FILL' 1" else "'FILL' 0"
                v.background = Ui.ripple(a, 20f, Ui.rounded(a, 20f, if (on) accent else a.getColor(R.color.kahie_accent_soft)))
            }
            iconLabel.text = chosenIcon?.let { IconLibrary.spoken(it) } ?: a.getString(R.string.folder_no_icon)
            removeIcon.visibility = if (chosenIcon == null) View.GONE else View.VISIBLE
        }

        fun swatch(c: Int?, label: String): View = View(a).apply {
            background = if (c == null) FolderDrawable(a, null, null) else Ui.rounded(a, 20f, c, divider)
            contentDescription = label
            tooltipText = label
            isClickable = true
            isFocusable = true
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.isCheckable = true
                    info.isChecked = host.isSelected
                }
            }
            setOnClickListener { chosenColor = c; refresh() }
            swatches += this to c
        }

        val grid = GridLayout(a).apply {
            columnCount = 7
            useDefaultMargins = false
        }
        fun addCell(v: View) {
            grid.addView(v, GridLayout.LayoutParams().apply {
                width = px(40); height = px(40)
                setMargins(px(4), px(4), px(4), px(4))
            })
        }
        addCell(swatch(null, a.getString(R.string.folder_color_default)))
        FolderColors.PALETTE.forEachIndexed { i, c ->
            addCell(swatch(c, a.getString(R.string.folder_color_n, i + 1)))
        }

        val custom = Ui.pill(a, a.getString(R.string.folder_color_custom), icon = R.drawable.ic_m_palette) { v -> // decorative: the pill's own text labels it
            ColorPicker.show(
                a, v, chosenColor ?: FolderColors.PALETTE[0], FolderColors.PALETTE,
                a.getString(R.string.folder_color),
                onChange = { c -> chosenColor = c or 0xFF000000.toInt(); refresh() },
                onDone = { c -> chosenColor = c or 0xFF000000.toInt(); refresh() },
            )
        }
        val chooseIcon = Ui.pill(a, a.getString(R.string.folder_more_icons), icon = R.drawable.ic_m_icons) { // decorative: the pill's own text labels it
            if (IconLibrary.typeface(a) == null) {
                android.widget.Toast.makeText(a, R.string.folder_icons_unavailable, android.widget.Toast.LENGTH_LONG).show()
            } else {
                IconPicker.show(a, chosenIcon) { picked -> chosenIcon = picked; refresh() }
            }
        }
        // The common icons are right in the dialog: one tap, no second window.
        val quick = GridLayout(a).apply { columnCount = 7; useDefaultMargins = false }
        val iconFont = IconLibrary.typeface(a)
        if (iconFont != null) for (name in QUICK_ICONS) {
            val glyph = IconLibrary.glyph(a, name) ?: continue
            val v = TextView(a).apply {
                text = glyph
                typeface = iconFont
                textSize = 24f
                gravity = Gravity.CENTER
                contentDescription = IconLibrary.spoken(name)
                tooltipText = IconLibrary.spoken(name)
                isClickable = true
                isFocusable = true
                setOnClickListener { chosenIcon = name; refresh() }
            }
            quickViews += v to name
            quick.addView(v, GridLayout.LayoutParams().apply {
                width = px(40); height = px(40)
                setMargins(px(4), px(4), px(4), px(4))
            })
        }
        removeIcon = Ui.pill(a, a.getString(R.string.folder_remove_icon)) { chosenIcon = null; refresh() }
        if (!IconLibrary.available(a)) chooseIcon.visibility = View.GONE

        fun heading(text: Int) = TextView(a).apply {
            setText(text)
            textSize = 13f
            typeface = Ui.MEDIUM
            setTextColor(muted)
            setPadding(0, px(14), 0, px(4))
            isAccessibilityHeading = true
        }
        fun row(vararg views: View) =
            LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                views.forEachIndexed { i, v ->
                    addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        if (i > 0) marginStart = px(8)
                    })
                }
            }
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(24), px(8), px(24), 0)
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                addView(preview, LinearLayout.LayoutParams(px(120), px(96)))
                addView(previewLabel)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(heading(R.string.folder_color))
            addView(grid)
            addView(row(custom), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(6) })
            addView(heading(R.string.folder_icon))
            addView(iconLabel)
            if (quickViews.isNotEmpty()) addView(quick)
            addView(row(chooseIcon, removeIcon), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(6) })
        }
        refresh()
        AlertDialog.Builder(a)
            .setTitle(R.string.folder_style)
            .setView(android.widget.ScrollView(a).apply { addView(box) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.folder_style_save) { _, _ -> onSave(chosenColor, chosenIcon) }
            .show()
    }
}
