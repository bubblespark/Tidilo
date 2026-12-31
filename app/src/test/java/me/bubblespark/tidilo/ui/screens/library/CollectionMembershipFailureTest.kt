package me.bubblespark.tidilo.ui.screens.library

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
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
    /**
     * Collections a, b, and c. Writes to [failing] throw, and so do running and new reads while [unreadable].
     * A write takes the time in [delays], or none.
     */
    private class FakeStore : MembershipStore {
        val stored = MutableStateFlow(emptySet<String>())
        var failing = emptySet<String>()
        val unreadable = MutableStateFlow(false)
        val delays = mutableMapOf<String, Long>()

        override fun observeCollections() = flowOf(listOf("a", "b", "c").map {
            CollectionWithCount(CollectionEntity(it, it, "", null, null, 0, 1, 1), 0)
        })

        override fun observeMemberships(): Flow<Map<String, Boolean>> = combine(stored, unreadable) { ids, broken ->
            if (broken) throw IOException()
            ids.associateWith { true }
        }

        override suspend fun setMembership(collectionId: String, member: Boolean): Boolean {
            delays[collectionId]?.let { delay(it) }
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

    /** What the sheet shows after the [failed] changes: each change of the message, with its time since then. */
    private class Shown(val model: CollectionMembershipViewModel, val messages: MutableList<Pair<Long, String?>>)

    /** Runs everything, and then the recorder, which [advanceUntilIdle] does not wait for. */
    private fun TestScope.settle() { advanceUntilIdle(); runCurrent() }

    private fun TestScope.failedModel(store: FakeStore, vararg failed: String): Shown {
        val model = CollectionMembershipViewModel(store, CollectionSort.NEWEST)
        runCurrent()
        store.failing = failed.toSet()
        failed.forEach(model::toggle)
        settle()
        val start = currentTime
        val messages = mutableListOf<Pair<Long, String?>>()
        var last: String? = null
        // The state flow drops values that are replaced at once, as a frame does.
        backgroundScope.launch {
            model.state.collect { state ->
                val message = state.error.takeUnless { state.messageHidden }
                if (message != last) messages += currentTime - start to message
                last = message
            }
        }
        runCurrent()
        assertEquals(listOf(0L to "save"), messages)
        messages.clear()
        return Shown(model, messages)
    }

    @Test fun aRetryThatFailsAtOnceShowsTheMessageAgain() = membershipTest { store ->
        val shown = failedModel(store, "a")
        shown.model.retry()
        settle()
        shown.model.retry()
        settle()
        assertEquals(listOf(0L to null, 500L to "save", 500L to null, 1000L to "save"), shown.messages)
    }

    @Test fun aRetryThatFailsLaterShowsTheMessageAgain() = membershipTest { store ->
        val shown = failedModel(store, "a")
        store.delays["a"] = 2000
        shown.model.retry()
        settle()
        assertEquals(listOf(0L to null, 2500L to "save"), shown.messages)
    }

    @Test fun aRetryOfSeveralChangesShowsOneMessage() {
        // Both fail, only the first one, and only the last one.
        for (failing in listOf(setOf("a", "b"), setOf("a"), setOf("b"))) membershipTest { store ->
            val shown = failedModel(store, "a", "b")
            store.delays += mapOf("a" to 100L, "b" to 2000L)
            store.failing = failing
            shown.model.retry()
            settle()
            assertEquals("$failing", listOf(0L to null, 2500L to "save"), shown.messages)
        }
    }

    @Test fun aSuccessfulRetryDoesNotShowTheMessageAgain() = membershipTest { store ->
        val shown = failedModel(store, "a", "b")
        store.delays += mapOf("a" to 100L, "b" to 2000L)
        store.failing = emptySet()
        shown.model.retry()
        advanceTimeBy(1999)
        assertEquals("The message keeps its place until the outcome", "save", shown.model.state.value.error)
        advanceTimeBy(2)
        assertNull(shown.model.state.value.error)
        settle()
        assertEquals(listOf(0L to null), shown.messages)
    }

    @Test fun anUnrelatedSlowChangeDoesNotHoldTheMessageBack() = membershipTest { store ->
        val shown = failedModel(store, "a")
        store.delays["c"] = 5000
        shown.model.retry()
        shown.model.toggle("c")
        settle()
        assertEquals(listOf(0L to null, 500L to "save"), shown.messages)
    }

    @Test fun aSlowChangeOfARowRetriedBeforeDoesNotHoldTheMessageBack() = membershipTest { store ->
        val shown = failedModel(store, "a")
        shown.model.retry()
        settle()
        store.failing = setOf("b", "c")
        shown.model.retry()
        shown.model.toggle("b")
        settle()
        shown.messages.clear()
        val before = currentTime
        store.delays["a"] = 5000
        shown.model.toggle("a")
        shown.model.toggle("c")
        advanceTimeBy(501)
        assertEquals("save", shown.model.state.value.run { error.takeUnless { messageHidden } })
        assertEquals("The slow change still runs", setOf("a"), shown.model.state.value.pendingIds)
        settle()
        assertEquals(5000L, currentTime - before)
        assertEquals("Shown once", 1, shown.messages.count { it.second == "save" })
    }

    @Test fun aFailureOfAnotherCollectionShowsTheMessageAgain() = membershipTest { store ->
        val shown = failedModel(store, "a")
        shown.model.toggle("c")
        settle()
        assertEquals("A success changes nothing", emptyList<Pair<Long, String?>>(), shown.messages)
        store.failing = setOf("a", "b", "c")
        store.delays["c"] = 200
        shown.model.toggle("b")
        shown.model.toggle("c")
        settle()
        assertEquals("Failures close together show it once", listOf(0L to null, 700L to "save"), shown.messages)
    }

    @Test fun aSecondFailureOfTheSameRowShowsTheMessageAgain() = membershipTest { store ->
        val shown = failedModel(store, "a")
        shown.model.toggle("a")
        settle()
        assertEquals(listOf(0L to null, 500L to "save"), shown.messages)
        store.failing = emptySet()
        shown.model.toggle("a")
        settle()
        assertNull(shown.model.state.value.error)
        assertEquals(listOf(500L to null), shown.messages.drop(2))
    }

    @Test fun aRepeatedFailedLoadShowsTheMessageAgain() = membershipTest { store ->
        val shown = failedModel(store, "a")
        store.failing = emptySet()
        shown.model.retry()
        settle()
        store.unreadable.value = true
        settle()
        assertEquals("The first failure shows at once", listOf(0L to null, 0L to "load"), shown.messages)
        shown.model.retry()
        settle()
        assertEquals(listOf(0L to null, 500L to "load"), shown.messages.drop(2))
        store.unreadable.value = false
        shown.model.retry()
        settle()
        assertNull(shown.model.state.value.error)
        assertEquals(listOf(500L to null), shown.messages.drop(4))
    }

    @Test fun aRetryOfALoadAndAChangeShowsOneMessage() = membershipTest { store ->
        val shown = failedModel(store, "a")
        store.unreadable.value = true
        settle()
        assertEquals(listOf(0L to null, 500L to "load"), shown.messages)
        store.delays["a"] = 2000
        shown.model.retry()
        settle()
        assertEquals(listOf(500L to null, 3000L to "save"), shown.messages.drop(2))
    }
}
