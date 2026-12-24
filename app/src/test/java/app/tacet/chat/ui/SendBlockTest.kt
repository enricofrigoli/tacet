package app.tacet.chat.ui

import app.tacet.chat.chat.ModelChoice
import app.tacet.chat.provider.ModelInfo
import app.tacet.chat.provider.ModelList
import app.tacet.chat.provider.Picture
import app.tacet.chat.provider.ProviderId
import org.junit.Assert.assertEquals
import org.junit.Test

class SendBlockTest {

    private fun model(id: String, sees: Boolean) =
        ModelInfo(ProviderId.TINFOIL, id, id, 1_000, null, null, emptyList(), null, seesPictures = sees)
    private val lists = mapOf(ProviderId.TINFOIL to ModelList.Loaded(listOf(model("sees", true), model("blind", false))))
    private fun choice(id: String) = ModelChoice(ProviderId.TINFOIL, id)

    @Test
    fun `images go only to a model that can see them, and not too many`() {
        val picture = Picture(ByteArray(1_000_000))
        assertEquals(null, lists.blockFor(choice("blind"), emptyList()))
        assertEquals(SendBlock.BLIND, lists.blockFor(choice("blind"), listOf(picture)))
        assertEquals(null, lists.blockFor(choice("sees"), List(40) { picture }))
        assertEquals(SendBlock.TOO_MANY_IMAGES, lists.blockFor(choice("sees"), List(41) { picture }))
        assertEquals(null, emptyMap<ProviderId, ModelList>().blockFor(choice("unknown"), listOf(picture)))
    }

    @Test
    fun `a search needs a model that can do it`() {
        assertEquals(SendBlock.NO_SEARCH, lists.blockFor(choice("blind"), emptyList(), searchesWeb = true))
        val able = mapOf(ProviderId.TINFOIL to ModelList.Loaded(listOf(model("able", false).copy(canSearch = true))))
        assertEquals(null, able.blockFor(choice("able"), emptyList(), searchesWeb = true))
        assertEquals(null, emptyMap<ProviderId, ModelList>().blockFor(choice("unknown"), emptyList(), searchesWeb = true))
    }

    @Test
    fun `only a chat that is far too long is held back`() {
        assertEquals(null, lists.blockFor(choice("blind"), emptyList(), tokens = 1_400))
        assertEquals(SendBlock.TOO_LONG, lists.blockFor(choice("blind"), emptyList(), tokens = 1_500))
        assertEquals(null, emptyMap<ProviderId, ModelList>().blockFor(choice("unknown"), emptyList(), tokens = 1_500))
    }
}
