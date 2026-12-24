package app.tacet.chat.ui

import java.time.DateTimeException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** A reply often costs a fraction of a cent, so small amounts get four decimals. */
fun formatCost(cost: Double): String = when {
    cost <= 0.0 -> "$0"
    cost < 0.0001 -> "under $0.0001"
    cost < 1 -> "$" + String.format(Locale.US, "%.4f", cost)
    else -> formatAmount(cost)
}

/** A price per million tokens, such as `$0.15` or `$3`. */
fun formatPrice(price: Double): String = when {
    price <= 0.0 -> "$0"
    price < 0.01 -> "under $0.01"
    price % 1.0 == 0.0 -> "$" + price.toLong()
    else -> formatAmount(price)
}

/** A number of tokens in short form, such as `131K` or `1M`. */
fun formatTokens(tokens: Int): String = formatTokens(tokens.toLong())

fun formatTokens(tokens: Long): String = when {
    tokens >= 1_000_000 -> String.format(Locale.US, "%.1f", tokens / 1_000_000.0).removeSuffix(".0") + "M"
    tokens >= 1_000 -> "${tokens / 1_000}K"
    else -> tokens.toString()
}

fun formatNumber(number: Int): String = String.format(Locale.US, "%,d", number)

fun formatDuration(millis: Long): String {
    val seconds = millis / 1_000
    return when {
        seconds < 1 -> "under 1 s"
        seconds < 60 -> "$seconds s"
        else -> "${seconds / 60} min ${seconds % 60} s"
    }
}

/** The part of a model's name after its maker, which is enough where there is little room. */
fun shortModelName(nameOrId: String): String = nameOrId.substringAfter(": ").substringAfterLast('/')

fun formatAmount(amount: Double): String = "$" + String.format(Locale.US, "%.2f", amount)

/** A chat from today shows its time and an older one its date. */
fun formatChanged(millis: Long, now: Long, zone: ZoneId, locale: Locale): String {
    val changed = Instant.ofEpochMilli(millis).atZone(zone)
    val isToday = changed.toLocalDate() == Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val format = if (isToday) {
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    } else {
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    }
    return changed.format(format.withLocale(locale))
}

/** A date with its time. */
fun formatMoment(millis: Long, zone: ZoneId, locale: Locale): String = Instant.ofEpochMilli(millis).atZone(zone)
    .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale))

fun formatMonth(month: YearMonth, locale: Locale): String = month.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale))

/** Turns a timestamp such as `2027-06-30T00:00:00Z` into a local date, or null if it is not one. */
fun formatDay(timestamp: String, zone: ZoneId, locale: Locale): String? = try {
    OffsetDateTime.parse(timestamp)
        .atZoneSameInstant(zone)
        .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale))
} catch (_: DateTimeException) {
    null
}

enum class Age { TODAY, THIS_WEEK, OLDER }

/** In which part of the history a chat belongs. */
fun ageOf(millis: Long, now: Long, zone: ZoneId): Age {
    val day = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when {
        day >= today -> Age.TODAY
        day > today.minusDays(7) -> Age.THIS_WEEK
        else -> Age.OLDER
    }
}
