package app.tacet.chat.document

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.provider.MediaStore
import app.tacet.chat.EmulatorTests
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentReaderTest {

    private val files = EmulatorTests.app.contentResolver
    private val reader = DocumentReader(files)
    private val saved = mutableListOf<Uri>()

    @After
    fun cleanUp() = saved.forEach { files.delete(it, null, null) }

    /** Goes through another app, as real files do. */
    private fun save(name: String, content: ByteArray): Uri {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }
        val file = files.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
        saved += file
        files.openOutputStream(file)!!.use { it.write(content) }
        return file
    }

    private fun read(content: ByteArray, asImages: Boolean = false) =
        runBlocking { reader.read(save("test ${System.nanoTime()}.bin", content), asImages) }

    private fun reasonFor(work: () -> Unit) = assertThrows(DocumentException::class.java) { work() }.reason

    private fun pdf(pages: List<String>): ByteArray = ByteArrayOutputStream().also { out ->
        val pdf = PdfDocument()
        pages.forEachIndexed { i, text ->
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, i + 1).create())
            page.canvas.drawRect(0f, 400f, 595f, 842f, Paint().apply { color = Color.RED })
            page.canvas.drawText(text, 50f, 100f, Paint().apply { textSize = 12f })
            pdf.finishPage(page)
        }
        pdf.writeTo(out)
        pdf.close()
    }.toByteArray()

    private fun zip(vararg parts: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            for ((name, content) in parts) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
            }
        }
    }.toByteArray()

    @Test
    fun readsTheTextOfAPdf() = runBlocking {
        val document = reader.read(save("Größe.pdf", pdf(listOf("The first page has words", "And so has the second one"))))
        assertEquals("Größe.pdf", document.name)
        assertEquals("[Page 1]\nThe first page has words\n\n[Page 2]\nAnd so has the second one", document.text)
        assertEquals(2, document.pageCount)
        assertTrue(document.pages.isEmpty())
    }

    @Test
    fun turnsAScanIntoImages() {
        val document = read(pdf(List(MAX_PAGE_IMAGES + 2) { "$it" }))
        assertEquals("", document.text)
        assertEquals(MAX_PAGE_IMAGES to MAX_PAGE_IMAGES + 2, document.pages.size to document.pageCount)
        val page = document.pages[0].jpeg.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        assertEquals(Bitmap.Config.ARGB_8888 to 1700, page.config to page.height)
        assertEquals(Color.WHITE, page.getPixel(600, 700))
        assertTrue(Color.red(page.getPixel(600, 1500)) > 200)
        assertTrue(Color.blue(page.getPixel(600, 1500)) < 50)
    }

    @Test
    fun sendsPagesAsImagesWhenAsked() {
        val document = read(pdf(listOf("The first page has words")), asImages = true)
        assertEquals(listOf("", 1, 1), listOf(document.text, document.pages.size, document.pageCount))
    }

    @Test
    fun readsWord() {
        val text = read(
            zip(
                "word/document.xml" to """<?xml version="1.0"?><w:document xmlns:w="w" xmlns:mc="mc"><w:body>
                    <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Plan &amp; costs</w:t></w:r></w:p>
                    <w:p><w:r><w:t xml:space="preserve">Two </w:t></w:r><w:r><w:t>parts</w:t></w:r><w:del><w:r><w:delText>gone</w:delText></w:r></w:del></w:p>
                    <w:p><w:pPr><w:numPr/></w:pPr><w:r><w:t>Point</w:t></w:r></w:p>
                    <mc:AlternateContent><mc:Choice><w:p><w:r><w:t>Box</w:t></w:r></w:p></mc:Choice>
                      <mc:Fallback><w:p><w:r><w:t>Box</w:t></w:r></w:p></mc:Fallback></mc:AlternateContent>
                    <w:tbl><w:tr><w:tc><w:p><w:r><w:t>Flour</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>1 kg</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
                    </w:body></w:document>""",
            ),
        ).text
        assertEquals("# Plan & costs\nTwo parts\n- Point\nBox\n| Flour | 1 kg |", text)
    }

    @Test
    fun readsExcel() {
        val text = read(
            zip(
                "xl/workbook.xml" to """<workbook xmlns:r="r"><sheets><sheet name="Costs" r:id="rId1"/></sheets></workbook>""",
                "xl/_rels/workbook.xml.rels" to """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""",
                "xl/sharedStrings.xml" to """<sst><si><t>Day</t></si><si><r><t>Flour, </t></r><r><t>fine</t></r></si></sst>""",
                "xl/styles.xml" to """<styleSheet><cellStyleXfs><xf numFmtId="0"/></cellStyleXfs>
                    <cellXfs><xf numFmtId="0"/><xf numFmtId="14"/></cellXfs></styleSheet>""",
                "xl/worksheets/sheet1.xml" to """<worksheet><sheetData>
                    <row r="1"><c r="A1" t="s"><v>0</v></c><c r="C1" t="s"><v>1</v></c></row>
                    <row r="2"><c r="A2" s="1"><v>46380</v></c><c r="C2"><f>A1*2</f><v>2.5</v></c></row></sheetData></worksheet>""",
            ),
        ).text
        assertEquals("[Costs]\nDay,,\"Flour, fine\"\n2026-12-24,,2.5", text)
    }

    @Test
    fun readsSlidesAndOpenDocument() {
        fun slide(text: String) = "<p:sld xmlns:p=\"p\" xmlns:a=\"a\"><a:p><a:r><a:t>$text</a:t></a:r></a:p></p:sld>"
        val slides = zip("ppt/slides/slide10.xml" to slide("Last"), "ppt/slides/slide2.xml" to slide("First"))
        assertEquals("[Slide 2]\nFirst\n\n[Slide 10]\nLast", read(slides).text)
        val open = zip(
            "content.xml" to """<office:document-content xmlns:office="o" xmlns:text="t" xmlns:table="b">
                <text:tracked-changes><text:p>gone</text:p></text:tracked-changes>
                <text:h text:outline-level="2">Title</text:h><text:p>One<text:s text:c="2"/>two</text:p>
                <table:table table:name="Sheet"><table:table-row><table:table-cell><text:p>a</text:p></table:table-cell>
                <table:table-cell table:number-columns-repeated="16000"/></table:table-row></table:table></office:document-content>""",
        )
        assertEquals("## Title\nOne  two\n[Sheet]\n| a |", read(open).text)
    }

    @Test
    fun refusesWhatItCannotUse() {
        val unreadable = DocumentException.Reason.UNREADABLE
        assertEquals(unreadable, reasonFor { read("%PDF-1.7 and then nothing".toByteArray()) })
        assertEquals(unreadable, reasonFor { read(zip("photo.txt" to "Hi")) })
        assertEquals(unreadable, reasonFor { read(zip("word/document.xml" to "<w:document><w:p>")) })
        assertEquals(unreadable, reasonFor { read(byteArrayOf(1, 0, 2, 0)) })
        assertEquals(unreadable, reasonFor { read("  \n".toByteArray()) })
        assertEquals(unreadable, reasonFor { runBlocking { reader.read(Uri.parse("content://nobody.has.this/1")) } })
        // Another app could name a private file of this app.
        val own = File.createTempFile("own", ".txt", EmulatorTests.app.cacheDir).apply { writeText("Secret") }
        assertEquals(unreadable, reasonFor { runBlocking { reader.read(Uri.fromFile(own)) } })
        own.delete()
    }

    @Test
    fun refusesWhatIsTooLarge() {
        val tooLarge = DocumentException.Reason.TOO_LARGE
        assertEquals(tooLarge, reasonFor { read("word ".repeat(500_000).toByteArray()) })
        // Small as a file, and very large when it is unpacked.
        assertEquals(tooLarge, reasonFor { read(zip("word/document.xml" to " ".repeat(90_000_000))) })
        assertEquals(tooLarge, reasonFor { read(ByteArray(50_000_001) { 65 }) })
    }
}
