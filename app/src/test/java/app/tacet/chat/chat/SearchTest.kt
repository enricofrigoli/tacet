package app.tacet.chat.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {

    @Test
    fun `finds every word, in any order and in upper or lower case`() {
        val search = Search("  ÜBER bread ")
        assertTrue(search.matches("Bread, and all about it, über alles"))
        assertFalse(search.matches("Bread only"))
        assertTrue(Search(" \n ").isEmpty)
        // Nothing here is a pattern.
        assertFalse(Search(".*").matches("abc"))
        assertTrue(Search("100%").matches("It is 100% rye"))
    }

    @Test
    fun `shows one line around the hit`() {
        val text = "# Title\n\nA long introduction that nobody needs here.\n\n- Then **bread** with   butter\n" + "and more ".repeat(40)
        val excerpt = Search("butter bread").excerpt(text)
        assertTrue(excerpt, excerpt.startsWith("…") && "Then bread with butter and more" in excerpt)
        assertTrue(excerpt.length <= 121)
        assertEquals("Short bread", Search("bread").excerpt("Short bread"))
        val pages = (1..30).joinToString(" ") { "Page $it says something." }
        assertTrue("Page 22 says" in Search("page  22").excerpt(pages))
        assertEquals("…" + "y", Search("y").excerpt("x".repeat(50) + "y"))
        assertEquals("", Search("*").excerpt("***"))
    }

    @Test
    fun `marks every hit`() {
        assertEquals(listOf(0..1, 3..4, 6..6), Search("aa b").hitsIn("aa AA b").sortedBy { it.first })
        assertEquals(emptyList<IntRange>(), Search("x").hitsIn("aa"))
    }
}
