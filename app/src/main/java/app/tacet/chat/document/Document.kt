package app.tacet.chat.document

import app.tacet.chat.provider.Picture

/**
 * What the app has read from a file. It holds either [text] or [pages], which are images of the pages. The file itself is
 * neither sent nor kept.
 */
data class Document(
    val name: String,
    val text: String,
    val pages: List<Picture> = emptyList(),
    /** The number of pages in a PDF. Other files do not say it. */
    val pageCount: Int? = null,
) {
    /** A rough guess, because every model counts in its own way. Images are not part of it. */
    val tokens: Int by lazy { roughTokens(text) }

    /** The form in which every model gets it, in front of the question. */
    fun forModel(): String {
        val label = name.map { if (it in "<>\"\n") ' ' else it }.joinToString("")
        val content = when {
            pages.isEmpty() -> text
            pageCount != null && pageCount > pages.size -> "Images of its first ${pages.size} pages are attached. It has $pageCount pages."
            else -> "Images of all its pages are attached."
        }
        return "<document name=\"$label\">\n$content\n</document>"
    }
}

/** About four letters make a token. Letters outside of ASCII need more, up to one token each. */
fun roughTokens(text: String): Int = (text.length + 3L * text.count { it.code > 127 }).div(4).toInt()
