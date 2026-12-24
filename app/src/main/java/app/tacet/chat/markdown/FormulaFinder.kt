package app.tacet.chat.markdown

/** Longer formulas stay plain text. The limit also keeps marks without an end from slowing the parser down. */
private const val MAX_FORMULA_LENGTH = 5000
private const val MAX_FORMULA_LINES = 100

private val ENVIRONMENTS = setOf(
    "equation", "align", "aligned", "alignat", "alignedat", "gather", "gathered", "multline", "split", "eqnarray", "cases",
    "matrix", "pmatrix", "bmatrix", "Bmatrix", "vmatrix", "Vmatrix", "array", "displaymath", "math",
)

/** Between these, a word of two letters or more is a sign of ordinary text, as in "$5 or 10$". */
private val PLAIN_WORD = Regex("(^|\\s)\\p{L}{2,}(\\s|$)")

/**
 * Returns the position after the formula that starts at [start] inside a line of text, or null when there is none.
 * A formula is marked by `$...$`, `$$...$$`, `\(...\)` or `\[...\]`.
 */
internal fun formulaEnd(text: String, start: Int, to: Int = text.length): Int? {
    val limit = minOf(to, start + MAX_FORMULA_LENGTH)
    return when {
        text.startsWith("\\(", start) -> endOf(text, "\\)", start + 2, limit)
        text.startsWith("\\[", start) -> endOf(text, "\\]", start + 2, limit)
        text.startsWith("$$", start) -> endOf(text, "$$", start + 2, limit)
        text[start] == '$' -> endOfDollars(text, start, limit)
        else -> null
    }
}

/** A formula inside a line, without the marks around it. */
internal fun withoutMarks(formula: String): String {
    val length = if (formula.startsWith("$") && !formula.startsWith("$$")) 1 else 2
    return formula.substring(length, formula.length - length).trim()
}

/** Finds [mark], but not when its first letter is taken by the backslash before it. */
private fun endOf(text: String, mark: String, from: Int, limit: Int): Int? {
    var i = from
    while (i + mark.length <= limit) {
        if (text.startsWith(mark, i)) return (i + mark.length).takeIf { text.substring(from, i).isNotBlank() }
        i += if (text[i] == '\\') 2 else 1
    }
    return null
}

/** Dollar signs are mostly prices, so this has to look like a formula. */
private fun endOfDollars(text: String, start: Int, limit: Int): Int? {
    if (start > 0 && (text[start - 1].isLetterOrDigit() || text[start - 1] == '$')) return null
    var end = start + 1
    while (end < limit && text[end] != '$') end += if (text[end] == '\\') 2 else 1
    if (end >= limit || end == start + 1) return null
    if (text[start + 1].isWhitespace() || text[end - 1].isWhitespace()) return null
    if (text.getOrNull(end + 1)?.let { it.isLetterOrDigit() || it == '$' } == true) return null
    val content = text.substring(start + 1, end)
    if (content.none { it in "\\^_=" } && PLAIN_WORD.containsMatchIn(content)) return null
    return end + 1
}

/** A formula that begins at the first of [lines] and has its lines for itself. */
internal class FormulaLines(val tex: String, val count: Int)

/** Returns null when the first of [lines] does not start such a formula. */
internal fun formulaLines(lines: List<String>): FormulaLines? {
    val first = lines.first().trim()
    val environment = if (first.startsWith("\\begin{")) first.substring(7).substringBefore('}') else null
    val (open, close) = when {
        first.startsWith("$$") -> "$$" to "$$"
        first.startsWith("\\[") -> "\\[" to "\\]"
        environment != null && environment.trimEnd('*') in ENVIRONMENTS -> "" to "\\end{$environment}"
        else -> return null
    }
    val isAlone = first == open || environment != null
    val tex = StringBuilder()
    for ((i, line) in lines.withIndex()) {
        val part = if (i == 0) first.substring(open.length) else line.trim()
        if (i >= MAX_FORMULA_LINES || tex.length + part.length > MAX_FORMULA_LENGTH) return null
        if (part.isEmpty() && !isAlone) return null
        val end = part.indexOf(close)
        if (end >= 0) {
            // With more text behind it, the formula belongs into a sentence.
            if (part.substring(end + close.length).any { it !in ".,; " }) return null
            tex.append(part, 0, if (environment == null) end else end + close.length)
            return tex.trim().takeIf { it.isNotEmpty() }?.let { FormulaLines(it.toString(), i + 1) }
        }
        tex.append(part).append('\n')
    }
    // Without an end, it is a formula only while the reply still arrives.
    val looksRight = isAlone || close == "\\]" || tex.any { it in "\\^_=" }
    return if (looksRight) FormulaLines(tex.trim().toString(), lines.size) else null
}
