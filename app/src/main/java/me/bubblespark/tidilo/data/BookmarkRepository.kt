package me.bubblespark.tidilo.data

import android.content.Context
import android.content.SharedPreferences
import androidx.room.withTransaction
import me.bubblespark.tidilo.data.engagement.EngagementSurface
import me.bubblespark.tidilo.data.engagement.EngagementType
import me.bubblespark.tidilo.data.db.EngagementEventEntity
import me.bubblespark.tidilo.data.db.logicalBookmarkTag
import me.bubblespark.tidilo.data.db.TrashBookmarkRow
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingData
import androidx.paging.map
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import me.bubblespark.tidilo.data.db.BookmarkMatchField
import me.bubblespark.tidilo.data.db.BookmarkQueries
import me.bubblespark.tidilo.data.db.BookmarkSearchTerms
import me.bubblespark.tidilo.data.db.TagKind
import me.bubblespark.tidilo.data.db.normalizeTagCounts
import me.bubblespark.tidilo.data.db.TagCount
import me.bubblespark.tidilo.data.db.DomainCount
import me.bubblespark.tidilo.TidiloApplication
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.BookmarkDao
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.LikeRow
import me.bubblespark.tidilo.data.db.SelectedRow
import me.bubblespark.tidilo.data.db.TrashedBookmarkEntity
import me.bubblespark.tidilo.ui.screens.library.BookmarkItem
import me.bubblespark.tidilo.ui.screens.library.Tag
import me.bubblespark.tidilo.ui.screens.library.TrashedBookmarkItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.withIndex
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

enum class TrashMutationResult { Restored, Deleted, DuplicateInLibrary, ImportPending, Missing, IdentityConflict }

/** What one bulk Like or Unlike at [at] changed: bookmark id to its `lastInteractedAt` before. */
data class LikeChange(val liked: Boolean, val surface: EngagementSurface, val at: Long, val previous: Map<String, Long?>)

internal interface TransactionRunner {
    suspend fun <R> run(block: suspend () -> R): R
}

internal interface LegacyBookmarkAdapter {
    fun readLegacyBookmarksJson(): String?
    fun readLegacyTrashJson(): String?
    fun preloadDomainIcons(domains: List<String>)
}

class BookmarkRepository internal constructor(
    private val database: AppDatabase,
    private val legacyAdapter: LegacyBookmarkAdapter? = null,
    private val transactionRunner: TransactionRunner = object : TransactionRunner {
        override suspend fun <R> run(block: suspend () -> R): R = database.withTransaction(block)
    },
    private val repositoryScope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
    autoInitialize: Boolean = true,
    private val clock: () -> Long = System::currentTimeMillis,
    private val domainPolicyStore: DomainPolicyStore? = null
) {

    private val bookmarkDao = database.bookmarkDao()
    private val trashDao = database.trashDao()
    private val engagementDao = database.engagementDao()
    private val entityCandidateDao = database.entityCandidateDao()
    private val relatedBookmarkDao = database.relatedBookmarkDao()
    private val selectionDao = database.bookmarkSelectionDao()

    private val _isInitialized = MutableStateFlow(false)
    val isInitialized: StateFlow<Boolean> = _isInitialized.asStateFlow()

    private val _initializationFailure = MutableStateFlow<Throwable?>(null)
    val initializationFailure: StateFlow<Throwable?> = _initializationFailure.asStateFlow()
    @Volatile
    private var initializationJob: Job? = null
    private val queryRetry = MutableStateFlow(0)

    /** Retry startup reads without depending on an eager full-library emission. */
    @Synchronized
    fun retryInitialization() {
        if (initializationJob?.isActive == true) return
        if (_isInitialized.value) {
            _initializationFailure.value = null
            queryRetry.update { it + 1 }
            return
        }
        initializationJob = repositoryScope.launch {
            _initializationFailure.value = null
            try {
                val adapter = legacyAdapter
                val privateLookup: (String?) -> Boolean = { domainPolicyStore?.isPrivateDomain(it) == true }
                val count = bookmarkDao.getCount()
                if (count == 0) {
                    if (adapter != null) {
                        domainPolicyStore?.awaitReady()
                        val legacyJson = adapter.readLegacyBookmarksJson()
                        val initialList = if (!legacyJson.isNullOrBlank()) {
                            val parsed = parseBookmarks(legacyJson, isPrivateDomain = privateLookup)
                            if (parsed.isNotEmpty()) parsed else getInitialSampleBookmarks()
                        } else {
                            getInitialSampleBookmarks()
                        }
                        bookmarkDao.insertAll(initialList.map { BookmarkEntity.fromBookmarkItem(it) })
                        warmUpDomainIconsAsync(initialList)
                    }
                } else {
                    warmUpDomainIconsAsync()
                }

                // Check legacy trash in SharedPreferences
                if (adapter != null && trashDao.getCount() == 0) {
                    domainPolicyStore?.awaitReady()
                    val legacyTrashJson = adapter.readLegacyTrashJson()
                    if (!legacyTrashJson.isNullOrBlank()) {
                        val parsedTrash = parseTrash(legacyTrashJson, isPrivateDomain = privateLookup)
                        if (parsedTrash.isNotEmpty()) {
                            trashDao.insertAll(parsedTrash.map { TrashedBookmarkEntity.fromTrashedBookmarkItem(it) })
                        }
                    }
                }

                trashDao.purgeExpired(clock() - TRASH_RETENTION_MS)
                _isInitialized.value = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _initializationFailure.value = e
            }
        }
    }

    /** Waits for startup attempts to settle before readers subscribe again. */
    suspend fun retryInitializationAndAwait() {
        initializationJob?.join()
        retryInitialization()
        initializationJob?.join()
    }

    init {
        if (autoInitialize) {
            retryInitialization()
        }
    }

    /** Persists a bookmark before returning, retaining any existing record if replacement fails. */
    suspend fun addBookmarkAndAwait(item: BookmarkItem) = withContext(Dispatchers.IO) {
        domainPolicyStore?.awaitReady()
        val domain = DomainIconManager.extractDomain(item.url)
        val savedItem = transactionRunner.run {
            persistMergedBookmarkInTransaction(
                item = item,
                bookmarkDao = bookmarkDao,
                isPrivateDomain = { domainPolicyStore?.isPrivateDomainCommitted(it) == true },
                validateRssWrite = { finalItem, feedId ->
                    val feed = database.rssDao().feed(feedId)
                    val blocked = database.rssDao().rssWriteConflict(finalItem.url, finalItem.id)
                    if (feed == null || feed.deleted || blocked ||
                        (finalItem.isPrivate && !me.bubblespark.tidilo.config.AppConfig.isPrivateContentBookmarkable.value)) {
                        throw me.bubblespark.tidilo.data.rss.RssImportSkipped()
                    }
                }
            )
        }
        // Room publishes the committed bookmark; auxiliary cache work cannot fail the save.
        repositoryScope.launch {
            domainPolicyStore?.registerDomain(domain)
            warmUpDomainIconsAsync(listOf(savedItem))
        }
    }

    /**
     * Autosaves only the note column by ID; no loaded page is required.
     * The write completes even if the caller leaves the screen mid-save.
     */
    suspend fun saveNote(id: String, note: String): Unit = withContext(NonCancellable + Dispatchers.IO) {
        val now = clock()
        transactionRunner.run {
            val previous = bookmarkDao.getBookmarkById(id)?.note
            bookmarkDao.updateNote(id, note, now)
            // A note that goes from blank to non-blank is a signal of interest; editing an existing note is not.
            if (previous != null && previous.isBlank() && note.isNotBlank()) {
                recordEvent(id, EngagementType.NOTE_WRITTEN, EngagementSurface.DETAIL, now)
            }
        }
    }

    /**
     * Toggles Like and records LIKE or UNLIKE. Returns the stored state after the toggle, or null when the
     * bookmark is missing (nothing is recorded).
     */
    suspend fun toggleLike(id: String, now: Long, surface: EngagementSurface = EngagementSurface.UNKNOWN): Boolean? =
        withContext(Dispatchers.IO) {
            transactionRunner.run {
                val wasLiked = bookmarkDao.isLiked(id) ?: return@run null
                bookmarkDao.toggleLike(id, now)
                recordEvent(id, if (wasLiked) EngagementType.UNLIKE else EngagementType.LIKE, surface, now)
                !wasLiked
            }
        }

    suspend fun recordBrowserOpen(id: String, now: Long, surface: EngagementSurface = EngagementSurface.UNKNOWN) =
        recordInterest(id, EngagementType.BROWSER_OPEN, surface, now)

    suspend fun recordDetailView(id: String, now: Long, surface: EngagementSurface = EngagementSurface.UNKNOWN) =
        recordInterest(id, EngagementType.DETAIL, surface, now)

    suspend fun recordSummaryPeek(id: String, now: Long, surface: EngagementSurface = EngagementSurface.UNKNOWN) =
        recordInterest(id, EngagementType.PEEK, surface, now)

    /** Renews `lastInteractedAt` and records [type] in one transaction; a missing bookmark records nothing. */
    private suspend fun recordInterest(id: String, type: EngagementType, surface: EngagementSurface, now: Long): Unit =
        withContext(Dispatchers.IO) {
            transactionRunner.run {
                if (bookmarkDao.touch(id, now) > 0) recordEvent(id, type, surface, now)
            }
        }

    private suspend fun recordEvent(id: String, type: EngagementType, surface: EngagementSurface, at: Long) =
        engagementDao.insert(EngagementEventEntity(bookmarkId = id, type = type.code, surface = surface.code, at = at))

    /** Skeleton key of each of [values] -> the library spelling a write would store; absent when the library has none. */
    suspend fun canonicalSpellings(values: List<String>): Map<String, String> =
        bookmarkDao.findCanonicalEntitySpellings(values.map(::entitySkeletonKey))

    /**
     * Applies a chosen AI proposal in one transaction. A null field keeps the value stored at write time, so fields
     * the user did not take are never rewritten from a stale snapshot; an empty [entities] clears the keywords.
     * With null [entities], [declined] is removed from and [added] appended to the keywords stored at write time; the
     * last of [added] are left out beyond the limit.
     * Candidates the applied [entities] adopt are deleted, and non-empty [pageTags] from the reviewed page replace the
     * candidates of a non-RSS bookmark (RSS keeps feed categories as its source) without becoming its entities here.
     * The candidates of [declined], the keywords the user turned off, are deleted, or the daily maintenance run could add
     * them again. False when the bookmark is gone.
     */
    suspend fun applyAiProposal(
        id: String,
        description: String? = null,
        category: String? = null,
        subcategory: String? = null,
        entities: List<String>? = null,
        pageTags: List<String> = emptyList(),
        added: List<String> = emptyList(),
        declined: List<String> = emptyList()
    ): Boolean = applyProposal(id, description, category, subcategory, entities, pageTags, added, declined) != null

    private suspend fun applyProposal(
        id: String,
        description: String? = null,
        category: String? = null,
        subcategory: String? = null,
        entities: List<String>? = null,
        pageTags: List<String> = emptyList(),
        added: List<String> = emptyList(),
        declined: List<String> = emptyList()
    ): List<String>? = withContext(NonCancellable + Dispatchers.IO) {
        transactionRunner.run {
            val current = bookmarkDao.getBookmarkById(id) ?: return@run null
            val declinedKeys = declined.map(::entitySkeletonKey)
            val newEntities = entities
                ?: (current.entities.filterNot { entitySkeletonKey(it) in declinedKeys } + added).takeIf { it != current.entities }
            val tag = if (category == null && subcategory == null && newEntities == null) null
            else Tag.fromDisplayValues(category ?: current.category, subcategory ?: current.subcategory, newEntities ?: current.entities)
            if (!bookmarkDao.updateDescriptionAndTag(id, description, tag, clock())) return@run null
            // Stored entities are read back because aliases may have resolved a proposed spelling.
            val storedEntities = bookmarkDao.getBookmarkById(id)?.entities ?: newEntities ?: current.entities
            if (newEntities != null) entityCandidateDao.deleteKeys(id, storedEntities.map(::entitySkeletonKey))
            if (current.rssFeedId == null) {
                EntityCandidateStore(entityCandidateDao, bookmarkDao, clock).collect(id, pageTags, promoteSelf = false)
            }
            // After collect, which stores a declined page tag again; outside its branch, because old candidates count too.
            if (declinedKeys.isNotEmpty()) entityCandidateDao.deleteKeys(id, declinedKeys)
            storedEntities
        }
    }

    /**
     * Writes a Tagging Session Accept: [entities] replace the bookmark's entities, and a null axis keeps the stored
     * value. No page tag is collected, so a tag the user left unselected is never stored or promoted here.
     * Returns the canonicalized entities stored on the bookmark, or null when the bookmark is gone.
     */
    suspend fun acceptTaggingProposal(id: String, entities: List<String>, category: String?, subcategory: String?): List<String>? =
        applyProposal(id, category = category, subcategory = subcategory, entities = entities)

    /** Keys of [id]'s entities as stored after alias resolution; [fallback] when the bookmark is gone. */
    private suspend fun storedEntityKeys(id: String, fallback: List<String>): List<String> =
        (bookmarkDao.getBookmarkById(id)?.entities ?: fallback).map(::entitySkeletonKey)

    /** Page tag candidates of one bookmark that have not become entities, in page order. */
    fun entityCandidates(bookmarkId: String): Flow<List<String>> =
        entityCandidateDao.observeForBookmark(bookmarkId).map { rows ->
            rows.map { it.value }.filterNot(EntityTagPolicy::isAutomaticNoise)
        }

    /**
     * Commits a tag-dialog edit: classification, Private status, and staged cross-bookmark spelling
     * replacements persist together or not at all. The note and other fields are left untouched.
     * Applies explicit library spellings before re-resolving a possibly stale display-value draft.
     */
    suspend fun updateBookmarkTags(
        id: String,
        tag: Tag,
        isPrivate: Boolean,
        replacements: Map<String, String> = emptyMap(),
        updatedAt: Long = clock()
    ) = withContext(NonCancellable + Dispatchers.IO) {
        transactionRunner.run {
            requireNotNull(bookmarkDao.getBookmarkById(id)) { "Bookmark no longer exists" }
            bookmarkDao.replaceEntitySpellings(replacements, updatedAt)
            val entities = tag.entities.map { replacements[entitySkeletonKey(it)] ?: it }
            bookmarkDao.updateTagAndPrivate(id, tag.category, tag.subcategory, entities, isPrivate, updatedAt)
            // An entity matching a page tag adopts that candidate; removing the entity later never restores it.
            // Stored entities are read back because aliases may have resolved a typed spelling to its target.
            entityCandidateDao.deleteKeys(id, storedEntityKeys(id, entities))
        }
    }

    /**
     * Moves a bookmark to the trash.
     * - Excludes the item from the active bookmark list.
     * - Retains in trash up to [capacity] (evicting oldest items beyond limit).
     */
    suspend fun moveToTrash(
        bookmarkId: String,
        now: Long = clock(),
        capacity: Int = MAX_TRASH_CAPACITY
    ): Boolean = withContext(Dispatchers.IO) {
        transactionRunner.run {
            val bookmark = bookmarkDao.getBookmarkById(bookmarkId) ?: return@run false
            trashDao.insert(bookmark.toTrashed(now))
            bookmarkDao.deleteById(bookmarkId)
            trashDao.enforceCapacity(capacity)
            true
        }
    }

    private fun BookmarkEntity.toTrashed(at: Long) =
        TrashedBookmarkEntity.fromTrashedBookmarkItem(TrashedBookmarkItem(copy(isLiked = false).toBookmarkItem(), at))

    /** Ids of every bookmark in [filter]'s list, loaded or not, in list order. */
    suspend fun listIds(filter: BookmarkListFilter): List<String> = withContext(Dispatchers.IO) {
        selectionDao.listIds(BookmarkQueries.listIds(filter))
    }

    /** Those of [ids] that are in [filter]'s list, read again whenever the list may have changed. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun observeSelected(filter: BookmarkListFilter, ids: Collection<String>): Flow<List<SelectedRow>> {
        if (ids.isEmpty()) return flowOf(emptyList())
        val chunks = ids.distinct().chunked(BULK_CHUNK)
        return selectionDao.observeChanges().mapLatest {
            chunks.flatMap { selectionDao.selected(BookmarkQueries.selected(filter, it)) }
        }.distinctUntilChanged()
    }

    /** Runs [write] on [ids] in chunks, in one transaction that completes even if the caller goes away. */
    private suspend fun <R> bulkWrite(ids: Collection<String>, write: suspend (List<String>) -> List<R>): List<R> =
        withContext(NonCancellable + Dispatchers.IO) {
            transactionRunner.run { ids.distinct().chunked(BULK_CHUNK).flatMap { write(it) } }
        }

    /** Likes or unlikes the [ids] that differ, recording LIKE or UNLIKE for each, and returns what changed. */
    suspend fun setLiked(ids: Collection<String>, liked: Boolean, surface: EngagementSurface): LikeChange {
        val now = clock()
        val changed = writeLikes(ids, liked, surface, now) { if (liked) now else it.lastInteractedAt }
        return LikeChange(liked, surface, now, changed.associate { it.id to it.lastInteractedAt })
    }

    /**
     * Takes back [change] where it still stands, recording the opposite event. Each bookmark gets back the interaction
     * time the Like replaced, so an unread RSS article is unread again; a later interaction keeps its own time.
     */
    suspend fun undoLiked(change: LikeChange) {
        writeLikes(change.previous.keys, !change.liked, change.surface, clock()) {
            if (change.liked && it.lastInteractedAt == change.at) change.previous[it.id] else it.lastInteractedAt
        }
    }

    /** Returns the rows that differed, as they were. */
    private suspend fun writeLikes(
        ids: Collection<String>, liked: Boolean, surface: EngagementSurface, now: Long, interactedAt: (LikeRow) -> Long?
    ): List<LikeRow> {
        val type = if (liked) EngagementType.LIKE else EngagementType.UNLIKE
        return bulkWrite(ids) { chunk ->
            selectionDao.rowsToSetLiked(chunk, liked).also { rows ->
                selectionDao.updateLikes(rows.map { LikeRow(it.id, liked, interactedAt(it)) })
                engagementDao.insertAll(rows.map { EngagementEventEntity(bookmarkId = it.id, type = type.code, surface = surface.code, at = now) })
            }
        }
    }

    /** Sets Private on the [ids] that differ and returns them. */
    suspend fun setPrivate(ids: Collection<String>, isPrivate: Boolean): List<String> {
        val now = clock()
        return bulkWrite(ids) { chunk ->
            selectionDao.idsToSetPrivate(chunk, isPrivate).also { selectionDao.setPrivate(it, isPrivate, now) }
        }
    }

    /**
     * [moveToTrash] for several bookmarks. Their times are 1 ms apart in list order, so Trash shows them in that order
     * and all later than what is already there, so [capacity] evicts older deletions first.
     */
    suspend fun moveAllToTrash(ids: Collection<String>, now: Long = clock(), capacity: Int = MAX_TRASH_CAPACITY): Unit =
        withContext(NonCancellable + Dispatchers.IO) {
            transactionRunner.run {
                val chunks = ids.distinct().chunked(BULK_CHUNK)
                val rows = chunks.flatMap { selectionDao.bookmarks(it) }
                    .sortedWith(compareByDescending<BookmarkEntity> { it.createdAt }.thenByDescending { it.id })
                val newest = maxOf(now, (selectionDao.newestTrashedAt() ?: 0) + rows.size)
                trashDao.insertAll(rows.mapIndexed { index, row -> row.toTrashed(newest - index) })
                chunks.forEach { selectionDao.deleteBookmarks(it) }
                trashDao.enforceCapacity(capacity)
            }
        }

    /** Deletes [ids] without moving them to Trash; rows that belong to them go with them. */
    suspend fun deletePermanently(ids: Collection<String>) {
        bulkWrite<Nothing>(ids) { chunk ->
            selectionDao.deleteBookmarks(chunk)
            emptyList()
        }
    }

    /** Trash consumers own their error UI and must not wait forever on a failed startup/read. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun observeTrash(showPrivate: Boolean): Flow<List<TrashBookmarkRow>> =
        combine(isInitialized, initializationFailure) { initialized, error -> initialized to error }
            .flatMapLatest { (initialized, error) ->
                when {
                    error != null -> flow { throw error }
                    initialized -> trashDao.observeTrash(showPrivate)
                    else -> emptyFlow()
                }
            }

    /** Never replace an active URL owner; the snapshot and its removal commit together. */
    suspend fun restoreFromTrash(id: String): TrashMutationResult = withContext(Dispatchers.IO) {
        transactionRunner.run {
            val snapshot = trashDao.getById(id) ?: return@run TrashMutationResult.Missing
            if (bookmarkDao.getBookmarkByUrl(snapshot.url) != null) return@run TrashMutationResult.DuplicateInLibrary
            if (bookmarkDao.getBookmarkById(id) != null) return@run TrashMutationResult.IdentityConflict
            if (trashDao.hasConflictingImport(snapshot.url)) return@run TrashMutationResult.ImportPending
            val bookmark = snapshot.toTrashedBookmarkItem().bookmark.copy(isLiked = false)
            bookmarkDao.insertOrUpdate(BookmarkEntity.fromBookmarkItem(bookmark))
            trashDao.deleteById(id)
            TrashMutationResult.Restored
        }
    }

    /** A stale Trash action cannot remove the restored bookmark or shared image files. */
    suspend fun deleteFromTrash(id: String): TrashMutationResult = withContext(Dispatchers.IO) {
        transactionRunner.run {
            if (trashDao.deleteByIdCounted(id) == 0) TrashMutationResult.Missing else TrashMutationResult.Deleted
        }
    }

    /**
     * Synchronizes domain policies and preloads cached icons without network access.
     */
    private fun warmUpDomainIconsAsync(items: List<BookmarkItem>? = null) {
        repositoryScope.launch {
            val domains = items?.mapNotNull { DomainIconManager.extractDomain(it.url) }?.distinct()
                ?: bookmarkDao.distinctDomains()
            domainPolicyStore?.syncDomains(domains)
            legacyAdapter?.preloadDomainIcons(domains)
        }
    }

    /** Each input generation owns a Pager; callers switch generations before caching in the ViewModel. */
    fun pagedBookmarks(query: String, domain: String?, showPrivate: Boolean, source: BookmarkSource = BookmarkSource.ALL, rssFeedId: String? = null): Flow<PagingData<BookmarkItem>> =
        bookmarkPager(placeholders = true) {
            when {
                query.isNotBlank() || source != BookmarkSource.ALL || rssFeedId != null -> bookmarkDao.search(BookmarkQueries.results(query, showPrivate, domain, source, rssFeedId))
                domain != null -> bookmarkDao.byDomain(domain, showPrivate)
                else -> bookmarkDao.timeline(showPrivate)
            }
        }.flow.map { page -> page.map { it.toBookmarkItem() } }

    internal fun pagedSearchResults(query: String, showPrivate: Boolean): Flow<PagingData<BookmarkSearchResult>> {
        val terms = BookmarkSearchTerms.parse(query)
        return bookmarkPager(placeholders = false) {
            if (query.isBlank()) bookmarkDao.timeline(showPrivate)
            else bookmarkDao.search(BookmarkQueries.results(terms, showPrivate))
        }.flow.map { page ->
            // Each generation re-reads aliases, since an alias change invalidates the search source.
            val aliasTargets = terms.aliasKeys.flatMapTo(HashSet()) { bookmarkDao.aliasTargetsMatching(it, showPrivate) }
            page.map { row -> BookmarkSearchResult(row.toBookmarkItem(), terms.matchingFields(row, aliasTargets)) }
        }
    }

    /**
     * [placeholders] keeps list indices absolute, so a Room invalidation (such as the view record Detail writes)
     * reloads around the same rows instead of shifting the restored scroll position.
     */
    private fun bookmarkPager(placeholders: Boolean, source: () -> PagingSource<Int, BookmarkEntity>) =
        Pager(
            config = PagingConfig(
                pageSize = 30, prefetchDistance = 10, initialLoadSize = 60,
                maxSize = 150, enablePlaceholders = placeholders
            ),
            pagingSourceFactory = source
        )

    fun observeBookmark(id: String): Flow<BookmarkItem?> = bookmarkDao.observeById(id).map { it?.toBookmarkItem() }

    fun observeDomainCounts(showPrivate: Boolean, source: BookmarkSource = BookmarkSource.ALL): Flow<List<DomainCount>> = observeSafely { bookmarkDao.domainCounts(showPrivate, source.sqlValue) }

    fun observeRssFeedGroups(showPrivate: Boolean): Flow<List<me.bubblespark.tidilo.data.db.RssFeedGroup>> =
        observeSafely { database.rssDao().observeLibraryGroups(showPrivate) }

    /** Subscribed (not deleted) feeds, whether or not any of their articles is visible. */
    fun observeRssFeedCount(): Flow<Int> = observeSafely { database.rssDao().observeActiveFeedCount() }

    fun observeCollectionCounts(): Flow<CollectionCounts> = observeSafely { bookmarkDao.observeCollectionCounts() }

    fun observeCount(query: String, domain: String?, showPrivate: Boolean, source: BookmarkSource = BookmarkSource.ALL, rssFeedId: String? = null): Flow<Int> =
        observeSafely { bookmarkDao.observeCount(BookmarkQueries.count(query, showPrivate, domain, source, rssFeedId)) }

    suspend fun distinctDomains(): List<String> = withContext(Dispatchers.IO) { bookmarkDao.distinctDomains() }

    fun observeDomains(): Flow<List<String>> = observeSafely { bookmarkDao.observeDistinctDomains() }

    internal fun observeTagCounts(selected: Set<String>, showPrivate: Boolean, kind: TagKind): Flow<List<TagCount>> =
        observeSafely { bookmarkDao.tagCounts(BookmarkQueries.tags(selected, showPrivate, kind)) }
            .map { normalizeTagCounts(it, kind) }

    /** Unfiltered active entities; failures propagate so manual entry cannot silently bypass lookup. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    internal fun observeEntityLibrary(): Flow<Map<String, String>> = isInitialized.flatMapLatest { ready ->
        if (!ready) kotlinx.coroutines.flow.emptyFlow() else bookmarkDao.tagCounts(BookmarkQueries.tags(emptySet(), true, TagKind.ENTITY))
            .map { rows -> rows.associate { entitySkeletonKey(it.value) to it.value } }
    }

    /** Alias source key -> live target spelling, across hidden Private bookmarks like [observeEntityLibrary]. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    internal fun observeEntityAliases(): Flow<Map<String, String>> = isInitialized.flatMapLatest { ready ->
        if (!ready) kotlinx.coroutines.flow.emptyFlow() else database.entityMergeDao().observeAliases(showPrivate = true)
            .map { rows -> rows.associate { it.fromKey to it.toValue } }
    }

    /**
     * Bookmarks related to [id] by shared keywords, then by site; empty when [id] is gone. The first result comes at
     * once and later changes are debounced. A failed load gives none, and the next change loads again.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)
    internal fun observeRelated(id: String, showPrivate: Boolean): Flow<List<RelatedBookmark>> = isInitialized.flatMapLatest { ready ->
        if (!ready) emptyFlow() else relatedBookmarkDao.observeChanges().withIndex()
            .debounce { if (it.index == 0) 0L else RELATED_DEBOUNCE_MS }
            .mapLatest {
                try {
                    loadRelated(id, showPrivate)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            }
            .distinctUntilChanged()
    }

    private suspend fun loadRelated(id: String, showPrivate: Boolean): List<RelatedBookmark> {
        val source = bookmarkDao.getBookmarkById(id)?.toBookmarkItem() ?: return emptyList()
        val keys = source.tag.entities.map(::entitySkeletonKey)
        val frequencies = if (keys.isEmpty()) emptyList() else relatedBookmarkDao.keyFrequencies(keys)
        val weights = relatedWeights(frequencies.associate { it.key to it.df }, bookmarkDao.getCount())
        val scored = if (weights.isEmpty()) emptyList() else relatedBookmarkDao.ranked(BookmarkQueries.related(id, weights, showPrivate))
        val sameDomain = source.domain?.let { relatedBookmarkDao.sameDomain(it, id, showPrivate, RELATED_SAME_SITE_LIMIT) }.orEmpty()
        return pickRelated(source, weights, scored.map { it.toBookmarkItem() }, sameDomain.map { it.toBookmarkItem() })
    }

    /** Keeps failed observers retryable and prevents reads racing database initialization. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun <T> observeSafely(query: () -> Flow<T>): Flow<T> =
        combine(isInitialized, queryRetry) { initialized, attempt -> initialized to attempt }
            .flatMapLatest { (initialized, _) ->
                if (!initialized) emptyFlow() else flow { emitAll(query()) }.catch {
                    if (it is CancellationException) throw it
                    _initializationFailure.value = it
                }
            }

    companion object {
        private const val RELATED_DEBOUNCE_MS = 300L
        /** Keeps `IN (...)` under SQLite's bind limit. */
        internal const val BULK_CHUNK = 500
        const val TRASH_RETENTION_DAYS = 30L
        const val TRASH_RETENTION_MS = 30L * 24 * 60 * 60 * 1000L
        const val MAX_TRASH_CAPACITY = 100

        @Volatile
        private var INSTANCE: BookmarkRepository? = null

        fun getInstance(context: Context = TidiloApplication.instance): BookmarkRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: createProductionInstance(context.applicationContext).also { INSTANCE = it }
            }
        }

        private fun createProductionInstance(appContext: Context): BookmarkRepository {
            val prefs: SharedPreferences =
                appContext.getSharedPreferences("tidilo_bookmark_prefs", Context.MODE_PRIVATE)
            val adapter = object : LegacyBookmarkAdapter {
                override fun readLegacyBookmarksJson(): String? = prefs.getString("bookmarks_list", null)
                override fun readLegacyTrashJson(): String? = prefs.getString("trashed_bookmarks_list", null)
                override fun preloadDomainIcons(domains: List<String>) {
                    DomainIconManager.preloadIcons(appContext, domains)
                }
            }
            return BookmarkRepository(
                database = AppDatabase.getInstance(appContext),
                legacyAdapter = adapter,
                domainPolicyStore = DomainPolicyStore.getInstance(appContext)
            )
        }

        fun serializeBookmarkToObj(item: BookmarkItem): JSONObject {
            return JSONObject().apply {
                put("id", item.id)
                put("title", item.title)
                put("url", item.url)
                put("description", item.description)
                val tagObj = JSONObject().apply {
                    put("category", item.tag.category)
                    put("subcategory", item.tag.subcategory)
                    val entitiesArray = JSONArray()
                    item.tag.entities.forEach { entitiesArray.put(it) }
                    put("entities", entitiesArray)
                }
                put("tag", tagObj)
                put("createdAt", item.createdAt)
                put("updatedAt", item.updatedAt)
                put("note", item.note)
                put("isPrivate", item.isPrivate)
            }
        }

        fun parseBookmarkFromObj(
            obj: JSONObject,
            isPrivateDomain: (String?) -> Boolean = { false }
        ): BookmarkItem {
            val id = obj.getString("id")
            val url = obj.getString("url")
            val tagObj = obj.optJSONObject("tag")
            val entitiesList = mutableListOf<String>()
            tagObj?.optJSONArray("entities")?.let { ea ->
                for (j in 0 until ea.length()) {
                    entitiesList.add(ea.getString(j))
                }
            }
            val tag = logicalBookmarkTag(
                category = tagObj?.opt("category") as? String,
                subcategory = tagObj?.opt("subcategory") as? String,
                entities = entitiesList
            )
            val now = System.currentTimeMillis()
            val createdAt = obj.optLong("createdAt", now)
            val updatedAt = obj.optLong("updatedAt", createdAt)
            val note = obj.optString("note", "")
            val isPrivate = obj.readLegacyCompatiblePrivateFlag() ||
                isPrivateDomain(DomainIconManager.extractDomain(url))
            return BookmarkItem(
                id = id,
                title = obj.getString("title"),
                url = url,
                description = obj.getString("description"),
                tag = tag,
                createdAt = createdAt,
                updatedAt = updatedAt,
                note = note,
                isPrivate = isPrivate
            )
        }

        fun serializeBookmarks(items: List<BookmarkItem>): String {
            val array = JSONArray()
            items.forEach { item ->
                array.put(serializeBookmarkToObj(item))
            }
            return array.toString()
        }

        fun serializeTrash(items: List<TrashedBookmarkItem>): String {
            val array = JSONArray()
            items.forEach { item ->
                val obj = JSONObject().apply {
                    put("trashedAt", item.trashedAt)
                    put("bookmark", serializeBookmarkToObj(item.bookmark))
                }
                array.put(obj)
            }
            return array.toString()
        }

        fun parseTrash(
            json: String,
            isPrivateDomain: (String?) -> Boolean = { false }
        ): List<TrashedBookmarkItem> {
            return runCatching {
                val array = JSONArray(json)
                val list = mutableListOf<TrashedBookmarkItem>()
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val trashedAt = obj.getLong("trashedAt")
                    val bookmarkObj = obj.getJSONObject("bookmark")
                    val bookmark = parseBookmarkFromObj(bookmarkObj, isPrivateDomain)
                    list.add(TrashedBookmarkItem(bookmark, trashedAt))
                }
                list
            }.getOrDefault(emptyList())
        }

        fun parseBookmarks(
            json: String,
            sampleBookmarks: List<BookmarkItem> = emptyList(),
            queueTagsMap: Map<String, Tag> = emptyMap(),
            isPrivateDomain: (String?) -> Boolean = { false }
        ): List<BookmarkItem> {
            return runCatching {
                val array = JSONArray(json)
                val list = mutableListOf<BookmarkItem>()
                val sampleMap = sampleBookmarks.associateBy { it.id }

                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val id = obj.getString("id")
                    val url = obj.getString("url")
                    val tagObj = obj.optJSONObject("tag")
                    val entitiesList = mutableListOf<String>()
                    tagObj?.optJSONArray("entities")?.let { ea ->
                        for (j in 0 until ea.length()) {
                            entitiesList.add(ea.getString(j))
                        }
                    }
                    var tag = Tag.fromDisplayValues(
                        category = tagObj?.optString("category", Tag.DEFAULT_TAG),
                        subcategory = tagObj?.optString("subcategory", Tag.DEFAULT_TAG),
                        entities = entitiesList
                    )

                    // Self-healing: if tag is DEFAULT_TAG or empty, recover from sample bookmarks or queue history
                    if (tag.category == Tag.DEFAULT_TAG || tag.subcategory == Tag.DEFAULT_TAG || tag.entities.isEmpty()) {
                        val repairedTag = sampleMap[id]?.tag
                            ?: sampleMap.values.find { it.url == url }?.tag
                            ?: queueTagsMap[url]
                            ?: when {
                                url.contains("share.google/PMNsmZyE1xb29GBQw") ->
                                    Tag.create("Tool", "Tech", listOf("Antigravity", "Android", "Codelab"))
                                url.contains("developer.android.com/design/ui/mobile/guides/foundations/motion") ->
                                    Tag.create("Reference", "Tech", listOf("Android", "Motion", "Gestures"))
                                url.contains("developer.android.com/compose") ->
                                    Tag.create("Reference", "Tech", listOf("Jetpack Compose", "Android Studio"))
                                else ->
                                    Tag.create("Article", "Tech", listOf("Web"))
                            }
                        tag = repairedTag
                    }

                    val now = System.currentTimeMillis()
                    val createdAt = obj.optLong("createdAt", now)
                    val updatedAt = obj.optLong("updatedAt", createdAt)
                    val note = obj.optString("note", "")
                    val isPrivate = obj.readLegacyCompatiblePrivateFlag() ||
                        isPrivateDomain(DomainIconManager.extractDomain(url))
                    list.add(
                        BookmarkItem(
                            id = id,
                            title = obj.getString("title"),
                            url = url,
                            description = obj.getString("description"),
                            tag = tag,
                            createdAt = createdAt,
                            updatedAt = updatedAt,
                            note = note,
                            isPrivate = isPrivate
                        )
                    )
                }
                list
            }.getOrDefault(emptyList())
        }

        fun getInitialSampleBookmarks(): List<BookmarkItem> {
            return listOf(
                BookmarkItem(
                    id = "b1",
                    title = "bubblespark/Tidilo: On-Device AI Bookmark & Knowledge Manager for Android",
                    url = "https://github.com/bubblespark/Tidilo",
                    description = "An intelligent, privacy-first personal bookmark and knowledge manager for Android that uses local Gemini Nano via AICore to automatically summarize, categorize, and extract entity keywords without cloud APIs.",
                    tag = Tag.create(
                        category = "Tool",
                        subcategory = "Tech",
                        entities = listOf("Android", "Gemini Nano", "AICore", "Jetpack Compose", "GitHub")
                    )
                )
            )
        }
    }
}

/**
 * Resolves the effective Private flag from [isPrivateDomain], merges [item] with any existing
 * row matched by URL or ID, validates RSS writes when applicable, and persists via
 * [BookmarkDao.insertReplacingUrl].
 */
internal suspend fun persistMergedBookmarkInTransaction(
    item: BookmarkItem,
    bookmarkDao: BookmarkDao?,
    isPrivateDomain: suspend (String?) -> Boolean,
    validateRssWrite: suspend (BookmarkItem, String) -> Unit
): BookmarkItem {
    val domain = DomainIconManager.extractDomain(item.url)
    val resolvedItem = if (!item.isPrivate && isPrivateDomain(domain)) {
        item.copy(isPrivate = true)
    } else {
        item
    }
    val existing = bookmarkDao?.getBookmarkByUrl(resolvedItem.url)
        ?: bookmarkDao?.getBookmarkById(resolvedItem.id)
    val finalItem = mergeWithExistingBookmark(resolvedItem, existing)
    if (finalItem.rssFeedId != null) {
        validateRssWrite(finalItem, finalItem.rssFeedId)
    }
    bookmarkDao?.insertReplacingUrl(BookmarkEntity.fromBookmarkItem(finalItem))
    return finalItem
}

/**
 * Preserves existing tag fields, notes, creation timestamp, and engagement counters
 * when updating an already-persisted bookmark row.
 */
internal fun mergeWithExistingBookmark(
    incoming: BookmarkItem,
    existing: BookmarkEntity?
): BookmarkItem {
    if (existing == null) return incoming
    val existingTag = existing.logicalTag()
    return incoming.copy(
        id = existing.id,
        tag = Tag(
            category = incoming.tag.category ?: existingTag.category,
            subcategory = incoming.tag.subcategory ?: existingTag.subcategory,
            entities = incoming.tag.entities.ifEmpty { existingTag.entities }
        ),
        note = if (incoming.note.isNotBlank()) incoming.note else existing.note,
        createdAt = existing.createdAt,
        isLiked = existing.isLiked,
        lastInteractedAt = existing.lastInteractedAt
    )
}

internal data class BookmarkSearchResult(val bookmark: BookmarkItem, val matchedFields: Set<BookmarkMatchField>)
