package me.bubblespark.tidilo.ui.screens.library

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.bubblespark.tidilo.data.CollectionSort
import me.bubblespark.tidilo.data.db.CollectionEntity
import me.bubblespark.tidilo.data.db.CollectionWithCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CollectionMembershipFailureTest {
    /** Collections a, b, and c. Writes to [failing] throw, and so do running and new reads while [unreadable]. */
    private class FakeStore : MembershipStore {
        val stored = MutableStateFlow(emptySet<String>())
        var failing = emptySet<String>()
        val unreadable = MutableStateFlow(false)

        override fun observeCollections() = flowOf(listOf("a", "b", "c").map {
            CollectionWithCount(CollectionEntity(it, it, "", null, null, 0, 1, 1), 0)
        })

        override fun observeMemberships(): Flow<Map<String, Boolean>> = combine(stored, unreadable) { ids, broken ->
            if (broken) throw IOException()
            ids.associateWith { true }
        }

        override suspend fun setMembership(collectionId: String, member: Boolean): Boolean {
            if (collectionId in failing) throw IOException()
            stored.update { if (member) it + collectionId else it - collectionId }
            return true
        }
    }

    private fun membershipTest(block: TestScope.(FakeStore) -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try { block(FakeStore()) } finally { Dispatchers.resetMain() }
    }

    @Test fun failedChangesGoBackAndStayRetryable() = membershipTest { store ->
        val model = CollectionMembershipViewModel(store, CollectionSort.NEWEST)
        fun state(): CollectionMembershipState { runCurrent(); return model.state.value }
        state()
        store.failing = setOf("a", "b")
        model.toggle("a")
        model.toggle("b")
        assertEquals("save", state().error)
        assertEquals("A failed change goes back to what is stored", emptySet<String>(), state().selectedIds)
        model.toggle("c")
        assertEquals("A later success does not hide the failures", "save", state().error)
        assertEquals(setOf("c"), state().selectedIds)
        store.failing = emptySet()
        model.retry()
        assertNull(state().error)
        assertEquals(setOf("a", "b", "c"), store.stored.value)
        assertEquals(setOf("a", "b", "c"), state().selectedIds)
    }

    @Test fun retryRestartsAFailedLoadAlongWithAFailedChange() = membershipTest { store ->
        val model = CollectionMembershipViewModel(store, CollectionSort.NEWEST)
        fun state(): CollectionMembershipState { runCurrent(); return model.state.value }
        state()
        store.failing = setOf("a")
        model.toggle("a")
        assertEquals("save", state().error)
        store.unreadable.value = true
        assertEquals("load", state().error)
        store.failing = emptySet()
        store.unreadable.value = false
        model.retry()
        assertNull(state().error)
        assertEquals("The failed change is written", setOf("a"), store.stored.value)
        store.stored.value = setOf("a", "b")
        assertEquals("Later changes arrive again", setOf("a", "b"), state().selectedIds)
    }
}
