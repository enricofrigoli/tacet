package app.tacet.chat.document

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import app.tacet.chat.picture.pictureOf
import app.tacet.chat.provider.Picture

/** More pages than this would cost too much as images, and every later message sends them again. */
const val MAX_PAGE_IMAGES = 20

/** Reads a PDF with Android's own reader. A scan has no text, so it always becomes images. */
internal fun readPdf(name: String, file: ParcelFileDescriptor, asImages: Boolean): Document =
    PdfRenderer(file.dup()).use { pdf ->
        val pages = if (asImages) emptyList() else List(pdf.pageCount) { pdf.textOf(it) }
        val isScan = pages.sumOf { page -> page.count { it.isLetterOrDigit() } } < pdf.pageCount * FEW_LETTERS
        if (isScan) {
            Document(name, "", List(minOf(pdf.pageCount, MAX_PAGE_IMAGES)) { pdf.imageOf(it) }, pdf.pageCount)
        } else {
            val text = pages.mapIndexed { i, page -> "[Page ${i + 1}]\n$page" }.joinToString("\n\n")
            Document(name, text, pageCount = pdf.pageCount)
        }
    }

private fun PdfRenderer.textOf(page: Int): String = openPage(page).use { open ->
    open.textContents.joinToString("\n") { it.text }.replace("\r\n", "\n")
        // Some files put characters without a meaning between the words.
        .filter { it == '\n' || it == '\t' || !(it.isISOControl() || it == '\uFFFE' || it == '\uFFFF') }
        .trim()
}

private fun PdfRenderer.imageOf(page: Int): Picture = openPage(page).use { open ->
    val scale = LONG_EDGE / maxOf(open.width, open.height)
    val image = Bitmap.createBitmap(
        (open.width * scale).toInt().coerceAtLeast(1), (open.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888,
    )
    image.eraseColor(Color.WHITE)
    open.render(image, null, Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
    pictureOf(image).also { image.recycle() }
}

/** A page of a scan can still have a number or a stamp with real letters. */
private const val FEW_LETTERS = 20
private const val LONG_EDGE = 1700f
