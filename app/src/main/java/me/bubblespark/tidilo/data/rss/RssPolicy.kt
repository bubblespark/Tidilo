package me.bubblespark.tidilo.data.rss

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

internal fun nextRssFetchAt(now: Instant, time: LocalTime, zone: ZoneId): Instant {
    val date = now.atZone(zone).toLocalDate()
    val candidate = date.atTime(time).atZone(zone).toInstant()
    return if (candidate > now) candidate else date.plusDays(1).atTime(time).atZone(zone).toInstant()
}

private val HOUR_MILLIS = java.util.concurrent.TimeUnit.HOURS.toMillis(1)

/**
 * Next automatic fetch after the interval changes to [newHours]: one interval after [anchor], when the last automatic
 * fetch ended or the interval was first chosen. A time already past means now; after the wall clock moved back it is
 * still at most one interval away.
 */
internal fun rssNextAfterIntervalChange(now: Long, anchor: Long, newHours: Int): Long =
    (anchor + newHours * HOUR_MILLIS).coerceIn(now, now + newHours * HOUR_MILLIS)

/** After the wall clock moved back, a next fetch more than one interval away is brought to one interval from now. */
internal fun rssNextAfterClockChange(now: Long, currentNext: Long, hours: Int): Long? =
    (now + hours * HOUR_MILLIS).takeIf { currentNext > it }
