package app.tacet.chat.document

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParserException

/** Reads documents that the user chose or that another app shared. Everything happens on the phone. */
class DocumentReader(private val files: ContentResolver) {

    /** Whether the other app calls the file an image. Those go to `PictureReader`. */
    suspend fun isImage(file: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            files.getType(file).orEmpty().startsWith("image/")
        } catch (_: RuntimeException) {
            false
        }
    }

    /** Throws a [DocumentException] when the file cannot be used. With [asImages], a PDF becomes images of its pages. */
    suspend fun read(file: Uri, asImages: Boolean = false): Document = withContext(Dispatchers.IO) {
        // Another app must not be able to name a file that only this app can read.
        if (file.scheme != ContentResolver.SCHEME_CONTENT) throw DocumentException(DocumentException.Reason.UNREADABLE)
        try {
            copyOf(file).use { documentFrom(nameOf(file), it, asImages) }
        } catch (e: DocumentException) {
            throw e
        } catch (e: IOException) {
            throw DocumentException(DocumentException.Reason.UNREADABLE, e)
        } catch (e: RuntimeException) {
            // The other app has no right to its own file any more, or it crashed. That must not end this app too.
            throw DocumentException(DocumentException.Reason.UNREADABLE, e)
        }
    }

    private fun nameOf(file: Uri): String {
        val name = files.query(file, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        return name.orEmpty().filterNot { it.isISOControl() }.trim().take(MAX_NAME).ifEmpty { "Document" }
    }

    /**
     * Copies the file into memory. Reading a PDF means jumping back and forth, which files from the internet do not
     * allow, and a copy on the disk would leave traces.
     */
    private fun copyOf(file: Uri): ParcelFileDescriptor {
        val memory = try {
            Os.memfd_create("document", 0)
        } catch (e: ErrnoException) {
            throw IOException(e)
        }
        try {
            val input = files.openInputStream(file) ?: throw IOException("Nothing to read")
            input.use {
                val output = FileOutputStream(memory)
                val buffer = ByteArray(64 * 1024)
                var size = 0L
                while (true) {
                    val count = it.read(buffer)
                    if (count < 0) break
                    size += count
                    if (size > MAX_FILE_BYTES) throw DocumentException(DocumentException.Reason.TOO_LARGE)
                    output.write(buffer, 0, count)
                }
            }
            return ParcelFileDescriptor.dup(memory)
        } finally {
            Os.close(memory)
        }
    }
}

class DocumentException(val reason: Reason, cause: Throwable? = null) : IOException(reason.name, cause) {
    enum class Reason {
        /** Damaged, protected by a password, or of a kind that the app does not know. */
        UNREADABLE,
        TOO_LARGE,
    }
}

/** Looks at the content and not at the name, because names can be wrong. */
internal fun documentFrom(name: String, file: ParcelFileDescriptor, asImages: Boolean = false): Document {
    val start = file.bytes(limit = 1024).toString(Charsets.ISO_8859_1)
    val document = when {
        "%PDF-" in start -> readPdf(name, file, asImages)
        start.startsWith("PK\u0003\u0004") -> Document(name, officeText(file))
        else -> Document(name, plainText(file.bytes()) ?: throw DocumentException(DocumentException.Reason.UNREADABLE))
    }
    if (document.text.length > MAX_LETTERS) throw DocumentException(DocumentException.Reason.TOO_LARGE)
    // An empty file would only confuse the model.
    if (document.text.isBlank() && document.pages.isEmpty()) throw DocumentException(DocumentException.Reason.UNREADABLE)
    return document
}

private fun officeText(file: ParcelFileDescriptor): String {
    file.rewind()
    return try {
        readOffice(FileInputStream(file.fileDescriptor))
    } catch (e: XmlPullParserException) {
        throw DocumentException(DocumentException.Reason.UNREADABLE, e)
    } ?: throw DocumentException(DocumentException.Reason.UNREADABLE)
}

/** Null when it is no text. */
internal fun plainText(bytes: ByteArray): String? {
    fun startsWith(vararg mark: Int) = mark.indices.all { bytes.getOrNull(it) == mark[it].toByte() }
    val text = when {
        startsWith(0xFF, 0xFE) || startsWith(0xFE, 0xFF) -> bytes.decode(Charsets.UTF_16)
        0 in bytes -> null
        // Excel on Windows still writes CSV files in the old encoding.
        else -> bytes.decode(Charsets.UTF_8) ?: bytes.decode(Charset.forName("windows-1252"))
    }
    // Almost any bytes can be read in the old encoding. Other kinds of files show by their control characters.
    if (text == null || text.count { it.isISOControl() && it !in "\n\r\t\u000C" } > text.length / 100) return null
    // SQLite would end the text at a zero.
    return text.removePrefix("\uFEFF").replace("\r\n", "\n").replace("\u0000", "")
}

/** Null when the bytes do not fit the encoding. */
private fun ByteArray.decode(encoding: Charset): String? = try {
    encoding.newDecoder().decode(ByteBuffer.wrap(this)).toString()
} catch (_: CharacterCodingException) {
    null
}

private fun ParcelFileDescriptor.rewind() {
    Os.lseek(fileDescriptor, 0, OsConstants.SEEK_SET)
}

private fun ParcelFileDescriptor.bytes(limit: Int = Int.MAX_VALUE): ByteArray {
    rewind()
    return FileInputStream(fileDescriptor).readNBytes(limit)
}

private const val MAX_NAME = 120
private const val MAX_FILE_BYTES = 50_000_000L

/** About 500,000 tokens. Few models can read more, and the phone has to keep it too. */
private const val MAX_LETTERS = 2_000_000
