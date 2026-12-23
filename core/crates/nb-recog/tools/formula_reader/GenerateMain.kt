package app.kahie

import java.io.File

/**
 * Development runner: reads a symbol-samples.json (the app's file) and writes generated formula
 * lines, like the app's "Make and share practice formulas" does.
 *
 *     GenerateMainKt <symbol-samples.json> <out.jsonl> <count> <seed>
 */
private class Json(val s: String) {
    var i = 0
    fun ws() { while (s[i].isWhitespace()) i++ }
    fun value(): Any {
        ws()
        return when (s[i]) {
            '{' -> { i++; val m = LinkedHashMap<String, Any>(); ws()
                while (s[i] != '}') { val k = value() as String; ws(); i++; m[k] = value(); ws(); if (s[i] == ',') i++; ws() }
                i++; m }
            '[' -> { i++; val l = ArrayList<Any>(); ws()
                while (s[i] != ']') { l.add(value()); ws(); if (s[i] == ',') i++; ws() }
                i++; l }
            '"' -> { i++; val b = StringBuilder()
                while (s[i] != '"') { if (s[i] == '\\') i++; b.append(s[i]); i++ }
                i++; b.toString() }
            else -> { val j = i; while (s[i] in "+-.eE0123456789") i++; s.substring(j, i).toDouble() }
        }
    }
}

@Suppress("UNCHECKED_CAST")
fun main(args: Array<String>) {
    val root = Json(File(args[0]).readText()).value() as Map<String, List<List<List<List<Double>>>>>
    val lib: Map<String, List<Sample>> = root.mapValues { (_, samples) -> samples.map { sm -> sm.map { st -> st.map { it[0] to it[1] } } } }
    val lines = SyntheticFormulas.generate(lib, args[2].toInt(), args[3].toLong(), SyntheticFormulas.FIXED)
    File(args[1]).writeText(lines.joinToString("\n", postfix = "\n"))
    println("${lines.size} formulas")
}
