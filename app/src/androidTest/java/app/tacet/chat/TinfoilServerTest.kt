package app.tacet.chat

import app.tacet.chat.provider.KeyCheck
import app.tacet.chat.provider.ModelList
import app.tacet.chat.provider.Problem.Kind
import app.tacet.chat.provider.direct.DirectClient
import app.tacet.chat.provider.direct.TinfoilApi
import app.tacet.chat.provider.direct.TinfoilServer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.tinfoil.Trust

/** Checks Tinfoil's real server, so it needs the internet. The key is made up. */
class TinfoilServerTest {

    private fun clientOf(server: TinfoilServer) =
        DirectClient(TinfoilApi(), server::connect, { MADE_UP }, publicModels = null, TinfoilServer::problemOf)

    @Test
    fun acceptsTheServerThatRunsThePublishedCode() = runBlocking {
        withTimeout(60_000) {
            val client = clientOf(TinfoilServer())
            client.loadModels()
            val models = (client.models.value as ModelList.Loaded).models
            assertTrue(models.any { it.id == "gpt-oss-120b" && it.priceIn != null })
            val refused = client.checkKey(MADE_UP) as KeyCheck.Refused
            assertEquals(Kind.KEY_REJECTED, refused.problem.kind)
        }
    }

    /** The server is genuine here, but it runs other code than expected. */
    @Test
    fun refusesAServerThatRunsOtherCode() = runBlocking {
        withTimeout(60_000) {
            val other = "tinfoilsh/confidential-gpt-oss-120b"
            val client = clientOf(TinfoilServer(Trust.EitherPin(repo = other, project = other)))
            val refused = client.checkKey(MADE_UP) as KeyCheck.Refused
            assertEquals(refused.problem.detail, Kind.NOT_VERIFIED, refused.problem.kind)
            client.loadModels()
            assertEquals(Kind.NOT_VERIFIED, (client.models.value as ModelList.Failed).problem.kind)
        }
    }

    @Test
    fun ordinaryTroubleIsNotCalledAFailedCheck() = assertNull(TinfoilServer.problemOf(java.io.IOException("made-up")))

    private companion object {
        const val MADE_UP = "tk_made_up_0123456789"
    }
}
