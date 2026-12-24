package app.tacet.chat.markdown

import androidx.compose.runtime.Immutable

/** One part of a formatted reply. While a reply grows, Compose redraws only the blocks that changed. */
@Immutable
sealed interface Block {
    data class Heading(val level: Int, val text: List<Span>) : Block
    data class Paragraph(val text: List<Span>) : Block
    data class Code(val language: String, val text: String) : Block

    /** A formula with a line of its own. [tex] is LaTeX without the marks around it. */
    data class Formula(val tex: String) : Block
    data class Quote(val blocks: List<Block>) : Block

    /** [start] is the first number, or null for a list with bullets. */
    data class Items(val start: Int?, val items: List<Item>) : Block

    /** Every row has as many cells as there are [columns]. The first row is the header. */
    data class Table(val columns: List<Side>, val rows: List<List<List<Span>>>) : Block
    data object Rule : Block

    enum class Side { START, CENTER, END }
}

/** [isDone] is null when the item has no checkbox. */
data class Item(val blocks: List<Block>, val isDone: Boolean? = null)

/** A piece of text with one look. [link] is a complete web address in plain ASCII. */
data class Span(
    val text: String,
    val isBold: Boolean = false,
    val isItalic: Boolean = false,
    val isStruck: Boolean = false,
    val isCode: Boolean = false,
    /** The text is LaTeX, with the marks around it. */
    val isFormula: Boolean = false,
    /** The text describes an image. The image itself is never loaded. */
    val isImage: Boolean = false,
    val link: String? = null,
)
