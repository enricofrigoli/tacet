package app.tacet.chat.update

import app.tacet.chat.provider.KeyedHttp
import app.tacet.chat.provider.flag
import app.tacet.chat.provider.objectsAt
import app.tacet.chat.provider.text
import java.io.IOException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A version such as `0.9` or `1.2.1`. A tag has a `v` in front of it. */
class Version private constructor(private val parts: List<Int>) : Comparable<Version> {

    override fun compareTo(other: Version): Int {
        for (i in 0 until maxOf(parts.size, other.parts.size)) {
            val difference = parts.getOrElse(i) { 0 }.compareTo(other.parts.getOrElse(i) { 0 })
            if (difference != 0) return difference
        }
        return 0
    }

    override fun equals(other: Any?) = other is Version && compareTo(other) == 0
    override fun hashCode() = parts.dropLastWhile { it == 0 }.hashCode()
    override fun toString() = parts.joinToString(".")

    companion object {
        private val FORM = Regex("v?(\\d{1,6}(?:\\.\\d{1,6}){0,3})")

        fun of(text: String): Version? =
            FORM.matchEntire(text)?.let { match -> Version(match.groupValues[1].split('.').map { it.toInt() }) }
    }
}

/** A published version and the address of its file. */
data class Release(val version: Version, val download: String)

/**
 * The published versions of this app on GitHub.
 *
 * The request says nothing about the user, not even which version they have.
 */
class Releases internal constructor(private val http: KeyedHttp) {

    constructor() : this(at("https://api.github.com/repositories/$REPOSITORY".toHttpUrl()))

    /** Null when nothing is published yet. */
    suspend fun newest(): Release? {
        // "The latest release" of GitHub leaves out early versions, so the app reads the list.
        val answer = http.getText("releases", apiKey = null, "per_page" to "20")
        if (!answer.isSuccessful) throw IOException("GitHub answered with ${answer.status}")
        return newestIn(answer.body)
    }

    companion object {
        /** GitHub's number for the repository. It stays the same when the repository gets another name or owner. */
        private const val REPOSITORY = 1_510_012_024

        internal fun at(address: HttpUrl) =
            KeyedHttp(address, headersOf("User-Agent", "Tacet", "Accept", "application/vnd.github+json"))

        internal fun newestIn(body: String): Release? {
            val list = try {
                Json.parseToJsonElement(body) as? JsonArray
            } catch (_: SerializationException) {
                null
            } ?: throw IOException("GitHub sent something else")
            return list.filterIsInstance<JsonObject>().filterNot { it.flag("draft") }.mapNotNull(::release).maxByOrNull { it.version }
        }

        private fun release(entry: JsonObject): Release? {
            val version = entry.text("tag_name")?.let(Version::of) ?: return null
            val download = entry.objectsAt("assets").orEmpty()
                .mapNotNull { it.text("browser_download_url") }
                .firstOrNull(::isOurs) ?: return null
            return Release(version, download)
        }

        /** The browser opens this address, so it has to be a file at GitHub. */
        fun isOurs(address: String): Boolean {
            val url = address.toHttpUrlOrNull() ?: return false
            return url.isHttps && url.host == "github.com" && url.encodedPath.endsWith(".apk")
        }
    }
}
