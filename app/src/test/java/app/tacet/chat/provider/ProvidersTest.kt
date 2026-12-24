package app.tacet.chat.provider

import app.tacet.chat.chat.ScriptedProvider
import app.tacet.chat.provider.Problem.Kind
import app.tacet.chat.provider.ProviderId.ANTHROPIC
import app.tacet.chat.provider.ProviderId.OPENAI
import app.tacet.chat.provider.ProviderId.OPENROUTER
import app.tacet.chat.settings.Settings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProvidersTest {

    private val clients = ProviderId.entries.associateWith { ScriptedProvider() }
    private val keys = mutableSetOf(OPENROUTER, ANTHROPIC)
    private var settings: Settings? = Settings()
    private val providers = Providers(clients, { if (it in keys) "1a2b" else null }, { settings?.allows(it) == true })
    private val request = ChatRequest("some/model", listOf(ChatTurn(Role.USER, "Hi")))

    private fun ask(provider: ProviderId) = runBlocking { providers.stream(provider, request).toList() }

    @Test
    fun `offers the providers that have a key and are allowed`() = runBlocking {
        assertTrue(providers.models.first().isEmpty())
        providers.loadModels()
        assertEquals(setOf(OPENROUTER, ANTHROPIC), providers.models.first().keys)
        assertFalse(providers.canUse(OPENAI))

        settings = Settings(allows30Days = false)
        providers.loadModels()
        assertEquals(setOf(OPENROUTER), providers.models.first().keys)
    }

    @Test
    fun `hands a request only to its own provider`() {
        clients.getValue(ANTHROPIC).next = flowOf(ChatEvent.Text("Hello"))
        assertEquals(listOf(ChatEvent.Text("Hello")), ask(ANTHROPIC))
        assertEquals(mapOf(ANTHROPIC to 1), clients.mapValues { it.value.requests.size }.filterValues { it > 0 })
    }

    @Test
    fun `sends nothing to a provider that the settings do not allow`() {
        val refused = listOf(ChatEvent.Failed(Problem(Kind.NOT_ALLOWED)))
        settings = Settings(allows30Days = false)
        assertEquals(listOf(refused, refused), listOf(ask(ANTHROPIC), ask(OPENAI)))
        // Also not before the settings are known.
        settings = null
        for (provider in ProviderId.entries) assertEquals(provider.name, refused, ask(provider))
        assertTrue(clients.values.all { it.requests.isEmpty() })
    }
}
