package me.bubblespark.tidilo.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import me.bubblespark.tidilo.data.db.VocabularyHealthRow
import org.junit.Assert.assertEquals
import org.junit.Test

class VocabularyHealthTest {
    @Test
    fun emptyLibraryYieldsZeroSharesAndDashForMergeSuggestions() {
        val h = VocabularyHealth(0, 0, 0, 0, 0, 0)
        assertEquals("0% (0/0)", VocabularyHealthFormatter.formatShare(h.bookmarksWithAtLeast1Entity, h.totalBookmarks))
        assertEquals("0% (0/0)", VocabularyHealthFormatter.formatShare(h.bookmarksWithAtLeast2Entities, h.totalBookmarks))
        assertEquals("0% (0/0)", VocabularyHealthFormatter.formatShare(h.singletonEntities, h.totalEntities))
        assertEquals("—", VocabularyHealthFormatter.formatMergeSuggestions(h.mergeSuggestions))
    }

    @Test
    fun nonEmptySharesAndCountFormatting() {
        val h = VocabularyHealth(300, 256, 180, 100, 34, 41, mergeSuggestions = 7)
        assertEquals("85.3% (256/300)", VocabularyHealthFormatter.formatShare(h.bookmarksWithAtLeast1Entity, h.totalBookmarks))
        assertEquals("60.0% (180/300)", VocabularyHealthFormatter.formatShare(h.bookmarksWithAtLeast2Entities, h.totalBookmarks))
        assertEquals("41.0% (41/100)", VocabularyHealthFormatter.formatShare(h.singletonEntities, h.totalEntities))
        assertEquals("0% (0/12)", VocabularyHealthFormatter.formatShare(0, 12))
        assertEquals("7", VocabularyHealthFormatter.formatMergeSuggestions(h.mergeSuggestions))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun observeVocabularyHealthSwitchesWithPrivateVisibility() = runTest {
        val privateVisible = MutableStateFlow(true)
        val allRows = MutableStateFlow(VocabularyHealthRow(10, 8, 5, 12, 4, 5))
        val publicRows = MutableStateFlow(VocabularyHealthRow(7, 6, 4, 9, 3, 4))

        val emissions = mutableListOf<VocabularyHealth>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            observeVocabularyHealth(privateVisible) { showPrivate ->
                if (showPrivate) allRows else publicRows
            }.take(3).toList(emissions)
        }

        privateVisible.value = false
        publicRows.value = VocabularyHealthRow(8, 7, 5, 10, 4, 4)
        job.join()

        assertEquals(
            listOf(
                VocabularyHealth(10, 8, 5, 12, 4, 5),
                VocabularyHealth(7, 6, 4, 9, 3, 4),
                VocabularyHealth(8, 7, 5, 10, 4, 4)
            ),
            emissions
        )
    }
}
