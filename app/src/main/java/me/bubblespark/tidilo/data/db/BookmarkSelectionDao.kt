package me.bubblespark.tidilo.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Update
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

/** What a selection needs to know about one of its bookmarks. */
data class SelectedRow(val id: String, val isLiked: Boolean, val isPrivate: Boolean)

/** The columns a Like writes. */
data class LikeRow(val id: String, val isLiked: Boolean, val lastInteractedAt: Long?)

/** How many of the asked bookmarks [collectionId] holds. */
data class MembershipCount(val collectionId: String, val count: Int)

/** Reads and writes for several bookmarks at once. Callers pass at most 500 ids and own the transaction. */
@Dao
interface BookmarkSelectionDao {
    /** Emits whenever anything that decides a bookmark list changes; the value means nothing. */
    @Query("""SELECT EXISTS (SELECT 1 FROM bookmarks) + EXISTS (SELECT 1 FROM bookmark_entities) +
        EXISTS (SELECT 1 FROM entity_aliases) + EXISTS (SELECT 1 FROM bookmark_collection_cross_ref)""")
    fun observeChanges(): Flow<Int>

    /** Runs [BookmarkQueries.listIds]. */
    @RawQuery
    suspend fun listIds(query: SupportSQLiteQuery): List<String>

    /** Runs [BookmarkQueries.selected]. */
    @RawQuery
    suspend fun selected(query: SupportSQLiteQuery): List<SelectedRow>

    @Query("SELECT * FROM bookmarks WHERE id IN (:ids)")
    suspend fun bookmarks(ids: List<String>): List<BookmarkEntity>

    @Query("SELECT id, isLiked, lastInteractedAt FROM bookmarks WHERE id IN (:ids) AND isLiked <> :liked")
    suspend fun rowsToSetLiked(ids: List<String>, liked: Boolean): List<LikeRow>

    @Update(entity = BookmarkEntity::class)
    suspend fun updateLikes(rows: List<LikeRow>)

    @Query("SELECT id FROM bookmarks WHERE id IN (:ids) AND isPrivate <> :isPrivate")
    suspend fun idsToSetPrivate(ids: List<String>, isPrivate: Boolean): List<String>

    @Query("UPDATE bookmarks SET isPrivate = :isPrivate, updatedAt = :now WHERE id IN (:ids)")
    suspend fun setPrivate(ids: List<String>, isPrivate: Boolean, now: Long)

    @Query("SELECT MAX(trashedAt) FROM trashed_bookmarks")
    suspend fun newestTrashedAt(): Long?

    @Query("DELETE FROM bookmarks WHERE id IN (:ids)")
    suspend fun deleteBookmarks(ids: List<String>)

    @Query("SELECT collectionId, COUNT(*) AS count FROM bookmark_collection_cross_ref WHERE bookmarkId IN (:ids) GROUP BY collectionId")
    suspend fun membershipCounts(ids: List<String>): List<MembershipCount>

    @Query("SELECT COUNT(*) FROM bookmarks WHERE id IN (:ids)")
    suspend fun countExisting(ids: List<String>): Int

    @Query("""SELECT id FROM bookmarks WHERE id IN (:ids) AND NOT EXISTS (SELECT 1 FROM bookmark_collection_cross_ref r
        WHERE r.bookmarkId = bookmarks.id AND r.collectionId = :collectionId)""")
    suspend fun nonMembers(ids: List<String>, collectionId: String): List<String>

    /** Skips bookmarks and collections that are gone: `OR IGNORE` does not cover foreign keys. */
    @Query("""INSERT OR IGNORE INTO bookmark_collection_cross_ref (bookmarkId, collectionId) SELECT id, :collectionId FROM bookmarks
        WHERE id IN (:ids) AND EXISTS (SELECT 1 FROM collections WHERE id = :collectionId)""")
    suspend fun addMembers(ids: List<String>, collectionId: String)

    @Query("SELECT bookmarkId FROM bookmark_collection_cross_ref WHERE collectionId = :collectionId AND bookmarkId IN (:ids)")
    suspend fun members(ids: List<String>, collectionId: String): List<String>

    @Query("DELETE FROM bookmark_collection_cross_ref WHERE collectionId = :collectionId AND bookmarkId IN (:ids)")
    suspend fun removeMembers(ids: List<String>, collectionId: String)

    /** Returns the event ids, so Undo can delete exactly these. */
    @Insert
    suspend fun insertEvents(events: List<EngagementEventEntity>): List<Long>

    @Query("DELETE FROM engagement_events WHERE id IN (:eventIds)")
    suspend fun deleteEvents(eventIds: List<Long>)
}
