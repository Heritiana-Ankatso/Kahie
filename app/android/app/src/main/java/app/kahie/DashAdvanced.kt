package app.kahie

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/**
 * The advanced settings of dashed and dotted lines, shown closed until the header is tapped:
 * how long the dashes are (dashes only) and how far apart they or the dots are, as factors of
 * the usual pattern (0.25 to 4, see [ToolSettings.clampScale]). Hidden for solid lines. The
 * web app's Extras show the same two settings.
 */
object DashAdvanced {
    private const val STEPS = 75 // 0.25 + 75 × 0.05 = 4
    private fun factor(progress: Int) = ToolSettings.DASH_SCALE_MIN + progress * 0.05f
    private fun progress(v: Float) = Math.round((ToolSettings.clampScale(v) - ToolSettings.DASH_SCALE_MIN) / 0.05f).coerceIn(0, STEPS)
    private fun text(v: Float) = "×" + "%.2f".format(v).trimEnd('0').trimEnd('.', ',')

    /**
     * The section, and a function that brings it up to date (call it when the line style or the
     * values changed elsewhere). [style] is the saved style name now chosen, [length] and [gap]
     * the factors now set; [set] gets both when one is moved, [changed] after it (to redraw a preview).
     */
    fun build(
        ctx: Context,
        style: () -> String,
        length: () -> Float,
        gap: () -> Float,
        set: (Float, Float) -> Unit,
        changed: () -> Unit,
    ): Pair<View, () -> Unit> {
        val dp = ctx.resources.displayMetrics.density
        val accent = ctx.getColor(R.color.kahie_accent)
        val onSurface = ctx.getColor(R.color.kahie_on_surface)
        val muted = ctx.getColor(R.color.kahie_on_surface_muted)
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val title = ctx.getString(R.string.dash_advanced)
        val header = TextView(ctx).apply {
            textSize = 14f
            setTextColor(muted)
            gravity = Gravity.CENTER_VERTICAL
            minHeight = (ctx.resources.getDimension(R.dimen.kahie_touch)).toInt()
            isClickable = true
            isFocusable = true
        }
        fun paintHeader() {
            val open = body.visibility == View.VISIBLE
            header.text = (if (open) "▾ " else "▸ ") + title
            header.contentDescription = title
            header.stateDescription = ctx.getString(if (open) R.string.dash_advanced_open else R.string.dash_advanced_closed)
        }
        header.setOnClickListener {
            body.visibility = if (body.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            paintHeader()
        }
        root.addView(header, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(body, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

        class Row(val label: TextView, val bar: SeekBar, val value: TextView, val view: View)
        fun row(onMoved: (Float) -> Unit): Row {
            val label = TextView(ctx).apply { textSize = 13f; setTextColor(onSurface) }
            val value = TextView(ctx).apply {
                textSize = 13f; setTextColor(muted); gravity = Gravity.END or Gravity.CENTER_VERTICAL
                minWidth = (48 * dp).toInt()
            }
            val bar = SeekBar(ctx).apply {
                max = STEPS
                progressTintList = ColorStateList.valueOf(accent)
                thumbTintList = ColorStateList.valueOf(accent)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                        value.text = text(factor(p))
                        sb.stateDescription = value.text
                        if (fromUser) onMoved(factor(p))
                    }
                    override fun onStartTrackingTouch(sb: SeekBar) {}
                    override fun onStopTrackingTouch(sb: SeekBar) {}
                })
            }
            val line = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(bar, LinearLayout.LayoutParams(0, ctx.resources.getDimension(R.dimen.kahie_touch).toInt(), 1f))
                addView(value)
            }
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(label)
                addView(line)
            }
            return Row(label, bar, value, box)
        }
        val lengthRow = row { v -> set(v, gap()); changed() }
        val gapRow = row { v -> set(length(), v); changed() }
        val reset = TextView(ctx).apply {
            text = ctx.getString(R.string.dash_reset)
            textSize = 14f
            setTextColor(accent)
            gravity = Gravity.CENTER_VERTICAL
            minHeight = (ctx.resources.getDimension(R.dimen.kahie_touch)).toInt()
            isClickable = true
            isFocusable = true
        }
        body.addView(lengthRow.view)
        body.addView(gapRow.view)
        body.addView(reset)

        fun refresh() {
            val s = style()
            root.visibility = if (s == ToolSettings.SOLID) View.GONE else View.VISIBLE
            lengthRow.view.visibility = if (s == "dashed") View.VISIBLE else View.GONE
            lengthRow.label.text = ctx.getString(R.string.dash_length)
            gapRow.label.text = ctx.getString(if (s == "dotted") R.string.dot_gap else R.string.dash_gap)
            lengthRow.bar.progress = progress(length())
            gapRow.bar.progress = progress(gap())
            lengthRow.value.text = text(ToolSettings.clampScale(length()))
            gapRow.value.text = text(ToolSettings.clampScale(gap()))
            paintHeader()
        }
        reset.setOnClickListener { set(1f, 1f); changed(); refresh() }
        refresh()
        return root to ::refresh
    }
}
