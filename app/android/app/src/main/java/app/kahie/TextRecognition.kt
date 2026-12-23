package app.kahie

import android.content.Context
import uniffi.nb_ffi.HwrPoint

/**
 * Reads handwritten text. Implemented by the optional module "Handwriting to text"
 * (app/android/recognition, ML Kit); the basic app has no implementation.
 */
interface HandwritingReader {
    /** Makes sure the language model is on the device (downloads it once). `done(null)` = ready, else the error. */
    fun ensureModel(tags: List<String>, onDownloadStart: () -> Unit, done: (String?) -> Unit)

    /**
     * Reads each line (a list of strokes) in turn; `done` gets one string per line (empty when a
     * line could not be read) or the error that stopped everything.
     */
    fun recogniseLines(
        tags: List<String>,
        lines: List<List<List<HwrPoint>>>,
        widths: List<Pair<Float, Float>>,
        done: (List<String>?, String?) -> Unit,
    )

    /**
     * Like [recogniseLines], with the reader's best readings of each line, best first (one when it
     * has no others). The default has no others.
     */
    fun recogniseLinesNBest(
        tags: List<String>,
        lines: List<List<List<HwrPoint>>>,
        widths: List<Pair<Float, Float>>,
        done: (List<List<String>>?, String?) -> Unit,
    ) = recogniseLines(tags, lines, widths) { texts, error -> done(texts?.map { listOf(it) }, error) }
}

/**
 * Handwritten text to characters (decision D2 in `docs/decisions-open.md`), through the module
 * "Handwriting to text" when it is installed ([Modules.RECOGNITION]). Everything else (finding
 * lines, structure, numbering) is in the Rust core.
 */
object TextRecognition {
    /** The error given when the module is not installed. */
    const val NOT_INSTALLED = "module not installed"

    /**
     * Languages offered, with the ML Kit tags to try for each (first that exists is used). The
     * plain tags `fr`, `en` and `mg` (Malagasy, Latin script) are in Google's table of base models
     * (developers.google.com/ml-kit/vision/digital-ink-recognition/base-models, checked 2026-12-01);
     * `mg-MG` is not.
     */
    val LANGUAGES = listOf("fr" to listOf("fr"), "en" to listOf("en"), "mg" to listOf("mg"))

    private var reader: HandwritingReader? = null
    private var looked = false

    /** The module's reader, or null when the module is not installed. */
    fun reader(ctx: Context): HandwritingReader? {
        if (!looked) {
            looked = true
            reader = Modules.create(ctx, Modules.RECOGNITION, "app.kahie.recognition.MlKitReader") as? HandwritingReader
        }
        return reader
    }

    fun available(ctx: Context) = reader(ctx) != null

    private fun tags(lang: String) = LANGUAGES.firstOrNull { it.first == lang }?.second.orEmpty()

    fun ensureModel(ctx: Context, lang: String, onDownloadStart: () -> Unit, done: (String?) -> Unit) {
        val r = reader(ctx) ?: return done(NOT_INSTALLED)
        if (tags(lang).isEmpty()) return done("unsupported")
        r.ensureModel(tags(lang), onDownloadStart, done)
    }

    fun recogniseLines(
        ctx: Context,
        lang: String,
        lines: List<List<List<HwrPoint>>>,
        widths: List<Pair<Float, Float>>,
        done: (List<String>?, String?) -> Unit,
    ) {
        val r = reader(ctx) ?: return done(null, NOT_INSTALLED)
        if (tags(lang).isEmpty()) return done(null, "unsupported")
        r.recogniseLines(tags(lang), lines, widths, done)
    }

    /** [recogniseLines] with the best readings of each line (see [HandwritingReader.recogniseLinesNBest]). */
    fun recogniseLinesNBest(
        ctx: Context,
        lang: String,
        lines: List<List<List<HwrPoint>>>,
        widths: List<Pair<Float, Float>>,
        done: (List<List<String>>?, String?) -> Unit,
    ) {
        val r = reader(ctx) ?: return done(null, NOT_INSTALLED)
        if (tags(lang).isEmpty()) return done(null, "unsupported")
        r.recogniseLinesNBest(tags(lang), lines, widths, done)
    }
}
