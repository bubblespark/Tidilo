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
 * Next automatic fetch after the interval changes from [oldHours] to [newHours]. [currentNext] is one old interval
 * after the last automatic fetch ended (or after the interval was chosen), so that anchor is kept; a time already
 * past means as soon as possible.
 */
internal fun rssNextAfterIntervalChange(now: Long, currentNext: Long, oldHours: Int, newHours: Int): Long =
    maxOf(now, currentNext - oldHours * HOUR_MILLIS + newHours * HOUR_MILLIS)

/** After the wall clock moved back, a next fetch more than one interval away is brought to one interval from now. */
internal fun rssNextAfterClockChange(now: Long, currentNext: Long, hours: Int): Long? =
    (now + hours * HOUR_MILLIS).takeIf { currentNext > it }
