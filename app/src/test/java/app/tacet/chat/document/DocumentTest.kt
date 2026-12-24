package app.tacet.chat.document

import app.tacet.chat.chat.ChatMessage
import app.tacet.chat.provider.ChatTurn
import app.tacet.chat.provider.Picture
import app.tacet.chat.provider.Role
import app.tacet.chat.ui.piecesOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentTest {

    @Test
    fun `a document goes in front of the question`() {
        val page = Picture(byteArrayOf(1))
        val photo = Picture(byteArrayOf(2))
        val message = ChatMessage(
            1, Role.USER, "What is this?", pictures = listOf(photo),
            documents = listOf(Document("a \"b\"<c>.txt", "Some text"), Document("scan.pdf", "", listOf(page), pageCount = 30)),
        )
        val text = """
            <document name="a  b  c .txt">
            Some text
            </document>

            <document name="scan.pdf">
            Images of its first 1 pages are attached. It has 30 pages.
            </document>

            What is this?
        """.trimIndent()
        assertEquals(ChatTurn(Role.USER, text, listOf(page, photo)), message.asTurn())
    }

    @Test
    fun `reads text in the usual encodings and nothing else`() {
        assertEquals("Grüße\n", plainText("Grüße\r\n".toByteArray()))
        assertEquals("Grüße", plainText(byteArrayOf(-17, -69, -65) + "Grüße".toByteArray()))
        assertEquals("Grüße", plainText("Grüße".toByteArray(charset("windows-1252"))))
        assertEquals("Grüße", plainText("Grüße".toByteArray(Charsets.UTF_16)))
        assertNull(plainText(byteArrayOf(80, 0, 1, 2)))
        // Compressed data can come without any zero.
        assertNull(plainText(ByteArray(2_000) { (it % 255 + 1).toByte() }))
    }

    @Test
    fun `guesses the size`() {
        assertEquals(3, roughTokens("Hello, world"))
        assertEquals(4, roughTokens("你好世界"))
    }

    @Test
    fun `cuts a long text into pieces without losing anything`() {
        val lines = (1..400).joinToString("\n") { "Line $it" }
        val pieces = piecesOf(lines, length = 100)
        assertTrue(pieces.all { it.length <= 100 })
        assertEquals(lines, pieces.joinToString("\n"))
        assertEquals("x".repeat(250), piecesOf("x".repeat(250), length = 100).joinToString(""))
        assertEquals(emptyList<String>(), piecesOf(""))
        assertEquals(listOf("a", "b"), piecesOf("\n\na\n\n\nb\n\n", length = 4))
    }
}
