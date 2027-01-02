package me.bubblespark.tidilo.parser

import java.time.Instant
import java.util.TimeZone
import me.bubblespark.tidilo.data.PublishedDate
import me.bubblespark.tidilo.data.PublishedSource
import me.bubblespark.tidilo.data.preferredPublished
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PublishedDatesTest {
    private val now = Instant.parse("2027-01-02T12:00:00Z").toEpochMilli()
    private val lastDay = Instant.parse("2026-12-31T00:00:00Z").toEpochMilli()

    private fun read(text: String, now: Long = this.now) = parsePublishedDate(text, PublishedSource.PAGE, now)

    @Test fun everyWrittenFormGivesTheSameDay() {
        for (text in listOf("2026-12-31", " 2026-12-31\n", "2026/12/31", "2026.12.31", "2026年12月31日", "2026年12月31日 10:30",
            "2026/12/31 10:30:15", "31 December 2026", "31 Dec 2026", "December 31, 2026", "Dec 31, 2026", "Dec. 31, 2026",
            "Thursday, December 31, 2026", "Thu, 31 Dec 2026")) {
            assertEquals(text, PublishedDate(lastDay, dateOnly = true, PublishedSource.PAGE), read(text))
        }
    }

    @Test fun offsetsGiveTheSameInstant() {
        for (text in listOf("2026-12-31T09:00:00+09:00", "2026-12-31T09:00:00+0900", "2026-12-31T09:00+09:00", "2026-12-31T09:00:00+09",
            "2026-12-31T00:00:00Z", "2026-12-31 00:00:00 UTC", "2026-12-31 00:00:00 +0000 UTC",
            "2026-12-31 09:00:00 +0900 JST", "Thu, 31 Dec 2026 00:00:00 GMT", "Thu, 31 Dec 2026 00:00:00 UTC",
            "Thu, 31 Dec 2026 09:00:00 +0900", "31 Dec 2026 00:00 GMT", "Wed, 30 Dec 2026 19:00:00 EST")) {
            assertEquals(text, PublishedDate(lastDay, dateOnly = false, PublishedSource.PAGE), read(text))
        }
        assertEquals(lastDay + 250, read("2026-12-31T00:00:00.25Z")?.at)
    }

    @Test fun aTimeWithoutAZoneKeepsTheDayOnEveryDevice() {
        val before = TimeZone.getDefault()
        try {
            for (zone in listOf("Asia/Tokyo", "America/Los_Angeles")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                for (text in listOf("2026-12-31T23:30:00", "2026-12-31 00:30", "Thu, 31 Dec 2026 23:30:00", "2026-12-31T23:30:00 XYZ")) {
                    assertEquals("$text in $zone", PublishedDate(lastDay, dateOnly = true, PublishedSource.PAGE), read(text))
                }
            }
        } finally {
            TimeZone.setDefault(before)
        }
    }

    @Test fun impossibleDatesAreIgnored() {
        for (text in listOf("2026-02-30", "2026-13-01", "1970-01-01T00:00:00Z", "1970-01-01", "0001-01-01T00:00:00", "1.2.3", "3 days ago",
            "", "31 Foo 2026", "2026-12-31T25:00:00Z", "2026-12-31T00:00:00+99:00", "Updated 2026-12-31", "2027-01-02T12:11:00Z")) {
            assertNull(text, read(text))
        }
        assertNotNull(read("2027-01-02T12:09:00Z"))
        assertNotNull("archives are older than the web", read("1912-04-15"))
    }

    @Test fun todayInTheEastIsNotTheFuture() {
        val evening = Instant.parse("2026-12-30T22:00:00Z").toEpochMilli()
        assertNotNull(read("2026-12-31", evening))
        assertNull(read("2027-01-01", evening))
    }

    @Test fun thePageWinsOverTheFeedAndTheFeedOverText() {
        val page = PublishedDate(1, false, PublishedSource.PAGE)
        val feed = PublishedDate(2, false, PublishedSource.FEED)
        val text = PublishedDate(3, true, PublishedSource.TEXT)
        assertEquals(page, preferredPublished(page, feed))
        assertEquals(feed, preferredPublished(text, feed))
        assertEquals(text, preferredPublished(text, null))
        assertEquals(feed, preferredPublished(null, feed))
        assertEquals(page, preferredPublished(page, null))
        assertNull(preferredPublished(null, null))
    }
}
