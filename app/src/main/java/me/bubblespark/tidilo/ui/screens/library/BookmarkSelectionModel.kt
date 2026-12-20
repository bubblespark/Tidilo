package me.bubblespark.tidilo.ui.screens.library

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.retry
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import me.bubblespark.tidilo.data.BookmarkListFilter
import me.bubblespark.tidilo.data.BookmarkRepository
import me.bubblespark.tidilo.data.CollectionDraft
import me.bubblespark.tidilo.data.CollectionRepository
import me.bubblespark.tidilo.data.LikeChange
import me.bubblespark.tidilo.data.MembershipChange
import me.bubblespark.tidilo.data.db.SelectedRow

private const val FOLLOW_RETRY_MS = 1_000L

/** What covers the panel. Its ids are fixed when it opens, so what it says and what it changes agree. */
internal sealed interface SelectionOverlay {
    data class ConfirmDelete(val ids: Set<String>) : SelectionOverlay {
        /** More than Trash holds: these skip Trash instead of pushing each other out of it. */
        val permanent: Boolean get() = ids.size > BookmarkRepository.MAX_TRASH_CAPACITY
    }
    data class Collections(val ids: Set<String>) : SelectionOverlay
    data class NewCollection(val ids: Set<String>) : SelectionOverlay
}

/** The selected bookmarks of one list; it may be empty. [origin] is the card it started from, if any. */
internal data class BookmarkSelection(
    val filter: BookmarkListFilter,
    val origin: String? = null,
    val ids: Set<String> = emptySet(),
    val allLiked: Boolean = false,
    val allPrivate: Boolean = false,
    val loadingAll: Boolean = false,
    val overlay: SelectionOverlay? = null
) {
    /** Everything in Newest first would be the whole library, so Select all is for narrower lists. */
    val canSelectAll: Boolean
        get() = filter.domain != null || filter.rssFeedId != null || filter.collectionId != null || filter.query.isNotBlank()
}

/** The result of the last action; all but [Failed] and [LoadFailed] can be undone. */
internal sealed interface SelectionNotice {
    data class Liked(val change: LikeChange) : SelectionNotice
    data class Private(val ids: List<String>, val isPrivate: Boolean, val hidden: Boolean) : SelectionNotice
    data class Memberships(val change: MembershipChange) : SelectionNotice
    data object Failed : SelectionNotice
    /** Select all could not read the list; nothing was written. */
    data object LoadFailed : SelectionNotice
}

/**
 * The selection of the list that [filters] describes (null: no list to select in). A selection ends when that list
 * changes. [scope] outlives the screen, confines every call to one thread, and survives a failed child.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class BookmarkSelectionModel(
    private val store: SelectionStore,
    private val scope: CoroutineScope,
    private val filters: Flow<BookmarkListFilter?>
) {
    private val mutableState = MutableStateFlow<BookmarkSelection?>(null)
    val state: StateFlow<BookmarkSelection?> = mutableState.asStateFlow()
    private val mutableBusy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = mutableBusy.asStateFlow()
    private val mutableNotice = MutableStateFlow<SelectionNotice?>(null)
    val notice: StateFlow<SelectionNotice?> = mutableNotice.asStateFlow()

    /** Whether the last selection ended because its list changed under it, not because the user was done with it. */
    var endedByListChange = false
        private set

    private var session: Job? = null
    private var loadAll: Job? = null
    /** Grows when the page is left, so a write that finishes later shows nothing. */
    private var visit = 0

    /** Everything the collection sheets changed since they opened. */
    private class SheetSession(val visit: Int) {
        var change = MembershipChange()
        val writes = mutableListOf<Deferred<*>>()
    }
    private var sheet: SheetSession? = null

    fun start(id: String? = null) {
        end()
        endedByListChange = false
        session = scope.launch {
            val filter = filters.first() ?: return@launch
            mutableState.value = BookmarkSelection(filter, id, setOfNotNull(id))
            val rows = launch { followRows(filter) }
            filters.first { it != filter }
            rows.cancel()
            endedByListChange = true
            end()
        }
    }

    /** Keeps Like and Private current, and drops bookmarks that left the list. */
    private suspend fun followRows(filter: BookmarkListFilter) {
        mutableState.mapNotNull { it?.ids }.distinctUntilChanged()
            .flatMapLatest { asked ->
                store.observeSelected(filter, asked).map { asked to it }.retry { delay(FOLLOW_RETRY_MS); true }
            }
            .collect { (asked, rows) ->
                val gone = asked - rows.mapTo(HashSet()) { it.id }
                mutableState.update { current ->
                    current?.copy(
                        ids = if (gone.isEmpty()) current.ids else current.ids - gone,
                        allLiked = rows.isNotEmpty() && rows.all { it.isLiked },
                        allPrivate = rows.isNotEmpty() && rows.all { it.isPrivate }
                    )
                }
            }
    }

    fun toggle(id: String) = mutableState.update { it?.copy(ids = if (id in it.ids) it.ids - id else it.ids + id) }

    fun deselectAll() = mutableState.update { it?.copy(ids = emptySet()) }

    /** Selects what the list holds now, loaded or not; later arrivals are not added. */
    fun selectAll() {
        val filter = state.value?.takeUnless { it.loadingAll }?.filter ?: return
        mutableState.update { it?.copy(loadingAll = true) }
        loadAll = scope.launch {
            val ids = try {
                store.listIds(filter).toSet()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableNotice.value = SelectionNotice.LoadFailed
                null
            }
            mutableState.update { it?.copy(ids = ids ?: it.ids, loadingAll = false) }
        }
    }

    /** Cancel and Back. A running write completes and the notice stays. */
    fun end() {
        closeSheets()
        mutableState.value = null
        loadAll?.cancel()
        session?.cancel()
        session = null
    }

    /** The page was left: ends the selection and drops the notice. */
    fun leave() {
        visit++
        end()
        mutableNotice.value = null
    }

    /** One write at a time; a new one ends the Undo of the last. */
    private fun write(action: suspend () -> SelectionNotice?) {
        if (busy.value) return
        mutableBusy.value = true
        mutableNotice.value = null
        val startedIn = visit
        scope.launch {
            val result = try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                SelectionNotice.Failed
            }
            mutableBusy.value = false
            if (visit == startedIn) mutableNotice.value = result
        }
    }

    private fun selected(): BookmarkSelection? = state.value?.takeIf { it.ids.isNotEmpty() }

    /**
     * The button may show the state of the selection before the last tap, so turning a flag off first checks that
     * every selected bookmark [has] it; otherwise the rest get it, as when some lack it.
     */
    private suspend fun resolve(selection: BookmarkSelection, on: Boolean, has: (SelectedRow) -> Boolean): Boolean =
        on || !store.observeSelected(selection.filter, selection.ids).first().all(has)

    fun setLiked(liked: Boolean) {
        val selection = selected() ?: return
        write {
            store.setLiked(selection.ids, resolve(selection, liked) { it.isLiked })
                .takeIf { it.previous.isNotEmpty() }?.let(SelectionNotice::Liked)
        }
    }

    fun setPrivate(private: Boolean) {
        val selection = selected() ?: return
        write {
            val isPrivate = resolve(selection, private) { it.isPrivate }
            store.setPrivate(selection.ids, isPrivate).takeIf { it.isNotEmpty() }
                ?.let { SelectionNotice.Private(it, isPrivate, hidden = isPrivate && !selection.filter.showPrivate) }
        }
    }

    fun removeFromCollection() {
        val selection = selected() ?: return
        val collectionId = selection.filter.collectionId ?: return
        write { store.setMembership(selection.ids, collectionId, member = false)?.toNotice() }
    }

    fun requestDelete() = open { SelectionOverlay.ConfirmDelete(it) }

    fun confirmDelete() {
        val confirmed = state.value?.overlay as? SelectionOverlay.ConfirmDelete ?: return
        closeOverlay()
        val deleting = session
        write {
            if (confirmed.permanent) store.deletePermanently(confirmed.ids) else store.moveAllToTrash(confirmed.ids)
            if (session === deleting) end()
            null
        }
    }

    fun openCollections() {
        open { SelectionOverlay.Collections(it) }
        if (state.value?.overlay is SelectionOverlay.Collections) sheet = SheetSession(visit)
    }

    fun openNewCollection() = mutableState.update {
        val choosing = it?.overlay as? SelectionOverlay.Collections ?: return@update it
        it.copy(overlay = SelectionOverlay.NewCollection(choosing.ids))
    }

    private fun open(overlay: (Set<String>) -> SelectionOverlay) {
        val ids = selected()?.ids ?: return
        if (!busy.value) mutableState.update { it?.copy(overlay = overlay(ids)) }
    }

    fun closeOverlay() {
        mutableState.update { it?.copy(overlay = null) }
        closeSheets()
    }

    /** Offers one Undo for everything the sheets changed, once their writes are done. */
    private fun closeSheets() {
        val closed = sheet ?: return
        sheet = null
        mutableBusy.value = true
        scope.launch {
            closed.writes.joinAll()
            mutableBusy.value = false
            if (visit == closed.visit) closed.change.toNotice()?.let { mutableNotice.value = it }
        }
    }

    /** Runs in [scope], so a sheet that closes or is recreated mid-write does not lose the change. False: the target is gone. */
    private suspend fun sheetWrite(write: suspend () -> MembershipChange?): Boolean {
        val open = sheet
        mutableNotice.value = null
        val result = scope.async { write()?.also { change -> open?.let { it.change += change } } }
        open?.writes?.add(result)
        return result.await() != null
    }

    fun membershipStore(ids: Set<String>): MembershipStore = object : MembershipStore {
        override fun observeCollections() = store.observeCollections()
        override fun observeMemberships() = store.observeMemberships(ids)
        override suspend fun setMembership(collectionId: String, member: Boolean) =
            sheetWrite { store.setMembership(ids, collectionId, member) }
    }

    /** Holds the editor lock until the write is done, so a recreated editor reads its result. */
    suspend fun createCollection(id: String, draft: CollectionDraft, ids: Set<String>): Boolean = sheetWrite {
        CollectionRepository.editorWriteLock.withLock { store.createAndAssign(id, draft, ids) }
    }

    fun undo() {
        val undone = notice.value ?: return
        write {
            when (undone) {
                is SelectionNotice.Liked -> store.undoLiked(undone.change)
                is SelectionNotice.Private -> store.setPrivate(undone.ids, !undone.isPrivate)
                is SelectionNotice.Memberships -> store.undoMemberships(undone.change)
                SelectionNotice.Failed, SelectionNotice.LoadFailed -> Unit
            }
            null
        }
    }

    /** [shown] timed out or was dismissed. */
    fun noticeShown(shown: SelectionNotice) {
        mutableNotice.compareAndSet(shown, null)
    }
}

private fun MembershipChange.toNotice(): SelectionNotice? =
    if (added.isEmpty() && removed.isEmpty()) null else SelectionNotice.Memberships(this)

/** The net change of both; a pair that one added and the other removed is as it was. */
private operator fun MembershipChange.plus(next: MembershipChange) = MembershipChange(
    added = (added - next.removed.toSet()) + (next.added - removed.toSet()),
    removed = (removed - next.added.toSet()) + (next.removed - added.toSet()),
    eventIds = eventIds + next.eventIds
)
