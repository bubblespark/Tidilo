package me.bubblespark.tidilo.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface CollectionDao {
    @Query("""SELECT c.*, COUNT(b.id) AS count FROM collections c
        LEFT JOIN bookmark_collection_cross_ref r ON r.collectionId = c.id
        LEFT JOIN bookmarks b ON b.id = r.bookmarkId AND (:showPrivate OR NOT b.isPrivate)
        GROUP BY c.id ORDER BY c.createdAt DESC, c.id DESC""")
    fun observeCollections(showPrivate: Boolean): Flow<List<CollectionWithCount>>

    @Query("SELECT * FROM collections WHERE id = :id")
    fun observeCollection(id: String): Flow<CollectionEntity?>

    @Query("SELECT * FROM collections WHERE id = :id")
    suspend fun getById(id: String): CollectionEntity?

    @Query("SELECT COUNT(*) FROM collections")
    suspend fun getCount(): Int

    @Insert suspend fun insert(collection: CollectionEntity)
    @Insert suspend fun insertAll(collections: List<CollectionEntity>)
    @Update suspend fun update(collection: CollectionEntity): Int
    @Query("DELETE FROM collections WHERE id = :id")
    suspend fun delete(id: String): Int

    /** Changes nothing when [limit] collections are pinned already; one statement, so the count cannot go stale. */
    @Query("""UPDATE collections SET pinnedAt = :now WHERE id = :id AND pinnedAt IS NULL
        AND (SELECT COUNT(*) FROM collections WHERE pinnedAt IS NOT NULL) < :limit""")
    suspend fun pin(id: String, now: Long, limit: Int): Int

    @Query("UPDATE collections SET pinnedAt = NULL WHERE id = :id")
    suspend fun unpin(id: String): Int

    @Query("SELECT id FROM collections WHERE pinnedAt IS NOT NULL")
    fun observePinnedIds(): Flow<List<String>>

    @Query("""SELECT b.* FROM bookmarks b JOIN bookmark_collection_cross_ref r ON b.id = r.bookmarkId
        WHERE r.collectionId = :collectionId AND (:showPrivate OR NOT b.isPrivate)
        ORDER BY b.createdAt DESC, b.id DESC""")
    fun bookmarks(collectionId: String, showPrivate: Boolean): PagingSource<Int, BookmarkEntity>

    @Query("""SELECT COUNT(*) FROM bookmarks b JOIN bookmark_collection_cross_ref r ON b.id = r.bookmarkId
        WHERE r.collectionId = :collectionId AND (:showPrivate OR NOT b.isPrivate)""")
    fun observeCount(collectionId: String, showPrivate: Boolean): Flow<Int>

    @Query("SELECT collectionId FROM bookmark_collection_cross_ref WHERE bookmarkId = :bookmarkId ORDER BY collectionId")
    fun observeMembershipIds(bookmarkId: String): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMembership(row: BookmarkCollectionCrossRef)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMemberships(rows: List<BookmarkCollectionCrossRef>)

    @Query("SELECT collectionId FROM bookmark_collection_cross_ref WHERE bookmarkId = :bookmarkId")
    suspend fun membershipIds(bookmarkId: String): List<String>

    @Query("DELETE FROM bookmark_collection_cross_ref WHERE bookmarkId = :bookmarkId")
    suspend fun clearMemberships(bookmarkId: String)

    @Query("DELETE FROM bookmark_collection_cross_ref WHERE bookmarkId = :bookmarkId AND collectionId = :collectionId")
    suspend fun removeMembership(bookmarkId: String, collectionId: String)
}
