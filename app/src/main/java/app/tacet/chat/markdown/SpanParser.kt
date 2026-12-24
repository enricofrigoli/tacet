package app.tacet.chat.markdown

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Longer addresses stay plain text. The limit also keeps broken links from slowing the parser down. */
private const val MAX_LINK_LENGTH = 2000

private const val BOLD = 0
private const val ITALIC = 1
private const val STRUCK = 2

private val ENTITIES = mapOf(
    "&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&#39;" to "'", "&nbsp;" to "\u00A0",
)
private val LINE_BREAKS = listOf("<br>", "<br/>", "<br />")

/** Finds bold, italic, struck and code text and links inside one paragraph, heading or table cell. */
internal fun parseSpans(text: String): List<Span> = SpanParser(text).parse()

private class SpanParser(private val text: String) {

    /** Either finished text, or a run of `*`, `_` or `~` that may turn out to be formatting. */
    private sealed interface Piece
    private class Words(val span: Span) : Piece
    private class Marks(
        val mark: Char,
        val length: Int,
        val canOpen: Boolean,
        val canClose: Boolean,
        val link: String?,
    ) : Piece {
        /** The marks that are not used as formatting. They are shown as text. */
        var unused = length
        val opens = IntArray(3)
        val closes = IntArray(3)
        var previous: Marks? = null
        var next: Marks? = null
    }

    private class Target(val address: String, val end: Int)

    private val pieces = mutableListOf<Piece>()
    private val plain = StringBuilder()

    /** Start of each code span, with the position of the backticks that end it. */
    private val codeEnds = HashMap<Int, Int>()

    /** Start of each formula, with the position after it. */
    private val formulaEnds = HashMap<Int, Int>()

    /** Position of each `[`, with the `]` that belongs to it. */
    private val bracketEnds = HashMap<Int, Int>()

    fun parse(): List<Span> {
        findPairs()
        scan(0, text.length, link = null)
        matchMarks()
        return spans()
    }

    /** Pairs are found once up front. Searching again at every bracket would take too long on odd input. */
    private fun findPairs() {
        val openBrackets = ArrayDeque<Int>()
        val unclosedLengths = HashSet<Int>()
        var i = 0
        while (i < text.length) {
            val formulaEnd = if (text[i] in "$\\") formulaEnd(text, i) else null
            if (formulaEnd != null) {
                formulaEnds[i] = formulaEnd
                i = formulaEnd
                continue
            }
            when (text[i]) {
                '\\' -> i++
                '[' -> openBrackets.addLast(i)
                ']' -> openBrackets.removeLastOrNull()?.let { bracketEnds[it] = i }
                '`' -> {
                    val length = runLength(i, text.length)
                    val end = if (length in unclosedLengths) null else findBackticks(i + length, length)
                    if (end == null) unclosedLengths += length else codeEnds[i] = end
                    i = (end ?: i) + length - 1
                }
            }
            i++
        }
    }

    private fun findBackticks(from: Int, length: Int): Int? {
        var i = text.indexOf('`', from)
        while (i >= 0) {
            val found = runLength(i, text.length)
            if (found == length) return i
            i = text.indexOf('`', i + found)
        }
        return null
    }

    private fun runLength(from: Int, to: Int): Int {
        var end = from
        while (end < to && text[end] == text[from]) end++
        return end - from
    }

    /** Splits a part of the text into pieces. [link] is set for the text inside a link. */
    private fun scan(from: Int, to: Int, link: String?) {
        var i = from
        while (i < to) {
            i = when (text[i]) {
                '\\' -> readFormula(i, to, link) ?: readEscape(i, to)
                '$' -> readFormula(i, to, link)
                '`' -> readCode(i, to, link)
                '*', '_', '~' -> readMarks(i, to, link)
                '!' -> readImage(i, to, link)
                '[' -> readLink(i, to, link)
                '<' -> readAngle(i, to, link)
                '&' -> readEntity(i)
                'h' -> readBareLink(i, to, link)
                else -> null
            } ?: run {
                plain.append(text[i])
                i + 1
            }
        }
        flush(link)
    }

    private fun flush(link: String?) {
        if (plain.isNotEmpty()) pieces += Words(Span(plain.toString(), link = link))
        plain.clear()
    }

    // Each of these returns the position after what it has read, or null when there is nothing special.

    private fun readFormula(i: Int, to: Int, link: String?): Int? {
        val end = formulaEnds[i]?.takeIf { it <= to } ?: return null
        flush(link)
        pieces += Words(Span(text.substring(i, end), isFormula = true, link = link))
        return end
    }

    private fun readEscape(i: Int, to: Int): Int? {
        val next = if (i + 1 < to) text[i + 1] else return null
        if (next == '\n') return i + 1
        if (next.code > 126 || next.isLetterOrDigit() || next.isWhitespace()) return null
        plain.append(next)
        return i + 2
    }

    private fun readCode(i: Int, to: Int, link: String?): Int {
        val length = runLength(i, to)
        val end = codeEnds[i]
        if (end == null || end + length > to) {
            plain.append(text, i, i + length)
            return i + length
        }
        val code = text.substring(i + length, end).replace('\n', ' ')
        // One space on both sides is only there to allow backticks at the edges.
        val isPadded = code.length > 2 && code.first() == ' ' && code.last() == ' ' && code.isNotBlank()
        flush(link)
        pieces += Words(Span(if (isPadded) code.substring(1, code.length - 1) else code, isCode = true, link = link))
        return end + length
    }

    private fun readMarks(i: Int, to: Int, link: String?): Int {
        val mark = text[i]
        val length = runLength(i, to)
        val end = i + length
        if (mark == '~' && length != 2) {
            plain.append(text, i, end)
            return end
        }
        val before = text.getOrElse(i - 1) { ' ' }
        val after = text.getOrElse(end) { ' ' }
        val touchesNext = !after.isWhitespace() && (!after.isSymbol() || before.isWhitespace() || before.isSymbol())
        val touchesLast = !before.isWhitespace() && (!before.isSymbol() || after.isWhitespace() || after.isSymbol())
        // Underscores inside a word, as in snake_case, are not formatting.
        val isUnderscore = mark == '_'
        flush(link)
        pieces += Marks(
            mark = mark,
            length = length,
            canOpen = touchesNext && (!isUnderscore || !touchesLast || before.isSymbol()),
            canClose = touchesLast && (!isUnderscore || !touchesNext || after.isSymbol()),
            link = link,
        )
        return end
    }

    private fun Char.isSymbol() = !isLetterOrDigit() && !isWhitespace()

    private fun readImage(i: Int, to: Int, link: String?): Int? {
        val textEnd = bracketEnds[i + 1]?.takeIf { it < to } ?: return null
        val target = targetAt(textEnd + 1, to) ?: return null
        flush(link)
        val description = text.substring(i + 2, textEnd)
        pieces += Words(Span(description, isImage = true, link = link ?: target.address))
        return target.end
    }

    private fun readLink(i: Int, to: Int, link: String?): Int? {
        if (link != null) return null
        val textEnd = bracketEnds[i]?.takeIf { it < to && it > i + 1 } ?: return null
        val target = targetAt(textEnd + 1, to) ?: return null
        flush(null)
        scan(i + 1, textEnd, target.address)
        return target.end
    }

    /** Reads `(address)` or `(address "title")`. */
    private fun targetAt(open: Int, to: Int): Target? {
        if (open >= to || text[open] != '(') return null
        val limit = minOf(to, open + MAX_LINK_LENGTH)
        var depth = 0
        var i = open + 1
        while (i < limit && !text[i].isWhitespace() && (text[i] != ')' || depth > 0)) {
            if (text[i] == '(') depth++
            if (text[i] == ')') depth--
            i++
        }
        val address = webAddress(text.substring(open + 1, i).removeSurrounding("<", ">")) ?: return null
        while (i < limit && text[i].isWhitespace()) i++
        if (i < limit && text[i] in "\"'") {
            val quote = text[i]
            i++
            while (i < limit && text[i] != quote) i++
            i++
            while (i < limit && text[i].isWhitespace()) i++
        }
        return if (i < limit && text[i] == ')') Target(address, i + 1) else null
    }

    private fun readAngle(i: Int, to: Int, link: String?): Int? {
        LINE_BREAKS.firstOrNull { text.startsWith(it, i, ignoreCase = true) }?.let {
            plain.append('\n')
            return i + it.length
        }
        if (link != null || !text.startsWith("<http", i)) return null
        val limit = minOf(to, i + MAX_LINK_LENGTH)
        var end = i + 1
        while (end < limit && text[end] != '>' && !text[end].isWhitespace()) end++
        if (end >= limit || text[end] != '>') return null
        val shown = text.substring(i + 1, end)
        val address = webAddress(shown) ?: return null
        flush(null)
        pieces += Words(Span(shown, link = address))
        return end + 1
    }

    private fun readEntity(i: Int): Int? {
        val (entity, char) = ENTITIES.entries.firstOrNull { text.startsWith(it.key, i) } ?: return null
        plain.append(char)
        return i + entity.length
    }

    private fun readBareLink(i: Int, to: Int, link: String?): Int? {
        if (link != null || (i > 0 && text[i - 1].isLetterOrDigit())) return null
        if (!text.startsWith("https://", i) && !text.startsWith("http://", i)) return null
        val limit = minOf(to, i + MAX_LINK_LENGTH)
        var end = i
        while (end < limit && !text[end].isWhitespace() && text[end] !in "<>\"`|") end++
        if (end == limit && limit < to) return null
        // Punctuation after an address belongs to the sentence, and so does a bracket that opened before it.
        var extraBrackets = (i until end).count { text[it] == ')' } - (i until end).count { text[it] == '(' }
        while (end > i && (text[end - 1] in ".,:;!?'*_~]" || (text[end - 1] == ')' && extraBrackets > 0))) {
            if (text[end - 1] == ')') extraBrackets--
            end--
        }
        val shown = text.substring(i, end)
        val address = webAddress(shown) ?: return null
        flush(null)
        pieces += Words(Span(shown, link = address))
        return end
    }

    /**
     * Returns the address the way the browser gets it, or null when it is not a web address.
     *
     * Unusual letters come out encoded, so an address cannot be made to look like another one.
     */
    private fun webAddress(address: String): String? = address.toHttpUrlOrNull()?.toString()

    /** Decides which marks are formatting. This is the algorithm from the CommonMark specification. */
    private fun matchMarks() {
        val all = pieces.filterIsInstance<Marks>()
        all.zipWithNext { a, b ->
            a.next = b
            b.previous = a
        }
        // Where the search for a partner may stop, because it found nothing further back the last time.
        val searched = HashMap<Triple<Char, Boolean, Int>, Marks?>()
        var closer = all.firstOrNull()
        while (closer != null) {
            val following = closer.next
            if (!closer.canClose) {
                closer = following
                continue
            }
            val kind = Triple(closer.mark, closer.canOpen, closer.length % 3)
            val stop = searched[kind]
            var opener = closer.previous
            while (opener != null && opener !== stop && !fit(opener, closer)) opener = opener.previous
            if (opener == null || opener === stop) {
                searched[kind] = closer.previous
                if (!closer.canOpen) unlink(closer)
                closer = following
                continue
            }
            val size = if (opener.unused >= 2 && closer.unused >= 2) 2 else 1
            val look = if (closer.mark == '~') STRUCK else if (size == 2) BOLD else ITALIC
            opener.opens[look]++
            closer.closes[look]++
            opener.unused -= size
            closer.unused -= size
            // Marks in between can no longer pair up with anything outside.
            opener.next = closer
            closer.previous = opener
            if (opener.unused == 0) unlink(opener)
            if (closer.unused == 0) {
                unlink(closer)
                closer = following
            }
        }
    }

    private fun fit(opener: Marks, closer: Marks): Boolean {
        if (opener.mark != closer.mark || !opener.canOpen) return false
        val isAmbiguous = opener.canClose || closer.canOpen
        return !isAmbiguous || (opener.length + closer.length) % 3 != 0 || opener.length % 3 == 0
    }

    private fun unlink(marks: Marks) {
        marks.previous?.next = marks.next
        marks.next?.previous = marks.previous
    }

    private fun spans(): List<Span> {
        val spans = mutableListOf<Span>()
        val depth = IntArray(3)
        fun add(span: Span) {
            val styled = span.copy(isBold = depth[BOLD] > 0, isItalic = depth[ITALIC] > 0, isStruck = depth[STRUCK] > 0)
            spans += styled
        }
        for (piece in pieces) {
            when (piece) {
                is Words -> add(piece.span)
                is Marks -> {
                    for (look in depth.indices) depth[look] -= piece.closes[look]
                    if (piece.unused > 0) add(Span(piece.mark.toString().repeat(piece.unused), link = piece.link))
                    for (look in depth.indices) depth[look] += piece.opens[look]
                }
            }
        }
        return merge(spans)
    }

    /** Joins neighbours that look the same, such as text around a lone asterisk. */
    private fun merge(spans: List<Span>): List<Span> {
        val merged = mutableListOf<Span>()
        val text = StringBuilder()
        for ((i, span) in spans.withIndex()) {
            text.append(span.text)
            val next = spans.getOrNull(i + 1)
            if (next == null || span.isImage || span.isFormula || next.copy(text = "") != span.copy(text = "")) {
                merged += span.copy(text = text.toString())
                text.clear()
            }
        }
        return merged
    }
}
