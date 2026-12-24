package app.tacet.chat.ui

import app.tacet.chat.provider.ModelInfo
import app.tacet.chat.provider.ModelList
import app.tacet.chat.provider.ProviderId

// Names and addresses are the same in every language, so they are not in strings.xml.

val ProviderId.displayName: String
    get() = when (this) {
        ProviderId.OPENROUTER -> "OpenRouter"
        ProviderId.TINFOIL -> "Tinfoil"
        ProviderId.ANTHROPIC -> "Anthropic"
        ProviderId.OPENAI -> "OpenAI"
    }

/** Where the user manages keys, limits and credit. */
val ProviderId.site: String
    get() = when (this) {
        ProviderId.OPENROUTER -> "openrouter.ai"
        ProviderId.TINFOIL -> "dash.tinfoil.sh"
        ProviderId.ANTHROPIC -> "platform.claude.com"
        ProviderId.OPENAI -> "platform.openai.com"
    }

/** Where the provider itself shows what was used. */
val ProviderId.usagePage: String
    get() = when (this) {
        ProviderId.OPENROUTER -> "https://openrouter.ai/activity"
        ProviderId.TINFOIL -> "https://dash.tinfoil.sh/"
        ProviderId.ANTHROPIC -> "https://platform.claude.com/cost"
        ProviderId.OPENAI -> "https://platform.openai.com/usage"
    }

/** How a key of this provider begins. */
val ProviderId.keyStart: String
    get() = when (this) {
        ProviderId.OPENROUTER -> "sk-or-"
        ProviderId.TINFOIL -> "tk_"
        ProviderId.ANTHROPIC -> "sk-ant-api"
        ProviderId.OPENAI -> "sk-"
    }

fun ModelList?.find(id: String): ModelInfo? = (this as? ModelList.Loaded)?.models?.find { it.id == id }
