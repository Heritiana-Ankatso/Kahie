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
 * Settings, as a list of sections like the system's own settings (design pass, 2026-12-21,
 * `docs/ux-audit.md`): one place for each app-wide choice. Before, the choices were one long
 * dialog, and the stylus and finger options, the app language, page scrolling, the sync server
 * and the backup were spread over *More → Pen, touch and eraser* and the notebook's menu.
 *
 * - **Pen and touch**: fast ink, the stylus side button and eraser end, what one finger does, hold to lasso.
 * - **Toolbar and colours**: top bar or side rail, left-handed, custom colours (one bar since 2026-12-21: no Advanced mode).
 * - **Appearance and language**: theme, app language, typeset font, page scrolling.
 * - **Handwriting**: automatic conversion, language, numbering, converted size.
 * - **Sync and backup**: the relay server, the automatic backup.
 * - **Kahie Extras**: the switch and pen stabilisation.
 * - **Modules and updates**: optional modules, checking for new versions.
 * - **Help and feedback**: tutorials, tips, report a problem, crash reports ([showHelp] opens it directly).
 *
 * Each section saves on OK and comes back to the list; a change that needs the screen laid out
 * again (theme, language, toolbar, input) calls `relayout` instead.
 */
object Settings {
    const val PREF_THEME = "theme" // "" (system), "light", "dark"
    /** Kahie Extras: smooth the pen's points while writing (only offered with [Extras] on, and only used then). */
    const val PEN_STABILISE = "penStabilise"
    /** alpha.19's single Fast ink switch: now only the default of each tool's own switch. */
    const val FAST_INK = "fastInk"
    const val PREF_LANGUAGE = "language" // "" (system), "en", "fr", "mg"
    const val PREF_HORIZONTAL = "horizontalPages"
    /** Ink tools that can be drawn on Android's low-latency layer, each with its own switch. */
    val FAST_INK_TOOLS = listOf(
        InkView.Tool.PEN to R.string.pen, InkView.Tool.PENCIL to R.string.pencil,
        InkView.Tool.BRUSH to R.string.brush, InkView.Tool.HIGHLIGHTER to R.string.highlighter,
    )
    fun fastInkKey(t: InkView.Tool) = "fastInk_" + t.name.lowercase()
    /** The tools whose Fast ink switch is on (all of them by default). */
    fun fastInkTools(prefs: SharedPreferences): Set<InkView.Tool> =
        FAST_INK_TOOLS.map { it.first }.filter { prefs.getBoolean(fastInkKey(it), prefs.getBoolean(FAST_INK, true)) }.toSet()

    /** What some sections open, provided by the activity (they need its screens). */
    class Hooks(
        val syncServer: (() -> Unit)? = null,
        val localSync: (() -> Unit)? = null,
        val backup: (() -> Unit)? = null,
        val tutorials: (() -> Unit)? = null,
        val report: (() -> Unit)? = null,
    )

    /** Changing one of these lays the screen out again (the activity is recreated and reads them). */
    private val LAYOUT_KEYS = listOf(
        Toolbar.PREF_POSITION, Toolbar.PREF_LEFT_HANDED, PREF_THEME, PREF_LANGUAGE, PREF_HORIZONTAL,
        TypesetFont.PREF, Extras.PREF, QuickColors.PREF_CUSTOM_COUNT, "sideButton", "eraserEndPartial", ScribbleGrow.PREF, "fingerAction", "holdLasso",
    ) + FAST_INK_TOOLS.map { fastInkKey(it.first) }

    private class Section(val icon: Int, val title: Int, val build: (Ctx) -> Unit)

    /** A section being built: its column of controls and what OK saves. */
    private class Ctx(val a: Activity, val prefs: SharedPreferences, val hooks: Hooks, val box: LinearLayout) {
        val saves = ArrayList<(SharedPreferences.Editor) -> Unit>()
        /** Closes the section's dialog (set once it shows). */
        var close: () -> Unit = {}
        private val pad = a.resources.getDimensionPixelSize(R.dimen.kahie_space_l)
        val touch = a.resources.getDimensionPixelSize(R.dimen.kahie_touch)

        fun heading(id: Int) = box.addView(TextView(a).apply {
            text = a.getString(id)
            setTextColor(a.getColor(R.color.kahie_on_surface_muted))
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, a.resources.getDimension(R.dimen.kahie_text_small))
            isAllCaps = true
            setPadding(0, pad, 0, pad / 4)
            isAccessibilityHeading = true
        })

        fun explain(id: Int) = box.addView(TextView(a).apply {
            text = a.getString(id)
            setTextColor(a.getColor(R.color.kahie_on_surface_muted))
        })

        fun choice(labels: List<String>, selected: Int, horizontal: Boolean = false): RadioGroup = RadioGroup(a).apply {
            if (horizontal) orientation = RadioGroup.HORIZONTAL
            labels.forEachIndexed { i, l -> addView(RadioButton(a).apply { id = 1000 + i; text = l; minHeight = touch }) }
            check(1000 + selected.coerceIn(0, labels.lastIndex))
        }.also { box.addView(it) }

        fun choiceOf(labels: List<Int>, selected: Int) = choice(labels.map { a.getString(it) }, selected)

        fun check(label: Int, on: Boolean): CheckBox =
            CheckBox(a).apply { text = a.getString(label); isChecked = on; minHeight = touch }.also { box.addView(it) }

        fun button(label: Int, onClick: () -> Unit): Button =
            Button(a).apply { text = a.getString(label); setOnClickListener { onClick() } }.also { box.addView(it) }

        /** A button that opens another screen: this section closes first (its unsaved changes are dropped). */
        fun leaveButton(label: Int, f: () -> Unit) = button(label) { close(); f() }

        fun save(f: (SharedPreferences.Editor) -> Unit) { saves += f }
    }

    private fun RadioGroup.index() = checkedRadioButtonId - 1000

    private val sections = listOf(
        Section(R.drawable.ic_pen, R.string.settings_cat_pen) { penAndTouch(it) },
        Section(R.drawable.ic_m_toolbar, R.string.settings_cat_toolbar) { toolbar(it) },
        Section(R.drawable.ic_m_theme, R.string.settings_cat_appearance) { appearance(it) },
        Section(R.drawable.ic_m_handwriting, R.string.settings_handwriting) { handwriting(it) },
        Section(R.drawable.ic_m_sync_settings, R.string.settings_cat_sync) { syncAndBackup(it) },
        Section(R.drawable.ic_m_customize, R.string.settings_extras) { extras(it) },
        Section(R.drawable.ic_m_updates, R.string.settings_cat_updates) { modulesAndUpdates(it) },
        Section(R.drawable.ic_m_help, R.string.settings_cat_help) { help(it) },
    )

    /** The list of sections. */
    fun show(a: Activity, prefs: SharedPreferences, relayout: () -> Unit, hooks: Hooks = Hooks()) {
        val entries = sections.map { s -> MenuEntry(s.icon, a.getString(s.title)) { open(a, prefs, s, relayout, hooks, back = true) } }
        AlertDialog.Builder(a)
            .setTitle(R.string.settings)
            .setAdapter(IconMenu.adapter(a, entries)) { _, which -> entries[which].action() }
            .setNegativeButton(R.string.settings_close, null)
            .show()
    }

    /** *Help and feedback* on its own (from the menus); closing it goes back to where it was opened. */
    fun showHelp(a: Activity, prefs: SharedPreferences, relayout: () -> Unit, hooks: Hooks) =
        open(a, prefs, sections.last(), relayout, hooks, back = false)

    private fun open(a: Activity, prefs: SharedPreferences, s: Section, relayout: () -> Unit, hooks: Hooks, back: Boolean) {
        val pad = a.resources.getDimensionPixelSize(R.dimen.kahie_space_l)
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, 0, pad, pad / 2) }
        val c = Ctx(a, prefs, hooks, box)
        s.build(c)
        val toList = { if (back) show(a, prefs, relayout, hooks) }
        val b = AlertDialog.Builder(a)
            .setTitle(s.title)
            .setView(ScrollView(a).apply { addView(box) })
        if (c.saves.isEmpty()) {
            b.setPositiveButton(R.string.settings_close) { _, _ -> toList() }
        } else {
            b.setNegativeButton(android.R.string.cancel) { _, _ -> toList() }
            b.setPositiveButton(android.R.string.ok) { _, _ ->
                val before = prefs.all.toMap()
                val e = prefs.edit()
                c.saves.forEach { it(e) }
                e.commit()
                // Turning crash reports off deletes them.
                if (before[CrashReports.PREF_ENABLED] == true && !prefs.getBoolean(CrashReports.PREF_ENABLED, false)) CrashReports.clear(a)
                if (LAYOUT_KEYS.any { before[it] != prefs.all[it] }) relayout() else toList()
            }
        }
        val dialog = b.show()
        c.close = { dialog.dismiss() }
    }

    // ---------- the sections ----------

    private fun penAndTouch(c: Ctx) {
        val p = c.prefs
        c.heading(R.string.settings_pen)
        c.explain(R.string.settings_fast_ink)
        val onNow = fastInkTools(p)
        val fast = FAST_INK_TOOLS.map { (tool, name) -> tool to c.check(name, tool in onNow) }
        c.explain(R.string.settings_fast_ink_explain)
        c.heading(R.string.side_button)
        val side = c.choiceOf(listOf(R.string.side_button_erase, R.string.side_button_partial, R.string.side_button_none), p.getInt("sideButton", 0))
        val end = c.check(R.string.eraser_end_partial, p.getBoolean("eraserEndPartial", false))
        val grow = c.check(R.string.eraser_grows, p.getBoolean(ScribbleGrow.PREF, true))
        c.heading(R.string.finger)
        val fingers = listOf(FingerAction.ERASE, FingerAction.DRAW, FingerAction.NAVIGATE)
        val now = FingerAction.fromPref(p.getInt("fingerAction", FingerAction.ERASE.pref))
        val finger = c.choiceOf(listOf(R.string.finger_erase, R.string.finger_draw, R.string.finger_navigate), fingers.indexOf(now))
        // A finger held still on the page turns the pen into a lasso while it stays (on by default).
        val hold = c.check(R.string.finger_hold_lasso, p.getBoolean("holdLasso", true))
        c.save { e ->
            for ((tool, box) in fast) e.putBoolean(fastInkKey(tool), box.isChecked)
            e.putInt("sideButton", side.index().coerceIn(0, 2))
            e.putBoolean("eraserEndPartial", end.isChecked)
            e.putBoolean(ScribbleGrow.PREF, grow.isChecked)
            e.putInt("fingerAction", fingers[finger.index().coerceIn(0, 2)].pref)
            e.putBoolean("holdLasso", hold.isChecked)
        }
    }

    private fun toolbar(c: Ctx) {
        val p = c.prefs
        c.heading(R.string.settings_toolbar)
        val position = c.choiceOf(listOf(R.string.toolbar_top, R.string.toolbar_side), if (p.getString(Toolbar.PREF_POSITION, "top") == "side") 1 else 0)
        val left = c.check(R.string.settings_left_handed, p.getBoolean(Toolbar.PREF_LEFT_HANDED, false))
        c.explain(R.string.settings_toolbar_explain)
        c.heading(R.string.settings_custom_colors)
        val counts = (0..QuickColors.MAX_CUSTOM).map { it.toString() }
        val custom = c.choice(counts, p.getInt(QuickColors.PREF_CUSTOM_COUNT, QuickColors.DEFAULT_CUSTOM), horizontal = true)
        c.explain(R.string.settings_custom_colors_explain)
        c.save { e ->
            e.putString(Toolbar.PREF_POSITION, if (position.index() == 1) "side" else "top")
            e.putBoolean(Toolbar.PREF_LEFT_HANDED, left.isChecked)
            e.putInt(QuickColors.PREF_CUSTOM_COUNT, custom.index().coerceIn(0, QuickColors.MAX_CUSTOM))
        }
    }

    private fun appearance(c: Ctx) {
        val p = c.prefs
        c.heading(R.string.settings_theme)
        val themes = listOf("", "light", "dark")
        val theme = c.choiceOf(listOf(R.string.theme_system, R.string.theme_light, R.string.theme_dark), themes.indexOf(p.getString(PREF_THEME, "")))
        c.heading(R.string.language)
        val langs = listOf("", "en", "fr", "mg")
        val lang = c.choice(listOf(c.a.getString(R.string.language_system), "English", "Français", "Malagasy"), langs.indexOf(p.getString(PREF_LANGUAGE, "")))
        c.heading(R.string.settings_text_font)
        val fonts = TypesetFont.CHOICES
        val font = c.choiceOf(fonts.map { it.label }, fonts.indexOf(TypesetFont.choiceFor(p.getString(TypesetFont.PREF, TypesetFont.DEFAULT))))
        c.heading(R.string.page_scrolling)
        val scroll = c.choiceOf(listOf(R.string.page_scrolling_vertical, R.string.page_scrolling_horizontal), if (p.getBoolean(PREF_HORIZONTAL, false)) 1 else 0)
        c.save { e ->
            e.putString(PREF_THEME, themes[theme.index().coerceIn(0, 2)])
            e.putString(PREF_LANGUAGE, langs[lang.index().coerceIn(0, 3)])
            e.putString(TypesetFont.PREF, fonts[font.index().coerceIn(0, fonts.lastIndex)].key)
            e.putBoolean(PREF_HORIZONTAL, scroll.index() == 1)
        }
    }

    private fun handwriting(c: Ctx) {
        val p = c.prefs
        val auto = c.check(R.string.settings_auto_convert, p.getBoolean(EditingUi.PREF_AUTO_CONVERT, EditingUi.AUTO_CONVERT_DEFAULT))
        c.explain(R.string.settings_auto_convert_explain)
        val review = c.check(R.string.settings_review_words, p.getBoolean(EditingUi.PREF_REVIEW_WORDS, false))
        c.explain(R.string.settings_review_words_explain)
        c.heading(R.string.language)
        val hwrLangs = listOf("fr", "en", "mg")
        val hwrLang = c.choiceOf(listOf(R.string.lang_fr, R.string.lang_en, R.string.lang_mg), hwrLangs.indexOf(p.getString("hwrLang", null) ?: java.util.Locale.getDefault().language))
        c.heading(R.string.settings_numbering)
        val numberings = listOf("decimal", "fr", "none")
        val hwrNum = c.choiceOf(listOf(R.string.numbering_decimal, R.string.numbering_french, R.string.numbering_none), numberings.indexOf(p.getString("hwrNumbering", "decimal")))
        c.heading(R.string.symbols_open)
        c.explain(R.string.symbols_explain)
        c.leaveButton(R.string.symbols_open) { SymbolSheet.show(c.a) }
        c.heading(R.string.settings_converted_size)
        val sizeNow = p.getFloat(TextSizes.PREF_CONVERT, 0f)
        val size = c.choiceOf(TextSizes.CONVERT_LABELS, TextSizes.CONVERT_CHOICES.indexOfFirst { kotlin.math.abs(it - sizeNow) < 0.01f })
        c.save { e ->
            e.putBoolean(EditingUi.PREF_AUTO_CONVERT, auto.isChecked)
            e.putBoolean(EditingUi.PREF_REVIEW_WORDS, review.isChecked)
            e.putString("hwrLang", hwrLangs[hwrLang.index().coerceIn(0, 2)])
            e.putString("hwrNumbering", numberings[hwrNum.index().coerceIn(0, 2)])
            e.putFloat(TextSizes.PREF_CONVERT, TextSizes.CONVERT_CHOICES[size.index().coerceIn(0, TextSizes.CONVERT_CHOICES.lastIndex)])
        }
    }

    private fun syncAndBackup(c: Ctx) {
        c.explain(R.string.settings_sync_explain)
        c.hooks.syncServer?.let { c.leaveButton(R.string.sync_settings, it) }
        c.hooks.localSync?.let { c.leaveButton(R.string.lan_title, it) }
        c.hooks.backup?.let { c.leaveButton(R.string.backup, it) }
    }

    private fun extras(c: Ctx) {
        val p = c.prefs
        val on = c.check(R.string.settings_extras_switch, Extras.on(p))
        val stabilise = c.check(R.string.settings_stabilise, p.getBoolean(PEN_STABILISE, false))
        c.explain(R.string.settings_extras_explain)
        c.save { e ->
            e.putBoolean(Extras.PREF, on.isChecked)
            e.putBoolean(PEN_STABILISE, stabilise.isChecked)
        }
    }

    private fun modulesAndUpdates(c: Ctx) {
        val a = c.a
        val p = c.prefs
        c.heading(R.string.modules)
        c.explain(R.string.modules_settings_explain)
        c.leaveButton(R.string.modules_open) { Modules.show(a) }
        c.heading(R.string.updates)
        val auto = c.check(R.string.settings_update_auto, Updates.auto(p))
        c.explain(R.string.updates_explain)
        c.button(R.string.update_check_now) { Updates.check(a, p, manual = true) }
        c.save { e -> e.putBoolean(Updates.PREF_AUTO, auto.isChecked) }
    }

    private fun help(c: Ctx) {
        val a = c.a
        val p = c.prefs
        c.hooks.tutorials?.let { c.leaveButton(R.string.tutorials, it) }
        c.button(R.string.settings_tips_reset) {
            val e = p.edit()
            for (k in p.all.keys) if (k.startsWith("tip_")) e.remove(k)
            e.apply()
            Toast.makeText(a, R.string.tips_reset_done, Toast.LENGTH_SHORT).show()
        }
        c.heading(R.string.report_problem)
        val report: () -> Unit = c.hooks.report ?: {
            runCatching { Diagnostics.share(a) }.onFailure { Toast.makeText(a, R.string.report_failed, Toast.LENGTH_SHORT).show() }
            Unit
        }
        c.leaveButton(R.string.report_problem, report)
        c.explain(R.string.report_problem_explain)
        c.heading(R.string.crash_reports)
        val crash = c.check(R.string.settings_crash_optin, CrashReports.enabled(a))
        c.explain(R.string.crash_reports_explain)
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
        c.box.addView(logs)
        c.save { e -> e.putBoolean(CrashReports.PREF_ENABLED, crash.isChecked) }
    }
}
