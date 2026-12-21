package app.kahie

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import uniffi.nb_ffi.InstrumentKind
import uniffi.nb_ffi.PageDoc
import uniffi.nb_ffi.TidyMode

/**
 * Menus for the drawing aids: shape tidying modes (E2.8), snapping (E2.9) and instruments
 * (E2.10); the "Tidy" chip shown after a stroke with a suggested shape; selection entries to
 * switch between a tidied shape and the original ink.
 */
class DrawingAidsUi(
    private val activity: Activity,
    private val ink: InkView,
    private val prefs: SharedPreferences,
    private val doc: () -> PageDoc?,
    private val changed: () -> Unit,
) {
    private val dp = activity.resources.displayMetrics.density
    private var chip: TextView? = null
    private val hideChip = Runnable { chip?.visibility = View.GONE }

    /** Restore the saved settings (older versions only had "automatic shapes"). */
    fun load() {
        val legacy = if (prefs.getBoolean("autoShapes", false)) "auto" else "free"
        ink.tidyMode = when (prefs.getString(PREF_TIDY, legacy)) {
            "suggest" -> TidyMode.SUGGEST
            "auto" -> TidyMode.AUTO
            // Tidy maths is an optional part of the core: a build without it tidies as Auto.
            "maths" -> if (uniffi.nb_ffi.tidyMathsAvailable()) TidyMode.MATHS else TidyMode.AUTO
            else -> TidyMode.FREE
        }
        ink.snapping = prefs.getBoolean(PREF_SNAP, true)
        ink.smartGuides = prefs.getBoolean(PREF_GUIDES, true)
        ink.onShapeSuggested = { showChip(it) }
        // The instrument stays where it was left, on every page and after a restart.
        ink.instruments.spec = ink.instruments.decode(prefs.getString(PREF_INSTRUMENT, null))
        ink.instruments.onChanged = { sp -> prefs.edit().putString(PREF_INSTRUMENT, ink.instruments.encode(sp)).apply() }
    }

    /** The chip floats over the bottom of the page. */
    fun attach(page: FrameLayout) {
        val c = TextView(activity).apply {
            text = activity.getString(R.string.tidy_this)
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 15f
            gravity = Gravity.CENTER
            minHeight = (44 * dp).toInt()
            setPadding((20 * dp).toInt(), 0, (20 * dp).toInt(), 0)
            background = GradientDrawable().apply { cornerRadius = 22 * dp; setColor(0xE62B59C3.toInt()) }
            visibility = View.GONE
        }
        page.addView(c, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = (88 * dp).toInt() })
        chip = c
    }

    private fun showChip(id: String) {
        val c = chip ?: return
        c.setOnClickListener {
            if (doc()?.setShapesShown(listOf(id), true) == true) changed()
            c.visibility = View.GONE
        }
        c.visibility = View.VISIBLE
        c.removeCallbacks(hideChip)
        c.postDelayed(hideChip, 4000)
    }

    /** Free / Suggest / Auto / Maths (when this build has it), and snapping. */
    fun showShapeOptions(onDone: () -> Unit) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0)
        }
        val modes = listOf(TidyMode.FREE to R.string.tidy_free, TidyMode.SUGGEST to R.string.tidy_suggest, TidyMode.AUTO to R.string.tidy_auto) +
            (if (uniffi.nb_ffi.tidyMathsAvailable()) listOf(TidyMode.MATHS to R.string.tidy_maths) else emptyList())
        val group = RadioGroup(activity)
        modes.forEachIndexed { i, (m, label) ->
            group.addView(RadioButton(activity).apply {
                id = 1000 + i
                text = activity.getString(label)
                isChecked = ink.tidyMode == m
                minHeight = (44 * dp).toInt()
            })
        }
        val snap = CheckBox(activity).apply {
            text = activity.getString(R.string.snap_toggle)
            isChecked = ink.snapping
            minHeight = (44 * dp).toInt()
        }
        val guides = CheckBox(activity).apply {
            text = activity.getString(R.string.guides_toggle)
            isChecked = ink.smartGuides
            minHeight = (44 * dp).toInt()
        }
        box.addView(group)
        box.addView(snap)
        box.addView(guides)
        AlertDialog.Builder(activity)
            .setTitle(R.string.shapes_title)
            .setView(box)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val m = modes.getOrNull(group.checkedRadioButtonId - 1000)?.first ?: ink.tidyMode
                ink.tidyMode = m
                ink.snapping = snap.isChecked
                ink.smartGuides = guides.isChecked
                prefs.edit()
                    .putString(PREF_TIDY, when (m) { TidyMode.SUGGEST -> "suggest"; TidyMode.AUTO -> "auto"; TidyMode.MATHS -> "maths"; else -> "free" })
                    .putBoolean(PREF_SNAP, snap.isChecked)
                    .putBoolean(PREF_GUIDES, guides.isChecked)
                    .apply()
                onDone()
            }
            .show()
    }

    /** Ruler, compass, protractor, or put the instrument away. */
    fun showInstruments() {
        val kinds = listOf(
            Triple(InstrumentKind.RULER, R.drawable.ic_m_ruler, R.string.instrument_ruler),
            Triple(InstrumentKind.COMPASS, R.drawable.ic_m_compass, R.string.instrument_compass),
            Triple(InstrumentKind.PROTRACTOR, R.drawable.ic_m_protractor, R.string.instrument_protractor),
            Triple(InstrumentKind.SQUARE_ISOSCELES, R.drawable.ic_m_square_45, R.string.instrument_square_45),
            Triple(InstrumentKind.SQUARE_THIRTY_SIXTY, R.drawable.ic_m_square_30_60, R.string.instrument_square_30_60),
        )
        val entries = kinds.map { MenuEntry(it.second, activity.getString(it.third)) } +
            (if (ink.instruments.spec != null) listOf(MenuEntry(R.drawable.ic_m_close, activity.getString(R.string.instrument_none))) else emptyList())
        AlertDialog.Builder(activity)
            .setTitle(R.string.instruments)
            .setAdapter(IconMenu.adapter(activity, entries)) { _, i ->
                val c = ink.visibleCentre()
                val kind = kinds.getOrNull(i)?.first
                ink.instruments.choose(kind, c[0], c[1], ink.visibleWidth())
                ink.invalidate()
                // The first few times: two fingers move and turn it.
                val prefs = activity.getSharedPreferences("kahie", android.content.Context.MODE_PRIVATE)
                val shown = prefs.getInt(PREF_TURN_HINT, 0)
                if (kind != null && shown < 3) {
                    android.widget.Toast.makeText(activity, R.string.instrument_turn_hint, android.widget.Toast.LENGTH_LONG).show()
                    prefs.edit().putInt(PREF_TURN_HINT, shown + 1).apply()
                }
            }
            .show()
    }

    /** Selection menu entries: show the tidied shape or the original ink. */
    fun selectionExtras(ids: List<String>): List<MenuEntry> {
        val d = doc() ?: return emptyList()
        return when (d.shapesShown(ids)) {
            true -> listOf(MenuEntry(R.drawable.ic_pen, activity.getString(R.string.show_original_ink)) { if (d.setShapesShown(ids, false)) changed() })
            false -> listOf(MenuEntry(R.drawable.ic_m_shapes, activity.getString(R.string.show_tidy_shape)) { if (d.setShapesShown(ids, true)) changed() })
            null -> emptyList()
        }
    }

    companion object {
        const val PREF_TIDY = "tidyMode"
        const val PREF_SNAP = "snapping"
        const val PREF_GUIDES = "smartGuides"
        const val PREF_INSTRUMENT = "instrument"
        /** How many times the two-finger hint was shown when an instrument was chosen. */
        const val PREF_TURN_HINT = "instrumentTurnHint"
    }
}
