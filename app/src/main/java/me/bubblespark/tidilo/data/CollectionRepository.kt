package me.bubblespark.tidilo.data

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.map
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.BookmarkCollectionCrossRef
import me.bubblespark.tidilo.data.db.CollectionEntity
import me.bubblespark.tidilo.data.db.EngagementEventEntity
import me.bubblespark.tidilo.data.engagement.EngagementSurface
import me.bubblespark.tidilo.data.engagement.EngagementType
import java.util.UUID

/** The memberships one write added or removed, and the events it recorded, so exactly that can be taken back. */
data class MembershipChange(
    val added: List<BookmarkCollectionCrossRef> = emptyList(),
    val removed: List<BookmarkCollectionCrossRef> = emptyList(),
    val eventIds: List<Long> = emptyList()
)

class CollectionRepository(
    private val database: AppDatabase,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val dao = database.collectionDao()
    private val selectionDao = database.bookmarkSelectionDao()

    /** Records that the user put [bookmarkId] into a collection; called inside the membership transaction. */
    private suspend fun recordCollectionAdd(bookmarkId: String) = database.engagementDao().insert(
        EngagementEventEntity(bookmarkId = bookmarkId, type = EngagementType.COLLECTION_ADD.code,
            surface = EngagementSurface.DETAIL.code, at = clock()))
    fun observeCollections(showPrivate: Boolean) = dao.observeCollections(showPrivate)
    fun observeCollection(id: String) = dao.observeCollection(id)
    fun observePinnedIds() = dao.observePinnedIds()
    fun observeMembershipIds(bookmarkId: String) = dao.observeMembershipIds(bookmarkId)
    fun observeCount(collectionId: String, showPrivate: Boolean) = dao.observeCount(collectionId, showPrivate)
    fun pagedBookmarks(collectionId: String, showPrivate: Boolean) =
        Pager(PagingConfig(pageSize = 30, prefetchDistance = 10, initialLoadSize = 60,
            maxSize = 150, enablePlaceholders = true)) { dao.bookmarks(collectionId, showPrivate) }
            .flow.map { page -> page.map { it.toBookmarkItem() } }

    private fun entityFor(id: String, draft: CollectionDraft, now: Long): CollectionEntity {
        require(UUID.fromString(id).toString() == id)
        val value = CollectionPolicy.normalize(draft)
        return CollectionEntity(id, value.title, value.description, value.presetIconId,
            value.customSymbol, value.colorIndex, now, now)
    }

    suspend fun hasAnyBookmark(bookmarkIds: Collection<String>): Boolean =
        bookmarkIds.chunked(BookmarkRepository.BULK_CHUNK).any { selectionDao.countExisting(it) > 0 }

    suspend fun create(id: String, draft: CollectionDraft, now: Long): String = withContext(Dispatchers.IO) {
        dao.insert(entityFor(id, draft, now))
        id
    }

    /**
     * Atomically creates a new collection and assigns it to [bookmarkIds] in one database transaction.
     * If [id] already exists from a prior committed creation whose membership was subsequently removed,
     * reconciles the collection row and restores the membership.
     * Returns what it added, or null without creating an orphan collection when none of the target bookmarks exists any more.
     */
    suspend fun createAndAssign(
        id: String, draft: CollectionDraft, bookmarkIds: Collection<String>, now: Long,
        surface: EngagementSurface = EngagementSurface.DETAIL
    ): MembershipChange? = withContext(NonCancellable + Dispatchers.IO) {
        val entity = entityFor(id, draft, now)
        database.withTransaction {
            if (!hasAnyBookmark(bookmarkIds)) return@withTransaction null
            val existing = dao.getById(id)
            if (existing == null) {
                dao.insert(entity)
            } else {
                dao.update(entity.copy(createdAt = existing.createdAt, pinnedAt = existing.pinnedAt))
            }
            addMembers(bookmarkIds, id, surface)
        }
    }

    /** Adds the bookmarks that are not members yet, recording each; called inside the caller's transaction. */
    private suspend fun addMembers(bookmarkIds: Collection<String>, collectionId: String, surface: EngagementSurface): MembershipChange {
        val at = clock()
        val changes = bookmarkIds.distinct().chunked(BookmarkRepository.BULK_CHUNK).map { chunk ->
            val added = selectionDao.nonMembers(chunk, collectionId)
            selectionDao.addMembers(added, collectionId)
            added to selectionDao.insertEvents(added.map {
                EngagementEventEntity(bookmarkId = it, type = EngagementType.COLLECTION_ADD.code, surface = surface.code, at = at)
            })
        }
        return MembershipChange(
            added = changes.flatMap { (ids, _) -> ids.map { BookmarkCollectionCrossRef(it, collectionId) } },
            eventIds = changes.flatMap { (_, events) -> events }
        )
    }

    private suspend fun removeMembers(bookmarkIds: Collection<String>, collectionId: String) = MembershipChange(
        removed = bookmarkIds.distinct().chunked(BookmarkRepository.BULK_CHUNK).flatMap { chunk ->
            selectionDao.members(chunk, collectionId).also { selectionDao.removeMembers(it, collectionId) }
        }.map { BookmarkCollectionCrossRef(it, collectionId) }
    )

    /** Each collection that holds any of [bookmarkIds], and whether it holds all of those that still exist. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun observeMemberships(bookmarkIds: Collection<String>): Flow<Map<String, Boolean>> {
        if (bookmarkIds.isEmpty()) return flowOf(emptyMap())
        val chunks = bookmarkIds.distinct().chunked(BookmarkRepository.BULK_CHUNK)
        return selectionDao.observeChanges().mapLatest {
            val existing = chunks.sumOf { selectionDao.countExisting(it) }
            chunks.flatMap { selectionDao.membershipCounts(it) }
                .groupingBy { it.collectionId }.fold(0) { sum, row -> sum + row.count }
                .mapValues { (_, held) -> held >= existing }
        }.distinctUntilChanged()
    }

    /** Adds or removes several bookmarks at once and returns what changed; null when the collection, or every bookmark, is gone. */
    suspend fun setMembership(
        bookmarkIds: Collection<String>, collectionId: String, member: Boolean, surface: EngagementSurface
    ): MembershipChange? = withContext(NonCancellable + Dispatchers.IO) {
        database.withTransaction {
            if (dao.getById(collectionId) == null || !hasAnyBookmark(bookmarkIds)) null
            else if (member) addMembers(bookmarkIds, collectionId, surface)
            else removeMembers(bookmarkIds, collectionId)
        }
    }

    /** Takes back [change], skipping bookmarks and collections deleted since, and deletes the events it recorded. */
    suspend fun undoMemberships(change: MembershipChange): Unit = withContext(NonCancellable + Dispatchers.IO) {
        database.withTransaction {
            change.added.forEachChunk { ids, collectionId -> selectionDao.removeMembers(ids, collectionId) }
            change.removed.forEachChunk { ids, collectionId -> selectionDao.addMembers(ids, collectionId) }
            change.eventIds.chunked(BookmarkRepository.BULK_CHUNK).forEach { selectionDao.deleteEvents(it) }
        }
    }

    private suspend fun List<BookmarkCollectionCrossRef>.forEachChunk(action: suspend (ids: List<String>, collectionId: String) -> Unit) {
        groupBy({ it.collectionId }, { it.bookmarkId }).forEach { (collectionId, ids) ->
            ids.chunked(BookmarkRepository.BULK_CHUNK).forEach { action(it, collectionId) }
        }
    }

    /** Completes even if the editor closes mid-write, so an autosaved draft is never half-applied. */
    suspend fun update(id: String, draft: CollectionDraft, now: Long): Boolean = withContext(NonCancellable + Dispatchers.IO) {
        val value = CollectionPolicy.normalize(draft)
        database.withTransaction {
            val old = dao.getById(id) ?: return@withTransaction false
            dao.update(old.copy(title = value.title, description = value.description,
                presetIconId = value.presetIconId, customSymbol = value.customSymbol,
                colorIndex = value.colorIndex, updatedAt = now)) > 0
        }
    }

    /**
     * Autosave write of exactly the fields the user edited. Every other column keeps the current row, so a
     * concurrent change to another field (committed before or while this write runs) is never overwritten.
     * Returns the stored values after the write, or null when the collection is gone.
     */
    suspend fun updateFields(id: String, draft: CollectionDraft, fields: Set<CollectionField>, now: Long): CollectionDraft? =
        withContext(NonCancellable + Dispatchers.IO) {
            val value = CollectionPolicy.normalize(draft)
            database.withTransaction {
                val old = dao.getById(id) ?: return@withTransaction null
                val current = CollectionDraft(old.title, old.description, old.presetIconId, old.customSymbol, old.colorIndex)
                val merged = current.withFields(value, fields)
                val updated = dao.update(old.copy(title = merged.title, description = merged.description,
                    presetIconId = merged.presetIconId, customSymbol = merged.customSymbol,
                    colorIndex = merged.colorIndex, updatedAt = now)) > 0
                if (updated) merged else null
            }
        }

    /** Pinning does nothing while [CollectionPolicy.MAX_PINNED] others are pinned. Completes even if the editor closes mid-write. */
    suspend fun setPinned(id: String, pinned: Boolean, now: Long): Unit = withContext(NonCancellable + Dispatchers.IO) {
        if (pinned) dao.pin(id, now, CollectionPolicy.MAX_PINNED) else dao.unpin(id)
    }

    suspend fun delete(id: String): Boolean = withContext(Dispatchers.IO) { dao.delete(id) > 0 }

    /** Validates every target before replacing anything; a failure rolls back the old membership. */
    suspend fun setMemberships(bookmarkId: String, collectionIds: Set<String>): Boolean = withContext(Dispatchers.IO) {
        database.withTransaction {
            if (database.bookmarkDao().getBookmarkById(bookmarkId) == null ||
                collectionIds.any { dao.getById(it) == null }) return@withTransaction false
            val previous = dao.membershipIds(bookmarkId).toSet()
            dao.clearMemberships(bookmarkId)
            collectionIds.forEach { dao.insertMembership(BookmarkCollectionCrossRef(bookmarkId, it)) }
            collectionIds.filterNot { it in previous }.forEach { recordCollectionAdd(bookmarkId) }
            true
        }
    }

    suspend fun addMembership(bookmarkId: String, collectionId: String) = changeMembership(bookmarkId, collectionId, true)
    suspend fun removeMembership(bookmarkId: String, collectionId: String) = changeMembership(bookmarkId, collectionId, false)
    suspend fun toggleMembership(bookmarkId: String, collectionId: String) = changeMembership(bookmarkId, collectionId, null)

    /** Each checkbox change is persisted on its own and survives the sheet closing mid-write. */
    private suspend fun changeMembership(bookmarkId: String, collectionId: String, add: Boolean?): Boolean = withContext(NonCancellable + Dispatchers.IO) {
        database.withTransaction {
            if (database.bookmarkDao().getBookmarkById(bookmarkId) == null || dao.getById(collectionId) == null) return@withTransaction false
            val isMember = collectionId in dao.membershipIds(bookmarkId)
            val shouldAdd = add ?: !isMember
            if (shouldAdd) {
                dao.insertMembership(BookmarkCollectionCrossRef(bookmarkId, collectionId))
                if (!isMember) recordCollectionAdd(bookmarkId)
            } else dao.removeMembership(bookmarkId, collectionId)
            true
        }
    }

    internal companion object {
        /**
         * Shared by every collection editor autosaver, so writes from a closing and a recreated editor keep
         * their order. Autosavers enter it on `Dispatchers.Main.immediate` when a write starts, before any
         * dispatch to IO.
         */
        val editorWriteLock = Mutex()
    }
}
