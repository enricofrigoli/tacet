package app.tacet.chat.provider

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * Sends requests to one provider and nowhere else.
 *
 * Callers give a path, never a full address, so an API key cannot be attached to a request for
 * another host. Redirects are not followed for the same reason.
 */
internal class KeyedHttp(
    private val base: HttpUrl,
    private val headers: Headers = headersOf(),
    /** How long the provider may say nothing. A long silence means trouble when it sends signs of life. */
    maxSilenceSeconds: Long = 90,
    /** Sends the requests over a connection to a server that was checked before. */
    checkedCalls: Call.Factory? = null,
) {

    private val calls: Call.Factory = checkedCalls ?: OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(maxSilenceSeconds, TimeUnit.SECONDS)
        .build()

    /** [apiKey] is null for public addresses. */
    fun get(path: String, apiKey: String?, vararg query: Pair<String, String>): Call =
        calls.newCall(request(path, apiKey, *query).get().build())

    fun postJson(path: String, apiKey: String, json: String): Call =
        calls.newCall(request(path, apiKey).post(json.toRequestBody(JSON)).build())

    private fun request(path: String, apiKey: String?, vararg query: Pair<String, String>): Request.Builder {
        val address = base.newBuilder().addPathSegments(path)
        query.forEach { (name, value) -> address.addQueryParameter(name, value) }
        val request = Request.Builder().url(address.build()).headers(headers)
        return if (apiKey == null) request else request.header("Authorization", "Bearer $apiKey")
    }

    /** Waits for the whole answer. Cancelling the coroutine closes the connection. */
    suspend fun getText(
        path: String,
        apiKey: String?,
        vararg query: Pair<String, String>,
    ): Answer = get(path, apiKey, *query).answer()

    suspend fun postText(path: String, apiKey: String, json: String): Answer = postJson(path, apiKey, json).answer()

    private suspend fun Call.answer(): Answer = suspendCancellableCoroutine { waiting ->
        val call = this
        waiting.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = waiting.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) = waiting.resumeWith(
                runCatching { response.use { Answer(it.code, it.isSuccessful, it.body.string()) } },
            )
        })
    }

    class Answer(val status: Int, val isSuccessful: Boolean, val body: String)

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()

        /** Always HTTPS, and always the host that belongs to [provider]. */
        fun forProvider(
            provider: ProviderId,
            basePath: String,
            headers: Headers = headersOf(),
            maxSilenceSeconds: Long = 90,
            checkedCalls: Call.Factory? = null,
        ): KeyedHttp {
            require(provider.privacy != Privacy.VERIFIED || checkedCalls != null) { "$provider needs a checked connection" }
            return KeyedHttp(
                HttpUrl.Builder().scheme("https").host(provider.host).addPathSegments(basePath).build(),
                headers,
                maxSilenceSeconds,
                checkedCalls,
            )
        }
    }
}
