package me.bubblespark.tidilo.parser

import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.ZoneOffset
import java.util.Locale
import me.bubblespark.tidilo.data.PublishedDate
import me.bubblespark.tidilo.data.PublishedSource

private const val TIME = """(\d{1,2}):(\d{2})(?::(\d{2})(?:[.,](\d{1,9}))?)?"""
private const val WEEKDAY = """(?:(?:mon|tue|wed|thu|fri|sat|sun)[a-z]*\.?,?\s+)?"""

/** A zone name can follow the offset: `2026-12-31 00:00:00 +0000 UTC`, the format of sites built with Hugo. */
private val ISO_DATE = Regex("""(\d{4})-(\d{1,2})-(\d{1,2})(?:(?:T|\s+)$TIME\s*([a-z]{1,5}|[+-]\d{2}(?::?\d{2})?)?(?:\s+[a-z]{3,5})?)?""", RegexOption.IGNORE_CASE)
/** Also RFC 1123, whose weekday, seconds, and zone are optional here. */
private val DAY_MONTH_YEAR = Regex("""$WEEKDAY(\d{1,2})\s+([a-z]{3,9})\.?,?\s+(\d{4})(?:\s+$TIME\s*([a-z]{1,5}|[+-]\d{2}:?\d{2})?)?""", RegexOption.IGNORE_CASE)
private val MONTH_DAY_YEAR = Regex("""$WEEKDAY([a-z]{3,9})\.?\s+(\d{1,2}),?\s+(\d{4})""", RegexOption.IGNORE_CASE)
private val NUMERIC_DATE = Regex("""(\d{4})(?:/(\d{1,2})/(\d{1,2})|\.(\d{1,2})\.(\d{1,2})|\s*年\s*(\d{1,2})\s*月\s*(\d{1,2})\s*日)(?:\s*\d{1,2}:\d{2}(?::\d{2})?)?""")

private val MONTHS: Map<String, Int> = Month.entries.flatMap { month ->
    val name = month.name.lowercase(Locale.ROOT)
    listOf(name to month.value, name.take(3) to month.value)
}.toMap()

/** The zone names of RFC 822, which feeds still use. */
private val ZONES: Map<String, ZoneOffset> = mapOf("z" to 0, "ut" to 0, "utc" to 0, "gmt" to 0, "est" to -5, "edt" to -4,
    "cst" to -6, "cdt" to -5, "mst" to -7, "mdt" to -6, "pst" to -8, "pdt" to -7).mapValues { ZoneOffset.ofHours(it.value) }

private const val MAX_DATE_LENGTH = 64
/** Digitized archives date from the 19th century; earlier years are placeholders such as 0001-01-01. */
private const val MIN_YEAR = 1800
private const val CLOCK_TOLERANCE_MILLIS = 10 * 60_000L
/** The easternmost zone is this far ahead of UTC, so its current day is not in the future. */
private const val EASTERNMOST_OFFSET_MILLIS = 14 * 3_600_000L

/**
 * Reads [text] when all of it is one date. Without a time zone only the day is kept. Returns null for a date that cannot
 * be a publication date, such as one in the future, so that the caller tries its next source.
 */
internal fun parsePublishedDate(text: String, source: PublishedSource, now: Long): PublishedDate? {
    val value = text.trim()
    if (value.length !in 8..MAX_DATE_LENGTH) return null
    return runCatching { readDate(value, source) }.getOrNull()?.takeIf { it.isPossible(now) }
}

private fun readDate(text: String, source: PublishedSource): PublishedDate? {
    ISO_DATE.matchEntire(text)?.let { match ->
        val parts = match.groupValues
        return published(LocalDate.of(parts[1].toInt(), parts[2].toInt(), parts[3].toInt()), parts.drop(4), source)
    }
    DAY_MONTH_YEAR.matchEntire(text)?.let { match ->
        val parts = match.groupValues
        return published(LocalDate.of(parts[3].toInt(), monthOf(parts[2]), parts[1].toInt()), parts.drop(4), source)
    }
    MONTH_DAY_YEAR.matchEntire(text)?.let { match ->
        val (month, day, year) = match.destructured
        return published(LocalDate.of(year.toInt(), monthOf(month), day.toInt()), emptyList(), source)
    }
    val (year, month, day) = NUMERIC_DATE.matchEntire(text)?.groupValues?.drop(1)?.filter { it.isNotEmpty() } ?: return null
    return published(LocalDate.of(year.toInt(), month.toInt(), day.toInt()), emptyList(), source)
}

private fun monthOf(name: String): Int = MONTHS.getValue(name.lowercase(Locale.ROOT))

/** [time] holds the groups of [TIME] followed by the zone, or is empty. */
private fun published(day: LocalDate, time: List<String>, source: PublishedSource): PublishedDate {
    val offset = time.lastOrNull()?.takeIf { it.isNotEmpty() }?.let { zone ->
        if (zone[0].isLetter()) ZONES[zone.lowercase(Locale.ROOT)] else ZoneOffset.of(zone)
    } ?: return PublishedDate(day.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(), dateOnly = true, source)
    val (hour, minute, second, fraction) = time
    val clock = LocalTime.of(hour.toInt(), minute.toInt(), second.ifEmpty { "0" }.toInt(), fraction.padEnd(9, '0').toInt())
    return PublishedDate(day.atTime(clock).toInstant(offset).toEpochMilli(), dateOnly = false, source)
}

private fun PublishedDate.isPossible(now: Long): Boolean {
    val day = LocalDate.ofEpochDay(Math.floorDiv(at, 86_400_000L))
    return day.year >= MIN_YEAR && day.toEpochDay() != 0L &&
        at <= now + if (dateOnly) EASTERNMOST_OFFSET_MILLIS else CLOCK_TOLERANCE_MILLIS
}
