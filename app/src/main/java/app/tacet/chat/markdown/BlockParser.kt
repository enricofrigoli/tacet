package app.tacet.chat.markdown

import app.tacet.chat.markdown.Block.Side

/** Deeper quotes and lists are shown as plain text, so a hostile reply cannot exhaust the stack. */
private const val MAX_DEPTH = 10

/**
 * Reads the Markdown that models write: CommonMark with tables, checkboxes and strikethrough.
 *
 * It is more forgiving than CommonMark where models are sloppy, and it leaves out indented code, HTML and
 * reference links. Formulas are written in LaTeX. Text that is not valid Markdown stays as it is, so nothing in a
 * reply gets lost.
 */
fun parseMarkdown(text: String): List<Block> = parseBlocks(text.lines(), depth = 0)

private fun parseBlocks(lines: List<String>, depth: Int): List<Block> {
    val blocks = mutableListOf<Block>()
    val reader = LineReader(lines)
    while (!reader.isAtEnd) {
        val line = reader.line
        val fence = fenceAt(line)
        val formula = reader.formula()
        val columns = reader.tableColumns()
        when {
            line.isBlank() -> reader.skip()
            fence != null -> blocks += readCode(reader, fence)
            formula != null -> {
                reader.skip(formula.count)
                blocks += Block.Formula(formula.tex)
            }
            headingLevel(line) > 0 -> blocks += readHeading(reader)
            isRule(line) -> {
                reader.skip()
                blocks += Block.Rule
            }
            columns != null -> blocks += readTable(reader, columns)
            depth < MAX_DEPTH && isQuote(line) -> blocks += readQuote(reader, depth)
            depth < MAX_DEPTH && markerAt(line) != null -> blocks += readList(reader, depth)
            else -> blocks += readParagraph(reader)
        }
    }
    return blocks
}

private class LineReader(private val lines: List<String>) {
    private var index = 0
    val isAtEnd get() = index >= lines.size
    val line get() = lines[index]

    fun next(): String = lines[index++]
    fun skip(count: Int = 1) {
        index += count
    }

    /** The formula that starts here and has its lines for itself, or null. */
    fun formula(): FormulaLines? = formulaLines(lines.subList(index, lines.size))

    /** The columns of a table that starts here, or null. A table needs a header and a row of dashes. */
    fun tableColumns(): List<Side>? {
        if (index + 1 >= lines.size || '|' !in line) return null
        val sides = cellsIn(lines[index + 1]).map { sideOf(it) ?: return null }
        return sides.takeIf { it.size == cellsIn(line).size }
    }
}

/** True for a line that ends the paragraph before it, even without an empty line in between. */
private fun startsBlock(line: String): Boolean {
    if (fenceAt(line) != null || headingLevel(line) > 0 || isRule(line) || isQuote(line)) return true
    val marker = markerAt(line) ?: return false
    // "2026. A good year" in the middle of a text is not a list.
    return marker.content.isNotBlank() && (marker.number == null || marker.number == 1)
}

private fun readParagraph(reader: LineReader): Block {
    val text = StringBuilder(reader.next().trim())
    while (
        !reader.isAtEnd && reader.line.isNotBlank() && !startsBlock(reader.line) && reader.tableColumns() == null &&
        reader.formula() == null
    ) {
        text.append('\n').append(reader.next().trim())
    }
    return Block.Paragraph(parseSpans(text.toString()))
}

// Headings and rules

private fun headingLevel(line: String): Int {
    val text = line.trimStart()
    val level = text.length - text.trimStart('#').length
    val isHeading = level in 1..6 && (text.length == level || text[level].isWhitespace())
    return if (isHeading) level else 0
}

private fun readHeading(reader: LineReader): Block {
    val line = reader.next()
    val text = line.trimStart().trimStart('#').trim()
    val withoutEnd = text.trimEnd('#')
    val title = if (withoutEnd.isEmpty() || withoutEnd.last().isWhitespace()) withoutEnd.trimEnd() else text
    return Block.Heading(headingLevel(line), parseSpans(title))
}

private fun isRule(line: String): Boolean {
    val mark = line.firstOrNull { !it.isWhitespace() } ?: return false
    return mark in "-*_" && line.all { it == mark || it.isWhitespace() } && line.count { it == mark } >= 3
}

// Code

private class Fence(val indent: Int, val mark: Char, val length: Int, val language: String) {
    fun isClosedBy(line: String): Boolean {
        val text = line.trim()
        return text.length >= length && text.all { it == mark }
    }
}

private fun fenceAt(line: String): Fence? {
    val text = line.trimStart()
    val mark = text.firstOrNull()?.takeIf { it == '`' || it == '~' } ?: return null
    val info = text.trimStart(mark)
    val length = text.length - info.length
    if (length < 3 || (mark == '`' && '`' in info)) return null
    return Fence(indentOf(line), mark, length, info.trim().substringBefore(' '))
}

/** Code without an end runs to the end of the text, which is normal while a reply still arrives. */
private fun readCode(reader: LineReader, fence: Fence): Block {
    reader.skip()
    val code = mutableListOf<String>()
    while (!reader.isAtEnd) {
        val line = reader.next()
        if (fence.isClosedBy(line)) break
        code += line.withoutIndent(fence.indent)
    }
    return Block.Code(fence.language, code.joinToString("\n"))
}

// Quotes and lists

private fun isQuote(line: String) = line.trimStart().startsWith('>')

private fun readQuote(reader: LineReader, depth: Int): Block {
    val content = mutableListOf<String>()
    while (!reader.isAtEnd) {
        val line = reader.line
        if (isQuote(line)) {
            content += line.trimStart().drop(1).removePrefix(" ")
        } else if (line.isBlank() || content.last().isBlank() || startsBlock(line)) {
            break
        } else {
            content += line
        }
        reader.skip()
    }
    return Block.Quote(parseBlocks(content, depth + 1))
}

/** [width] is the column where the item's text starts. Later lines that reach it belong to the item. */
private class Marker(val indent: Int, val width: Int, val number: Int?, val symbol: Char, val content: String)

private fun markerAt(line: String): Marker? {
    val text = line.trimStart()
    val digits = text.indexOfFirst { it !in '0'..'9' }
    if (digits !in 0..9) return null
    val symbol = text[digits]
    if (symbol !in if (digits == 0) "-*+•" else ".)") return null
    val rest = text.substring(digits + 1)
    if (rest.isNotEmpty() && !rest[0].isWhitespace()) return null
    val gap = if (rest.isBlank()) 1 else indentOf(rest).coerceIn(1, 4)
    val indent = indentOf(line)
    return Marker(
        indent = indent,
        width = indent + digits + 1 + gap,
        number = text.take(digits).toIntOrNull(),
        symbol = symbol,
        content = rest.withoutIndent(gap),
    )
}

private fun readList(reader: LineReader, depth: Int): Block {
    val first = checkNotNull(markerAt(reader.line))
    val items = mutableListOf<Item>()
    while (!reader.isAtEnd && !isRule(reader.line)) {
        val marker = markerAt(reader.line)?.takeIf { it.symbol == first.symbol } ?: break
        reader.skip()
        items += item(readItem(reader, marker), depth)
    }
    return Block.Items(first.number, items)
}

private fun readItem(reader: LineReader, marker: Marker): List<String> {
    val content = mutableListOf(marker.content)
    var fence = fenceAt(marker.content)
    var formulaMark: String? = null
    while (!reader.isAtEnd) {
        val line = reader.line
        val openFence = fence
        val openFormula = formulaMark
        if (openFence != null) {
            // Models often forget to indent code inside a list.
            if (openFence.isClosedBy(line)) fence = null
        } else if (openFormula != null) {
            // A line of a formula can start with a minus sign, which is not a new item here.
            if (openFormula in line) formulaMark = null
        } else if (line.isNotBlank()) {
            val indent = indentOf(line)
            val belongsHere = when {
                indent >= marker.width -> true
                // Models indent nested lists by two spaces, which is less than CommonMark wants under "1.".
                markerAt(line) != null -> indent >= marker.indent + 2
                else -> content.last().isNotBlank() && !startsBlock(line)
            }
            if (!belongsHere) break
            fence = fenceAt(line)
            formulaMark = mapOf("$$" to "$$", "\\[" to "\\]")[line.trim()]
        }
        content += line.withoutIndent(marker.width)
        reader.skip()
    }
    return content
}

private fun item(content: List<String>, depth: Int): Item {
    val isDone = when (content.first().take(4).lowercase()) {
        "[ ] " -> false
        "[x] " -> true
        else -> null
    }
    val lines = if (isDone == null) content else listOf(content.first().drop(4)) + content.drop(1)
    return Item(parseBlocks(lines, depth + 1), isDone)
}

// Tables

private fun readTable(reader: LineReader, columns: List<Side>): Block {
    val rows = mutableListOf(cellsIn(reader.next()))
    reader.skip()
    while (!reader.isAtEnd && '|' in reader.line && !startsBlock(reader.line)) {
        rows += cellsIn(reader.next())
    }
    return Block.Table(columns, rows.map { row -> columns.indices.map { parseSpans(row.getOrElse(it) { "" }) } })
}

private fun cellsIn(line: String): List<String> {
    val text = line.trim().removePrefix("|")
    val cells = mutableListOf<String>()
    val cell = StringBuilder()
    var i = 0
    while (i < text.length) {
        if (text.startsWith("\\|", i)) {
            cell.append('|')
            i++
        } else if (text[i] in "$\\" && formulaEnd(text, i) != null) {
            // The lines around a number, as in |x|, do not end a cell.
            val end = checkNotNull(formulaEnd(text, i))
            cell.append(text.substring(i, end).replace("\\|", "|"))
            i = end - 1
        } else if (text[i] == '|') {
            cells += cell.trim().toString()
            cell.clear()
        } else {
            cell.append(text[i])
        }
        i++
    }
    if (cell.isNotBlank() || cells.isEmpty()) cells += cell.trim().toString()
    return cells
}

private fun sideOf(dashes: String): Side? {
    val isDashes = dashes.trim(':').let { it.isNotEmpty() && it.all { char -> char == '-' } }
    return when {
        !isDashes -> null
        dashes.startsWith(':') && dashes.endsWith(':') -> Side.CENTER
        dashes.endsWith(':') -> Side.END
        else -> Side.START
    }
}

// Indentation, where a tab counts as four spaces

private fun indentOf(line: String): Int {
    var columns = 0
    for (char in line) {
        columns += if (char == ' ') 1 else if (char == '\t') 4 else return columns
    }
    return columns
}

private fun String.withoutIndent(columns: Int): String {
    var removed = 0
    var i = 0
    while (i < length && removed < columns) {
        removed += if (this[i] == ' ') 1 else if (this[i] == '\t') 4 else break
        i++
    }
    return substring(i)
}
