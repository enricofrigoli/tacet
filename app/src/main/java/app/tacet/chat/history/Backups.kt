package app.tacet.chat.history

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Exports and imports chats, one step at a time. Call everything from the main thread.
 *
 * It belongs to the app and not to a screen, because the app lock can close every screen while the user is
 * choosing a file.
 */
class Backups(
    private val files: ContentResolver,
    private val folder: File,
    private val chats: ChatBackup,
    private val scope: CoroutineScope,
) {
    sealed interface Step {
        /** The user chose [file]. [wasWrong] is true when the last passphrase did not open it. */
        data class NeedsPassphrase(val file: Uri, val isExport: Boolean, val wasWrong: Boolean = false) : Step
        data class Working(val isExport: Boolean) : Step
        data object Exported : Step
        data class Finished(val result: Imported) : Step
        data class Failed(val isExport: Boolean, val needsNewerApp: Boolean = false) : Step
    }

    /** Null when nothing is going on. */
    var step by mutableStateOf<Step?>(null)
        private set

    fun chooseForExport(file: Uri) {
        step = Step.NeedsPassphrase(file, isExport = true)
    }

    fun chooseForImport(file: Uri) {
        step = Step.NeedsPassphrase(file, isExport = false)
    }

    fun start(passphrase: String) {
        val (file, isExport) = step as? Step.NeedsPassphrase ?: return
        step = Step.Working(isExport)
        scope.launch {
            step = try {
                if (isExport) export(file, passphrase) else Step.Finished(import(file, passphrase))
            } catch (e: BackupException) {
                when (e.reason) {
                    BackupException.Reason.UNREADABLE -> Step.NeedsPassphrase(file, isExport = false, wasWrong = true)
                    BackupException.Reason.NEWER_APP -> Step.Failed(isExport = false, needsNewerApp = true)
                }
            } catch (_: IOException) {
                failed(file, isExport)
            } catch (_: SecurityException) {
                failed(file, isExport)
            }
        }
    }

    /** Closes the last message, or gives up before anything was written. */
    fun close() {
        val left = step
        if (left is Step.Working) return
        step = null
        // Android has already created an empty file.
        if (left is Step.NeedsPassphrase && left.isExport) scope.launch { delete(left.file) }
    }

    private suspend fun export(target: Uri, passphrase: String): Step = withTemporaryFile { temporary ->
        chats.exportTo(temporary, passphrase)
        withContext(Dispatchers.IO) {
            val out = files.openOutputStream(target, "wt") ?: throw IOException("The file cannot be written")
            out.use { temporary.inputStream().use { from -> from.copyTo(it) } }
        }
        Step.Exported
    }

    private suspend fun import(source: Uri, passphrase: String): Imported = withTemporaryFile { temporary ->
        withContext(Dispatchers.IO) {
            val from = files.openInputStream(source) ?: throw IOException("The file cannot be read")
            from.use { temporary.outputStream().use { out -> it.copyTo(out) } }
        }
        chats.importFrom(temporary, passphrase)
    }

    /** The database library needs a real file. It holds the encrypted form only, and is gone afterwards. */
    private suspend fun <T> withTemporaryFile(work: suspend (File) -> T): T {
        val space = File(folder, "backup")
        fun clear() = space.deleteRecursively()
        try {
            withContext(Dispatchers.IO) {
                clear()
                space.mkdirs()
            }
            return work(File(space, "chats.db"))
        } finally {
            clear()
        }
    }

    /** Half a backup is worse than none, because it looks like one. */
    private suspend fun failed(file: Uri, isExport: Boolean): Step {
        if (isExport) delete(file)
        return Step.Failed(isExport)
    }

    private suspend fun delete(file: Uri) = withContext(Dispatchers.IO) {
        try {
            DocumentsContract.deleteDocument(files, file)
        } catch (_: Exception) {
            // Not every place for files lets apps delete. The user can still do it.
        }
        Unit
    }
}
