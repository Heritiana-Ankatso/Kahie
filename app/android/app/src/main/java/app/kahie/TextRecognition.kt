package app.kahie

import android.app.Activity
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.Ink
import com.google.mlkit.vision.digitalink.RecognitionContext
import com.google.mlkit.vision.digitalink.WritingArea
import uniffi.nb_ffi.HwrPoint

/**
 * Handwritten text to characters, with ML Kit Digital Ink Recognition (on device; the language
 * model is downloaded once, then works offline). Decision D2 in `docs/decisions-open.md`.
 * Everything else (finding lines, structure, numbering) is in the Rust core.
 */
object TextRecognition {
    /**
     * Languages offered, with the ML Kit tags to try for each (first that exists is used). The
     * plain tags `fr`, `en` and `mg` (Malagasy, Latin script) are in Google's table of base models
     * (developers.google.com/ml-kit/vision/digital-ink-recognition/base-models, checked 2026-12-01);
     * `mg-MG` is not.
     */
    val LANGUAGES = listOf("fr" to listOf("fr"), "en" to listOf("en"), "mg" to listOf("mg"))

    private fun model(lang: String): DigitalInkRecognitionModel? {
        val tags = LANGUAGES.firstOrNull { it.first == lang }?.second ?: return null
        for (tag in tags) {
            val id = runCatching { DigitalInkRecognitionModelIdentifier.fromLanguageTag(tag) }.getOrNull() ?: continue
            return DigitalInkRecognitionModel.builder(id).build()
        }
        return null
    }

    /** Makes sure the language model is on the device (downloads it once). `done(null)` = ready, else the error. */
    fun ensureModel(lang: String, onDownloadStart: () -> Unit, done: (String?) -> Unit) {
        // ML Kit needs Google Play services: without them these calls can throw, not just fail.
        try {
            val m = model(lang) ?: return done("unsupported")
            val mgr = RemoteModelManager.getInstance()
            mgr.isModelDownloaded(m).addOnSuccessListener { have ->
                if (have) return@addOnSuccessListener done(null)
                onDownloadStart()
                mgr.download(m, DownloadConditions.Builder().build())
                    .addOnSuccessListener { done(null) }
                    .addOnFailureListener { done(it.message ?: "download failed") }
            }.addOnFailureListener { done(it.message ?: "model check failed") }
        } catch (e: Exception) {
            done(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun ink(strokes: List<List<HwrPoint>>): Ink {
        val b = Ink.builder()
        var t = 0L
        for (s in strokes) {
            val sb = Ink.Stroke.builder()
            for (p in s) { sb.addPoint(Ink.Point.create(p.x.toFloat(), p.y.toFloat(), t)); t += 8 }
            b.addStroke(sb.build())
            t += 250 // pause between strokes
        }
        return b.build()
    }

    /**
     * Reads each line (a list of strokes) in turn; `done` gets one string per line (empty when a
     * line could not be read) or the error that stopped everything.
     */
    fun recogniseLines(
        lang: String,
        lines: List<List<List<HwrPoint>>>,
        widths: List<Pair<Float, Float>>,
        done: (List<String>?, String?) -> Unit,
    ) {
        val m = model(lang) ?: return done(null, "unsupported")
        val rec: DigitalInkRecognizer = try {
            DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(m).build())
        } catch (e: Exception) {
            return done(null, e.message ?: e.javaClass.simpleName)
        }
        val out = ArrayList<String>()
        fun next(i: Int) {
            if (i >= lines.size) { rec.close(); return done(out, null) }
            try {
                // ML Kit requires the text before the ink (none here), as well as the writing area.
                val ctx = RecognitionContext.builder()
                    .setPreContext("")
                    .setWritingArea(WritingArea(widths[i].first, widths[i].second))
                    .build()
                val task: Task<com.google.mlkit.vision.digitalink.RecognitionResult> = rec.recognize(ink(lines[i]), ctx)
                task.addOnSuccessListener { r ->
                    out.add(r.candidates.firstOrNull()?.text.orEmpty())
                    next(i + 1)
                }.addOnFailureListener { e -> rec.close(); done(null, e.message ?: "recognition failed") }
            } catch (e: Exception) {
                // Never let a recogniser error take the app down.
                runCatching { rec.close() }
                done(null, e.message ?: e.javaClass.simpleName)
            }
        }
        next(0)
    }
}
