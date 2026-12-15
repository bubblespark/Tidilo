package me.bubblespark.tidilo.data.browserimport

import java.text.BreakIterator
import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserBookmarkRulesTest {

    private fun names(vararg paths: List<String>) =
        BrowserBookmarkRules.collectionNames(paths.toList(), untitled = "Untitled folder").let { names -> paths.map { names[it] } }

    private fun graphemes(text: String): Int {
        val iterator = BreakIterator.getCharacterInstance().apply { setText(text) }
        var count = 0
        while (iterator.next() != BreakIterator.DONE) count++
        return count
    }

    @Test
    fun uniqueFolders_keepOwnName() {
        assertEquals(listOf("News", "Tech"), names(listOf("Work", "News"), listOf("Tech")))
    }

    @Test
    fun blankName_isUntitled() {
        assertEquals(listOf("Untitled folder"), names(listOf(" ")))
    }

    @Test
    fun sameName_prefixesParents() {
        assertEquals(listOf("A › News", "B › News"), names(listOf("A", "News"), listOf("B", "News")))
    }

    @Test
    fun sameParentToo_prefixesGrandparents() {
        assertEquals(
            listOf("X › A › News", "Y › A › News", "Tech"),
            names(listOf("X", "A", "News"), listOf("Y", "A", "News"), listOf("Tech"))
        )
    }

    @Test
    fun longName_isShortenedFromStart() {
        assertEquals(listOf("…" + "a".repeat(39)), names(listOf("a".repeat(45))))

        val family = "👨‍👩‍👧"
        val shortened = names(listOf(family.repeat(41))).single()!!
        assertEquals("…" + family.repeat(39), shortened)
        assertEquals(40, graphemes(shortened))
    }

    @Test
    fun shortenedNamesColliding_getSuffix() {
        val tail = "t".repeat(39)
        val result = names(listOf("x".repeat(11) + tail), listOf("y".repeat(11) + tail))

        assertEquals(listOf("…$tail", "…" + tail.takeLast(35) + " (2)"), result)
        result.forEach { assertEquals(40, graphemes(it!!)) }
    }

    @Test
    fun generatedNameCollidingWithRealName_getsSuffix() {
        assertEquals(
            listOf("News › Tech", "News › Tech (2)", "Other › Tech"),
            names(listOf("News › Tech"), listOf("News", "Tech"), listOf("Other", "Tech"))
        )
    }

    @Test
    fun repeatedPaths_getTheSameNameAsOnce() {
        assertEquals(listOf("Work", "Work"), names(listOf("Work"), listOf("Work")))
        assertEquals(
            listOf("A › News", "A › News", "B › News"),
            names(listOf("A", "News"), listOf("A", "News"), listOf("B", "News"))
        )
    }

    @Test
    fun pathsEqualAfterUntitled_getOneName() {
        assertEquals(listOf("Untitled folder", "Untitled folder"), names(listOf(" "), listOf("Untitled folder")))
    }

    @Test
    fun createdAt_missingDatesKeepFileOrder() {
        assertEquals(listOf(1000L, 999L, 998L), BrowserBookmarkRules.createdAt(listOf(null, null, null), now = 1000L))
    }

    @Test
    fun createdAt_invalidDatesUseAddingTime() {
        val now = 10_000L
        assertEquals(
            listOf(now, now - 1, now - 2, 1000L),
            BrowserBookmarkRules.createdAt(listOf(0L, -5L, now + 1, 1000L), now)
        )
    }

    @Test
    fun createdAt_repeatedDatesKeepFileOrder() {
        assertEquals(listOf(500L, 499L, 498L), BrowserBookmarkRules.createdAt(listOf(500L, 500L, 500L), now = 1000L))
    }
}
