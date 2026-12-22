package me.bubblespark.tidilo.data

import me.bubblespark.tidilo.data.db.CollectionEntity
import me.bubblespark.tidilo.data.db.CollectionWithCount
import org.junit.Assert.assertEquals
import org.junit.Test

class CollectionSortTest {
    private fun row(id: String, title: String = id, count: Int = 0, pinnedAt: Long? = null) =
        CollectionWithCount(CollectionEntity(id, title, "", null, null, 0, 1, 1, pinnedAt), count)

    private fun List<CollectionWithCount>.ids(sort: CollectionSort) = ordered(sort).map { it.collection.id }

    @Test fun eachSortBreaksTiesNewestFirst() {
        val rows = listOf(row("new", "さくら", 1), row("b2", "Beta", 5), row("b1", "Beta", 5), row("old", "alpha", 9))
        assertEquals(listOf("new", "b2", "b1", "old"), rows.ids(CollectionSort.NEWEST))
        assertEquals(listOf("old", "b2", "b1", "new"), rows.ids(CollectionSort.NAME))
        assertEquals(listOf("old", "b2", "b1", "new"), rows.ids(CollectionSort.COUNT))
        assertEquals(listOf("x", "y"), listOf(row("x", "同じ", 2), row("y", "同じ", 2)).ids(CollectionSort.NAME))
    }

    @Test fun pinsStayOnTopInPinOrderUnderEverySort() {
        val rows = listOf(row("a", count = 3), row("second", pinnedAt = 20), row("b", count = 1), row("first", pinnedAt = 10))
        for (sort in CollectionSort.entries) assertEquals(sort.name, listOf("first", "second", "a", "b"), rows.ids(sort))
    }
}
