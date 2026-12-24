package app.tacet.chat.ui

import app.tacet.chat.markdown.parseMarkdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperTest {

    @Test
    fun `cuts between lines`() {
        val breaks = PageBreaks(lines = listOf(0..10, 10..20, 20..30))
        assertEquals(20, breaks.before(limit = 25, start = 0))
        assertEquals(20, breaks.before(limit = 20, start = 0))
        assertEquals(40, breaks.before(limit = 40, start = 0))
        assertNull(breaks.before(limit = 25, start = 20))
    }

    @Test
    fun `keeps blocks whole when they fit on a page`() {
        val breaks = PageBreaks(lines = listOf(0..10, 12..20, 20..30, 30..40), blocks = listOf(12..40))
        assertEquals(12, breaks.before(limit = 35, start = 0))
        // The block is taller than the page that begins with it.
        assertEquals(30, breaks.before(limit = 35, start = 12))
    }

    @Test
    fun `makes only the widest columns narrower`() {
        assertEquals(listOf(50, 125, 125), narrowed(listOf(50, 400, 200), least = listOf(10, 10, 10), room = 300))
        assertEquals(listOf(50, 160, 140), narrowed(listOf(50, 400, 200), least = listOf(10, 160, 140), room = 300))
        assertEquals(listOf(50, 90), narrowed(listOf(50, 90), least = listOf(10, 10), room = 300))
    }

    @Test
    fun `lists every address once`() {
        val text = "See [a](https://a.example/1) and\n\n- [b](https://b.example)\n- [again](https://a.example/1)\n\n> https://c.example"
        assertEquals(
            listOf(Link("a", "https://a.example/1"), Link("b", "https://b.example/"), Link("https://c.example", "https://c.example/")),
            linksIn(parseMarkdown(text)),
        )
    }

    @Test
    fun `makes a name for the file`() {
        assertEquals("What is 1 2.pdf", Printout(emptyList(), name = "What is 1/2?").fileName)
        assertTrue(Printout(emptyList()).fileName.matches(Regex("Tacet \\d{4}-\\d\\d-\\d\\d\\.pdf")))
    }
}
