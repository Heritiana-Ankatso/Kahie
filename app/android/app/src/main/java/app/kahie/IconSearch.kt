package app.kahie

import java.text.Normalizer

/**
 * The folder icon library's list and its search, in plain Kotlin (unit-tested on the JVM,
 * `IconSearchTest`); [IconLibrary] loads it from the app's assets.
 *
 * Each icon has a name (`menu_book`), the other names that draw the same glyph (aliases), a
 * category, and words in other languages that should find it (`cahier`, `boky`).
 */
class IconSearch(val icons: List<Icon>) {

    class Icon(
        val name: String,
        val codepoint: Int,
        val category: String,
        val aliases: List<String> = emptyList(),
        val keywords: List<String> = emptyList(),
    ) {
        /** Every word that finds this icon, normalized. */
        internal val words: List<String> =
            (listOf(name) + aliases).flatMap { it.split('_') }.map(::norm) + keywords.map(::norm)
        internal val names: List<String> = (listOf(name) + aliases).map { norm(it.replace('_', ' ')) }
    }

    private val byName: Map<String, Icon> = buildMap {
        for (i in icons) {
            putIfAbsent(i.name, i)
            for (a in i.aliases) putIfAbsent(a, i)
        }
    }

    /** Categories in the order of the list (first appearance), "Other" last. */
    val categories: List<String> = icons.map { it.category }.distinct().sortedBy { it == OTHER }

    fun find(name: String?): Icon? = name?.let { byName[it] }

    /**
     * Icons whose words start with every word of [query] (accents and case ignored), best
     * first: the exact name, then names starting with the query, then the rest, each in list
     * order. A blank query lists the [category] (or everything). [category] limits the result.
     */
    fun search(query: String, category: String? = null): List<Icon> {
        val pool = if (category == null) icons else icons.filter { it.category == category }
        val q = norm(query).split(' ', '_', '-').filter { it.isNotEmpty() }
        if (q.isEmpty()) return pool
        val whole = q.joinToString(" ")
        return pool
            .filter { icon -> q.all { t -> icon.words.any { it.startsWith(t) } } }
            .sortedBy { icon ->
                when {
                    icon.names.any { it == whole } -> 0
                    icon.names.any { it.startsWith(whole) } -> 1
                    icon.words.any { it == whole } -> 2
                    else -> 3
                }
            }
    }

    companion object {
        const val OTHER = "Other"

        /** Lower case, without accents, so "Géométrie" finds "geometrie". */
        fun norm(s: String): String =
            Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").trim()

        /**
         * Builds the library from `icons.tsv` (name, hex codepoint, category per line; names
         * sharing a codepoint become one icon with aliases, the first name kept) and keyword
         * files (`word<TAB>name name…` per line; `#` starts a comment).
         */
        fun parse(tsv: String, keywordFiles: List<String> = emptyList()): IconSearch {
            val extra = HashMap<String, MutableList<String>>()
            for (file in keywordFiles) for (line in file.lineSequence()) {
                if (line.isBlank() || line.startsWith("#")) continue
                val cols = line.split('\t')
                if (cols.size < 2) continue
                for (n in cols[1].split(' ').filter { it.isNotEmpty() }) extra.getOrPut(n) { ArrayList() } += cols[0].trim()
            }
            data class Row(val name: String, val cp: Int, val cat: String)
            val rows = tsv.lineSequence().mapNotNull { line ->
                val c = line.split('\t')
                if (c.size < 3) null else c[1].toIntOrNull(16)?.let { Row(c[0], it, c[2]) }
            }.toList()
            val icons = rows.groupBy { it.cp }.values.map { same ->
                // The name without a number or "_alt" reads best as the main one.
                val main = same.minWith(compareBy<Row>({ r -> r.name.any { it.isDigit() } }, { it.name.length }, { it.name }))
                val all = same.map { it.name }
                Icon(main.name, main.cp, same.firstOrNull { it.cat != OTHER }?.cat ?: main.cat,
                    aliases = all - main.name, keywords = all.flatMap { extra[it].orEmpty() })
            }.sortedBy { it.name }
            return IconSearch(icons)
        }
    }
}
