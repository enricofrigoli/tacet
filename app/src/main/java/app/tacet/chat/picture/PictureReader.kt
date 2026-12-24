package app.tacet.chat.picture

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import app.tacet.chat.provider.Picture
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Reads images that the user chose or that another app shared. */
class PictureReader(private val files: ContentResolver) {

    /** Returns null when the file is not an image or cannot be read. */
    suspend fun read(file: Uri): Picture? = withContext(Dispatchers.IO) {
        // Another app must not be able to name a file that only this app can read.
        if (file.scheme != ContentResolver.SCHEME_CONTENT) return@withContext null
        try {
            pictureFrom(ImageDecoder.createSource(files, file))
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            // The other app has no right to its own file any more, or it crashed. That must not end this app too.
            null
        }
    }
}

/**
 * Paints the image again and keeps nothing but what can be seen. The place, the time and the camera that are noted in a
 * photo are gone after that.
 */
internal fun pictureFrom(source: ImageDecoder.Source): Picture {
    val image = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val (width, height) = info.size.width to info.size.height
        val longest = maxOf(width, height)
        if (longest > MAX_EDGE) {
            decoder.setTargetSize((width * MAX_EDGE / longest).coerceAtLeast(1), (height * MAX_EDGE / longest).coerceAtLeast(1))
        }
    }
    val painted = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
    Canvas(painted).run {
        // A JPEG has no transparent parts. They would turn black.
        drawColor(Color.WHITE)
        drawBitmap(image, 0f, 0f, null)
    }
    image.recycle()
    return pictureOf(painted)
}

/** [painted] must come from this app itself, like the image above or a page of a PDF, so that it hides nothing. */
internal fun pictureOf(painted: Bitmap): Picture {
    for (quality in QUALITIES) {
        val out = ByteArrayOutputStream()
        painted.compress(Bitmap.CompressFormat.JPEG, quality, out)
        if (out.size() <= MAX_BYTES || quality == QUALITIES.last()) return Picture(out.toByteArray())
    }
    error("The last quality always returns")
}

/** Enough to read a photographed page. Most models make larger images smaller anyway, and each one costs more. */
private const val MAX_EDGE = 2048

/** Every later message sends the image again. */
private const val MAX_BYTES = 1_500_000
private val QUALITIES = listOf(88, 75, 60, 40)
