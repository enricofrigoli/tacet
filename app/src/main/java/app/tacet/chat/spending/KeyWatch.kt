package app.tacet.chat.spending

import app.tacet.chat.chat.StoreException
import app.tacet.chat.provider.KeyCheck
import app.tacet.chat.provider.KeyStatus
import app.tacet.chat.provider.Problem
import app.tacet.chat.provider.ProviderId
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What a provider says about the app's own key. */
interface KeyAccount {
    suspend fun ownKey(): KeyCheck

    /** Returns null when the provider does not know the reply, or not yet. */
    suspend fun costOf(generationId: String): LateCost?
}

/** What a key has spent in a period, and how much of that this app has sent. Amounts are in dollars. */
data class Comparison(val total: Double, val byApp: Double) {
    /** What came from somewhere else. Smaller differences come from rounding. */
    val unknown: Double get() = (total - byApp).takeIf { it >= 0.00001 } ?: 0.0
}

/** A smaller gap is shown but not worth a warning. */
private const val WARN_FROM = 0.01

/** Unknown use that the user has looked at and recognised. A new month or another key starts again at zero. */
data class KnownUse(val month: String, val keyEnding: String, val amount: Double)

/** OpenRouter's own totals for the key next to the app's log. OpenRouter counts in UTC. */
data class KeyReport(
    val keyEnding: String,
    val month: YearMonth,
    val status: KeyStatus,
    val today: Comparison,
    val thisWeek: Comparison,
    val thisMonth: Comparison,
    val checkedAt: Long,
) {
    val asKnown get() = KnownUse(month.toString(), keyEnding, thisMonth.unknown)

    /** The unknown use of this month, unless the user already knows about it. */
    fun toWarnAbout(known: KnownUse?): Double {
        val isSame = known != null && known.month == month.toString() && known.keyEnding == keyEnding
        val accepted = if (isSame) known.amount else 0.0
        return if (thisMonth.unknown - accepted >= WARN_FROM) thisMonth.unknown else 0.0
    }
}

/**
 * Compares what OpenRouter counts for the key with what this app has sent. A leaked key shows up as a gap.
 *
 * This works only with OpenRouter. The other providers tell a normal key nothing about its total.
 */
class KeyWatch(
    private val log: UsageLog,
    private val account: KeyAccount,
    private val keyEnding: suspend () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val checking = Mutex()

    private val _report = MutableStateFlow<KeyReport?>(null)

    /** Null until a check has worked, and without a key. */
    val report: StateFlow<KeyReport?> = _report.asStateFlow()

    private val _problem = MutableStateFlow<Problem?>(null)

    /** Why the last check did not work. */
    val problem: StateFlow<Problem?> = _problem.asStateFlow()

    /** Checks again when the last report is old or about another key. */
    suspend fun checkIfOld() {
        val last = report.value
        if (last == null || last.keyEnding != keyEnding() || clock() - last.checkedAt > MAX_AGE_MS) check()
    }

    suspend fun check() = checking.withLock {
        val ending = keyEnding()
        if (ending == null) {
            _report.value = null
            _problem.value = null
            return@withLock
        }
        val now = clock()
        val today = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate()
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val month = YearMonth.from(today)
        try {
            completeCosts(ending, from = minOf(startOf(monday), startOf(month.atDay(1))))
            when (val answer = account.ownKey()) {
                is KeyCheck.Accepted -> answer.status?.let { status ->
                    // The log is read last. A reply that ends in between can then only make the gap smaller.
                    suspend fun compare(total: Double?, start: LocalDate) =
                        Comparison(total ?: 0.0, log.spentWith(PROVIDER, ending, startOf(start)))
                    _report.value = KeyReport(
                        ending, month, status,
                        compare(status.usedToday, today),
                        compare(status.usedThisWeek, monday),
                        compare(status.usedThisMonth, month.atDay(1)),
                        now,
                    )
                    _problem.value = null
                }
                is KeyCheck.Refused -> fail(ending, answer.problem)
                KeyCheck.AdminKey -> Unit
            }
        } catch (_: StoreException) {
            // Without the log there is nothing to compare. The history screen tells the user about it.
            _report.value = null
        }
    }

    private fun fail(ending: String, problem: Problem) {
        // The numbers of the same key stay on the screen. Those of an old key would be wrong now.
        if (report.value?.keyEnding != ending) _report.value = null
        _problem.value = problem
    }

    /** Asks for the cost of stopped replies. They cost something too, and would look like unknown use. */
    private suspend fun completeCosts(ending: String, from: Long) {
        for (open in log.openCosts(PROVIDER, ending, from).take(MAX_LOOKUPS)) {
            account.costOf(open.generationId)?.let { log.setCost(open.usageId, it) }
        }
    }

    /** A little before midnight, because OpenRouter may count a reply for the day on which it ended. */
    private fun startOf(day: LocalDate) = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() - MARGIN_MS

    private companion object {
        val PROVIDER = ProviderId.OPENROUTER
        const val MARGIN_MS = 10 * 60 * 1_000L
        const val MAX_AGE_MS = 60 * 60 * 1_000L
        const val MAX_LOOKUPS = 20
    }
}
