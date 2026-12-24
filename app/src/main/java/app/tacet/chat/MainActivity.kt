package app.tacet.chat

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.WindowManager
import android.view.autofill.AutofillManager
import android.view.contentcapture.ContentCaptureManager
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextClassifier
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.tacet.chat.settings.Settings
import app.tacet.chat.settings.confirmIdentity
import app.tacet.chat.ui.LockGate
import app.tacet.chat.ui.MAX_PICTURES
import app.tacet.chat.ui.PdfPrinter
import app.tacet.chat.ui.Printout
import app.tacet.chat.ui.Tacet
import app.tacet.chat.ui.TacetTheme
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private val parts get() = (application as TacetApp).parts

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Android would analyse what is on the screen and what is selected. Dialogs are windows of their own, so these
        // switches belong to the whole activity and not to its window.
        getSystemService(ContentCaptureManager::class.java)?.isContentCaptureEnabled = false
        getSystemService(TextClassificationManager::class.java).setTextClassifier(TextClassifier.NO_OP)

        lifecycleScope.launch {
            combine(parts.settings.settings.filterNotNull(), parts.chat.current, ::Pair)
                .collect { (settings, chat) -> protectWindow(settings, chat.isTemporary) }
        }
        setContent {
            val settings by parts.settings.settings.collectAsStateWithLifecycle()
            TacetTheme(settings?.usesWallpaperColors == true) {
                LockGate(settings, parts.lock, ::confirmIdentity) {
                    settings?.let {
                        Tacet(
                            parts, it, ::confirmIdentity, ::chooseNewBackup, ::chooseBackup, ::chooseImages, ::chooseDocuments, ::chooseNewPdf,
                        )
                    }
                }
            }
        }
        // After a rotation, the chat that is open now matters and not the one from the notification.
        if (savedInstanceState == null) receive(intent)
    }

    /**
     * Keeps password managers away from keys and chats. Compose asks for the autofill service at every text box and does not
     * look at `importantForAutofill`. The service of a context without a screen does nothing. The one of the application
     * would not help, because it looks for the activity in front.
     */
    override fun getSystemService(name: String): Any? {
        val isAutofill = name == getSystemServiceName(AutofillManager::class.java)
        return if (isAutofill) withoutScreen.getSystemService(name) else super.getSystemService(name)
    }

    private val withoutScreen by lazy { applicationContext.createAttributionContext(null) }

    // All of these are part of the activity and not of a screen. The app lock can close the screens while a file is chosen.
    private val newBackup = registerForActivityResult(CreateDocument(BACKUP_TYPE)) { file ->
        if (file != null) parts.backups.chooseForExport(file)
    }
    private val oldBackup = registerForActivityResult(OpenDocument()) { file ->
        if (file != null) parts.backups.chooseForImport(file)
    }

    /** Android shows the photos itself. The app gets only the chosen ones, so it needs no permission. */
    private val images = registerForActivityResult(PickMultipleVisualMedia(MAX_PICTURES)) { parts.incoming.choose(it) }

    /** The app may read only the chosen files, and any kind can be chosen because many have no proper type. */
    private val documents = registerForActivityResult(OpenMultipleDocuments()) { parts.incoming.choose(it) }

    private fun chooseDocuments() = documents.launch(arrayOf("*/*"))

    private fun chooseImages() = images.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))

    private val newPdf = registerForActivityResult(CreateDocument(PDF_TYPE)) { file ->
        val printout = parts.toPrint
        parts.toPrint = null
        if (file != null) lifecycleScope.launch { savePdf(printout, file) }
    }

    private fun chooseNewPdf(printout: Printout) {
        parts.toPrint = printout
        newPdf.launch(printout.fileName)
    }

    /** Without a [printout], Android has ended the app while the file was chosen. */
    private suspend fun savePdf(printout: Printout?, file: Uri) {
        var isSaved = false
        try {
            if (printout != null) {
                val pdf = PdfPrinter(this).print(printout)
                try {
                    withContext(Dispatchers.IO) { contentResolver.openOutputStream(file, "wt")?.use(pdf::writeTo) ?: throw IOException() }
                } finally {
                    pdf.close()
                }
                isSaved = true
            }
        } catch (_: IOException) {
            // The message below says it.
        } catch (_: SecurityException) {
            // The other app took back the right to write.
        } finally {
            if (!isSaved) deleteEmpty(file)
        }
        Toast.makeText(this, if (isSaved) R.string.pdf_saved else R.string.pdf_not_saved, Toast.LENGTH_SHORT).show()
    }

    /** Android has already created the file when it lets the app write to it. */
    private fun deleteEmpty(file: Uri) = try {
        DocumentsContract.deleteDocument(contentResolver, file)
    } catch (_: Exception) {
        // Not every place can delete files. Then an empty one stays.
        false
    }

    private fun chooseNewBackup() = newBackup.launch("tacet-${LocalDate.now()}.db")

    private fun chooseBackup() = oldBackup.launch(arrayOf("*/*"))

    private fun protectWindow(settings: Settings, isTemporary: Boolean) {
        val secure = if (settings.blocksScreenshots) WindowManager.LayoutParams.FLAG_SECURE else 0
        window.setFlags(secure, WindowManager.LayoutParams.FLAG_SECURE)
        // Android saves a picture of the app for the list of recent apps. The lock does not cover it, and nothing
        // of a temporary chat may be saved.
        setRecentsScreenshotEnabled(!settings.isLockOn && !settings.blocksScreenshots && !isTemporary)
    }

    override fun onStart() {
        super.onStart()
        parts.lock.onShown()
        parts.deleteOldChats()
        parts.checkForUpdates()
    }

    override fun onStop() {
        super.onStop()
        // A rotation also stops the activity, but the user never left.
        if (!isChangingConfigurations) parts.lock.onHidden()
    }

    override fun onDestroy() {
        super.onDestroy()
        // The user closed the app, for example in the list of recent apps. Android itself may keep it in memory.
        if (isFinishing) {
            parts.chat.closeTemporary()
            parts.toPrint = null
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    private fun receive(intent: Intent) {
        openChatFrom(intent)
        // From the list of recent apps, Android repeats the intent that the app was once started with.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) parts.incoming.share(intent)
    }

    /** A tap on "Reply ready" opens the chat that it belongs to. */
    private fun openChatFrom(intent: Intent) {
        val chatId = intent.getLongExtra(CHAT, 0)
        if (chatId == 0L) return
        lifecycleScope.launch { parts.chat.open(chatId) }
    }

    companion object {
        const val CHAT = "chat"
        private const val PDF_TYPE = "application/pdf"
        private const val BACKUP_TYPE = "application/octet-stream"
    }
}
