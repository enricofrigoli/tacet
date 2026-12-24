package app.tacet.chat

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Holds text, images and documents from outside until a chat is on the screen, because the app can be locked or have no key yet.
 *
 * They only ever end up in the message box. Nothing is sent before the user has seen it and sends it.
 */
class Incoming {
    data class Item(
        val text: String = "",
        val files: List<Uri> = emptyList(),
        /** Whether it came from another app. That starts a new chat, and chosen files belong to the open one. */
        val isShared: Boolean,
    )

    var waiting by mutableStateOf<Item?>(null)
        private set

    fun choose(files: List<Uri>) {
        if (files.isNotEmpty()) waiting = Item(files = files, isShared = false)
    }

    /** Takes what the share menu or the menu for selected text hands over. Other intents have nothing to do with this. */
    fun share(intent: Intent) {
        val text = when (intent.action) {
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
            else -> return
        }
        val files = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        if (!text.isNullOrBlank() || files.isNotEmpty()) waiting = Item(text?.toString().orEmpty(), files, isShared = true)
    }

    fun take(): Item? = waiting.also { waiting = null }
}
