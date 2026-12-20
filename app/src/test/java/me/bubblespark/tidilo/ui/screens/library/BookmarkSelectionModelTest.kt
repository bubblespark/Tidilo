package me.bubblespark.tidilo.ui.screens.library

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.bubblespark.tidilo.data.BookmarkListFilter
import me.bubblespark.tidilo.data.CollectionDraft
import me.bubblespark.tidilo.data.LikeChange
import me.bubblespark.tidilo.data.MembershipChange
import me.bubblespark.tidilo.data.db.BookmarkCollectionCrossRef
import me.bubblespark.tidilo.data.db.CollectionEntity
import me.bubblespark.tidilo.data.db.CollectionWithCount
import me.bubblespark.tidilo.data.db.SelectedRow
import me.bubblespark.tidilo.data.engagement.EngagementSurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bookmarks as rows in memory; [gate] holds every write and the read of all ids, [failure] fails them, and [readFailure] the row query. */
internal class FakeSelectionStore : SelectionStore {
    val rows = MutableStateFlow<List<SelectedRow>>(emptyList())
    val members = MutableStateFlow<Set<BookmarkCollectionCrossRef>>(emptySet())
    val log = mutableListOf<String>()
    val undoneMemberships = mutableListOf<MembershipChange>()
    var gate: CompletableDeferred<Unit>? = null
    var failure: Exception? = null
    var readFailure: Exception? = null
    private var nextEvent = 1L

    fun seed(vararg ids: String) { rows.value = ids.map { SelectedRow(it, isLiked = false, isPrivate = false) } }

    private suspend fun step(name: String) {
        log += name
        gate?.await()
        failure?.let { throw it }
    }

    override suspend fun listIds(filter: BookmarkListFilter): List<String> { step("list"); return rows.value.map { it.id } }
    override fun observeSelected(filter: BookmarkListFilter, ids: Set<String>): Flow<List<SelectedRow>> =
        rows.map { all -> readFailure?.let { throw it }; all.filter { it.id in ids && (filter.showPrivate || !it.isPrivate) } }

    override suspend fun setLiked(ids: Set<String>, liked: Boolean): LikeChange {
        step("like $liked")
        val changed = rows.value.filter { it.id in ids && it.isLiked != liked }
        rows.update { all -> all.map { if (it in changed) it.copy(isLiked = liked) else it } }
        return LikeChange(liked, EngagementSurface.LIBRARY_SELECTION, 1, changed.associate { it.id to null })
    }
    override suspend fun undoLiked(change: LikeChange) {
        step("undo like ${change.previous.keys}")
        rows.update { all -> all.map { if (it.id in change.previous) it.copy(isLiked = !change.liked) else it } }
    }
    override suspend fun setPrivate(ids: Collection<String>, isPrivate: Boolean): List<String> {
        step("private $isPrivate")
        val changed = rows.value.filter { it.id in ids && it.isPrivate != isPrivate }
        rows.update { all -> all.map { if (it in changed) it.copy(isPrivate = isPrivate) else it } }
        return changed.map { it.id }
    }
    override suspend fun moveAllToTrash(ids: Set<String>) { step("trash ${ids.size}"); rows.update { all -> all.filter { it.id !in ids } } }
    override suspend fun deletePermanently(ids: Set<String>) { step("delete ${ids.size}"); rows.update { all -> all.filter { it.id !in ids } } }

    override fun observeCollections() = flowOf(listOf("x", "y").map { CollectionWithCount(CollectionEntity(it, it, "", "folder", null, 0, 1, 1), 0) })
    override fun observeMemberships(ids: Set<String>) =
        members.map { all -> all.filter { it.bookmarkId in ids }.groupingBy { it.collectionId }.eachCount().mapValues { it.value == ids.size } }
    override suspend fun setMembership(ids: Set<String>, collectionId: String, member: Boolean): MembershipChange? {
        step("member $collectionId $member")
        val pairs = ids.map { BookmarkCollectionCrossRef(it, collectionId) }
        val changed = pairs.filter { (it in members.value) != member }
        members.update { if (member) it + changed else it - changed.toSet() }
        return if (member) MembershipChange(added = changed, eventIds = changed.map { nextEvent++ }) else MembershipChange(removed = changed)
    }
    override suspend fun createAndAssign(id: String, draft: CollectionDraft, ids: Set<String>) = setMembership(ids, id, member = true)
    override suspend fun undoMemberships(change: MembershipChange) { step("undo memberships"); undoneMemberships += change }
}

@OptIn(ExperimentalCoroutinesApi::class)
class BookmarkSelectionModelTest {
    private val shown = BookmarkListFilter(showPrivate = true, domain = "a.example")

    private class Fixture(val model: BookmarkSelectionModel, val store: FakeSelectionStore, val filter: MutableStateFlow<BookmarkListFilter?>) {
        val ids get() = model.state.value?.ids
    }

    private fun selecting(vararg ids: String, filter: BookmarkListFilter? = shown, block: suspend TestScope.(Fixture) -> Unit) = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val store = FakeSelectionStore().apply { seed("a", "b", "c") }
        val filters = MutableStateFlow(filter)
        val model = BookmarkSelectionModel(store, scope, filters)
        try {
            model.start()
            runCurrent()
            ids.forEach(model::toggle)
            runCurrent()
            block(Fixture(model, store, filters))
        } finally {
            scope.cancel()
        }
    }

    @Test fun toggleSelectAllAndDeselect() = selecting("a") { f ->
        f.model.toggle("b")
        f.model.toggle("a")
        assertEquals(setOf("b"), f.ids)
        f.model.selectAll()
        assertTrue(f.model.state.value!!.loadingAll)
        runCurrent()
        assertEquals(setOf("a", "b", "c"), f.ids)
        f.store.seed("a", "b", "c", "late")
        runCurrent()
        assertEquals(setOf("a", "b", "c"), f.ids)
        f.model.deselectAll()
        assertEquals(emptySet<String>(), f.ids)
    }

    @Test fun selectAllIsDroppedAfterEnd() = selecting { f ->
        f.store.gate = CompletableDeferred()
        f.model.selectAll()
        runCurrent()
        f.model.end()
        f.model.start("b")
        f.store.gate!!.complete(Unit)
        runCurrent()
        assertEquals(setOf("b"), f.ids)
        assertEquals("b", f.model.state.value!!.origin)
    }

    @Test fun anotherListEndsTheSelection() = selecting("a") { f ->
        f.filter.value = shown.copy(showPrivate = false)
        runCurrent()
        assertNull(f.model.state.value)
        f.filter.value = shown
        runCurrent()
        assertNull(f.model.state.value)
    }

    @Test fun nothingStartsWithoutAList() = selecting(filter = null) { f -> assertNull(f.model.state.value) }

    @Test fun vanishedBookmarksLeaveTheSelection() = selecting("a", "b") { f ->
        f.store.seed("b", "c")
        runCurrent()
        assertEquals(setOf("b"), f.ids)
        f.store.seed("c")
        runCurrent()
        assertEquals(emptySet<String>(), f.ids)
    }

    @Test fun likeDirectionAndUndo() = selecting("a", "b") { f ->
        f.store.setLiked(setOf("a"), true)
        runCurrent()
        assertFalse(f.model.state.value!!.allLiked)
        f.model.setLiked(true)
        runCurrent()
        assertTrue(f.model.state.value!!.allLiked)
        assertEquals(setOf("b"), (f.model.notice.value as SelectionNotice.Liked).change.previous.keys)
        f.model.undo()
        f.model.undo()
        runCurrent()
        assertEquals(1, f.store.log.count { it == "undo like [b]" })
        assertNull(f.model.notice.value)
        assertEquals(listOf("a"), f.store.rows.value.filter { it.isLiked }.map { it.id })
        assertEquals(setOf("a", "b"), f.ids)
    }

    /** The button still shows the state of the old selection when the tap comes before the new rows. */
    @Test fun tapBeforeTheRowsArriveNeverTurnsAFlagOff() = selecting("a") { f ->
        f.store.setLiked(setOf("a"), true)
        f.store.setPrivate(setOf("a"), true)
        runCurrent()
        assertTrue(f.model.state.value!!.run { allLiked && allPrivate })
        f.model.toggle("b")
        f.model.setLiked(!f.model.state.value!!.allLiked)
        runCurrent()
        assertEquals(listOf("a", "b"), f.store.rows.value.filter { it.isLiked }.map { it.id })
        f.model.deselectAll()
        f.model.toggle("a")
        runCurrent()
        f.model.toggle("c")
        f.model.setPrivate(!f.model.state.value!!.allPrivate)
        runCurrent()
        assertEquals(listOf("a", "c"), f.store.rows.value.filter { it.isPrivate }.map { it.id })
        f.model.setPrivate(false)
        runCurrent()
        assertFalse(f.store.rows.value.any { it.isPrivate })
    }

    @Test fun failedReadsSaySoAndKeepTheUndo() = selecting("a") { f ->
        f.model.setLiked(true)
        runCurrent()
        val liked = f.model.notice.value
        f.store.readFailure = IOException()
        f.model.toggle("b")
        runCurrent()
        assertEquals(liked, f.model.notice.value)
        f.store.readFailure = null
        advanceTimeBy(1_001)
        assertFalse(f.model.state.value!!.allLiked)
        f.store.seed("b")
        runCurrent()
        assertEquals(setOf("b"), f.ids)

        f.store.failure = IOException()
        f.model.selectAll()
        runCurrent()
        assertEquals(SelectionNotice.LoadFailed, f.model.notice.value)
        assertEquals(setOf("b"), f.ids)
    }

    @Test fun makingPrivateWhileHiddenSaysHidden() = selecting("a", filter = shown.copy(showPrivate = false)) { f ->
        f.model.setPrivate(true)
        runCurrent()
        assertEquals(SelectionNotice.Private(listOf("a"), isPrivate = true, hidden = true), f.model.notice.value)
        assertEquals(emptySet<String>(), f.ids)
        f.model.undo()
        runCurrent()
        assertFalse(f.store.rows.value.any { it.isPrivate })
        assertEquals(emptySet<String>(), f.ids)
    }

    @Test fun hundredGoToTrashAndHundredOneArePermanent() = selecting { f ->
        for ((size, expected) in listOf(100 to "trash 100", 101 to "delete 101")) {
            val ids = Array(size) { "n$it" }
            f.store.seed(*ids)
            f.model.start()
            runCurrent()
            f.model.selectAll()
            runCurrent()
            f.model.requestDelete()
            // One leaves the list while the question is open; the answer still covers what it named.
            f.store.seed(*ids.drop(1).toTypedArray())
            runCurrent()
            f.model.confirmDelete()
            runCurrent()
            assertEquals(expected, f.store.log.last())
            assertNull(f.model.state.value)
            assertNull(f.model.notice.value)
        }
    }

    @Test fun failedDeleteKeepsTheSelection() = selecting("a", "b") { f ->
        f.store.failure = IOException()
        f.model.requestDelete()
        f.model.confirmDelete()
        runCurrent()
        assertEquals(setOf("a", "b"), f.ids)
        assertNull(f.model.state.value!!.overlay)
        assertEquals(SelectionNotice.Failed, f.model.notice.value)
        assertFalse(f.model.busy.value)
    }

    @Test fun sheetSessionGivesOneUndo() = selecting("a", "b") { f ->
        f.model.openCollections()
        val sheet = f.model.membershipStore(setOf("a", "b"))
        launch {
            assertTrue(sheet.setMembership("x", true))
            assertTrue(sheet.setMembership("x", false))
            assertTrue(sheet.setMembership("y", true))
        }
        runCurrent()
        f.model.openNewCollection()
        assertEquals(SelectionOverlay.NewCollection(setOf("a", "b")), f.model.state.value!!.overlay)
        launch { f.model.createCollection("new", CollectionDraft("New"), setOf("a", "b")) }
        runCurrent()
        assertNull(f.model.notice.value)
        f.model.closeOverlay()
        runCurrent()
        val change = (f.model.notice.value as SelectionNotice.Memberships).change
        assertEquals(setOf("y", "new"), change.added.map { it.collectionId }.toSet())
        assertEquals(emptyList<BookmarkCollectionCrossRef>(), change.removed)
        assertEquals((1L..6L).toList(), change.eventIds)
        f.model.undo()
        runCurrent()
        assertEquals(listOf(change), f.store.undoneMemberships)
    }

    @Test fun sheetWithoutNetChangeOffersNoUndo() = selecting("a") { f ->
        f.model.openCollections()
        val sheet = f.model.membershipStore(setOf("a"))
        launch { sheet.setMembership("x", true); sheet.setMembership("x", false) }
        runCurrent()
        f.model.closeOverlay()
        runCurrent()
        assertNull(f.model.notice.value)
    }

    @Test fun closingTheSheetMidWriteStillGivesUndo() = selecting("a") { f ->
        f.store.gate = CompletableDeferred()
        f.model.openCollections()
        val sheet = launch { f.model.membershipStore(setOf("a")).setMembership("x", true) }
        runCurrent()
        sheet.cancel()
        f.model.closeOverlay()
        runCurrent()
        assertTrue(f.model.busy.value)
        f.store.gate!!.complete(Unit)
        runCurrent()
        assertFalse(f.model.busy.value)
        assertNotNull(f.model.notice.value as SelectionNotice.Memberships)
    }

    @Test fun oneWriteAtATimeAndANewOneDropsTheNotice() = selecting("a") { f ->
        f.model.setLiked(true)
        runCurrent()
        assertNotNull(f.model.notice.value)
        f.store.gate = CompletableDeferred()
        f.model.setPrivate(true)
        f.model.setLiked(false)
        runCurrent()
        assertNull(f.model.notice.value)
        assertEquals(listOf("like true", "private true"), f.store.log)
        f.store.gate!!.complete(Unit)
        runCurrent()
        assertTrue(f.model.notice.value is SelectionNotice.Private)
    }

    @Test fun endKeepsTheNoticeAndLeaveDropsIt() = selecting("a") { f ->
        f.store.gate = CompletableDeferred()
        f.model.setLiked(true)
        f.model.end()
        f.store.gate!!.complete(Unit)
        runCurrent()
        assertTrue(f.model.notice.value is SelectionNotice.Liked)
        f.model.leave()
        assertNull(f.model.notice.value)

        f.model.start("a")
        runCurrent()
        f.store.gate = CompletableDeferred()
        f.model.setLiked(false)
        f.model.leave()
        f.store.gate!!.complete(Unit)
        runCurrent()
        assertNull(f.model.notice.value)
        assertFalse(f.store.rows.value.any { it.isLiked })
    }

    @Test fun partialCollectionAddsAllThenRemovesAll() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val store = FakeSelectionStore()
            store.members.value = setOf(BookmarkCollectionCrossRef("a", "x"))
            val selection = BookmarkSelectionModel(store, backgroundScope, flowOf(shown))
            val sheet = CollectionMembershipViewModel(selection.membershipStore(setOf("a", "b")))
            runCurrent()
            assertEquals(setOf("x") to emptySet<String>(), sheet.state.value.run { partialIds to selectedIds })
            sheet.toggle("x")
            runCurrent()
            assertEquals(emptySet<String>() to setOf("x"), sheet.state.value.run { partialIds to selectedIds })
            sheet.toggle("x")
            runCurrent()
            assertEquals(emptySet<String>() to emptySet<String>(), sheet.state.value.run { partialIds to selectedIds })
            assertEquals(emptySet<BookmarkCollectionCrossRef>(), store.members.value)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
