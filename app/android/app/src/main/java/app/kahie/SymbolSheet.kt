package app.kahie

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The symbol sheet: the writer writes each symbol a few times, in boxes with a baseline, and the
 * samples are kept on this device only. [SyntheticFormulas] composes them into many formulas to
 * train a reader on this writer's own hand. About ten minutes for the whole sheet; it can be
 * done in several sittings.
 */
object SymbolSheet {
    /** How many times each symbol is written. */
    const val REPEATS = 3
    private const val PER_SHEET = 6
    private const val CELL_H = 80
    private const val BASELINE = 0.7f
    private const val FILE = "symbol-samples.json"
    const val EXPORT_NAME = "kahie-synthetic-formulas.jsonl"
    const val GENERATED = 2000

    /** LaTeX token and what to show for it. */
    class Symbol(val tex: String, val shown: String)

    val SYMBOLS: List<Symbol> =
        ('0'..'9').map { Symbol(it.toString(), it.toString()) } +
        ('a'..'z').map { Symbol(it.toString(), it.toString()) } +
        listOf('A', 'B', 'C', 'E', 'F', 'G', 'H', 'M', 'N', 'P', 'Q', 'R', 'Z').map { Symbol(it.toString(), it.toString()) } +
        listOf("alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "theta" to "θ", "lambda" to "λ", "mu" to "μ",
            "pi" to "π", "sigma" to "σ", "phi" to "φ", "omega" to "ω", "Delta" to "Δ")
            .map { (n, s) -> Symbol("\\$n", s) } +
        listOf("+", "-", "=", "<", ">", "(", ")", "[", "]", "|", ",", ".", "!", "/").map { Symbol(it, it) } +
        listOf("pm" to "±", "times" to "×", "cdot" to "·", "sqrt" to "√", "infty" to "∞",
            "in" to "∈", "subset" to "⊂", "to" to "→", "forall" to "∀", "exists" to "∃", "sum" to "∑",
            "int" to "∫", "{" to "{", "}" to "}").map { (n, s) -> Symbol("\\$n", s) }

    private fun file(c: Context) = File(c.filesDir, FILE)

    /** symbol → samples, each a list of strokes with x from the left edge and y from the baseline, in dp. */
    fun load(context: Context): MutableMap<String, MutableList<Sample>> {
        val out = LinkedHashMap<String, MutableList<Sample>>()
        runCatching {
            val o = JSONObject(file(context).readText())
            for (k in o.keys()) {
                val list = ArrayList<Sample>()
                val a = o.getJSONArray(k)
                for (i in 0 until a.length()) list.add(sampleOf(a.getJSONArray(i)))
                out[k] = list
            }
        }
        return out
    }

    private fun sampleOf(a: JSONArray): Sample = (0 until a.length()).map { s ->
        val st = a.getJSONArray(s)
        (0 until st.length()).map { p -> st.getJSONArray(p).let { it.getDouble(0) to it.getDouble(1) } }
    }

    fun save(context: Context, data: Map<String, List<Sample>>) {
        val o = JSONObject()
        for ((k, v) in data) {
            if (v.isEmpty()) continue
            o.put(k, JSONArray().apply {
                v.forEach { sample ->
                    put(JSONArray().apply {
                        sample.forEach { st -> put(JSONArray().apply { st.forEach { (x, y) -> put(JSONArray().put(round1(x)).put(round1(y))) } }) }
                    })
                }
            })
        }
        runCatching { file(context).writeText(o.toString()) }
    }

    private fun round1(v: Double) = Math.round(v * 10) / 10.0

    /** Symbols with at least one sample. */
    fun done(data: Map<String, List<*>>): Int = SYMBOLS.count { !data[it.tex].isNullOrEmpty() }

    /** Shifts a pad's strokes so y is from the baseline and x from the sample's left edge. */
    fun normalise(strokes: List<List<Pair<Double, Double>>>, baseline: Double): Sample {
        val left = strokes.minOfOrNull { st -> st.minOf { it.first } } ?: 0.0
        return strokes.map { st -> st.map { (x, y) -> x - left to y - baseline } }
    }

    /** Writes the generated formulas and offers them in the share sheet; false when there are no samples. */
    fun export(activity: Activity, data: Map<String, List<Sample>>): Boolean {
        val lines = SyntheticFormulas.generate(data, GENERATED, System.nanoTime(), SyntheticFormulas.FIXED)
        if (lines.isEmpty()) return false
        val out = File(ShareProvider.dir(activity), EXPORT_NAME)
        out.writeText(lines.joinToString("\n", postfix = "\n"))
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/json")
            .putExtra(Intent.EXTRA_STREAM, ShareProvider.uriFor(out))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(Intent.createChooser(send, activity.getString(R.string.symbols_generate)))
        return true
    }

    fun show(activity: Activity) {
        val dp = activity.resources.displayMetrics.density
        val data = load(activity)
        var sheet = 0
        val sheets = (SYMBOLS.size + PER_SHEET - 1) / PER_SHEET
        val dialog = Dialog(activity, android.R.style.Theme_DeviceDefault_Light_NoActionBar)
        val title = TextView(activity).apply { gravity = Gravity.CENTER; textSize = 16f }
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply { addView(body) }
        val pads = ArrayList<Pair<Symbol, List<HandwritingPad>>>()

        fun store() {
            for ((sym, cells) in pads) {
                val samples = cells.filter { it.strokes.isNotEmpty() }.map { normalise(it.strokes, it.baselineDp()) }
                if (samples.isEmpty()) data.remove(sym.tex) else data[sym.tex] = samples.toMutableList()
            }
            save(activity, data)
        }

        fun fill() {
            body.removeAllViews()
            pads.clear()
            val from = sheet * PER_SHEET
            for (sym in SYMBOLS.subList(from, minOf(SYMBOLS.size, from + PER_SHEET))) {
                val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                row.addView(TextView(activity).apply { text = sym.shown; textSize = 24f; gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams((56 * dp).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT))
                val cells = (0 until REPEATS).map { i ->
                    HandwritingPad(activity, BASELINE).also { pad ->
                        row.addView(pad, LinearLayout.LayoutParams(0, (CELL_H * dp).toInt(), 1f).apply { setMargins((3 * dp).toInt(), (3 * dp).toInt(), (3 * dp).toInt(), (3 * dp).toInt()) })
                        pad.post { data[sym.tex]?.getOrNull(i)?.let { s -> pad.setStrokes(s.map { st -> st.map { (x, y) -> (x + 8) to (y + pad.baselineDp()) } }) } }
                    }
                }
                pads.add(sym to cells)
                body.addView(row)
            }
            title.text = activity.getString(R.string.symbols_title, sheet + 1, sheets, done(data))
            scroll.scrollTo(0, 0)
        }

        fun button(label: Int, f: () -> Unit) = Button(activity).apply { text = activity.getString(label); setOnClickListener { f() } }
        val nav = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(button(R.string.symbols_back) { store(); if (sheet > 0) { sheet--; fill() } }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(button(R.string.symbols_next) { store(); if (sheet < sheets - 1) { sheet++; fill() } }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        val actions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(button(R.string.symbols_generate) {
                store()
                if (!export(activity, data)) Toast.makeText(activity, R.string.symbols_none, Toast.LENGTH_LONG).show()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(button(R.string.practice_done) { store(); dialog.dismiss() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding((8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
            addView(title)
            addView(TextView(activity).apply { text = activity.getString(R.string.symbols_intro); gravity = Gravity.CENTER })
            addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(nav)
            addView(actions)
        }
        dialog.setContentView(root)
        dialog.setOnCancelListener { store() }
        fill()
        dialog.show()
    }
}
