package me.bubblespark.tidilo.ui.screens.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.CollectionSort
import me.bubblespark.tidilo.data.db.CollectionWithCount
import me.bubblespark.tidilo.data.ordered

data class CollectionMembershipState(
    val rows: List<CollectionWithCount> = emptyList(), val selectedIds: Set<String> = emptySet(),
    val loading: Boolean = true, val pendingIds: Set<String> = emptySet(),
    val error: String? = null,
    /** Collections that hold some of the bookmarks, but not all. */
    val partialIds: Set<String> = emptySet(),
    /** The message of [error] keeps its place but is not shown: its Retry runs, or it is about to be shown again. */
    val messageHidden: Boolean = false
)

/** The memberships of one or more fixed bookmarks; each write is one atomic add or remove of all of them. */
internal interface MembershipStore {
    /** Every collection, with the counts the Library shows, so both sort alike. */
    fun observeCollections(): Flow<List<CollectionWithCount>>
    /** Each collection that holds any of the bookmarks, and whether it holds all that still exist. */
    fun observeMemberships(): Flow<Map<String, Boolean>>
    suspend fun setMembership(collectionId: String, member: Boolean): Boolean
}

/** Long enough to be seen, and for TalkBack to notice that the message was gone. */
private const val REPEATED_MESSAGE_GAP_MILLIS = 500L

/**
 * Persists each checkbox change as it is made. The sheet holds no unsaved selection, so closing it
 * only ends the interaction. A failed change reverts to the stored membership and offers Retry.
 */
class CollectionMembershipViewModel internal constructor(
    private val store: MembershipStore,
    private val sort: CollectionSort = AppConfig.collectionSort.value,
    private val saved: MutableMap<String, Any?> = mutableMapOf()
) : ViewModel() {
    private val mutable = MutableStateFlow(CollectionMembershipState())
    val state = mutable.asStateFlow()
    private var observation: Job? = null
    /** Collection IDs as listed; kept while the sheet is open, also across recreation, so no row moves. */
    private var order: List<String> = (saved["order"] as? List<*>).orEmpty().filterIsInstance<String>()
    /** Collections that hold every bookmark, and those that hold only some. */
    private var stored: Set<String> = emptySet()
    private var storedPartial: Set<String> = emptySet()
    /** Optimistic values for toggles that are in flight or not yet reflected by Room. */
    private val overrides = mutableMapOf<String, Boolean>()
    /** Unresolved failed changes per collection, kept until retried or superseded by a new toggle of that row. */
    private val failedChanges = linkedMapOf<String, Boolean>()
    /** Changes of the last Retry that still run; its message waits for all of them. */
    private var retriedIds: Set<String> = emptySet()
    /** Waits to show a repeated message. */
    private var repeatedMessage: Job? = null

    init { retry() }

    /** Reloads after a read failure, or re-applies every unresolved failed membership change. */
    fun retry() {
        // A failed read stops the observation; restart it even when failed writes are also retried.
        // With nothing to re-apply, Retry keeps its previous meaning: reload.
        if (observation?.isActive != true || failedChanges.isEmpty()) observe()
        if (failedChanges.isNotEmpty()) {
            val changes = failedChanges.toMap()
            failedChanges.clear()
            retriedIds = changes.keys
            changes.forEach { (id, member) -> apply(id, member) }
        }
    }

    private fun observe() {
        observation?.cancel()
        hideMessage()
        mutable.value = state.value.copy(loading = true)
        observation = viewModelScope.launch {
            try {
                combine(store.observeCollections(), store.observeMemberships(), ::Pair)
                    .collect { (current, memberships) ->
                        place(current.ordered(sort).map { it.collection.id })
                        val positions = order.withIndex().associate { (index, id) -> id to index }
                        val rows = current.sortedBy { positions[it.collection.id] }
                        val (all, some) = memberships.keys.partition(memberships::getValue)
                        stored = all.toSet()
                        storedPartial = some.toSet()
                        overrides.entries.removeAll { (id, member) ->
                            id !in state.value.pendingIds && (id in stored) == member
                        }
                        val validIds = rows.map { it.collection.id }.toSet()
                        mutable.value = state.value.copy(rows = rows, selectedIds = selection().intersect(validIds),
                            partialIds = partial().intersect(validIds), loading = false)
                        clearResolvedError()
                    }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                mutable.value = state.value.copy(loading = false)
                report("load")
            }
        }
    }

    /** Shows a failure. If a message is there already, it goes away for a moment, or the new failure would change nothing. */
    private fun report(error: String) {
        repeatedMessage?.cancel()
        val repeated = state.value.error != null
        mutable.value = state.value.copy(error = error, messageHidden = repeated)
        if (repeated) repeatedMessage = viewModelScope.launch {
            state.first { !it.loading && it.pendingIds.none(retriedIds::contains) }
            delay(REPEATED_MESSAGE_GAP_MILLIS)
            mutable.value = state.value.copy(messageHidden = false)
        }
    }

    private fun hideMessage() {
        repeatedMessage?.cancel()
        mutable.value = state.value.copy(messageHidden = state.value.error != null)
    }

    /** Ends a hidden error once everything that could still fail has succeeded. */
    private fun clearResolvedError() {
        val current = state.value
        if (current.messageHidden && !current.loading && current.pendingIds.isEmpty() && failedChanges.isEmpty() &&
            repeatedMessage?.isActive != true) mutable.value = current.copy(error = null, messageHidden = false)
    }

    /** Adds each new ID after the one it follows in [sorted]; the others stay where they are. */
    private fun place(sorted: List<String>) {
        val known = order.toHashSet()
        if (known.containsAll(sorted)) return
        val placed = order.toMutableList()
        sorted.forEachIndexed { index, id ->
            if (known.add(id)) placed.add(if (index == 0) 0 else placed.indexOf(sorted[index - 1]) + 1, id)
        }
        order = placed
        saved["order"] = ArrayList(placed)
    }

    fun toggle(id: String) {
        val current = state.value
        if (current.loading || current.error == "load" || id in current.pendingIds ||
            current.rows.none { it.collection.id == id }) return
        failedChanges.remove(id)
        apply(id, id !in current.selectedIds)
    }

    private fun apply(id: String, member: Boolean) {
        overrides[id] = member
        if (failedChanges.isEmpty()) hideMessage()
        mutable.value = state.value.copy(selectedIds = selection(), partialIds = partial(), pendingIds = state.value.pendingIds + id)
        viewModelScope.launch {
            val error = try {
                if (store.setMembership(id, member)) null else "missing"
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { "save" }
            retriedIds -= id
            if (error != null) {
                overrides.remove(id)
                if (error == "save") failedChanges[id] = member
            } else if ((id in stored) == member) {
                // Room may already have emitted this change while the write was pending.
                overrides.remove(id)
            }
            mutable.value = state.value.copy(selectedIds = selection(), partialIds = partial(), pendingIds = state.value.pendingIds - id)
            if (error != null) report(error) else clearResolvedError()
        }
    }

    private fun selection(): Set<String> =
        stored.filterNot { overrides[it] == false }.toSet() + overrides.filterValues { it }.keys

    private fun partial(): Set<String> = storedPartial - overrides.keys
}
