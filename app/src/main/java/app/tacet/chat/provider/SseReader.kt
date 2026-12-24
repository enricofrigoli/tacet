package app.tacet.chat.provider

/**
 * Reads the `data:` payloads of a server-sent event stream.
 *
 * Comment lines, which OpenRouter sends to keep the connection open, are skipped. An event that is
 * cut off by the end of the stream is dropped, as the format requires.
 */
internal class SseReader(private val nextLine: () -> String?) {

    /** Returns the next payload, or null when the stream has ended. */
    fun next(): String? {
        val lines = mutableListOf<String>()
        while (true) {
            val line = nextLine() ?: return null
            if (line.isEmpty()) {
                if (lines.isNotEmpty()) return lines.joinToString("\n")
            } else if (line.startsWith("data:")) {
                lines += line.removePrefix("data:").removePrefix(" ")
            }
        }
    }
}
