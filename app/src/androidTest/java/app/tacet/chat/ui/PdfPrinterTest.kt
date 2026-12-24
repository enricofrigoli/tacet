package app.tacet.chat.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import app.tacet.chat.EmulatorTests
import app.tacet.chat.MainActivity
import app.tacet.chat.chat.ChatMessage
import app.tacet.chat.document.Document
import app.tacet.chat.picture.pictureOf
import app.tacet.chat.provider.Role
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PdfPrinterTest {

    private lateinit var activity: Activity
    private val file = File(EmulatorTests.app.cacheDir, "test.pdf")

    @Before
    fun open() {
        val intent = Intent(EmulatorTests.app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        activity = EmulatorTests.tests.startActivitySync(intent)
    }

    @After
    fun cleanUp() {
        EmulatorTests.tests.runOnMainSync { activity.finish() }
        file.delete()
    }

    private fun print(printout: Printout): PdfRenderer {
        val pdf: PdfDocument = runBlocking { withContext(Dispatchers.Main) { PdfPrinter(activity).print(printout) } }
        file.outputStream().use(pdf::writeTo)
        pdf.close()
        return PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
    }

    /** Without white space, because Android puts line breaks into words when it reads a PDF. */
    private fun PdfRenderer.texts() =
        List(pageCount) { i -> openPage(i).use { page -> page.textContents.joinToString("") { it.text }.withoutSpace() } }

    private fun String.withoutSpace() = filterNot { it.isWhitespace() }

    private fun reply(text: String) = ChatMessage(2, Role.ASSISTANT, text, model = "some/model")

    @Test
    fun putsEveryLineOnExactlyOnePage() {
        val lines = (1..400).map { "word$it." }
        val text = lines.take(100).joinToString("\n\n") + "\n\n```\n" + lines.drop(100).take(100).joinToString("\n") + "\n```\n\n| A | B |\n| - | - |\n" +
            lines.drop(200).take(100).joinToString("\n") { "| $it | b |" } + "\n\n" + lines.drop(300).joinToString(" ") { "$it is a part of one long paragraph" }
        val pages = print(Printout(listOf(reply(text)))).use { it.texts() }
        assertTrue("${pages.size}", pages.size > 5)
        // A line that was cut would be on two pages.
        val found = pages.map { page -> Regex("word\\d+\\.").findAll(page).map { it.value }.toList() }
        val twice = found.flatten().groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        assertEquals("On two pages", emptyList<String>(), twice.map { word -> "$word ${found.indices.filter { word in found[it] }}" })
        assertEquals("Missing", emptyList<String>(), lines - found.flatten().toSet())
        assertEquals(lines, found.flatten())
        pages.forEachIndexed { i, page -> assertTrue("Page ${i + 1}: $page", page.endsWith("${i + 1}")) }
    }

    @Test
    fun printsAWholeChat() {
        val red = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val question = ChatMessage(1, Role.USER, "What is this?", pictures = listOf(pictureOf(red)), documents = listOf(Document("plan.pdf", "Text")))
        val wide = "| " + (1..9).joinToString(" | ") { "A column with number$it" } + " |\n|" + " - |".repeat(9) + "\n| " + "cell | ".repeat(9)
        val formula = "$$" + (1..30).joinToString(" + ") { "x_{$it}" } + " = 0$$"
        val answer = reply("A [red square](https://example.com/red).\n\n$formula\n\n$wide\n\n```kotlin\nfun main()\n```").copy(thinking = "Hidden thought")
        print(Printout(listOf(question, answer), title = "Squares")).use { pdf ->
            val text = pdf.texts().single()
            for (part in listOf("Squares", "plan.pdf", "What is this?", "model", "https://example.com/red", "number9", "fun main()")) {
                assertTrue("$part in $text", part.withoutSpace() in text)
            }
            assertTrue("Hidden" !in text)
            val page = pdf.openPage(0).use { page ->
                Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.WHITE)
                    page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
            val colors = (0 until page.width).flatMap { x -> (0 until page.height).map { y -> page.getPixel(x, y) } }
            assertTrue(colors.count { Color.red(it) > 200 && Color.green(it) < 50 } > 1_000)
            // Nothing reaches into the margin.
            assertTrue((0 until page.height).all { page.getPixel(page.width - 40, it) == Color.WHITE })
        }
    }

    @Test
    fun printsVeryLongReplies() {
        val text = (1..6_000).joinToString("\n\n") { "Paragraph number $it of a reply that does not want to end, with enough words for a second line on the page." }
        val pages = print(Printout(listOf(reply(text)))).use { it.texts() }
        assertEquals(6_000, Regex("Paragraphnumber\\d+").findAll(pages.joinToString("\n")).count())
    }
}
