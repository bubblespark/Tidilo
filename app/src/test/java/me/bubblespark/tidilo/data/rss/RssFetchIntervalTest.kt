package me.bubblespark.tidilo.data.rss

import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RssFetchIntervalTest {
    private val hour = TimeUnit.HOURS.toMillis(1)

    @Test fun settingsDefaultToOffWithWifiOnly() {
        val settings = RssSettings()
        assertEquals(RssFetchInterval.OFF, settings.fetchInterval)
        assertFalse(settings.autoFetch)
        assertTrue(settings.wifiOnly)
        assertTrue(settings.copy(fetchInterval = RssFetchInterval.HOURS_6).autoFetch)
    }

    @Test fun storedHoursMapToTheSixChoicesAndAnythingElseIsOff() {
        assertEquals(listOf(0, 1, 3, 6, 12, 24), RssFetchInterval.entries.map { it.hours })
        for (interval in RssFetchInterval.entries) assertEquals(interval, RssFetchInterval.fromHours(interval.hours))
        for (unknown in listOf(-1, 2, 48, Int.MAX_VALUE)) assertEquals(RssFetchInterval.OFF, RssFetchInterval.fromHours(unknown))
    }

    @Test fun intervalChangeCountsFromTheLastAutomaticFetch() {
        val anchor = 10 * hour
        assertEquals("Already past: as soon as possible", 12 * hour, rssNextAfterIntervalChange(12 * hour, anchor, 1))
        assertEquals(11 * hour, rssNextAfterIntervalChange(10 * hour + hour / 2, anchor, 1))
        assertEquals(anchor + 24 * hour, rssNextAfterIntervalChange(12 * hour, anchor, 24))
        assertEquals("A clock moved back keeps it within one interval", 4 * hour, rssNextAfterIntervalChange(3 * hour, anchor, 1))
    }

    @Test fun clockMovedBackIsClampedToOneInterval() {
        val now = 100 * hour
        assertEquals(now + hour, rssNextAfterClockChange(now, now + 5 * hour, 1))
        assertNull(rssNextAfterClockChange(now, now + hour / 2, 1))
        assertNull(rssNextAfterClockChange(now, now + hour, 1))
    }
}
