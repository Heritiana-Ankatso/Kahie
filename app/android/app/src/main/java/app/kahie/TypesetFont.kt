package app.kahie

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Typeface

/**
 * The font typeset text is drawn with (text blocks, including those made by converting
 * handwriting). Default: Patrick Hand, a handwriting-style font. The others are Caveat and
 * Shantell Sans (handwriting styles), Lora (a serif for printed-style documents) and the system
 * font. All bundled fonts are SIL Open Font License 1.1; each licence text sits beside its font in
 * `assets/fonts/` and travels with the app. Caveat and Shantell Sans are subsets (Latin, French
 * accents, common maths signs) cut from the Google Fonts files; Lora is the unmodified file
 * (its licence reserves the name, so it is not altered).
 */
object TypesetFont {
    const val PREF = "typesetFont"
    const val DEFAULT = "handwriting"

    /** One choice: the value saved in [PREF], its label, and its font file in `assets/fonts/` (null: the system font). */
    class Choice(val key: String, val label: Int, val asset: String?)

    val CHOICES = listOf(
        Choice("handwriting", R.string.font_handwriting, "PatrickHand-Regular.ttf"),
        Choice("caveat", R.string.font_caveat, "Caveat-Regular.ttf"),
        Choice("shantell", R.string.font_shantell, "ShantellSans-Regular.ttf"),
        Choice("serif", R.string.font_serif, "Lora-Variable.ttf"),
        Choice("system", R.string.font_system, null),
    )

    /** The choice saved under [key]; the default when the key is unknown (an older or newer version wrote it). */
    fun choiceFor(key: String?): Choice = CHOICES.firstOrNull { it.key == key } ?: CHOICES.first { it.key == DEFAULT }

    /** Typeface text is laid out with; null means the system default. */
    @Volatile
    var current: Typeface? = null
        private set

    fun init(context: Context, prefs: SharedPreferences) {
        val asset = choiceFor(prefs.getString(PREF, DEFAULT)).asset
        current = asset?.let { runCatching { Typeface.createFromAsset(context.assets, "fonts/$it") }.getOrNull() }
    }
}
