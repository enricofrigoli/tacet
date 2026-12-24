package app.tacet.chat.picture

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import app.tacet.chat.EmulatorTests
import app.tacet.chat.provider.Picture
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureReaderTest {

    private val file = File.createTempFile("photo", ".jpg", EmulatorTests.app.cacheDir)

    private fun save(image: Bitmap, format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG) =
        file.outputStream().use { image.compress(format, 95, it) }

    private fun read(): Picture = try {
        pictureFrom(ImageDecoder.createSource(ByteBuffer.wrap(file.readBytes())))
    } finally {
        file.delete()
    }

    private fun Picture.bitmap() = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)

    @Test
    fun removesThePlaceAndTurnsThePhoto() {
        val photo = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)
        Canvas(photo).run {
            drawColor(Color.BLUE)
            drawRect(0f, 0f, 200f, 200f, Paint().apply { color = Color.RED })
        }
        save(photo)
        ExifInterface(file.path).run {
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "48/1,8/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            setAttribute(ExifInterface.TAG_MAKE, "SecretCamera")
            // The camera was held upright.
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        assertTrue("SecretCamera" in file.readBytes().toString(Charsets.ISO_8859_1))

        val picture = read()
        val text = picture.jpeg.toString(Charsets.ISO_8859_1)
        for (mark in listOf("SecretCamera", "Exif", "GPS", "http")) assertTrue(mark, mark !in text)
        val turned = picture.bitmap()
        assertEquals(200 to 400, turned.width to turned.height)
        assertTrue(Color.red(turned.getPixel(100, 50)) > 200)
        assertTrue(Color.blue(turned.getPixel(100, 350)) > 200)
    }

    @Test
    fun keepsImagesSmallEnoughToSend() {
        // Noise is the worst case for a JPEG.
        val noise = Bitmap.createBitmap(3000, 4000, Bitmap.Config.ARGB_8888)
        val random = Random(1)
        noise.setPixels(IntArray(12_000_000) { random.nextInt() or (0xFF shl 24) }, 0, 3000, 0, 0, 3000, 4000)
        save(noise)
        val picture = read()
        assertTrue("${picture.jpeg.size}", picture.jpeg.size < 1_900_000)
        assertEquals(1536 to 2048, picture.bitmap().run { width to height })
    }

    @Test
    fun paintsTransparentPartsWhite() {
        save(Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888), Bitmap.CompressFormat.PNG)
        assertEquals(Color.WHITE, read().bitmap().getPixel(10, 10))
    }

    @Test
    fun refusesWhatIsNoImageAndItsOwnFiles() = runBlocking {
        file.writeText("not an image")
        assertThrows(IOException::class.java) { read() }
        val reader = PictureReader(EmulatorTests.app.contentResolver)
        save(Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888))
        // Another app could name a private file of this app.
        assertNull(reader.read(Uri.fromFile(file)))
        assertNull(reader.read(Uri.parse("content://nobody.has.this/1")))
        file.delete()
        Unit
    }
}
