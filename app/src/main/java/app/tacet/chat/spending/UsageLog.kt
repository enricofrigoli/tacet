package app.tacet.chat.spending

import app.tacet.chat.provider.ProviderId

/** What the replies of one model used in a period. */
data class UsageSum(
    val provider: ProviderId,
    val model: String,
    val replies: Int,
    val tokensIn: Long,
    val tokensOut: Long,
    /** In dollars, without the replies in [withoutCost]. */
    val cost: Double,
    /** Whether a part of [cost] was calculated from a price list. */
    val isEstimate: Boolean,
    /** How many replies have no known cost, for example because they were stopped. */
    val withoutCost: Int,
)

/** A reply whose cost was not reported. [generationId] is the provider's own number for it. */
data class OpenCost(val usageId: Long, val generationId: String)

/** What a provider says about a finished reply when it is asked later. */
data class LateCost(val cost: Double, val tokensIn: Int?, val tokensOut: Int?, val tokensThinking: Int?)

/**
 * The app's own log of what every reply used. Times are in milliseconds. A period includes its start but not its end.
 * Every function can throw a `StoreException`.
 */
interface UsageLog {
    suspend fun sums(from: Long, until: Long): List<UsageSum>

    /** When the first reply in the log was sent, or null when there is none. */
    suspend fun firstUse(): Long?

    /** The cost of all replies since [from] that were asked for with the key that ends in [keyEnding]. */
    suspend fun spentWith(provider: ProviderId, keyEnding: String, from: Long): Double

    /** Replies since [from] with the same key whose cost is not known, newest first. */
    suspend fun openCosts(provider: ProviderId, keyEnding: String, from: Long): List<OpenCost>
    suspend fun setCost(usageId: Long, late: LateCost)
}
