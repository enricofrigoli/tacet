package app.tacet.chat.provider

import app.tacet.chat.provider.Problem.Kind
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.Headers
import okhttp3.Response

/** Understands one streamed reply in the format of one provider. */
internal interface ReplyReader {

    /** Turns one `data:` payload into events. [ChatEvent.Finished] or [ChatEvent.Failed] ends the reply. */
    fun accept(data: String): List<ChatEvent>

    /** Says how the reply ended when the stream is over and no event has said so. */
    fun end(): ChatEvent

    /** Whether something important comes after the last event, in the trailer of the answer. */
    val needsTrailer: Boolean get() = false

    fun acceptTrailer(trailer: Headers) = Unit
}

/**
 * Runs the call that [open] prepares, both away from the screen's thread, and emits the reply as it arrives. Cancelling the collector closes the
 * connection. [problemOf] can explain errors that are more than ordinary trouble with the network.
 */
internal fun replyTo(
    open: suspend () -> Call,
    reply: ReplyReader,
    problemOf: (IOException) -> Problem? = { null },
    problemIn: (status: Int, body: String) -> Problem,
): Flow<ChatEvent> = channelFlow {
    val running = AtomicReference<Call>()
    val reading = launch(Dispatchers.IO) {
        val prepare = suspend {
            open().also {
                running.set(it)
                // Stop could have been pressed just before there was something to cancel.
                currentCoroutineContext().ensureActive()
            }
        }
        read(prepare, reply, problemOf, problemIn) { send(it) }
    }
    try {
        reading.join()
    } finally {
        // Runs when the user presses Stop. It also frees the thread that waits for the next line.
        running.get()?.cancel()
    }
}

private suspend fun read(
    open: suspend () -> Call,
    reply: ReplyReader,
    problemOf: (IOException) -> Problem?,
    problemIn: (status: Int, body: String) -> Problem,
    emit: suspend (ChatEvent) -> Unit,
) {
    var answered = false
    try {
        open().execute().use { response ->
            answered = true
            val isStream = response.header("Content-Type").orEmpty().startsWith("text/event-stream")
            if (!response.isSuccessful || !isStream) {
                emit(ChatEvent.Failed(problemIn(response.code, response.body.string())))
                return
            }
            val source = response.body.source()
            val events = SseReader { source.readUtf8Line() }
            while (true) {
                val data = events.next() ?: break
                if (data == "[DONE]") break
                for (event in reply.accept(data)) {
                    emit(event)
                    if (event is ChatEvent.Failed || event is ChatEvent.Finished) return
                }
            }
            if (reply.needsTrailer) trailerOf(response)?.let(reply::acceptTrailer)
            emit(reply.end())
        }
    } catch (e: IOException) {
        emit(ChatEvent.Failed(problemOf(e) ?: Problem(if (answered) Kind.CONNECTION_LOST else Kind.UNREACHABLE)))
    }
}

/** The reply is complete without the trailer, so trouble with it does not matter and it gets little time. */
private fun trailerOf(response: Response): Headers? = try {
    val source = response.body.source()
    source.timeout().timeout(5, TimeUnit.SECONDS)
    // The trailer arrives only after the very end of the body.
    while (source.readUtf8Line() != null) Unit
    response.trailers()
} catch (_: IOException) {
    null
}
