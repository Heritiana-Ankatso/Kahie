package app.kahie

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Typeface

/**
 * The font typeset text is drawn with (text blocks, including those made by converting
 * handwriting). Default: Patrick Hand, a handwriting-style font (SIL OFL 1.1, bundled as
 * `assets/fonts/PatrickHand-Regular.ttf`); the other choice is the system font.
 */
object TypesetFont {
    const val PREF = "typesetFont" // "handwriting" (default) or "system"
    private const val ASSET = "fonts/PatrickHand-Regular.ttf"

    /** Typeface text is laid out with; null means the system default. */
    @Volatile
    var current: Typeface? = null
        private set

    fun init(context: Context, prefs: SharedPreferences) {
        current = if (prefs.getString(PREF, "handwriting") == "system") null
        else runCatching { Typeface.createFromAsset(context.assets, ASSET) }.getOrNull()
    }
}
