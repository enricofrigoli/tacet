package app.tacet.chat.ui

import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormatTest {

    @Test
    fun `shows small costs without rounding them to nothing`() {
        assertEquals("$0", formatCost(0.0))
        assertEquals("under $0.0001", formatCost(0.00004))
        assertEquals("$0.0056", formatCost(0.005628))
        assertEquals("$2.50", formatCost(2.5))
    }

    @Test
    fun `shows an expiry date in local time`() {
        val berlin = ZoneId.of("Europe/Berlin")
        assertEquals("July 1, 2027", formatDay("2027-06-30T23:00:00Z", berlin, Locale.US))
        assertEquals("June 30, 2027", formatDay("2027-06-30T00:00:00.000+00:00", berlin, Locale.US))
        assertNull(formatDay("never", berlin, Locale.US))
    }

    @Test
    fun `keeps prices, token counts and model names short`() {
        assertEquals(listOf("$0", "under $0.01", "$0.15", "$3", "$12.50"), listOf(0.0, 0.004, 0.15, 3.0, 12.5).map { formatPrice(it) })
        assertEquals(listOf("under 1 s", "9 s", "2 min 5 s"), listOf(900L, 9_999L, 125_000L).map { formatDuration(it) })
        assertEquals("1,204", formatNumber(1_204))
        assertEquals("December 2026", formatMonth(YearMonth.of(2026, 12), Locale.US))
        assertEquals(listOf("900", "131K", "1M", "1.5M"), listOf(900, 131_072, 1_000_000, 1_500_000).map { formatTokens(it) })
        assertEquals("Claude Sonnet 5.6", shortModelName("Anthropic: Claude Sonnet 5.6"))
        assertEquals("gpt-oss-120b", shortModelName("openai/gpt-oss-120b"))
    }

    @Test
    fun `shows the time for today and the date for earlier`() {
        val zone = java.time.ZoneId.of("Europe/Rome")
        val now = java.time.Instant.parse("2026-12-23T15:00:00Z").toEpochMilli()
        val hour = 60 * 60 * 1_000L
        assertEquals("15:00", formatChanged(now - hour, now, zone, java.util.Locale.UK))
        assertEquals("22 Dec 2026", formatChanged(now - 20 * hour, now, zone, java.util.Locale.UK))
    }

    @Test
    fun `puts chats of today, the last week and earlier into groups`() {
        val zone = ZoneId.of("Europe/Rome")
        fun at(day: String) = ZonedDateTime.of(LocalDateTime.parse(day), zone).toInstant().toEpochMilli()
        val now = at("2026-12-23T00:30:00")
        assertEquals(Age.TODAY, ageOf(at("2026-12-23T00:01:00"), now, zone))
        assertEquals(Age.THIS_WEEK, ageOf(at("2026-12-22T23:59:00"), now, zone))
        assertEquals(Age.THIS_WEEK, ageOf(at("2026-12-17T00:00:00"), now, zone))
        assertEquals(Age.OLDER, ageOf(at("2026-12-16T23:59:00"), now, zone))
        // After a change of the phone's clock, a chat can seem to come from the future.
        assertEquals(Age.TODAY, ageOf(at("2026-12-25T12:00:00"), now, zone))
    }
}
