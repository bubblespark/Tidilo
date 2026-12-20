package me.bubblespark.tidilo.ui.components

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class PlateRowFitTest {
    private fun check(width: Int, count: Int, card: Float, dots: Int) {
        val fit = plateRowFit(width.dp, count, 20.dp)
        assertEquals("$count cards at ${width}dp", card, fit.cardWidth.value, 0.5f)
        assertEquals("$count cards at ${width}dp", dots, fit.dots)
        assertEquals(dots > 1, fit.scrolls)
    }

    @Test fun scrollingRowsShowWholeCardsAndAPeek() {
        check(320, 8, 224.6f, 8)
        check(360, 8, 240f, 8)
        check(412, 8, 163.5f, 7)
        check(480, 8, 193f, 7)
        check(600, 8, 168.5f, 6)
        check(412, 3, 163.5f, 2)
        // Capped cards leave room for five whole ones.
        check(1280, 8, 240f, 4)
    }

    @Test fun fittingRowsFillTheWidthUpToTheCap() {
        check(360, 1, 320f, 1)
        check(412, 1, 372f, 1)
        check(600, 1, 380f, 1)
        check(412, 2, 182f, 1)
        check(1024, 4, 240f, 1)
    }

    /** Without dots everything fits between the margins; with dots the row really scrolls. */
    @Test fun dotsAppearExactlyWhenTheRowScrolls() {
        for (margin in listOf(16, 20)) for (width in 320..1600) for (count in 1..8) {
            val fit = plateRowFit(width.dp, count, margin.dp)
            val content = margin * 2 + fit.cardWidth.value * count + 8 * (count - 1)
            val scrolls = content > width + 0.01f
            assertEquals("$count cards at ${width}dp, margin $margin: $fit, content $content", scrolls, fit.scrolls)
        }
    }

    @Test fun currentDotIsTheNearestSnapAndTheEndIsTheLast() {
        assertEquals(0, currentPlateDot(0, 0, 100, 3, atEnd = false))
        assertEquals(0, currentPlateDot(0, 49, 100, 3, atEnd = false))
        assertEquals(1, currentPlateDot(0, 50, 100, 3, atEnd = false))
        assertEquals(2, currentPlateDot(2, 80, 100, 3, atEnd = false))
        assertEquals(1, currentPlateDot(0, 40, 100, 2, atEnd = true))
    }

    @Test fun longRowsSpreadTheirPositionsOverTwelveDots() {
        assertEquals(List(12) { it }, List(12) { drawnPlateDot(it, 12) })
        for (dots in 13..200) {
            val drawn = List(dots) { drawnPlateDot(it, dots) }
            assertEquals(0, drawn.first())
            assertEquals(11, drawn.last())
            assertEquals("order at $dots", drawn.sorted(), drawn)
        }
    }

    @Test fun onlyACutOffCardPagesTheRow() {
        fun target(index: Int, offset: Int, whole: Int) = platePageTarget(index, offset, itemSize = 100, viewportStart = -20, viewportEnd = 250, whole)
        assertEquals(null, target(0, 0, 2))
        assertEquals("whole although past the margin", null, target(1, -20, 2))
        assertEquals("touching the end edge", null, target(1, 150, 2))
        assertEquals("next page", 2, target(2, 216, 2))
        assertEquals("previous page of two", 2, target(3, -108, 2))
        assertEquals("previous page of one", 3, target(3, -108, 1))
        assertEquals("first page", 0, target(0, -50, 3))
    }

    @Test fun peekVisibilityFollowsTheEndEdge() {
        assertEquals(1f, peekVisibility(-50, 100, 200), 0f)
        assertEquals(0.3f, peekVisibility(170, 100, 200), 1e-6f)
        assertEquals(0f, peekVisibility(210, 100, 200), 0f)
    }
}
