package app.kahie

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Choose an icon from the icon library ([IconLibrary]): a search field (English names, plus
 * French and Malagasy words), category chips, and a grid of every icon that matches. The grid
 * recycles its cells, so all ~3 600 icons scroll smoothly. [onPick] gets the icon's name.
 */
object IconPicker {

    fun show(a: Activity, current: String?, onPick: (String) -> Unit) {
        val lib = IconLibrary.load(a) ?: return
        val font = IconLibrary.typeface(a) ?: return
        val dp = a.resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val ink = a.getColor(R.color.kahie_on_surface)
        val muted = a.getColor(R.color.kahie_on_surface_muted)
        val accent = a.getColor(R.color.kahie_accent)
        val soft = a.getColor(R.color.kahie_accent_soft)

        var category: String? = null
        var shown: List<IconSearch.Icon> = lib.icons
        lateinit var dialog: AlertDialog

        val count = TextView(a).apply { textSize = 12f; setTextColor(muted); setPadding(px(4), px(6), 0, px(2)) }
        val adapter = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(position: Int) = shown[position]
            override fun getItemId(position: Int) = shown[position].codepoint.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val icon = shown[position]
                val v = (convertView as? TextView) ?: TextView(a).apply {
                    typeface = font
                    textSize = 28f
                    gravity = Gravity.CENTER
                    layoutParams = AbsListView.LayoutParams(px(56), px(56))
                    isClickable = false
                }
                v.text = String(Character.toChars(icon.codepoint))
                val picked = icon.name == current || current in icon.aliases
                v.setTextColor(if (picked) accent else ink)
                v.fontVariationSettings = if (picked) "'FILL' 1" else "'FILL' 0"
                v.background = if (picked) Ui.rounded(a, 12f, soft) else Ui.ripple(a, 12f)
                v.contentDescription = IconLibrary.spoken(icon.name)
                v.tooltipText = IconLibrary.spoken(icon.name)
                return v
            }
        }
        val grid = GridView(a).apply {
            columnWidth = px(56)
            numColumns = GridView.AUTO_FIT
            stretchMode = GridView.STRETCH_SPACING_UNIFORM
            verticalSpacing = px(4)
            isFastScrollEnabled = true
            this.adapter = adapter
            setOnItemClickListener { _, _, pos, _ ->
                onPick(shown[pos].name)
                dialog.dismiss()
            }
        }
        val search = EditText(a).apply {
            hint = a.getString(R.string.icons_search_hint)
            setSingleLine()
            textSize = 16f
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0) // decorative: the field's hint says it searches
            compoundDrawablePadding = px(8)
            compoundDrawableTintList = ColorStateList.valueOf(muted)
        }
        val chips = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, px(6), 0, px(2)) }
        fun refresh() {
            shown = lib.search(search.text.toString(), category)
            count.text = if (shown.isEmpty()) a.getString(R.string.icons_none_found)
                else a.resources.getQuantityString(R.plurals.icons_count, shown.size, shown.size)
            adapter.notifyDataSetChanged()
            grid.setSelection(0)
        }
        fun chip(label: String, cat: String?): TextView = TextView(a).apply {
            text = label
            textSize = 13f
            typeface = Ui.MEDIUM
            gravity = Gravity.CENTER
            minHeight = px(40)
            setPadding(px(14), 0, px(14), 0)
            isClickable = true
            isFocusable = true
            tag = cat
            setOnClickListener {
                category = cat
                for (i in 0 until chips.childCount) {
                    val c = chips.getChildAt(i) as TextView
                    val on = c.tag == category
                    c.setTextColor(if (on) a.getColor(R.color.kahie_on_accent) else ink)
                    c.background = Ui.ripple(a, 20f, Ui.rounded(a, 20f, if (on) accent else soft))
                    c.isSelected = on
                }
                refresh()
            }
        }
        chips.addView(chip(a.getString(R.string.icons_all), null))
        for (cat in lib.categories) chips.addView(chip(IconLibrary.categoryLabel(a, cat), cat),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = px(6) })
        chips.getChildAt(0).performClick()
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = refresh()
        })

        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(8), px(20), 0)
            addView(search)
            addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(chips) })
            addView(count)
            addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, minOf(px(420), (a.resources.displayMetrics.heightPixels * 0.5f).toInt())))
        }
        dialog = AlertDialog.Builder(a)
            .setTitle(R.string.icons_choose)
            .setView(box)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.show()
    }
}
