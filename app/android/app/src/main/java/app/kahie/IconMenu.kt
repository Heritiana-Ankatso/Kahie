package app.kahie

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * One entry of a list dialog: an icon beside its name, like the rows of *More*. [danger] draws it
 * red (the entry that deletes). A label with a line break shows its second line smaller and muted
 * (a date, a count).
 */
class MenuEntry(val icon: Int, val label: String, val danger: Boolean = false, val action: () -> Unit = {})

/**
 * List dialogs with an icon on every entry (2026-12-16: "the menus should have more icons"), in
 * the look of the *More* menu: the icon in the accent colour, 24 dp, then the name; at least
 * 48 dp per row. Both follow light and dark through the colour tokens.
 */
object IconMenu {
    /**
     * The entries as the dialog's list; a tap closes the dialog and runs the entry's action.
     * [checked] marks the entry now in use with a tick at the row's end (a single choice).
     */
    fun AlertDialog.Builder.setIconItems(entries: List<MenuEntry>, checked: Int = -1): AlertDialog.Builder =
        setAdapter(adapter(context, entries, checked)) { _, which -> entries[which].action() }

    fun adapter(ctx: Context, entries: List<MenuEntry>, checked: Int = -1): BaseAdapter = object : BaseAdapter() {
        override fun getCount() = entries.size
        override fun getItem(position: Int) = entries[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View =
            row(ctx, entries[position], position == checked)
    }

    private fun row(ctx: Context, e: MenuEntry, isChecked: Boolean): View = LinearLayout(ctx).apply {
        val dp = ctx.resources.displayMetrics.density
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = ctx.resources.getDimensionPixelSize(R.dimen.kahie_touch)
        val side = ctx.resources.getDimensionPixelSize(R.dimen.kahie_space_xl)
        setPadding(side, (6 * dp).toInt(), side, (6 * dp).toInt())
        val ink = ctx.getColor(if (e.danger) R.color.kahie_error else R.color.kahie_on_surface)
        addView(ImageView(ctx).apply {
            setImageResource(e.icon)
            imageTintList = ColorStateList.valueOf(if (e.danger) ink else ctx.getColor(R.color.kahie_accent))
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams((24 * dp).toInt(), (24 * dp).toInt()).apply { marginEnd = (16 * dp).toInt() })
        val lines = e.label.split('\n', limit = 2)
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(ctx).apply {
            text = lines[0]
            setTextSize(TypedValue.COMPLEX_UNIT_PX, ctx.resources.getDimension(R.dimen.kahie_text_body))
            setTextColor(ink)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        if (lines.size > 1) texts.addView(TextView(ctx).apply {
            text = lines[1]
            setTextSize(TypedValue.COMPLEX_UNIT_PX, ctx.resources.getDimension(R.dimen.kahie_text_small))
            setTextColor(ctx.getColor(R.color.kahie_on_surface_muted))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (isChecked) {
            addView(ImageView(ctx).apply {
                setImageResource(R.drawable.ic_m_check) // decorative: the row's stateDescription says it is selected
                imageTintList = ColorStateList.valueOf(ctx.getColor(R.color.kahie_accent))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams((20 * dp).toInt(), (20 * dp).toInt()).apply { marginStart = (12 * dp).toInt() })
            stateDescription = ctx.getString(R.string.selected)
        }
        contentDescription = e.label.replace('\n', ' ')
    }
}
