package app.tacet.chat

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IncomingTest {

    private val incoming = Incoming()
    private val photo = Uri.parse("content://photos/1")

    private fun shared(action: String, fill: Intent.() -> Unit): Incoming.Item? {
        incoming.share(Intent(action).apply(fill))
        return incoming.take()
    }

    @Test
    fun takesTextAndImages() {
        assertEquals(Incoming.Item("Hi", isShared = true), shared(Intent.ACTION_SEND) { putExtra(Intent.EXTRA_TEXT, "Hi") })
        assertEquals(
            Incoming.Item("Look", listOf(photo), isShared = true),
            shared(Intent.ACTION_SEND) { putExtra(Intent.EXTRA_TEXT, "Look").putExtra(Intent.EXTRA_STREAM, photo) },
        )
        assertEquals(
            Incoming.Item(files = listOf(photo, photo), isShared = true),
            shared(Intent.ACTION_SEND_MULTIPLE) { putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(photo, photo)) },
        )
        assertEquals(
            Incoming.Item("selected", isShared = true),
            shared(Intent.ACTION_PROCESS_TEXT) { putExtra(Intent.EXTRA_PROCESS_TEXT, "selected" as CharSequence) },
        )
        assertNull(incoming.waiting)
    }

    @Test
    fun ignoresEverythingElse() {
        assertNull(shared(Intent.ACTION_MAIN) { putExtra(Intent.EXTRA_TEXT, "Hi") })
        assertNull(shared(Intent.ACTION_SEND) { putExtra(Intent.EXTRA_TEXT, " ") })
        // Something of another kind under the same name.
        assertNull(shared(Intent.ACTION_SEND) { putExtra(Intent.EXTRA_STREAM, "not an address") })
        assertNull(shared(Intent.ACTION_SEND_MULTIPLE) { putExtra(Intent.EXTRA_STREAM, 7) })
    }
}
