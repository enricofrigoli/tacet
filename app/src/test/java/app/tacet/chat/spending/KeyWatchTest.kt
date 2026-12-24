package app.tacet.chat.spending

import app.tacet.chat.chat.StoreException
import app.tacet.chat.provider.KeyCheck
import app.tacet.chat.provider.KeyStatus
import app.tacet.chat.provider.Problem
import app.tacet.chat.provider.ProviderId
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeyWatchTest {

    private class Sent(val at: String, val keyEnding: String?, var cost: Double?, val id: String = "gen-1")

    private val sent = mutableListOf<Sent>()
    private var isBroken = false
    private val log = object : UsageLog {
        private fun with(keyEnding: String, from: Long): List<Sent> {
            if (isBroken) throw StoreException("Broken for this test")
            return sent.filter { millis(it.at) >= from && (it.keyEnding ?: keyEnding) == keyEnding }
        }
        override suspend fun sums(from: Long, until: Long) = error("Not used here")
        override suspend fun firstUse() = error("Not used here")
        override suspend fun spentWith(provider: ProviderId, keyEnding: String, from: Long) =
            with(keyEnding, from).sumOf { it.cost ?: 0.0 }
        override suspend fun openCosts(provider: ProviderId, keyEnding: String, from: Long) =
            with(keyEnding, from).filter { it.cost == null }.map { OpenCost(sent.indexOf(it).toLong(), it.id) }
        override suspend fun setCost(usageId: Long, late: LateCost) {
            sent[usageId.toInt()].cost = late.cost
        }
    }
    private var answer: KeyCheck = status(0.0, 0.0, 0.0)
    private val lateCosts = mutableMapOf<String, Double>()
    private val account = object : KeyAccount {
        override suspend fun ownKey() = answer
        override suspend fun costOf(generationId: String) = lateCosts[generationId]?.let { LateCost(it, 1, 2, 0) }
    }
    private var ending: String? = "1a2b"

    // A Wednesday. The week began on Monday the 21st.
    private var now = millis("2026-12-23T18:00:00Z")
    private val watch = KeyWatch(log, account, { ending }, { now })

    private fun millis(time: String) = Instant.parse(time).toEpochMilli()
    private fun status(day: Double, week: Double, month: Double) = KeyCheck.Accepted(KeyStatus(10.0, 5.0, null, day, week, month))
    private fun report() = runBlocking { watch.check() }.let { watch.report.value }

    @Test
    fun `finds use that did not come from this app`() {
        sent += Sent("2026-12-23T10:00:00Z", "1a2b", 0.31)
        sent += Sent("2026-12-21T00:00:01Z", "1a2b", 0.20)
        sent += Sent("2026-12-02T10:00:00Z", "1a2b", 1.00)
        sent += Sent("2026-11-30T10:00:00Z", "1a2b", 7.00)
        answer = status(0.73, 0.93, 1.93)
        val report = report()!!
        assertEquals(Comparison(0.73, 0.31), report.today)
        assertEquals(0.51, report.thisWeek.byApp, 1e-9)
        assertEquals(1.51, report.thisMonth.byApp, 1e-9)
        for (period in listOf(report.today, report.thisWeek, report.thisMonth)) assertEquals(0.42, period.unknown, 1e-9)
        assertEquals(0.42, report.toWarnAbout(known = null), 1e-9)
    }

    @Test
    fun `does not warn about rounding or about replies around midnight`() {
        sent += Sent("2026-12-23T10:00:00Z", "1a2b", 0.310)
        // OpenRouter may count this one for the day on which it ended.
        sent += Sent("2026-12-22T23:59:00Z", "1a2b", 0.100)
        answer = status(0.410001, 0.419, 0.419)
        val report = report()!!
        assertEquals(0.0, report.today.unknown, 0.0)
        // Less than a cent is shown, but without a warning.
        assertEquals(0.009, report.thisMonth.unknown, 1e-9)
        assertEquals(0.0, report.toWarnAbout(null), 0.0)
        // OpenRouter's totals can lag behind.
        answer = status(0.0, 0.0, 0.0)
        assertEquals(0.0, report()!!.toWarnAbout(null), 0.0)
    }

    @Test
    fun `asks for the cost of stopped replies first`() {
        sent += Sent("2026-12-23T10:00:00Z", "1a2b", null, "gen-stopped")
        sent += Sent("2026-12-23T11:00:00Z", "1a2b", null, "gen-lost")
        lateCosts["gen-stopped"] = 0.05
        answer = status(0.05, 0.05, 0.05)
        assertEquals(0.0, report()!!.thisMonth.unknown, 0.0)
        assertEquals(listOf(0.05, null), sent.map { it.cost })
    }

    @Test
    fun `counts only what was sent with the same key`() {
        sent += Sent("2026-12-23T10:00:00Z", "0000", 3.00)
        // From before the app noted the key.
        sent += Sent("2026-12-20T10:00:00Z", null, 0.50)
        answer = status(0.20, 0.20, 0.70)
        val report = report()!!
        assertEquals(0.20, report.today.unknown, 1e-9)
        assertEquals(0.20, report.thisMonth.unknown, 1e-9)
    }

    @Test
    fun `stays quiet about use that the user recognised, until there is more`() {
        answer = status(0.42, 0.42, 0.42)
        val known = report()!!.asKnown
        assertEquals(0.0, report()!!.toWarnAbout(known), 0.0)
        answer = status(0.50, 0.50, 0.50)
        assertEquals(0.50, report()!!.toWarnAbout(known), 1e-9)
        answer = status(0.42, 0.42, 0.42)
        assertEquals(0.42, report()!!.toWarnAbout(known.copy(keyEnding = "0000")), 1e-9)
        now = millis("2027-01-01T08:00:00Z")
        assertEquals(0.42, report()!!.toWarnAbout(known), 1e-9)
    }

    @Test
    fun `keeps the last report when OpenRouter cannot be reached, but not for another key`() {
        val first = report()
        answer = KeyCheck.Refused(Problem(Problem.Kind.UNREACHABLE))
        assertEquals(first, report())
        assertEquals(Problem.Kind.UNREACHABLE, watch.problem.value?.kind)
        ending = "3c4d"
        assertNull(report())
        ending = null
        assertNull(report())
        assertNull(watch.problem.value)
    }

    @Test
    fun `checks by itself once an hour and after a new key`() = runBlocking {
        watch.checkIfOld()
        val first = watch.report.value
        now += 59 * 60_000
        watch.checkIfOld()
        assertEquals(first, watch.report.value)
        now += 2 * 60_000
        watch.checkIfOld()
        assertEquals(now, watch.report.value?.checkedAt)
        ending = "3c4d"
        watch.checkIfOld()
        assertEquals("3c4d", watch.report.value?.keyEnding)
    }

    @Test
    fun `says nothing when the log cannot be read`() {
        answer = status(5.0, 5.0, 5.0)
        isBroken = true
        assertNull(report())
    }
}
