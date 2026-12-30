package me.bubblespark.tidilo.ui.screens.discover

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.TidiloApplication
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.BookmarkRepository
import me.bubblespark.tidilo.data.ImportRepository
import me.bubblespark.tidilo.data.ImportTask
import me.bubblespark.tidilo.data.TaskStatus
import me.bubblespark.tidilo.data.discover.DiscoverPick
import me.bubblespark.tidilo.data.discover.DiscoverRepository
import me.bubblespark.tidilo.data.discover.DiscoverShelf
import me.bubblespark.tidilo.data.discover.DiscoverSnapshot
import me.bubblespark.tidilo.data.discover.MapBubble
import me.bubblespark.tidilo.data.discover.RisingGroup
import me.bubblespark.tidilo.data.discover.TopicAxis
import me.bubblespark.tidilo.data.engagement.EngagementSurface
import me.bubblespark.tidilo.data.keywordmodel.KeywordRunCard
import me.bubblespark.tidilo.data.keywordmodel.KeywordRunPlace
import me.bubblespark.tidilo.data.keywordmodel.KeywordRuns
import me.bubblespark.tidilo.data.keywordmodel.StoredKeywordRuns
import me.bubblespark.tidilo.ui.screens.library.BookmarkItem

/** Everything Discover reads and writes, behind one seam so the ViewModel is JVM-testable. */
internal interface DiscoverSource {
    val privateVisible: StateFlow<Boolean>
    fun snapshot(): Flow<DiscoverSnapshot>
    fun justSaved(): Flow<List<BookmarkItem>>
    /** "Unread from RSS"; [refreshes] marks the points where newly arrived articles may join the shelf. */
    fun freshRss(refreshes: Flow<Unit>): Flow<List<DiscoverPick>>
    /** The stored bookmark [id], or null once it is gone (trashed or deleted). */
    fun bookmark(id: String): Flow<BookmarkItem?>
    /** Live stored rows for [ids]; missing IDs are omitted (trashed or deleted). */
    fun bookmarks(ids: List<String>): Flow<List<BookmarkItem>>
    fun processingTasks(): Flow<List<ImportTask>>
    fun errorTasks(): Flow<List<ImportTask>>
    suspend fun dealDeck(): List<BookmarkItem>
    suspend fun recordImpression(bookmarkId: String, surface: EngagementSurface)
    suspend fun recordDeckFlick(bookmarkId: String, surface: EngagementSurface)
    /** Toggles Like; returns the stored state afterwards, or null when the bookmark no longer exists. */
    suspend fun toggleLike(bookmarkId: String, surface: EngagementSurface): Boolean?
    /** Shelves already shown, or null before Discover recorded its first baseline. */
    fun seenShelves(): Set<DiscoverShelf>?
    fun saveSeenShelves(shelves: Set<DiscoverShelf>)
    /** Records a Peek-sheet open (`PEEK`, [EngagementSurface.DISCOVER_PEEK]). */
    suspend fun peek(bookmarkId: String)
    suspend fun snooze(bookmarkId: String)
    suspend fun neverAgain(bookmarkId: String)
    suspend fun unsuppress(bookmarkId: String)
    suspend fun muteTopic(skeletonKey: String)
    suspend fun unmuteTopic(skeletonKey: String)
    suspend fun reDeal()
    /** The Discover day whose first-open entrance already played, or null. */
    fun entranceDay(): Long?
    fun saveEntranceDay(day: Long)
    /** The run over existing bookmarks, which the Keyword model screen shows too. */
    val keywordRuns: KeywordRuns
}

/** Production [DiscoverSource] over [DiscoverRepository], [ImportRepository], and `tidilo_library_prefs`. */
internal class RepositoryDiscoverSource(
    private val discover: DiscoverRepository,
    private val imports: ImportRepository,
    private val bookmarks: BookmarkRepository,
    private val prefs: SharedPreferences,
    override val keywordRuns: KeywordRuns,
    override val privateVisible: StateFlow<Boolean> = AppConfig.isPrivateContentVisible
) : DiscoverSource {
    override fun snapshot() = discover.observeSnapshot()
    override fun justSaved() = discover.observeJustSaved()
    override fun freshRss(refreshes: Flow<Unit>) = discover.observeFreshRss(refreshes)
    override fun bookmark(id: String) = bookmarks.observeBookmark(id)
    override fun bookmarks(ids: List<String>) = discover.observeBookmarks(ids)
    override fun processingTasks(): Flow<List<ImportTask>> = imports.processingTasks
    override fun errorTasks(): Flow<List<ImportTask>> = imports.errorTasks
    override suspend fun dealDeck() = discover.dealDeck()
    override suspend fun recordImpression(bookmarkId: String, surface: EngagementSurface) = discover.recordImpression(bookmarkId, surface)
    override suspend fun recordDeckFlick(bookmarkId: String, surface: EngagementSurface) = discover.recordDeckFlick(bookmarkId, surface)
    override suspend fun toggleLike(bookmarkId: String, surface: EngagementSurface) =
        bookmarks.toggleLike(bookmarkId, System.currentTimeMillis(), surface)
    override fun seenShelves(): Set<DiscoverShelf>? =
        runCatching { prefs.getStringSet(SEEN_SHELVES_KEY, null) }.getOrNull()
            ?.mapNotNull { name -> DiscoverShelf.entries.firstOrNull { it.name == name } }?.toSet()
    override fun saveSeenShelves(shelves: Set<DiscoverShelf>) {
        val _ = runCatching { prefs.edit { putStringSet(SEEN_SHELVES_KEY, shelves.mapTo(HashSet()) { it.name }) } }
    }
    override suspend fun peek(bookmarkId: String) {
        bookmarks.recordSummaryPeek(bookmarkId, System.currentTimeMillis(), EngagementSurface.DISCOVER_PEEK)
    }
    override suspend fun snooze(bookmarkId: String) = discover.snooze(bookmarkId, EngagementSurface.DISCOVER_PEEK)
    override suspend fun neverAgain(bookmarkId: String) = discover.neverAgain(bookmarkId, EngagementSurface.DISCOVER_PEEK)
    override suspend fun unsuppress(bookmarkId: String) = discover.unsuppress(bookmarkId)
    override suspend fun muteTopic(skeletonKey: String) = discover.muteTopic(TopicAxis.ENTITY, skeletonKey)
    override suspend fun unmuteTopic(skeletonKey: String) = discover.unmuteTopic(TopicAxis.ENTITY, skeletonKey)
    override suspend fun reDeal() = discover.reDeal()
    override fun entranceDay(): Long? =
        runCatching { prefs.getLong(ENTRANCE_DAY_KEY, Long.MIN_VALUE) }.getOrNull()?.takeIf { it != Long.MIN_VALUE }
    override fun saveEntranceDay(day: Long) {
        val _ = runCatching { prefs.edit { putLong(ENTRANCE_DAY_KEY, day) } }
    }

    companion object {
        private const val PREFS_NAME = "tidilo_library_prefs"
        private const val SEEN_SHELVES_KEY = "discover_seen_shelves"
        private const val ENTRANCE_DAY_KEY = "discover_entrance_day"

        fun create(context: Context = TidiloApplication.instance) = RepositoryDiscoverSource(
            DiscoverRepository.getInstance(context),
            ImportRepository.getInstance(context),
            BookmarkRepository.getInstance(context),
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
            StoredKeywordRuns.create(context)
        )
    }
}

/** One card of "Just saved" (§4.5): an import still running, a failed import, or a saved bookmark. */
@Immutable
sealed interface JustSavedEntry {
    val key: String
    data class InProgress(val task: ImportTask) : JustSavedEntry { override val key get() = "task_${task.id}" }
    data class Failed(val task: ImportTask) : JustSavedEntry { override val key get() = "task_${task.id}" }
    data class Saved(val item: BookmarkItem) : JustSavedEntry { override val key get() = item.id }
}

enum class Greeting { PICK, GROWING, NONE }

/** The shuffle deck: [cards] in order, [index] of the top card, like states changed while it was open, and [dealGeneration] for explicit re-deals. */
data class DeckState(
    val cards: List<BookmarkItem> = emptyList(),
    val index: Int = 0,
    val likes: Map<String, Boolean> = emptyMap(),
    val dealGeneration: Int = 0,
    val emptied: Boolean = false
) {
    val current: BookmarkItem? get() = cards.getOrNull(index)
    val upcoming: BookmarkItem? get() = cards.getOrNull(index + 1)
    val exhausted: Boolean get() = cards.isNotEmpty() && index >= cards.size
    fun isLiked(item: BookmarkItem): Boolean = likes[item.id] ?: item.isLiked

    fun next(): DeckState = if (current == null) this else copy(index = index + 1)

    /** Takes a card out of the deck; the top card stays on top, or the next one takes its place. */
    fun remove(id: String): DeckState {
        val at = cards.indexOfFirst { it.id == id }
        if (at < 0) return this
        return copy(cards = cards.filterIndexed { i, _ -> i != at }, index = if (at < index) index - 1 else index)
    }

    /** Puts a removed [card] back at [at] (Undo). */
    fun restore(card: BookmarkItem, at: Int): DeckState {
        if (cards.any { it.id == card.id }) return this
        val position = at.coerceIn(0, cards.size)
        return copy(
            cards = cards.take(position) + card + cards.drop(position),
            index = if (position < index) index + 1 else index,
            emptied = false
        )
    }

    /** Drops Private cards, keeping the top card (or the next visible one) on top. */
    fun withoutPrivate(): DeckState {
        if (cards.none { it.isPrivate }) return this
        val kept = cards.filterNot { it.isPrivate }
        return copy(cards = kept, index = cards.take(index).count { !it.isPrivate })
    }

    /**
     * Reconciles dealt cards against stored bookmarks: cards in [observedIds] missing from [stored]
     * leave the deck, Private cards leave while [privateVisible] is false, and surviving cards take
     * their stored fields. Order, passed cards, and the top card's position stay intact.
     */
    fun sync(observedIds: Set<String>, stored: Map<String, BookmarkItem>, privateVisible: Boolean): DeckState {
        if (cards.isEmpty()) return this
        val kept = ArrayList<BookmarkItem>(cards.size)
        var newIndex = 0
        var changed = false
        for (i in cards.indices) {
            val card = cards[i]
            val resolved = if (card.id in observedIds) stored[card.id] else card
            if (resolved != null && (privateVisible || !resolved.isPrivate)) {
                kept.add(resolved)
                if (i < index) newIndex++
                if (resolved != card) changed = true
            } else {
                changed = true
            }
        }
        if (!changed && newIndex == index) return this
        val removedIds = if (kept.size < cards.size && likes.isNotEmpty()) {
            val keptIds = kept.mapTo(HashSet(kept.size)) { it.id }
            cards.mapNotNullTo(HashSet()) { it.id.takeIf { id -> id !in keptIds } }
        } else {
            emptySet()
        }
        return copy(
            cards = kept,
            index = newIndex,
            likes = if (removedIds.isEmpty()) likes else likes - removedIds,
            emptied = emptied || kept.isEmpty()
        )
    }
}

/** A one-shot snackbar with Undo: a card hidden from Discover, or a muted map topic ([id] is its skeleton key). */
@Immutable
data class DiscoverNotice(val kind: Kind, val id: String, val label: String) {
    enum class Kind { SNOOZED, HIDDEN, MUTED }
}

@Immutable
data class ConnectionPair(val entity: String, val first: DiscoverPick, val second: DiscoverPick)

data class DiscoverUiState(
    val loading: Boolean = true,
    /** Library size capped at [LIBRARY_COUNT_CAP], so a save into a large library does not change the state. */
    val libraryCount: Int = 0,
    val greeting: Greeting = Greeting.NONE,
    val hero: DiscoverPick? = null,
    val onThisDay: List<DiscoverPick> = emptyList(),
    val justSaved: List<JustSavedEntry> = emptyList(),
    val deck: DeckState = DeckState(),
    val sleepingGems: List<DiscoverPick> = emptyList(),
    val rising: List<RisingGroup> = emptyList(),
    val freshRss: List<DiscoverPick> = emptyList(),
    val connection: ConnectionPair? = null,
    val map: List<MapBubble> = emptyList(),
    val showHowToSave: Boolean = false,
    val newShelfCaption: DiscoverShelf? = null,
    val reDealing: Boolean = false,
    val notice: DiscoverNotice? = null,
    /** First open of this Discover day: the shelves rise in once (§7.6). */
    val playEntrance: Boolean = false,
    /** The card for existing bookmarks, or null. */
    val keywordCard: KeywordRunCard? = null
) {
    /** Shelves with content, in display order (§4.2). */
    val presentShelves: List<DiscoverShelf>
        get() = buildList {
            if (hero != null) add(DiscoverShelf.HERO)
            if (onThisDay.isNotEmpty()) add(DiscoverShelf.ON_THIS_DAY)
            if (justSaved.isNotEmpty()) add(DiscoverShelf.JUST_SAVED)
            if (deck.cards.isNotEmpty() || deck.exhausted) add(DiscoverShelf.DECK)
            if (sleepingGems.isNotEmpty()) add(DiscoverShelf.SLEEPING_GEMS)
            if (rising.isNotEmpty()) add(DiscoverShelf.RISING)
            if (freshRss.isNotEmpty()) add(DiscoverShelf.FRESH_RSS)
            if (connection != null) add(DiscoverShelf.CONNECTIONS)
            if (map.isNotEmpty()) add(DiscoverShelf.MAP)
        }

    /** A bookmark on a shelf backed by stored data (every shelf except the locally dealt deck). */
    fun storedItem(id: String): BookmarkItem? =
        hero?.item?.takeIf { it.id == id }
            ?: onThisDay.firstOrNull { it.item.id == id }?.item
            ?: justSaved.firstNotNullOfOrNull { (it as? JustSavedEntry.Saved)?.item?.takeIf { item -> item.id == id } }
            ?: sleepingGems.firstOrNull { it.item.id == id }?.item
            ?: rising.firstNotNullOfOrNull { group -> group.picks.firstOrNull { it.item.id == id }?.item }
            ?: freshRss.firstOrNull { it.item.id == id }?.item
            ?: connection?.let { listOf(it.first, it.second).firstOrNull { pick -> pick.item.id == id }?.item }

    /** The freshest copy of a bookmark on Discover: stored shelves first, then the deck. */
    fun findItem(id: String): BookmarkItem? = storedItem(id) ?: deck.cards.firstOrNull { it.id == id }
}

internal const val HOW_TO_SAVE_MAX_LIBRARY = 49

/** [DiscoverUiState.libraryCount] stops here: only the empty and small-library checks read it. */
internal const val LIBRARY_COUNT_CAP = HOW_TO_SAVE_MAX_LIBRARY + 1

/**
 * Discover home state (§4). Combines the daily snapshot, live shelves, running imports, and the deck.
 * The deck is dealt once per ViewModel (one Discover visit) and again on [dealAnother].
 */
class DiscoverViewModel internal constructor(
    private val source: DiscoverSource,
    coroutineScope: CoroutineScope? = null
) : ViewModel() {
    constructor() : this(RepositoryDiscoverSource.create())

    private val scope = coroutineScope ?: viewModelScope
    private val deck = MutableStateFlow(DeckState())
    private var seen: Set<DiscoverShelf>? = null
    private val caption = MutableStateFlow<DiscoverShelf?>(null)
    private var lastLibraryCount: Int? = null
    private var autoDealtEmpty = false
    private val extras = MutableStateFlow(Extras())
    /** Refresh points for live shelves; an emission with no collector is dropped, since resubscribing re-selects anyway. */
    private val liveRefresh = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private var entranceCheckedDay: Long? = null
    private data class RemovedCard(val at: Int, val beforeId: String?)

    /** Deck cards hidden from the Peek sheet, with their position and successor, so Undo puts them back in place. */
    private val removed = HashMap<String, RemovedCard>()

    private data class Extras(
        val reDealing: Boolean = false,
        val notice: DiscoverNotice? = null,
        val playEntrance: Boolean = false
    )

    /** An "Unread from RSS" row opened into Detail and its position on the shelf. */
    private data class HeldRow(val pick: DiscoverPick, val index: Int)

    private val heldRss = MutableStateFlow<HeldRow?>(null)

    /**
     * [heldRss] with its stored bookmark, while it may still be shown: it still exists, and it is not Private
     * while Private content is hidden. Privacy is read from storage, since Detail can mark the row Private.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val shownHeldRss: Flow<HeldRow?> = combine(
        heldRss.flatMapLatest { held ->
            if (held == null) flowOf(null)
            else source.bookmark(held.pick.item.id).map { stored -> stored?.let { held.copy(pick = held.pick.copy(item = it)) } }
        },
        source.privateVisible
    ) { held, visible -> held?.takeIf { visible || !it.pick.item.isPrivate } }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val syncedDeck: Flow<DeckState> = combine(
        deck,
        deck.map { state -> state.cards.mapTo(LinkedHashSet(state.cards.size)) { it.id } }
            .distinctUntilChanged()
            .flatMapLatest { ids ->
                if (ids.isEmpty()) flowOf(emptySet<String>() to emptyMap())
                else source.bookmarks(ids.toList()).map { rows -> ids to rows.associateBy { it.id } }
            },
        source.privateVisible
    ) { current, (observedIds, stored), visible ->
        val synced = current.sync(observedIds, stored, visible)
        if (synced.cards.any { it.id in observedIds }) autoDealtEmpty = false
        if (synced != current) deck.update { it.sync(observedIds, stored, visible) }
        synced
    }.distinctUntilChanged()

    private data class Locals(
        val deck: DeckState, val caption: DiscoverShelf?, val extras: Extras, val heldRss: HeldRow?, val keywordCard: KeywordRunCard?
    )

    private val tasks = combine(source.processingTasks(), source.errorTasks(), source.privateVisible) { running, failed, visible ->
        fun ImportTask.shown() = rssFeedId == null && (visible || !isPrivate)
        running.filter { it.shown() && (it.status == TaskStatus.QUEUED || it.status == TaskStatus.PROCESSING) }
            .map { JustSavedEntry.InProgress(it) } +
            failed.filter { it.shown() && it.status == TaskStatus.ERROR }.map { JustSavedEntry.Failed(it) }
    }

    val uiState: StateFlow<DiscoverUiState> = combine(
        source.snapshot(),
        source.justSaved(),
        source.freshRss(liveRefresh),
        tasks,
        combine(syncedDeck, caption, extras, shownHeldRss, source.keywordRuns.card(KeywordRunPlace.DISCOVER), ::Locals)
    ) { snapshot, justSaved, freshRss, taskEntries, (deckState, captionShelf, extra, held, keywordCard) ->
        val count = snapshot.libraryCount
        if (count > 0) noteEntrance(snapshot.day)
        // Deal again when the first save fills an empty library or sync emptied every dealt card.
        val firstSave = lastLibraryCount == 0 && count > 0
        val emptiedWithItems = deckState.emptied && count > 0 && !autoDealtEmpty
        if ((firstSave || emptiedWithItems) && deckState.cards.isEmpty()) {
            if (emptiedWithItems) autoDealtEmpty = true
            deal(explicit = false)
        }
        lastLibraryCount = count
        val connection = snapshot.connection?.let { (a, b) -> ConnectionPair(snapshot.connectionEntity.orEmpty(), a, b) }
        val state = if (count == 0) {
            DiscoverUiState(loading = false, libraryCount = 0, justSaved = taskEntries)
        } else {
            DiscoverUiState(
                loading = false,
                libraryCount = count.coerceAtMost(LIBRARY_COUNT_CAP),
                greeting = if (snapshot.hero != null) Greeting.PICK else Greeting.GROWING,
                hero = snapshot.hero,
                onThisDay = snapshot.onThisDay,
                justSaved = taskEntries + justSaved.map { JustSavedEntry.Saved(it) },
                deck = deckState,
                sleepingGems = snapshot.sleepingGems,
                rising = snapshot.rising,
                freshRss = freshRss.withHeld(held),
                connection = connection,
                map = snapshot.map,
                showHowToSave = count <= HOW_TO_SAVE_MAX_LIBRARY
            )
        }
        noteShelves(state.presentShelves.toSet())
        settleLikes(state)
        val latest = extras.value
        state.copy(newShelfCaption = caption.value ?: captionShelf, reDealing = extra.reDealing, notice = extra.notice,
            playEntrance = latest.playEntrance, keywordCard = keywordCard)
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), DiscoverUiState())

    init {
        deal(explicit = false)
    }

    /**
     * Shows a one-time caption for a shelf that appears for the first time after Discover was first seen
     * (§4.6). The first state ever only records the baseline, so an existing library shows no captions.
     * "Just saved" and the deck are part of every cold start and never get a caption. One caption shows per
     * visit; other new shelves stay unseen so they get their caption on a later visit.
     */
    private fun noteShelves(present: Set<DiscoverShelf>) {
        val shown = present - UNCAPTIONED_SHELVES
        val known = seen ?: source.seenShelves()
        if (known == null) {
            seen = shown
            source.saveSeenShelves(shown)
            return
        }
        seen = known
        if (caption.value != null) return
        val first = DiscoverShelf.entries.firstOrNull { it in shown && it !in known } ?: return
        caption.value = first
        seen = known + first
        source.saveSeenShelves(known + first)
    }

    /** Plays the entrance on the first Discover open of [day] only, including a day that starts while open (04:00). */
    private fun noteEntrance(day: Long) {
        if (entranceCheckedDay == day) return
        entranceCheckedDay = day
        if (source.entranceDay() == day) return
        source.saveEntranceDay(day)
        extras.update { it.copy(playEntrance = true) }
    }

    /**
     * Lets RSS articles that arrived since the last refresh point join "Unread from RSS". Called when
     * Discover starts (opening, foreground, back from Detail) and on pull-to-refresh, so the shelf never
     * grows while the reader is looking at it.
     */
    fun refreshLiveShelves() {
        val _ = liveRefresh.tryEmit(Unit)
    }

    /**
     * Keeps an "Unread from RSS" row opened into Detail at its position until [releaseOpened]. Opening it
     * records interest, which drops it from the shelf, and the return morph needs its card (§7.2).
     */
    fun holdOpened(id: String, shelf: DiscoverShelf) {
        if (shelf != DiscoverShelf.FRESH_RSS) return
        val picks = uiState.value.freshRss
        val index = picks.indexOfFirst { it.item.id == id }
        if (index >= 0) heldRss.value = HeldRow(picks[index], index)
    }

    /** The return to Discover settled: a held row follows the shelf rule again and leaves if it no longer qualifies. */
    fun releaseOpened() {
        heldRss.value = null
    }

    private fun List<DiscoverPick>.withHeld(held: HeldRow?): List<DiscoverPick> =
        if (held == null || any { it.item.id == held.pick.item.id }) this
        else toMutableList().apply { add(held.index.coerceAtMost(size), held.pick) }

    /** The UI played the entrance; returning to Discover in this visit does not replay it. */
    fun entranceShown() = extras.update { it.copy(playEntrance = false) }

    /** Draws a fresh deck (on "Deal another"). */
    fun dealAnother() = deal(explicit = true)

    private fun deal(explicit: Boolean) = launchLogged("deal the deck") {
        val cards = source.dealDeck()
        deck.update { current ->
            val next = DeckState(
                cards = cards,
                dealGeneration = if (explicit) current.dealGeneration + 1 else current.dealGeneration
            )
            if (source.privateVisible.value) next else next.withoutPrivate()
        }
        // Re-check after publishing in case privateVisible flipped between the read above and deck.update.
        if (!source.privateVisible.value) deck.update { it.withoutPrivate() }
    }

    /**
     * "Next card" or a flick on the card [id]: records a flick and advances. A second call for the same
     * card (a tap during the throw animation) does nothing, so a card advances at most once.
     */
    fun nextCard(id: String) {
        val top = deck.value.current?.takeIf { it.id == id } ?: return
        deck.update { it.next() }
        launchLogged("record a deck flick") { source.recordDeckFlick(top.id, EngagementSurface.DISCOVER_DECK) }
    }

    fun startKeywords() = launchLogged("start adding keywords") { source.keywordRuns.start() }

    fun stopKeywords() = launchLogged("stop adding keywords") { source.keywordRuns.stop() }

    fun closeKeywords(card: KeywordRunCard) = launchLogged("close the keyword card") { source.keywordRuns.close(card) }

    fun toggleDeckLike(item: BookmarkItem) = toggleLike(item, EngagementSurface.DISCOVER_DECK)

    fun togglePeekLike(item: BookmarkItem) = toggleLike(item, EngagementSurface.DISCOVER_PEEK)

    fun onPeek(id: String) = launchLogged("record a peek") { source.peek(id) }

    /** "Not now" (30 days). A dealt deck card leaves the deck at once; a failed write puts it back. */
    fun snooze(item: BookmarkItem) = hide(item, DiscoverNotice.Kind.SNOOZED) { source.snooze(it) }

    /** "Don't show again". */
    fun neverAgain(item: BookmarkItem) = hide(item, DiscoverNotice.Kind.HIDDEN) { source.neverAgain(it) }

    private fun hide(item: BookmarkItem, kind: DiscoverNotice.Kind, write: suspend (String) -> Unit) {
        val cards = deck.value.cards
        val at = cards.indexOfFirst { it.id == item.id }
        if (at >= 0) {
            removed[item.id] = RemovedCard(at, cards.getOrNull(at + 1)?.id)
            deck.update { it.remove(item.id) }
        }
        scope.launch {
            try {
                write(item.id)
                extras.update { it.copy(notice = DiscoverNotice(kind, item.id, item.title)) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                try {
                    restoreDeckCard(item.id)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (restoreError: Exception) {
                    logError("restore a deck card", restoreError)
                }
                logError("hide a card", error)
            }
        }
    }

    /** Long-press on a map bubble: mutes the entity for rediscovery (snapshot shelves drop it at once). */
    fun muteTopic(bubble: MapBubble) = launchLogged("mute a topic") {
        source.muteTopic(bubble.skeletonKey)
        extras.update { it.copy(notice = DiscoverNotice(DiscoverNotice.Kind.MUTED, bubble.skeletonKey, bubble.entity)) }
    }

    fun undo(notice: DiscoverNotice) = when (notice.kind) {
        DiscoverNotice.Kind.MUTED -> launchLogged("unmute a topic") { source.unmuteTopic(notice.id) }
        else -> launchLogged("show a hidden card again") {
            source.unsuppress(notice.id)
            restoreDeckCard(notice.id)
        }
    }

    fun noticeShown() = extras.update { it.copy(notice = null) }

    private suspend fun restoreDeckCard(id: String) {
        val entry = removed.remove(id) ?: return
        val stored = source.bookmark(id).first() ?: return
        // Private content may have been hidden or the bookmark marked Private since it left the deck.
        if (stored.isPrivate && !source.privateVisible.value) return
        deck.update { current ->
            val position = entry.beforeId?.let { nextId ->
                current.cards.indexOfFirst { it.id == nextId }.takeIf { it >= 0 }
            } ?: entry.at
            current.restore(stored, position)
        }
        if (!source.privateVisible.value) deck.update { it.withoutPrivate() }
    }

    /**
     * Drops Like overrides that every shelf showing the item (including the deck) already reflects,
     * so a later change elsewhere (Detail) shows through.
     */
    private fun settleLikes(state: DiscoverUiState) {
        val likes = deck.value.likes
        if (likes.isEmpty()) return
        val settled = likes.filter { (id, liked) ->
            val shelf = state.storedItem(id)
            val card = state.deck.cards.firstOrNull { it.id == id }
            (shelf != null || card != null) &&
                (shelf == null || shelf.isLiked == liked) &&
                (card == null || card.isLiked == liked)
        }.keys
        if (settled.isNotEmpty()) deck.update { it.copy(likes = it.likes - settled) }
    }

    /** Pull to re-deal (§4.4). A pull while a re-deal runs is ignored. */
    fun reDeal() {
        if (extras.value.reDealing) return
        refreshLiveShelves()
        extras.update { it.copy(reDealing = true) }
        scope.launch {
            try {
                source.reDeal()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                logError("re-deal", error)
            } finally {
                extras.update { it.copy(reDealing = false) }
            }
        }
    }

    /**
     * Likes or unlikes a card. The heart flips at once; the stored result then replaces it, and a
     * failure or a bookmark that no longer exists restores the previous state.
     */
    private fun toggleLike(item: BookmarkItem, surface: EngagementSurface) {
        val before = deck.value.likes[item.id]
        val optimistic = !deck.value.isLiked(item)
        deck.update { it.copy(likes = it.likes + (item.id to optimistic)) }
        fun restore() = deck.update { state ->
            state.copy(likes = if (before == null) state.likes - item.id else state.likes + (item.id to before))
        }
        scope.launch {
            try {
                val stored = source.toggleLike(item.id, surface)
                if (stored == null) restore() else deck.update { state ->
                    state.copy(likes = state.likes + (item.id to stored))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                restore()
                logError("toggle a deck like", error)
            }
        }
    }

    fun onImpression(id: String, shelf: DiscoverShelf) =
        launchLogged("record an impression") { source.recordImpression(id, surfaceOf(shelf)) }

    /** Runs [block], logging failures but never swallowing cancellation. */
    private fun launchLogged(action: String, block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                logError(action, error)
            }
        }
    }

    // android.util.Log is a stub on the JVM; a logging failure must never change the outcome.
    private fun logError(action: String, error: Exception) {
        val _ = runCatching { Log.e(TAG, "Failed to $action", error) }
    }

    private companion object {
        const val TAG = "DiscoverViewModel"
        val UNCAPTIONED_SHELVES = setOf(DiscoverShelf.JUST_SAVED, DiscoverShelf.DECK)
    }
}
