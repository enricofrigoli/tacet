package app.tacet.chat.update

import app.tacet.chat.provider.TinyServer
import app.tacet.chat.settings.Settings
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {

    private fun version(text: String) = Version.of(text)!!
    private fun file(version: String) = "https://github.com/someone/tacet/releases/download/v$version/tacet-$version.apk"
    private fun entry(tag: String, vararg files: String, draft: Boolean = false) =
        """{"tag_name":"$tag","draft":$draft,"prerelease":true,"assets":[${files.joinToString { """{"browser_download_url":"$it"}""" }}]}"""

    @Test
    fun `compares versions by their numbers`() {
        assertTrue(version("0.10") > version("v0.9"))
        assertTrue(version("1.0") > version("0.99.9"))
        assertTrue(version("0.9.1") > version("0.9"))
        assertEquals(version("0.9"), version("0.9.0"))
        assertEquals(version("0.9").hashCode(), version("0.9.0").hashCode())
        for (text in listOf("", "v", "0.9-beta", "0..9", "0.9.", "x0.9", "1.2.3.4.5", "99999999999")) assertNull(text, Version.of(text))
    }

    @Test
    fun `finds the newest version that has a file at GitHub`() {
        val list = listOf(
            entry("v0.9", file("0.9")),
            entry("v0.11", "https://github.com/someone/tacet/releases/download/v0.11/tacet.apk.sha256"),
            entry("v0.10", "https://github.com/x/SHA256SUMS", file("0.10")),
            entry("v0.12", file("0.12"), draft = true),
            entry("v0.13", "https://github.com.evil.example/tacet.apk", "http://github.com/tacet.apk", "javascript:1.apk"),
            entry("nightly", file("9")),
        ).joinToString(",", "[", "]")
        assertEquals(Release(version("0.10"), file("0.10")), Releases.newestIn(list))
        assertNull(Releases.newestIn("[]"))
        assertThrows(IOException::class.java) { Releases.newestIn("""{"message":"Not Found"}""") }
        assertThrows(IOException::class.java) { Releases.newestIn("<html>") }
    }

    @Test
    fun `asks without a key and says nothing about the user`() = TinyServer().use { server ->
        val releases = Releases(Releases.at(server.address.toHttpUrl()))
        server.respond(200, "application/json", "[${entry("v0.9", file("0.9"))}]")
        assertEquals(version("0.9"), runBlocking { releases.newest() }!!.version)
        val request = server.nextRequest()
        assertEquals("GET /api/v1/releases?per_page=20 HTTP/1.1", request.line)
        assertEquals("Tacet", request.headers["user-agent"])
        assertFalse("authorization" in request.headers)
        server.respond(302, "text/plain", "", "Location: https://example.com/")
        assertThrows(IOException::class.java) { runBlocking { releases.newest() } }
        Unit
    }

    @Test
    fun `checks once a day and tells about a version once`() = runBlocking {
        var now = 1_000_000_000L
        var settings = Settings()
        var answer: () -> Release? = { Release(version("0.10"), file("0.10")) }
        var requests = 0
        val updates = UpdateCheck(version("0.9"), { requests++; answer() }, { settings = it(settings) }, { now })

        updates.checkIfDue(settings.copy(checksForUpdates = false))
        assertEquals(0, requests)
        updates.checkIfDue(settings)
        updates.checkIfDue(settings)
        assertEquals(1, requests)
        assertEquals(version("0.10"), updates.toAnnounce(settings)!!.version)

        settings = settings.copy(postponed = version("0.10"))
        assertNull(updates.toAnnounce(settings))
        assertEquals(version("0.10"), updates.updateIn(settings)!!.version)

        now += 24 * 60 * 60 * 1_000L
        answer = { Release(version("0.11"), file("0.11")) }
        updates.checkIfDue(settings)
        assertEquals(version("0.11"), updates.toAnnounce(settings)!!.version)
        // After the update, there is nothing left to say.
        assertNull(UpdateCheck(version("0.11"), { null }, {}).updateIn(settings))

        // Without the internet, it tries again after an hour. What was found stays.
        now += 25 * 60 * 60 * 1_000L
        answer = { throw IOException() }
        updates.checkIfDue(settings)
        updates.checkIfDue(settings)
        assertEquals(3, requests)
        assertEquals(UpdateCheck.State.FAILED, updates.state.value)
        assertEquals(version("0.11"), settings.foundRelease!!.version)
        now += 61 * 60 * 1_000L
        updates.checkIfDue(settings)
        assertEquals(4, requests)

        // The clock was wrong before.
        settings = settings.copy(lastUpdateCheck = now + 1_000_000_000L)
        now += 61 * 60 * 1_000L
        updates.checkIfDue(settings)
        assertEquals(5, requests)
    }
}
