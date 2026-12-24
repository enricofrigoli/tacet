package app.tacet.chat.provider.openrouter

import app.tacet.chat.provider.Effort
import app.tacet.chat.provider.ModelInfo
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.provider.flag
import app.tacet.chat.provider.integer
import app.tacet.chat.provider.listIn
import app.tacet.chat.provider.number
import app.tacet.chat.provider.objectAt
import app.tacet.chat.provider.text
import app.tacet.chat.provider.texts
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * The models that this account may use and that a provider with strict zero data retention offers.
 *
 * It combines two lists from OpenRouter. When something in them is missing or unclear, the provider counts
 * as one that keeps prompts.
 */
internal class ZdrCatalog(
    val models: List<ModelInfo>,
    /** For each model, the providers that may keep prompts to look for abuse. Requests skip them. */
    private val keepers: Map<String, List<String>>,
    val isAccountStrict: Boolean,
) {
    private val ids = models.map { it.id }.toSet()

    fun allows(model: String) = model in ids
    fun keepersOf(model: String): List<String> = keepers[model].orEmpty()

    companion object {
        /**
         * Returns null when the lists do not have the expected form. That includes a provider that may keep prompts for a
         * model that is not named, because then no model would be safe.
         */
        fun from(userModels: String, zdrEndpoints: String): ZdrCatalog? {
            val models = listIn(userModels) ?: return null
            val endpoints = listIn(zdrEndpoints) ?: return null
            val byModel = endpoints.groupBy { it.text("model_id") }
            // Only a clear "false" counts as strict.
            fun JsonObject.isStrict() = text("safety_retention") == "false"

            val keepers = endpoints.filterNot { it.isStrict() }
            if (keepers.any { it.text("model_id").isNullOrEmpty() }) return null
            // A provider without a name cannot be skipped, so its model cannot be used at all.
            val unsafe = keepers.filter { it.text("tag").isNullOrEmpty() }.map { it.text("model_id") }.toSet()

            val strict = models.filter { model ->
                model.text("id") !in unsafe && byModel[model.text("id")].orEmpty().any { it.isStrict() }
            }
            return ZdrCatalog(
                models = strict.filter { it.isForText() }.mapNotNull { modelInfo(it) }
                    // The model asks for a search by calling a tool. A provider that may be used must offer that.
                    .map { model ->
                        model.copy(canSearch = byModel[model.id].orEmpty().any { it.isStrict() && "tools" in it.texts("supported_parameters") })
                    }
                    .sortedBy { it.name.lowercase() },
                keepers = keepers.groupBy({ it.text("model_id").orEmpty() }, { it.text("tag").orEmpty() })
                    .mapValues { (_, tags) -> tags.distinct() },
                isAccountStrict = (models - strict.toSet()).none { it.isRealModel() },
            )
        }

        /** Aliases, variants and automatic routers have no entry of their own in the ZDR list. */
        private fun JsonObject.isRealModel(): Boolean {
            val id = text("id").orEmpty()
            return !id.startsWith("~") && ':' !in id && (objectAt("pricing")?.number("completion") ?: 0.0) > 0
        }
    }
}

internal fun JsonObject.isForText(): Boolean {
    val architecture = objectAt("architecture") ?: return false
    return architecture.texts("output_modalities") == listOf("text") &&
        "text" in architecture.texts("input_modalities")
}

/** Reads one entry of OpenRouter's lists of models. */
internal fun modelInfo(model: JsonObject): ModelInfo? {
    val id = model.text("id") ?: return null
    val reasoning = model.objectAt("reasoning")
    val isMandatory = reasoning?.flag("mandatory") == true
    val levels = when {
        reasoning == null || "supported_efforts" !in reasoning -> emptyList()
        // Without a list, OpenRouter accepts every level. These are enough to choose from.
        reasoning["supported_efforts"] !is JsonArray ->
            listOf(Effort.NONE, Effort.LOW, Effort.MEDIUM, Effort.HIGH)
        else -> reasoning.texts("supported_efforts").mapNotNull { effort(it) }.sorted()
    }
    return ModelInfo(
        provider = ProviderId.OPENROUTER,
        id = id,
        name = model.text("name")?.replace(Regex("\\s+"), " ") ?: id,
        contextLength = model.integer("context_length"),
        priceIn = model.objectAt("pricing")?.number("prompt")?.times(MILLION),
        priceOut = model.objectAt("pricing")?.number("completion")?.times(MILLION),
        efforts = if (isMandatory) levels - Effort.NONE else levels,
        defaultEffort = reasoning?.text("default_effort")?.let { effort(it) },
        seesPictures = "image" in model.objectAt("architecture")?.texts("input_modalities").orEmpty(),
    )
}

private fun effort(name: String) = Effort.entries.find { it.name.equals(name, ignoreCase = true) }

private const val MILLION = 1_000_000.0
