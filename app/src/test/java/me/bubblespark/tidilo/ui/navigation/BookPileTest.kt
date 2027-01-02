package me.bubblespark.tidilo.ui.navigation

import androidx.compose.ui.graphics.Color
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import me.bubblespark.tidilo.data.db.SavedPageRow
import me.bubblespark.tidilo.ui.theme.contrastRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookPileTest {
    private fun page(at: String, domain: String? = "a.test", opened: Boolean = false) =
        SavedPageRow(Instant.parse(at).toEpochMilli(), domain, opened)

    private fun month(year: Int, month: Int, pages: Int, site: String = "a.test") =
        PileBook(year, month, until = false, sites = mapOf(site to pages), opened = 0)

    @Test
    fun noPagesGiveNoBooks() {
        assertEquals(emptyList<PileBook>(), pileBooks(emptyList(), ZoneOffset.UTC, 2027))
        assertEquals(emptyList<PileBook>(), fitBooks(emptyList(), 300f, 24f))
    }

    @Test
    fun monthsOfTwoYearsThenWholeYears() {
        val books = pileBooks(
            listOf(
                page("2025-03-05T00:00:00Z", "b.test", opened = true),
                page("2027-01-01T00:00:00Z"),
                page("2026-01-31T00:00:00Z"),
                page("2025-12-31T00:00:00Z", domain = null),
                page("2026-12-15T00:00:00Z")
            ),
            ZoneOffset.UTC, 2027
        )
        assertEquals(listOf(2027 to 1, 2026 to 12, 2026 to 1, 2025 to null), books.map { it.year to it.month })
        assertEquals(listOf(1, 1, 1, 2), books.map { it.pages })
        assertEquals(1, books.last().opened)
        assertEquals("b.test", books.last().site)
    }

    @Test
    fun monthFollowsTheTimeZone() {
        val border = listOf(page("2026-11-30T20:00:00Z"))
        assertEquals(11, pileBooks(border, ZoneOffset.UTC, 2027).single().month)
        assertEquals(12, pileBooks(border, ZoneId.of("Asia/Tokyo"), 2027).single().month)
    }

    @Test
    fun aPageFromTheFutureGetsItsMonth() {
        assertEquals(listOf(2028 to 5), pileBooks(listOf(page("2028-05-02T00:00:00Z")), ZoneOffset.UTC, 2027).map { it.year to it.month })
    }

    @Test
    fun thicknessGrowsAndStopsAtTheCap() {
        val heights = listOf(1, 30, 100, 200, 2_000).map { bookHeight(month(2027, 1, it), 24f) }
        assertEquals(24f, heights[0], 0f)
        assertTrue(heights[0] < heights[1] && heights[1] < heights[2] && heights[2] < heights[3])
        assertEquals(56f, heights[3], 0f)
        assertEquals(56f, heights[4], 0f)
        assertEquals(72f, bookHeight(month(2025, 1, 2_000).copy(month = null), 24f), 0f)
        assertEquals(72f, bookHeight(month(2026, 1, 2_000).copy(until = true), 24f), 0f)
        assertEquals("a large font wins over the cap", 80f, bookHeight(month(2027, 1, 2_000), 80f), 0f)
    }

    @Test
    fun oldestBooksJoinUntilThePileFits() {
        for (count in 1..24) for (room in 90..600 step 15) {
            val books = List(count) { month(2027 - it / 12, 12 - it % 12, pages = 1 + it * 7) }
            val fitted = fitBooks(books, room.toFloat(), 24f)
            assertTrue("$count books in $room", pileHeight(fitted, 24f) <= room)
            assertEquals(books.sumOf { it.pages }, fitted.sumOf { it.pages })
            assertEquals(books.take(fitted.size - 1), fitted.dropLast(1))
            val oldest = fitted.last()
            assertEquals(fitted.size < books.size, oldest.until)
            assertEquals(books[fitted.size - 1].let { it.year to it.month }, oldest.year to oldest.month)
        }
    }

    @Test
    fun oneBookWithEveryPageStaysInARoomBelowItsCap() {
        val books = List(13) { month(2027 - it / 12, 12 - it % 12, pages = 5_000) }
        for (room in listOf(-3f, 0f, 25f, 40f, 73f)) {
            val book = fitBooks(books, room, 24f).single()
            assertTrue(book.until)
            assertEquals(65_000, book.pages)
        }
        assertEquals("the cap fits exactly", 1, fitBooks(books, 73.5f, 24f).size)
    }

    @Test
    fun joinedBookTakesTheSiteWithMostPages() {
        val newer = PileBook(2026, 2, false, mapOf("a.test" to 5, "b.test" to 4), opened = 3)
        val older = PileBook(2026, 1, false, mapOf("c.test" to 6, "b.test" to 4), opened = 2)
        val joined = fitBooks(listOf(newer, older), 30f, 24f).single()
        assertEquals("b.test", joined.site)
        assertEquals(19, joined.pages)
        assertEquals(5, joined.opened)
    }

    @Test
    fun goldStaysReadableOnEveryCloth() {
        val accents = (0 until 360).map { Color.hsv(it.toFloat(), 1f, 1f) } + listOf(Color.White, Color.Black, Color.Unspecified)
        for (accent in accents) for (share in listOf(0f, 1f)) {
            assertTrue("$accent at $share", contrastRatio(PileGold, bookCloth(accent, share)) >= 5f)
        }
    }

    @Test
    fun everyBookLandsAndStays() {
        assertEquals(0, dropDuration(0))
        for (count in 1..24) {
            val starts = dropStarts(count)
            assertEquals(count, starts.size)
            assertEquals("the lowest book is first", starts.sorted(), starts)
            assertTrue("$count books take ${dropDuration(count)} ms", dropDuration(count) < 1_100)
            starts.forEach { assertEquals(0f, dropOffset((dropDuration(count) - it).toFloat()), 0f) }
        }
        assertEquals(-120f, dropOffset(0f), 0f)
        assertEquals(0f, dropOffset(230f), 0.01f)
        assertTrue("it bounces once", dropOffset(285f) < -3f)
        assertEquals(0f, dropOffset(5_000f), 0f)
    }
}
