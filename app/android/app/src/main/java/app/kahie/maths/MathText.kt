package app.kahie.maths

/**
 * Cursor editing of a LaTeX formula, without Android: what the maths editor's keys do to the
 * text. Empty groups `{}` (and `[]`, a root's index) are the slots of a structure; the cursor
 * jumps between them, backspace never leaves an unbalanced brace, and the preview shows the
 * slots as grey boxes and the cursor as a red bar.
 */
object MathText {
    /** Text with a selection (start == end: a cursor). */
    data class Edit(val text: String, val start: Int, val end: Int = start)

    /**
     * Insert `template` at the cursor. With a selection and `wrap`, the selection goes into the
     * template's first slot (select `x+1`, tap a fraction: `\frac{x+1}{}`); without `wrap`, it is
     * kept and the template goes after it (a power after the selected base). The cursor lands in
     * the next empty slot of what was inserted, or after it.
     */
    fun insert(text: String, start: Int, end: Int, template: String, wrap: Boolean = true): Edit {
        val a = minOf(start, end).coerceIn(0, text.length)
        val b = maxOf(start, end).coerceIn(0, text.length)
        val selected = text.substring(a, b)
        var piece = template
        val firstSlot = slotIn(template, 0)
        if (selected.isNotEmpty() && wrap && firstSlot != null) {
            piece = template.substring(0, firstSlot) + selected + template.substring(firstSlot)
        } else if (selected.isNotEmpty()) {
            piece = selected + template
        }
        // A control word followed by a letter needs a space: "\pi" then "x" is "\pi x", not "\pix".
        val before = text.substring(0, a)
        if (endsWithControlWord(before) && piece.firstOrNull()?.isLetter() == true) {
            piece = " $piece"
        }
        val out = before + piece + text.substring(b)
        val searchFrom = if (selected.isNotEmpty() && (!wrap || firstSlot == null)) a + piece.length - template.length else a
        val slot = slotIn(out, searchFrom)?.takeIf { it <= a + piece.length }
        val cursor = slot ?: (a + piece.length)
        return Edit(out, cursor)
    }

    /** Cursor position inside the first empty slot (`{}` or `[]`) at or after `from`, if any. */
    private fun slotIn(s: String, from: Int): Int? {
        var i = from.coerceAtLeast(0)
        while (i + 1 < s.length) {
            if ((s[i] == '{' && s[i + 1] == '}') || (s[i] == '[' && s[i + 1] == ']')) {
                if (!escaped(s, i)) return i + 1
            }
            i++
        }
        return null
    }

    private fun escaped(s: String, i: Int): Boolean {
        var n = 0
        var k = i - 1
        while (k >= 0 && s[k] == '\\') { n++; k-- }
        return n % 2 == 1
    }

    /** The next empty slot after the cursor, wrapping to the first; null when there is none. */
    fun nextSlot(text: String, cursor: Int): Int? =
        slotIn(text, cursor) ?: slotIn(text, 0)?.takeIf { it != cursor }

    /** The previous empty slot before the cursor, wrapping to the last; null when there is none. */
    fun prevSlot(text: String, cursor: Int): Int? {
        val all = generateSequence(slotIn(text, 0)) { slotIn(text, it + 1) }.toList()
        return all.lastOrNull { it < cursor } ?: all.lastOrNull()?.takeIf { it != cursor }
    }

    /** One step left, over a whole command (`\alpha`) at once. */
    fun left(text: String, cursor: Int): Int {
        val c = cursor.coerceIn(0, text.length)
        if (c == 0) return 0
        val start = controlWordStart(text, c)
        return start ?: (c - 1)
    }

    /** One step right, over a whole command at once. */
    fun right(text: String, cursor: Int): Int {
        val c = cursor.coerceIn(0, text.length)
        if (c >= text.length) return text.length
        if (text[c] == '\\' && c + 1 < text.length && text[c + 1].isLetter()) {
            var j = c + 1
            while (j < text.length && text[j].isLetter()) j++
            return j
        }
        return c + 1
    }

    /**
     * Backspace: deletes the selection, else the command or character before the cursor. Braces
     * stay balanced: before a `}` the cursor steps into the group, after a `{` it steps out, and a
     * structure whose slots are all empty goes at once.
     */
    fun backspace(text: String, start: Int, end: Int): Edit {
        val a = minOf(start, end).coerceIn(0, text.length)
        val b = maxOf(start, end).coerceIn(0, text.length)
        if (a != b) return Edit(text.removeRange(a, b), a)
        if (a == 0) return Edit(text, 0)
        val prev = text[a - 1]
        if ((prev == '{' || prev == '[') && !escaped(text, a - 1)) {
            val close = if (prev == '{') '}' else ']'
            if (a < text.length && text[a] == close) {
                structureAround(text, a - 1)?.let { (s, e) ->
                    if (allSlotsEmpty(text.substring(s, e))) {
                        return Edit(text.removeRange(s, e), s)
                    }
                }
            }
            return Edit(text, a - 1)
        }
        if ((prev == '}' || prev == ']') && !escaped(text, a - 1)) {
            // A group that is closed: step inside it rather than break it.
            return Edit(text, a - 1)
        }
        // A command, with the space typed after it.
        var c = a
        if (prev == ' ' && controlWordStart(text, a - 1) != null) c = a - 1
        controlWordStart(text, c)?.let { s -> return Edit(text.removeRange(s, a), s) }
        // An escaped character (\{, \%, \,): both characters.
        if (a >= 2 && text[a - 2] == '\\' && !text[a - 1].isLetter() && !escaped(text, a - 2)) {
            return Edit(text.removeRange(a - 2, a), a - 2)
        }
        return Edit(text.removeRange(a - 1, a), a - 1)
    }

    /** Start of the control word (`\name`) that ends at `at`, if one does. */
    private fun controlWordStart(s: String, at: Int): Int? {
        var i = at
        while (i > 0 && s[i - 1].isLetter()) i--
        if (i == at || i == 0 || s[i - 1] != '\\' || escaped(s, i - 1)) return null
        return i - 1
    }

    private fun endsWithControlWord(s: String): Boolean = controlWordStart(s, s.length) != null

    /** Index of the brace that closes the group opened at `open`, or -1. */
    private fun matching(s: String, open: Int): Int {
        val o = s[open]
        val c = if (o == '{') '}' else ']'
        var depth = 0
        var i = open
        while (i < s.length) {
            if (!escaped(s, i)) {
                if (s[i] == o) depth++ else if (s[i] == c) { depth--; if (depth == 0) return i }
            }
            i++
        }
        return -1
    }

    /** Index of the brace that opens the group closed at `close`, or -1. */
    private fun matchingBack(s: String, close: Int): Int {
        val c = s[close]
        val o = if (c == '}') '{' else '['
        var depth = 0
        var i = close
        while (i >= 0) {
            if (!escaped(s, i)) {
                if (s[i] == c) depth++ else if (s[i] == o) { depth--; if (depth == 0) return i }
            }
            i--
        }
        return -1
    }

    /**
     * The structure whose group opens at `open`: the command before its groups (`\frac`,
     * `\sqrt`, `^`, `_`, `\int_{}^{}`), and every group of it. Null when the group stands alone.
     */
    private fun structureAround(s: String, open: Int): Pair<Int, Int>? {
        var start = open
        while (true) {
            val p = start - 1
            if (p >= 0 && (s[p] == '}' || s[p] == ']') && !escaped(s, p)) {
                val m = matchingBack(s, p)
                if (m < 0) return null
                start = m
                continue
            }
            if (p >= 0 && (s[p] == '^' || s[p] == '_')) { start = p; continue }
            break
        }
        controlWordStart(s, start)?.let { start = it }
        var end = matching(s, open)
        if (end < 0) return null
        end++
        while (end < s.length && (s[end] == '{' || s[end] == '[' || s[end] == '^' || s[end] == '_')) {
            if (s[end] == '^' || s[end] == '_') { end++; continue }
            val m = matching(s, end)
            if (m < 0) break
            end = m + 1
        }
        val piece = s.substring(start, end)
        // A bare group "{}" with nothing before it is not a structure.
        if (!piece.startsWith("\\") && !piece.startsWith("^") && !piece.startsWith("_")) return null
        return start to end
    }

    private fun allSlotsEmpty(piece: String): Boolean {
        val inside = StringBuilder()
        var depth = 0
        for ((i, ch) in piece.withIndex()) {
            val esc = escaped(piece, i)
            if (!esc && (ch == '{' || ch == '[')) { depth++; continue }
            if (!esc && (ch == '}' || ch == ']')) { depth--; continue }
            if (depth > 0 && !ch.isWhitespace()) inside.append(ch)
        }
        return inside.isEmpty()
    }

    // ---------- preview ----------

    /** LaTeX of the red cursor bar shown in the preview. */
    const val CARET = "{\\color{#E0453A}{\\vert}}"
    /** LaTeX of an empty slot in the preview. */
    const val SLOT = "{\\color{#9AA0A6}{\\square}}"

    /**
     * What the preview renders: empty slots as grey boxes and, when `cursor` is given and can
     * show there without changing the formula's meaning, the cursor as a red bar.
     */
    fun preview(text: String, cursor: Int?): String {
        val c = cursor?.takeIf { it in 0..text.length && caretFits(text, it) }
        if (text.isBlank()) return if (c != null) CARET else SLOT
        val out = StringBuilder()
        var i = 0
        while (i <= text.length) {
            if (i == c && !(i > 0 && i < text.length && isSlotAt(text, i - 1))) out.append(CARET)
            if (i == text.length) break
            if (isSlotAt(text, i)) {
                val open = text[i]
                val close = text[i + 1]
                out.append(open).append(if (c == i + 1) CARET else SLOT).append(close)
                i += 2
                continue
            }
            out.append(text[i])
            i++
        }
        return out.toString()
    }

    private fun isSlotAt(s: String, i: Int): Boolean =
        i + 1 < s.length && ((s[i] == '{' && s[i + 1] == '}') || (s[i] == '[' && s[i + 1] == ']')) && !escaped(s, i) &&
            !(s[i] == '{' && i >= 5 && s.startsWith("\\text", i - 5))

    /** Whether a cursor bar at `at` leaves the formula's structure as it is. */
    private fun caretFits(s: String, at: Int): Boolean {
        if (at > 0 && at < s.length && isSlotAt(s, at - 1)) return true // inside an empty slot
        val next = s.getOrNull(at)
        val prev = s.getOrNull(at - 1)
        if (next == '{' || next == '[') return false // between a command and its arguments
        if (prev == '^' || prev == '_' || prev == '&') return prev == '&' // a script's argument; & is fine
        if (prev == '\\') return false
        // Inside a command name.
        if (prev?.isLetter() == true && next?.isLetter() == true && controlWordStart(s, at) != null) return false
        val word = controlWordStart(s, at)?.let { s.substring(it, at) }
        if (word == "\\left" || word == "\\right" || word.orEmpty().startsWith("\\big") || word.orEmpty().startsWith("\\Big")) return false
        // Inside an environment's name: \begin{pmat|rix}.
        val lastBegin = maxOf(s.lastIndexOf("\\begin{", at - 1), s.lastIndexOf("\\end{", at - 1))
        if (lastBegin >= 0 && s.indexOf('}', lastBegin) >= at) return false
        // Inside \text{…}, where the bar would show as its own source.
        val lastText = s.lastIndexOf("\\text{", at - 1)
        if (lastText >= 0 && matching(s, lastText + 5).let { it < 0 || it >= at }) return false
        return true
    }
}
