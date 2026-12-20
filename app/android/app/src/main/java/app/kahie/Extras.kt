package app.kahie

import android.content.SharedPreferences

/**
 * Kahie Extras: tools for teaching and planning that the default app keeps out of sight (the
 * Android counterpart of Kahie Web's optional Extras). Off by default: nothing extra shows on the
 * bar, in the menus or in the paper picker until *Settings → Kahie Extras* is switched on. Switching
 * it off hides them again without deleting anything: a page on planner paper keeps its paper, and
 * Android has no separate download yet (the code ships in the APK; see docs/STATUS.md).
 *
 * Extras: planner, checklist and meeting paper; presenting (laser pointer, curtain, timer);
 * pen stabilisation.
 */
object Extras {
    const val PREF = "extras"
    fun on(prefs: SharedPreferences) = prefs.getBoolean(PREF, false)
}
