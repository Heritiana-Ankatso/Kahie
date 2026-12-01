package app.kahie

import android.content.Context
import uniffi.nb_ffi.loadMathModel
import uniffi.nb_ffi.mathModelLoaded

/** Loads the handwriting model shipped as an asset (see `core/crates/nb-recog/models/MODEL.md`). */
object HandwritingMaths {
    private const val ASSET = "glyph-v1.f16.json"

    /** True when a model is loaded, loading it on first use; false when this build has none. */
    fun ensureLoaded(context: Context): Boolean {
        if (mathModelLoaded()) return true
        return runCatching {
            val json = context.assets.open(ASSET).bufferedReader().use { it.readText() }
            loadMathModel(json)
            true
        }.getOrDefault(false)
    }
}
