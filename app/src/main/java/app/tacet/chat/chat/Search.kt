package app.tacet.chat.chat

/** Looks for text that contains every one of the words, in any order and anywhere. */
class Search(text: String) {
    private val words = text.split(SPACE).filter { it.isNotEmpty() }

    val isEmpty get() = words.isEmpty()

    /** Kotlin compares here and not SQLite, which knows upper and lower case only for English letters. */
    fun matches(text: String) = words.all { text.contains(it, ignoreCase = true) }

    /** One line of [text] around the place where all words follow each other, or else around the first one. */
    fun excerpt(text: String): String {
        val line = text.replace(MARKS, "").replace(SPACE, " ").trim()
        val phrase = line.indexOf(words.joinToString(" "), ignoreCase = true)
        val hit = phrase.takeIf { it >= 0 } ?: words.map { line.indexOf(it, ignoreCase = true) }.filter { it >= 0 }.minOrNull() ?: 0
        val start = if (hit <= BEFORE) 0 else line.indexOf(' ', hit - BEFORE).takeIf { it in 0..<hit }?.plus(1) ?: hit
        return (if (start > 0) "…" else "") + line.substring(start).take(LENGTH)
    }

    /** Where the words are in an [excerpt], so that they can stand out. */
    fun hitsIn(text: String): List<IntRange> = words.flatMap { word ->
        generateSequence(text.indexOf(word, ignoreCase = true)) { text.indexOf(word, it + word.length, ignoreCase = true) }
            .takeWhile { it >= 0 }.map { it..<it + word.length }.toList()
    }

    private companion object {
        val SPACE = Regex("\\s+")

        /** Most of Markdown's marks. They only get in the way in a single line. */
        val MARKS = Regex("[*#`>|]+")
        const val BEFORE = 24
        const val LENGTH = 120
    }
}

/** A chat that a search found. [messageId] and [excerpt] are null when only its title matches. */
data class Found(val chat: ChatSummary, val messageId: Long? = null, val excerpt: String? = null)
