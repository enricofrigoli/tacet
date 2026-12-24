package app.tacet.chat.provider

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Lets the model search the web while it answers. It decides by itself when, and with which words. */
data class WebSearch(
    /** The servers whose addresses the user has written into the chat. */
    val sites: List<String> = emptyList(),
    /** Whether the chat contains documents. Something in them could try to make the model open an address. */
    val hasDocuments: Boolean = false,
)

/** What a model did on the web, or a page that it names. [text] holds the words of a search or the address of a page. */
data class WebStep(val kind: Kind, val text: String, val title: String = "") {
    enum class Kind {
        SEARCH,

        /** The model opens a page. */
        OPEN,

        /** A page that the model has got to read. */
        FOUND,

        /** A page that the reply gives as its source. */
        CITED,
    }

    companion object {
        /** Null when there is nothing useful in it. All of this comes from outside, so it gets a limit. */
        fun of(kind: Kind, text: String?, title: String? = null): WebStep? {
            val content = when (kind) {
                Kind.SEARCH -> text?.trim()?.take(MAX_WORDS)
                else -> text?.takeIf { it.length <= MAX_ADDRESS }?.toHttpUrlOrNull()?.toString()
            }
            return if (content.isNullOrEmpty()) null else WebStep(kind, content, title.orEmpty().trim().take(MAX_WORDS))
        }

        private const val MAX_WORDS = 300
        private const val MAX_ADDRESS = 2_000
    }
}

/** Finds the servers in what the user wrote. Documents do not count, because their text comes from somebody else. */
fun sitesIn(texts: List<String>): List<String> = texts.flatMap { text ->
    ADDRESS.findAll(text).mapNotNull { it.value.toHttpUrlOrNull()?.host }
}.distinct()

private val ADDRESS = Regex("https?://[^\\s<>\"')\\]]+", RegexOption.IGNORE_CASE)
