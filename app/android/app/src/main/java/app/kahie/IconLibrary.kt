package app.kahie

import android.content.Context
import android.graphics.Typeface

/**
 * The folder icon library: Material Symbols (Apache-2.0, by Google), about 3 600 icons in 17
 * categories, from `assets/icon-library/` (built by `app/android/tools/icon-library/`). The
 * icons are glyphs of one font, so the whole library costs about 1.7 MB and draws at any size.
 *
 * Everything the app needs from the library goes through here, so it can later become an
 * optional download: when the folder is missing, [available] is false, the icon choice is
 * hidden and folders draw without their icon (the name stays saved in the library).
 */
object IconLibrary {
    private const val DIR = "icon-library"
    @Volatile private var search: IconSearch? = null
    @Volatile private var font: Typeface? = null
    @Volatile private var missing = false

    fun available(ctx: Context): Boolean = load(ctx) != null

    /** The list and its search (loaded once, about 20 ms), or null without the library. */
    fun load(ctx: Context): IconSearch? {
        search?.let { return it }
        if (missing) return null
        synchronized(this) {
            search?.let { return it }
            return try {
                val assets = ctx.applicationContext.assets
                fun read(name: String) = assets.open("$DIR/$name").bufferedReader().use { it.readText() }
                val keywords = listOf("keywords-fr.tsv", "keywords-mg.tsv").mapNotNull { runCatching { read(it) }.getOrNull() }
                IconSearch.parse(read("icons.tsv"), keywords).also { search = it }
            } catch (e: java.io.IOException) {
                missing = true
                null
            }
        }
    }

    /** The font that draws the icons (outlined; `'FILL' 1` in font variation settings fills them). */
    fun typeface(ctx: Context): Typeface? {
        font?.let { return it }
        if (load(ctx) == null) return null
        return runCatching { Typeface.createFromAsset(ctx.applicationContext.assets, "$DIR/material-symbols-outlined.ttf") }
            .getOrNull()?.also { font = it }
    }

    /** The text that draws icon [name] with [typeface], or null if the library has no such icon. */
    fun glyph(ctx: Context, name: String?): String? =
        load(ctx)?.find(name)?.let { String(Character.toChars(it.codepoint)) }

    /** The category's name in the app's language. */
    fun categoryLabel(ctx: Context, category: String): String = ctx.getString(when (category) {
        "Actions" -> R.string.icons_cat_actions
        "Activities" -> R.string.icons_cat_activities
        "Android" -> R.string.icons_cat_android
        "Audio & Video" -> R.string.icons_cat_audio_video
        "Business" -> R.string.icons_cat_business
        "Communicate" -> R.string.icons_cat_communicate
        "Hardware" -> R.string.icons_cat_hardware
        "Home" -> R.string.icons_cat_home
        "Household" -> R.string.icons_cat_household
        "Images" -> R.string.icons_cat_images
        "Maps" -> R.string.icons_cat_maps
        "Privacy" -> R.string.icons_cat_privacy
        "Social" -> R.string.icons_cat_social
        "Text" -> R.string.icons_cat_text
        "Transit" -> R.string.icons_cat_transit
        "Travel" -> R.string.icons_cat_travel
        "UI Actions" -> R.string.icons_cat_ui
        else -> R.string.icons_cat_other
    })

    /** An icon's name for reading aloud and tooltips: "menu_book" → "menu book". */
    fun spoken(name: String) = name.replace('_', ' ')
}
