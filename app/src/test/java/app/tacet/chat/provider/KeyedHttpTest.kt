package app.tacet.chat.provider

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class KeyedHttpTest {

    private val http = KeyedHttp.forProvider(ProviderId.OPENROUTER, "api/v1")

    /** An ordinary client stands in for the checked connection. Nothing is sent. */
    private fun httpFor(id: ProviderId) =
        KeyedHttp.forProvider(id, "v1", checkedCalls = OkHttpClient().takeIf { id.privacy == Privacy.VERIFIED })

    private fun addressOf(path: String) = http.get(path, "key").request().url.toString()

    @Test
    fun `reaches the provider over HTTPS`() {
        assertEquals("https://openrouter.ai/api/v1/key", addressOf("key"))
        assertEquals(
            "https://openrouter.ai/api/v1/chat/completions",
            http.postJson("chat/completions", "key", "{}").request().url.toString(),
        )
    }

    @Test
    fun `each provider has its own host`() {
        val hosts = ProviderId.entries.map { httpFor(it).get("models", "key").request().url }
        assertEquals(
            listOf(
                "https://openrouter.ai/v1/models",
                "https://inference.tinfoil.sh/v1/models",
                "https://api.anthropic.com/v1/models",
                "https://api.openai.com/v1/models",
            ),
            hosts.map { it.toString() },
        )
    }

    @Test
    fun `a provider with a proof cannot be reached without checking it`() {
        assertThrows(IllegalArgumentException::class.java) { KeyedHttp.forProvider(ProviderId.TINFOIL, "v1") }
    }

    @Test
    fun `sends no key to public addresses`() {
        assertNull(http.get("models", apiKey = null).request().header("Authorization"))
    }

    @Test
    fun `cannot be pointed at another host`() {
        for (id in ProviderId.entries) {
            for (path in listOf("//evil.example/x", "https://evil.example/x", "@evil.example/x", "../../x")) {
                assertEquals(path, id.host, httpFor(id).get(path, "key").request().url.host)
            }
        }
    }
}
