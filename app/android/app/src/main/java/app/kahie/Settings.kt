package app.kahie

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * *More → Settings*: Simple/Advanced mode (P1-41), toolbar position and left-handed mode
 * (P1-38), theme (P1-39), tips (P1-40), opt-in crash reports with log export (P1-45) and the
 * opt-in check for new versions ([Updates]).
 */
object Settings {
    const val PREF_THEME = "theme" // "" (system), "light", "dark"
    /** Kahie Extras: smooth the pen's points while writing (only offered with [Extras] on, and only used then). */
    const val PEN_STABILISE = "penStabilise"
    /** alpha.19's single Fast ink switch: now only the default of each tool's own switch. */
    const val FAST_INK = "fastInk"
    /** Ink tools that can be drawn on Android's low-latency layer, each with its own switch. */
    val FAST_INK_TOOLS = listOf(
        InkView.Tool.PEN to R.string.pen, InkView.Tool.PENCIL to R.string.pencil,
        InkView.Tool.BRUSH to R.string.brush, InkView.Tool.HIGHLIGHTER to R.string.highlighter,
    )
    fun fastInkKey(t: InkView.Tool) = "fastInk_" + t.name.lowercase()
    /** The tools whose Fast ink switch is on (all of them by default). */
    fun fastInkTools(prefs: SharedPreferences): Set<InkView.Tool> =
        FAST_INK_TOOLS.map { it.first }.filter { prefs.getBoolean(fastInkKey(it), prefs.getBoolean(FAST_INK, true)) }.toSet()

    fun show(a: Activity, prefs: SharedPreferences, relayout: () -> Unit) {
        val pad = a.resources.getDimensionPixelSize(R.dimen.kahie_space_l)
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        // Each section's name with its icon, in the look of the menus.
        fun heading(icon: Int, id: Int) = TextView(a).apply {
            text = a.getString(id)
            setTextColor(a.getColor(R.color.kahie_on_surface_muted))
            a.getDrawable(icon)?.mutate()?.let { d ->
                val s = (18 * a.resources.displayMetrics.density).toInt()
                d.setBounds(0, 0, s, s)
                d.setTint(a.getColor(R.color.kahie_accent))
                setCompoundDrawablesRelative(d, null, null, null)
                compoundDrawablePadding = (8 * a.resources.displayMetrics.density).toInt()
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, a.resources.getDimension(R.dimen.kahie_text_small))
            isAllCaps = true
            setPadding(0, pad, 0, pad / 4)
            isAccessibilityHeading = true
        }
        fun choice(labels: List<Int>, selected: Int): RadioGroup = RadioGroup(a).apply {
            labels.forEachIndexed { i, l ->
                addView(RadioButton(a).apply { id = 1000 + i; text = a.getString(l); minHeight = a.resources.getDimensionPixelSize(R.dimen.kahie_touch) })
            }
            check(1000 + selected)
        }
        fun RadioGroup.index() = checkedRadioButtonId - 1000

        box.addView(heading(R.drawable.ic_m_mode, R.string.settings_mode))
        val mode = choice(listOf(R.string.mode_simple, R.string.mode_advanced), if (prefs.getString(Toolbar.PREF_MODE, "simple") == "advanced") 1 else 0)
        box.addView(mode)
        box.addView(TextView(a).apply { text = a.getString(R.string.mode_explain) })

        // Custom colours kept next to the four basic ones on the colour bar.
        box.addView(heading(R.drawable.ic_m_toolbar, R.string.settings_custom_colors))
        val customNow = prefs.getInt(QuickColors.PREF_CUSTOM_COUNT, QuickColors.DEFAULT_CUSTOM).coerceIn(0, QuickColors.MAX_CUSTOM)
        val customCount = RadioGroup(a).apply {
            orientation = RadioGroup.HORIZONTAL
            for (i in 0..QuickColors.MAX_CUSTOM) addView(RadioButton(a).apply { id = 1000 + i; text = i.toString(); minHeight = a.resources.getDimensionPixelSize(R.dimen.kahie_touch) })
            check(1000 + customNow)
        }
        box.addView(customCount)
        box.addView(TextView(a).apply { text = a.getString(R.string.settings_custom_colors_explain) })

        box.addView(heading(R.drawable.ic_m_toolbar, R.string.settings_toolbar))
        val position = choice(listOf(R.string.toolbar_top, R.string.toolbar_side), if (prefs.getString(Toolbar.PREF_POSITION, "top") == "side") 1 else 0)
        box.addView(position)
        val left = CheckBox(a).apply { text = a.getString(R.string.settings_left_handed); isChecked = prefs.getBoolean(Toolbar.PREF_LEFT_HANDED, false) }
        box.addView(left)

        box.addView(heading(R.drawable.ic_m_theme, R.string.settings_theme))
        val themes = listOf("", "light", "dark")
        val theme = choice(listOf(R.string.theme_system, R.string.theme_light, R.string.theme_dark), themes.indexOf(prefs.getString(PREF_THEME, "")).coerceAtLeast(0))
        box.addView(theme)

        box.addView(heading(R.drawable.ic_m_type, R.string.settings_text_font))
        val fonts = listOf("handwriting", "system")
        val font = choice(listOf(R.string.font_handwriting, R.string.font_system), fonts.indexOf(prefs.getString(TypesetFont.PREF, "handwriting")).coerceAtLeast(0))
        box.addView(font)

        box.addView(heading(R.drawable.ic_m_handwriting, R.string.settings_handwriting))
        val auto = CheckBox(a).apply { text = a.getString(R.string.settings_auto_convert); isChecked = prefs.getBoolean(EditingUi.PREF_AUTO_CONVERT, EditingUi.AUTO_CONVERT_DEFAULT) }
        box.addView(auto)
        val hwrLangs = listOf("fr", "en", "mg")
        val hwrLang = choice(listOf(R.string.lang_fr, R.string.lang_en, R.string.lang_mg), hwrLangs.indexOf(prefs.getString("hwrLang", null) ?: java.util.Locale.getDefault().language).coerceAtLeast(0))
        box.addView(hwrLang)
        val numberings = listOf("decimal", "fr", "none")
        val hwrNum = choice(listOf(R.string.numbering_decimal, R.string.numbering_french, R.string.numbering_none), numberings.indexOf(prefs.getString("hwrNumbering", "decimal")).coerceAtLeast(0))
        box.addView(hwrNum)
        box.addView(TextView(a).apply { text = a.getString(R.string.settings_auto_convert_explain) })
        box.addView(TextView(a).apply { text = a.getString(R.string.settings_converted_size); setPadding(0, pad / 2, 0, 0) })
        val sizeNow = prefs.getFloat(TextSizes.PREF_CONVERT, 0f)
        val convertSize = choice(
            TextSizes.CONVERT_LABELS,
            TextSizes.CONVERT_CHOICES.indexOfFirst { kotlin.math.abs(it - sizeNow) < 0.01f }.coerceAtLeast(0),
        )
        box.addView(convertSize)

        box.addView(heading(R.drawable.ic_m_handwriting, R.string.settings_pen))
        box.addView(TextView(a).apply { text = a.getString(R.string.settings_fast_ink) })
        val onNow = fastInkTools(prefs)
        val fastInk = FAST_INK_TOOLS.map { (tool, name) ->
            tool to CheckBox(a).apply { text = a.getString(name); isChecked = tool in onNow }.also { box.addView(it) }
        }
        box.addView(TextView(a).apply { text = a.getString(R.string.settings_fast_ink_explain) })

        box.addView(heading(R.drawable.ic_m_toolbar, R.string.settings_extras))
        val extras = CheckBox(a).apply { text = a.getString(R.string.settings_extras_switch); isChecked = Extras.on(prefs) }
        box.addView(extras)
        val stabilise = CheckBox(a).apply { text = a.getString(R.string.settings_stabilise); isChecked = prefs.getBoolean(PEN_STABILISE, false) }
        box.addView(stabilise)
        box.addView(TextView(a).apply { text = a.getString(R.string.settings_extras_explain) })

        box.addView(heading(R.drawable.ic_m_tutorial, R.string.tutorials))
        box.addView(Button(a).apply {
            text = a.getString(R.string.settings_tips_reset)
            setOnClickListener {
                val e = prefs.edit()
                for (k in prefs.all.keys) if (k.startsWith("tip_")) e.remove(k)
                e.apply()
                Toast.makeText(a, R.string.tips_reset_done, Toast.LENGTH_SHORT).show()
            }
        })

        box.addView(heading(R.drawable.ic_m_bug, R.string.crash_reports))
        val crash = CheckBox(a).apply { text = a.getString(R.string.settings_crash_optin); isChecked = CrashReports.enabled(a) }
        box.addView(crash)
        box.addView(TextView(a).apply { text = a.getString(R.string.crash_reports_explain) })
        val logs = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        fun withLog(f: (String) -> Unit) {
            val log = CrashReports.log(a)
            if (log.isEmpty()) Toast.makeText(a, R.string.crash_log_empty, Toast.LENGTH_SHORT).show() else f(log)
        }
        logs.addView(Button(a).apply {
            text = a.getString(R.string.crash_log_copy)
            setOnClickListener {
                withLog { log ->
                    a.getSystemService(android.content.ClipboardManager::class.java)
                        ?.setPrimaryClip(android.content.ClipData.newPlainText("Kahie crash log", log))
                    Toast.makeText(a, R.string.copied, Toast.LENGTH_SHORT).show()
                }
            }
        })
        logs.addView(Button(a).apply {
            text = a.getString(R.string.crash_log_share)
            setOnClickListener {
                withLog { log ->
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_SUBJECT, "Kahie crash log")
                        .putExtra(android.content.Intent.EXTRA_TEXT, log)
                    a.startActivity(android.content.Intent.createChooser(send, a.getString(R.string.crash_log_share)))
                }
            }
        })
        logs.addView(Button(a).apply {
            text = a.getString(R.string.crash_log_delete)
            setOnClickListener {
                CrashReports.clear(a)
                Toast.makeText(a, R.string.crash_logs_deleted, Toast.LENGTH_SHORT).show()
            }
        })
        box.addView(logs)
        box.addView(Button(a).apply {
            text = a.getString(R.string.report_problem)
            setOnClickListener { runCatching { Diagnostics.share(a) }.onFailure { Toast.makeText(a, R.string.report_failed, Toast.LENGTH_SHORT).show() } }
        })
        box.addView(TextView(a).apply { text = a.getString(R.string.report_problem_explain) })

        box.addView(heading(R.drawable.ic_m_modules, R.string.modules))
        box.addView(TextView(a).apply { text = a.getString(R.string.modules_settings_explain) })
        box.addView(Button(a).apply {
            text = a.getString(R.string.modules_open)
            setOnClickListener { Modules.show(a) }
        })

        box.addView(heading(R.drawable.ic_m_updates, R.string.updates))
        val updates = CheckBox(a).apply { text = a.getString(R.string.settings_update_auto); isChecked = Updates.auto(prefs) }
        box.addView(updates)
        box.addView(TextView(a).apply { text = a.getString(R.string.updates_explain) })
        box.addView(Button(a).apply {
            text = a.getString(R.string.update_check_now)
            setOnClickListener { Updates.check(a, prefs, manual = true) }
        })

        AlertDialog.Builder(a)
            .setTitle(R.string.settings)
            .setView(ScrollView(a).apply { addView(box) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val before = prefs.all.toMap()
                prefs.edit()
                    .putString(Toolbar.PREF_MODE, if (mode.index() == 1) "advanced" else "simple")
                    .putString(Toolbar.PREF_POSITION, if (position.index() == 1) "side" else "top")
                    .putBoolean(Toolbar.PREF_LEFT_HANDED, left.isChecked)
                    .putString(PREF_THEME, themes[theme.index().coerceIn(0, 2)])
                    .putString(TypesetFont.PREF, fonts[font.index().coerceIn(0, 1)])
                    .putBoolean(EditingUi.PREF_AUTO_CONVERT, auto.isChecked)
                    .putString("hwrLang", hwrLangs[hwrLang.index().coerceIn(0, 2)])
                    .putString("hwrNumbering", numberings[hwrNum.index().coerceIn(0, 2)])
                    .putFloat(TextSizes.PREF_CONVERT, TextSizes.CONVERT_CHOICES[convertSize.index().coerceIn(0, TextSizes.CONVERT_CHOICES.lastIndex)])
                    .putBoolean(Extras.PREF, extras.isChecked)
                    .putBoolean(PEN_STABILISE, stabilise.isChecked)
                    .apply { for ((tool, box) in fastInk) putBoolean(fastInkKey(tool), box.isChecked) }
                    .putInt(QuickColors.PREF_CUSTOM_COUNT, customCount.index().coerceIn(0, QuickColors.MAX_CUSTOM))
                    .putBoolean(CrashReports.PREF_ENABLED, crash.isChecked)
                    .putBoolean(Updates.PREF_AUTO, updates.isChecked)
                    .commit()
                if (!crash.isChecked) CrashReports.clear(a) // turning reports off deletes them
                val layoutKeys = FAST_INK_TOOLS.map { fastInkKey(it.first) } + listOf(Toolbar.PREF_MODE, Toolbar.PREF_POSITION, Toolbar.PREF_LEFT_HANDED, PREF_THEME, TypesetFont.PREF, Extras.PREF, QuickColors.PREF_CUSTOM_COUNT)
                if (layoutKeys.any { before[it] != prefs.all[it] }) relayout()
            }
            .show()
    }
}
