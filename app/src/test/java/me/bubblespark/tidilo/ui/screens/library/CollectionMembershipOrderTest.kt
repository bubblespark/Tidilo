package me.bubblespark.tidilo.ui.screens.library

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.bubblespark.tidilo.data.CollectionSort
import me.bubblespark.tidilo.data.db.CollectionEntity
import me.bubblespark.tidilo.data.db.CollectionWithCount
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CollectionMembershipOrderTest {
    private fun row(id: String, count: Int, pinnedAt: Long? = null) =
        CollectionWithCount(CollectionEntity(id, id, "", null, null, 0, 1, 1, pinnedAt), count)

    @Test fun openSheetKeepsItsRowsInPlace() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val stored = MutableStateFlow(listOf(row("a", 1), row("b", 5), row("pin", 0, pinnedAt = 1)))
            val store = object : MembershipStore {
                override fun observeCollections() = stored
                override fun observeMemberships() = flowOf(emptyMap<String, Boolean>())
                override suspend fun setMembership(collectionId: String, member: Boolean) = true
            }
            val saved = mutableMapOf<String, Any?>()
            var model = CollectionMembershipViewModel(store, CollectionSort.COUNT, saved)
            fun ids(): List<String> { runCurrent(); return model.state.value.rows.map { it.collection.id } }
            assertEquals(listOf("pin", "b", "a"), ids())
            stored.value = listOf(row("a", 9), row("b", 5), row("pin", 0, pinnedAt = 1))
            assertEquals("A count change keeps the rows in place", listOf("pin", "b", "a"), ids())
            model.retry()
            assertEquals("So does a reload", listOf("pin", "b", "a"), ids())
            model = CollectionMembershipViewModel(store, CollectionSort.COUNT, saved)
            assertEquals("And a recreation", listOf("pin", "b", "a"), ids())
            stored.value = listOf(row("new", 1), row("a", 9), row("b", 5), row("pin", 0, pinnedAt = 1))
            assertEquals("A new collection takes its place among them", listOf("pin", "b", "new", "a"), ids())
            stored.value = listOf(row("new", 1), row("a", 9), row("pin", 0, pinnedAt = 1))
            assertEquals(listOf("pin", "new", "a"), ids())
            model = CollectionMembershipViewModel(store, CollectionSort.COUNT)
            assertEquals("Reopening sorts by the current counts", listOf("pin", "a", "new"), ids())
        } finally { Dispatchers.resetMain() }
    }
}
