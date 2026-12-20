package me.bubblespark.tidilo

import me.bubblespark.tidilo.ui.screens.library.LibraryViewModel
import me.bubblespark.tidilo.ui.screens.library.SearchFocusRequestTracker
import me.bubblespark.tidilo.ui.screens.library.Tag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySearchTest {

    @Test
    fun testDefaultTagValuesAreNone() {
        val noneTag = Tag.create(null, " ")
        assertEquals("None", noneTag.category)
        assertEquals("None", noneTag.subcategory)
    }

    @Test
    fun testSearchHistoryManagementRequirements() {
        var history = emptyList<String>()

        // 1. History stores the entire search query as a single entry (not split by word/tag)
        history = LibraryViewModel.updateHistoryList(history, "Kotlin #Article #Tech")
        assertEquals(1, history.size)
        assertEquals("Kotlin #Article #Tech", history[0])

        // 2. Newest first (latest entry prepended to the head)
        history = LibraryViewModel.updateHistoryList(history, "Android Compose")
        assertEquals(2, history.size)
        assertEquals("Android Compose", history[0])
        assertEquals("Kotlin #Article #Tech", history[1])

        // 3. Exact duplicates are moved to head rather than duplicated
        history = LibraryViewModel.updateHistoryList(history, "Kotlin #Article #Tech")
        assertEquals(2, history.size)
        assertEquals("Kotlin #Article #Tech", history[0])
        assertEquals("Android Compose", history[1])

        // 4. Maintain up to 10 entries max
        for (i in 1..15) {
            history = LibraryViewModel.updateHistoryList(history, "Query $i")
        }
        assertEquals(10, history.size)
        assertEquals("Query 15", history[0]) // Newest query at index 0
        assertEquals("Query 6", history[9])  // 10th query at index 9
    }

    @Test
    fun testSearchScreenRoute() {
        assertEquals("search", me.bubblespark.tidilo.ui.navigation.Screen.Search.route)
    }

    @Test
    fun testTagSelectionRoute() {
        assertEquals("tag_selection", me.bubblespark.tidilo.ui.navigation.Screen.TagSelection.route)
    }

    @Test
    fun testPrivateContentScreenRoute() {
        assertEquals("settings_private", me.bubblespark.tidilo.ui.navigation.Screen.PrivateContent.route)
    }

    @Test
    fun testSearchFocusRequestTrackerRetainsPreNavigationRequestUntilConsumed() {
        val tracker = SearchFocusRequestTracker()
        assertEquals(0L, tracker.trigger.value)

        // Triggered before collector is attached (e.g., before navigating to SearchScreen)
        val token = tracker.requestFocus()
        assertEquals(1L, token)
        assertEquals(1L, tracker.trigger.value)

        // Consumed once SearchScreen finishes focusing
        assertTrue(tracker.consumeFocus(token))
        assertEquals(0L, tracker.trigger.value)

        // Subsequent duplicate consume is a no-op (e.g., returning from BookmarkDetailScreen)
        assertFalse(tracker.consumeFocus(token))
        assertEquals(0L, tracker.trigger.value)
    }

    @Test
    fun testSearchFocusRequestTrackerPreservesNewerTokenOnStaleConsume() {
        val tracker = SearchFocusRequestTracker()
        val firstToken = tracker.requestFocus()
        val secondToken = tracker.requestFocus()

        assertEquals(1L, firstToken)
        assertEquals(2L, secondToken)
        assertEquals(2L, tracker.trigger.value)

        // Stale consumption of firstToken must not wipe secondToken
        assertFalse(tracker.consumeFocus(firstToken))
        assertEquals(2L, tracker.trigger.value)

        // Consuming current secondToken resets to 0L
        assertTrue(tracker.consumeFocus(secondToken))
        assertEquals(0L, tracker.trigger.value)
    }

    @Test
    fun testSearchFocusRequestTrackerMonotonicAcrossConsumptionCycles() {
        val tracker = SearchFocusRequestTracker()
        val firstToken = tracker.requestFocus()
        assertEquals(1L, firstToken)
        assertEquals(1L, tracker.trigger.value)

        assertTrue(tracker.consumeFocus(firstToken))
        assertEquals(0L, tracker.trigger.value)

        // Across consumption cycles, subsequent request gets a strictly higher monotonic token
        val secondToken = tracker.requestFocus()
        assertEquals(2L, secondToken)
        assertEquals(2L, tracker.trigger.value)

        // Delayed/stale consume of firstToken must not clear secondToken
        assertFalse(tracker.consumeFocus(firstToken))
        assertEquals(2L, tracker.trigger.value)

        assertTrue(tracker.consumeFocus(secondToken))
        assertEquals(0L, tracker.trigger.value)
    }
}
