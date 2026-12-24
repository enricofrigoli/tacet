package app.tacet.chat.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SseReaderTest {

    private fun payloads(vararg lines: String): List<String> {
        val input = lines.iterator()
        val reader = SseReader { if (input.hasNext()) input.next() else null }
        return generateSequence { reader.next() }.toList()
    }

    @Test
    fun `reads one payload per event`() {
        assertEquals(listOf("a", "b"), payloads("data: a", "", "data: b", ""))
    }

    @Test
    fun `skips keep-alive comments and other fields`() {
        assertEquals(
            listOf("a"),
            payloads(": OPENROUTER PROCESSING", "", "event: message", "id: 1", "data: a", ""),
        )
    }

    @Test
    fun `joins payloads that span several lines`() {
        assertEquals(listOf("a\nb"), payloads("data: a", "data:b", ""))
    }

    @Test
    fun `drops an event that is cut off`() {
        val input = listOf("data: {\"half\":").iterator()
        assertNull(SseReader { if (input.hasNext()) input.next() else null }.next())
    }
}
