package app.tacet.chat.provider

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

// Everything here returns null for what is missing or has another form, because providers change their formats.

internal fun parse(json: String): JsonObject? = try {
    Json.parseToJsonElement(json) as? JsonObject
} catch (_: SerializationException) {
    null
}

/** All providers send their lists as `{"data": [...]}`. */
internal fun listIn(body: String): List<JsonObject>? = parse(body)?.objectsAt("data")

internal fun JsonObject.objectsAt(name: String): List<JsonObject>? =
    (this[name] as? JsonArray)?.filterIsInstance<JsonObject>()

internal fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
internal fun JsonObject.objectAt(name: String) = this[name] as? JsonObject
internal fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.number(name: String) = (this[name] as? JsonPrimitive)?.doubleOrNull
internal fun JsonObject.integer(name: String) = (this[name] as? JsonPrimitive)?.intOrNull
internal fun JsonObject.flag(name: String) = (this[name] as? JsonPrimitive)?.booleanOrNull == true
internal fun JsonObject.texts(name: String): List<String> =
    (this[name] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

/** Anthropic describes what a model can do as `{"high": {"supported": true}}`. */
internal fun JsonObject?.supports(name: String) = this?.objectAt(name)?.flag("supported") == true
