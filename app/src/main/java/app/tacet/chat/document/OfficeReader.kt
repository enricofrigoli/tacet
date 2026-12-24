package app.tacet.chat.document

import android.util.Xml
import java.io.InputStream
import java.time.LocalDate
import java.time.LocalTime
import java.util.zip.ZipInputStream
import org.xmlpull.v1.XmlPullParser

/**
 * Takes the text out of files from Word, Excel, PowerPoint and LibreOffice. All of them are zip archives with XML inside.
 * Returns null when it is another kind of archive.
 */
internal fun readOffice(file: InputStream): String? {
    val parts = unpack(file)
    val text = when {
        "word/document.xml" in parts -> readWord(parts.getValue("word/document.xml"))
        "xl/workbook.xml" in parts -> Workbook(parts).read()
        parts.keys.any(SLIDE::matches) -> readSlides(parts)
        "content.xml" in parts -> readOpenDocument(parts.getValue("content.xml"))
        else -> return null
    }
    return text.replace(Regex("\n{3,}"), "\n\n").trim()
}

/** A small archive can become huge when it is unpacked, so there is a limit. */
private fun unpack(file: InputStream): Map<String, ByteArray> = buildMap {
    var room = MAX_UNPACKED
    ZipInputStream(file).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            if (!NEEDED.matches(entry.name)) continue
            val content = zip.readNBytes(room + 1)
            room -= content.size
            if (room < 0) throw DocumentException(DocumentException.Reason.TOO_LARGE)
            put(entry.name, content)
        }
    }
}

private const val MAX_UNPACKED = 80_000_000
private val SLIDE = Regex("ppt/slides/slide(\\d+)\\.xml")
private val NEEDED = Regex(
    "word/document\\.xml|content\\.xml|ppt/slides/slide\\d+\\.xml|" +
        "xl/(workbook|sharedStrings|styles)\\.xml|xl/_rels/workbook\\.xml\\.rels|xl/worksheets/[^/]+\\.xml",
)

/** Goes through all parts of the XML in their order. */
private fun ByteArray.walk(visit: XmlPullParser.(event: Int) -> Unit) {
    val xml = Xml.newPullParser()
    // Otherwise the names lose the part in front of the colon.
    xml.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    xml.setInput(inputStream(), null)
    while (true) {
        val event = xml.next()
        if (event == XmlPullParser.END_DOCUMENT) return
        xml.visit(event)
    }
}

private fun XmlPullParser.value(name: String): String? = getAttributeValue(null, name)

/** Leaves out everything inside of [names]. */
private fun ByteArray.walkWithout(vararg names: String, visit: XmlPullParser.(event: Int) -> Unit) {
    var hidden = 0
    walk { event ->
        val isHidden = event != XmlPullParser.TEXT && name in names
        if (isHidden && event == XmlPullParser.START_TAG) hidden++
        if (hidden == 0) visit(event)
        if (isHidden && event == XmlPullParser.END_TAG) hidden--
    }
}

/** Puts lines and tables together. A table can stand in a cell of another one. */
private class Lines {
    private val done = StringBuilder()
    private val rows = ArrayDeque<MutableList<StringBuilder>>()
    private val place: StringBuilder get() = rows.lastOrNull()?.lastOrNull() ?: done

    fun add(text: String) {
        place.append(text)
    }

    fun endLine() {
        place.append(if (place === done) '\n' else ' ')
    }

    fun startRow() = rows.addLast(mutableListOf())

    fun startCell() {
        rows.lastOrNull()?.add(StringBuilder())
    }

    /** [times] says how often the same cell comes. Spreadsheets fill their empty right side in this way. */
    fun endCell(times: Int = 1) {
        val row = rows.lastOrNull() ?: return
        val cell = row.lastOrNull() ?: return
        repeat(times.coerceAtMost(MAX_REPEATED) - 1) { row += StringBuilder(cell) }
    }

    fun endRow() {
        val cells = rows.removeLastOrNull().orEmpty().map { it.trim().toString() }.dropLastWhile { it.isEmpty() }
        if (cells.isEmpty()) return
        add(cells.joinToString(" | ", "| ", " |"))
        endLine()
    }

    override fun toString() = done.toString()

    private companion object {
        const val MAX_REPEATED = 200
    }
}

private fun readWord(xml: ByteArray): String {
    val lines = Lines()
    var isText = false
    // Newer shapes come twice, the second time for old versions of Word.
    xml.walkWithout("mc:Fallback") { event ->
        when (event) {
            XmlPullParser.START_TAG -> when (name) {
                "w:t" -> isText = true
                "w:tab" -> lines.add("\t")
                "w:br", "w:cr" -> lines.endLine()
                "w:tr" -> lines.startRow()
                "w:tc" -> lines.startCell()
                "w:numPr" -> lines.add("- ")
                "w:pStyle" -> HEADING.matchEntire(value("w:val").orEmpty())?.let {
                    lines.add("#".repeat(it.groupValues[1].toInt()) + " ")
                }
            }
            XmlPullParser.TEXT -> if (isText) lines.add(text)
            XmlPullParser.END_TAG -> when (name) {
                "w:t" -> isText = false
                "w:p" -> lines.endLine()
                "w:tr" -> lines.endRow()
            }
        }
    }
    return lines.toString()
}

/** Word names its headings in the language that it was installed in. */
private val HEADING = Regex("(?:heading|berschrift|titolo|titre|ttulo|kop)([1-6])", RegexOption.IGNORE_CASE)

/** Texts and spreadsheets from LibreOffice and others. */
private fun readOpenDocument(xml: ByteArray): String {
    val lines = Lines()
    var paragraphs = 0
    var repeated = 1
    // What was deleted while changes were recorded is still in the file.
    xml.walkWithout("text:tracked-changes", "office:annotation") { event ->
        when (event) {
            XmlPullParser.START_TAG -> when (name) {
                "text:p" -> paragraphs++
                "text:h" -> {
                    paragraphs++
                    lines.add("#".repeat((value("text:outline-level")?.toIntOrNull() ?: 1).coerceIn(1, 6)) + " ")
                }
                "text:s" -> lines.add(" ".repeat((value("text:c")?.toIntOrNull() ?: 1).coerceIn(1, 80)))
                "text:tab" -> lines.add("\t")
                "text:line-break" -> lines.endLine()
                "text:list-item" -> lines.add("- ")
                "table:table" -> value("table:name")?.let { lines.add("[$it]\n") }
                "table:table-row" -> lines.startRow()
                "table:table-cell" -> {
                    repeated = value("table:number-columns-repeated")?.toIntOrNull() ?: 1
                    lines.startCell()
                }
            }
            XmlPullParser.TEXT -> if (paragraphs > 0) lines.add(text.replace(Regex("\\s+"), " "))
            XmlPullParser.END_TAG -> when (name) {
                "text:p", "text:h" -> {
                    paragraphs--
                    lines.endLine()
                }
                "table:table-cell" -> {
                    lines.endCell(repeated)
                    repeated = 1
                }
                "table:table-row" -> lines.endRow()
            }
        }
    }
    return lines.toString()
}

private fun readSlides(parts: Map<String, ByteArray>): String {
    val slides = parts.keys.mapNotNull { SLIDE.matchEntire(it) }.sortedBy { it.groupValues[1].toInt() }
    return slides.joinToString("\n\n") { slide ->
        val lines = Lines()
        lines.add("[Slide ${slide.groupValues[1]}]\n")
        var isText = false
        parts.getValue(slide.value).walkWithout("mc:Fallback") { event ->
            when (event) {
                XmlPullParser.START_TAG -> when (name) {
                    "a:t" -> isText = true
                    "a:br" -> lines.endLine()
                    "a:tr" -> lines.startRow()
                    "a:tc" -> lines.startCell()
                }
                XmlPullParser.TEXT -> if (isText) lines.add(text)
                XmlPullParser.END_TAG -> when (name) {
                    "a:t" -> isText = false
                    "a:p" -> lines.endLine()
                    "a:tr" -> lines.endRow()
                }
            }
        }
        lines.toString()
    }
}

/** An Excel file. Each sheet becomes lines with commas between the cells. */
private class Workbook(private val parts: Map<String, ByteArray>) {

    /** Excel keeps every text once, and the cells only name its number. */
    private val texts = buildList {
        val current = StringBuilder()
        // The reading aids for Japanese are not part of the text.
        parts["xl/sharedStrings.xml"]?.walkPlainWithout("rPh") { event, tag, isText ->
            when {
                event == XmlPullParser.START_TAG && tag == "si" -> current.clear()
                event == XmlPullParser.TEXT && isText -> current.append(text)
                event == XmlPullParser.END_TAG && tag == "si" -> add(current.toString())
            }
        }
    }

    /** For each style of a cell, whether it shows a number as a date. */
    private val showsDate = buildList {
        val ownDates = mutableSetOf<Int>()
        var isInCells = false
        parts["xl/styles.xml"]?.walkPlainWithout { event, tag, _ ->
            when {
                event == XmlPullParser.START_TAG && tag == "numFmt" -> {
                    // Text in quotes and colours in brackets are no part of the pattern.
                    val pattern = value("formatCode").orEmpty().replace(Regex("\"[^\"]*\"|\\[[^\\]]*]|\\\\."), "")
                    if (pattern.any { it in "dDyYhH" }) value("numFmtId")?.toIntOrNull()?.let(ownDates::add)
                }
                tag == "cellXfs" -> isInCells = event == XmlPullParser.START_TAG
                event == XmlPullParser.START_TAG && tag == "xf" && isInCells -> {
                    val format = value("numFmtId")?.toIntOrNull()
                    add(format in ownDates || format in 14..22 || format in 45..47)
                }
            }
        }
    }

    fun read(): String {
        val files = buildMap {
            parts["xl/_rels/workbook.xml.rels"]?.walkPlainWithout { event, tag, _ ->
                if (event == XmlPullParser.START_TAG && tag == "Relationship") {
                    val target = value("Target").orEmpty()
                    put(value("Id"), if (target.startsWith("/")) target.drop(1) else "xl/$target")
                }
            }
        }
        return buildString {
            parts.getValue("xl/workbook.xml").walkPlainWithout { event, tag, _ ->
                if (event != XmlPullParser.START_TAG || tag != "sheet") return@walkPlainWithout
                val sheet = parts[files[value("r:id")]] ?: return@walkPlainWithout
                append("[${value("name")}]\n")
                addSheet(sheet)
                append('\n')
            }
        }
    }

    private fun StringBuilder.addSheet(sheet: ByteArray) {
        val row = mutableListOf<String>()
        val content = StringBuilder()
        var type: String? = null
        var isDate = false
        sheet.walkPlainWithout("rPh") { event, tag, isText ->
            when {
                event == XmlPullParser.START_TAG && tag == "row" -> row.clear()
                event == XmlPullParser.START_TAG && tag == "c" -> {
                    content.clear()
                    type = value("t")
                    isDate = value("s")?.toIntOrNull()?.let(showsDate::getOrNull) == true
                    // Empty cells are left out of the file. The name of the cell says how many.
                    val column = columnOf(value("r"))
                    while (row.size < column) row += ""
                }
                event == XmlPullParser.TEXT && isText -> content.append(text)
                event == XmlPullParser.END_TAG && tag == "c" -> row += cell(content.toString(), type, isDate)
                event == XmlPullParser.END_TAG && tag == "row" && row.any { it.isNotEmpty() } ->
                    append(row.joinToString(",", postfix = "\n") { quoted(it) })
            }
        }
    }

    /** `C7` is in column 2, because they are counted from 0. */
    private fun columnOf(cell: String?): Int = cell.orEmpty().takeWhile { it in 'A'..'Z' }.take(3)
        .fold(0) { number, letter -> number * 26 + (letter - 'A' + 1) } - 1

    private fun cell(content: String, type: String?, isDate: Boolean): String = when {
        type == "s" -> content.toIntOrNull()?.let(texts::getOrNull).orEmpty()
        type == "b" -> if (content == "1") "TRUE" else "FALSE"
        type == null || type == "n" -> content.toDoubleOrNull()?.takeIf { isDate }?.let(::moment) ?: content
        else -> content
    }

    private fun quoted(cell: String) =
        if (cell.any { it in ",\"\n" }) "\"${cell.replace("\"", "\"\"")}\"" else cell

    /** Excel counts the days since the end of 1899, and the time is a part of a day. */
    private fun moment(number: Double): String? {
        if (number < 0 || number > LAST_DAY) return null
        val seconds = Math.round((number % 1) * SECONDS_PER_DAY).coerceAtMost(SECONDS_PER_DAY - 1L)
        val time = LocalTime.ofSecondOfDay(seconds)
        val date = LocalDate.of(1899, 12, 30).plusDays(number.toLong())
        return when {
            number < 1 -> "$time"
            seconds == 0L -> "$date"
            else -> "$date $time"
        }
    }

    /** Some programs put a prefix in front of every name, so only the rest counts. The last value says if this is content. */
    private fun ByteArray.walkPlainWithout(vararg hidden: String, visit: XmlPullParser.(event: Int, tag: String, isText: Boolean) -> Unit) {
        var depth = 0
        var isText = false
        walk { event ->
            val tag = if (event == XmlPullParser.TEXT) "" else name.substringAfter(':')
            if (tag in hidden) depth += if (event == XmlPullParser.START_TAG) 1 else -1
            // `v` holds a value and `t` a text. The formula in `f` has its result right next to it.
            if (tag == "v" || tag == "t") isText = event == XmlPullParser.START_TAG
            visit(event, tag, isText && depth == 0)
        }
    }

    private companion object {
        const val SECONDS_PER_DAY = 86_400

        /** The end of the year 9999. */
        const val LAST_DAY = 2_958_465
    }
}
